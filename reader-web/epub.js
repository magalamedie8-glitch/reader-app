// Opens an EPUB on the phone: it is a zip of web pages. No downloads, so it works offline.
async function unzip(buf) {
  const v = new DataView(buf), bytes = new Uint8Array(buf), files = new Map();
  let end = buf.byteLength - 22;
  while (end >= 0 && v.getUint32(end, true) !== 0x06054b50) end--;
  if (end < 0) throw new Error("Not an EPUB file");
  let p = v.getUint32(end + 16, true);
  for (let n = v.getUint16(end + 10, true); n > 0; n--) {
    const method = v.getUint16(p + 10, true), size = v.getUint32(p + 20, true), local = v.getUint32(p + 42, true);
    const nameLen = v.getUint16(p + 28, true);
    const name = new TextDecoder().decode(bytes.subarray(p + 46, p + 46 + nameLen));
    const start = local + 30 + v.getUint16(local + 26, true) + v.getUint16(local + 28, true);
    files.set(name, { method, data: bytes.subarray(start, start + size) });
    p += 46 + nameLen + v.getUint16(p + 30, true) + v.getUint16(p + 32, true);
  }
  return async (name) => {
    const f = files.get(name);
    if (!f) return "";
    if (!f.method) return new TextDecoder().decode(f.data);
    return new Response(new Blob([f.data]).stream().pipeThrough(new DecompressionStream("deflate-raw"))).text();
  };
}

const norm = (s) => (s || "").replace(/\s+/g, " ").trim();
const BLOCKS = "h1,h2,h3,h4,h5,h6,p,li,blockquote,pre,div";

function chapterText(doc) {
  let out = "";
  // Only the innermost blocks, so nothing is read twice.
  for (const el of doc.querySelectorAll(BLOCKS)) {
    if (el.querySelector(BLOCKS)) continue;
    const t = norm(el.textContent);
    if (!t) continue;
    const heading = /^h[1-6]$/i.test(el.tagName);
    out += (/[.!?:;…"”’')]$/.test(t) ? t : t + ".") + (heading ? "\n\n" : "\n");
  }
  return out.trim();
}

/** blob -> { title, chapters: [{ name, text }] } */
export async function openEpub(blob, DP = globalThis.DOMParser) {
  const read = await unzip(await blob.arrayBuffer());
  const xml = (s, type = "application/xml") => new DP().parseFromString(s, type);
  const path = xml(await read("META-INF/container.xml")).querySelector("rootfile")?.getAttribute("full-path");
  if (!path) throw new Error("Not an EPUB file");
  const opf = xml(await read(path));
  const base = path.slice(0, path.lastIndexOf("/") + 1);
  const items = new Map([...opf.getElementsByTagName("item")].map((i) => [i.getAttribute("id"), i.getAttribute("href")]));
  const chapters = [];
  for (const ref of opf.getElementsByTagName("itemref")) {
    const href = items.get(ref.getAttribute("idref"));
    if (!href) continue;
    const file = new URL(href, "http://z/" + base).pathname.slice(1);
    const text = chapterText(xml(await read(decodeURIComponent(file)), "text/html"));
    if (text.length > 1) chapters.push({ name: text.split("\n")[0].slice(0, 60), text });
  }
  const title = norm((opf.getElementsByTagName("dc:title")[0])?.textContent) || "Book";
  return { title, chapters };
}

// The last book stays on the phone so it can be continued.
function db(mode, work) {
  return new Promise((resolve, reject) => {
    const open = indexedDB.open("reader-books", 1);
    open.onupgradeneeded = () => open.result.createObjectStore("books");
    open.onerror = () => reject(open.error);
    open.onsuccess = () => {
      const req = work(open.result.transaction("books", mode).objectStore("books"));
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    };
  });
}
export const keepBook = (book) => db("readwrite", (s) => s.put(book, "last"));
export const lastBook = () => db("readonly", (s) => s.get("last"));
