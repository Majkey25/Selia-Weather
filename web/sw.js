const root=new URL(self.registration.scope),prefix="selia-weather-shell:"+root.pathname+":",name=prefix+"v2";
const paths=["./","./index.html","./style.css","./app.mjs","./core.mjs","./radar.mjs","./icon.svg","./icon.png","./manifest.webmanifest"].map(p=>new URL(p,root).href);
self.addEventListener("install",e=>e.waitUntil(caches.open(name).then(c=>c.addAll(paths)).then(()=>self.skipWaiting())));
self.addEventListener("activate",e=>e.waitUntil(caches.keys().then(keys=>Promise.all(keys.filter(k=>k.startsWith(prefix)&&k!==name).map(k=>caches.delete(k)))).then(()=>self.clients.claim())));
self.addEventListener("fetch",e=>{const url=new URL(e.request.url);if(e.request.method!=="GET"||url.origin!==root.origin||!url.pathname.startsWith(root.pathname))return;
if(e.request.mode==="navigate"&&(url.pathname===root.pathname||url.pathname===new URL("index.html",root).pathname)){e.respondWith(caches.open(name).then(async c=>(await c.match(new URL("./index.html",root).href))??fetch(e.request)));return}
if(paths.includes(url.href))e.respondWith(caches.open(name).then(async c=>(await c.match(e.request))??fetch(e.request)));});
