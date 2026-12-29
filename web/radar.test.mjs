import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { runInNewContext } from "node:vm";
import { setImmediate as flush } from "node:timers/promises";
import { adjacentForecast } from "./radar-animation.mjs";
import { setupRadar } from "./radar.mjs";

const { createKernel } = createRequire(import.meta.url)("./radar-worker.js");
const binary = await readFile(new URL("./radar.wasm", import.meta.url));
const module = new WebAssembly.Module(binary);

// Keep the real playback and transition controllers. Supply delayed image events
// and a controllable worker instead of waiting for a network or a frame timer.
async function playback(t, reduced = false) {
  const events = new EventTarget();
  const elements = new Map(), frames = [], motion = Object.assign(new EventTarget(), { matches: reduced });
  let worker;
  class Element {
    setAttribute(name, value) { this[name] = value; }
    removeAttribute(name) {
      if (name === "crossorigin") this.crossOrigin = null;
      if (name === "src") this.srcRemoved = true;
    }
    replaceChildren(first) { this.firstElementChild = first; }
    append() {}
    getContext(type) {
      if (type === "webgl2") return { getExtension: () => null };
      return { clearRect() {}, drawImage() {}, putImageData() {},
        getImageData: () => ({ data: new Uint8ClampedArray(4 * 320 * 202) }) };
    }
  }
  const get = id => {
    if (!elements.has(id)) elements.set(id, new Element());
    return elements.get(id);
  };
  const hour = 3600000, run = Math.floor(Date.now() / hour) * hour;
  const iso = i => new Date(run + i * hour).toISOString();
  const children = [
    { localName: "Name", textContent: "GDPS_15km_Precip-Accum1h" },
    { localName: "Dimension", getAttribute: key => key === "name" ? "reference_time" : iso(0) },
    { localName: "Dimension", getAttribute: () => "time", textContent: [2, 3, 4].map(iso).join(",") },
  ];
  const globals = {
    document: Object.assign(new EventTarget(), { getElementById: get, createElement: () => new Element() }),
    navigator: { onLine: true }, addEventListener: events.addEventListener.bind(events), setInterval() {}, matchMedia: () => motion,
    fetch: async () => ({ ok: true, text: async () => "" }),
    DOMParser: class {
      parseFromString() { return { querySelector: () => null, getElementsByTagNameNS: () => [{ children }] }; }
    },
    Image: class extends Element {
      naturalWidth = 598;
      naturalHeight = 378;
      set src(url) {
        this.url = url;
        if (url.includes("GetMap")) frames.push(this);
        else queueMicrotask(() => this.onload?.());
      }
    },
    ImageData: class {},
    Worker: class {
      constructor() { worker = this; }
      postMessage() {}
      terminate() { worker = null; }
    },
  };
  for (const [key, value] of Object.entries(globals)) {
    const saved = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, writable: true, value });
    t.after(() => saved ? Object.defineProperty(globalThis, key, saved) : delete globalThis[key]);
  }
  setupRadar(null);
  get("radar-open").onclick();
  get("predicted").onclick();
  await flush();
  frames[0].onload();
  await flush();
  const play = get("radar-play"), slider = get("radar-time");
  const snapshot = () => [get("radar-image").firstElementChild, get("radar-status").textContent,
    get("radar-info").textContent, slider.value, slider["aria-valuetext"]];
  const initial = snapshot();
  assert.equal(initial[0], frames[0]);
  assert.match(initial[1], /^Předpověď/);
  return { frames, play, slider, reload: get("radar-reload"), snapshot, initial, get, events, worker: () => worker };
}

for (const event of ["load", "error"]) {
  test(`pausing a delayed GDPS frame ignores a late ${event}`, async t => {
    const { frames, play, snapshot, initial } = await playback(t);
    play.onclick();
    const delayed = frames[1];
    const notify = event === "load" ? delayed.onload : delayed.onerror;
    play.onclick();
    notify(); // Simulate an event already queued when the handlers were detached.
    if (event === "error") delayed.onerror?.();
    await flush();
    assert.equal(frames.length, 2); // No CORS retry after cancellation.
    assert.deepEqual(snapshot(), initial);
    assert.equal(play["aria-pressed"], "false");
  });
}

test("a failed GDPS frame announces the selected hour and lets the user return to the last good image", async t => {
  const { frames, play, slider, snapshot, initial } = await playback(t);
  play.onclick();
  frames[1].onerror(); // Retry without CORS.
  frames[1].onerror();
  await flush();
  const [image, status, , value, label] = snapshot();
  assert.equal(image, undefined);
  assert.equal(play["aria-pressed"], "false");
  assert.equal(value, "1");
  assert.notEqual(label, initial[4]);
  assert.ok(status.includes(label));
  const failed = snapshot();
  play.onclick();
  const delayed = frames.at(-1), queuedLoad = delayed.onload;
  play.onclick();
  queuedLoad();
  await flush();
  assert.equal(delayed.onload, null);
  assert.equal(delayed.onerror, null);
  assert.deepEqual(snapshot(), failed);
  slider.value = "0";
  slider.oninput();
  assert.equal(slider["aria-valuetext"], initial[4]);
  const restored = frames.at(-1);
  assert.equal(restored.url, frames[0].url);
  restored.onload();
  await flush();
  assert.equal(snapshot()[0], restored);
  assert.deepEqual(snapshot().slice(1), initial.slice(1));
});

test("manual selection cancels the previous hour and keeps playback disabled until the latest settles", async t => {
  const { frames, play, slider, snapshot } = await playback(t);
  slider.value = "1";
  slider.oninput();
  assert.equal(play.disabled, true);
  assert.equal(slider.disabled, false);
  const stale = frames[1], queuedLoad = stale.onload, queuedError = stale.onerror;
  slider.value = "2";
  slider.oninput();
  assert.equal(stale.srcRemoved, true);
  assert.equal(stale.onload, null);
  assert.equal(stale.onerror, null);
  queuedError();
  queuedLoad();
  await flush();
  assert.equal(frames.length, 3); // No fallback for the superseded hour.
  assert.equal(play.disabled, true);
  frames[2].onload();
  await flush();
  assert.equal(snapshot()[0], frames[2]);
  assert.equal(play.disabled, false);
  slider.value = "0";
  slider.oninput();
  frames[3].onerror();
  frames[3].onerror();
  await flush();
  assert.equal(play.disabled, false);
  assert.equal(slider.value, "0");
  assert.match(snapshot()[1], /nepodařilo/);
});

async function startDrag(t) {
  const controls = await playback(t);
  const start = Date.now();
  t.mock.timers.enable({ apis: ["setTimeout", "Date"], now: start });
  t.mock.method(performance, "now", () => Date.now() - start);
  const { slider, events, frames } = controls;
  const select = i => { slider.value = String(i); slider.oninput(); };
  const release = (type, pointerId = 1) => events.dispatchEvent(Object.assign(new Event(type), { pointerId }));
  slider.onpointerdown({ button: 0, pointerId: 1 });
  select(1);
  assert.equal(frames.length, 2); // The first selection starts synchronously.
  return { ...controls, select, release };
}

test("a single pointer choice loads once and subsequent keyboard input stays immediate", async t => {
  const { frames, slider, select, release } = await startDrag(t);
  release("pointerup");
  slider.onchange();
  assert.equal(frames.length, 2);
  slider.onkeydown({ key: "ArrowRight" });
  select(2);
  assert.equal(frames.length, 3);
  slider.onkeydown({ key: "Home" });
  select(0);
  assert.equal(frames.length, 4);
  frames[3].onload();
  await flush();
  t.mock.timers.tick(1000);
  assert.equal(frames.length, 4);
});

for (const [gap, latency] of [[100, 60], [150, 100]]) {
  test(`pointer steps ${gap} ms apart show each frame when downloads keep up`, async t => {
    const { frames, snapshot, select, release } = await startDrag(t);
    for (let i = 1; i <= 12; i++) {
      if (i > 1) select(i % 3);
      assert.equal(frames.length, i + 1);
      t.mock.timers.tick(latency);
      frames[i].onload();
      await flush();
      assert.equal(snapshot()[0], frames[i]);
      t.mock.timers.tick(gap - latency);
    }
    release("pointerup");
    assert.equal(frames.length, 13);
  });
}

test("a slow first image does not keep faster previews waiting for the sampling timer", async t => {
  const { frames, snapshot, select, release } = await startDrag(t);
  setTimeout(frames[1].onload, 180);
  t.mock.timers.tick(101);
  for (let i = 2; i <= 12; i++) {
    select(i % 3);
    assert.equal(frames.length, i + 1);
    t.mock.timers.tick(60);
    frames[i].onload();
    await flush();
    assert.equal(snapshot()[0], frames[i]);
    t.mock.timers.tick(41);
  }
  release("pointerup");
});

for (const [gaps, limit, end] of [
  [[16], 12, "pointerup"],
  [[101, 40, 120], 49, "pointercancel"], // An uneven drag must not get an early request in every window.
]) {
  test(`a 72-step drag at ${gaps} ms stays bounded and commits once on ${end}`, async t => {
    const { frames, snapshot, select, release, slider } = await startDrag(t);
    for (let i = 2; i <= 72; i++) {
      t.mock.timers.tick(gaps[(i - 2) % gaps.length]);
      select(i % 3);
      if (gaps[0] === 16 && i === 14) assert.equal(frames.length, 4); // 0, 200 and 208 ms.
    }
    const before = frames.length;
    release(end);
    assert.equal(frames.length, before + 1);
    assert.ok(frames.length - 1 <= limit);
    const last = frames.at(-1);
    assert.equal(last.url, frames[0].url);
    assert.ok(frames.slice(1, -1).every(frame => frame.srcRemoved));
    last.onload();
    await flush();
    slider.onchange();
    t.mock.timers.tick(1000);
    assert.equal(frames.length, before + 1);
    assert.equal(snapshot()[0], last);
  });
}

test("a long drag keeps the selected time current and periodically loads only the latest frame", async t => {
  const { frames, play, slider, snapshot, initial, select, release } = await startDrag(t);
  const queuedError = frames[1].onerror;
  for (let i = 0; i < 9; i++) {
    t.mock.timers.tick(20);
    select(i % 2 ? 2 : 0);
  }
  queuedError();
  await flush();
  assert.equal(frames.length, 2);
  assert.equal(frames[1].srcRemoved, true);
  assert.equal(play.disabled, true);
  assert.equal(slider["aria-valuetext"], initial[4]);
  assert.ok(snapshot()[1].includes(initial[4]));
  t.mock.timers.tick(20);
  assert.equal(frames[2].url, frames[0].url);
  frames[2].onload();
  await flush();
  assert.equal(snapshot()[0], frames[2]);
  select(1);
  assert.equal(snapshot()[0], undefined);
  assert.equal(frames.length, 4);
  select(2);
  release("pointerup", 2);
  assert.equal(frames.length, 4);
  release("pointerup");
  assert.equal(frames.length, 5);
  frames[4].onload();
  await flush();
  assert.equal(snapshot()[0], frames[4]);
  assert.equal(slider.value, "2");
  assert.equal(play.disabled, false);
});

for (const end of ["change", "pointercancel", "blur", "visibilitychange"]) {
  test(`${end} immediately flushes a queued pointer selection once`, async t => {
    const { frames, slider, select, release } = await startDrag(t);
    select(2);
    assert.equal(frames.length, 2);
    if (end === "pointercancel") release(end);
    else if (end === "visibilitychange") {
      document.hidden = true;
      document.dispatchEvent(new Event(end));
    } else slider["on" + end]();
    assert.equal(frames.length, 3);
    frames[2].onload();
    await flush();
    release("pointerup");
    slider.onchange();
    t.mock.timers.tick(1000);
    assert.equal(frames.length, 3);
    assert.equal(slider.value, "2");
  });
}

for (const action of ["radar-open", "observed", "radar-reload"]) {
  test(`${action} discards a queued drag before a late release`, async t => {
    const { frames, get, select, release, snapshot } = await startDrag(t);
    select(2);
    get(action).onclick();
    await flush();
    if (action === "radar-reload") {
      frames[2].onload();
      await flush();
    }
    const after = snapshot();
    release("pointerup");
    t.mock.timers.tick(1000);
    await flush();
    assert.equal(frames.length, action === "radar-reload" ? 3 : 2);
    assert.deepEqual(snapshot(), after);
  });

  test(`${action} cancels a pending manual forecast and prevents a late CORS retry`, async t => {
    const { frames, slider, get, snapshot } = await playback(t);
    slider.value = "1";
    slider.oninput();
    const stale = frames[1], queuedError = stale.onerror;
    get(action).onclick();
    assert.equal(stale.srcRemoved, true);
    queuedError();
    await flush();
    assert.equal(frames.length, action === "radar-reload" ? 3 : 2);
    if (action === "radar-reload") {
      frames[2].onload();
      await flush();
      assert.equal(snapshot()[0], frames[2]);
    }
  });
}

test("a new selection cancels a manual retry but hiding the page keeps the current retry active", async t => {
  const { frames, play, slider, snapshot } = await playback(t);
  slider.value = "1";
  slider.oninput();
  frames[1].onerror();
  slider.value = "2";
  slider.oninput();
  assert.equal(frames[2].srcRemoved, true);
  assert.equal(frames[3].crossOrigin, "anonymous");
  frames[3].onerror();
  document.hidden = true;
  document.dispatchEvent(new Event("visibilitychange"));
  frames[4].onload();
  await flush();
  assert.equal(snapshot()[0], frames[4]);
  assert.equal(play.disabled, false);
});

test("restarting GDPS playback ignores the old request and pausing an estimate restores its source", async t => {
  const { frames, play, snapshot, initial, worker } = await playback(t);
  play.onclick();
  const old = frames[1], queuedLoad = old.onload;
  play.onclick();
  play.onclick();
  assert.equal(frames[2].url, old.url);
  queuedLoad();
  await flush();
  assert.deepEqual(snapshot(), initial);
  assert.equal(play["aria-pressed"], "true");
  frames[2].onload();
  await flush();
  worker().onmessage({ data: new Uint8ClampedArray(4 * 320 * 202) });
  assert.match(snapshot()[1], /^Odhad pohybu/);
  play.onclick();
  await flush();
  assert.deepEqual(snapshot(), initial);
  assert.equal(worker(), null);
  play.onclick();
  frames[3].onload();
  await flush();
  worker().onmessage({ data: null }); // No match. Resume with the exact next original.
  await flush();
  play.onclick();
  assert.equal(snapshot()[0], frames[3]);
  assert.equal(snapshot()[3], "1");
});

test("pause restores a reduced-motion source without overriding a later manual selection", async t => {
  const { frames, play, slider, snapshot, initial } = await playback(t, true);
  play.onclick();
  frames[1].onload();
  play.onclick(); // The load resolved, but its continuation has not yet run.
  await flush();
  assert.deepEqual(snapshot(), initial);
  play.onclick();
  slider.value = "2";
  slider.oninput();
  frames[2].onload?.();
  frames[3].onload();
  await flush();
  assert.equal(snapshot()[0], frames[3]);
  assert.equal(slider.value, "2");
});

test("reloading GDPS restores estimates after a temporary CORS failure", async t => {
  const { frames, play, slider, reload, snapshot, initial, worker } = await playback(t);
  play.onclick();
  assert.equal(frames[1].crossOrigin, "anonymous");
  frames[1].onerror(); // The retry without CORS succeeds, so canvas access is off.
  frames[1].onload();
  await flush();
  play.onclick();
  assert.equal(snapshot()[0], frames[1]);
  assert.equal(snapshot()[3], "1");
  slider.value = "2";
  slider.oninput();
  assert.notEqual(frames.at(-1).crossOrigin, "anonymous"); // Do not repeat a failing CORS request per frame.
  frames.at(-1).onload();
  await flush();

  reload.onclick();
  await flush();
  const first = frames.at(-1);
  assert.equal(first.crossOrigin, "anonymous");
  first.onload();
  await flush();
  assert.equal(snapshot()[0], first);
  assert.deepEqual(snapshot().slice(1), initial.slice(1));
  assert.equal(play["aria-pressed"], "false");
  play.onclick();
  frames.at(-1).onload();
  await flush();
  worker().onmessage({ data: new Uint8ClampedArray(4 * 320 * 202) });
  assert.match(snapshot()[1], /^Odhad pohybu/);
  play.onclick();
  await flush();
  assert.equal(snapshot()[0], first);
  assert.deepEqual(snapshot().slice(1), initial.slice(1));
});

function engine(w, h) {
  return createKernel(new WebAssembly.Instance(module).exports, w, h);
}

function cell(w, h, cx, cy, radius = 12) {
  const data = new Uint8ClampedArray(4 * w * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const d = Math.hypot(x - cx, y - cy);
      if (d > radius) continue;
      data.set([21, 100, Math.trunc(200 - d), 255], 4 * (y * w + x));
    }
  }
  return data;
}

test("only consecutive forward GDPS frames support motion", () => {
  const hour = 3600000, first = Date.UTC(2026, 11, 26, 18);
  assert.equal(adjacentForecast("model", first, first + hour, false), true);
  assert.equal(adjacentForecast("model", first, first + hour, true), false);
  assert.equal(adjacentForecast("obs", first, first + hour, false), false);
  for (const gap of [-hour, 0, 300000, 2 * hour]) {
    assert.equal(adjacentForecast("model", first, first + gap, false), false);
  }
  assert.equal(adjacentForecast("model", 0, hour, false), false);
});

test("shared Wasm kernel keeps the endpoints and moves a cell without duplicates", () => {
  assert.deepEqual(WebAssembly.Module.imports(module), []);
  const w = 320, h = 202, kernel = engine(w, h);
  const a = cell(w, h, 60, 96), b = cell(w, h, 120, 96);
  assert.equal(kernel.render(.5), null);
  assert.equal(kernel.match(a, b), true);
  assert.deepEqual(kernel.render(0), a);
  assert.deepEqual(kernel.render(1), b);
  for (const t of [.25, .5, .75]) {
    const data = kernel.render(t);
    const alpha = x => data[(96 * w + x) * 4 + 3];
    assert.equal(alpha(60 + 60 * t), 255);
    assert.equal(alpha(60), 0);
    assert.equal(alpha(120), 0);
  }
  assert.equal(kernel.render(NaN), null);
  assert.equal(kernel.render(-.1), null);
});

test("a missing or unreliable pair never reuses a previous estimate", () => {
  const w = 128, h = 96, kernel = engine(w, h);
  const a = cell(w, h, 40, 48), b = cell(w, h, 72, 48);
  for (const first of [b, new Uint8ClampedArray(b.length), a.subarray(4), null]) {
    assert.equal(kernel.match(a, b), true);
    assert.equal(kernel.match(first, b), false);
    assert.equal(kernel.render(.5), null);
  }
  assert.throws(() => engine(641, 1), RangeError);
});

test("three translucent frames match the original Android renderer in RGBA order", () => {
  const w = 319, h = 201, kernel = engine(w, h);
  function circle(cx) {
    const data = new Uint8ClampedArray(4 * w * h);
    for (let i = 0; i < w * h; i++) {
      const d = (i % w - cx) ** 2 + (Math.floor(i / w) - 94) ** 2;
      if (d < 624) data.set([40, 90, 192, 255 - Math.floor(d / 3)], i * 4);
    }
    return data;
  }
  const first = circle(94), last = circle(135);
  assert.equal(kernel.match(first, last), true);
  const hash = createHash("sha256");
  for (const t of [.25, .5, .75]) hash.update(kernel.render(t));
  // RadarInterpolation.kt at bd7400b, same fixture as RadarBloodTest.
  assert.equal(hash.digest("hex"), "9ddc17d3fb88d64b678744b3fc25f7462b1f8ee5beca96afdb808c19d0817d0f");
});

test("the classic worker resolves its module under the site subpath and reuses the field", async () => {
  const messages = [], requests = [];
  const self = {
    location: new URL("https://example.org/weather/app/radar-worker.js?v=4"),
    postMessage: (value) => messages.push(value),
  };
  const fetch = async url => { requests.push(url.href); return new Response(binary); };
  const source = await readFile(new URL("./radar-worker.js", import.meta.url), "utf8");
  runInNewContext(source, { self, fetch, URL, Uint8ClampedArray });
  const first = cell(320, 202, 60, 96), last = cell(320, 202, 120, 96);
  await self.onmessage({ data: { first, last, progress: .5 } });
  await self.onmessage({ data: { progress: 1 } });
  await self.onmessage({ data: { first, last: first, progress: .5 } });
  assert.deepEqual(requests, ["https://example.org/weather/app/radar.wasm?v=4"]);
  assert.equal(messages[0][(96 * 320 + 90) * 4 + 3], 255);
  assert.deepEqual(messages[1], last);
  assert.equal(messages[2], null);
});

import { lightningFresh, lightningStart, setupLightning, setupLiveMap } from "./lightning.mjs";

test("live map connects only on demand and drops its frame when hidden or offline", async t => {
  const { get } = await playback(t);
  const dialog = get("live-map"), body = get("live-content");
  dialog.showModal = () => { dialog.open = true; };
  dialog.close = () => { dialog.open = false; dialog.onclose(); };
  get("live-site").href = "https://map.blitzortung.org/";
  let hidden, offline, supported = true;
  document.addEventListener = (name, fn) => { if (name === "visibilitychange") hidden = fn; };
  globalThis.addEventListener = (name, fn) => { if (name === "offline") offline = fn; };
  document.createElement = tag => tag === "canvas"
    ? { getContext: () => supported && { getExtension: () => null } }
    : { setAttribute(key, value) { this[key] = value; } };
  setupLiveMap();
  assert.equal(body.firstElementChild, undefined);
  get("live-open").onclick();
  const original = body.firstElementChild;
  assert.equal(original.src, get("live-site").href);
  assert.equal(original.referrerPolicy, "no-referrer");
  assert.equal(original.sandbox, "allow-scripts allow-same-origin");
  get("live-reload").onclick();
  assert.notEqual(body.firstElementChild, original);
  document.hidden = true;
  hidden();
  assert.equal(dialog.open, false);
  assert.equal(body.firstElementChild, undefined);
  document.hidden = false;
  hidden();
  assert.equal(dialog.open, false);
  get("live-open").onclick();
  offline();
  assert.equal(body.firstElementChild, undefined);
  supported = false;
  get("live-open").onclick();
  assert.match(body.textContent, /WebGL/);
  assert.equal(body.firstElementChild, undefined);
  get("live-close").onclick();
  assert.equal(dialog.open, false);
});

function holdRainRequests(get) {
  const dialog = get("live-map"), rain = [];
  dialog.showModal = () => { dialog.open = true; };
  dialog.close = () => { dialog.open = false; dialog.onclose(); };
  globalThis.Image = class extends Image {
    set src(url) {
      if (!url.includes("pacz2gmaps3")) return;
      this.naturalWidth = 680;
      this.naturalHeight = 460;
      rain.push(this);
    }
  };
  return rain;
}

test("seeking through observations cancels a superseded radar image", async t => {
  const { get, slider, snapshot } = await playback(t);
  const rain = holdRainRequests(get);
  get("observed").onclick();
  rain[0].onload();
  await flush();
  slider.value = "11";
  slider.oninput();
  slider.value = "10";
  slider.oninput();
  assert.equal(rain[1].srcRemoved, true);
  rain[2].onload();
  await flush();
  assert.equal(snapshot()[0], rain[2]);
  assert.equal(slider.value, "10");
});

test("opening Live during the first radar request stops fallback downloads and resumes on Back", async t => {
  const { get, snapshot } = await playback(t);
  const rain = holdRainRequests(get);
  get("lightning").onclick();
  get("live-open").onclick();
  const cancelled = rain[0].onerror === null;
  rain[0].onerror?.();
  await flush();
  const countWhileLive = rain.length;
  get("live-close").onclick();
  rain[1].onload();
  await flush();
  get("lightning").onclick();
  assert.equal(cancelled, true);
  assert.equal(countWhileLive, 1);
  assert.equal(snapshot()[0], rain[1]);
});

test("reconnecting with Live open waits for Back before fetching rain", async t => {
  const { get, events, snapshot } = await playback(t);
  const rain = holdRainRequests(get);
  navigator.onLine = false;
  events.dispatchEvent(new Event("offline"));
  get("lightning").onclick();
  get("live-open").onclick();
  navigator.onLine = true;
  events.dispatchEvent(new Event("online"));
  const countWhileLive = rain.length;
  get("live-close").onclick();
  rain[0].onload();
  await flush();
  get("lightning").onclick();
  assert.equal(countWhileLive, 0);
  assert.equal(rain.length, 1);
  assert.equal(snapshot()[0], rain[0]);
});

test("the live view pauses lightning and rain requests until the radar is visible again", async t => {
  const { get } = await playback(t);
  const dialog = get("live-map"), rain = [];
  dialog.showModal = () => { dialog.open = true; };
  dialog.close = () => { dialog.open = false; dialog.onclose(); };
  const stop = setupLightning("bounds", String, null, () => {}, signal => rain.push(signal));
  get("lightning").onclick();
  assert.equal(rain.length, 1);
  get("live-open").onclick();
  assert.equal(rain[0].aborted, true);
  get("live-reload").onclick();
  assert.equal(rain.length, 1);
  get("live-close").onclick();
  assert.equal(rain.length, 2);
  assert.equal(rain[1].aborted, false);
  get("live-open").onclick();
  stop();
  assert.equal(dialog.open, false);
  assert.equal(rain[1].aborted, true);
  assert.equal(rain.length, 2);
});

function lightningCatalog(start, cadence = "PT5M") {
  const stamp = new Date(start).toISOString();
  const attrs = { name:"time", units:"ISO8601", default:stamp };
  const time = { textContent:stamp+"/"+stamp+"/"+cadence, getAttribute:key=>attrs[key] };
  const layer = name => ({
    children:[{ localName:"Name", textContent:name }],
    querySelector:selector=>selector === 'Dimension[name="time"]' ? time : null,
  });
  return { querySelectorAll:()=>[layer("clouds"), layer("li_afa")] };
}

test("lightning covers a completed five-minute interval and expires after 20 minutes", () => {
  const start = Date.UTC(2026, 11, 26, 18, 5);
  assert.equal(lightningStart(lightningCatalog(start)), start);
  assert.throws(() => lightningStart(lightningCatalog(start + 1000)));
  assert.throws(() => lightningStart(lightningCatalog(start, "PT10M")));
  assert.equal(lightningFresh(start, start + 299999), false);
  assert.equal(lightningFresh(start, start + 300000), true);
  assert.equal(lightningFresh(start, start + 1499999), true);
  assert.equal(lightningFresh(start, start + 1500000), false);
});

test("live rain catches up without blanking and lightning never retries an opaque image", async t => {
  const { get, snapshot, slider } = await playback(t);
  const now = Math.floor(Date.now()/300000)*300000 + 90000;
  let clock = now;
  t.mock.method(Date, "now", () => clock);
  const timers = [];
  const schedule = globalThis.setTimeout;
  t.mock.method(globalThis, "setTimeout", (fn, delay, ...args) =>
    delay === 120000 ? (timers.push(fn), undefined) : schedule(fn, delay, ...args));
  globalThis.DOMParser = class {
    parseFromString() { return lightningCatalog(now - 690000); }
  };
  const rain = [], flashes = [];
  globalThis.Image = class extends Image {
    set src(url) {
      this.url = url;
      if (url.includes("layers=li_afa")) flashes.push(this);
      else if (url.includes("pacz2gmaps3")) {
        this.naturalWidth = 680;
        this.naturalHeight = 460;
        rain.push(this);
      }
    }
  };
  get("lightning").onclick();
  rain[0].onload();
  await flush();
  assert.equal(snapshot()[0], rain[0]);
  flashes[0].onerror();
  await flush();
  assert.equal(flashes.length, 1);
  assert.equal(flashes[0].crossOrigin, "anonymous");

  clock += 300000;
  timers.shift()();
  await flush();
  assert.equal(snapshot()[0], rain[0]);
  rain[1].onload();
  flashes[1].onerror();
  await flush();
  assert.equal(snapshot()[0], rain[1]);
  assert.notEqual(rain[0].url, rain[1].url);

  clock += 300000;
  timers.shift()();
  await flush();
  slider.value = "11";
  slider.oninput();
  assert.equal(rain[2].onload, null);
  rain[3].onload();
  await flush();
  assert.equal(snapshot()[0], rain[3]);
  assert.equal(get("lightning-info").hidden, true);
});

test("lightning rejects unreadable images, recovers, and cancels late responses", async t => {
  const start = Math.floor(Date.now() / 300000) * 300000 - 600000;
  const elements = new Map();
  const get = id => {
    if (!elements.has(id)) elements.set(id, { setAttribute(key,v) { this[key]=v; } });
    return elements.get(id);
  };
  let published = start, refresh;
  const schedule = globalThis.setTimeout;
  t.mock.method(globalThis, "setTimeout", (fn, delay, ...args) =>
    delay === 120000 ? (refresh = fn, undefined) : schedule(fn, delay, ...args));
  const globals = {
    document:{getElementById:get, addEventListener() {}}, Path2D:class {},
    navigator:{onLine:true}, addEventListener() {},
    DOMParser:class { parseFromString() { return lightningCatalog(published); } },
    fetch:async () => ({ok:true, text:async () => "<catalog/>"}),
  };
  for (const [key, value] of Object.entries(globals)) {
    const saved = Object.getOwnPropertyDescriptor(globalThis,key);
    Object.defineProperty(globalThis,key,{configurable:true,value});
    t.after(() => saved ? Object.defineProperty(globalThis,key,saved) : delete globalThis[key]);
  }
  let finish, signal, url, latest = 0;
  const picture = (src, width, height, cors, token) => {
    assert.equal(cors, "required");
    url = src;
    signal = token;
    return new Promise(resolve => { finish = resolve; });
  };
  let rainSignal;
  const stop = setupLightning("1,2,3,4", String, picture, () => latest++, token => { rainSignal = token; });
  t.after(stop);
  assert.equal(latest, 0);
  get("lightning").onclick();
  await flush();
  assert.equal(latest, 1);
  assert.ok(url.endsWith("&time=" + new Date(start).toISOString()));
  let draws = 0;
  let fallback;
  get("flashes").after = image => { fallback = image; };
  get("flashes").getContext = () => ({
    fillRect() {}, clearRect() {}, drawImage() { draws++; },
    getImageData: (x,y,w) => ({ data:w===2 ? [18,52,86,255,0,0,0,0] : new Uint8ClampedArray(598 * 378 * 4) }),
  });
  finish({crossOrigin:null});
  await flush();
  assert.equal(draws, 0);
  assert.match(get("lightning-status").textContent, /nepodařilo/);
  stop();
  get("lightning").onclick();
  await flush();
  finish({crossOrigin:"anonymous"});
  await flush();
  assert.equal(draws, 1);
  assert.match(get("lightning-status").textContent, /EUMETSAT/);
  const measured = get("lightning-status").textContent;
  for (published of [start-300000, start-1800000, start+900000]) {
    const lastImage = finish;
    await refresh();
    assert.equal(finish, lastImage);
    assert.equal(get("lightning-status").textContent, measured);
  }
  published = start;
  stop();
  get("lightning").onclick();
  await flush();
  get("flashes").getContext = () => ({
    fillRect() {}, clearRect() {}, drawImage() {},
    getImageData: () => ({data:[18,52,86,255,0,0,0,0]}),
  });
  finish({crossOrigin:"anonymous", remove() { fallback = null; }});
  await flush();
  assert.equal(fallback.className, "lightning-raster");
  assert.match(get("lightning-status").textContent, /Družicový/);
  stop();
  assert.equal(fallback, null);
  const hits = [];
  const pixels = new Uint8ClampedArray(598 * 378 * 4);
  for (const [x,y] of [[11,11],[13,13],[597,377]]) pixels[(y*598+x)*4+3]=255;
  get("flashes").getContext = () => ({
    fillRect() {}, clearRect() {}, drawImage() {}, save() {}, restore() {}, stroke() {}, fill() {},
    translate(x,y) { hits.push([x,y]); },
    getImageData: (x,y,w) => ({data:w===2 ? [18,52,86,255,0,0,0,0] : pixels}),
  });
  get("lightning").onclick();
  await flush();
  finish({crossOrigin:"anonymous"});
  await flush();
  assert.deepEqual(hits, [[13,13],[597,377]]);
  assert.equal(get("flashes").hidden, false);
  assert.match(get("lightning-status").textContent, /Oblasti/);
  stop();
  get("lightning").onclick();
  await flush();
  stop();
  assert.equal(signal.aborted, true);
  assert.equal(rainSignal.aborted, true);
  finish({crossOrigin:"anonymous"});
  await flush();
  assert.equal(draws, 1);
  assert.equal(get("flashes").hidden, true);
  assert.equal(get("lightning-status").textContent, "");
  assert.equal(get("lightning")["aria-pressed"], "false");
});
