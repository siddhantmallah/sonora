/* Radioly: playlists made by a language model, for a mood, an occasion, or what comes next.
 * © 2026 Radioly. All rights reserved.
 *
 * POST /api/dj   (JSON, at most 8 KB)
 *   {
 *     "ask":    "haldi" | "road trip with college friends" | "",   what it's for (empty: "what comes next")
 *     "recent": [{ "t": "Kesariya", "a": "Arijit Singh" }, …],       up to 30 songs played lately, newest first
 *     "loved":  ["Arijit Singh", "The Weeknd", …],                   up to 20 artists played most
 *     "skipped":["…"],                                               up to 15 artists often skipped
 *     "langs":  ["Hindi", "English"],                                languages the songs should be in
 *     "when":   { "hour": 21, "day": "Friday", "weather": "rain" },  the moment
 *     "count":  25
 *   }
 * → { "title": "Haldi", "line": "Bright dholki songs…", "energy": 0.8, "songs": [{ "t": "…", "a": "…" }], "searches": ["…"] }
 *
 * The app (and the web player) then finds each song itself. Nothing is stored here: the request goes to the model
 * and the answer comes back. The API key lives in this project's environment (ANTHROPIC_API_KEY), never in the app.
 */

'use strict';

const sdk = require('@anthropic-ai/sdk');
const Anthropic = sdk.default || sdk;

const MODEL = process.env.RADIOLY_DJ_MODEL || 'claude-opus-5-5';
const client = new Anthropic();

const send = (res, status, body) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.end(JSON.stringify(body));
};

// A little per-address limit, per running instance: enough to stop a loop hammering it.
const hits = new Map();
const limited = ip => {
  const now = Date.now();
  const h = (hits.get(ip) || []).filter(t => now - t < 10 * 60_000);
  h.push(now);
  hits.set(ip, h);
  if (hits.size > 5000) hits.clear();
  return h.length > 20;
};

const str = (v, n) => (typeof v === 'string' ? v.replace(/[\u0000-\u001f]/g, ' ').trim().slice(0, n) : '');
const list = (v, n, f) => (Array.isArray(v) ? v.slice(0, n).map(f).filter(Boolean) : []);

const SYSTEM = `You are the DJ inside Radioly, a music player used mostly in India. You build playlists of real, \
well-known, findable songs: every song must exist, with its usual title and main artist spelled the way streaming \
services list them. Never invent songs.

How to build one:
- Read the occasion literally and culturally. Indian occasions have their own music: a haldi wants bright, playful \
wedding songs and dholki numbers; a sangeet wants big Bollywood dance numbers people choreograph to; a shaadi or \
baraat wants dhol, bhangra and the classic wedding anthems; a mehendi is softer and folksy; a bidaai is emotional. \
A birthday party wants songs everyone sings along to. A road trip wants songs with momentum and a few big singalongs.
- Shape it like a DJ: open in the mood, build, peak around two thirds of the way, and land. No two songs by the \
same artist back to back; at most three songs by any one artist.
- Lean on the listener: use their languages, favour artists and eras near what they love, avoid what they skip, and \
include a few songs they likely know alongside ones they probably haven't heard. Don't just repeat their recent songs.
- With no occasion given, continue from what they've been playing, adjusted for the hour, the day and the weather.

Write the title as two or three plain words (like "Haldi morning" or "Late drive"), and the line as one short \
sentence a friend would say about the playlist, no emojis, no hype words. "searches" are two or three short search \
phrases that would find more songs in the same spirit.`;

const SCHEMA = {
  type: 'object',
  properties: {
    title: { type: 'string' },
    line: { type: 'string' },
    energy: { type: 'number' },
    songs: {
      type: 'array',
      items: {
        type: 'object',
        properties: { t: { type: 'string' }, a: { type: 'string' } },
        required: ['t', 'a'],
        additionalProperties: false,
      },
    },
    searches: { type: 'array', items: { type: 'string' } },
  },
  required: ['title', 'line', 'energy', 'songs', 'searches'],
  additionalProperties: false,
};

const readBody = req => new Promise((resolve, reject) => {
  if (req.body !== undefined) return resolve(typeof req.body === 'string' ? req.body : JSON.stringify(req.body));
  let size = 0;
  const parts = [];
  req.on('data', c => {
    size += c.length;
    if (size > 8192) { reject(new Error('too big')); req.destroy(); } else parts.push(c);
  });
  req.on('end', () => resolve(Buffer.concat(parts).toString('utf8')));
  req.on('error', reject);
});

module.exports = async (req, res) => {
  if (req.method !== 'POST') return send(res, 405, { error: 'POST only' });
  if (!process.env.ANTHROPIC_API_KEY) return send(res, 503, { error: 'The DJ is not set up yet' });
  const ip = String(req.headers['x-forwarded-for'] || '').split(',')[0].trim() || 'unknown';
  if (limited(ip)) return send(res, 429, { error: 'Too many playlists for now; try again in a few minutes' });

  let q;
  try { q = JSON.parse(await readBody(req)); } catch { return send(res, 400, { error: 'Bad request' }); }
  if (!q || typeof q !== 'object') return send(res, 400, { error: 'Bad request' });

  const ask = str(q.ask, 200);
  const recent = list(q.recent, 30, s => (s && typeof s === 'object' && str(s.t, 100) ? `${str(s.t, 100)} — ${str(s.a, 80)}` : ''));
  const loved = list(q.loved, 20, a => str(a, 80));
  const skipped = list(q.skipped, 15, a => str(a, 80));
  const langs = list(q.langs, 6, l => (typeof l === 'string' && /^[A-Za-z][A-Za-z -]{1,19}$/.test(l) ? l : ''));
  const when = q.when && typeof q.when === 'object' ? q.when : {};
  const hour = Number.isInteger(when.hour) && when.hour >= 0 && when.hour < 24 ? when.hour : null;
  const count = Math.min(40, Math.max(10, Number.parseInt(q.count, 10) || 25));

  const lines = [
    ask ? `Occasion or mood: ${ask}` : 'No occasion given: carry on from what they have been playing.',
    `Number of songs: ${count}`,
    langs.length ? `Languages: ${langs.join(', ')}` : '',
    hour !== null ? `Time: ${hour}:00${str(when.day, 12) ? `, ${str(when.day, 12)}` : ''}` : '',
    str(when.weather, 40) ? `Weather: ${str(when.weather, 40)}` : '',
    loved.length ? `Artists they play most: ${loved.join('; ')}` : '',
    skipped.length ? `Artists they often skip: ${skipped.join('; ')}` : '',
    recent.length ? `Played lately, newest first:\n${recent.join('\n')}` : '',
  ].filter(Boolean);

  try {
    const msg = await client.beta.messages.create({
      model: MODEL,
      max_tokens: 8000,
      betas: ['server-side-fallback-2026-07-01'],
      fallbacks: 'default',
      output_config: { effort: 'low', format: { type: 'json_schema', schema: SCHEMA } },
      system: SYSTEM,
      messages: [{ role: 'user', content: lines.join('\n') }],
    });
    if (msg.stop_reason === 'refusal') return send(res, 422, { error: "The DJ couldn't make that one" });
    const text = msg.content.filter(b => b.type === 'text').map(b => b.text).join('');
    let out;
    try { out = JSON.parse(text); } catch { return send(res, 502, { error: 'The DJ lost the thread; try again' }); }
    const songs = list(out.songs, count, s => (s && str(s.t, 120) && str(s.a, 100) ? { t: str(s.t, 120), a: str(s.a, 100) } : null));
    if (!songs.length) return send(res, 502, { error: 'No songs came back; try again' });
    return send(res, 200, {
      title: str(out.title, 40) || 'Your mix',
      line: str(out.line, 160),
      energy: Math.min(1, Math.max(0, Number(out.energy) || 0.5)),
      songs,
      searches: list(out.searches, 3, s => str(s, 60)),
    });
  } catch (e) {
    if (e instanceof Anthropic.RateLimitError) return send(res, 429, { error: 'The DJ is busy; try again in a minute' });
    if (e instanceof Anthropic.BadRequestError) { console.error('dj bad request', e.message); return send(res, 500, { error: 'The DJ is having trouble' }); }
    if (e instanceof Anthropic.APIError) { console.error('dj api', e.status, e.message); return send(res, 502, { error: 'The DJ is having trouble' }); }
    console.error('dj', e);
    return send(res, 500, { error: 'The DJ is having trouble' });
  }
};
