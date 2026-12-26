// Makes MagCrop work offline. The build fills in the version and the list of files.
"use strict";

const CACHE = "magcrop-VERSION";
const FILES = [/* files */];

self.addEventListener("install", (event) => {
    // Bypass the HTTP cache, so that files of two versions never mix.
    const requests = FILES.map((file) => new Request(file, { cache: "reload" }));
    event.waitUntil(caches.open(CACHE).then((cache) => cache.addAll(requests)));
});

self.addEventListener("activate", (event) => {
    event.waitUntil((async () => {
        for (const name of await caches.keys()) {
            if (name.startsWith("magcrop-") && name !== CACHE) await caches.delete(name);
        }
        await self.clients.claim();
    })());
});

self.addEventListener("fetch", (event) => {
    if (event.request.method !== "GET") return;
    event.respondWith((async () => {
        const cache = await caches.open(CACHE);
        const wanted = event.request.mode === "navigate" ? "index.html" : event.request;
        return await cache.match(wanted) ?? fetch(event.request);
    })());
});
