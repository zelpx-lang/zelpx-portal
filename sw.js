const CACHE="zelpx-app-shell-v1";
const SHELL=["/app","/manifest.webmanifest","/icons/zelpx-192.svg","/icons/zelpx-512.svg"];
self.addEventListener("install",event=>{event.waitUntil(caches.open(CACHE).then(cache=>cache.addAll(SHELL)).then(()=>self.skipWaiting()))});
self.addEventListener("activate",event=>{event.waitUntil(caches.keys().then(keys=>Promise.all(keys.filter(key=>key!==CACHE).map(key=>caches.delete(key)))).then(()=>self.clients.claim()))});
self.addEventListener("fetch",event=>{const request=event.request;if(request.method!=="GET")return;const url=new URL(request.url);if(url.origin!==self.location.origin)return;if(url.pathname==="/customer"||url.pathname==="/contractor"||url.pathname.startsWith("/admin"))return;if(request.mode==="navigate"){event.respondWith(fetch(request).catch(()=>caches.match("/app")));return}event.respondWith(caches.match(request).then(cached=>cached||fetch(request))) });
