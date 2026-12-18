/* Radioly web player: Apple's podcast directory, for browsers that can't reach it directly.
 * © 2026 Radioly. All rights reserved.
 *
 * GET /api/podcast-dir?kind=chart&cc=in[&genre=1303]   top podcasts (Apple's charts)
 * GET /api/podcast-dir?kind=search&term=history&cc=in   search shows by name
 * GET /api/podcast-dir?kind=lookup&id=1200361736         one show, with its RSS feed address
 *
 * Apple's chart feed sends no CORS headers, so the web player can't read it from the page. This
 * function only ever builds Apple addresses itself from these few parameters (it takes no URL), and
 * passes Apple's JSON back unchanged.
 */

'use strict';

const send = (res, status, body, cache) => {
  res.statusCode = status;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', cache);
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.end(typeof body === 'string' ? body : JSON.stringify(body));
};

const target = q => {
  const cc = /^[a-z]{2}$/i.test(q.get('cc') || '') ? q.get('cc').toLowerCase() : 'us';
  const kind = q.get('kind');
  if (kind === 'chart') {
    const genre = q.get('genre');
    if (genre) {
      if (!/^\d{4,5}$/.test(genre)) return null;
      // Charts for one category only exist in the older iTunes feed.
      return { url: `https://itunes.apple.com/${cc}/rss/toppodcasts/limit=50/genre=${genre}/json`, cache: 3600 };
    }
    return { url: `https://rss.applemarketingtools.com/api/v2/${cc}/podcasts/top/50/podcasts.json`, cache: 3600 };
  }
  if (kind === 'search') {
    const term = (q.get('term') || '').trim().slice(0, 120);
    if (!term) return null;
    return { url: `https://itunes.apple.com/search?media=podcast&entity=podcast&limit=30&country=${cc}&term=${encodeURIComponent(term)}`, cache: 3600 };
  }
  if (kind === 'lookup') {
    const ids = (q.get('id') || '').split(',').filter(x => /^\d{1,12}$/.test(x)).slice(0, 50);
    if (!ids.length) return null;
    return { url: `https://itunes.apple.com/lookup?entity=podcast&country=${cc}&id=${ids.join(',')}`, cache: 86400 };
  }
  return null;
};

async function handler(req, res) {
  if (req.method !== 'GET' && req.method !== 'HEAD') { res.setHeader('Allow', 'GET'); return send(res, 405, { error: 'Use GET.' }, 'no-store'); }
  const t = target(new URL(req.url || '/', 'http://x').searchParams);
  if (!t) return send(res, 400, { error: 'Ask for kind=chart, search or lookup.' }, 'no-store');
  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), 8000);
  try {
    const r = await fetch(t.url, { signal: ctl.signal, headers: { Accept: 'application/json', 'User-Agent': 'RadiolyPodcasts/1.0 (+https://radioly.in/listen/)' } });
    const text = await r.text();
    if (!r.ok) return send(res, 502, { error: `Apple answered ${r.status}.` }, 'public, s-maxage=60');
    if (text.length > 3 * 1024 * 1024) return send(res, 502, { error: 'Apple’s answer was too big.' }, 'public, s-maxage=60');
    JSON.parse(text); // only JSON goes back
    return send(res, 200, text.trim(), `public, max-age=600, s-maxage=${t.cache}, stale-while-revalidate=86400`);
  } catch (e) {
    return send(res, e.name === 'AbortError' ? 504 : 502, { error: 'Apple’s podcast directory couldn’t be reached.' }, 'public, s-maxage=60');
  } finally { clearTimeout(timer); }
}

module.exports = handler;
module.exports._test = { target };
