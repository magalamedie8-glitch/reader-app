// Picking words with a dragged rectangle. Pure functions, no page access.
// The Android bubble uses the same rules (Select.kt), so both behave alike.
import { clean } from "./ocr.js";

/** Two points -> a rectangle {x0,y0,x1,y1}. */
export function normRect(a, b) {
  return { x0: Math.min(a.x, b.x), y0: Math.min(a.y, b.y), x1: Math.max(a.x, b.x), y1: Math.max(a.y, b.y) };
}

/** Share (0..1) of the box that lies inside the rectangle. */
export function coverage(rect, box) {
  const ix = Math.min(rect.x1, box.x1) - Math.max(rect.x0, box.x0);
  const iy = Math.min(rect.y1, box.y1) - Math.max(rect.y0, box.y0);
  if (ix <= 0 || iy <= 0) return 0;
  const area = (box.x1 - box.x0) * (box.y1 - box.y0);
  return area > 0 ? (ix * iy) / area : 0;
}

/** Indices of the words that are at least half inside the rectangle. */
export function pickWords(words, rect, min = 0.5) {
  const out = new Set();
  words.forEach((w, i) => { if (coverage(rect, w.bbox) >= min) out.add(i); });
  return out;
}

/** The word under a tap (slop = extra pixels around each word), or -1. */
export function hitWord(words, x, y, slop = 0) {
  let best = -1, bestD = Infinity;
  words.forEach((w, i) => {
    const b = w.bbox;
    if (x >= b.x0 - slop && x <= b.x1 + slop && y >= b.y0 - slop && y <= b.y1 + slop) {
      const d = Math.hypot((b.x0 + b.x1) / 2 - x, (b.y0 + b.y1) / 2 - y);
      if (d < bestD) { bestD = d; best = i; }
    }
  });
  return best;
}

/** The chosen words as reading text, in page order, with line wraps joined. */
export function textOf(words, indices) {
  const chosen = [...indices].sort((a, b) => a - b).map((i) => words[i]);
  const lines = new Map();
  for (const w of chosen) {
    if (!lines.has(w.line)) lines.set(w.line, []);
    lines.get(w.line).push(w.text);
  }
  const text = [...lines.entries()].sort((a, b) => a[0] - b[0]).map(([, t]) => t.join(" ")).join("\n");
  return clean(text);
}
