// Keep compression, image decoding and all network data outside the numerical kernel.
// A worker owns one arena for an entire playback session and dies on stop.
function createKernel(exports, width, height) {
  if (!Number.isInteger(width) || !Number.isInteger(height) ||
      width < 1 || height < 1 || width > 640 || height > 640) throw new RangeError("Invalid raster");
  exports.__wasm_call_ctors?.();
  const count = width * height, blocks = Math.ceil(width / 16) * Math.ceil(height / 16);
  const bytes = 4 * (3 * count + 2 * blocks);
  const a = exports.blood_alloc(bytes, 16) >>> 0;
  if (!a) throw new Error("Cannot allocate raster memory");
  const b = a + 4 * count, dx = b + 4 * count, dy = dx + 4 * blocks, output = dy + 4 * blocks;
  const inputs = [a, count, b, count, dx, blocks, dy, blocks];
  // Canvas stores RGBA bytes. Match in Android's ARGB integer order because
  // reordering floating point channel costs can change close candidates.
  function writeArgb(view, offset, rgba) {
    for (let i = 0; i < rgba.length; i += 4) {
      view[offset + i] = rgba[i + 2];
      view[offset + i + 1] = rgba[i + 1];
      view[offset + i + 2] = rgba[i];
      view[offset + i + 3] = rgba[i + 3];
    }
  }
  let accepted = false;
  return {
    match(first, last) {
      accepted = false;
      if (!(first instanceof Uint8ClampedArray) || !(last instanceof Uint8ClampedArray) ||
          first.length !== 4 * count || last.length !== first.length) return false;
      const view = new Uint8Array(exports.memory.buffer);
      writeArgb(view, a, first);
      writeArgb(view, b, last);
      accepted = exports.radar_match(...inputs, width, height) === 1;
      if (accepted) {
        // Rendering treats channels independently, so it can output RGBA directly.
        const canvas = new Uint8Array(exports.memory.buffer);
        canvas.set(first, a);
        canvas.set(last, b);
      }
      return accepted;
    },
    render(progress) {
      if (!accepted || !Number.isFinite(progress) || progress < 0 || progress > 1) return null;
      const ok = exports.radar_render(...inputs, output, count, width, height, width, height, progress);
      // The allocator may grow memory on either call, invalidating earlier views.
      return ok === 1 ? new Uint8ClampedArray(exports.memory.buffer, output, 4 * count).slice() : null;
    },
  };
}

async function start() {
  const response = await fetch(new URL("./radar.wasm?v=4", self.location.href), { credentials: "omit" });
  if (!response.ok) throw new Error("Radar module unavailable");
  const { instance } = await WebAssembly.instantiate(await response.arrayBuffer());
  return createKernel(instance.exports, 320, 202);
}

if (typeof module !== "undefined" && module.exports) {
  module.exports = { createKernel };
} else {
  let engine;
  self.onmessage = async ({ data }) => {
    try {
      engine ??= start();
      const kernel = await engine;
      if (data.first && !kernel.match(data.first, data.last)) return self.postMessage(null);
      const frame = kernel.render(data.progress);
      self.postMessage(frame, frame ? [frame.buffer] : []);
    } catch {
      self.postMessage(null);
    }
  };
}
