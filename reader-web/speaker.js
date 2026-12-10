// Reads text sentence by sentence.
//  - Speaker:       the browser's own voices (speechSynthesis).
//  - NativeSpeaker: inside the Android app, hands the sentences to the app's background player,
//                   which keeps reading when you leave the screen.
// Both give the page the same calls and the same events.

import { splitSentences, speakable, original } from "./speech.js";

const synth = typeof window !== "undefined" ? window.speechSynthesis : null;

export function allVoices() {
  return synth ? synth.getVoices() : [];
}

const matches = (v, tag) => v.lang.toLowerCase().replace("_", "-").startsWith(tag);

/** Voices to offer for a language: its own, else Swahili, else English. */
export function candidates(tag) {
  const voices = allVoices();
  for (const t of [tag, "sw", "en"]) {
    const list = voices.filter((v) => matches(v, t));
    if (list.length) return { list, tag: t };
  }
  return { list: [], tag: "en" };
}

// Speech engines choke on very long input, so cut run-on text (no full stops) into pieces.
const MAX_PIECE = 400;
function splitLong(text, sp) {
  const out = [];
  let s = sp.start;
  while (sp.end - s > MAX_PIECE) {
    let e = text.lastIndexOf(" ", s + MAX_PIECE);
    if (e <= s + 50) e = s + MAX_PIECE;
    out.push({ start: s, end: e });
    s = e;
  }
  out.push({ start: s, end: sp.end });
  return out;
}

/** The sentences of a text as [{start, end}]. */
export function sentenceSpans(text) {
  return splitSentences(text).flatMap((sp) => splitLong(text, sp));
}

/**
 * How long to pause (ms) after each sentence: a blank line (a title or a section break) gets the longest,
 * a line break (a new paragraph) a shorter one, and sentences in the same paragraph none.
 */
export function sentencePauses(text, spans) {
  return spans.map((sp, i) => {
    if (i === spans.length - 1) return 0;
    const gap = text.slice(sp.end, spans[i + 1].start);
    if (/\n\s*\n/.test(gap)) return 1100;
    if (gap.includes("\n")) return 650;
    return 0;
  });
}

export class Speaker {
  /**
   * cb.onVoice(usedTag, hasVoice)   which language is really being spoken
   * cb.onRange(index, total)        sentence now being read
   * cb.onWord(index, start, length) word now being read (when the voice reports it)
   * cb.onFinished()
   * cb.onSleep()                    the sleep timer ran out (reading was paused)
   */
  constructor(cb) {
    this.cb = cb;
    this.text = "";
    this.tag = "en";
    this.spans = [];
    this.pauses = [];         // ms to wait after each sentence (titles, paragraphs)
    this.pauseScale = 1;      // tests make this small
    this.current = 0;
    this.rate = 1;
    this.voiceURI = null;     // null = automatic
    this.title = "";
    this.gen = 0;
    this.timer = null;
    this.sleepTimer = null;
  }

  load(text, tag) {
    this.stop();
    this.text = text;
    this.tag = tag;
    this.current = 0;
    this.spans = sentenceSpans(text);
    this.pauses = sentencePauses(text, this.spans);
  }

  get count() { return this.spans.length; }

  pickVoice() {
    const voices = allVoices();
    const chosen = this.voiceURI && voices.find((v) => v.voiceURI === this.voiceURI);
    if (chosen) {
      const used = matches(chosen, this.tag) ? this.tag : chosen.lang.slice(0, 2).toLowerCase();
      return { voice: chosen, tag: used };
    }
    const c = candidates(this.tag);
    return { voice: c.list[0] || null, tag: c.tag };
  }

  play(from = this.current) {
    if (!synth || !this.spans.length) return;
    this.current = Math.min(Math.max(from, 0), this.spans.length - 1);
    this.stop();
    const myGen = this.gen;
    // A short gap after cancel() avoids a Chrome/Edge bug where the next speech is dropped.
    this.timer = setTimeout(() => {
      if (this.gen !== myGen) return;
      const { voice, tag } = this.pickVoice();
      this.cb.onVoice?.(tag, !!voice);
      // Swahili/English voices stumble on the Luganda letter ŋ; "n" is the closest sound
      // and keeps highlight positions aligned (same length).
      const flat = tag !== this.tag && (this.tag === "lg" || this.tag === "xog");
      // Only a few sentences wait in the engine's queue; each finished one adds the next. After a title or a
      // paragraph nothing more is queued until the pause has passed, so the gap is a real silence.
      const AHEAD = 4;
      const last = this.spans.length - 1;
      const pauseAfter = (k) => (this.pauses[k] || 0) * this.pauseScale;
      let queued = this.current - 1;     // last sentence handed to the speech engine
      let spoken = this.current - 1;     // last sentence the engine finished
      let holding = false;               // waiting out a pause
      const speak = (k) => {
        const { start, end } = this.spans[k];
        let s = this.text.slice(start, end);
        if (flat) s = s.replace(/ŋ/g, "n").replace(/Ŋ/g, "N");
        const said = speakable(s, tag);
        const u = new SpeechSynthesisUtterance(said.text);
        u.lang = voice ? voice.lang : tag;
        if (voice) u.voice = voice;
        const first = this.pauses.findIndex((p) => p >= 1100);
        const own = (this.pauses[k] || 0) >= 1100 && this.roleVoices?.[k === first ? "title" : "sub"];
        const other = own && allVoices().find((v) => v.voiceURI === own);
        if (other) { u.voice = other; u.lang = other.lang; }
        const isTitle = (this.pauses[k] || 0) >= 1100;      // a title: a little slower and higher
        u.rate = isTitle ? this.rate * 0.9 : this.rate;
        u.pitch = isTitle ? 1.08 : 1;
        u.onstart = () => {
          if (this.gen !== myGen) return;
          this.current = k;
          this.cb.onRange?.(k, this.spans.length);
        };
        u.onboundary = (e) => {                       // word by word, when the voice reports it
          if (this.gen !== myGen || (e.name && e.name !== "word")) return;
          let start = e.charIndex;
          let len = e.charLength;
          if (!len) {                                  // length not reported: take the word that starts here
            const m = /^(\s*)(\S+)/.exec(said.text.slice(start));
            if (m) { start += m[1].length; len = m[2].length; } else len = 1;
          }
          this.cb.onWord?.(k, ...original(said, start, len));
        };
        u.onend = () => {
          if (this.gen !== myGen) return;
          spoken = k;
          if (k === last) { this.cb.onFinished?.(); return; }
          if (holding && k === queued) {
            setTimeout(() => { if (this.gen === myGen) { holding = false; refill(); } }, pauseAfter(k));
          } else refill();
        };
        // Errors from cancel() ("interrupted"/"canceled") are expected and ignored.
        synth.speak(u);
      };
      const refill = () => {
        while (!holding && queued < last && queued - spoken < AHEAD) {
          const k = ++queued;
          speak(k);
          if (pauseAfter(k) > 0) holding = true;
        }
      };
      refill();
    }, 60);
  }

  stop() {
    this.gen++;
    clearTimeout(this.timer);
    if (synth) synth.cancel();
  }

  pause() { this.stop(); }

  skip(delta) {
    this.play(Math.min(Math.max(this.current + delta, 0), Math.max(this.spans.length - 1, 0)));
  }

  /** Pause reading after this many minutes (0 = off). */
  sleep(min) {
    clearTimeout(this.sleepTimer);
    this.sleepTimer = null;
    if (min > 0) this.sleepTimer = setTimeout(() => { this.pause(); this.cb.onSleep?.(); }, min * 60000);
  }
}

/** Same calls as Speaker, but the Android app does the speaking, in the background. */
export class NativeSpeaker {
  constructor(cb, native) {
    this.cb = cb;
    this.native = native;
    this.text = "";
    this.tag = "en";
    this.spans = [];
    this.items = [];
    this.pauses = [];
    this.current = 0;
    this.rate = 1;
    this.voiceURI = null;      // voices are chosen in the phone's own text-to-speech settings
    this.title = "Reader";
    this.loaded = false;       // has the app been given the current sentences?
    this.token = "";           // marks our sentences, so we notice if the Reader button replaced them
    this.sleepMin = 0;
    window.onNative = (ev) => this.handle(ev);
  }

  load(text, tag) {
    this.stop();
    this.text = text;
    this.tag = tag;
    this.current = 0;
    this.spans = sentenceSpans(text);
    this.said = this.spans.map(({ start, end }) => speakable(text.slice(start, end), tag));
    this.items = this.said.map((x) => x.text);
    this.pauses = sentencePauses(text, this.spans);
    this.loaded = false;
    this.token = Math.random().toString(36).slice(2) + Date.now().toString(36);
  }

  get count() { return this.spans.length; }

  pickVoice() { return { voice: { native: true }, tag: this.tag }; }

  play(from = this.current) {
    if (!this.spans.length) return;
    this.current = Math.min(Math.max(from, 0), this.spans.length - 1);
    let ours = false;
    try { ours = this.native.playerToken() === this.token; } catch { /* older app */ }
    if (!this.loaded || !ours) {              // first time, or the Reader button read something else in between
      this.native.playerLoad(JSON.stringify(this.items), this.tag, this.title || "Reader", this.token, JSON.stringify(this.pauses));
      this.loaded = true;
    }
    this.native.playerPlay(this.current, Number(this.rate), this.sleepMin);
  }

  pause() { try { this.native.playerPause(); } catch { /* app not ready */ } }
  stop() { try { this.native.playerStop(); } catch { /* app not ready */ } }
  skip(delta) {
    this.play(Math.min(Math.max(this.current + delta, 0), Math.max(this.spans.length - 1, 0)));
  }
  sleep(min) {
    this.sleepMin = min;
    try { this.native.playerSleep(min); } catch { /* app not ready */ }
  }

  /** Events from the app's player. */
  handle(ev) {
    switch (ev.t) {
      case "range": this.current = ev.k; this.cb.onRange?.(ev.k, this.spans.length); break;
      case "word": if (this.said?.[ev.k]) this.cb.onWord?.(ev.k, ...original(this.said[ev.k], ev.s, ev.l)); break;
      case "voice": this.cb.onVoice?.(ev.tag, ev.has); break;
      case "state": if (ev.k != null) this.current = ev.k; this.cb.onState?.(!!ev.playing); break;
      case "done": this.cb.onFinished?.(); break;
      case "sleep": this.cb.onSleep?.(); break;
    }
  }
}
