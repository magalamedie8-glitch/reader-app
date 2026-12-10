// Loads a helper script the first time it is needed. Reader starts and works with no internet;
// only link reading and the browser's photo reading need these, and only when used.
const loaded = new Map();

export function loadScript(src) {
  if (loaded.has(src)) return loaded.get(src);
  const p = new Promise((resolve, reject) => {
    const s = document.createElement("script");
    s.crossOrigin = "anonymous";   // lets the service worker keep a copy for offline use
    s.src = src;
    s.onload = () => resolve();
    s.onerror = () => { loaded.delete(src); reject(new Error("Could not load " + src)); };
    document.head.append(s);
  });
  loaded.set(src, p);
  return p;
}

export const TESSERACT_URL = "https://cdn.jsdelivr.net/npm/tesseract.js@5.1.1/dist/tesseract.min.js";
export const READABILITY_URL = "https://cdn.jsdelivr.net/npm/@mozilla/readability@0.5.0/Readability.js";