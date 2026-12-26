// Only play forward between two known, adjacent accumulations of one GDPS run.
export function adjacentForecast(mode, previous, next, reduced) {
  return !reduced && mode === "model" && previous > 0 && next - previous === 3600000;
}

export function forecastAnimation() {
  let worker, cancel;
  function stop() {
    cancel?.();
    worker?.terminate();
    worker = undefined;
  }
  function between(first, last, show) {
    return new Promise(resolve => {
      const width = 320, height = 202;
      const motion = matchMedia("(prefers-reduced-motion: reduce)");
      let frameTimer, started;
      const deadline = setTimeout(stop, 560);
      function finish() {
        clearTimeout(deadline);
        clearTimeout(frameTimer);
        motion.removeEventListener?.("change", stop);
        if (worker) worker.onmessage = worker.onerror = worker.onmessageerror = null;
        cancel = undefined;
        resolve();
      }
      cancel = finish;
      try {
        if (motion.matches || !motion.addEventListener) return stop();
        motion.addEventListener("change", stop);
        const canvas = document.createElement("canvas");
        canvas.width = width;
        canvas.height = height;
        canvas.className = "forecast-raster";
        const context = canvas.getContext("2d", { willReadFrequently: true });
        function read(image) {
          context.clearRect(0, 0, width, height);
          context.drawImage(image, 0, 0, width, height);
          return context.getImageData(0, 0, width, height).data;
        }
        const a = read(first), b = read(last);
        worker ??= new Worker(new URL("./radar-worker.js?v=4", import.meta.url).href);
        worker.onerror = worker.onmessageerror = stop;
        worker.onmessage = ({ data }) => {
          if (!data) return finish();
          try {
            const now = performance.now();
            started ??= now;
            context.putImageData(new ImageData(data, width, height), 0, 0);
            show(canvas);
            frameTimer = setTimeout(() => {
              const progress = 0.1 + (performance.now() - started) / 400;
              if (progress >= 1) return finish();
              try { worker.postMessage({ progress }); }
              catch { stop(); }
            }, 33);
          } catch { stop(); }
        };
        worker.postMessage({ first: a, last: b, progress: 0.1 }, [a.buffer, b.buffer]);
      } catch { stop(); }
    });
  }
  return { between, stop };
}
