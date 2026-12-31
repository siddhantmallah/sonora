/* Radioly: the small store behind listening together, shared playlists and profiles, and what those functions share.
 * © 2026 Radioly. All rights reserved.
 *
 * A Redis database over HTTP (Upstash, added to the project in Vercel's Storage tab), read from the environment:
 * KV_REST_API_URL + KV_REST_API_TOKEN, or UPSTASH_REDIS_REST_URL + UPSTASH_REDIS_REST_TOKEN. For trying things on
 * your own computer, RADIOLY_STORE=memory keeps everything in this process.
 */

'use strict';

const crypto = require('crypto');

const URL_ = process.env.KV_REST_API_URL || process.env.UPSTASH_REDIS_REST_URL || '';
const TOKEN = process.env.KV_REST_API_TOKEN || process.env.UPSTASH_REDIS_REST_TOKEN || '';
const MEMORY = process.env.RADIOLY_STORE === 'memory' && !process.env.VERCEL;

const mem = new Map(); // key → { v, until }
const memory = ([cmd, key, ...a]) => {
  const now = Date.now();
  const e = mem.get(key);
  if (e && e.until && e.until < now) mem.delete(key);
  const cur = mem.get(key);
  switch (cmd) {
    case 'GET': return cur ? cur.v : null;
    case 'SET': {
      if (a.includes('NX') && cur) return null;
      const ex = a.indexOf('EX');
      mem.set(key, { v: a[0], until: ex > 0 ? now + a[ex + 1] * 1000 : 0 });
      return 'OK';
    }
    case 'DEL': return mem.delete(key) ? 1 : 0;
    case 'EXPIRE': if (cur) cur.until = now + a[0] * 1000; return cur ? 1 : 0;
    case 'INCR': { const v = Number(cur ? cur.v : 0) + 1; mem.set(key, { v, until: cur ? cur.until : 0 }); return v; }
    case 'HSET': { const h = cur ? cur.v : new Map(); for (let i = 0; i < a.length; i += 2) h.set(a[i], a[i + 1]); mem.set(key, { v: h, until: cur ? cur.until : 0 }); return 1; }
    case 'HDEL': return cur && cur.v.delete(a[0]) ? 1 : 0;
    case 'HLEN': return cur ? cur.v.size : 0;
    case 'HGETALL': return cur ? [...cur.v].flat() : [];
    default: throw new Error('unknown command ' + cmd);
  }
};

const ready = Boolean((URL_ && TOKEN) || MEMORY);

/** Runs one Redis command. */
const run = async (...command) => {
  if (MEMORY) return memory(command);
  const r = await fetch(URL_, {
    method: 'POST',
    headers: { Authorization: `Bearer ${TOKEN}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(command.map(String)),
    signal: AbortSignal.timeout(6000),
  });
  const j = await r.json().catch(() => ({}));
  if (!r.ok || j.error) throw new Error('store: ' + (j.error || r.status));
  return j.result;
};

const send = (res, status, body) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.end(JSON.stringify(body));
};

const str = (v, n) => (typeof v === 'string' ? v.replace(/[\u0000-\u001f\u007f]/g, ' ').trim().slice(0, n) : '');
const int = (v, max) => (Number.isFinite(v) ? Math.min(max, Math.max(0, Math.round(v))) : 0);

/** Codes people read out or type: no letters that look like others. */
const code = n => Array.from(crypto.randomBytes(n), b => 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'[b % 32]).join('');
const secret = () => crypto.randomBytes(24).toString('base64url');
const hash = s => crypto.createHash('sha256').update(String(s)).digest('hex');
const same = (a, b) => typeof a === 'string' && typeof b === 'string' && a.length === b.length && crypto.timingSafeEqual(Buffer.from(a), Buffer.from(b));

/** Covers only from the places songs' covers come from, so a page here never loads a stranger's address. */
const HOSTS = /^https:\/\/([a-z0-9-]+\.)*(googleusercontent\.com|ggpht\.com|ytimg\.com|mzstatic\.com|sndcdn\.com)\//i;
const art = v => { const s = str(v, 400); return HOSTS.test(s) && !/["'<>\\\s]/.test(s) ? s : ''; };

/** A song as it's kept: its name, who it's by, an id the app can play, a cover and a length. */
const song = s => {
  const t = str(s && s.t, 200);
  if (!t) return null;
  const id = str(s.id, 200);
  return { t, a: str(s.a, 200), id: /^yt:[\w~-]{4,190}$/.test(id) ? id : '', art: art(s.art), dur: int(s.dur, 86_400_000) };
};

const ipOf = req => String(req.headers['x-forwarded-for'] || '').split(',')[0].trim() || 'unknown';
/** At most [most] of [what] an hour from one address, over every running copy. */
const limited = async (req, what, most) => {
  const key = `n:${what}:${hash(ipOf(req)).slice(0, 16)}:${Math.floor(Date.now() / 3_600_000)}`;
  const n = await run('INCR', key);
  if (n === 1) await run('EXPIRE', key, 3700);
  return n > most;
};

const readBody = (req, most = 32768) => new Promise((resolve, reject) => {
  if (req.body !== undefined) return resolve(typeof req.body === 'object' && !Buffer.isBuffer(req.body) ? req.body : JSON.parse(String(req.body)));
  let size = 0;
  const parts = [];
  req.on('data', c => {
    size += c.length;
    if (size > most) { reject(new Error('too big')); req.destroy(); } else parts.push(c);
  });
  req.on('end', () => { try { resolve(JSON.parse(Buffer.concat(parts).toString('utf8'))); } catch (e) { reject(e); } });
  req.on('error', reject);
});

/** The shape every function here has: answers "not set up" without a store, reads the body, and never leaks an error. */
const handler = fn => async (req, res) => {
  if (!ready) return send(res, 503, { error: 'This is not set up yet' });
  const q = new URL(req.url, 'https://radioly.in').searchParams;
  try {
    let body = null;
    if (req.method === 'POST') { try { body = await readBody(req); } catch { return send(res, 400, { error: 'Bad request' }); } if (!body || typeof body !== 'object') return send(res, 400, { error: 'Bad request' }); }
    else if (req.method !== 'GET') return send(res, 405, { error: 'GET or POST only' });
    return await fn(req, res, q, body);
  } catch (e) {
    console.error(e);
    return send(res, 502, { error: 'Something went wrong; try again' });
  }
};

const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);

/** A small page in the site's own style. [open] is the address that opens it in the app. */
const page = (res, status, { title, line = '', body = '', open = '' }) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Content-Security-Policy', "default-src 'none'; img-src 'self' https:; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src https://fonts.gstatic.com; base-uri 'none'; form-action 'none'");
  res.end(`<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)} · Radioly</title><meta name="robots" content="noindex"><meta name="theme-color" content="#08070d">
<meta property="og:title" content="${esc(title)}"><meta property="og:description" content="${esc(line)}"><meta property="og:image" content="https://radioly.in/assets/icon.png">
<link rel="icon" href="/assets/icon.svg" type="image/svg+xml">
<link href="https://fonts.googleapis.com/css2?family=Manrope:wght@400;600;700;800&family=Unbounded:wght@600;700&display=swap" rel="stylesheet">
<link rel="stylesheet" href="/styles.css">
<style>
.p{max-width:680px;margin:0 auto;padding:120px 20px 80px}.p h1{font-size:clamp(1.8rem,6vw,2.8rem);overflow-wrap:anywhere}.p .line{color:var(--muted);margin:10px 0 24px}
.p .acts{display:flex;flex-wrap:wrap;gap:12px;margin-bottom:40px}.p h2{font-size:1.25rem;margin:36px 0 12px}
.p ol{list-style:none;margin:0;padding:0}.p li{display:flex;align-items:center;gap:14px;padding:9px 0;border-bottom:1px solid var(--line)}
.p .c{width:52px;height:52px;border-radius:9px;object-fit:cover;background:var(--card);flex:none}.p li div{min-width:0}.p li b,.p li span{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.p li span{color:var(--muted);font-size:.92rem}.p .r .c{border-radius:50%}
</style></head><body>
<header class="nav"><div class="nav-inner"><a class="brand" href="/"><img src="/assets/icon.svg" alt=""><span>Radioly</span></a><div class="nav-cta"><a class="btn btn-volt btn-sm" href="/#download">Download</a></div></div></header>
<main class="p"><h1>${esc(title)}</h1><p class="line">${esc(line)}</p>${open ? `<div class="acts"><a class="btn btn-volt" href="${esc(open)}">Open in Radioly</a></div>` : ''}${body}</main></body></html>`);
};

const rows = (songs, cls = '') => `<ol class="${cls}">${songs.map(s => `<li>${s.art ? `<img class="c" src="${esc(s.art)}" alt="" loading="lazy" referrerpolicy="no-referrer">` : '<div class="c"></div>'}<div><b>${esc(s.t)}</b>${s.a ? `<span>${esc(s.a)}</span>` : ''}</div></li>`).join('')}</ol>`;

module.exports = { ready, run, send, str, int, code, secret, hash, same, art, song, limited, handler, page, rows, esc, ipOf };
