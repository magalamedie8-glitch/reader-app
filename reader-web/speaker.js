// Reads text sentence by sentence with the browser's own voices (port of Speaker.kt).
// Voice order: the voice the user picked, then a voice for the language,
// then Swahili, then English.

const synth = window.speechSynthesis;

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

export class Speaker {
  /**
   * cb.onVoice(usedTag, hasVoice)   which language is really being spoken
   * cb.onRange(index, total)        sentence now being read
   * cb.onFinished()
   */
  constructor(cb) {
    this.cb = cb;
    this.text = "";
    this.tag = "en";
    this.spans = [];          // [{start, end}] of each sentence in the text
    this.current = 0;
    this.rate = 1;
    this.voiceURI = null;     // null = automatic
    this.gen = 0;
    this.timer = null;
  }

  load(text, tag) {
    this.stop();
    this.text = text;
    this.tag = tag;
    this.current = 0;
    this.spans = [...text.matchAll(/[^.!?\n]+[.!?]*/g)]
      .filter((m) => m[0].trim())
      .map((m) => ({ start: m.index, end: m.index + m[0].length }));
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
      for (let k = this.current; k < this.spans.length; k++) {
        const { start, end } = this.spans[k];
        let s = this.text.slice(start, end);
        if (flat) s = s.replace(/ŋ/g, "n").replace(/Ŋ/g, "N");
        const u = new SpeechSynthesisUtterance(s);
        u.lang = voice ? voice.lang : tag;
        if (voice) u.voice = voice;
        u.rate = this.rate;
        u.onstart = () => {
          if (this.gen !== myGen) return;
          this.current = k;
          this.cb.onRange?.(k, this.spans.length);
        };
        u.onend = () => {
          if (this.gen === myGen && k === this.spans.length - 1) this.cb.onFinished?.();
        };
        // Errors from cancel() ("interrupted"/"canceled") are expected and ignored.
        synth.speak(u);
      }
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
}
