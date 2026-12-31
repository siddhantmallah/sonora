/* Radioly: a public page of someone's music, at radioly.in/u/name. It exists only once they publish it.
 * © 2026 Radioly. All rights reserved.
 *
 * POST { op: "publish", handle, key?, name, songs: [song…], artists: [{ n, art }] }   → { handle, key }
 * POST { op: "remove", handle, key }                                                    → { ok }
 * GET  ?u=name                                                                           the page
 *
 * The first to publish a name gets its key, and only that key can change or remove the page. What's on it is exactly
 * what was sent: nothing is collected afterwards.
 */

'use strict';

const { run, send, str, art, secret, hash, same, song, limited, handler, page, rows } = require('./_store');

const YEAR = 31_536_000;
const TAKEN = new Set(['admin', 'radioly', 'support', 'help', 'official', 'about', 'privacy', 'terms']);
const asHandle = v => { const h = str(v, 30).toLowerCase(); return /^[a-z0-9_]{3,20}$/.test(h) && !TAKEN.has(h) ? h : ''; };

module.exports = handler(async (req, res, q, b) => {
  if (!b) {
    const h = asHandle(q.get('u'));
    const raw = h && await run('GET', 'user:' + h);
    if (!raw) return page(res, 404, { title: 'Nobody here', line: 'There is no profile with that name.' });
    const p = JSON.parse(raw);
    return page(res, 200, {
      title: p.name, line: `@${h} on Radioly`,
      body: (p.artists.length ? `<h2>Top artists</h2>${rows(p.artists.map(a => ({ t: a.n, art: a.art })), 'r')}` : '') + (p.songs.length ? `<h2>Top songs</h2>${rows(p.songs)}` : ''),
    });
  }
  const h = asHandle(b.handle);
  if (!h) return send(res, 400, { error: 'A name is 3 to 20 letters, numbers or _' });
  const raw = await run('GET', 'user:' + h);
  const old = raw && JSON.parse(raw);
  if (old && !same(old.key, hash(b.key))) return send(res, 409, { error: 'That name is taken' });
  if (b.op === 'remove') { if (old) await run('DEL', 'user:' + h); return send(res, 200, { ok: true }); }
  if (b.op !== 'publish') return send(res, 400, { error: 'Bad request' });
  if (await limited(req, 'user', 30)) return send(res, 429, { error: 'Too many changes for now; try again later' });
  const key = old ? b.key : secret();
  const p = JSON.stringify({
    key: hash(key), name: str(b.name, 40) || h,
    songs: (Array.isArray(b.songs) ? b.songs.slice(0, 10) : []).map(song).filter(Boolean),
    artists: (Array.isArray(b.artists) ? b.artists.slice(0, 10) : []).map(a => ({ n: str(a && a.n, 100), art: art(a && a.art) })).filter(a => a.n),
  });
  // Two people after the same new name at once: one gets it.
  const done = old ? await run('SET', 'user:' + h, p, 'EX', YEAR) : await run('SET', 'user:' + h, p, 'NX', 'EX', YEAR);
  return done ? send(res, 200, { handle: h, key }) : send(res, 409, { error: 'That name is taken' });
});
