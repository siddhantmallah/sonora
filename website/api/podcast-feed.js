/* Radioly web player: a podcast's RSS feed, fetched on the server and returned as JSON.
 * © 2026 Radioly. All rights reserved.
 *
 * Browsers can't read most podcast feeds from another site (they don't send CORS headers), so the
 * web player asks this function instead: GET /api/podcast-feed?url=<feed>. It returns the show and
 * its episodes as compact JSON, never the raw page, so it's no use as a general-purpose proxy.
 *
 * Safety: only http and https on the usual ports, no user:pass@ URLs, no localhost, private,
 * link-local or other special addresses. Every DNS answer is checked at connect time (so a name
 * can't switch to an internal address between the check and the request), every redirect hop is
 * checked again (at most 5), the whole fetch has an 8 second deadline and the body is capped at
 * 5 MB. A feed bigger than that is cut at its last whole episode rather than refused.
 */

'use strict';

const http = require('http');
const https = require('https');
const dns = require('dns');
const net = require('net');
const zlib = require('zlib');

const MAX_BYTES = 5 * 1024 * 1024;
const DEADLINE_MS = 8000;
const MAX_REDIRECTS = 5;
const MAX_EPISODES = 300;
const PORTS = new Set(['', '80', '443', '8080', '8443']);
const UA = 'RadiolyPodcasts/1.0 (+https://radioly.in/listen/)';

// ---------------------------------------------------------------- addresses

const v4num = ip => ip.split('.').reduce((n, p) => n * 256 + (+p), 0);
const V4_BLOCKED = [
  ['0.0.0.0', 8], ['10.0.0.0', 8], ['100.64.0.0', 10], ['127.0.0.0', 8], ['169.254.0.0', 16],
  ['172.16.0.0', 12], ['192.0.0.0', 24], ['192.0.2.0', 24], ['192.88.99.0', 24], ['192.168.0.0', 16],
  ['198.18.0.0', 15], ['198.51.100.0', 24], ['203.0.113.0', 24], ['224.0.0.0', 4], ['240.0.0.0', 4],
].map(([a, bits]) => [v4num(a), bits]);
const blockedV4 = ip => {
  const n = v4num(ip);
  return V4_BLOCKED.some(([base, bits]) => Math.floor(n / 2 ** (32 - bits)) === Math.floor(base / 2 ** (32 - bits)));
};

/** An IPv6 address as eight 16-bit numbers, or null. */
const v6parts = ip => {
  let s = ip.toLowerCase().replace(/^\[|\]$/g, '').split('%')[0];
  // A trailing dotted IPv4 (::ffff:10.0.0.1) becomes its two hex groups.
  const m = s.match(/^(.*:)(\d+\.\d+\.\d+\.\d+)$/);
  if (m) {
    if (!net.isIPv4(m[2])) return null;
    const n = v4num(m[2]);
    s = m[1] + Math.floor(n / 65536).toString(16) + ':' + (n % 65536).toString(16);
  }
  const dbl = s.split('::');
  if (dbl.length > 2) return null;
  const head = dbl[0] ? dbl[0].split(':') : [];
  const back = dbl.length === 2 && dbl[1] ? dbl[1].split(':') : [];
  const fill = 8 - head.length - back.length;
  if (dbl.length === 2 ? fill < 1 : fill !== 0) return null;
  const all = [...head, ...Array(dbl.length === 2 ? fill : 0).fill('0'), ...back];
  return all.every(h => /^[0-9a-f]{1,4}$/.test(h)) ? all.map(h => parseInt(h, 16)) : null;
};
const blockedV6 = ip => {
  const p = v6parts(ip);
  if (!p) return true;
  const v4of = (hi, lo) => `${hi >> 8}.${hi & 255}.${lo >> 8}.${lo & 255}`;
  if (p.every(x => x === 0)) return true;                                        // ::
  if (p.slice(0, 7).every(x => x === 0) && p[7] === 1) return true;              // ::1
  if (p.slice(0, 5).every(x => x === 0) && (p[5] === 0xffff || p[5] === 0)) return blockedV4(v4of(p[6], p[7])); // mapped / compatible
  if (p[0] === 0x64 && p[1] === 0xff9b) return blockedV4(v4of(p[6], p[7]));      // NAT64
  if (p[0] === 0x2002) return blockedV4(v4of(p[1], p[2]));                         // 6to4
  if ((p[0] & 0xfe00) === 0xfc00) return true;                                     // unique local
  if ((p[0] & 0xffc0) === 0xfe80) return true;                                     // link-local
  if ((p[0] & 0xffc0) === 0xfec0) return true;                                     // site-local (old)
  if ((p[0] & 0xff00) === 0xff00) return true;                                     // multicast
  if (p[0] === 0x2001 && p[1] === 0x0db8) return true;                             // documentation
  if (p[0] === 0x0100 && p[1] === 0 && p[2] === 0 && p[3] === 0) return true;       // discard
  if (p[0] === 0x2001 && p[1] < 0x0200) return true;                               // Teredo, benchmarking, ORCHID etc.
  return false;
};
const blockedIP = ip => net.isIPv4(ip) ? blockedV4(ip) : net.isIPv6(ip) ? blockedV6(ip) : true;

/** dns.lookup, refusing any answer that points somewhere private. Used by the HTTP agent at connect time. */
const safeLookup = (hostname, options, cb) => {
  if (typeof options === 'function') { cb = options; options = {}; }
  const opts = typeof options === 'number' ? { family: options } : { ...(options || {}) };
  dns.lookup(hostname, { ...opts, all: true }, (err, addrs) => {
    if (err) return cb(err);
    if (!addrs.length) return cb(Object.assign(new Error('no address'), { code: 'ENOTFOUND' }));
    const bad = addrs.find(a => blockedIP(a.address));
    if (bad) return cb(Object.assign(new Error('blocked address'), { code: 'EBLOCKED' }));
    if (opts.all) return cb(null, addrs);
    cb(null, addrs[0].address, addrs[0].family);
  });
};

/** The URL, if it's one this function may fetch; otherwise throws with a reason. */
const checkUrl = raw => {
  let u;
  try { u = new URL(String(raw || '').trim()); } catch { throw httpError(400, 'That isn’t a web address.'); }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') throw httpError(400, 'Only http and https feeds can be opened.');
  if (u.username || u.password) throw httpError(400, 'Feed links with a user name or password can’t be opened here.');
  if (!PORTS.has(u.port)) throw httpError(400, 'That feed uses a port this page doesn’t open.');
  const host = u.hostname.replace(/^\[|\]$/g, '').replace(/\.$/, '').toLowerCase();
  if (!host || host === 'localhost' || /\.(localhost|local|internal|home|lan|intranet|corp)$/.test(host) || !/[.:]/.test(host)) throw httpError(400, 'That address isn’t on the public internet.');
  if (net.isIP(host) && blockedIP(host)) throw httpError(400, 'That address isn’t on the public internet.');
  if (/^\d+$/.test(host) || /^0x/i.test(host)) throw httpError(400, 'That address isn’t on the public internet.');
  return u;
};

const httpError = (status, message) => Object.assign(new Error(message), { status });

// ---------------------------------------------------------------- fetching

const agents = {
  'http:': new http.Agent({ lookup: safeLookup, keepAlive: false }),
  'https:': new https.Agent({ lookup: safeLookup, keepAlive: false }),
};

/** One GET, no redirects followed. Resolves { status, headers, body (Buffer), truncated }. */
const getOnce = (u, deadline) => new Promise((resolve, reject) => {
  const left = deadline - Date.now();
  if (left <= 0) return reject(httpError(504, 'The feed took too long to answer.'));
  const mod = u.protocol === 'https:' ? https : http;
  const req = mod.request(u, {
    method: 'GET', agent: agents[u.protocol], timeout: left,
    headers: { 'User-Agent': UA, Accept: 'application/rss+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5', 'Accept-Encoding': 'gzip, deflate, br' },
  }, res => {
    const status = res.statusCode || 0;
    if (status >= 300 && status < 400) { res.resume(); return resolve({ status, headers: res.headers, body: Buffer.alloc(0) }); }
    let stream = res;
    const enc = String(res.headers['content-encoding'] || '').toLowerCase().trim();
    if (enc === 'gzip' || enc === 'x-gzip') stream = res.pipe(zlib.createGunzip());
    else if (enc === 'deflate') stream = res.pipe(zlib.createInflate());
    else if (enc === 'br') stream = res.pipe(zlib.createBrotliDecompress());
    const chunks = []; let size = 0, truncated = false, done = false;
    const finish = () => { if (done) return; done = true; clearTimeout(timer); resolve({ status, headers: res.headers, body: Buffer.concat(chunks), truncated }); };
    const timer = setTimeout(() => { truncated = true; finish(); req.destroy(); }, Math.max(1, deadline - Date.now()));
    stream.on('data', c => {
      if (done) return;
      const room = MAX_BYTES - size;
      if (c.length >= room) { chunks.push(c.subarray(0, room)); size = MAX_BYTES; truncated = true; finish(); req.destroy(); return; }
      chunks.push(c); size += c.length;
    });
    stream.on('end', finish);
    stream.on('error', e => { if (size > 0) { truncated = true; finish(); } else if (!done) { done = true; clearTimeout(timer); reject(httpError(502, 'The feed couldn’t be read.')); } });
  });
  req.on('timeout', () => req.destroy(httpError(504, 'The feed took too long to answer.')));
  req.on('error', e => reject(e.status ? e : e.code === 'EBLOCKED' ? httpError(400, 'That address isn’t on the public internet.') : e.code === 'ENOTFOUND' ? httpError(502, 'That feed’s site couldn’t be found.') : httpError(502, 'The feed’s site didn’t answer.')));
  req.end();
});

/** GET with redirects, each hop checked again. */
const fetchFeed = async raw => {
  const deadline = Date.now() + DEADLINE_MS;
  let u = checkUrl(raw);
  for (let hop = 0; ; hop++) {
    const r = await getOnce(u, deadline);
    if (r.status >= 300 && r.status < 400 && r.headers.location) {
      if (hop >= MAX_REDIRECTS) throw httpError(502, 'The feed redirected too many times.');
      let next; try { next = new URL(r.headers.location, u); } catch { throw httpError(502, 'The feed redirected somewhere invalid.'); }
      u = checkUrl(next.href);
      continue;
    }
    if (r.status === 404 || r.status === 410) throw httpError(404, 'There’s no feed at that address any more.');
    if (r.status === 401 || r.status === 403) throw httpError(403, 'That feed is private or blocks this page.');
    if (r.status < 200 || r.status >= 300) throw httpError(502, `The feed’s site answered with an error (${r.status}).`);
    return { ...r, finalUrl: u.href };
  }
};

// ---------------------------------------------------------------- parsing
/* A small RSS reader that only takes what the player shows. Regular expressions are enough for RSS,
 * which is flat, and they cope with a feed cut short, where an XML parser would give up. */

const NAMED = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', hellip: '…', mdash: '—', ndash: '–', rsquo: '’', lsquo: '‘', ldquo: '“', rdquo: '”', copy: '©', reg: '®', trade: '™', bull: '•', middot: '·', eacute: 'é', egrave: 'è', aacute: 'á', agrave: 'à', iacute: 'í', oacute: 'ó', uacute: 'ú', ntilde: 'ñ', uuml: 'ü', ouml: 'ö', auml: 'ä', ccedil: 'ç', laquo: '«', raquo: '»', deg: '°', euro: '€', pound: '£' };
const decode = s => String(s || '').replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, (m, e) => {
  if (e[0] === '#') {
    const n = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
    try { return n > 0 && n < 0x110000 ? String.fromCodePoint(n) : ''; } catch { return ''; }
  }
  const v = NAMED[e.toLowerCase()];
  return v === undefined ? m : v;
});
/** The text of an element's content: CDATA kept as is, anything else entity-decoded. */
const textOf = raw => {
  if (raw == null) return '';
  let out = '';
  const re = /<!\[CDATA\[([\s\S]*?)(?:\]\]>|$)/g;
  let last = 0, m;
  while ((m = re.exec(raw))) { out += decode(raw.slice(last, m.index)) + m[1]; last = re.lastIndex; }
  return (out + decode(raw.slice(last))).trim();
};
/** HTML to plain text, for descriptions. */
const plain = (html, max) => {
  let s = String(html || '')
    .replace(/<(script|style)[\s\S]*?<\/\1>/gi, ' ')
    .replace(/<br\s*\/?>/gi, '\n').replace(/<\/(p|div|li|h\d)>/gi, '\n')
    .replace(/<[^>]+>/g, ' ');
  s = decode(s).replace(/[ \t\u00a0]+/g, ' ').replace(/ *\n */g, '\n').replace(/\n{3,}/g, '\n\n').trim();
  if (max && s.length > max) s = s.slice(0, max).replace(/\s+\S*$/, '') + '…';
  return s;
};
const esc = s => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
/** The first element with this name (namespace prefix included), or ''. Ignores self-closing ones. */
const tag = (xml, name) => {
  const m = xml.match(new RegExp(`<${esc(name)}(?:\\s[^>]*)?(?<!/)>([\\s\\S]*?)</${esc(name)}\\s*>`, 'i'));
  return m ? textOf(m[1]) : '';
};
/** An attribute of the first element with this name, self-closing or not. */
const attr = (xml, name, at) => {
  const re = new RegExp(`<${esc(name)}\\s[^>]*?\\b${esc(at)}\\s*=\\s*("([^"]*)"|'([^']*)')`, 'i');
  const m = xml.match(re);
  return m ? decode(m[2] ?? m[3] ?? '').trim() : '';
};
const seconds = d => {
  d = String(d || '').trim();
  if (!d) return 0;
  if (/^\d+(\.\d+)?$/.test(d)) return Math.round(+d);
  const p = d.split(':').map(Number);
  if (p.some(n => !isFinite(n))) return 0;
  return Math.round(p.reduce((t, n) => t * 60 + n, 0));
};
const httpUrl = s => { try { const u = new URL(s); return u.protocol === 'https:' || u.protocol === 'http:' ? u.href : ''; } catch { return ''; } };

const parseFeed = (xml, truncated = false) => {
  // A feed cut short ends at its last whole episode.
  if (truncated) { const end = xml.lastIndexOf('</item>'); if (end > 0) xml = xml.slice(0, end + 7); }
  xml = xml.replace(/<!--[\s\S]*?-->/g, '');
  if (!/<rss[\s>]|<channel[\s>]/i.test(xml)) {
    if (/<feed[\s>]/i.test(xml)) throw httpError(422, 'That’s an Atom feed, not a podcast feed.');
    throw httpError(422, 'That link isn’t a podcast feed.');
  }
  const first = xml.search(/<item[\s>]/i);
  const head = first > 0 ? xml.slice(0, first) : xml;
  const imgBlock = (head.match(/<image(?:\s[^>]*)?>([\s\S]*?)<\/image>/i) || [])[1] || '';
  const show = {
    title: plain(tag(head, 'title'), 200),
    author: plain(tag(head, 'itunes:author') || tag(head, 'managingEditor') || tag(head, 'dc:creator') || tag(head, 'itunes:name'), 160),
    description: plain(tag(head, 'description') || tag(head, 'itunes:summary') || tag(head, 'itunes:subtitle'), 1600),
    image: httpUrl(attr(head, 'itunes:image', 'href') || tag(imgBlock, 'url')),
    link: httpUrl(tag(head.replace(/<image[\s\S]*?<\/image>/i, ''), 'link')),
    category: attr(head, 'itunes:category', 'text'),
    explicit: /^(yes|true|explicit)$/i.test(tag(head, 'itunes:explicit')),
  };
  const episodes = [];
  const items = xml.match(/<item[\s>][\s\S]*?<\/item>/gi) || [];
  for (const it of items) {
    const url = httpUrl(attr(it, 'enclosure', 'url'));
    if (!url) continue;
    const type = attr(it, 'enclosure', 'type');
    if (type && /^video\//i.test(type)) continue;
    const date = Date.parse(tag(it, 'pubDate') || tag(it, 'dc:date')) || 0;
    const title = plain(tag(it, 'title') || tag(it, 'itunes:title'), 300) || 'Untitled episode';
    const desc = tag(it, 'description') || tag(it, 'itunes:summary') || tag(it, 'content:encoded') || tag(it, 'itunes:subtitle');
    episodes.push({
      guid: (tag(it, 'guid') || url).slice(0, 300),
      title, url, type: type || '',
      date, dur: seconds(tag(it, 'itunes:duration')),
      desc: plain(desc, 420),
      image: httpUrl(attr(it, 'itunes:image', 'href')),
      season: parseInt(tag(it, 'itunes:season'), 10) || 0,
      episode: parseInt(tag(it, 'itunes:episode'), 10) || 0,
      kind: (tag(it, 'itunes:episodeType') || '').toLowerCase(),
    });
    if (episodes.length >= MAX_EPISODES) break;
  }
  // Newest first, whatever order the feed uses.
  if (episodes.some(e => e.date)) episodes.sort((a, b) => b.date - a.date);
  return { ...show, episodes, truncated: truncated || items.length > episodes.length && episodes.length >= MAX_EPISODES };
};

/** The body as text, in the encoding the feed declares. */
const toText = (buf, headers) => {
  const head = buf.subarray(0, 200).toString('latin1');
  const cs = ((headers['content-type'] || '').match(/charset=["']?([\w-]+)/i) || head.match(/encoding=["']([\w-]+)["']/i) || [])[1] || 'utf-8';
  try { return new TextDecoder(/^(utf-?8|us-ascii|ascii)$/i.test(cs) ? 'utf-8' : cs.toLowerCase()).decode(buf).replace(/^\uFEFF/, ''); } catch { return buf.toString('utf8').replace(/^\uFEFF/, ''); }
};

// ---------------------------------------------------------------- the handler

const send = (res, status, data, cache) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', cache);
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.end(JSON.stringify(data));
};

async function handler(req, res) {
  if (req.method !== 'GET' && req.method !== 'HEAD') { res.setHeader('Allow', 'GET'); return send(res, 405, { error: 'Use GET.' }, 'no-store'); }
  const q = new URL(req.url || '/', 'http://x').searchParams;
  const raw = q.get('url');
  if (!raw) return send(res, 400, { error: 'Give the feed as ?url=' }, 'no-store');
  if (raw.length > 2048) return send(res, 400, { error: 'That link is too long.' }, 'no-store');
  try {
    const r = await fetchFeed(raw);
    const feed = parseFeed(toText(r.body, r.headers), r.truncated);
    if (!feed.title && !feed.episodes.length) throw httpError(422, 'That link isn’t a podcast feed.');
    return send(res, 200, { feed: r.finalUrl, ...feed }, 'public, max-age=300, s-maxage=900, stale-while-revalidate=86400');
  } catch (e) {
    const status = e.status || 502;
    return send(res, status, { error: e.status ? e.message : 'The feed couldn’t be loaded.' }, status >= 500 ? 'public, s-maxage=60' : 'public, s-maxage=300');
  }
}

module.exports = handler;
module.exports._test = { checkUrl, blockedIP, parseFeed, plain, seconds, fetchFeed, toText };
