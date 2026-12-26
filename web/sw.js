const root = new URL(self.registration.scope);
const prefix = "selia-weather-shell:"+root.pathname+":";
const name = prefix+"v6-rainreel";
const paths = ["./","./index.html","./style.css?v=5","./app.mjs?v=6-rainreel","./core.mjs?v=5.1",
  "./radar.mjs?v=5","./lightning.mjs?v=5","./radar-animation.mjs?v=4","./icon.svg","./icon.png","./manifest.webmanifest"].map(p=>new URL(p,root).href);
const pages = ["./","./index.html","./start.html"].map(p=>new URL(p,root).pathname);

self.addEventListener("install",event=>event.waitUntil((async()=>{
  const shell = await caches.open(name);
  // A fresh worker must never adopt cached scripts from the old automatic location flow.
  await shell.addAll(paths.map(url=>new Request(url,{cache:"reload"})));
  await self.skipWaiting();
})()));

self.addEventListener("activate",event=>event.waitUntil((async()=>{
  const keys = await caches.keys();
  await Promise.all(keys.filter(k=>k.startsWith(prefix) && k!==name).map(k=>caches.delete(k)));
  await self.clients.claim();
})()));

self.addEventListener("fetch",event=>{
  const request = event.request, url = new URL(request.url);
  if (request.method!=="GET" || url.origin!==root.origin || !url.pathname.startsWith(root.pathname)) return;
  const page = request.mode==="navigate" && pages.includes(url.pathname);
  if (!page && !paths.includes(url.href)) return;
  event.respondWith((async()=>{
    const shell = await caches.open(name);
    return await shell.match(page ? new URL("index.html",root).href : request) ?? fetch(request);
  })());
});
