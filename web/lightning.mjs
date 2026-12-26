// Meteosat LI reports illuminated cloud areas, not individual ground strikes.
const service = "https://view.eumetsat.int/geoserver/mtg_fd/ows?service=WMS&version=1.3.0";
const step = 300000;
const width = 598, height = 378;

export function lightningStart(doc) {
  const children = (node, tag) => [...node.children].filter(n => n.localName.toLowerCase() === tag.toLowerCase());
  const layers = Array.from(doc.querySelectorAll("Layer"));
  const layer = layers.find(n => children(n, "Name")[0]?.textContent.trim() === "li_afa");
  if (!layer) throw Error("No lightning layer");
  const dim = layer.querySelector('Dimension[name="time"]');
  const start = Date.parse(dim?.getAttribute("default") || "");
  const period = dim?.textContent.trim().split("/") || [];
  if (!Number.isFinite(start) || start % step || period.length !== 3 ||
      Date.parse(period[1]) !== start || period[2] !== "PT5M" || dim.getAttribute("units") !== "ISO8601") {
    throw Error("Unknown lightning interval");
  }
  return start;
}

export const lightningFresh = (start, now) => now >= start + step && now < start + 4 * step;

function paint(canvas, bitmap) {
  const ctx = canvas.getContext("2d");
  ctx.clearRect(0, 0, width, height);
  ctx.drawImage(bitmap, 0, 0);
  const pixels = ctx.getImageData(0, 0, width, height).data;
  const bolt = new Path2D("M2 -9 L-6 1 H-1 L-3 9 L6 -2 H1 Z");
  ctx.lineWidth = 2.7;
  ctx.lineJoin = "round";
  ctx.strokeStyle = "#241934";
  ctx.fillStyle = "#ffe253";
  let found = false;
  // Keep the footprint under the symbols. Select an actual lit pixel in each cell.
  for (let top = 0; top < height; top += 26) for (let left = 0; left < width; left += 26) {
    let best = Infinity, px, py;
    for (let y = top; y < Math.min(top + 26, height); y++) {
      for (let x = left; x < Math.min(left + 26, width); x++) {
        if (!pixels[(y * width + x) * 4 + 3]) continue;
        const d = (x - left - 13) ** 2 + (y - top - 13) ** 2;
        if (d < best) { best = d; px = x; py = y; }
      }
    }
    if (!Number.isFinite(best)) continue;
    found = true;
    ctx.save();
    ctx.translate(px, py);
    ctx.stroke(bolt);
    ctx.fill(bolt);
    ctx.restore();
  }
  return found;
}

export function setupLightning(box, timeOf, picture, showLatest) {
  const button = document.getElementById("lightning");
  const canvas = document.getElementById("flashes");
  const panel = document.getElementById("lightning-info");
  const status = document.getElementById("lightning-status");
  let enabled = false, current = null, refresh, expiry, request;

  function clear(message) {
    current = null;
    clearTimeout(expiry);
    canvas.hidden = true;
    status.textContent = message;
  }

  async function load() {
    if (!enabled || document.hidden) return;
    if (!navigator.onLine) { clear("Blesky nejsou dostupné offline."); return; }
    const ctl = new AbortController();
    request = ctl;
    const timeout = setTimeout(() => ctl.abort(), 18000);
    const options = {signal:ctl.signal, credentials:"omit", cache:"no-store", referrerPolicy:"no-referrer"};
    try {
      const index = await fetch(service + "&request=GetCapabilities", options);
      if (!index.ok) throw Error("Index");
      const xml = await index.text();
      if (xml.length > 131072 || /<!DOCTYPE|<!ENTITY/i.test(xml)) throw Error("XML");
      const start = lightningStart(new DOMParser().parseFromString(xml, "application/xml"));
      if (ctl.signal.aborted) throw Error("Cancelled");
      if (start === current && lightningFresh(start, Date.now())) return;
      if (!lightningFresh(start, Date.now())) { clear("Chybí čerstvé měření blesků."); return; }
      const url = service + "&request=GetMap&layers=li_afa&styles=mtg_li_afa&format=image/png" +
        "&transparent=true&crs=EPSG:3857&width=598&height=378&bbox=" + box +
        "&time=" + new Date(start).toISOString();
      const bitmap = await picture(url, width, height, true, ctl.signal);
      if (ctl.signal.aborted) throw Error("Cancelled");
      if (!lightningFresh(start, Date.now())) { clear("Chybí čerstvé měření blesků."); return; }
      // The precipitation renderer can fall back to opaque images. Drawing one here
      // would permanently prevent pixel reads, even on a later successful refresh.
      if (bitmap.crossOrigin !== "anonymous") throw Error("Lightning pixels unavailable");
      const detected = paint(canvas, bitmap);
      current = start;
      canvas.hidden = !detected;
      status.textContent = (detected ? "Oblasti s blesky" : "Bez zachycených blesků") +
        " · " + timeOf(start) + "–" + timeOf(start + step) + " · © EUMETSAT";
      clearTimeout(expiry);
      expiry = setTimeout(() => clear("Chybí čerstvé měření blesků."), start + 4 * step - Date.now());
    } catch {
      if (request === ctl) clear("Blesky se nepodařilo načíst. Zkusíme to znovu.");
    } finally {
      clearTimeout(timeout);
      if (request === ctl) refresh = setTimeout(load, 120000);
    }
  }

  function update(active) {
    enabled = active;
    request?.abort();
    request = null;
    clearTimeout(refresh);
    clear(active ? "Načítám blesky…" : "");
    panel.hidden = !active;
    button.setAttribute("aria-pressed", String(active));
    if (active) load();
  }
  button.onclick = () => {
    if (!enabled) showLatest();
    update(!enabled);
  };
  document.addEventListener("visibilitychange", () => { if (enabled) update(true); });
  addEventListener("offline", () => { if (enabled) update(true); });
  addEventListener("online", () => { if (enabled) update(true); });
  return () => { if (enabled) update(false); };
}
