/* Radioly on the web. © 2026 Radioly. All rights reserved.
 *
 * Pick a place (or let the clock pick it). The page shows a photo of that place,
 * graded for the time of day, and fills it with music:
 *   the shelf      a 3D row of covers trending this week in the place's genres (Audius)
 *   the mix        songs for this place and hour, ranked by mood (Audius search)
 *   trending rows  one row per genre
 *   live radio     Radio Browser stations, ones from your country first
 *   your artists   artists you've liked (the heart by the artist): their most played songs, and a few in the mix
 *   Smart mix      songs flow into each other the way a DJ mixes them (mixer.js)
 *   your music     files from this computer; they never leave it
 *   other tabs     the Radioly Connect extension, for music tabs already open
 *   podcasts       Apple's charts and search, any show by RSS link, episodes that resume (podcasts.js)
 * The colours of the page follow the album art of what's playing, and the full
 * view draws the music with the same visualizers as the app.
 */

import { Viz, VIZ_STYLES } from './viz.js';
import { createMixer } from './mixer.js';
import { createPodcasts } from './podcasts.js';

const $ = id => document.getElementById(id);
const STORE = 'radioly.listen.v2';
const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;

// ---------------------------------------------------------------- context

const COUNTRY = (() => {
  const fromLang = (navigator.languages || [navigator.language]).map(l => (l || '').split('-')[1]).find(r => r && r.length === 2);
  if (fromLang) return fromLang.toUpperCase();
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || '';
  const map = { 'Asia/Kolkata': 'IN', 'Asia/Calcutta': 'IN', 'Europe/London': 'GB', 'America/New_York': 'US', 'America/Chicago': 'US', 'America/Los_Angeles': 'US', 'America/Denver': 'US', 'Europe/Berlin': 'DE', 'Europe/Paris': 'FR', 'Asia/Tokyo': 'JP', 'Australia/Sydney': 'AU', 'Asia/Dubai': 'AE', 'Asia/Singapore': 'SG', 'America/Sao_Paulo': 'BR', 'America/Toronto': 'CA' };
  return map[tz] || '';
})();
const COUNTRY_NAME = (() => { try { return COUNTRY ? new Intl.DisplayNames(['en'], { type: 'region' }).of(COUNTRY) : ''; } catch { return ''; } })();

const when = (d = new Date()) => {
  const h = d.getHours();
  if (h >= 5 && h < 8) return 'dawn';
  if (h >= 8 && h < 12) return 'morning';
  if (h >= 12 && h < 17) return 'afternoon';
  if (h >= 17 && h < 21) return 'evening';
  return 'night';
};
const WHEN_WORD = { dawn: 'early morning', morning: 'morning', afternoon: 'afternoon', evening: 'evening', night: 'night' };
const dayName = d => d.toLocaleDateString('en', { weekday: 'long' });

/** Where you probably are right now, going by the clock and the day. */
const pickPlace = (d = new Date()) => {
  const h = d.getHours(), wd = d.getDay(), weekend = wd === 0 || wd === 6;
  if (((wd === 5 || wd === 6) && h >= 20) || ((wd === 6 || wd === 0) && h < 2)) return 'party';
  if (h >= 5 && h < 8) return 'gym';
  if (h >= 8 && h < 18) return weekend ? (h >= 11 && h < 14 ? 'cooking' : 'relaxing') : 'office';
  if (h >= 18 && h < 21) return 'cooking';
  return 'relaxing';
};

// ---------------------------------------------------------------- places

const IC = {
  radio: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><path d="M4.9 19.1a10 10 0 0 1 0-14.2M7.8 16.2a6 6 0 0 1 0-8.4M16.2 7.8a6 6 0 0 1 0 8.4M19.1 4.9a10 10 0 0 1 0 14.2"/><circle cx="12" cy="12" r="2"/></svg>',
  note: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/></svg>',
  play: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M8 5.5v13a1 1 0 0 0 1.5.9l10.4-6.5a1 1 0 0 0 0-1.8L9.5 4.6A1 1 0 0 0 8 5.5z"/></svg>',
  pause: '<svg viewBox="0 0 24 24" fill="currentColor"><rect x="6.5" y="5" width="4" height="14" rx="1.2"/><rect x="13.5" y="5" width="4" height="14" rx="1.2"/></svg>',
  prev: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M6 5h2v14H6zM20 5.8v12.4a.8.8 0 0 1-1.2.7L9.5 12.7a.8.8 0 0 1 0-1.4l9.3-6.2a.8.8 0 0 1 1.2.7z"/></svg>',
  next: '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M16 5h2v14h-2zM4 5.8v12.4a.8.8 0 0 0 1.2.7l9.3-6.2a.8.8 0 0 0 0-1.4L5.2 5.1A.8.8 0 0 0 4 5.8z"/></svg>',
  left: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M15 5l-7 7 7 7"/></svg>',
  right: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M9 5l7 7-7 7"/></svg>',
  mic: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/></svg>',
};

/* Each place: its colour, the Audius genres trending for it (by time of day where it
 * matters), what to search for the mix, the moods that suit it, and radio tags. */
const PLACES = {
  office: {
    name: 'Office', accent: '#5aa2ff',
    line: { dawn: 'a quiet start before everyone gets in', morning: 'coffee and an inbox', afternoon: 'heads down, headphones on', evening: 'the last push of the day', night: 'just you and the deadline' },
    trend: ['Lo-Fi', 'Jazz', 'Downtempo', 'Ambient'], trendBy: { night: ['Ambient', 'Lo-Fi', 'Downtempo', 'Jazz'] },
    mix: { dawn: ['morning jazz', 'acoustic morning'], morning: ['jazz cafe', 'acoustic', 'lofi'], afternoon: ['lofi', 'study beats', 'deep focus'], evening: ['chillhop', 'synthwave'], night: ['ambient', 'lofi night'] },
    moods: ['Peaceful', 'Easygoing', 'Cool', 'Sophisticated', 'Tender'],
    radio: ['lofi', 'jazz', 'chillout', 'smooth jazz'], radioBy: { night: ['ambient', 'lofi', 'chillout'] }, local: {},
  },
  gym: {
    name: 'Gym', accent: '#ff6a3d',
    line: { dawn: 'an early set before the day starts', morning: 'warm-up to max reps', afternoon: 'a lunchtime sweat', evening: 'the after-work session', night: 'the late lift' },
    trend: ['Hip-Hop/Rap', 'Trap', 'Drum & Bass', 'Dubstep'], trendBy: {},
    mix: { dawn: ['running', 'workout', 'drum and bass'], morning: ['workout', 'gym', 'drum and bass'], afternoon: ['workout', 'trap', 'edm'], evening: ['gym', 'hip hop workout', 'edm'], night: ['workout', 'phonk', 'drum and bass'] },
    moods: ['Energizing', 'Aggressive', 'Empowering', 'Fiery', 'Excited', 'Defiant'],
    radio: ['workout', 'edm', 'dance', 'hip hop', 'drum and bass'], radioBy: {}, local: { IN: ['punjabi'] },
  },
  cooking: {
    name: 'Cooking', accent: '#ffb347',
    line: { dawn: 'breakfast on the stove', morning: 'a slow breakfast', afternoon: 'lunch in the making', evening: 'dinner on, music up', night: 'a midnight snack' },
    trend: ['R&B/Soul', 'Funk', 'Disco', 'Jazz'], trendBy: { morning: ['Acoustic', 'R&B/Soul', 'Jazz', 'Funk'] },
    mix: { dawn: ['acoustic', 'jazz'], morning: ['bossa nova', 'acoustic', 'soul'], afternoon: ['funk', 'soul', 'bossa nova'], evening: ['funk', 'soul', 'disco', 'jazz'], night: ['jazz', 'soul'] },
    moods: ['Upbeat', 'Easygoing', 'Romantic', 'Cool', 'Sophisticated'],
    radio: ['jazz', 'soul', 'oldies', 'funk', 'bossa nova'], radioBy: {}, local: { IN: ['bollywood', 'hindi'], BR: ['mpb'], US: ['motown'] },
  },
  relaxing: {
    name: 'Relaxing', accent: '#5ad1c4',
    line: { dawn: 'the world still waking up', morning: 'a slow morning', afternoon: 'nowhere to be', evening: 'winding down', night: 'lights low' },
    trend: ['Ambient', 'Acoustic', 'Downtempo', 'Lo-Fi'], trendBy: { night: ['Ambient', 'Classical', 'Lo-Fi', 'Downtempo'] },
    mix: { dawn: ['ambient', 'piano'], morning: ['acoustic', 'chill', 'indie folk'], afternoon: ['chill', 'downtempo', 'acoustic'], evening: ['chill', 'downtempo', 'ambient'], night: ['ambient', 'piano', 'sleep'] },
    moods: ['Peaceful', 'Tender', 'Sentimental', 'Easygoing', 'Melancholy', 'Romantic'],
    radio: ['chillout', 'ambient', 'lounge', 'relax', 'classical'], radioBy: { night: ['ambient', 'sleep', 'classical'] }, local: { IN: ['ghazal'] },
  },
  party: {
    name: 'Party', accent: '#ff3d8b',
    line: { dawn: 'the after-party', morning: 'a brunch that got loud', afternoon: 'a day party', evening: 'people arriving', night: 'the floor is full' },
    trend: ['House', 'Tech House', 'Pop', 'Dancehall'], trendBy: { night: ['House', 'Tech House', 'Electronic', 'Dancehall'] },
    mix: { dawn: ['house', 'deep house'], morning: ['dance', 'pop'], afternoon: ['afro house', 'dance', 'pop'], evening: ['house', 'dance', 'disco house'], night: ['house', 'edm', 'party', 'afro house'] },
    moods: ['Upbeat', 'Excited', 'Energizing', 'Fiery', 'Empowering'],
    radio: ['dance', 'house', 'party', 'hits', 'edm'], radioBy: {}, local: { IN: ['bollywood'], BR: ['funk carioca'] },
  },
};
const ORDER = ['office', 'gym', 'cooking', 'relaxing', 'party'];
const GENRE_NAME = { 'Hip-Hop/Rap': 'hip-hop', 'R&B/Soul': 'R&B and soul', 'Drum & Bass': 'drum and bass', 'Lo-Fi': 'lo-fi', 'Tech House': 'tech house', 'Pop': 'pop', 'House': 'house', 'Jazz': 'jazz', 'Ambient': 'ambient', 'Downtempo': 'downtempo', 'Trap': 'trap', 'Dubstep': 'dubstep', 'Funk': 'funk', 'Disco': 'disco', 'Acoustic': 'acoustic', 'Dancehall': 'dancehall', 'Classical': 'classical', 'Electronic': 'electronic' };
/* Recent results are kept on this device for a few hours, so coming back shows songs and stations at once.
 * Results older than an hour still show straight away while fresh ones load in the background for next time. */
const CACHE = 'radioly.listen.c2.'; // c2: songs know their artist (for likes)
const FRESH = 3600e3, KEEP = 12 * 3600e3;
const forget = (all = false) => {
  try {
    Object.keys(localStorage).filter(k => k.startsWith('radioly.listen.cache.')).forEach(k => localStorage.removeItem(k));
    Object.keys(localStorage).filter(k => k.startsWith(CACHE)).forEach(k => {
      let at = 0; try { at = JSON.parse(localStorage.getItem(k)).at || 0; } catch {}
      if (all || Date.now() - at > KEEP) localStorage.removeItem(k);
    });
  } catch {}
};
forget();
const remember = async (key, make, useSaved = true) => {
  let hit = null;
  try { hit = JSON.parse(localStorage.getItem(CACHE + key) || 'null'); } catch {}
  const age = hit ? Date.now() - hit.at : Infinity;
  const run = () => make().then(v => {
    if (v && v.length) {
      const put = () => localStorage.setItem(CACHE + key, JSON.stringify({ at: Date.now(), v }));
      try { put(); } catch { forget(true); try { put(); } catch {} }
    }
    return v;
  });
  if (useSaved && hit && hit.v && hit.v.length && age < KEEP) {
    if (age > FRESH) run().catch(() => {});
    return hit.v;
  }
  return run();
};
/** Resolves with every list once all are in, or a moment after the first non-empty one: one slow server shouldn't hold up the rest. */
const soon = (ps, grace) => new Promise(done => {
  const got = ps.map(() => null);
  let left = ps.length, timer = 0;
  const finish = () => { clearTimeout(timer); done(got.map(v => v || [])); };
  if (!left) return finish();
  ps.forEach((p, i) => p.then(v => {
    got[i] = v; left--;
    if (!left) finish();
    else if (v && v.length && !timer) timer = setTimeout(finish, grace);
  }));
});
const genreName = g => GENRE_NAME[g] || g.toLowerCase();
const trendFor = (id, w) => PLACES[id].trendBy[w] || PLACES[id].trend;
// The office has a day photo and a night one; the other places read right at any hour once graded.
const PHOTO = (id, w = now) => id === 'office' && (w === 'evening' || w === 'night' || w === 'dawn') ? 'img/office-night.jpg' : `img/${id}.jpg`;
const THUMB = id => `img/${id}-s.jpg`;

// ---------------------------------------------------------------- state

const saved = (() => { try { return JSON.parse(localStorage.getItem(STORE) || '{}'); } catch { return {}; } })();
let vizStyle = VIZ_STYLES.some(([id]) => id === saved.viz) ? saved.viz : 'orb';
const save = () => { try { localStorage.setItem(STORE, JSON.stringify({ place: manual ? place : null, placeAt: manual ? manualAt : 0, volume: +volEl.value, viz: vizStyle })); } catch {} };

// A place you picked is kept for four hours; after that the clock picks again.
let manual = !!(saved.place && PLACES[saved.place] && Date.now() - (saved.placeAt || 0) < 4 * 3600e3);
let manualAt = manual ? saved.placeAt : 0;
let place = manual ? saved.place : pickPlace();
// A shared link can name the place: radioly.in/listen/?place=gym
const askedFor = new URLSearchParams(location.search).get('place');
if (askedFor && PLACES[askedFor]) { place = askedFor; manual = true; manualAt = Date.now(); }
let now = when();

// ---------------------------------------------------------------- small helpers

const toastEl = $('toast');
let toastT;
const toast = msg => { toastEl.textContent = msg; toastEl.classList.add('show'); clearTimeout(toastT); toastT = setTimeout(() => toastEl.classList.remove('show'), 2800); };
const fmt = s => { if (!isFinite(s) || s < 0) s = 0; s = Math.floor(s); const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = String(s % 60).padStart(2, '0'); return h ? `${h}:${String(m).padStart(2, '0')}:${x}` : `${m}:${x}`; };
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const shuffle = a => { a = a.slice(); for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]]; } return a; };
const timeout = ms => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };
const fillRange = el => el.style.setProperty('--p', `${(el.value - el.min) / (el.max - el.min) * 100}%`);
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const body = document.body;
const isPlaying = () => body.classList.contains('playing');

// ---------------------------------------------------------------- colour from album art
/* The artwork is drawn small onto a canvas; pixels are grouped by hue and the
 * strongest group wins, so a cover with a red sun on blue sky gives red or blue,
 * never a muddy purple. Then it's pushed to a colour that reads on dark glass. */

const rgb2hsl = (r, g, b) => {
  r /= 255; g /= 255; b /= 255;
  const mx = Math.max(r, g, b), mn = Math.min(r, g, b), l = (mx + mn) / 2;
  if (mx === mn) return [0, 0, l];
  const d = mx - mn, s = l > .5 ? d / (2 - mx - mn) : d / (mx + mn);
  const h = mx === r ? (g - b) / d + (g < b ? 6 : 0) : mx === g ? (b - r) / d + 2 : (r - g) / d + 4;
  return [h * 60, s, l];
};
const hsl = (h, s, l) => `hsl(${Math.round(h)} ${Math.round(s * 100)}% ${Math.round(l * 100)}%)`;
const hsl2rgb = (h, s, l) => {
  const k = n => (n + h / 30) % 12, a = s * Math.min(l, 1 - l);
  return [0, 8, 4].map(n => Math.round(255 * (l - a * Math.max(-1, Math.min(k(n) - 3, 9 - k(n), 1)))));
};
const hex2rgb = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16));
const colorCache = new Map();
const artColor = url => {
  if (!url) return Promise.resolve(null);
  if (colorCache.has(url)) return colorCache.get(url);
  const p = new Promise(res => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => {
      try {
        const c = document.createElement('canvas'); c.width = c.height = 24;
        const x = c.getContext('2d', { willReadFrequently: true });
        x.drawImage(img, 0, 0, 24, 24);
        const d = x.getImageData(0, 0, 24, 24).data;
        const bins = Array.from({ length: 12 }, () => ({ w: 0, h: 0, s: 0, l: 0 }));
        for (let i = 0; i < d.length; i += 4) {
          const [h, s, l] = rgb2hsl(d[i], d[i + 1], d[i + 2]);
          if (l < .1 || l > .93 || s < .18) continue;
          const w = s * s * (1 - Math.abs(l - .55));
          const b = bins[Math.floor(h / 30) % 12];
          b.w += w; b.h += h * w; b.s += s * w; b.l += l * w;
        }
        const best = bins.reduce((a, b) => b.w > a.w ? b : a);
        if (best.w < .8) return res(null);
        const h = best.h / best.w, s = best.s / best.w;
        res({ art: hsl(h, clamp(s, .55, .9), .6), dark: hsl(h, clamp(s * .7, .3, .6), .12), rgb: hsl2rgb(h, clamp(s, .6, .95), .6) });
      } catch { res(null); }
    };
    img.onerror = () => res(null);
    img.src = url;
  });
  colorCache.set(url, p);
  return p;
};
let artFor = '';
const tintFrom = async url => {
  artFor = url || '';
  const c = await artColor(url);
  if (artFor !== (url || '')) return;
  const P = PLACES[place];
  body.style.setProperty('--art', c ? c.art : P.accent);
  body.style.setProperty('--art-d', c ? c.dark : '#10131f');
  viz.tint = c ? c.rgb : hex2rgb(P.accent);
};

// ---------------------------------------------------------------- the place

const placesEl = $('places');
ORDER.forEach(id => {
  const b = document.createElement('button');
  b.className = 'place'; b.setAttribute('role', 'radio'); b.dataset.id = id;
  b.innerHTML = `<i style="background-image:url(&quot;${THUMB(id)}&quot;)"></i><span>${PLACES[id].name}</span>`;
  b.addEventListener('click', () => choosePlace(id, true));
  placesEl.appendChild(b);
});

const photoEl = $('photo');
const showPhoto = id => {
  const src = PHOTO(id);
  if (photoEl.dataset.src === src) return;
  photoEl.dataset.src = src; photoEl.dataset.id = id;
  const ph = document.createElement('div');
  ph.className = 'ph';
  ph.style.backgroundImage = `url("${src}")`;
  const img = new Image();
  img.onload = img.onerror = () => {
    if (photoEl.dataset.src !== src) return;
    photoEl.appendChild(ph);
    requestAnimationFrame(() => requestAnimationFrame(() => ph.classList.add('in')));
    [...photoEl.children].filter(c => c !== ph).forEach(c => { c.classList.remove('in'); setTimeout(() => c.remove(), 1600); });
  };
  img.src = src;
};

const paintScene = () => {
  const P = PLACES[place];
  body.dataset.place = place;
  body.dataset.when = now;
  body.style.setProperty('--accent', P.accent);
  showPhoto(place);
  placesEl.querySelectorAll('.place').forEach(b => b.setAttribute('aria-checked', String(b.dataset.id === place)));
  // On a phone the places scroll sideways; bring the chosen one into view.
  const on = placesEl.querySelector('[aria-checked="true"]');
  if (on && placesEl.scrollWidth > placesEl.clientWidth) placesEl.scrollTo({ left: on.offsetLeft - (placesEl.clientWidth - on.offsetWidth) / 2, behavior: reduce ? 'auto' : 'smooth' });
  const d = new Date();
  $('hello').textContent = { dawn: 'Good morning.', morning: 'Good morning.', afternoon: 'Good afternoon.', evening: 'Good evening.', night: 'Up late?' }[now];
  $('why').innerHTML = manual
    ? `<b>${P.name}</b>: ${esc(P.line[now])}.`
    : `It's ${dayName(d)} ${WHEN_WORD[now]}, so Radioly picked <b>${P.name}</b>: ${esc(P.line[now])}.`;
  $('flow').setAttribute('aria-label', `Trending for ${P.name.toLowerCase()}`);
};

// ---------------------------------------------------------------- sources

const AUDIUS = 'https://discoveryprovider.audius.co';
const APP = 'Radioly';
const RB_HOSTS = ['de2', 'fi1', 'de1'];

const audius = async path => {
  const r = await fetch(`${AUDIUS}/v1/${path}${path.includes('?') ? '&' : '?'}app_name=${APP}`, { signal: timeout(10000) });
  if (!r.ok) throw new Error(`audius ${r.status}`);
  return (await r.json()).data || [];
};
// Explicit-tagged songs are left out: the page plays in offices and kitchens.
const usable = t => t && t.is_streamable !== false && !t.is_delete && t.duration >= 60 && t.duration <= 1500 && !/explicit/i.test(t.parental_warning_type || '');
const toTrack = (t, genre) => ({
  kind: 'mix', uid: `a:${t.id}`, id: t.id, title: t.title, artist: t.user?.name || 'Unknown artist', dur: t.duration, mood: t.mood,
  artistId: t.user?.id || '', pic: t.user?.profile_picture?.['150x150'] || t.user?.profile_picture?.['480x480'] || '',
  picMirrors: t.user?.profile_picture?.mirrors || [],
  genre: genre || t.genre || '',
  art: t.artwork?.['480x480'] || t.artwork?.['1000x1000'] || t.artwork?.['150x150'] || '',
  thumb: t.artwork?.['150x150'] || t.artwork?.['480x480'] || '',
  artMirrors: t.artwork?.mirrors || [],
  urls: streamUrls(t),
});
/** The same artwork on the mirror nodes, for when the first one is down. */
const altsOf = (url, mirrors) => url && url.includes('/content/') ? (mirrors || []).filter(m => /^https:\/\//.test(m)).map(m => m.replace(/\/$/, '') + url.slice(url.indexOf('/content/'))).join(' ') : '';
const imgTag = (t, url, extra = '') => `<img src="${esc(url)}" data-alts="${esc(altsOf(url, t.artMirrors))}" alt="" decoding="async" ${extra}>`;
// An image that fails tries its mirrors, then fades out and leaves the tile's own colour.
document.addEventListener('error', e => {
  const img = e.target;
  if (!(img instanceof HTMLImageElement) || !('alts' in img.dataset)) return;
  const alts = img.dataset.alts.split(' ').filter(Boolean);
  if (alts.length) { img.dataset.alts = alts.slice(1).join(' '); img.src = alts[0]; }
  else img.classList.add('gone');
}, true);
/* Where a song can be streamed from: the content node Audius suggests, then its
 * mirrors (the same file on other nodes), then the API's own redirect. Any node can
 * be down, so the player walks this list. */
const streamUrls = t => {
  const out = [], u = t.stream?.url;
  if (u) {
    out.push(u);
    const path = u.slice(u.indexOf('/tracks/'));
    (t.stream.mirrors || []).forEach(m => { if (/^https:\/\//.test(m)) out.push(m.replace(/\/$/, '') + path); });
  }
  out.push(`${AUDIUS}/v1/tracks/${t.id}/stream?app_name=${APP}`);
  return [...new Set(out)];
};

/** This week's most played songs in one genre, with at most two per artist. */
const trending = async genre => {
  const got = await audius(`tracks/trending?genre=${encodeURIComponent(genre)}&time=week&limit=32`);
  const per = new Map();
  return got.filter(usable).filter(t => t.artwork).filter(t => {
    const who = t.user?.handle || t.user?.name, n = per.get(who) || 0;
    if (n >= 2) return false; per.set(who, n + 1); return true;
  }).slice(0, 24).map(t => toTrack(t, genre));
};

/** Songs for a place at this time of day: several searches, merged, the right moods first, one or two per artist. */
const buildMix = async (id, w) => {
  const P = PLACES[id];
  const got = await Promise.allSettled(P.mix[w].map(q => audius(`tracks/search?query=${encodeURIComponent(q)}&limit=24`)));
  if (got.every(r => r.status === 'rejected')) throw new Error('mix');
  const seen = new Set(), perArtist = new Map(), out = [];
  const score = t => (P.moods.includes(t.mood) ? 2 : 0) + Math.log10(1 + (t.play_count || 0)) / 2 + Math.random() * 1.5;
  got.flatMap(r => r.status === 'fulfilled' ? r.value : []).filter(usable)
    .sort((a, b) => score(b) - score(a))
    .forEach(t => {
      if (seen.has(t.id)) return; seen.add(t.id);
      const who = t.user?.handle || t.user?.name, n = perArtist.get(who) || 0;
      if (n >= 2) return; perArtist.set(who, n + 1);
      out.push(toTrack(t));
    });
  return shuffle(out.slice(0, 40)).slice(0, 24);
};

const rb = async path => {
  let err;
  for (const h of RB_HOSTS) {
    try {
      const r = await fetch(`https://${h}.api.radio-browser.info/json/${path}`, { signal: timeout(8000) });
      if (r.ok) return await r.json();
      err = new Error(`rb ${r.status}`);
    } catch (e) { err = e; }
  }
  throw err;
};

/** A Radio Browser station as the player knows it, or null when a browser can't play it (HTTP, HLS, playlists). */
const toStation = s => {
  const url = s.url_resolved || s.url || '';
  const key = (s.name || '').trim().toLowerCase();
  if (!key || s.hls === 1 || !/^https:/.test(url) || /\.m3u8|\.pls|\.m3u(\?|$)/i.test(url)) return null;
  if (s.codec && !/^(MP3|AAC|AAC\+|OGG|OPUS)$/i.test(s.codec)) return null;
  return { kind: 'radio', key, uid: `r:${s.stationuuid}`, title: s.name.trim(), artist: [s.state, s.country].filter(Boolean).join(', ') || 'Live radio', cc: s.countrycode, logo: s.favicon || '', url, tags: (s.tags || '').split(',').slice(0, 3).join(' · '), votes: s.clickcount || 0 };
};

/** Live stations for a place: a few tags, near you first, then the world. Only HTTPS streams a browser can play. */
const buildRadio = async (id, w) => {
  const P = PLACES[id];
  const tags = [...(P.local[COUNTRY] || []), ...(P.radioBy[w] || P.radio)].slice(0, 4);
  const q = (tag, cc) => rb(`stations/search?tag=${encodeURIComponent(tag)}&order=clickcount&reverse=true&hidebroken=true&is_https=true&limit=${cc ? 12 : 20}${cc ? `&countrycode=${cc}` : ''}`);
  const res = await Promise.allSettled(tags.flatMap(t => COUNTRY ? [q(t, COUNTRY), q(t)] : [q(t)]));
  if (res.every(r => r.status === 'rejected')) throw new Error('radio');
  const seen = new Set(), near = [], far = [];
  res.flatMap(r => r.status === 'fulfilled' ? r.value : []).forEach(s => {
    const st = toStation(s);
    if (!st || seen.has(st.key)) return;
    seen.add(st.key);
    (COUNTRY && s.countrycode === COUNTRY ? near : far).push(st);
  });
  near.sort((a, b) => b.votes - a.votes); far.sort((a, b) => b.votes - a.votes);
  return [...near.slice(0, 8), ...far].slice(0, 24);
};

// ---------------------------------------------------------------- player
/* Three audio elements. aTap and aTap2 ask for CORS and run through WebAudio, so the
 * page can move with the music, and so Smart mix can play two songs at once, with its
 * own volume, bass and filter on each (the two swap roles at every mix). A stream that
 * refuses CORS can't load in them, and if it were routed through WebAudio anyway it
 * would play silence, so it falls back to aPlain, which plays normally and simply
 * isn't analysed or mixed. */

const aTap = $('aTap'), aTap2 = $('aTap2'), aPlain = $('aPlain');
const isTap = a => a === aTap || a === aTap2;
let ac = null, analyser = null, freq = null, mixer = null;
let el = aTap;
const lists = { flow: [], mix: [], radio: [], files: [], artist: [], search: [], searchRadio: [], pod: [] };
let pods = null; // podcasts.js, set up below
/* Podcast speed, the same for every episode. */
const SPEED_KEY = 'radioly.listen.podspeed', SPEEDS = [0.8, 1, 1.2, 1.5, 1.75, 2];
let podSpeed = (() => { try { const v = +localStorage.getItem(SPEED_KEY); return SPEEDS.includes(v) ? v : 1; } catch { return 1; } })();
let cur = null; // { key, kind, list, index, plain }
let wantPlay = false;
let stallT = 0;

const ensureAudio = () => {
  if (ac) { if (ac.state === 'suspended') ac.resume().catch(() => {}); return; }
  try {
    ac = new (window.AudioContext || window.webkitAudioContext)();
    analyser = ac.createAnalyser(); analyser.fftSize = 2048; analyser.smoothingTimeConstant = 0.55;
    analyser.minDecibels = -88; analyser.maxDecibels = -22;
    // Each deck: its song, then a bass shelf, a high-pass and a fader, into the shared analyser.
    const decks = [aTap, aTap2].map(a => {
      const shelf = ac.createBiquadFilter(); shelf.type = 'lowshelf'; shelf.frequency.value = 160; shelf.gain.value = 0;
      const hp = ac.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 10; hp.Q.value = 0.707;
      const gain = ac.createGain();
      ac.createMediaElementSource(a).connect(shelf); shelf.connect(hp); hp.connect(gain); gain.connect(analyser);
      return { el: a, shelf, hp, gain };
    });
    analyser.connect(ac.destination);
    mixer = createMixer({
      decks, ctx: () => ac,
      current: () => (cur && item() ? { el, item: item() } : null),
      upNext, playing: () => wantPlay && isPlaying(),
      handover: (index, deckEl) => {
        // The song coming in becomes the one playing: the bar, the art and the colours move to it.
        el = deckEl;
        cur = { key: cur.key, kind: cur.list[index].kind, list: cur.list, index, attempt: 0, plain: false };
        clearTimeout(stallT);
        showNow(item());
        if (!deckEl.paused) { setLoading(false); setPlaying(true); }
      },
      log: m => console.debug('[Smart mix]', m),
    });
    freq = new Uint8Array(analyser.frequencyBinCount);
  } catch { analyser = null; }
};

const item = () => cur && cur.list[cur.index];
/** The song after this one, when it's one Smart mix can flow into (next() would play it too). */
const upNext = () => {
  if (!cur || cur.kind !== 'mix' || !cur.list.length) return null;
  if (!manual && pickPlace() !== place) return null;
  if (cur.key === 'mix' && cur.index === cur.list.length - 1) return null;
  const index = (cur.index + 1) % cur.list.length;
  return cur.list[index] ? { item: cur.list[index], index } : null;
};
const setLoading = on => body.classList.toggle('loading', on);
const setPlaying = on => { body.classList.toggle('playing', on); ['play', 'play2'].forEach(id => $(id).setAttribute('aria-label', on ? 'Pause' : 'Play')); if (on) wakeBeat(); };

const showNow = it => {
  const art = $('npArt');
  art.className = 'np-art'; art.style.backgroundImage = ''; art.innerHTML = '';
  body.classList.toggle('pod', it?.kind === 'pod');
  if (!it) { paintLikes(); $('npTitle').textContent = 'Press play'; $('npSub').textContent = `Trending for ${PLACES[place].name.toLowerCase()}`; $('npSrc').hidden = true; paintFull(); return; }
  if (it.kind === 'radio') {
    art.classList.add('tile');
    if (it.logo) { const img = new Image(); img.alt = ''; img.referrerPolicy = 'no-referrer'; img.onerror = () => { art.className = 'np-art'; art.innerHTML = IC.radio; }; img.src = it.logo; art.appendChild(img); }
    else { art.className = 'np-art'; art.innerHTML = IC.radio; }
  } else if (it.thumb) art.innerHTML = imgTag(it, it.thumb);
  else art.innerHTML = IC.note;
  $('npTitle').textContent = it.title;
  $('npSub').textContent = it.artist;
  const src = $('npSrc');
  src.hidden = false;
  src.className = 'np-src' + (it.kind === 'radio' ? ' live' : '');
  src.textContent = it.kind === 'radio' ? 'Live' : it.kind === 'files' ? 'Your file' : it.kind === 'pod' ? 'Podcast' : genreName(it.genre || '') || 'Mix';
  document.title = `${it.title} · Radioly`;
  if ('mediaSession' in navigator) {
    const artwork = it.kind === 'radio' ? (it.logo ? [{ src: it.logo }] : []) : it.art ? [{ src: it.art, sizes: '480x480' }] : [];
    navigator.mediaSession.metadata = new MediaMetadata({ title: it.title, artist: it.artist, album: it.kind === 'pod' ? 'Radioly · Podcasts' : `Radioly · ${PLACES[place].name}`, artwork });
  }
  tintFrom(it.kind === 'mix' ? it.thumb : it.kind === 'pod' ? it.tint : '');
  paintLikes();
  if (cur?.key === 'flow') flowTo(cur.index);
  markRows();
  paintSeek();
  paintFull();
};

/* Podcast hosts rarely send CORS headers, so episodes go straight to the plain element: no analysing, no mixing, but they play. */
const attemptsOf = it => { const u = it.urls || [it.url]; return it.kind === 'pod' ? u.map(x => [x, true]) : [...u.map(x => [x, false]), [u[0], true]]; };
const load = (key, index, attempt = 0, list = lists[key]) => {
  if (!list || !list[index]) return;
  ensureAudio();
  const [url, tryPlain] = attemptsOf(list[index])[attempt];
  cur = { key, kind: list[index].kind, list, index, attempt, plain: tryPlain };
  const it = item();
  mixer?.cancel();
  [aTap, aTap2, aPlain].forEach(a => a.pause());
  el = tryPlain ? aPlain : isTap(el) ? el : aTap;
  [aTap, aTap2, aPlain].filter(a => a !== el && a.getAttribute('src')).forEach(a => { a.removeAttribute('src'); a.load(); });
  el.src = url;
  // Loading resets the speed to the default one, so both are set: podcasts at your speed, everything else at 1x.
  const rate = it.kind === 'pod' ? podSpeed : 1;
  el.defaultPlaybackRate = rate; el.playbackRate = rate;
  el.volume = volEl.value / 100;
  // An episode you started before picks up where you stopped.
  const at = it.kind === 'pod' ? pods.resumeAt(it.uid) : 0;
  if (at) {
    const a = el;
    a.addEventListener('loadedmetadata', () => { if (item() === it && a === el && a.getAttribute('src') === url && a.currentTime < 2) { a.currentTime = at; toast(`Picking up where you stopped, at ${fmt(at)}`); } }, { once: true });
  }
  wantPlay = true;
  setLoading(true);
  showNow(it);
  el.play().catch(e => { if (e.name === 'NotAllowedError') { setLoading(false); wantPlay = false; setPlaying(false); } });
  pauseTabs();
  // A stream that never answers (a station that's down, or a network that blocks radio) gives up after a while.
  clearTimeout(stallT);
  const mine = cur;
  stallT = setTimeout(() => {
    if (cur !== mine || !wantPlay || isPlaying()) return;
    el.pause(); el.removeAttribute('src'); el.load();
    mine.timedOut = true; // a timeout isn't a CORS problem, so don't retry without it
    fail();
  }, cur.kind === 'radio' ? 12000 : cur.kind === 'pod' ? 20000 : 8000);
};

const fail = () => {
  if (!cur) return;
  const tries = attemptsOf(item());
  // Next copy of the song, or the same stream without CORS (skipped if it simply never answered).
  let n = cur.attempt + 1;
  if (n === tries.length - 1 && cur.timedOut) n++;
  if (n < tries.length) return load(cur.key, cur.index, n, cur.list);
  const it = item();
  setLoading(false);
  if (cur.kind === 'radio') { toast(`${it.title} isn't answering. Try another station.`); wantPlay = false; setPlaying(false); return; }
  if (cur.kind === 'pod') { toast('This episode couldn’t be played. Its host may be down, or the file has moved.'); wantPlay = false; setPlaying(false); return; }
  cur.fails = (cur.fails || 0) + 1;
  if (cur.fails > 4) { toast('Couldn’t play these songs right now.'); wantPlay = false; setPlaying(false); return; }
  const f = cur.fails;
  next(); if (cur) cur.fails = f;
};

[aTap, aTap2, aPlain].forEach(a => {
  a.addEventListener('playing', () => { if (a !== el) return; setLoading(false); setPlaying(true); if (cur) cur.fails = 0; });
  a.addEventListener('pause', () => { if (a !== el) return; setPlaying(false); podTick(true); });
  a.addEventListener('waiting', () => { if (a === el && wantPlay) setLoading(true); });
  a.addEventListener('error', () => { if (a === el && a.getAttribute('src')) fail(); });
  a.addEventListener('ended', () => {
    if (a !== el) return;
    // An episode that ends is marked played, and the player stops there rather than starting another.
    if (cur?.kind === 'pod') { pods.markDone(item().uid); wantPlay = false; setPlaying(false); toast(`Finished: ${item().title}`); return; }
    next(true);
  });
  a.addEventListener('timeupdate', () => { if (a === el) { paintSeek(); podTick(); } });
  a.addEventListener('durationchange', () => { if (a === el) paintSeek(); });
});

const play = () => {
  if (!cur) return startPlace();
  ensureAudio(); wantPlay = true;
  if (cur.kind === 'radio') { load(cur.key, cur.index, cur.attempt, cur.list); return; } // radio rejoins live
  el.play().catch(() => {});
  mixer?.resume();
  pauseTabs();
};
const pause = () => { wantPlay = false; el.pause(); mixer?.pause(); setLoading(false); };
const toggle = () => (isPlaying() || (wantPlay && body.classList.contains('loading'))) ? pause() : play();
const next = auto => {
  if (!cur) return startPlace();
  if (cur.kind === 'mix' && auto && !manual && pickPlace() !== place) { choosePlace(pickPlace(), false); return; }
  if (cur.key === 'mix' && auto && cur.index === cur.list.length - 1) return refreshMusic('mix');
  load(cur.key, (cur.index + 1) % cur.list.length, 0, cur.list);
};
const prev = () => {
  if (!cur) return;
  if (cur.kind !== 'radio' && el.currentTime > 4) { mixer?.cancel(); el.currentTime = 0; return; }
  load(cur.key, (cur.index - 1 + cur.list.length) % cur.list.length, 0, cur.list);
};
/** Play a list from a place in it; pressing what's already playing pauses it. */
const playAt = (key, i) => {
  const it = lists[key]?.[i];
  if (!it) return;
  if (cur && item()?.uid === it.uid) { toggle(); return; }
  load(key, i);
};

// ---------------------------------------------------------------- the seek bars
/* One in the player bar and one in the full view, both showing the same song. Press
 * anywhere on the track to jump there, or drag: the track thickens and a bubble shows
 * where you'll land. Arrow keys move 5 seconds, Page Up/Down 30. */

const volEl = $('vol');
const seeks = [...document.querySelectorAll('.seek')];
const tCurs = [...document.querySelectorAll('.t-cur')], tDurs = [...document.querySelectorAll('.t-dur')];
let seeking = null; // { bar, f, id }
const duration = () => !cur || cur.kind === 'radio' ? 0 : isFinite(el.duration) && el.duration ? el.duration : item()?.dur || 0;
const setText = (els, t) => els.forEach(e => { if (e.textContent !== t) e.textContent = t; });
/* The played part of each seek bar is a wave in the song's colour. It swells with the bass, drifts while the
 * music plays and lies flat when it stops. Live radio waves along its whole length, in red. The wave is drawn
 * on a canvas, only for the bar in view, and the loop sleeps once the wave has settled. */
const waves = seeks.map(s => ({ s, c: s.querySelector('.seek-wave'), inFull: !!s.closest('#full') })).filter(w => w.c);
waves.forEach(w => w.s.classList.add('wave'));
let waveRaf = 0, waveAmp = 0, wavePhase = 0, waveLast = 0, waveCol = '', waveColAt = -1e9;
function kickWave() { if (!waveRaf) waveRaf = requestAnimationFrame(waveFrame); }
function waveFrame(t) {
  waveRaf = 0;
  const dt = waveLast ? Math.min(50, t - waveLast) / 16.67 : 1; waveLast = t;
  const on = isPlaying();
  const lvl = !on ? 0 : clamp(fullOpen ? (bands[1] + bands[2] + bands[3] + bands[4]) / 4 : beat, 0, 1);
  const goal = on ? (reduce ? .6 : .5 + lvl * .7) : 0;
  waveAmp = reduce ? goal : waveAmp + (goal - waveAmp) * (1 - Math.pow(.8, dt));
  if (on && !reduce) wavePhase = (wavePhase + dt * (.011 + lvl * .02)) % 1;
  if (t - waveColAt > 300) { waveCol = getComputedStyle(waves.find(w => w.inFull === fullOpen)?.s || body).getPropertyValue('--art').trim() || '#5aa2ff'; waveColAt = t; }
  waves.forEach(drawWave);
  if (!reduce && (on || waveAmp > .004)) waveRaf = requestAnimationFrame(waveFrame); else waveLast = 0;
}
function drawWave({ s, c, inFull }) {
  if (inFull !== fullOpen) return;
  const W = s.clientWidth, H = s.clientHeight;
  if (!W || !H) return;
  const dpr = Math.min(2, devicePixelRatio || 1), cw = Math.round(W * dpr), ch = Math.round(H * dpr);
  if (c.width !== cw || c.height !== ch) { c.width = cw; c.height = ch; }
  const g = c.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0); g.clearRect(0, 0, W, H);
  const live = s.classList.contains('onair');
  const p = live ? 1 : +s.style.getPropertyValue('--p') || 0, b = +s.style.getPropertyValue('--b') || 0;
  const big = inFull, drag = s.classList.contains('drag'), hot = drag || s.matches(':hover, :focus-visible');
  const lw = (big ? 5 : 4) + (drag ? 3 : hot ? 1.5 : 0), mid = H / 2, pad = lw / 2 + 1;
  const x0 = pad, x1 = W - pad, xp = x0 + (x1 - x0) * p, xb = x0 + (x1 - x0) * Math.max(p, b);
  g.lineCap = 'round'; g.lineWidth = lw;
  if (xp < x1) { g.strokeStyle = 'rgba(255,255,255,.17)'; g.beginPath(); g.moveTo(xp, mid); g.lineTo(x1, mid); g.stroke(); }
  if (xb > xp + 1) { g.strokeStyle = 'rgba(255,255,255,.13)'; g.beginPath(); g.moveTo(xp, mid); g.lineTo(xb, mid); g.stroke(); }
  if (xp < x0 + .5) return;
  const A = waveAmp * (big ? 5.5 : 3.6) * (drag ? .35 : 1), L = big ? 36 : 26, ph = wavePhase * Math.PI * 2;
  g.strokeStyle = live ? '#ff2d55' : waveCol;
  g.beginPath(); g.moveTo(x0, mid);
  for (let x = x0; x <= xp; x += 1.5) {
    const taper = Math.max(0, Math.min(1, (x - x0) / 14, live ? 1 : (xp - x) / 14));
    g.lineTo(x, mid + Math.sin(x / L * Math.PI * 2 - ph) * A * taper);
  }
  g.lineTo(xp, mid); g.stroke();
}
seeks.forEach(s => ['pointerenter', 'pointerleave', 'focus', 'blur'].forEach(ev => s.addEventListener(ev, kickWave)));
addEventListener('resize', kickWave);

const paintSeek = () => {
  const live = cur?.kind === 'radio', d = duration();
  const p = seeking ? seeking.f : d ? clamp(el.currentTime / d, 0, 1) : 0;
  let b = 0;
  if (d && el.buffered.length) { try { b = clamp(el.buffered.end(el.buffered.length - 1) / d, 0, 1); } catch {} }
  seeks.forEach(s => {
    s.classList.toggle('onair', !!live);
    s.style.setProperty('--p', live ? 1 : p.toFixed(4));
    s.style.setProperty('--b', b.toFixed(3));
    s.tabIndex = live || !cur ? -1 : 0;
    s.setAttribute('aria-valuemax', String(Math.round(d)));
    s.setAttribute('aria-valuenow', String(Math.round(p * d)));
    s.setAttribute('aria-valuetext', live ? 'Live' : `${fmt(p * d)} of ${fmt(d)}`);
  });
  setText(tCurs, !cur ? '0:00' : live ? 'Live' : fmt(p * d));
  setText(tDurs, live ? 'Radio' : fmt(d));
  kickWave();
};
const seekTo = t => {
  const d = el.duration;
  if (!cur || cur.kind === 'radio' || !isFinite(d) || !d) return;
  mixer?.cancel();
  el.currentTime = clamp(t, 0, d - .25); paintSeek();
};
const seekBy = s => { if (cur && cur.kind !== 'radio') seekTo(el.currentTime + s); };
/** Where an episode is, kept every few seconds and on pause, so it resumes there. */
let podSavedAt = 0;
function podTick(force) {
  const it = item();
  if (!it || it.kind !== 'pod' || !pods || (!force && Date.now() - podSavedAt < 5000)) return;
  podSavedAt = Date.now();
  pods.savePos(it.uid, el.currentTime, el.duration);
}
const paintSpeed = () => ['speed', 'speed2'].forEach(id => { const b = $(id); b.textContent = `${podSpeed}×`; b.setAttribute('aria-label', `Playback speed ${podSpeed} times. Press to change it.`); });
const cycleSpeed = () => {
  podSpeed = SPEEDS[(SPEEDS.indexOf(podSpeed) + 1) % SPEEDS.length];
  try { localStorage.setItem(SPEED_KEY, String(podSpeed)); } catch {}
  if (cur?.kind === 'pod') { el.defaultPlaybackRate = podSpeed; el.playbackRate = podSpeed; }
  paintSpeed();
};
['speed', 'speed2'].forEach(id => $(id).addEventListener('click', cycleSpeed));
['back15', 'back15b'].forEach(id => $(id).addEventListener('click', () => seekBy(-15)));
['fwd30', 'fwd30b'].forEach(id => $(id).addEventListener('click', () => seekBy(30)));
paintSpeed();
seeks.forEach(bar => {
  const tip = bar.querySelector('.seek-tip');
  const at = e => { const r = bar.getBoundingClientRect(); return clamp((e.clientX - r.left) / r.width, 0, 1); };
  const show = f => { seeking.f = f; tip.textContent = fmt(f * duration()); paintSeek(); };
  bar.addEventListener('pointerdown', e => {
    if (e.button !== 0 || !cur || cur.kind === 'radio' || !duration()) return;
    e.preventDefault();
    try { bar.setPointerCapture(e.pointerId); } catch {}
    seeking = { bar, f: 0, id: e.pointerId };
    bar.classList.add('drag'); bar.focus({ preventScroll: true });
    show(at(e));
  });
  bar.addEventListener('pointermove', e => { if (seeking?.bar === bar && seeking.id === e.pointerId) show(at(e)); });
  const end = e => {
    if (seeking?.bar !== bar) return;
    const f = seeking.f; seeking = null; bar.classList.remove('drag');
    if (e.type === 'pointerup') seekTo(f * duration()); else paintSeek();
  };
  bar.addEventListener('pointerup', end);
  bar.addEventListener('pointercancel', end);
  bar.addEventListener('keydown', e => {
    const step = { ArrowLeft: -5, ArrowDown: -5, ArrowRight: 5, ArrowUp: 5, PageDown: -30, PageUp: 30 }[e.key];
    if (step) { e.preventDefault(); e.stopPropagation(); seekTo(el.currentTime + step); }
    else if (e.key === 'Home') { e.preventDefault(); seekTo(0); }
    else if (e.key === 'End') { e.preventDefault(); seekTo(duration()); }
  });
});

volEl.value = saved.volume ?? 80; fillRange(volEl);
volEl.addEventListener('input', () => { aTap.volume = aTap2.volume = aPlain.volume = volEl.value / 100; fillRange(volEl); save(); });

['play', 'play2'].forEach(id => $(id).addEventListener('click', toggle));
['next', 'next2'].forEach(id => $(id).addEventListener('click', () => next()));
['prev', 'prev2'].forEach(id => $(id).addEventListener('click', prev));
if ('mediaSession' in navigator) {
  [['play', play], ['pause', pause], ['nexttrack', () => next()], ['previoustrack', prev], ['seekbackward', () => seekBy(-15)], ['seekforward', () => seekBy(30)]].forEach(([a, f]) => { try { navigator.mediaSession.setActionHandler(a, f); } catch {} });
}
addEventListener('keydown', e => {
  if ((e.key === 'k' || e.key === 'K') && (e.metaKey || e.ctrlKey)) { e.preventDefault(); openSearch(); return; }
  if (e.key === 'Escape' && searchOpen) { closeSearch(); return; }
  if (e.target.closest?.('input, textarea, select') || e.metaKey || e.ctrlKey || e.altKey) return;
  if (e.key === '/') { e.preventDefault(); openSearch(); return; }
  if (e.key === ' ' && !e.target.closest?.('button, a')) { e.preventDefault(); toggle(); }
  else if (e.key === 'n' || e.key === 'N') next();
  else if (e.key === 'p' || e.key === 'P') prev();
  else if (/^[1-5]$/.test(e.key)) choosePlace(ORDER[+e.key - 1], true);
  else if (e.key === 'f' || e.key === 'F') fullOpen ? toggleFullscreen() : openFull(true);
  else if (e.key === 'Escape' && fullOpen) closeFull();
  else if ((e.key === 'v' || e.key === 'V') && fullOpen) setViz(VIZ_STYLES[(VIZ_STYLES.findIndex(([id]) => id === vizStyle) + 1) % VIZ_STYLES.length][0]);
});

// ---------------------------------------------------------------- the 3D shelf
/* Covers stand on a shelf in 3D: the one in front faces you, the rest turn away to
 * each side. Drag or swipe it, scroll sideways, use the arrow keys, or click a cover
 * to bring it forward. Click the one in front to play. The shelf goes round in a
 * loop, so there are always covers on both sides, and it reaches as far as the
 * window is wide. */

const flowEl = $('flow'), trackEl = $('flowTrack');
const flow = { items: [], pos: 0, target: 0, els: [], shades: [], raf: 0, drag: null, W: 300, capI: -1, wheel: 0, dragged: false };
const shadeTag = '<i class="fc-shade"></i>';
const playIcons = `<span class="fc-play">${IC.play.replace('<svg', '<svg class="i-play"')}${IC.pause.replace('<svg', '<svg class="i-pause"')}</span>`;

const measureFlow = () => {
  flow.W = flow.els[0]?.offsetWidth || parseFloat(getComputedStyle(body).getPropertyValue('--cover')) || 300;
  // How many covers fit on each side of the one in front.
  flow.reach = clamp(Math.ceil((innerWidth / 2 - flow.W * .64) / (flow.W * .26)) + 1, 3, 16);
};
const count = () => flow.els.length;
const mod = (v, n) => ((v % n) + n) % n;
/** The shortest way round the loop from the shelf's position to cover i. */
const around = d => { const n = count(); return n ? mod(d + n / 2, n) - n / 2 : d; };
const front = () => count() ? mod(Math.round(flow.target), count()) : 0;
const layoutFlow = () => {
  const W = flow.W, n = count(), reach = Math.min(flow.reach || 7, Math.floor((n - 1) / 2));
  for (let i = 0; i < n; i++) {
    const e = flow.els[i], d = around(i - flow.pos), a = Math.abs(d), s = Math.sign(d);
    if (a > reach + .5) { if (e.style.visibility !== 'hidden') e.style.visibility = 'hidden'; continue; }
    e.style.visibility = '';
    const near = Math.min(a, 1), far = Math.max(0, a - 1);
    e.style.transform = `translate3d(${s * (near * W * .64 + far * W * .26)}px,0,${-(near * W * .6 + far * W * .05)}px) rotateY(${-s * near * 60}deg)`;
    e.style.zIndex = String(200 - Math.round(a * 20));
    const sh = flow.shades[i]; if (sh) sh.style.opacity = (near * .38 + far * .06).toFixed(3);
    e.classList.toggle('refl', a < 2.5);
    e.style.opacity = a > reach - .5 ? String(clamp(reach + .5 - a, 0, 1)) : ''; // the last ones fade out at the edges
    e.classList.toggle('mid', a < .5);
  }
  const ci = n ? mod(Math.round(flow.pos), n) : 0;
  if (ci !== flow.capI) captionFlow(ci);
};
const captionFlow = i => {
  flow.capI = i;
  const t = flow.items[i];
  $('flowTitle').textContent = t ? t.title : ' ';
  $('flowSub').textContent = t ? `${t.artist} · trending in ${genreName(t.genre)}` : ' ';
  flow.els.forEach((e, k) => e.tabIndex = k === i ? 0 : -1);
  // Nothing playing: the page takes its colour from the cover in front, once the shelf comes to rest. (Recolouring
  // on every cover it passed redrew the whole page and the player bar's blur for 1.2 s each time, mid-swipe.)
  if (t && !(cur && (isPlaying() || wantPlay))) {
    clearTimeout(captionFlow.t);
    captionFlow.t = setTimeout(function settle() {
      if (flow.raf || flow.drag) { captionFlow.t = setTimeout(settle, 120); return; }
      if (flow.items[flow.capI] === t) tintFrom(t.thumb);
    }, 250);
  }
};
const animateFlow = () => {
  if (reduce) { flow.pos = flow.target; layoutFlow(); return; }
  if (flow.raf) return;
  const step = () => {
    if (!flow.drag) {
      const diff = flow.target - flow.pos;
      flow.pos += diff * .14;
      if (Math.abs(diff) < .002) { flow.pos = flow.target; layoutFlow(); flow.raf = 0; return; }
    }
    layoutFlow();
    flow.raf = requestAnimationFrame(step);
  };
  flow.raf = requestAnimationFrame(step);
};
/** Bring cover i to the front, going the short way round. */
const flowTo = i => { flow.target += around(i - flow.target); animateFlow(); };
const flowBy = k => { flow.target = Math.round(flow.target) + k; animateFlow(); };

const renderFlow = (items, sweepFrom) => {
  flow.items = items;
  trackEl.innerHTML = items.map((t, i) => `<button class="fc" data-i="${i}" data-id="${esc(t.uid)}" tabindex="-1" aria-label="${esc(t.title)}, ${esc(t.artist)}">${imgTag(t, t.art, 'draggable="false"')}${shadeTag}${playIcons}</button>`).join('');
  flow.els = [...trackEl.children];
  flow.shades = flow.els.map(e => e.querySelector('.fc-shade'));
  measureFlow();
  $('flowEmpty').hidden = items.length > 0;
  flow.capI = -1;
  flow.target = 0;
  flow.pos = reduce ? 0 : (sweepFrom ?? 0);
  layoutFlow();
  animateFlow();
  markRows();
};
const flowSkeleton = () => {
  flow.items = [];
  trackEl.innerHTML = Array.from({ length: 9 }, (_, i) => `<span class="fc skel" data-i="${i}">${shadeTag}</span>`).join('');
  flow.els = [...trackEl.children];
  flow.shades = flow.els.map(e => e.querySelector('.fc-shade'));
  measureFlow(); flow.pos = flow.target = 4; flow.capI = -1;
  layoutFlow();
  $('flowTitle').textContent = ' '; $('flowSub').textContent = 'Finding what’s trending…';
};

flowEl.addEventListener('pointerdown', e => {
  if (e.button !== 0 || !flow.items.length) return;
  flow.drag = { x: e.clientX, pos: flow.pos, moved: false, lx: e.clientX, lt: e.timeStamp, v: 0, id: e.pointerId };
  flow.dragged = false;
});
flowEl.addEventListener('pointermove', e => {
  const d = flow.drag; if (!d || e.pointerId !== d.id) return;
  const dx = e.clientX - d.x;
  if (!d.moved && Math.abs(dx) > 6) { d.moved = true; try { flowEl.setPointerCapture(d.id); } catch {} }
  if (!d.moved) return;
  const per = flow.W * .3;
  flow.pos = d.pos - dx / per;
  const dt = Math.max(1, e.timeStamp - d.lt);
  d.v = d.v * .6 + ((e.clientX - d.lx) / dt) * .4; d.lx = e.clientX; d.lt = e.timeStamp;
  layoutFlow();
});
const endDrag = e => {
  const d = flow.drag; if (!d || (e && e.pointerId !== d.id)) return;
  flow.drag = null;
  if (!d.moved) return;
  flow.dragged = true;
  const fling = clamp(-d.v * 4.5, -6, 6); // a quick flick throws a few covers
  flowTo(Math.round(flow.pos + fling));
};
flowEl.addEventListener('pointerup', endDrag);
flowEl.addEventListener('pointercancel', endDrag);
flowEl.addEventListener('click', e => {
  if (flow.dragged) { flow.dragged = false; return; }
  const b = e.target.closest('.fc[data-id]'); if (!b) return;
  const i = +b.dataset.i;
  if (i !== front()) { flowTo(i); return; }
  playAt('flow', i);
});
flowEl.addEventListener('wheel', e => {
  if (!flow.items.length) return;
  const dx = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.shiftKey ? e.deltaY : 0;
  if (!dx) return;
  e.preventDefault();
  flow.wheel += dx;
  if (Math.abs(flow.wheel) > 46) { flowBy(Math.sign(flow.wheel)); flow.wheel = 0; }
}, { passive: false });
flowEl.addEventListener('keydown', e => {
  if (!flow.items.length) return;
  const k = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
  if (k) { e.preventDefault(); flowBy(k); flow.els[front()]?.focus({ preventScroll: true }); }
  else if (e.key === 'Home') { e.preventDefault(); flowTo(0); }
  else if (e.key === 'End') { e.preventDefault(); flowTo(flow.items.length - 1); }
  else if (e.key === 'Enter') { e.preventDefault(); playAt('flow', front()); }
});
addEventListener('resize', () => { measureFlow(); layoutFlow(); });

// ---------------------------------------------------------------- artists you like
/* The heart by the artist's name likes them (Audius songs only: those know who made them).
 * Liked artists get a row of their own, which plays their most played songs, and a few of
 * their songs are slipped into each place's mix. Kept in this browser only. */

const LIKES = 'radioly.listen.artists';
let liked = (() => { try { return JSON.parse(localStorage.getItem(LIKES) || '[]').filter(a => a && a.id); } catch { return []; } })();
const saveLikes = () => { try { localStorage.setItem(LIKES, JSON.stringify(liked)); } catch {} };
const isLiked = id => liked.some(a => a.id === id);

/** An artist's songs, most played first. */
const artistSongs = id => remember(`u:${id}`, async () => {
  const ts = await audius(`users/${encodeURIComponent(id)}/tracks?limit=50`);
  return ts.filter(usable).sort((a, b) => (b.play_count || 0) - (a.play_count || 0)).slice(0, 25).map(t => toTrack(t));
});

const paintLikes = () => {
  const it = cur ? item() : null, id = it?.kind === 'mix' ? it.artistId : '';
  ['npLike', 'fullLike'].forEach(b => {
    const btn = $(b);
    btn.hidden = !id;
    const on = !!id && isLiked(id);
    btn.setAttribute('aria-pressed', String(on));
    const say = on ? `Unlike ${it.artist}` : `Like ${it?.artist || 'this artist'}`;
    btn.setAttribute('aria-label', say); btn.title = say;
  });
};

const faceHTML = a => {
  const pic = a.pic ? `<img src="${esc(a.pic)}" data-alts="${esc(altsOf(a.pic, a.picMirrors))}" alt="" loading="lazy" decoding="async">` : `<b>${esc((a.name || '?').trim().charAt(0).toUpperCase())}</b>`;
  return `<button class="artist" data-artist="${esc(a.id)}" title="Play ${esc(a.name)}"><span class="face">${pic}<span class="go" aria-hidden="true">${IC.play}</span></span><span>${esc(a.name)}</span></button>`;
};
const renderLikes = () => {
  $('likesShelf').hidden = !liked.length;
  $('row-likes').innerHTML = liked.map(faceHTML).join('');
  markRows();
};

const toggleLike = btn => {
  const it = cur ? item() : null;
  if (!it || it.kind !== 'mix' || !it.artistId) return;
  if (isLiked(it.artistId)) {
    liked = liked.filter(a => a.id !== it.artistId);
    toast(`Removed ${it.artist} from artists you like.`);
  } else {
    liked.unshift({ id: it.artistId, name: it.artist, pic: it.pic || '', picMirrors: it.picMirrors || [] });
    liked = liked.slice(0, 60);
    toast(`You like ${it.artist}. Their songs will turn up in your mixes.`);
    btn.classList.remove('pop'); void btn.offsetWidth; btn.classList.add('pop');
  }
  saveLikes(); paintLikes(); renderLikes();
};
['npLike', 'fullLike'].forEach(b => $(b).addEventListener('click', e => { e.stopPropagation(); toggleLike(e.currentTarget); }));

const playArtist = async id => {
  const a = liked.find(x => x.id === id) || foundArtists.get(id); if (!a) return;
  const by = cur && cur.kind === 'mix' ? item()?.artistId : '';
  if (by === id && cur.key === 'artist') { toggle(); return; }
  const songs = await artistSongs(id).catch(() => []);
  if (!songs.length) { toast(`${a.name}'s songs couldn’t be reached just now.`); return; }
  lists.artist = songs;
  load('artist', 0);
};

/** A place's mix with a few songs by artists you like slipped in: one each from up to four of them. */
const withLiked = async mix => {
  if (!liked.length || !mix.length) return mix;
  const pick = shuffle(liked).slice(0, 4);
  const got = await Promise.allSettled(pick.map(a => artistSongs(a.id)));
  const have = new Set(mix.map(t => t.uid)), out = mix.slice();
  let at = 2;
  got.forEach(r => {
    if (r.status !== 'fulfilled') return;
    const s = shuffle(r.value.slice(0, 8)).find(t => !have.has(t.uid));
    if (!s) return;
    have.add(s.uid); out.splice(Math.min(at, out.length), 0, s); at += 4;
  });
  return out;
};

// ---------------------------------------------------------------- shelves

const cardHTML = (t, key, i) => `<button class="card" data-key="${key}" data-i="${i}" data-id="${esc(t.uid)}">
  <span class="card-art">${t.art ? imgTag(t, t.art, 'loading="lazy"') : IC.note}<span class="lp-eq" aria-hidden="true"><i></i><i></i><i></i></span><span class="go" aria-hidden="true">${IC.play}</span></span>
  <b>${esc(t.title)}</b><span class="who">${esc(t.artist)}</span></button>`;
const stationHTML = (s, i) => `<button class="card stn" data-key="radio" data-i="${i}" data-id="${esc(s.uid)}">
  <span class="card-art">${s.logo ? `<img src="${esc(s.logo)}" alt="" loading="lazy" referrerpolicy="no-referrer">` : IC.radio.replace('<svg', '<svg class="ph"')}<span class="live">Live</span><span class="lp-eq" aria-hidden="true"><i></i><i></i><i></i></span><span class="go" aria-hidden="true">${IC.play}</span></span>
  <b>${esc(s.title)}</b><span class="who">${COUNTRY && s.cc === COUNTRY ? '<i class="near">Near you</i> · ' : ''}${esc(s.tags || s.artist)}</span></button>`;
const skeletonCards = n => Array.from({ length: n }, () => '<div><div class="skel-card"></div></div>').join('');
const navBtns = `<div class="shelf-nav"><button class="ic sm" data-dir="-1" aria-label="Scroll back">${IC.left}</button><button class="ic sm" data-dir="1" aria-label="Scroll on">${IC.right}</button></div>`;
const shelfHTML = (key, title, sub) => `<section class="shelf" id="shelf-${key}" aria-labelledby="h-${key}"><div class="shelf-head wrap"><div><h2 id="h-${key}">${esc(title)}</h2><p class="shelf-sub">${esc(sub)}</p></div>${navBtns}</div><div class="row-scroll" id="row-${key}">${skeletonCards(8)}</div></section>`;

const fillRow = key => {
  const row = $(`row-${key}`); if (!row) return;
  const l = lists[key] || [];
  row.closest('.shelf').hidden = l.length < 4; // a row of one or two looks broken; those songs are still on the shelf above
  row.innerHTML = l.map((t, i) => cardHTML(t, key, i)).join('');
  markRows();
};
const renderStations = () => {
  const row = $('radioList');
  row.innerHTML = lists.radio.map(stationHTML).join('');
  row.querySelectorAll('img').forEach(img => img.addEventListener('error', () => { img.replaceWith(Object.assign(document.createElement('span'), { innerHTML: IC.radio.replace('<svg', '<svg class="ph"') }).firstChild); }, { once: true }));
  markRows();
};
/** Whatever is playing is marked wherever it appears: the shelf, a row, your files. */
const markRows = () => {
  const id = cur ? item()?.uid : '';
  document.querySelectorAll('.card[data-id], .row[data-id], .fc[data-id]').forEach(e => e.classList.toggle('on', !!id && e.dataset.id === id));
  const by = cur && cur.kind === 'mix' ? item()?.artistId : '';
  document.querySelectorAll('.artist[data-artist]').forEach(e => e.classList.toggle('on', !!by && e.dataset.artist === by));
  pods?.mark();
};
document.addEventListener('click', e => {
  const link = e.target.closest('.row[data-href]');
  if (link) { closeSearch(); location.hash = link.dataset.href; return; }
  const a = e.target.closest('.artist[data-artist]');
  if (a) { playArtist(a.dataset.artist); return; }
  const c = e.target.closest('.card[data-key], .row[data-key]');
  if (c) { playAt(c.dataset.key, +c.dataset.i); return; }
  const nav = e.target.closest('.shelf-nav [data-dir]');
  if (nav) { const row = nav.closest('.shelf').querySelector('.row-scroll'); row.scrollBy({ left: +nav.dataset.dir * row.clientWidth * .8, behavior: reduce ? 'auto' : 'smooth' }); }
});
document.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.matches('.row[data-key], .row[data-href]')) e.target.click(); });

/** Interleave the genres' trending lists so the shelf mixes them, one song per artist. */
const interleave = lists_ => {
  const out = [], seen = new Set(), who = new Set();
  for (let r = 0; out.length < 30 && r < 24; r++) {
    for (const l of lists_) {
      const t = l[r]; if (!t || seen.has(t.uid) || who.has(t.artist)) continue;
      seen.add(t.uid); who.add(t.artist); out.push(t);
    }
  }
  return out.slice(0, 30);
};

let gen = 0;
/** Fetch everything for the place and hour. `then` says what to play once it's in: 'flow', 'mix', or nothing. */
const refreshMusic = async then => {
  const my = ++gen;
  const P = PLACES[place], genres = trendFor(place, now);
  const genreKeys = genres.map((_, i) => `g${i}`);
  $('shelves').innerHTML =
    shelfHTML('mix', `${P.name} mix`, `Songs for this ${WHEN_WORD[now]}, picked by mood.`) +
    genres.map((g, i) => shelfHTML(genreKeys[i], `Trending in ${genreName(g)}`, 'The most played this week.')).join('');
  flowSkeleton();
  const trend = genres.map(g => remember(`t:${g}`, () => trending(g)).catch(() => []));
  trend.forEach((p, i) => p.then(ts => { if (my === gen) { lists[genreKeys[i]] = ts; fillRow(genreKeys[i]); } }));
  // A mix that just ran out asks for a new one rather than the saved one.
  const mixP = remember(`m:${place}:${now}`, () => buildMix(place, now), then !== 'mix').catch(() => []);
  mixP.then(withLiked).then(m => { if (my !== gen) return; lists.mix = m; fillRow('mix'); if (then === 'mix' && m.length) load('mix', 0); });
  const all = await soon(trend, 700);
  if (my !== gen) return;
  lists.flow = interleave(all);
  renderFlow(lists.flow, 5);
  if (!lists.flow.length) {
    $('flowEmpty').textContent = 'Songs couldn’t be reached just now. Live radio may still work.';
    $('flowTitle').textContent = ' '; $('flowSub').textContent = ' ';
  }
  if (then === 'flow') {
    if (lists.flow.length) load('flow', 0);
    else { setLoading(false); wantPlay = false; }
  }
};

let radioFor = '';
const refreshRadio = async () => {
  const key = `${place}/${now}`;
  radioFor = key;
  $('radioList').innerHTML = skeletonCards(8);
  $('radioNote').textContent = `Stations for ${PLACES[place].name.toLowerCase()}${COUNTRY_NAME ? `, ones in ${COUNTRY_NAME} first` : ''}.`;
  try {
    const r = await remember(`r:${place}:${now}:${COUNTRY || ''}`, () => buildRadio(place, now));
    if (radioFor !== key) return;
    lists.radio = r; renderStations();
  } catch {
    if (radioFor !== key) return;
    $('radioList').innerHTML = ''; $('radioNote').textContent = 'Stations couldn’t be reached just now.';
  }
};

/** Pressing play with nothing chosen plays the cover in front. */
const startPlace = () => {
  ensureAudio();
  if (lists.flow.length) return load('flow', front());
  if (lists.mix.length) return load('mix', 0);
  setLoading(true); wantPlay = true;
  refreshMusic('flow');
};

const choosePlace = (id, byHand) => {
  if (byHand) { manual = true; manualAt = Date.now(); }
  const changed = id !== place;
  place = id;
  paintScene(); save();
  if (!changed && byHand) return;
  // If the place's music is playing, the new place takes over; your files and other tabs are left alone.
  const following = cur && (cur.kind === 'mix' || cur.kind === 'radio') && (wantPlay || isPlaying());
  const kind = cur?.kind;
  refreshRadio().then(() => { if (following && kind === 'radio' && lists.radio.length) load('radio', 0); });
  refreshMusic(following && kind === 'mix' ? 'flow' : null);
  if (!following) tintFrom('');
  if (byHand) toast(`${PLACES[id].name}: ${PLACES[id].line[now]}`);
};

// ---------------------------------------------------------------- search
/* Any song or artist on Audius, any station on Radio Browser. Opens from the bar at the top, or with / or Ctrl+K.
 * Results play like any shelf: the songs found become the list that plays on. The player bar stays in view. */

const searchEl = $('search'), qEl = $('q'), searchBody = $('searchBody');
const foundArtists = new Map();
const RECENT = 'radioly.listen.searches';
let recent = (() => { try { return JSON.parse(localStorage.getItem(RECENT) || '[]').slice(0, 8); } catch { return []; } })();
const QUICK = ['lo-fi', 'house', 'jazz', 'hip-hop', 'acoustic', 'afrobeats', 'chill', 'bollywood', 'synthwave', 'classical'];
let searchOpen = false, searchSeq = 0, searchT = 0, lastFocus = null;

const openSearch = () => {
  if (searchOpen) { qEl.focus(); qEl.select(); return; }
  if (fullOpen) closeFull();
  searchOpen = true; lastFocus = document.activeElement;
  searchEl.hidden = false; body.classList.add('searching');
  requestAnimationFrame(() => searchEl.classList.add('in'));
  if (!qEl.value.trim()) paintSearchIdle();
  qEl.focus(); qEl.select();
};
const closeSearch = () => {
  if (!searchOpen) return;
  searchOpen = false; searchEl.classList.remove('in'); body.classList.remove('searching');
  setTimeout(() => { if (!searchOpen) searchEl.hidden = true; }, reduce ? 0 : 220);
  lastFocus?.focus?.();
};
const remember_q = q => { recent = [q, ...recent.filter(x => x.toLowerCase() !== q.toLowerCase())].slice(0, 8); try { localStorage.setItem(RECENT, JSON.stringify(recent)); } catch {} };
const chip = (q, cls = '') => `<button class="s-chip ${cls}" data-q="${esc(q)}">${esc(q)}</button>`;
const paintSearchIdle = () => {
  searchBody.innerHTML = (recent.length ? `<section class="s-sec"><h3>Recent</h3><div class="s-chips">${recent.map(q => chip(q, 'past')).join('')}</div></section>` : '') +
    `<section class="s-sec"><h3>Try</h3><div class="s-chips">${QUICK.map(q => chip(q)).join('')}</div></section>`;
};
const songRow = (t, key, i) => `<li class="row" data-key="${key}" data-i="${i}" data-id="${esc(t.uid)}" tabindex="0"><span class="art">${t.thumb ? imgTag(t, t.thumb, 'loading="lazy"') : IC.note}<span class="lp-eq" aria-hidden="true"><i></i><i></i><i></i></span></span><span class="t"><b>${esc(t.title)}</b><span>${esc(t.artist)}${t.genre ? ` · ${esc(genreName(t.genre))}` : ''}</span></span><span class="d">${fmt(t.dur)}</span></li>`;
const stationRow = (s, i) => `<li class="row stn" data-key="searchRadio" data-i="${i}" data-id="${esc(s.uid)}" tabindex="0"><span class="art tile">${s.logo ? `<img src="${esc(s.logo)}" alt="" loading="lazy" referrerpolicy="no-referrer" onerror="this.remove()">` : IC.radio}</span><span class="t"><b>${esc(s.title)}</b><span>${esc([s.artist, s.tags].filter(Boolean).join(' · '))}</span></span><span class="d live-tag">Live</span></li>`;

const runSearch = async q => {
  const mine = ++searchSeq;
  searchBody.innerHTML = `<p class="s-note">Looking for “${esc(q)}”…</p>`;
  const [songs, users, stations, shows] = await Promise.allSettled([
    audius(`tracks/search?query=${encodeURIComponent(q)}&limit=40`),
    audius(`users/search?query=${encodeURIComponent(q)}&limit=12`),
    rb(`stations/search?name=${encodeURIComponent(q)}&order=clickcount&reverse=true&hidebroken=true&is_https=true&limit=20`),
    pods.searchRows(q),
  ]);
  const podHTML = shows.status === 'fulfilled' ? shows.value : '';
  if (mine !== searchSeq) return;
  const tracks = songs.status === 'fulfilled' ? songs.value.filter(usable).map(t => toTrack(t)) : [];
  const seenSt = new Set();
  const sts = stations.status === 'fulfilled' ? stations.value.map(toStation).filter(s => s && !seenSt.has(s.key) && seenSt.add(s.key)).slice(0, 8) : [];
  // Artists with songs to play, the ones most followed first.
  const artists = users.status === 'fulfilled' ? users.value.filter(u => (u.track_count || 0) > 0).sort((a, b) => (b.follower_count || 0) - (a.follower_count || 0)).slice(0, 8)
    .map(u => ({ id: u.id, name: u.name, pic: u.profile_picture?.['150x150'] || u.profile_picture?.['480x480'] || '', picMirrors: u.profile_picture?.mirrors || [] })) : [];
  artists.forEach(a => foundArtists.set(a.id, a));
  lists.search = tracks; lists.searchRadio = sts;
  if (!tracks.length && !sts.length && !artists.length && !podHTML) {
    const down = [songs, users, stations, shows].every(r => r.status === 'rejected');
    searchBody.innerHTML = `<p class="s-note">${down ? 'Search couldn’t be reached just now. Try again in a moment.' : `Nothing found for “${esc(q)}”. Try an artist, a genre or a station’s name.`}</p>`;
    return;
  }
  remember_q(q);
  searchBody.innerHTML =
    (artists.length ? `<section class="s-sec"><h3>Artists</h3><div class="row-scroll artists s-artists">${artists.map(faceHTML).join('')}</div></section>` : '') +
    (tracks.length ? `<section class="s-sec"><h3>Songs</h3><ol class="rows s-rows">${tracks.slice(0, 30).map((t, i) => songRow(t, 'search', i)).join('')}</ol></section>` : '') +
    podHTML +
    (sts.length ? `<section class="s-sec"><h3>Radio</h3><ol class="rows s-rows">${sts.map(stationRow).join('')}</ol></section>` : '');
  markRows();
};
qEl.addEventListener('input', () => {
  clearTimeout(searchT);
  const q = qEl.value.trim();
  if (!q) { searchSeq++; paintSearchIdle(); return; }
  if (q.length < 2) return;
  searchT = setTimeout(() => runSearch(q), 280);
});
qEl.addEventListener('keydown', e => {
  if (e.key === 'Enter') { clearTimeout(searchT); const q = qEl.value.trim(); if (q) runSearch(q); }
  if (e.key === 'ArrowDown') { const first = searchBody.querySelector('.row, .artist, .s-chip'); if (first) { e.preventDefault(); first.focus(); } }
});
searchBody.addEventListener('click', e => {
  const c = e.target.closest('.s-chip');
  if (c) { qEl.value = c.dataset.q; runSearch(c.dataset.q); qEl.focus(); }
});
// Arrow keys walk the results.
searchBody.addEventListener('keydown', e => {
  if (e.key !== 'ArrowDown' && e.key !== 'ArrowUp') return;
  const all = [...searchBody.querySelectorAll('.row, .artist, .s-chip')];
  const i = all.indexOf(document.activeElement);
  if (i < 0) return;
  e.preventDefault();
  if (e.key === 'ArrowUp' && i === 0) { qEl.focus(); return; }
  all[clamp(i + (e.key === 'ArrowDown' ? 1 : -1), 0, all.length - 1)]?.focus();
});
$('openSearch').addEventListener('click', openSearch);
$('closeSearch').addEventListener('click', closeSearch);
searchEl.addEventListener('pointerdown', e => { if (e.target === searchEl) closeSearch(); });

// ---------------------------------------------------------------- your files

let fileN = 0;
const renderFiles = () => {
  $('fileList').innerHTML = lists.files.map((t, i) => `<li class="row" data-key="files" data-i="${i}" data-id="${t.uid}" tabindex="0"><span class="art">${IC.note}</span><span class="t"><b>${esc(t.title)}</b><span>${esc(t.artist)}</span></span><span class="d"></span></li>`).join('');
  markRows();
};
const addFiles = files => {
  const add = [...files].filter(f => f.type.startsWith('audio/') || /\.(mp3|m4a|aac|flac|ogg|oga|opus|wav|weba|webm)$/i.test(f.name));
  if (!add.length) { toast('Those don’t look like music files.'); return; }
  add.forEach(f => {
    const base = f.name.replace(/\.[^.]+$/, '').replace(/_/g, ' ');
    const m = base.match(/^(?:\d+[\s.-]+)?(.+?)\s+-\s+(.+)$/);
    lists.files.push({ kind: 'files', uid: `f:${++fileN}`, title: m ? m[2] : base, artist: m ? m[1] : 'On this device', url: URL.createObjectURL(f), dur: 0, thumb: '' });
  });
  renderFiles();
  if (!cur || cur.kind !== 'files' || !isPlaying()) load('files', lists.files.length - add.length);
  toast(`${add.length} song${add.length > 1 ? 's' : ''} added`);
};
$('files').addEventListener('change', e => { addFiles(e.target.files); e.target.value = ''; });
const drop = $('drop');
addEventListener('dragover', e => { if ([...e.dataTransfer.types].includes('Files')) { e.preventDefault(); drop.classList.add('over'); } });
addEventListener('dragleave', e => { if (!e.relatedTarget) drop.classList.remove('over'); });
addEventListener('drop', e => { if (!e.dataTransfer.files.length) return; e.preventDefault(); drop.classList.remove('over'); addFiles(e.dataTransfer.files); });

// ---------------------------------------------------------------- connected tabs (Radioly Connect)
/* The extension's content script on this page answers postMessage. It only relays
 * what music sites put in the browser's media session and simple play/pause/skip. */

let tabsState = [];
let connectAlive = false;
const toExt = msg => postMessage({ to: 'radioly-connect', ...msg }, location.origin);
addEventListener('message', e => {
  if (e.source !== window || !e.data || e.data.from !== 'radioly-connect') return;
  const m = e.data;
  if (m.type === 'hello' || m.type === 'tabs') {
    if (!connectAlive) { connectAlive = true; $('connectOff').hidden = true; $('connectOn').hidden = false; }
    tabsState = m.tabs || [];
    renderTabs();
    // Something started in a music tab: Radioly steps back.
    if (tabsState.some(t => t.playing && t.justStarted) && (isPlaying() || wantPlay)) { pause(); toast('Paused here while your other tab plays.'); }
  }
});
toExt({ type: 'ping' });
setTimeout(() => toExt({ type: 'ping' }), 1200);

const pauseTabs = () => { if (connectAlive) tabsState.filter(t => t.playing).forEach(t => toExt({ type: 'cmd', tabId: t.tabId, cmd: 'pause' })); };
const renderTabs = () => {
  const list = $('tabList');
  if (!tabsState.length) { list.innerHTML = '<p class="shelf-sub">No music tabs are open. Open one, start a song, and it shows up here.</p>'; return; }
  list.innerHTML = tabsState.map(t => `<div class="tabrow" data-tab="${t.tabId}">
    <span class="art" style="${t.art ? `background-image:url(&quot;${esc(t.art)}&quot;)` : ''}"></span>
    <span class="t"><b>${esc(t.title || 'Nothing playing')}</b><span>${esc([t.artist, t.siteName].filter(Boolean).join(' · '))}</span></span>
    <button class="ic" data-cmd="prev" aria-label="Previous in ${esc(t.siteName)}">${IC.prev}</button>
    <button class="ic" data-cmd="${t.playing ? 'pause' : 'play'}" aria-label="${t.playing ? 'Pause' : 'Play'} ${esc(t.siteName)}">${t.playing ? IC.pause : IC.play}</button>
    <button class="ic" data-cmd="next" aria-label="Next in ${esc(t.siteName)}">${IC.next}</button>
    ${t.canSearch ? `<button class="find" data-cmd="search">Find ${esc(PLACES[place].name.toLowerCase())} music there</button>` : ''}
  </div>`).join('');
};
$('tabList').addEventListener('click', e => {
  const b = e.target.closest('[data-cmd]'); if (!b) return;
  const tabId = +b.closest('[data-tab]').dataset.tab, cmd = b.dataset.cmd;
  if (cmd === 'play') pause();
  if (cmd === 'search') { const P = PLACES[place]; toExt({ type: 'cmd', tabId, cmd, q: `${P.mix[now][0]} ${P.name === 'Cooking' ? 'kitchen' : P.name.toLowerCase()} mix` }); toast('Looking it up in that tab'); return; }
  toExt({ type: 'cmd', tabId, cmd });
});

// "Let the backdrop follow a tab": the same tab-sound sharing as the visualizer on the home page.
let follow = null;
const followTab = async () => {
  if (follow) { follow.stream.getTracks().forEach(t => t.stop()); follow.ctx.close().catch(() => {}); follow = null; toast('The backdrop follows Radioly again'); return; }
  if (!navigator.mediaDevices?.getDisplayMedia) { toast('This browser can’t share a tab’s sound.'); return; }
  try {
    let controller; if (window.CaptureController) { controller = new CaptureController(); try { controller.setFocusBehavior('no-focus-change'); } catch {} }
    const stream = await navigator.mediaDevices.getDisplayMedia({ ...(controller ? { controller } : {}), video: { displaySurface: 'browser' }, audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false, suppressLocalAudioPlayback: false }, systemAudio: 'include', selfBrowserSurface: 'exclude' });
    stream.getVideoTracks().forEach(t => t.stop());
    const tr = stream.getAudioTracks();
    if (!tr.length) { stream.getTracks().forEach(t => t.stop()); toast('That share had no sound. Leave “Also share tab audio” on.'); return; }
    const ctx = new AudioContext(), an = ctx.createAnalyser(); an.fftSize = 2048; an.smoothingTimeConstant = 0.55; an.minDecibels = -88; an.maxDecibels = -22;
    ctx.createMediaStreamSource(new MediaStream(tr)).connect(an);
    follow = { stream, ctx, an, freq: new Uint8Array(an.frequencyBinCount) };
    tr[0].addEventListener('ended', () => { if (follow && follow.stream === stream) { follow.ctx.close().catch(() => {}); follow = null; } });
    toast('The backdrop now moves with that tab');
    wakeBeat();
  } catch (e) { if (e.name !== 'NotAllowedError') toast('That tab’s sound couldn’t be shared.'); }
};
$('followTab').addEventListener('click', followTab);
$('followTab2').addEventListener('click', followTab);

// ---------------------------------------------------------------- what the music sounds like
/* 64 bands from 40 Hz to 14 kHz, spaced like hearing is, each 0..1. From the
 * analyser when the stream allows it, from a tab you shared, or (for a stream that
 * can't be analysed) a made-up spectrum with a steady beat, so nothing sits still. */

const NB = 64;
const bands = new Float32Array(NB);
let edgeKey = '', edges = [];
const bandsFrom = (an, buf) => {
  an.getByteFrequencyData(buf);
  const key = `${an.fftSize}/${an.context.sampleRate}`;
  if (key !== edgeKey) {
    edgeKey = key;
    const hz = an.context.sampleRate / an.fftSize;
    edges = Array.from({ length: NB + 1 }, (_, i) => Math.max(1, Math.round(40 * Math.pow(14000 / 40, i / NB) / hz)));
  }
  for (let i = 0; i < NB; i++) {
    const a = edges[i], b = Math.max(a + 1, edges[i + 1]);
    let m = 0;
    for (let k = a; k < b && k < buf.length; k++) if (buf[k] > m) m = buf[k];
    bands[i] = Math.min(1, Math.pow(m / 255 * (1 + .3 * i / NB), 1.7) * 1.2); // highs are quieter; lift them a little
  }
  return bands;
};
const madeUp = t => {
  const s = t / 1000, kick = Math.exp(-((s * 2) % 1) * 7), hat = Math.exp(-((s * 4 + .5) % 1) * 12);
  for (let i = 0; i < NB; i++) {
    const f = i / NB, wob = .5 + .5 * Math.sin(s * (1.3 + f * 2.1) + i * .7) * Math.sin(s * .37 + i * 1.3);
    bands[i] = clamp((f < .18 ? kick * .8 : kick * .2 * (1 - f)) + wob * (.42 - f * .2) + hat * f * .3, 0, 1);
  }
  return bands;
};
/* A voice for podcasts, which can't be analysed (their hosts don't allow it): syllables and phrases around
 * the speech formants instead of a kick drum, so the picture talks rather than dances. */
const speech = t => {
  const s = t / 1000;
  const syl = Math.max(0, Math.sin(s * 25.1) * .6 + Math.sin(s * 15.7 + 1.3) * .4), phrase = Math.max(0, Math.sin(s * .9) * .6 + Math.sin(s * .37 + 2) * .4 + .25);
  for (let i = 0; i < NB; i++) {
    const f = i / NB, formant = Math.exp(-(((f - .2) / .11) ** 2)) + .65 * Math.exp(-(((f - .42) / .09) ** 2)) + .3 * Math.exp(-(((f - .63) / .1) ** 2));
    bands[i] = clamp(formant * (.12 + .6 * syl * Math.min(1, phrase)) + .05 * (1 + Math.sin(s * 2.3 + i * .9)) * (1 - f), 0, 1);
  }
  return bands;
};
const spectrum = () => {
  if (follow) return bandsFrom(follow.an, follow.freq);
  if (!isPlaying()) { bands.fill(0); return bands; }
  if (cur?.kind === 'pod') return speech(performance.now());
  if (analyser && isTap(el)) return bandsFrom(analyser, freq);
  return madeUp(performance.now());
};

// ---------------------------------------------------------------- the page breathes with the music
/* Only the glow behind the shelf moves, by its opacity, which the compositor handles
 * without restyling or repainting anything. The loop sleeps when nothing plays. */

const glowEl = document.querySelector('.stage-glow');
let avg = 0.2, beat = 0, last = 0, shown = -1, beatRaf = 0;
const beatFrame = t => {
  beatRaf = 0;
  if (fullOpen) return;
  const dt = Math.min(50, t - last) / 16.67; last = t;
  let hit = 0;
  const src = follow ? follow : (analyser && isTap(el) && isPlaying() ? { an: analyser, freq } : null);
  if (src) {
    src.an.getByteFrequencyData(src.freq);
    let low = 0; for (let i = 2; i < 9; i++) low += src.freq[i]; low /= 7 * 255;
    hit = clamp((low - avg * 1.1) / 0.18, 0, 1);
    avg += (low - avg) * 0.05;
  } else if (isPlaying()) {
    const ph = (t / 480) % 1;
    hit = cur?.kind === 'pod' ? .1 * Math.max(0, Math.sin(t / 40)) * Math.max(0, Math.sin(t / 1100)) : Math.exp(-ph * 6) * 0.45;
  }
  beat = Math.max(hit, beat * Math.pow(0.86, dt));
  const v = Math.round((.28 + beat * .5) * 100) / 100;
  if (v !== shown) { shown = v; glowEl.style.opacity = v; }
  if (isPlaying() || follow || beat > .01) beatRaf = requestAnimationFrame(beatFrame);
};
function wakeBeat() { if (!beatRaf && !reduce && !fullOpen) { last = performance.now(); beatRaf = requestAnimationFrame(beatFrame); } }

// ---------------------------------------------------------------- the full view
/* The song big, the visualizer behind it, the controls, and the browser's own full
 * screen. F opens it (and goes full screen), Esc closes it, V changes the visualizer. */

const fullEl = $('full');
const viz = new Viz($('viz'), spectrum);
viz.style = vizStyle;
// Wide screens: the song on the left, the picture on the right. Phones: the picture on top.
viz.focus = (w, h) => {
  const wide = w > 900 && w > h;
  if (viz.style === 'terrain') return wide ? { x: .5, w: 1, y: .5, h: 1 } : { x: .5, w: 1, y: .38, h: .62 };
  return wide ? { x: .64, w: .62, y: .53, h: .9 } : { x: .5, w: 1, y: .37, h: .56 };
};
let fullOpen = false;
const paintFull = () => {
  const it = item();
  $('fullTitle').textContent = it ? it.title : 'Press play';
  $('fullSub').textContent = it ? it.artist : `Trending for ${PLACES[place].name.toLowerCase()}`;
  if (!fullOpen) return;
  const art = $('fullArt'), radio = it?.kind === 'radio', big = it ? (radio ? it.logo : it.art || it.thumb) : '';
  const k = big || (radio ? 'radio' : 'note');
  if (art.dataset.k === k) return;
  art.dataset.k = k;
  art.className = 'full-art' + (radio && big ? ' tile' : '');
  art.innerHTML = !big ? (radio ? IC.radio : IC.note) : radio ? `<img src="${esc(big)}" alt="" referrerpolicy="no-referrer" data-alts="">` : imgTag(it, big);
  $('fullBg').innerHTML = big && !radio ? imgTag(it, it.thumb || big) : '';
};
const openFull = goFullscreen => {
  if (!fullOpen) {
    fullOpen = true;
    kickWave();
    fullEl.hidden = false;
    body.classList.add('full-open');
    paintFull(); paintSeek();
    viz.start();
    requestAnimationFrame(() => fullEl.classList.add('in'));
    $('closeFull').focus({ preventScroll: true });
  }
  if (goFullscreen && document.fullscreenEnabled && !document.fullscreenElement) fullEl.requestFullscreen().catch(() => {});
};
const closeFull = () => {
  if (!fullOpen) return;
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  fullOpen = false;
  kickWave();
  fullEl.classList.remove('in');
  body.classList.remove('full-open');
  viz.stop();
  setTimeout(() => { if (!fullOpen) fullEl.hidden = true; }, 300);
  wakeBeat();
  $('openFull').focus({ preventScroll: true });
};
const toggleFullscreen = () => {
  if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  else if (document.fullscreenEnabled) fullEl.requestFullscreen().catch(() => {});
};
const setViz = id => {
  vizStyle = viz.style = id;
  $('vizStyles').querySelectorAll('button').forEach(b => b.setAttribute('aria-checked', String(b.dataset.viz === id)));
  save();
};
$('vizStyles').innerHTML = VIZ_STYLES.map(([id, name]) => `<button role="radio" data-viz="${id}" aria-checked="${id === vizStyle}">${name}</button>`).join('');
$('vizStyles').addEventListener('click', e => { const b = e.target.closest('[data-viz]'); if (b) setViz(b.dataset.viz); });
$('openFull').addEventListener('click', () => openFull(true));
$('npArt').addEventListener('click', () => openFull(false));
$('closeFull').addEventListener('click', closeFull);
$('fsBtn').addEventListener('click', toggleFullscreen);
$('fsBtn').hidden = !document.fullscreenEnabled;
document.addEventListener('fullscreenchange', () => { fullEl.classList.toggle('fs', document.fullscreenElement === fullEl); });
addEventListener('resize', () => { if (fullOpen) viz.resize(); });

// The time of day moves on; the photo's grade and (if the clock is choosing) the place follow.
setInterval(() => {
  const w = when();
  if (manual && Date.now() - manualAt > 4 * 3600e3) manual = false;
  if (w !== now) { now = w; paintScene(); refreshRadio(); if (!(cur && cur.kind === 'mix' && isPlaying())) refreshMusic(); }
  if (!manual && pickPlace() !== place && !(cur && isPlaying())) choosePlace(pickPlace(), false);
}, 60e3);

// ---------------------------------------------------------------- go

pods = createPodcasts({
  $, esc, fmt, toast, IC, artColor, country: COUNTRY, countryName: COUNTRY_NAME, navBtns, markRows,
  current: () => (cur ? item() : null), isPlaying,
  play: (list, i) => { const it = list[i]; if (!it) return; if (cur && item()?.uid === it.uid) { toggle(); return; } lists.pod = list; load('pod', i); },
  // Back on the music page: the shelf was hidden, so it measures itself again.
  onMusic: () => requestAnimationFrame(() => { measureFlow(); layoutFlow(); }),
});
pods.route();
paintScene();
showNow(null);
renderLikes();
paintSeek();
refreshMusic();
refreshRadio();
// Warm the other places' photos once the page is settled and idle, so switching is instant without slowing the first load.
const warmPhotos = () => ORDER.filter(id => id !== place).forEach(id => { const i = new Image(); i.fetchPriority = 'low'; i.decoding = 'async'; i.src = PHOTO(id); });
setTimeout(() => (window.requestIdleCallback ? requestIdleCallback(warmPhotos, { timeout: 6000 }) : warmPhotos()), 5000);
