// Keeps the app's own files so Reader opens without a connection. Network first, so updates show up at once.
const CACHE = "reader-v8";
const CDN = "reader-cdn-v1";
const SHELL = [
  "./", "index.html", "style.css", "app.js", "ocr.js", "speaker.js", "select.js", "article.js", "lazy.js", "speech.js", "epub.js", "voice-recorder.html", "pdfbook.js", "vendor/pdf.min.js", "vendor/pdf.worker.min.js",
  "privacy.html", "manifest.webmanifest", "icons/icon-192.png", "icons/icon-512.png",
];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE && k !== CDN).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (e) => {
  const req = e.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  if (url.hostname === "cdn.jsdelivr.net") {              // helper scripts and language data: keep them after first use
    e.respondWith(caches.open(CDN).then(async (c) => {
      const hit = await c.match(req);
      const net = fetch(req).then((r) => { if (r.ok) c.put(req, r.clone()); return r; }).catch(() => hit);
      return hit || net;
    }));
    return;
  }
  if (url.origin !== location.origin) return;
  const key = url.origin + url.pathname;                 // ignore ?text=... from the share sheet
  e.respondWith(
    fetch(req)
      .then((res) => {
        if (res.ok) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(key, copy)); }
        return res;
      })
      .catch(() => caches.match(key).then((r) => r || caches.match("./")))
  );
});