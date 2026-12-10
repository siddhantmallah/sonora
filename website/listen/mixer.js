/* Radioly's Smart mix, for the web player. The same listening as the app (MixAnalysis.kt):
 * the end of the playing song and the start of the next are read ahead of time, for where
 * the sound really stops and starts, whether it fades, and the beat. Then the transition:
 *   BEATMATCH  the beats fit: the next song is nudged to the old one's tempo (pitch kept)
 *              and comes in on a bar line, kick on kick; bass swapped halfway, the old one
 *              filtered away.
 *   BLEND      a fade-out or a quiet intro: a long equal-power blend, bass swapped.
 *   CUT        two full-on songs that don't fit: the old one sweeps out through the filter
 *              in under two seconds and the new one comes in as it goes.
 * Plain functions first (tested in the browser console with made-up songs), then reading
 * MP3s over the network, then the two decks. */

const HOP = 10; // ms
/** The beat must be this steady (0..1) and hit this hard to be matched; tempos at most this far apart. */
export const TUNE = { minConfidence: 0.2, minPunch: 0.6, maxStretch: 0.06 };

const pct = (x, q, from = 0, to = x.length) => {
  const a = Math.max(0, Math.min(from, x.length)), b = Math.max(a, Math.min(to, x.length));
  if (b <= a) return NaN;
  const s = Float32Array.from(x.subarray ? x.subarray(a, b) : x.slice(a, b)).sort();
  return s[Math.floor((s.length - 1) * q)];
};
const movAvg = (x, half) => {
  const n = x.length, pre = new Float64Array(n + 1);
  for (let i = 0; i < n; i++) pre[i + 1] = pre[i] + x[i];
  const out = new Float32Array(n);
  for (let i = 0; i < n; i++) { const a = Math.max(0, i - half), b = Math.min(n, i + half + 1); out[i] = (pre[b] - pre[a]) / (b - a); }
  return out;
};
const rise = c => {
  const n = c.length, d = new Float32Array(n);
  for (let i = 1; i < n; i++) d[i] = Math.max(0, c[i] - c[i - 1]);
  const avg = movAvg(d, 25);
  for (let i = 0; i < n; i++) d[i] = Math.max(0, d[i] - avg[i]);
  return d;
};

/** Loudness and onsets in 10 ms steps of mono [data] at [rate] Hz, starting [startMs] into the song. */
export function envelope(data, rate, startMs) {
  const hop = Math.max(1, Math.round(rate * HOP / 1000)), n = Math.floor(data.length / hop);
  const db = new Float32Array(n), full = new Float32Array(n), low = new Float32Array(n);
  const a = Math.exp(-2 * Math.PI * 150 / rate);
  let l1 = 0, l2 = 0;
  for (let i = 0; i < n; i++) {
    let e = 0, el = 0;
    for (let j = i * hop; j < (i + 1) * hop; j++) {
      const x = data[j];
      l1 = (1 - a) * x + a * l1; l2 = (1 - a) * l1 + a * l2;
      e += x * x; el += l2 * l2;
    }
    e /= hop; el /= hop;
    db[i] = 10 * Math.log10(e + 1e-10);
    full[i] = Math.log(1 + 1000 * e);
    low[i] = Math.log(1 + 4000 * el);
  }
  const onF = rise(full), onL = rise(low);
  const nf = Math.max(pct(onF, 0.95), 1e-6), nl = Math.max(pct(onL, 0.95), 1e-6);
  const onset = new Float32Array(n);
  for (let i = 0; i < n; i++) onset[i] = 0.4 * onF[i] / nf + 0.6 * onL[i] / nl;
  const hopMs = hop * 1000 / rate;
  return {
    startMs, hopMs, db, smooth: movAvg(db, 75), onset, lowOnset: onL,
    punch: Math.max(pct(onF, 0.99), pct(onL, 0.99)),
    get size() { return db.length; },
    msAt: i => startMs + i * hopMs,
    indexAt: ms => Math.floor((ms - startMs) / hopMs),
  };
}

const interp = (o, x) => {
  const i = Math.floor(x), f = x - i, a = o[i], b = o[Math.min(i + 1, o.length - 1)];
  return Math.max(a * (1 - f) + b * f, Math.max(a, b) * 0.85);
};
const comb = (o, period, phase) => {
  let s = 0, c = 0;
  for (let x = phase; x < o.length - 1; x += period) { s += interp(o, x); c++; }
  return c ? s / c : 0;
};

/** The beat between [fromMs] and [toMs]: { periodMs, phaseMs, confidence, downbeat }, or null. */
export function findBeats(env, fromMs, toMs) {
  const a = Math.max(0, Math.min(env.indexAt(fromMs), env.size)), b = Math.max(a, Math.min(env.indexAt(toMs), env.size));
  if (b - a < 800 || env.punch < TUNE.minPunch) return null;
  const o = env.onset.subarray(a, b), n = o.length;
  let mean = 0; for (const v of o) mean += v; mean /= n;
  const c = new Float32Array(n); let energy = 0;
  for (let i = 0; i < n; i++) { c[i] = o[i] - mean; energy += c[i] * c[i]; }
  energy /= n; if (energy < 1e-12) return null;
  const minLag = Math.floor(60000 / 180 / env.hopMs), maxLag = Math.ceil(60000 / 70 / env.hopMs);
  let bestLag = -1, bestVal = 0, bestAcf = 0;
  for (let lag = minLag; lag <= maxLag; lag++) {
    let s = 0; for (let i = 0; i < n - lag; i++) s += c[i] * c[i + lag];
    s /= n - lag;
    const bpm = 60000 / (lag * env.hopMs);
    const prior = Math.exp(-0.5 * Math.pow(Math.log2(bpm / 120) / 0.9, 2));
    if (s * prior > bestVal) { bestVal = s * prior; bestLag = lag; bestAcf = s / energy; }
  }
  if (bestLag < 0) return null;
  let bestP = bestLag, bestPhi = 0, bestScore = -1;
  for (let p = bestLag - 1.5; p <= bestLag + 1.5; p += 0.02) {
    let top = -1, topPhi = 0;
    for (let phi = 0; phi < p; phi += 0.5) { const s = comb(o, p, phi); if (s > top) { top = s; topPhi = phi; } }
    if (top > bestScore) { bestScore = top; bestP = p; bestPhi = topPhi; }
  }
  const low = env.lowOnset.subarray(a, b), bars = [0, 0, 0, 0];
  for (let x = bestPhi, k = 0; x < n - 1; x += bestP, k++) bars[k % 4] += interp(low, x);
  const down = bars.indexOf(Math.max(...bars));
  const grid = { periodMs: bestP * env.hopMs, phaseMs: env.msAt(a) + bestPhi * env.hopMs - env.hopMs / 2, confidence: bestAcf, downbeat: down };
  return grid.confidence >= TUNE.minConfidence ? grid : null;
}

const mod4 = k => ((k % 4) + 4) % 4;
const isDown = (g, k) => mod4(k - g.downbeat) === 0;
const downAtOrAfter = (g, ms) => { let k = Math.ceil((ms - g.phaseMs) / g.periodMs - 1e-6); while (!isDown(g, k)) k++; return g.phaseMs + k * g.periodMs; };
const downAtOrBefore = (g, ms) => { let k = Math.floor((ms - g.phaseMs) / g.periodMs + 1e-6); while (!isDown(g, k)) k--; return g.phaseMs + k * g.periodMs; };

/** The end of a song, from its last ~45 s. */
export function analyzeTail(env, durationMs) {
  if (env.size < 500) return null;
  const body = pct(env.db, 0.7, 0, Math.floor(env.size * 0.6));
  if (!(body > -50)) return null;
  const floor = Math.max(body - 30, -60);
  let last = env.size - 1;
  while (last > 0 && env.db[last] < floor) last--;
  const endMs = Math.min(durationMs, env.msAt(last) + 120);
  let i = last;
  while (i > 0 && env.smooth[i - 1] <= body - 3) i--;
  let outro = null;
  if (last - i >= 250) {
    let s = 0; for (let j = i; j <= last; j++) s += env.db[j];
    if (s / (last - i + 1) <= body - 6) outro = env.msAt(i);
  }
  return { endMs, bodyDb: body, outroStartMs: outro, grid: findBeats(env, Math.max(env.startMs, endMs - 30000), endMs) };
}

/** The start of a song, from its first ~40 s. */
export function analyzeHead(env) {
  if (env.size < 500) return null;
  const body = pct(env.db, 0.7, Math.min(500, Math.floor(env.size / 4)), env.size);
  if (!(body > -50)) return null;
  const floor = Math.max(body - 30, -60);
  let first = 0;
  while (first < env.size - 1 && env.db[first] < floor) first++;
  const startMs = Math.max(0, env.msAt(first) - 30);
  let i = first;
  while (i < env.size - 1 && env.smooth[i] <= body - 6) i++;
  return { startMs, bodyDb: body, introEndMs: i - first >= 250 ? env.msAt(i) : null, grid: findBeats(env, startMs, startMs + 32000) };
}

/** The transition from [tail] into [head]. [settingMs]: how long a blend may be; [earliestMs]: the first usable moment. */
export function plan(tail, head, settingMs, earliestMs) {
  const inDb = Math.max(-6, Math.min(0, tail.bodyDb - head.bodyDb));
  const outDb = Math.max(-6, Math.min(0, head.bodyDb - tail.bodyDb)) * 0.5;
  const usable = earliestMs + 1500;
  const tg = tail.grid, hg = head.grid;
  if (tg && hg) {
    const [mult, rate] = [1, 0.5, 2].map(m => [m, hg.periodMs * m / tg.periodMs]).sort((x, y) => Math.abs(Math.log(x[1])) - Math.abs(Math.log(y[1])))[0];
    if (Math.abs(rate - 1) <= TUNE.maxStretch) {
      let beats = settingMs >= 9000 ? 32 : 16;
      while (beats > 8 && tail.endMs - beats * tg.periodMs < usable) beats /= 2;
      const outStart = downAtOrBefore(tg, tail.endMs - beats * tg.periodMs);
      if (outStart >= usable) {
        const inStart = Math.max(0, downAtOrAfter(hg, head.startMs - 20));
        return { style: 'beatmatch', outStartMs: outStart, outEndMs: tail.endMs, inStartMs: inStart, rate, inDelayMs: 0, inGainDb: inDb, outGainDb: outDb,
          note: `beat-matched ${(60000 / hg.periodMs).toFixed(1)} → ${(60000 / tg.periodMs).toFixed(1)} BPM${mult !== 1 ? ` (×${mult})` : ''}, ${beats} beats` };
      }
    }
  }
  if (tail.outroStartMs != null || head.introEndMs != null) {
    const longest = Math.max(3000, Math.min(14000, settingMs + 4000));
    let start = tail.outroStartMs != null ? Math.max(tail.outroStartMs, tail.endMs - longest)
      : tail.endMs - Math.max(3000, Math.min(8000, Math.min(settingMs, head.introEndMs - head.startMs)));
    start = Math.min(Math.max(start, usable), tail.endMs - 2000);
    return { style: 'blend', outStartMs: start, outEndMs: tail.endMs, inStartMs: head.startMs, rate: 1, inDelayMs: 0, inGainDb: inDb, outGainDb: outDb,
      note: tail.outroStartMs != null ? 'blend over the fade-out' : 'blend under the quiet intro' };
  }
  const start = Math.max(tail.endMs - 1800, usable);
  return { style: 'cut', outStartMs: start, outEndMs: tail.endMs, inStartMs: head.startMs, rate: 1, inDelayMs: (tail.endMs - start) * 0.8, inGainDb: 0, outGainDb: 0, note: 'filter cut on the end' };
}

const smooth = x => { const c = Math.max(0, Math.min(1, x)); return c * c * (3 - 2 * c); };
const Q = Math.PI / 2;
/** The mixer's knobs at [t] (0 → 1): volumes (equal power), bass (dB) and the old song's high-pass (Hz, 0 = off). */
export function frame(style, t) {
  if (style === 'beatmatch') {
    const x = Math.pow(smooth(t), 0.85), swap = smooth((t - 0.45) / 0.1);
    return { inGain: Math.sin(Q * x), outGain: Math.cos(Q * x), inBassDb: -15 * (1 - swap), outBassDb: -15 * swap, outHpHz: t < 0.6 ? 0 : 30 * Math.pow(16, smooth((t - 0.6) / 0.4)) };
  }
  if (style === 'blend') {
    const x = smooth(t), swap = smooth((t - 0.44) / 0.12);
    return { inGain: Math.sin(Q * x), outGain: Math.cos(Q * x), inBassDb: -12 * (1 - swap), outBassDb: -12 * swap, outHpHz: t < 0.5 ? 0 : 30 * Math.pow(10, smooth((t - 0.5) / 0.5)) };
  }
  if (style === 'cut') {
    return { inGain: t < 0.8 ? 0 : Math.sin(Q * smooth((t - 0.8) / 0.15)), outGain: Math.cos(Q * smooth(t)), inBassDb: 0, outBassDb: 0, outHpHz: 30 * Math.pow(40, smooth(t)) };
  }
  const c = Math.max(0, Math.min(1, t));
  return { inGain: Math.sin(Q * c), outGain: Math.cos(Q * c), inBassDb: 0, outBassDb: 0, outHpHz: 0 };
}

// ---------------------------------------------------------------- reading songs over the network
/* Audius serves 320 kb/s constant-bitrate MP3s and answers range requests from any page.
 * The start of a song is decoded from its first byte (so its times are exact); the end from
 * a byte a little over 45 s before it, its time worked out frame by frame: every MP3 frame
 * holds 1152 samples, so the frame number gives the time. */

const BITRATES = [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320]; // MPEG-1 Layer III, kb/s
const RATES = [44100, 48000, 32000];
const header = (b, i) => {
  if (b[i] !== 0xff || (b[i + 1] & 0xfe) !== 0xfa) return null; // MPEG-1, Layer III
  const br = BITRATES[b[i + 2] >> 4], sr = RATES[(b[i + 2] >> 2) & 3];
  if (!br || !sr) return null;
  return { kbps: br, sr, len: Math.floor(144000 * br / sr) + ((b[i + 2] >> 1) & 1) };
};
const range = async (url, from, to, signal) => {
  const r = await fetch(url, { headers: { Range: `bytes=${from}-${to}` }, signal });
  if (r.status !== 206 && !(r.status === 200 && from === 0)) throw new Error(`range ${r.status}`);
  return new Uint8Array(await r.arrayBuffer());
};
/* An encoder's start-up samples, which players trim (so the song's time 0 is after them): from the
 * LAME tag in the info frame when there is one, else the usual 576, plus the decoder's own 529. */
const skipOf = (b, i) => {
  const s = String.fromCharCode(...b.subarray(i, Math.min(b.length, i + 400)));
  const at = Math.max(s.indexOf('LAME'), s.indexOf('Lavc'), s.indexOf('Lavf'));
  const delay = at >= 0 && i + at + 23 < b.length ? (b[i + at + 21] << 4) | (b[i + at + 22] >> 4) : 576;
  return (delay > 0 && delay < 3000 ? delay : 576) + 529;
};
/** Where the audio starts (after the ID3 tag), its bitrate, and whether the first frame is an info frame. */
const layout = async (url, signal) => {
  const head = await range(url, 0, 65535, signal);
  let at = 0;
  if (head[0] === 0x49 && head[1] === 0x44 && head[2] === 0x33) at = 10 + ((head[6] & 127) << 21 | (head[7] & 127) << 14 | (head[8] & 127) << 7 | (head[9] & 127)) + (head[5] & 0x10 ? 10 : 0);
  if (at > head.length - 4) {
    const more = await range(url, at, at + 4095, signal);
    const h = header(more, 0); if (!h) return null;
    const info = /Xing|Info/.test(String.fromCharCode(...more.subarray(0, 64)));
    return { audioAt: at, ...h, info, skip: info ? skipOf(more, 0) : 0 };
  }
  for (let i = at; i < Math.min(head.length - 4, at + 8192); i++) {
    const h = header(head, i);
    if (!h || !header(head, i + h.len)) continue;
    const info = /Xing|Info/.test(String.fromCharCode(...head.subarray(i, i + 64)));
    return { audioAt: i, ...h, info, skip: info ? skipOf(head, i) : 0 };
  }
  return null;
};
const mono = (buf, target = 11025) => {
  const f = Math.max(1, Math.round(buf.sampleRate / target)), n = Math.floor(buf.length / f), out = new Float32Array(n);
  const chs = Array.from({ length: buf.numberOfChannels }, (_, c) => buf.getChannelData(c));
  for (let i = 0; i < n; i++) {
    let s = 0; for (let j = i * f; j < (i + 1) * f; j++) for (const ch of chs) s += ch[j];
    out[i] = s / (f * chs.length);
  }
  return { data: out, rate: buf.sampleRate / f };
};

/** The end of a song: the decoded last ~45 s, read for its shape. */
export async function hearTail(ctx, url, durationMs, signal) {
  const L = await layout(url, signal); if (!L) return null;
  const bytesPerMs = L.kbps / 8;
  const frameMs = 1152000 / L.sr, frameLen = 144000 * L.kbps / L.sr;
  const fromMs = Math.max(0, durationMs - 46000);
  const from = Math.floor(L.audioAt + fromMs * bytesPerMs);
  const bytes = await range(url, from, from + Math.ceil(47000 * bytesPerMs), signal);
  // Start on a real frame (one whose next frame is where it says), and count frames from the first.
  let s = 0; while (s < 4096 && !(header(bytes, s) && header(bytes, s + header(bytes, s).len))) s++;
  if (s >= 4096) return null;
  const k = Math.round((from + s - L.audioAt) / frameLen) - (L.info ? 1 : 0);
  const buf = await ctx.decodeAudioData(bytes.slice(s).buffer);
  const m = mono(buf);
  return analyzeTail(envelope(m.data, m.rate, k * frameMs - L.skip * 1000 / L.sr), durationMs);
}

/** The start of a song: its first ~40 s, decoded from the top. */
export async function hearHead(ctx, url, signal) {
  const env = await headEnvelope(ctx, url, signal);
  return env && analyzeHead(env);
}
export async function headEnvelope(ctx, url, signal) {
  const L = await layout(url, signal); if (!L) return null;
  const bytes = await range(url, 0, L.audioAt + Math.ceil(41000 * L.kbps / 8), signal);
  const buf = await ctx.decodeAudioData(bytes.buffer);
  const m = mono(buf);
  return envelope(m.data, m.rate, 0);
}

// ---------------------------------------------------------------- the two decks
/* The next song plays on the second deck: cued at its first beat, started early and silent
 * to lock onto the old one's beat (by nudging its speed, pitch kept), then mixed in with the
 * knobs above. When the mix starts, the page hands the song over to that deck, so the player
 * bar shows the new song as it comes in; the old one fades out on the other deck. Afterwards
 * a beat-matched song eases back to its own speed, too slowly to hear.
 *
 * api: { decks: [{ el, shelf, hp, gain }] (two, each through WebAudio), ctx(),
 *        current(): { el, item } | null, upNext(): { item, index } | null, playing(),
 *        handover(index, el), log(msg) } */
export function createMixer(api) {
  const SETTING = 6000, PREROLL = 2500;
  const tails = new Map(), heads = new Map();
  let phase = 'idle', plan = null, planKey = '', listening = '', abort = null, gaveUp = '';
  let inDeck = null, outDeck = null, nextIndex = -1, started = false, startedAt = 0, learned = false;
  let latency = 80, cueMs = 0, lockErr = NaN, settleAt = 0, paused = false, lastLog = 0;

  const db = x => Math.pow(10, x / 20);
  const smoothstep = x => { const c = Math.max(0, Math.min(1, x)); return c * c * (3 - 2 * c); };
  const deckOf = el => api.decks.find(d => d.el === el);
  const knobs = (d, gain, bassDb, hpHz) => {
    const t = api.ctx().currentTime;
    d.gain.gain.setTargetAtTime(Math.max(0, Math.min(1, gain)), t, 0.015);
    d.shelf.gain.setTargetAtTime(bassDb, t, 0.03);
    d.hp.frequency.setTargetAtTime(Math.max(10, hpHz || 10), t, 0.04);
  };
  const neutral = d => { if (!d) return; knobs(d, 1, 0, 0); d.el.playbackRate = 1; };
  const stopDeck = d => { if (!d) return; d.el.pause(); d.el.removeAttribute('src'); d.el.load(); };
  const log = m => api.log && api.log(m);

  const disarm = (failed = false) => {
    if (failed) gaveUp = planKey; // don't keep retrying this one: it ends the plain way
    if (phase === 'cued' && inDeck) { stopDeck(inDeck); neutral(inDeck); }
    phase = 'idle'; plan = null; planKey = ''; inDeck = null; started = false;
  };
  const finish = () => {
    if (outDeck) { stopDeck(outDeck); neutral(outDeck); }
    if (inDeck) { const r = inDeck.el.playbackRate; knobs(inDeck, 1, 0, 0); inDeck.el.playbackRate = r; }
    outDeck = null;
    if (inDeck && plan && Math.abs(plan.rate - 1) > 0.002) { phase = 'settle'; settleAt = performance.now(); return; }
    if (inDeck) inDeck.el.playbackRate = 1;
    phase = 'idle'; plan = null; planKey = ''; inDeck = null;
  };

  const listen = (cur, nx, durMs) => {
    const key = `${cur.item.uid}>${nx.item.uid}`;
    if (listening === key) return;
    listening = key;
    if (abort) abort.abort();
    abort = new AbortController();
    const signal = abort.signal, ctx = api.ctx();
    (async () => {
      if (!tails.has(cur.item.uid)) {
        const t0 = performance.now();
        const t = await hearTail(ctx, cur.el.currentSrc || cur.item.urls[0], durMs, signal).catch(() => null);
        tails.set(cur.item.uid, t);
        log(`heard the end in ${Math.round(performance.now() - t0)} ms: ${t ? `ends ${Math.round(t.endMs)}, fade ${t.outroStartMs && Math.round(t.outroStartMs)}, ${t.grid ? (60000 / t.grid.periodMs).toFixed(1) + ' BPM' : 'no steady beat'}` : 'unreadable'}`);
      }
      if (!heads.has(nx.item.uid)) {
        const t0 = performance.now();
        let h = null;
        for (const u of nx.item.urls) { h = await hearHead(ctx, u, signal).catch(() => null); if (h) { h.url = u; break; } }
        heads.set(nx.item.uid, h);
        log(`heard the next start in ${Math.round(performance.now() - t0)} ms: ${h ? `starts ${Math.round(h.startMs)}, ${h.grid ? (60000 / h.grid.periodMs).toFixed(1) + ' BPM' : 'no steady beat'}` : 'unreadable'}`);
      }
      if (tails.size > 30) tails.clear();
      if (heads.size > 30) heads.clear();
    })();
  };

  /** Keeps the new song where the plan puts it against the old one: firmly while silent, gently once heard. */
  const deckTick = (posMs, playingNow) => {
    const p = plan, d = inDeck;
    const due = p.outStartMs + p.inDelayMs - (p.inStartMs - cueMs) / p.rate;
    if (!started) {
      if (posMs < due - latency) return true;
      if (d.el.readyState >= 3) {
        d.el.play().catch(() => {});
        started = true; startedAt = performance.now(); learned = false; lockErr = NaN;
      } else if (posMs > p.outStartMs + p.inDelayMs + 1000) {
        // Still loading when it should be heard. Before the mix: skip mixing this time. Mid-mix (the
        // page already shows it): play it as soon as it can, and stop locking it to the beat.
        if (phase !== 'mixing') { log('next song not ready: no mix this time'); return false; }
        d.el.play().catch(() => {}); started = true; startedAt = performance.now(); learned = true;
        if (p.style === 'beatmatch') { p.style = 'blend'; d.el.playbackRate = 1; p.rate = 1; }
        log('next song was late: blending instead');
      }
      return true;
    }
    if (p.style !== 'beatmatch' || !playingNow || d.el.paused) return true;
    const expected = p.inStartMs + (posMs - p.outStartMs - p.inDelayMs) * p.rate;
    const err = d.el.currentTime * 1000 - expected;
    if (!learned && performance.now() - startedAt > 500) { learned = true; latency = Math.max(0, Math.min(600, latency - err * 0.6 / p.rate)); }
    lockErr = isNaN(lockErr) ? err : lockErr + (err - lockErr) * 0.3;
    const e = lockErr, silent = posMs < p.outStartMs + 300;
    const k = Math.abs(e) <= 6 ? 0 : silent ? Math.max(-0.2, Math.min(0.2, e / 500)) : Math.abs(e) > 60 ? Math.max(-0.08, Math.min(0.08, e / 600)) : Math.max(-0.03, Math.min(0.03, e / 1000));
    const rate = p.rate * (1 - k);
    if (Math.abs(d.el.playbackRate - rate) > 0.0015) d.el.playbackRate = rate;
    if (performance.now() - lastLog > 1000) { lastLog = performance.now(); log(`beat lock: off by ${err.toFixed(0)} ms${silent ? ' (still silent)' : ''}`); }
    return true;
  };

  const tick = () => {
    if (phase === 'settle') {
      const u = Math.min(1, (performance.now() - settleAt) / 8000);
      if (!inDeck || !plan) { phase = 'idle'; return; }
      inDeck.el.playbackRate = plan.rate + (1 - plan.rate) * smoothstep(u);
      if (u >= 1) { inDeck.el.playbackRate = 1; phase = 'idle'; plan = null; planKey = ''; inDeck = null; }
      return;
    }
    if (phase === 'mixing') return mixTick();
    const cur = api.current();
    if (!cur || !deckOf(cur.el) || cur.item.kind !== 'mix' || !isFinite(cur.el.duration)) { if (phase !== 'idle') disarm(); return; }
    if (!api.playing()) { if (phase === 'cued' && started) disarm(); return; }
    const nx = api.upNext();
    if (!nx || nx.item.kind !== 'mix') { if (phase !== 'idle') disarm(); return; }
    const dur = cur.el.duration * 1000, pos = cur.el.currentTime * 1000, remaining = dur - pos;
    if (dur < 45000) return;
    const key = `${cur.item.uid}>${nx.item.uid}`;
    if (key === gaveUp) return;
    if (phase === 'cued' && key !== planKey) { log('the queue changed: re-planning'); disarm(); }
    if (remaining < 80000) listen(cur, nx, dur);

    if (!plan || planKey !== key) {
      plan = null;
      const heardT = tails.has(cur.item.uid), heardH = heads.has(nx.item.uid);
      const t = tails.get(cur.item.uid), h = heads.get(nx.item.uid);
      if (t && h) {
        const p = MixPlan(t, h, pos);
        if (p) { plan = p; planKey = key; plan.url = h.url; log(`plan: ${p.note}; old ${Math.round(p.outStartMs)}→${Math.round(p.outEndMs)} ms, new from ${Math.round(p.inStartMs)} ms`); }
      }
      if (!plan && remaining < SETTING + 12000 && ((heardT && heardH) || remaining < SETTING + 7000)) {
        const end = dur - 300;
        plan = { style: 'blend', outStartMs: Math.max(pos + 3000, end - SETTING), outEndMs: end, inStartMs: 0, rate: 1, inDelayMs: 0, inGainDb: 0, outGainDb: 0, note: 'plain blend', url: nx.item.urls[0] };
        planKey = key;
        log('plan: plain blend over the end');
      }
    }
    if (!plan) return;
    if (phase === 'idle' && pos >= plan.outStartMs - 10000) {
      inDeck = api.decks.find(d => d.el !== cur.el);
      nextIndex = nx.index;
      cueMs = plan.style === 'beatmatch' ? Math.max(0, plan.inStartMs - PREROLL * plan.rate) : plan.inStartMs;
      knobs(inDeck, 0, plan.style === 'cut' ? 0 : -15, 0);
      const el = inDeck.el;
      el.preservesPitch = true;
      el.volume = cur.el.volume;
      el.src = plan.url;
      el.preload = 'auto';
      const seekTo = () => { el.currentTime = cueMs / 1000; el.playbackRate = plan ? plan.rate : 1; };
      el.addEventListener('loadedmetadata', seekTo, { once: true });
      started = false;
      phase = 'cued';
      log(`cued the next song at ${Math.round(cueMs)} ms`);
      return;
    }
    if (phase === 'cued') {
      if (inDeck.el.error) { log('next song failed to load: no mix'); disarm(true); return; }
      if (!deckTick(pos, true)) { disarm(true); return; }
      if (pos >= plan.outStartMs - 10 && (started || plan.inDelayMs > 0)) {
        outDeck = deckOf(cur.el);
        phase = 'mixing';
        log(`mixing: ${plan.note}`);
        api.handover(nextIndex, inDeck.el);
        mixTick();
      }
    }
  };

  const MixPlan = (t, h, pos) => {
    const p = plan_(t, h, SETTING, pos + 8000);
    return p.outStartMs > pos + 4000 && p.outEndMs - p.outStartMs >= 1000 ? p : null;
  };

  const mixTick = () => {
    if (!outDeck || !inDeck || !plan) return finish();
    if (paused) return;
    const pos = outDeck.el.currentTime * 1000;
    if (!deckTick(pos, !outDeck.el.paused)) return finish();
    const t = Math.max(0, Math.min(1, (pos - plan.outStartMs) / (plan.outEndMs - plan.outStartMs)));
    const f = frame(plan.style, t);
    const inDb = plan.inGainDb * (1 - smoothstep((t - 0.5) / 0.45)), outDb = plan.outGainDb * smoothstep(t / 0.3);
    knobs(outDeck, f.outGain * db(outDb), f.outBassDb, f.outHpHz);
    knobs(inDeck, f.inGain * db(inDb), f.inBassDb, 0);
    if (t >= 1 || outDeck.el.ended) { log('mix done'); finish(); }
  };

  setInterval(() => { try { tick(); } catch (e) { log(`mixer: ${e.message}`); } }, 25);

  return {
    /** You pressed pause: both decks stop, and the mix carries on where it was when you play again. */
    pause() {
      paused = true;
      if (phase === 'mixing' && outDeck) outDeck.el.pause();
      if (phase === 'cued') disarm();
    },
    resume() {
      paused = false;
      if (phase === 'mixing' && outDeck) outDeck.el.play().catch(() => {});
    },
    /** You skipped, seeked or chose something else: the mix ends here, cleanly. */
    cancel() {
      if (phase === 'mixing' || phase === 'settle') {
        if (outDeck) { stopDeck(outDeck); outDeck = null; }
        phase = 'idle'; plan = null; planKey = ''; inDeck = null;
      } else if (phase === 'cued') disarm();
      api.decks.forEach(neutral);
      paused = false;
    },
    get busy() { return phase !== 'idle'; },
    get state() { return { phase, plan, latency }; },
  };
}
const plan_ = plan;
