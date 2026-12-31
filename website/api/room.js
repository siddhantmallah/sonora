/* Radioly: listening together. One person hosts, and everyone with the code hears the same song at the same moment.
 * © 2026 Radioly. All rights reserved.
 *
 * POST { op: "open", host: "Sid", now }            → { code, key }    the key is the host's alone
 * POST { op: "set", code, key, now }               → { ok }           a new song, a pause, a seek; and every half minute
 * POST { op: "close", code, key }                  → { ok }
 * GET  ?code=ABC234                                 → { host, now, age }   age: how many ms ago the host said so
 * GET  ?code=ABC234&page=1                          the page a shared link opens
 *
 * now: { t, a, id, art, dur, pos, playing }. No audio passes through here, only which song and where in it. A room is
 * gone when it's closed, or 10 minutes after the host was last heard from.
 */

'use strict';

const { run, send, str, int, code, secret, hash, same, song, limited, handler, page } = require('./_store');

const LIVE = 600;
const now = n => { const s = song(n); return s && { ...s, pos: int(n.pos, 86_400_000), playing: n.playing === true }; };
const asCode = v => { const c = str(v, 12).toUpperCase(); return /^[A-Z2-9]{6}$/.test(c) ? c : ''; };

module.exports = handler(async (req, res, q, b) => {
  if (!b) {
    const c = asCode(q.get('code'));
    const raw = c && await run('GET', 'room:' + c);
    const r = raw && JSON.parse(raw);
    if (q.get('page')) {
      return r ? page(res, 200, { title: `Listen with ${r.host}`, line: `Room ${c}. Open it in Radioly, or type the code in the app under Listen together.`, open: `radioly://room/${c}` })
        : page(res, 404, { title: 'This room has closed', line: 'Ask for a new link.' });
    }
    return r ? send(res, 200, { host: r.host, now: r.now, age: Math.max(0, Date.now() - r.at) }) : send(res, 404, { error: 'That room has closed' });
  }
  const n = b.op === 'close' ? null : now(b.now);
  if (b.op !== 'close' && !n) return send(res, 400, { error: 'Bad request' });
  if (b.op === 'open') {
    if (await limited(req, 'room', 20)) return send(res, 429, { error: 'Too many rooms for now; try again later' });
    const key = secret();
    const room = JSON.stringify({ host: str(b.host, 30) || 'a friend', key: hash(key), now: n, at: Date.now() });
    for (let i = 0; i < 5; i++) {
      const c = code(6);
      if (await run('SET', 'room:' + c, room, 'NX', 'EX', LIVE)) return send(res, 200, { code: c, key });
    }
    return send(res, 503, { error: 'Try again in a moment' });
  }
  const c = asCode(b.code);
  const raw = c && await run('GET', 'room:' + c);
  if (!raw) return send(res, 404, { error: 'That room has closed' });
  const r = JSON.parse(raw);
  if (!same(r.key, hash(b.key))) return send(res, 403, { error: 'Only the host can do that' });
  if (b.op === 'close') { await run('DEL', 'room:' + c); return send(res, 200, { ok: true }); }
  if (b.op === 'set') { await run('SET', 'room:' + c, JSON.stringify({ ...r, now: n, at: Date.now() }), 'EX', LIVE); return send(res, 200, { ok: true }); }
  return send(res, 400, { error: 'Bad request' });
});
