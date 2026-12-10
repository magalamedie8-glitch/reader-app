// Where sentences end, and how awkward text should be spoken. Pure functions.
const TITLES = /(?:^|[\s("“])(?:Dr|Mr|Mrs|Ms|Prof|Rev|Fr|Sr|Hon|St|Gen|Col|Capt|Lt|Eng|vs|e\.g|i\.e|[A-Z])\.$/;

/** Sentences as [{start, end}]. A full stop only ends one when a space or line end follows. */
export function splitSentences(text) {
  const out = [];
  let start = 0;
  const push = (end) => {
    const raw = text.slice(start, end);
    const lead = raw.length - raw.trimStart().length;
    if (raw.trim()) out.push({ start: start + lead, end: start + raw.trimEnd().length });
    start = end;
  };
  for (const m of text.matchAll(/[.!?…]+["”’')\]]*(?=\s|$)|\n/g)) {
    const end = m.index + m[0].length;
    if (m[0] === "." ) {
      const before = text.slice(Math.max(0, end - 8), end);
      if (TITLES.test(before)) continue;
      if (/\bNo\.$/.test(before) && /^\s*\d/.test(text.slice(end))) continue;
    }
    push(end);
  }
  push(text.length);
  return out;
}

const UNITS = { en: { K: "thousand", M: "million", B: "billion" } };
const RULES = /(https?:\/\/\S*[^\s.,;:!?)]|www\.\S*[^\s.,;:!?)])|(#[\p{L}\p{N}_]+)|([\p{Extended_Pictographic}\u{FE0F}\u{200D}\u{1F3FB}-\u{1F3FF}]+)|(\+256\d{9}|\b0[37]\d{8}\b)|\b(?:UGX|Ugx|Shs?\.?)\s?(\d[\d,.]*\d|\d)([KMB]\b)?|\b(\d+(?:\.\d+)?)([KMB])\b/gu;

/**
 * The text a voice should say, plus where each spoken character came from
 * (so word highlighting still lands on the right word on screen).
 */
export function speakable(s, tag) {
  let text = "";
  const from = [], to = [];
  let pos = 0;
  const add = (str, a, b) => { for (let i = 0; i < str.length; i++) { from.push(a ?? pos + i); to.push(b ?? pos + i + 1); } text += str; };
  for (const m of s.matchAll(RULES)) {
    const [all, url, hash, emoji, phone, money, moneyUnit, num, unit] = m;
    let rep = all;
    if (url) rep = "link";
    else if (hash || emoji) rep = "";
    else if (phone) rep = phone.split("").join(" ");
    else if (money) {
      const big = moneyUnit ? UNITS[tag]?.[moneyUnit] : "";
      if (tag === "en" && big !== undefined) rep = [money, big, "shillings"].filter(Boolean).join(" ");
      else if (tag === "sw" && !moneyUnit) rep = "shilingi " + money;
    } else if (UNITS[tag]) rep = `${num} ${UNITS[tag][unit]}`;
    add(s.slice(pos, m.index)); pos = m.index;
    add(rep, m.index, m.index + all.length); pos = m.index + all.length;
  }
  add(s.slice(pos));
  return { text, from, to };
}

/** A word position in the spoken text -> [start, length] in the original. */
export function original(sp, start, len) {
  const a = sp.from[start];
  if (a === undefined) return [start, len];
  const b = sp.to[Math.min(start + len, sp.to.length) - 1] ?? a + len;
  return [a, b - a];
}
