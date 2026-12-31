/* Radioly: what song is this?
 * © 2026 Radioly. All rights reserved.
 *
 * POST /api/identify   an .m4a recording of a few seconds, at most 1 MB (Content-Type: audio/mp4)
 * → { "song": { "title", "artist", "album" } }, or { "song": null } when it isn't recognised
 *
 * Passed to AudD, which does the recognising, and not kept here. AUDD_TOKEN is in this project's environment.
 */

'use strict';

const send = (res, status, body) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.end(JSON.stringify(body));
};

const hits = new Map();
const limited = ip => {
  const now = Date.now();
  const h = (hits.get(ip) || []).filter(t => now - t < 10 * 60_000);
  h.push(now);
  if (hits.size > 5000) hits.clear();
  hits.set(ip, h);
  return h.length > 20;
};

const MOST = 1_048_576;
const readAudio = req => new Promise((resolve, reject) => {
  if (req.body !== undefined) return Buffer.isBuffer(req.body) && req.body.length <= MOST ? resolve(req.body) : reject(new Error('body'));
  let size = 0;
  const parts = [];
  req.on('data', c => { size += c.length; if (size > MOST) { reject(new Error('too big')); req.destroy(); } else parts.push(c); });
  req.on('end', () => resolve(Buffer.concat(parts)));
  req.on('error', reject);
});

module.exports = async (req, res) => {
  if (req.method !== 'POST') return send(res, 405, { error: 'POST only' });
  const token = process.env.AUDD_TOKEN;
  if (!token) return send(res, 503, { error: 'Song recognition is not set up yet' });
  if (limited(String(req.headers['x-forwarded-for'] || '').split(',')[0].trim() || 'unknown')) return send(res, 429, { error: 'Too many tries for now; wait a few minutes' });
  let audio;
  try { audio = await readAudio(req); } catch { return send(res, 400, { error: 'Bad request' }); }
  // An .m4a says so in its first bytes.
  if (audio.length < 2000 || audio.toString('latin1', 4, 8) !== 'ftyp') return send(res, 400, { error: 'Bad request' });
  try {
    const form = new FormData();
    form.set('api_token', token);
    form.set('file', new Blob([audio], { type: 'audio/mp4' }), 'clip.m4a');
    const r = await fetch('https://api.audd.io/', { method: 'POST', body: form, signal: AbortSignal.timeout(20_000) });
    const j = await r.json();
    if (j.status !== 'success') { console.error('audd', j.error && j.error.error_code, j.error && j.error.error_message); return send(res, 502, { error: 'Song recognition is having trouble' }); }
    const s = j.result;
    return send(res, 200, { song: s && s.title ? { title: String(s.title), artist: String(s.artist || ''), album: String(s.album || '') } : null });
  } catch (e) {
    console.error('identify', e);
    return send(res, 502, { error: 'Song recognition is having trouble' });
  }
};
