/* Radioly on TV: the page a Chromecast or Google TV opens when Radioly casts to it.
 * Design and code © 2026 Radioly, all rights reserved.
 *
 * The phone sends songs as usual (each one an address on the phone's own little server, or a radio stream); the
 * Cast framework plays them in the <audio> here, and the TV's remote and the phone control it as with any cast.
 * Around it this page draws the song: the still cover, the title, a wave for the seek bar, the visualizer behind,
 * all in the cover's colour. When music videos are switched on (on the phone, in Cast to), the song's video plays
 * silently behind instead, kept in step with the song.
 *
 * This page is HTTPS and the phone's server is plain HTTP on the Wi-Fi, so the page only ever *plays* from the
 * phone (audio, video, pictures: media a TV may load over HTTP) and never fetches from it; the phone's settings
 * come over the Cast session's own message channel.
 *
 * Opened anywhere else with ?demo, it plays a song from the web player's catalogue, to preview the layout
 * (&video=<url> previews the video layout). */

import { Viz } from '../listen/viz.js';

const $ = id => document.getElementById(id);
const body = document.body, media = $('media'), vid = $('vid');
const params = new URLSearchParams(location.search);
const DEMO = params.has('demo');
const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const fmt = s => { if (!isFinite(s) || s < 0) s = 0; s = Math.floor(s); const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = String(s % 60).padStart(2, '0'); return h ? `${h}:${String(m).padStart(2, '0')}:${x}` : `${m}:${x}`; };
const getJson = async (url, ms = 4000) => {
  const c = new AbortController(), t = setTimeout(() => c.abort(), ms);
  try { const r = await fetch(url, { signal: c.signal }); return r.ok ? await r.json() : null; }
  catch { return null; } finally { clearTimeout(t); }
};

// ---------------------------------------------------------------- what's playing

/** The song on screen: { url, base, title, artist, art, live }. base is the phone's server, when the song comes from it. */
let now = null;
/** Music videos on or off, as the phone last said (remembered for the next cast). */
const NS = 'urn:x-cast:in.radioly.tv';
let videoOn = (() => { try { return localStorage.getItem('radioly.tv.video') === '1'; } catch { return false; } })();
const setVideoOn = on => {
  if (on === videoOn) return;
  videoOn = on;
  try { localStorage.setItem('radioly.tv.video', on ? '1' : '0'); } catch {}
  vidFor = '';
  if (on) findVideo(); else hideVideo();
};
/** The phone's server behind a song's address: http://<ip>:<port>/<token>. */
const serverOf = url => (/^(https?:\/\/[^/]+\/[0-9a-f]{16})\/(song|yt)\//i.exec(url || '') || [])[1] || '';

const show = it => {
  now = it;
  body.classList.toggle('idle', !it);
  if (!it) { hideVideo(); return; }
  $('title').textContent = it.title || 'Radioly';
  $('artist').textContent = it.artist || '';
  const img = $('artImg');
  img.classList.remove('on');
  if (it.art) { img.onload = () => img.classList.add('on'); img.onerror = () => img.classList.remove('on'); img.src = it.art; }
  else img.removeAttribute('src');
  tint(it.art, it.title);
  paintState();
  hideVideo();
  vidFor = '';
  findVideo();
};

const showNext = next => {
  $('next').hidden = !next;
  if (next) { $('nextTitle').textContent = next.title || ''; $('nextArtist').textContent = next.artist || ''; }
};

// ---------------------------------------------------------------- colour from the cover

const tint = (url, title) => {
  const set = (h, s) => {
    body.style.setProperty('--art', `hsl(${Math.round(h)} ${Math.round(clamp(s, .55, .9) * 100)}% 60%)`);
    body.style.setProperty('--art-d', `hsl(${Math.round(h)} ${Math.round(clamp(s * .7, .3, .6) * 100)}% 10%)`);
    viz.tint = hsl2rgb(h, clamp(s, .6, .95), .6);
  };
  // Until the cover answers (or if it can't be read): a colour from the title, so each song still has its own.
  let hash = 0; for (const ch of title || '') hash = (hash * 31 + ch.charCodeAt(0)) | 0;
  set(Math.abs(hash) % 360, .7);
  if (!url) return;
  const img = new Image();
  img.crossOrigin = 'anonymous';
  img.onload = () => {
    try {
      const c = document.createElement('canvas'); c.width = c.height = 24;
      const g = c.getContext('2d', { willReadFrequently: true }); g.drawImage(img, 0, 0, 24, 24);
      const d = g.getImageData(0, 0, 24, 24).data;
      // The cover's most colourful hue, weighted by how vivid each pixel is.
      let x = 0, y = 0, w = 0, ss = 0;
      for (let i = 0; i < d.length; i += 4) {
        const [h, s, l] = rgb2hsl(d[i], d[i + 1], d[i + 2]);
        const k = s * (1 - Math.abs(l - .5) * 2) ** 2;
        x += Math.cos(h / 180 * Math.PI) * k; y += Math.sin(h / 180 * Math.PI) * k; w += k; ss += s * k;
      }
      if (w > .5) set((Math.atan2(y, x) * 180 / Math.PI + 360) % 360, ss / w);
    } catch {}
  };
  img.src = url;
};
const rgb2hsl = (r, g, b) => {
  r /= 255; g /= 255; b /= 255;
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b), l = (mx + mn) / 2;
  if (mx === mn) return [0, 0, l];
  const d = mx - mn, s = l > .5 ? d / (2 - mx - mn) : d / (mx + mn);
  const h = mx === r ? (g - b) / d + (g < b ? 6 : 0) : mx === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [h * 60, s, l];
};
const hsl2rgb = (h, s, l) => {
  const k = n => (n + h / 30) % 12, a = s * Math.min(l, 1 - l);
  return [0, 8, 4].map(n => Math.round(255 * (l - a * Math.max(-1, Math.min(k(n) - 3, 9 - k(n), 1)))));
};

// ---------------------------------------------------------------- what the music sounds like
/* The analyser listens to a copy of the song (captureStream), never to the song itself, so a stream that can't be
 * analysed (a radio station without CORS) still plays out loud; the visualizer then moves to a made-up beat. */

const NB = 64, bands = new Float32Array(NB);
let ac = null, an = null, freq = null, tap = null, edges = null, edgeKey = '', realAt = -1e9;
const listen = () => {
  if (!media.crossOrigin || !(media.captureStream || media.mozCaptureStream)) return;
  try {
    if (!ac) {
      ac = new (window.AudioContext || window.webkitAudioContext)();
      an = ac.createAnalyser(); an.fftSize = 2048; an.smoothingTimeConstant = .55; an.minDecibels = -88; an.maxDecibels = -22;
      freq = new Uint8Array(an.frequencyBinCount);
      const mute = ac.createGain(); mute.gain.value = 0; an.connect(mute); mute.connect(ac.destination);
    }
    if (ac.state === 'suspended') ac.resume().catch(() => {});
    const stream = (media.captureStream || media.mozCaptureStream).call(media);
    if (!stream.getAudioTracks().length) { stream.onaddtrack = () => { stream.onaddtrack = null; listen(); }; return; }
    tap?.disconnect();
    tap = ac.createMediaStreamSource(stream); tap.connect(an);
  } catch (e) { console.debug('[tv] no analysis:', e.message); }
};
const fromAnalyser = () => {
  an.getByteFrequencyData(freq);
  const key = `${an.fftSize}/${ac.sampleRate}`;
  if (key !== edgeKey) {
    edgeKey = key;
    const hz = ac.sampleRate / an.fftSize;
    edges = Array.from({ length: NB + 1 }, (_, i) => Math.max(1, Math.round(40 * Math.pow(14000 / 40, i / NB) / hz)));
  }
  let any = 0;
  for (let i = 0; i < NB; i++) {
    const a = edges[i], b = Math.max(a + 1, edges[i + 1]);
    let m = 0;
    for (let k = a; k < b && k < freq.length; k++) if (freq[k] > m) m = freq[k];
    any += m;
    bands[i] = Math.min(1, Math.pow(m / 255 * (1 + .3 * i / NB), 1.7) * 1.2);
  }
  return any > 0;
};
const madeUp = t => {
  const s = t / 1000, kick = Math.exp(-((s * 2) % 1) * 7), hat = Math.exp(-((s * 4 + .5) % 1) * 12);
  for (let i = 0; i < NB; i++) {
    const f = i / NB, wob = .5 + .5 * Math.sin(s * (1.3 + f * 2.1) + i * .7) * Math.sin(s * .37 + i * 1.3);
    bands[i] = clamp((f < .18 ? kick * .8 : kick * .2 * (1 - f)) + wob * (.42 - f * .2) + hat * f * .3, 0, 1);
  }
};
const spectrum = () => {
  const t = performance.now();
  if (media.paused || !now) { bands.fill(0); return bands; }
  if (an && fromAnalyser()) { realAt = t; return bands; }
  if (t - realAt > 1500) madeUp(t);
  return bands;
};

const viz = new Viz($('viz'), spectrum);
viz.style = params.get('viz') || 'terrain';
viz.maxPx = 1.1e6; // TV sticks have small GPUs: draw at about 1440x810 and let the screen scale it
// The terrain fills the right of the screen; the song sits on the left.
viz.focus = () => body.classList.contains('video') ? { x: .5, w: 1, y: .5, h: 1 } : { x: .7, w: .6, y: .52, h: .9 };
addEventListener('resize', () => { viz.resize(); });

// ---------------------------------------------------------------- the wave
/* The played part of the seek bar is a wave in the song's colour that swells with the bass and lies flat when
 * paused; live radio waves its whole length in red. */

const wave = $('wave');
let amp = 0, phase = 0, colAt = -1e9, col = '#7c5cff';
const drawWave = (t, dt) => {
  const W = wave.clientWidth, H = wave.clientHeight;
  if (!W || !H) return;
  const dpr = Math.min(1.5, devicePixelRatio || 1);
  if (wave.width !== Math.round(W * dpr)) { wave.width = Math.round(W * dpr); wave.height = Math.round(H * dpr); }
  const g = wave.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0); g.clearRect(0, 0, W, H);
  const live = !!now?.live || !isFinite(media.duration);
  const d = media.duration, p = live ? 1 : d ? clamp(media.currentTime / d, 0, 1) : 0;
  const playing = !media.paused && !!now;
  const lvl = playing ? (bands[1] + bands[2] + bands[3] + bands[4]) / 4 : 0;
  amp += ((playing ? (reduce ? .6 : .5 + lvl * .8) : 0) - amp) * (1 - Math.pow(.85, dt));
  if (playing && !reduce) phase = (phase + dt * (.01 + lvl * .02)) % 1;
  if (t - colAt > 400) { col = getComputedStyle(body).getPropertyValue('--art').trim() || col; colAt = t; }
  const lw = H * .2, mid = H / 2, pad = lw / 2 + 2, x0 = pad, x1 = W - pad, xp = x0 + (x1 - x0) * p;
  g.lineCap = 'round'; g.lineWidth = lw;
  if (xp < x1) { g.strokeStyle = 'rgba(255,255,255,.2)'; g.beginPath(); g.moveTo(xp, mid); g.lineTo(x1, mid); g.stroke(); }
  if (xp > x0 + .5) {
    const A = amp * H * .2, L = H * 1.6, ph = phase * Math.PI * 2;
    g.strokeStyle = live ? '#ff2d55' : col;
    g.beginPath(); g.moveTo(x0, mid);
    for (let x = x0; x <= xp; x += 2) {
      const taper = Math.max(0, Math.min(1, (x - x0) / 20, live ? 1 : (xp - x) / 20));
      g.lineTo(x, mid + Math.sin(x / L * Math.PI * 2 - ph) * A * taper);
    }
    g.lineTo(xp, mid); g.stroke();
  }
  if (!live) { // the thumb: an upright pill
    g.fillStyle = '#fff';
    const tw = H * .16, th = H * .82;
    g.beginPath(); g.roundRect ? g.roundRect(xp - tw / 2, mid - th / 2, tw, th, tw / 2) : g.rect(xp - tw / 2, mid - th / 2, tw, th); g.fill();
  }
};

let last = performance.now(), shownCur = '', shownDur = '';
const frame = t => {
  const dt = clamp((t - last) / 16.67, 0, 4); last = t;
  drawWave(t, dt);
  const live = !!now?.live || !isFinite(media.duration);
  const c = live ? 'Live' : fmt(media.currentTime), d = live ? '' : fmt(media.duration);
  if (c !== shownCur) $('tCur').textContent = shownCur = c;
  if (d !== shownDur) $('tDur').textContent = shownDur = d;
  requestAnimationFrame(frame);
};
requestAnimationFrame(frame);

const paintState = () => {
  const st = $('state'), live = !!now?.live;
  body.classList.toggle('paused', !!now && media.paused);
  st.classList.toggle('live', live);
  st.textContent = live ? 'Live' : body.classList.contains('buffering') ? 'Loading' : media.paused ? 'Paused' : '';
};
media.addEventListener('playing', () => { body.classList.remove('buffering'); paintState(); listen(); syncVideo(true); });
media.addEventListener('play', () => { paintState(); syncVideo(true); });
media.addEventListener('pause', () => { paintState(); vid.pause(); });
media.addEventListener('waiting', () => { body.classList.add('buffering'); paintState(); });
media.addEventListener('seeked', () => syncVideo(true));
media.addEventListener('durationchange', () => findVideo());

// ---------------------------------------------------------------- the music video
/* The phone finds the song's video and relays it: the page just plays <base>/vfind?… once the song's length is
 * known (the phone uses it to tell the music video from other cuts). A video as long as the song is the same cut
 * and follows the song; any other loops on its own as moving artwork. Always silent. Nothing found: a 404, and the
 * visualizer stays. */

let vidFor = '', vidSynced = false;
const hideVideo = () => {
  body.classList.remove('video');
  vid.pause(); vid.removeAttribute('src'); vid.load();
};
function findVideo() {
  const it = now;
  if (!it || !it.base || it.live || !videoOn) return;
  const d = media.duration;
  if (!isFinite(d) || !d || vidFor === it.url) return;
  vidFor = it.url;
  const q = new URLSearchParams({ t: it.title || '', a: it.artist || '', d: String(Math.round(d)) });
  const y = /\/yt\/([^/?#]+)/.exec(it.url);
  if (y) q.set('y', decodeURIComponent(y[1]));
  vid.onloadedmetadata = () => {
    if (now !== it) return;
    vidSynced = isFinite(vid.duration) && Math.abs(vid.duration - media.duration) < 3;
    vid.loop = !vidSynced;
  };
  vid.onloadeddata = () => { if (now === it && videoOn) { body.classList.add('video'); syncVideo(true); } };
  vid.onerror = () => { if (now === it && vid.getAttribute('src')) { console.debug('[tv] no video for', it.title); hideVideo(); } };
  vid.src = `${it.base}/vfind?${q}`;
}
function syncVideo(force) {
  if (!vid.getAttribute('src')) return;
  if (media.paused) { vid.pause(); return; }
  if (vidSynced && isFinite(vid.duration)) {
    const want = media.currentTime;
    if (force || Math.abs(vid.currentTime - want) > .3) vid.currentTime = clamp(want + .08, 0, vid.duration - .1);
  }
  if (vid.paused) vid.play().catch(() => {});
}
setInterval(() => syncVideo(false), 1000);

// ---------------------------------------------------------------- the idle screen

const clock = () => { $('clock').textContent = new Date().toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }); };
clock(); setInterval(clock, 10000);

// ---------------------------------------------------------------- the Cast receiver

const describe = m => {
  if (!m) return null;
  const md = m.metadata || {};
  const url = m.contentUrl || m.contentId || '';
  return {
    url, base: serverOf(url),
    title: md.title || '', artist: md.artist || md.subtitle || md.albumArtist || md.albumName || '',
    art: md.images?.[0]?.url || '',
    live: m.streamType === 'LIVE' || /^radio:/.test(m.entity || '') || m.duration === -1,
  };
};

const startCast = () => {
  const fw = window.cast?.framework;
  if (!fw) return false;
  const context = fw.CastReceiverContext.getInstance();
  const pm = context.getPlayerManager();
  pm.setMediaElement(media);
  // The phone's settings for the TV: { video: true|false }.
  context.addCustomMessageListener(NS, e => {
    const d = typeof e.data === 'string' ? (() => { try { return JSON.parse(e.data); } catch { return {}; } })() : e.data || {};
    if ('video' in d) setVideoOn(!!d.video);
  });
  const E = fw.events.EventType;
  pm.addEventListener(E.PLAYER_LOAD_COMPLETE, () => { show(describe(pm.getMediaInformation())); upNext(); });
  pm.addEventListener(E.MEDIA_STATUS, upNext);
  pm.addEventListener(E.MEDIA_FINISHED, () => setTimeout(() => { if (!pm.getMediaInformation()) show(null); }, 3000));
  function upNext() {
    try {
      const qm = pm.getQueueManager(), items = qm.getItems() || [], i = qm.getCurrentItemIndex();
      const n = i >= 0 ? items[i + 1] : null;
      const d = n ? describe(n.media) : null;
      showNext(d && (d.title || d.artist) ? d : null);
    } catch { showNext(null); }
  }
  const options = new fw.CastReceiverOptions();
  options.maxInactivity = 3600;
  options.disableIdleTimeout = false;
  context.start(options);
  return true;
};

const startDemo = async () => {
  const r = await getJson('https://discoveryprovider.audius.co/v1/tracks/trending?genre=Electronic&time=week&limit=8&app_name=Radioly', 10000);
  const t = r?.data?.find(x => x.is_streamable !== false && x.artwork) || r?.data?.[0];
  if (!t) return;
  media.crossOrigin = 'anonymous'; // the catalogue allows it, so the preview's visualizer hears the song
  media.src = `https://discoveryprovider.audius.co/v1/tracks/${t.id}/stream?app_name=Radioly`;
  const it = { url: media.src, base: '', title: t.title, artist: t.user?.name || '', art: t.artwork?.['1000x1000'] || t.artwork?.['480x480'] || '', live: false };
  show(it);
  showNext(r.data[1] ? { title: r.data[1].title, artist: r.data[1].user?.name } : null);
  if (params.has('video')) {
    vid.loop = true; vid.src = params.get('video');
    vid.addEventListener('loadeddata', () => { body.classList.add('video'); vid.play().catch(() => {}); }, { once: true });
  }
  media.play().catch(() => { paintState(); addEventListener('pointerdown', () => media.play(), { once: true }); });
};

if (DEMO) startDemo();
else { try { startCast(); } catch (e) { console.debug('[tv] not a Cast device:', e.message); } }
viz.start();
