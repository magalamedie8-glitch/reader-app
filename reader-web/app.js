import { loadScript, READABILITY_URL } from "./lazy.js";
import { openEpub, keepBook, lastBook } from "./epub.js";
import { openPdf } from "./pdfbook.js";
import { readLines } from "./ocr.js";
import { normRect, pickWords, hitWord, textOf } from "./select.js";
import { classify, extractArticle } from "./article.js";
import { Speaker, NativeSpeaker, candidates, allVoices } from "./speaker.js";

// ---------- data (port of Data.kt) ----------
const LANGS = [
  { tag: "lg", name: "Luganda" },
  { tag: "xog", name: "Lusoga" },
  { tag: "en", name: "English" },
  { tag: "sw", name: "Swahili" },
];
const langName = (tag) => (LANGS.find((l) => l.tag === tag) || LANGS[2]).name;
const SAMPLES = { lg: "Nsanyuse okukulaba.", sw: "Nimefurahi kukuona.", en: "Nice to meet you." };
const RATES = [0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3];
const SIZES = [18, 21, 26, 32, 40];
const sizeName = (s) => ({ 18: "Small", 21: "Medium", 26: "Large", 32: "Very large", 40: "Huge" }[s] || "Large");
const nextOf = (list, cur) => list[(Math.max(list.indexOf(cur), 0) + 1) % list.length];

const store = {
  get(k, d) { try { const v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch { return d; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* storage full or blocked */ } },
};

// Inside the Android app, window.ReaderNative exists (floating bubble + settings the bubble needs).
const native = window.ReaderNative || null;
const prefs = {
  lang: store.get("lang", "lg"),
  rate: store.get("rate", 1),
  size: store.get("size", 21),
  voices: store.get("voices", {}),   // per language: voiceURI; missing = automatic
  pick: store.get("pick", true),     // after a scan, choose the area to read first
};
function syncNative() { try { native?.syncPrefs(prefs.lang, Number(prefs.rate), !!prefs.pick); } catch { /* not in the app */ } }
const savePrefs = () => { ["lang", "rate", "size", "voices", "pick"].forEach((k) => store.set(k, prefs[k])); syncNative(); };

// The only thing Reader keeps: texts the person chose to Save. Inside the Android app they live in the app's own
// store (so the Reader button's Save icon and this list are the same list); in a browser, in this browser.
const scans = native?.savedAll ? {
  all() { try { return JSON.parse(native.savedAll()); } catch { return []; } },
  add(text, lang) { native.savedAdd(text, lang); },
  clear() { native.savedClear(); },
} : {
  all: () => store.get("saved", []),
  add(text, lang) {
    const rest = this.all().filter((s) => s.text !== text);
    store.set("saved", [{ text, lang, time: Date.now() }, ...rest].slice(0, 100));
  },
  clear() { store.set("saved", []); },
};

// ---------- helpers ----------
const $ = (id) => document.getElementById(id);
const reduceMotion = matchMedia("(prefers-reduced-motion: reduce)").matches;
const icon = (n) => `<svg class="i" aria-hidden="true"><use href="#i-${n}"/></svg>`;
const rtf = new Intl.RelativeTimeFormat("en", { numeric: "auto" });

function timeAgo(ts) {
  const s = (Date.now() - ts) / 1000;
  if (s < 60) return "Just now";
  const m = Math.floor(s / 60);
  if (m < 60) return rtf.format(-m, "minute");
  const h = Math.floor(m / 60);
  if (h < 24) return rtf.format(-h, "hour");
  const d = Math.floor(h / 24);
  return d < 7 ? rtf.format(-d, "day") : new Date(ts).toLocaleDateString();
}

let toastTimer;
function toast(msg) {
  const t = $("toast");
  t.textContent = msg; t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => (t.hidden = true), 3200);
}

function setBusy(on, fraction = null, text = "Reading text…") {
  const b = $("busy");
  b.hidden = !on;
  $("busy-text").textContent = text;
  b.classList.toggle("wait", on && fraction == null);
  $("busy-bar").style.width = fraction == null ? "100%" : Math.round(fraction * 100) + "%";
}

// Building blocks that mirror Panel / SettingRow in the Kotlin screens
const panel = (...rows) => { const p = document.createElement("div"); p.className = "panel"; p.append(...rows); return p; };
const label = (t) => { const p = document.createElement("p"); p.className = "label"; p.textContent = t; return p; };
const chev = () => { const s = document.createElement("span"); s.innerHTML = icon("chevron-right"); return s; };
const txt = (t) => { const s = document.createElement("span"); s.className = "ink"; s.textContent = t; return s; };
function row({ icon: ic, title, sub, onClick, trailing }) {
  const r = document.createElement(onClick ? "button" : "div");
  r.className = "row-item";
  r.innerHTML = `<span class="tile">${icon(ic)}</span><span class="txt"><b></b><small></small></span><span class="trail"></span>`;
  r.querySelector("b").textContent = title;
  r.querySelector("small").textContent = sub;
  if (trailing) r.querySelector(".trail").append(trailing);
  if (onClick) r.addEventListener("click", onClick);
  return r;
}
const scanRow = (s) => row({
  icon: "image",
  title: s.text.replace(/\s+/g, " ").slice(0, 30),
  sub: `${langName(s.lang)} · ${timeAgo(s.time)}`,
  trailing: chev(),
  onClick: () => openReader(s.text, s.lang),
});

// ---------- screens ----------
const TAB_SCREENS = ["home", "history", "settings"];
let screen = "home";
let stream = null;
let torchOn = false;

function show(name) {
  if (name !== "capture") closeCapture();
  if (screen === "setup" && name !== "setup") speaker.stop();      // stop the spoken steps when leaving
  screen = name;
  document.querySelectorAll(".screen").forEach((s) => (s.hidden = s.id !== name));
  $("tabs").hidden = !TAB_SCREENS.includes(name);
  document.querySelectorAll(".tab").forEach((t) => t.classList.toggle("on", t.dataset.tab === name));
  if (name === "home") renderHome();
  if (name === "history") renderHistory();
  if (name === "settings") renderSettings();
  window.scrollTo(0, 0);
}

// Phone back button / swipe: sub-screens sit on top of the browser history.
function openSub(name) { window.history.pushState({ sub: name }, ""); show(name); }
window.addEventListener("popstate", (e) => {
  speaker.stop(); setPlaying(false);
  show(e.state?.sub === "pick" && pick ? "pick" : "home");   // back from the reader returns to the picker
});
document.querySelectorAll("[data-back]").forEach((b) =>
  b.addEventListener("click", () => (window.history.state?.sub ? window.history.back() : show("home")))
);
document.querySelectorAll("[data-tab]").forEach((b) => b.addEventListener("click", () => show(b.dataset.tab)));

// ---------- language chips ----------
function renderLangChips() {
  document.querySelectorAll("[data-langchip]").forEach((host) => {
    if (!host.firstChild) {
      host.innerHTML = `<label class="langchip">${icon("languages")}<span class="nm"></span>${icon("chevron-down")}<select aria-label="Language"></select></label>`;
      const sel = host.querySelector("select");
      sel.append(...LANGS.map((l) => new Option(l.name, l.tag)));
      sel.addEventListener("change", () => pickLang(sel.value));
    }
    host.querySelector(".nm").textContent = langName(prefs.lang);
    host.querySelector("select").value = prefs.lang;
  });
}
function pickLang(tag) {
  prefs.lang = tag; savePrefs();
  renderLangChips();
  if (screen === "settings") renderSettings();
}

// ---------- home / history ----------
function renderHome() {
  lastBook().then((b) => {
    $("btn-continue").hidden = !b;
    if (b) $("btn-continue").textContent = "Continue: " + b.title;
  }).catch(() => {});
  renderBubbleHome();
  const list = scans.all().slice(0, 3);
  $("recent-wrap").hidden = !list.length;
  $("recent").replaceChildren(...list.map(scanRow));
}
function renderHistory() {
  const list = scans.all();
  const box = $("history-list");
  if (!list.length) {
    const p = document.createElement("p");
    p.className = "empty";
    p.textContent = "Nothing saved yet. Reader keeps nothing unless you press the Save icon while it is reading.";
    box.replaceChildren(p);
  } else box.replaceChildren(panel(...list.map(scanRow)));
  $("btn-clear").hidden = !list.length;
}
$("btn-clear").addEventListener("click", () => {
  if (confirm("Delete all saved texts?")) { scans.clear(); renderHistory(); }
});

// ---------- voice picker ----------
function voiceLabel(tag) {
  const uri = prefs.voices[tag];
  const v = uri && allVoices().find((x) => x.voiceURI === uri);
  return v ? v.name : native && uri ? "Your chosen voice" : null;
}
// The voices on offer: from the phone inside the app, from the browser otherwise.
function listVoices(tag) {
  if (!native?.listVoices) {
    const list = candidates(tag.split(":")[0]).list.map((v) => ({ id: v.voiceURI, lang: v.lang, online: !v.localService }));
    return Promise.resolve({ selected: prefs.voices[tag] || "", list });
  }
  return new Promise((resolve) => {
    window.onVoices = (json) => resolve(JSON.parse(json));
    native.listVoices(tag);
  });
}
function hearVoice(id, lang) {
  const sample = SAMPLES[lang.slice(0, 2)] || SAMPLES.en;
  if (native?.hearVoice) { native.hearVoice(id, sample); return; }
  speaker.stop(); setPlaying(false);
  const u = new SpeechSynthesisUtterance(sample);
  u.voice = allVoices().find((v) => v.voiceURI === id) || null;
  speechSynthesis.cancel();
  speechSynthesis.speak(u);
}
async function openVoiceDialog(tag, onChosen) {
  const { selected, list } = await listVoices(tag);
  const cards = [{ id: "", name: tag.includes(":") ? "Same as paragraphs" : "Automatic", lang: "" }, ...list.map((v, i) => ({
    ...v, name: `Voice ${i + 1} (${v.lang})${v.online ? ", needs internet" : ""}` }))];
  const [base, role] = tag.split(":");
  const part = role === "title" ? "titles" : role === "sub" ? "subtitles" : "paragraphs";
  $("dialog-title").textContent = `${langName(base)} voice for ${part}`;
  $("dialog-opts").replaceChildren(...cards.map((o) => {
    const line = document.createElement("div");
    line.className = "prow";
    const b = document.createElement("button");
    b.className = "opt";
    b.style.flex = "1";
    b.style.width = "auto";
    b.setAttribute("role", "radio");
    b.setAttribute("aria-checked", String(o.id === selected));
    b.innerHTML = '<span class="radio"></span><span></span>';
    b.lastChild.textContent = o.name;
    b.addEventListener("click", () => {
      if (o.id) prefs.voices[tag] = o.id; else delete prefs.voices[tag];
      native?.useVoice?.(tag, o.id);
      savePrefs(); closeDialog(); onChosen?.();
    });
    line.append(b);
    if (o.id) {
      const hear = document.createElement("button");
      hear.className = "pill";
      hear.textContent = "Hear";
      hear.addEventListener("click", () => hearVoice(o.id, o.lang));
      line.append(hear);
    }
    return line;
  }));
  $("dialog").hidden = false;
  $("dialog-opts").querySelector("button")?.focus();
}
function closeDialog() { $("dialog").hidden = true; }
$("dialog-close").addEventListener("click", closeDialog);
$("dialog").addEventListener("click", (e) => { if (e.target === $("dialog")) closeDialog(); });
document.addEventListener("keydown", (e) => { if (e.key === "Escape") closeDialog(); });

// ---------- reader (port of ReaderScreen) ----------
let readerText = "";
let readerLang = "lg";
let sentenceEls = [];
let playing = false;
let progress = 0;
let readRate = 1;
let readSize = 21;

const speakerCallbacks = {
  onVoice(tag, hasVoice) { setVoicePill(tag, hasVoice); },
  onRange(i, total) { if (reading) store.set("place:" + reading.book.title, [reading.i, i]); clearWord(); highlight(i); setProgress((i + 1) / total); },
  onWord(k, start, len) { highlightWord(k, start, len); },
  onFinished() {
    setPlaying(false); setProgress(1); highlight(-1);
    if (reading && reading.i < reading.book.chapters.length - 1) showChapter(reading.book, reading.i + 1, 0, true);
  },
  onState(on) { setPlaying(on); },          // the Android player was paused or resumed from the notification
  onSleep() { setPlaying(false); setSleep(0); toast("Sleep timer ended."); },
};
// Inside the Android app the app itself reads (it keeps going when you leave); in a browser, the browser's voices read.
const speaker = native?.playerPlay ? new NativeSpeaker(speakerCallbacks, native) : new Speaker(speakerCallbacks);

function setVoicePill(usedTag, hasVoice) {
  let t;
  if (!hasVoice) t = "No voice found on this device";
  else if (usedTag !== readerLang) t = `${langName(usedTag)} phone voice (closest)`;
  else t = voiceLabel(readerLang) || "Phone voice";
  $("voice-pill").textContent = "Voice: " + t;
}
function applyVoicePrefs(tag, rate) {
  speaker.rate = rate;
  speaker.voiceURI = prefs.voices[tag] || null;
  speaker.roleVoices = { title: prefs.voices[`${tag}:title`], sub: prefs.voices[`${tag}:sub`] };
}
function setPlaying(on) {
  playing = on;
  $("ico-play").hidden = on;
  $("ico-pause").hidden = !on;
  $("c-play").setAttribute("aria-label", on ? "Pause" : "Play");
  if (!on) clearWord();
  keepAliveOn(on);
  updateMediaSession();
}
function setProgress(p) { progress = p; $("progress-bar").style.width = Math.round(p * 100) + "%"; }
function highlight(i) {
  sentenceEls.forEach((el, k) => el.classList.toggle("on", k === i));
  document.querySelectorAll("#reader-text .p").forEach((p) => p.classList.toggle("now", p === sentenceEls[i]?.parentNode));
  if (i >= 0) sentenceEls[i]?.scrollIntoView({ block: "center", behavior: reduceMotion ? "auto" : "smooth" });
}

// The word being spoken, marked inside its sentence (needs a browser with the Highlight API; otherwise only the sentence shows).
const canWordHighlight = typeof CSS !== "undefined" && !!CSS.highlights && typeof Highlight !== "undefined";
function clearWord() { if (canWordHighlight) CSS.highlights.delete("word"); }
function highlightWord(k, start, len) {
  if (!canWordHighlight) return;
  const node = sentenceEls[k]?.firstChild;
  if (!node || node.nodeType !== Node.TEXT_NODE) return;
  const s = Math.min(start, node.length), e = Math.min(start + len, node.length);
  if (e <= s) return;
  const r = new Range();
  r.setStart(node, s); r.setEnd(node, e);
  CSS.highlights.set("word", new Highlight(r));
}

function renderText(text) {
  const box = $("reader-text");
  box.replaceChildren();
  sentenceEls = [];
  let pos = 0;
  let para = null;
  speaker.spans.forEach((sp, i) => {
    const gap = text.slice(pos, sp.start);
    if (!para || gap.includes("\n")) {
      para = document.createElement("div");
      para.className = "p";
      box.append(para);
    } else if (gap) para.append(document.createTextNode(gap));
    const el = document.createElement("span");
    el.className = "s";
    el.textContent = text.slice(sp.start, sp.end);
    el.addEventListener("click", () => { setPlaying(true); speaker.play(i); });
    para.append(el);
    sentenceEls.push(el);
    pos = sp.end;
  });
}

// ---------- books ----------
let reading = null;       // { book, i } while a book chapter is open
function showChapter(book, i, k = 0, play = false) {
  const sleepLeft = reading && sleepMin ? Math.max(1, Math.ceil((sleepEnds - Date.now()) / 60000)) : 0;
  openReader(book.chapters[i].text, prefs.lang, book.title);
  reading = { book, i };
  $("c-chapters").hidden = false;
  if (sleepLeft) setSleep(sleepLeft);
  speaker.current = Math.min(k, speaker.count - 1);
  if (k) highlight(speaker.current);
  store.set("place:" + book.title, [i, k]);
  if (play) startPlayback();
}
function resume(book) {
  const [i, k] = store.get("place:" + book.title, [0, 0]);
  showChapter(book, Math.min(i, book.chapters.length - 1), k);
}
async function openBook(blob) {
  setBusy(true, null, "Opening the book…");
  try {
    const pdf = (await blob.slice(0, 5).text()) === "%PDF-";
    const book = pdf ? await openPdf(blob) : await openEpub(blob);
    if (pdf && !book.chapters.length) { setBusy(false); toast("This PDF is made of pictures. Reader cannot read it as a book yet."); return; }
    if (!book.chapters.length) throw new Error("empty");
    await keepBook(book).catch(() => {});
    resume(book);
  } catch (e) {
    console.warn(e);
    toast("Could not open this book. It may be protected or damaged.");
  }
  setBusy(false);
}
$("btn-book").addEventListener("click", () => $("file-book").click());
$("file-book").addEventListener("change", (e) => { const f = e.target.files[0]; e.target.value = ""; if (f) openBook(f); });
$("btn-continue").addEventListener("click", async () => { const b = await lastBook(); if (b) resume(b); });
$("c-chapters").addEventListener("click", () => {
  const { book, i } = reading;
  $("dialog-title").textContent = "Chapters";
  $("dialog-opts").replaceChildren(...book.chapters.map((c, n) => {
    const b = document.createElement("button");
    b.className = "opt";
    b.setAttribute("role", "radio");
    b.setAttribute("aria-checked", String(n === i));
    b.innerHTML = '<span class="radio"></span><span></span>';
    b.lastChild.textContent = c.name;
    b.addEventListener("click", () => { closeDialog(); showChapter(book, n); });
    return b;
  }));
  $("dialog").hidden = false;
});

function openReader(text, tag, title = "Scanned text") {
  reading = null;
  $("c-chapters").hidden = true;
  speaker.stop();
  $("reader-title").textContent = title;
  readerText = text; readerLang = tag;
  readRate = prefs.rate; readSize = prefs.size;
  speaker.title = title;
  speaker.load(text, tag);
  setSleep(0);
  applyVoicePrefs(tag, readRate);
  $("reader-text").style.fontSize = readSize + "px";
  $("speed-val").textContent = readRate + "x";
  renderText(text);
  setPlaying(false); setProgress(0);
  const { voice, tag: used } = speaker.pickVoice();
  setVoicePill(used, !!voice || allVoices().length === 0);
  if (screen === "reader") show("reader"); else openSub("reader");
}

function startPlayback() {
  applyVoicePrefs(readerLang, readRate);
  setPlaying(true);
  speaker.play(progress >= 1 ? 0 : speaker.current);
}
function pausePlayback() { speaker.pause(); setPlaying(false); }
$("c-play").addEventListener("click", () => (playing ? pausePlayback() : startPlayback()));
$("c-prev").addEventListener("click", () => { setPlaying(true); speaker.skip(-1); });
$("c-next").addEventListener("click", () => { setPlaying(true); speaker.skip(1); });
$("c-speed").addEventListener("click", () => {
  readRate = nextOf(RATES, readRate);
  speaker.rate = readRate;
  $("speed-val").textContent = readRate + "x";
  if (playing) speaker.play();
});
$("btn-size").addEventListener("click", () => {
  readSize = nextOf(SIZES, readSize);
  $("reader-text").style.fontSize = readSize + "px";
});
$("c-voice").addEventListener("click", () => {
  if (native?.playerPlay && !native.listVoices) { openVoiceSettings(); return; }   // older app
  openVoiceDialog(readerLang, () => {
    applyVoicePrefs(readerLang, readRate);
    const { voice, tag } = speaker.pickVoice();
    setVoicePill(tag, !!voice || allVoices().length === 0);
    if (playing) speaker.play();
  });
});
$("btn-copy").addEventListener("click", async () => {
  try { await navigator.clipboard.writeText(readerText); toast("Text copied"); }
  catch { toast("Could not copy. Select the text and copy it by hand."); }
});

// ---------- sleep timer, lock-screen controls, keeping the browser awake ----------
const SLEEPS = [0, 15, 30, 60];
let sleepMin = 0;
let sleepEnds = 0;
function setSleep(min) {
  sleepMin = min;
  sleepEnds = Date.now() + min * 60000;
  speaker.sleep(min);
  $("sleep-val").textContent = min ? `Sleep in ${min} min` : "Sleep timer: Off";
}
$("c-sleep").addEventListener("click", () => setSleep(nextOf(SLEEPS, sleepMin)));

// In a browser, a looping silent sound tells the phone that media is playing, so the lock screen shows
// controls and the page is less likely to be paused. (The Android app does this properly with its own player.)
let keepAlive = null;
function silentWavUrl() {
  const rate = 8000, n = rate;                    // one second of silence
  const buf = new ArrayBuffer(44 + n * 2), v = new DataView(buf);
  const w = (o, t) => [...t].forEach((c, i) => v.setUint8(o + i, c.charCodeAt(0)));
  w(0, "RIFF"); v.setUint32(4, 36 + n * 2, true); w(8, "WAVEfmt "); v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, rate, true); v.setUint32(28, rate * 2, true);
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); w(36, "data"); v.setUint32(40, n * 2, true);
  return URL.createObjectURL(new Blob([buf], { type: "audio/wav" }));
}
function keepAliveOn(on) {
  if (native || (!keepAlive && !on)) return;
  if (!keepAlive) { keepAlive = new Audio(silentWavUrl()); keepAlive.loop = true; }
  if (on) keepAlive.play().catch(() => {}); else keepAlive.pause();
}
const mediaOk = !native && "mediaSession" in navigator && typeof MediaMetadata !== "undefined";
function updateMediaSession() {
  if (!mediaOk) return;
  navigator.mediaSession.metadata = new MediaMetadata({
    title: $("reader-title").textContent, artist: "Reader",
    artwork: [{ src: "icons/icon-512.png", sizes: "512x512", type: "image/png" }],
  });
  navigator.mediaSession.playbackState = playing ? "playing" : "paused";
}
if (mediaOk) {
  const on = (action, fn) => { try { navigator.mediaSession.setActionHandler(action, fn); } catch { /* not supported */ } };
  on("play", startPlayback);
  on("pause", pausePlayback);
  on("previoustrack", () => { setPlaying(true); speaker.skip(-1); });
  on("nexttrack", () => { setPlaying(true); speaker.skip(1); });
}

// ---------- photo → text ----------
async function processImage(file) {
  if (!file) return;
  if (screen === "capture") show("home");
  setBusy(true, null, "Preparing photo…");
  try {
    const res = await readLines(file, prefs.lang, (f, status) => {
      if (f != null) setBusy(true, f, "Reading text…");
      else if (status) setBusy(true, null, status.charAt(0).toUpperCase() + status.slice(1) + "…");
    });
    setBusy(false);
    if (!res.text) { toast("No text found. Try a clearer photo."); return; }
    if (prefs.pick && res.words.length) openPick(res);
    else openReader(res.text, prefs.lang);
  } catch (e) {
    console.error(e);
    setBusy(false);
    toast(native?.ocrImage ? "Could not read the image. Try a clearer photo." : "Could not read the image. Check your connection and try again.");
  }
}
for (const id of ["file-camera", "file-gallery"]) {
  $(id).addEventListener("change", (e) => {
    const f = e.target.files[0];
    e.target.value = "";            // lets the same photo be chosen again
    processImage(f);
  });
}
$("btn-gallery").addEventListener("click", () => $("file-gallery").click());
$("c-gallery").addEventListener("click", () => $("file-gallery").click());

// ---------- live camera (port of CaptureScreen) ----------
async function openCapture() {
  if (!navigator.mediaDevices?.getUserMedia) { $("file-camera").click(); return; }   // no live camera: use the phone's camera app
  try {
    stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: "environment" } }, audio: false });
  } catch {
    toast("Camera permission is needed to take a photo.");
    return;
  }
  const v = $("cam");
  v.srcObject = stream;
  v.play().catch(() => {});
  const caps = stream.getVideoTracks()[0]?.getCapabilities?.() || {};
  $("c-flash").hidden = !caps.torch;     // only phones with a torch show the flash button
  setTorch(false);
  openSub("capture");
}
function closeCapture() {
  if (stream) stream.getTracks().forEach((t) => t.stop());
  stream = null;
  $("cam").srcObject = null;
}
function setTorch(on) {
  torchOn = on;
  $("c-flash").classList.toggle("on", on);
  $("c-flash").setAttribute("aria-label", on ? "Flash on" : "Flash off");
  stream?.getVideoTracks()[0]?.applyConstraints({ advanced: [{ torch: on }] }).catch(() => {});
}
$("btn-camera").addEventListener("click", openCapture);
$("c-flash").addEventListener("click", () => setTorch(!torchOn));
$("c-shoot").addEventListener("click", () => {
  const v = $("cam");
  if (!v.videoWidth) return;
  const c = document.createElement("canvas");
  c.width = v.videoWidth; c.height = v.videoHeight;
  c.getContext("2d").drawImage(v, 0, 0);
  c.toBlob((b) => processImage(b), "image/jpeg", 0.92);
});

// ---------- pick an area (the "snip" step) ----------
let pick = null;          // { canvas, words, text, sel:Set, els:[], W, H }
let selectMode = true;    // false = a finger drag scrolls the picture instead
let drag = null;

function openPick(res) {
  const old = $("p-canvas");
  res.canvas.id = "p-canvas";
  old.replaceWith(res.canvas);
  const W = res.canvas.width, H = res.canvas.height;
  const layer = $("p-words");
  layer.replaceChildren(...res.words.map((w) => {
    const d = document.createElement("div");
    d.className = "w";
    d.style.left = (w.bbox.x0 / W) * 100 + "%";
    d.style.top = (w.bbox.y0 / H) * 100 + "%";
    d.style.width = ((w.bbox.x1 - w.bbox.x0) / W) * 100 + "%";
    d.style.height = ((w.bbox.y1 - w.bbox.y0) / H) * 100 + "%";
    return d;
  }));
  pick = { ...res, sel: new Set(), els: [...layer.children], W, H };
  setOnly(null);
  setSelectMode(true);
  paintPick(pick.sel);
  openSub("pick");
}

function paintPick(set) {
  pick.els.forEach((el, i) => el.classList.toggle("on", set.has(i)));
  const n = set.size;
  $("p-info").textContent = n
    ? `${n} word${n === 1 ? "" : "s"} selected`
    : "Tap where to start reading, or drag over the text you want.";
  $("p-read").disabled = !n;
}

function stagePoint(e) {
  const r = $("p-stage").getBoundingClientRect();
  return { x: ((e.clientX - r.left) * pick.W) / r.width, y: ((e.clientY - r.top) * pick.H) / r.height };
}
function showRect(r) {
  const el = $("p-rect");
  el.hidden = !r;
  if (!r) return;
  el.style.left = (r.x0 / pick.W) * 100 + "%";
  el.style.top = (r.y0 / pick.H) * 100 + "%";
  el.style.width = ((r.x1 - r.x0) / pick.W) * 100 + "%";
  el.style.height = ((r.y1 - r.y0) / pick.H) * 100 + "%";
}

const stage = $("p-stage");
stage.addEventListener("pointerdown", (e) => {
  if (!pick || !selectMode || (e.pointerType === "mouse" && e.button !== 0)) return;
  stage.setPointerCapture(e.pointerId);
  drag = {
    start: stagePoint(e), cx: e.clientX, cy: e.clientY, moved: false,
    additive: e.shiftKey || e.ctrlKey, preview: new Set(),
  };
  e.preventDefault();
});
stage.addEventListener("pointermove", (e) => {
  if (!drag) return;
  if (!drag.moved && Math.hypot(e.clientX - drag.cx, e.clientY - drag.cy) > 8) drag.moved = true;
  if (!drag.moved) return;
  const rect = normRect(drag.start, stagePoint(e));
  drag.preview = pickWords(pick.words, rect);
  showRect(rect);
  paintPick(drag.additive ? new Set([...pick.sel, ...drag.preview]) : drag.preview);
});
stage.addEventListener("pointerup", (e) => {
  if (!drag) return;
  const d = drag;
  drag = null;
  showRect(null);
  if (d.moved) {
    pick.sel = d.additive ? new Set([...pick.sel, ...d.preview]) : d.preview;
    setOnly(null);
  } else {
    // a tap: from this paragraph to the end
    const p = stagePoint(e);
    const slop = (6 * pick.W) / stage.getBoundingClientRect().width;
    const i = hitWord(pick.words, p.x, p.y, slop);
    if (i >= 0) {
      const block = (w) => w.block ?? w.line;
      const here = block(pick.words[i]);
      const all = pick.words.map((_, k) => k);
      pick.sel = new Set(all.filter((k) => block(pick.words[k]) >= here));
      setOnly(new Set(all.filter((k) => block(pick.words[k]) === here)));
    }
  }
  paintPick(pick.sel);
});
stage.addEventListener("pointercancel", () => { drag = null; showRect(null); if (pick) paintPick(pick.sel); });

function setSelectMode(on) {
  selectMode = on;
  stage.classList.toggle("scrollmode", !on);
  $("p-m-select").setAttribute("aria-pressed", String(on));
  $("p-m-scroll").setAttribute("aria-pressed", String(!on));
}
function setOnly(set) {
  pick.only = set;
  $("p-add").hidden = !set;
  $("p-read").textContent = set ? "Read from here" : "Read selection";
}
$("p-m-select").addEventListener("click", () => setSelectMode(true));
$("p-m-scroll").addEventListener("click", () => setSelectMode(false));
$("p-add").addEventListener("click", () => readPicked(textOf(pick.words, pick.only)));
$("p-clear").addEventListener("click", () => { pick.sel = new Set(); setOnly(null); paintPick(pick.sel); });
function readPicked(text) { openReader(text, prefs.lang); }
$("p-read").addEventListener("click", () => { const t = textOf(pick.words, pick.sel); if (t) readPicked(t); });
$("p-all").addEventListener("click", () => readPicked(pick.text));

// ---------- capture the screen (desktop browsers: pick a window or screen, then select) ----------
async function captureScreen() {
  let s;
  try { s = await navigator.mediaDevices.getDisplayMedia({ video: true, audio: false }); }
  catch { return; }                                     // the person cancelled the picker
  const v = document.createElement("video");
  v.srcObject = s; v.muted = true;
  await v.play();
  await new Promise((r) => setTimeout(r, 350));         // let a clean frame arrive
  const c = document.createElement("canvas");
  c.width = v.videoWidth; c.height = v.videoHeight;
  c.getContext("2d").drawImage(v, 0, 0);
  s.getTracks().forEach((t) => t.stop());
  c.toBlob((b) => processImage(b), "image/png");
}
$("btn-screen").addEventListener("click", captureScreen);

// ---------- paste text ----------
$("btn-paste").addEventListener("click", () => { $("paste-text").value = ""; openSub("paste"); $("paste-text").focus(); });
$("btn-paste-read").addEventListener("click", () => {
  const t = $("paste-text").value.trim();
  if (!t) { toast("Paste or type some text first."); return; }
  handleShared({ text: t });
});

// ---------- settings (port of SettingsScreen) ----------
function toggle(on, onChange, name) {
  const b = document.createElement("button");
  b.className = "switch"; b.setAttribute("role", "switch"); b.setAttribute("aria-label", name);
  b.setAttribute("aria-checked", String(on));
  b.addEventListener("click", () => {
    const v = b.getAttribute("aria-checked") !== "true";
    b.setAttribute("aria-checked", String(v));
    onChange(v);
  });
  return b;
}

const bubbleSwitches = [];
let bubbleOn = false;
function bubbleSwitch() {
  const b = document.createElement("button");
  b.className = "switch"; b.setAttribute("role", "switch"); b.setAttribute("aria-label", "Floating bubble");
  b.setAttribute("aria-checked", String(bubbleOn));
  b.addEventListener("click", () => native.setBubble(!bubbleOn));   // the app answers through onBubbleState
  bubbleSwitches.push(b);
  return b;
}
function setBubbleUI(on) {
  bubbleOn = !!on;
  for (let i = bubbleSwitches.length - 1; i >= 0; i--) {
    if (!bubbleSwitches[i].isConnected) bubbleSwitches.splice(i, 1);     // forget switches from old renders
    else bubbleSwitches[i].setAttribute("aria-checked", String(bubbleOn));
  }
  if (screen === "settings") renderSettings();      // also refreshes "real text" after coming back from Android's settings
  if (screen === "home") renderHome();
}

function sample() {
  readerLang = prefs.lang;
  speaker.load(SAMPLES[prefs.lang] || SAMPLES.lg, prefs.lang);
  applyVoicePrefs(prefs.lang, prefs.rate);
  speaker.play(0);
}
function openVoiceSettings() {
  if (native?.openVoiceSettings) native.openVoiceSettings();
  else toast("Install voices in your device's text-to-speech or language settings.");
}

// Only when the person presses the row: ask GitHub for the newest release.
async function checkUpdate() {
  try {
    const res = await fetch(`https://api.github.com/repos/${native.updateRepo()}/releases/latest`);
    if (!res.ok) throw new Error("HTTP " + res.status);
    const rel = await res.json();
    const build = (v) => Number(String(v).split(".").pop()) || 0;
    const apk = (rel.assets || []).find((a) => a.name.endsWith(".apk"));
    if (!apk || build(rel.tag_name) <= build(native.appVersion())) toast("You have the newest Reader.");
    else if (confirm("A newer Reader is ready. Download it now? Then open the file and press Install.")) native.openUpdate(apk.browser_download_url);
  } catch {
    toast("Could not check. Connect to the internet and try again.");
  }
}

function renderSettings() {
  const body = $("settings-body");
  const chip = document.createElement("span");
  chip.setAttribute("data-langchip", "");
  body.replaceChildren(
    label("Reading"),
    panel(
      row({ icon: "languages", title: "Language", sub: "Used for reading aloud", trailing: chip }),
      row({ icon: "gauge", title: "Speed", sub: "Tap to change", trailing: txt(prefs.rate + "x"),
        onClick: () => { prefs.rate = nextOf(RATES, prefs.rate); savePrefs(); renderSettings(); } }),
      row({ icon: "type", title: "Text size", sub: "Tap to change", trailing: txt(sizeName(prefs.size)),
        onClick: () => { prefs.size = nextOf(SIZES, prefs.size); savePrefs(); renderSettings(); } }),
      row({ icon: "plus", title: "Pick an area first", sub: "Choose which text to read after a scan",
        trailing: toggle(prefs.pick, (v) => { prefs.pick = v; savePrefs(); }, "Pick an area first") }),
    ),
  );
  if (native) {
    const textOn = !!native.accessibilityOn?.();
    body.append(label("Reader button"),
      panel(
        row({ icon: "audio-lines", title: "Show the Reader button", sub: "On every page. Press it for Read, Pick, Save and Speed.", trailing: bubbleSwitch() }),
        row({ icon: "type", title: "Allow Reader to read pages",
          sub: textOn ? "On: reads the text of any page directly" : "Off: press here to turn it on",
          onClick: () => (textOn ? native.openAccessibility?.() : show("setup")), trailing: chev() }),
        ...(native.setMainOnly ? [row({ icon: "type", title: "Main text only", sub: "Off: Read all reads everything",
          trailing: toggle(native.mainOnly(), (v) => native.setMainOnly(v), "Main text only") })] : []),
      ));
  }
  body.append(
    label("Voices"),
    panel(row({ icon: "download", title: "Voices & language data", sub: "Install voices in system settings", onClick: openVoiceSettings, trailing: chev() })),
    label("Reader voice"),
    panel(
      row({ icon: "audio-lines", title: `Voice for ${langName(prefs.lang)}`, sub: voiceLabel(prefs.lang) || "Phone voice",
        onClick: () => (native?.playerPlay && !native.listVoices ? openVoiceSettings() : openVoiceDialog(prefs.lang, renderSettings)), trailing: chev() }),
      ...(native?.playerPlay && !native.listVoices ? [] : [["title", "Titles"], ["sub", "Subtitles"]].map(([role, name]) => row({
        icon: "type", title: name, sub: prefs.voices[`${prefs.lang}:${role}`] ? "Its own voice" : "Same as paragraphs",
        onClick: () => openVoiceDialog(`${prefs.lang}:${role}`, renderSettings), trailing: chev() }))),
      row({ icon: "play", title: "Hear a sample", sub: `Short sentence in ${langName(prefs.lang)}`, onClick: sample }),
    ),
    label("About"),
    ...(native ? [] : [panel(row({ icon: "volume-2", title: "Record your voice", sub: "Help make a voice in your language",
      onClick: () => { location.href = "voice-recorder.html"; }, trailing: chev() }))]),
    ...(native?.updateRepo?.() ? [panel(row({ icon: "download", title: "Check for update", sub: "Needs internet", onClick: checkUpdate, trailing: chev() }))] : []),
    panel(row({ icon: "settings", title: "Privacy", sub: "What Reader reads, keeps and sends", onClick: () => { location.href = "privacy.html"; }, trailing: chev() })),
  );
  renderLangChips();
}

// ---------- first-time setup and the Reader button (Android app) ----------
const SETUP_SPEECH = "Let Reader read for you. Reader puts a round button on top of any page. Press it, and the page is read out loud. " +
  "Android needs your permission first. Step one. Press the green button at the top. " +
  "Step two. Find Reader in the list and press it. " +
  "Step three. Switch it on, then press Allow or OK. " +
  "Step four. Come back to this app. The round button will be there.";

function accessibilityOn() { try { return !!native?.accessibilityOn?.(); } catch { return false; } }

// Called when the app comes back to the front (for example from Android's settings).
function checkSetup() {
  if (!native) return;
  try {                                           // speed may have been changed from the Reader button
    const r = Number(native.nativeRate?.());
    if (r > 0 && r !== prefs.rate) { prefs.rate = r; store.set("rate", r); }
  } catch { /* older app */ }
  if (accessibilityOn() && screen === "setup") {
    show("home");
    toast("Done. The round Reader button is now on every page.");
  }
}

function renderBubbleHome() {
  if (!native) return;
  const box = $("bubble-home");
  box.hidden = false;
  box.replaceChildren(accessibilityOn()
    ? row({ icon: "audio-lines", title: "Reader button", sub: "On every page. Press it to read.", trailing: bubbleSwitch() })
    : row({ icon: "audio-lines", title: "Turn on the Reader button", sub: "Needed to read other pages", onClick: () => show("setup"), trailing: chev() }));
}

$("setup-go").addEventListener("click", () => native?.openAccessibility?.());
$("setup-info").addEventListener("click", () => native?.openAppInfo?.());
$("setup-capture").addEventListener("click", () => native?.startCaptureMode?.());
$("setup-skip").addEventListener("click", () => show("home"));
$("setup-listen").addEventListener("click", () => {
  if (playing) { pausePlayback(); return; }
  speaker.title = "Reader: how to start";
  speaker.load(SETUP_SPEECH, "en");
  readerLang = "en";
  applyVoicePrefs("en", 1);
  setPlaying(true);
  speaker.play(0);
});

$("btn-save").addEventListener("click", () => {
  if (!readerText) return;
  scans.add(readerText, readerLang);
  toast("Saved. Find it under Saved.");
});

// ---------- floating bubble on Home (only inside the Android app) ----------
if (native) {
  window.onBubbleState = (on) => { setBubbleUI(on); checkSetup(); };     // the app calls this when it comes to the front
  bubbleOn = !!native.isBubbleOn();
  syncNative();
}

// Voices load asynchronously in most browsers.
if (window.speechSynthesis) {
  speechSynthesis.addEventListener("voiceschanged", () => { if (screen === "settings") renderSettings(); });
} else {
  toast("This browser cannot read text aloud.");
}

// Desktop browsers can share a window or screen; phones cannot, so the button only shows where it works.
if (navigator.mediaDevices?.getDisplayMedia && !native) $("btn-screen").hidden = false;

// ---------- links, shared text and copied text ----------
// A link becomes the article's clean text. Inside the Android app the page is fetched by the app
// (no browser limits); in a browser only sites that allow it can be opened.
let fetchCount = 0;
const pendingPages = new Map();
window.onPage = (id, ok, payload) => {            // called by the Android app with the page source
  const p = pendingPages.get(id);
  if (!p) return;
  pendingPages.delete(id);
  if (ok) p.resolve(payload); else p.reject(new Error(payload));
};
function fetchHtml(url) {
  if (native?.fetchPage) {
    return new Promise((resolve, reject) => {
      const id = String(++fetchCount);
      pendingPages.set(id, { resolve, reject });
      native.fetchPage(id, url);
      setTimeout(() => { if (pendingPages.delete(id)) reject(new Error("The page took too long.")); }, 25000);
    });
  }
  return fetch(url, { mode: "cors", credentials: "omit" }).then((r) => {
    if (!r.ok) throw new Error("HTTP " + r.status);
    return r.text();
  });
}
async function readLink(url) {
  setBusy(true, null, "Opening the page…");
  try {
    const html = await fetchHtml(url);
    await loadScript(READABILITY_URL).catch(() => {});   // without it, the simple method is used
    const art = extractArticle(html);
    setBusy(false);
    if (!art.text) { toast("No readable text found on that page."); return; }
    openReader(art.text, prefs.lang, art.title || "Web page");
  } catch (e) {
    console.warn(e);
    setBusy(false);
    toast(native
      ? "Could not open that link. Check your connection."
      : "This site does not let the web version open it. Use the Android app, or copy the text and paste it.");
  }
}
// Anything arriving from outside (share sheet, paste box): a link or plain text.
function handleShared(item) {
  const c = classify(item);
  if (c.kind === "link") readLink(c.url);
  else if (c.text) openReader(c.text, prefs.lang, "Shared text");
}

// Installed web app: the phone's Share sheet opens Reader as /?title=...&text=...&url=...
function checkShareParams() {
  const q = new URLSearchParams(location.search);
  if (!q.has("text") && !q.has("url") && !q.has("title")) return;
  const item = { title: q.get("title") || "", text: q.get("text") || "", url: q.get("url") || "" };
  window.history.replaceState(null, "", location.pathname);
  handleShared(item);
}
// Android app: something was shared to Reader, or "Read with Reader" was picked in a text selection menu.
function checkNativeShare() {
  if (!native?.takeShare) return;
  let s = null;
  try { s = JSON.parse(native.takeShare() || "null"); } catch { return; }
  if (!s) return;
  if (s.kind === "book") {
    fetch("/shared/file").then((r) => r.blob()).then(openBook).catch(() => toast("Could not open that book."));
  } else if (s.kind === "image") {
    fetch("/shared/file").then((r) => r.blob()).then(processImage).catch(() => toast("Could not open the shared picture."));
  } else handleShared(s);
}
window.onShared = checkNativeShare;

$("btn-clip").addEventListener("click", async () => {
  try { $("paste-text").value = await navigator.clipboard.readText(); }
  catch { toast("Could not read the clipboard. Press and hold in the box, then choose Paste."); }
});

// Installed web app: keep Reader's own files for offline use (not needed inside the Android app).
if ("serviceWorker" in navigator && !native && location.protocol.startsWith("http")) {
  navigator.serviceWorker.register("sw.js").catch(() => {});
}

// ---------- start ----------
$("app-version").textContent = native?.appVersion ? "Reader app, version " + native.appVersion() : "Reader on the web";
renderLangChips();
show("home");
if (native && !accessibilityOn()) show("setup");     // first time: ask for the permission straight away
checkShareParams();
checkNativeShare();