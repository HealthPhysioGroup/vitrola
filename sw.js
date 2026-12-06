// Vitrola — guarda o próprio app no aparelho para abrir sem internet.
// As músicas baixadas ficam no IndexedDB (não passam por aqui).
const V = 'vitrola-v8';
const FILES = ['./', './index.html', './config.js', './jsmediatags.min.js', './tidy.js', './manifest.webmanifest', './icon-192.png', './icon-512.png', './apple-touch-icon.png'];
const FONT_HOSTS = ['fonts.googleapis.com', 'fonts.gstatic.com'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(V).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== V).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request, url = new URL(req.url);
  if (req.method !== 'GET') return;
  const own = url.origin === location.origin, font = FONT_HOSTS.includes(url.hostname);
  if (!own && !font) return; // banco de dados e arquivos de música: sempre direto pela rede
  const key = req.mode === 'navigate' ? './index.html' : req;
  e.respondWith(caches.open(V).then(async c => {
    const hit = await c.match(key, { ignoreSearch: own });
    const net = fetch(req).then(res => {
      if (res.ok || res.type === 'opaque') c.put(key, res.clone());
      return res;
    }).catch(() => hit || Response.error());
    return hit || net;
  }));
});
