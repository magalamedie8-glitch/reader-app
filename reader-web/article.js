// Turning a share or a paste into something to read: a link becomes the article's clean text.
// Uses Mozilla's Readability (loaded by index.html) to drop menus, ads and comments.

const URL_RE = /https?:\/\/[^\s<>"')\]]+/i;

/** The first web address inside some text, without trailing punctuation. */
export function firstUrl(text) {
  const m = (text || "").match(URL_RE);
  return m ? m[0].replace(/[.,;:!?]+$/, "") : null;
}

/**
 * What is this? A link (with at most a short caption such as the page title) means "read that page";
 * anything longer is text to read as it is.
 * Input: { title, text, url } as Android shares it.  Output: { kind: "link", url } or { kind: "text", text }.
 */
export function classify({ title = "", text = "", url = "" } = {}) {
  const t = (text || "").trim();
  const u = (url || "").trim() || firstUrl(t);
  if (u) {
    const rest = t.replace(u, "").replace(/\s+/g, " ").trim();
    if (rest.length <= 140) return { kind: "link", url: u };
  }
  return { kind: "text", text: t || (title || "").trim() };
}

const norm = (s) => (s || "").replace(/\s+/g, " ").trim();
// "Story headline - Site name" -> "Story headline": the longest part is the headline.
function cleanTitle(t) {
  const parts = norm(t).split(/\s[|–—-]\s/).map(norm).filter(Boolean);
  return parts.length > 1 ? parts.reduce((a, b) => (b.length > a.length ? b : a)) : norm(t);
}
const endsSentence = (s) => /[.!?:;…”"')]$/.test(s);
const pause = (s) => (endsSentence(s) ? s : s + ".");   // headings and list items get a spoken pause

function blocksOf(root) {
  const out = [];
  root.querySelectorAll("h1,h2,h3,h4,h5,h6,p,li,pre,figcaption").forEach((el) => {
    const t = norm(el.textContent);
    if (t.length < 2) return;
    out.push(pause(t));
    if (/^H[1-6]$/.test(el.tagName)) out.push("");      // a blank line after a heading: Reader pauses longer there
  });
  return out;
}

function fallbackBlocks(doc) {
  doc.querySelectorAll("script,style,noscript,nav,header,footer,aside,form,svg,iframe,button").forEach((n) => n.remove());
  const paras = [...doc.querySelectorAll("p")].map((p) => norm(p.textContent)).filter((t) => t.length >= 40).map(pause);
  if (paras.length) return paras;
  return (doc.body?.textContent || "").split(/\n+/).map(norm).filter((t) => t.length >= 40).map(pause);
}

/**
 * html: the page source.  env: lets tests pass their own DOMParser / Readability.
 * Returns { title, text } where text has one paragraph per line (empty text = nothing readable found).
 */
export function extractArticle(html, env = {}) {
  const DP = env.DOMParser || globalThis.DOMParser;
  const R = env.Readability || globalThis.Readability;
  const doc = new DP().parseFromString(html, "text/html");
  let title = norm(doc.querySelector("title")?.textContent);
  let blocks = [];
  try {
    const art = new R(doc.cloneNode(true)).parse();      // a copy: Readability edits what it is given
    if (art) {
      title = norm(art.title) || title;
      const holder = new DP().parseFromString(`<body>${art.content}</body>`, "text/html");
      blocks = blocksOf(holder);
    }
  } catch { /* fall through to the simple method */ }
  if (blocks.join(" ").length < 200) blocks = fallbackBlocks(doc);
  if (!blocks.length) return { title: cleanTitle(title), text: "" };
  title = cleanTitle(title);
  const head = title ? pause(title.replace(/[.!?]+$/, "")) + "\n\n" : "";
  return { title, text: (head + blocks.join("\n")).replace(/\s+$/, "") };
}
