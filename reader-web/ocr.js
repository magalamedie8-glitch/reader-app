// On-device text detection in the browser (port of Ocr.kt).
// Tesseract.js is loaded on first use and exposes the global `Tesseract`.

import { loadScript, TESSERACT_URL } from "./lazy.js";

// Language data to try for each app language, best first.
// Luganda ("lug") may not be available in every Tesseract data set, so English is the fallback.
const OCR_LANGS = {
  lg:  ["lug+eng", "eng"],
  xog: ["lug+eng", "eng"],
  sw:  ["swa+eng", "eng"],
  en:  ["eng"],
};

const workers = new Map();
let onProgress = () => {};

async function getWorker(spec) {
  if (workers.has(spec)) return workers.get(spec);
  const p = Tesseract.createWorker(spec, 1, {
    logger: (m) => {
      if (m.status === "recognizing text") onProgress(m.progress);
      else onProgress(null, m.status);   // downloading language data, initializing...
    },
  });
  workers.set(spec, p);
  try { return await p; }
  catch (e) { workers.delete(spec); throw e; }
}

// Shrink very large photos: much faster, and no loss in accuracy for normal text.
async function toCanvas(file, maxSide = 2200) {
  const bmp = await createImageBitmap(file, { imageOrientation: "from-image" });
  const scale = Math.min(1, maxSide / Math.max(bmp.width, bmp.height));
  const c = document.createElement("canvas");
  c.width = Math.round(bmp.width * scale);
  c.height = Math.round(bmp.height * scale);
  c.getContext("2d").drawImage(bmp, 0, 0, c.width, c.height);
  bmp.close?.();
  return c;
}

// Join hard line-wraps inside paragraphs so speech flows naturally.
export function clean(s) {
  return s
    .replace(/-\n/g, "")
    .replace(/([^.!?:\n])\n/g, "$1 ")
    .replace(/[ \t]+/g, " ")
    .trim();
}

// Every recognised word with its box (in canvas pixels) and the line it belongs to.
function collectWords(data) {
  const lines = data.lines && data.lines.length
    ? data.lines
    : (data.blocks || []).flatMap((b) => (b.paragraphs || []).flatMap((p) => p.lines || []));
  const out = [];
  lines.forEach((ln, li) => {
    (ln.words || []).forEach((w) => {
      const text = (w.text || "").trim();
      if (text && w.bbox && (w.confidence == null || w.confidence >= 25)) out.push({ text, bbox: w.bbox, line: li });
    });
  });
  // The browser reader gives no paragraphs: a wide gap between lines starts a new one.
  let block = 0;
  out.forEach((w, i) => {
    const prev = out[i - 1];
    if (prev && w.line !== prev.line && w.bbox.y0 - prev.bbox.y1 > 0.8 * (prev.bbox.y1 - prev.bbox.y0)) block++;
    w.block = block;
  });
  return out;
}

// Inside the Android app the phone reads the picture itself (ML Kit), with no download.
const pending = new Map();
let count = 0;
function nativeWords(native, canvas) {
  window.onOcr = (id, ok, payload) => {
    const p = pending.get(id);
    if (!p) return;
    pending.delete(id);
    if (ok) p.resolve(JSON.parse(payload)); else p.reject(new Error(payload));
  };
  return new Promise((resolve, reject) => {
    const id = String(++count);
    pending.set(id, { resolve, reject });
    native.ocrImage(id, canvas.toDataURL("image/jpeg", 0.92).split(",")[1]);
    setTimeout(() => { if (pending.delete(id)) reject(new Error("Reading the picture took too long.")); }, 30000);
  });
}

// Words -> text: a new line for each new paragraph.
export function joinWords(words) {
  let out = "";
  words.forEach((w, i) => {
    const prev = words[i - 1];
    if (prev) {
      if (w.block !== prev.block) out += "\n";
      else if (w.line !== prev.line && out.endsWith("-")) out = out.slice(0, -1);
      else out += " ";
    }
    out += w.text;
  });
  return out;
}

/**
 * file: a File/Blob from the camera, gallery or screen capture.
 * lang: "lg" | "xog" | "sw" | "en"
 * progress(fraction | null, statusText)
 * Returns { canvas, words, text }: the picture that was read, each word with its box, and all the text.
 */
export async function readLines(file, lang, progress = () => {}) {
  onProgress = progress;
  const canvas = await toCanvas(file);
  const native = globalThis.window?.ReaderNative;
  if (native?.ocrImage) {
    const words = await nativeWords(native, canvas);
    return { canvas, words, text: joinWords(words) };
  }
  await loadScript(TESSERACT_URL);
  let lastError;
  for (const spec of OCR_LANGS[lang] || ["eng"]) {
    try {
      const worker = await getWorker(spec);
      const { data } = await worker.recognize(canvas);
      return { canvas, words: collectWords(data), text: clean(data.text || "") };
    } catch (e) {
      lastError = e;
      console.warn("OCR failed for", spec, e);
    }
  }
  throw lastError || new Error("OCR failed");
}

/** Just the text (kept for simple callers). */
export async function readImage(file, lang, progress) {
  return (await readLines(file, lang, progress)).text;
}
