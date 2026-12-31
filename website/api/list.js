/* Radioly: playlists several people add to.
 * © 2026 Radioly. All rights reserved.
 *
 * POST { op: "make", name, by, songs: [song…] }     → { code }         up to 300 songs at once
 * POST { op: "add", code, by, songs: [song…] }      → the list
 * POST { op: "remove", code, k }                    → the list         k: the song's key in it
 * POST { op: "rename", code, name }                 → the list
 * GET  ?code=…                                       → { code, name, songs: [{ k, t, a, id, art, dur, by, at }] }
 * GET  ?code=…&page=1                                the page a shared link opens
 *
 * The code is the invitation: whoever has it can see and change the list. A list nobody opens for a year goes.
 */

'use strict';

const { run, send, str, code, hash, song, limited, handler, page, rows } = require('./_store');

const YEAR = 31_536_000;
const MOST = 500;
const asCode = v => { const c = str(v, 20).toUpperCase(); return /^[A-Z2-9]{12}$/.test(c) ? c : ''; };
// The same song twice is one entry: by its id, or by its name when it has none.
const keyOf = s => hash(s.id || `${s.t}|${s.a}`.toLowerCase()).slice(0, 16);

const read = async c => {
  const name = await run('GET', 'list:' + c);
  if (name === null) return null;
  const flat = await run('HGETALL', 'list:' + c + ':songs') || [];
  const songs = [];
  for (let i = 0; i < flat.length; i += 2) songs.push({ k: flat[i], ...JSON.parse(flat[i + 1]) });
  songs.sort((x, y) => x.at - y.at);
  return { code: c, name, songs };
};
const keep = async c => { await run('EXPIRE', 'list:' + c, YEAR); await run('EXPIRE', 'list:' + c + ':songs', YEAR); };

const add = async (c, list, by) => {
  const room = MOST - Number(await run('HLEN', 'list:' + c + ':songs'));
  const songs = (Array.isArray(list) ? list.slice(0, 300) : []).map(song).filter(Boolean).slice(0, Math.max(0, room));
  if (!songs.length) return false;
  const at = Date.now();
  await run('HSET', 'list:' + c + ':songs', ...songs.flatMap((s, i) => [keyOf(s), JSON.stringify({ ...s, by: str(by, 30), at: at + i })]));
  return true;
};

module.exports = handler(async (req, res, q, b) => {
  if (!b) {
    const c = asCode(q.get('code'));
    const l = c && await read(c);
    if (q.get('page')) {
      return l ? page(res, 200, { title: l.name, line: `A playlist made together · ${l.songs.length} ${l.songs.length === 1 ? 'song' : 'songs'}`, open: `radioly://list/${c}`, body: rows(l.songs.slice(0, 100)) })
        : page(res, 404, { title: 'No such playlist', line: 'The link may be mistyped, or the playlist is gone.' });
    }
    if (!l) return send(res, 404, { error: 'No such playlist' });
    await keep(c);
    return send(res, 200, l);
  }
  if (b.op === 'make') {
    if (await limited(req, 'list', 20)) return send(res, 429, { error: 'Too many playlists for now; try again later' });
    const c = code(12);
    await run('SET', 'list:' + c, str(b.name, 80) || 'Our playlist', 'EX', YEAR);
    await add(c, b.songs, b.by);
    await keep(c);
    return send(res, 200, { code: c });
  }
  const c = asCode(b.code);
  if (!c || await run('GET', 'list:' + c) === null) return send(res, 404, { error: 'No such playlist' });
  if (await limited(req, 'edit', 600)) return send(res, 429, { error: 'Too many changes for now; try again later' });
  if (b.op === 'add') { if (!await add(c, b.songs, b.by)) return send(res, 409, { error: `A shared playlist holds ${MOST} songs` }); }
  else if (b.op === 'remove') await run('HDEL', 'list:' + c + ':songs', str(b.k, 16));
  else if (b.op === 'rename' && str(b.name, 80)) await run('SET', 'list:' + c, str(b.name, 80), 'EX', YEAR);
  else return send(res, 400, { error: 'Bad request' });
  await keep(c);
  return send(res, 200, await read(c));
});
