// Turns a PDF into a book on the phone, using the copy of PDF.js in vendor/ (no download).
const PAGES_PER_PART = 10;

/** One page's text pieces -> text with paragraphs; larger lettering is a heading. */
export function pageText(items) {
  const lines = [];
  let cur = null;
  for (const it of items) {
    if (!it.str.trim()) { if (cur) cur.text += " "; continue; }
    const y = it.transform[5], h = it.height || Math.abs(it.transform[3]);
    if (!cur || Math.abs(cur.y - y) > h * 0.5) lines.push((cur = { y, h, text: "" }));
    cur.text += it.str;
  }
  const sizes = lines.map((l) => l.h).sort((a, b) => a - b);
  const usual = sizes[Math.floor(sizes.length / 2)] || 10;
  let out = "", prev = null;
  for (const l of lines) {
    const text = l.text.replace(/\s+/g, " ").trim();
    if (!text || /^\d{1,4}$/.test(text)) continue;            // page numbers
    const heading = l.h > usual * 1.15;
    if (prev) {
      if (prev.heading && !heading) out += "\n\n";
      else if (prev.heading !== heading || Math.abs(prev.y - l.y) > l.h * 1.8) out += "\n";
      else if (out.endsWith("-")) out = out.slice(0, -1);
      else out += " ";
    }
    out += text;
    prev = { y: l.y, heading };
  }
  return out;
}

/** blob -> { title, chapters }, in parts of ten pages. Scanned pages have no text, so they give nothing. */
export async function openPdf(blob) {
  const pdfjs = await import("./vendor/pdf.min.js");
  pdfjs.GlobalWorkerOptions.workerSrc = new URL("./vendor/pdf.worker.min.js", import.meta.url).href;
  const doc = await pdfjs.getDocument({ data: new Uint8Array(await blob.arrayBuffer()), isEvalSupported: false }).promise;
  const chapters = [];
  let part = [];
  for (let n = 1; n <= doc.numPages; n++) {
    const text = pageText((await (await doc.getPage(n)).getTextContent()).items);
    if (text) part.push(text);
    if (n % PAGES_PER_PART === 0 || n === doc.numPages) {
      const first = n - ((n - 1) % PAGES_PER_PART);
      if (part.length) chapters.push({ name: `Pages ${first} to ${n}`, text: part.join("\n") });
      part = [];
    }
  }
  const meta = await doc.getMetadata().catch(() => null);
  const named = meta?.info?.Title?.trim();
  const title = (named && !/^untitled/i.test(named) ? named : "") || blob.name?.replace(/\.pdf$/i, "") || `PDF, ${doc.numPages} pages`;
  await doc.destroy();
  return { title, chapters };
}
