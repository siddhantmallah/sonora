/* Radioly web player: podcasts. © 2026 Radioly. All rights reserved.
 *
 *   #podcasts            the podcasts view: your shows, new episodes, Apple's charts, search, add by RSS link
 *   #podcast/<id>        a show from Apple's directory
 *   #podcast/rss/<url>   a show from any RSS link
 *
 * The directory (charts, search, a show's feed address) is Apple's. Feeds are read through radioly.in's
 * /api/podcast-feed, since most podcast hosts don't let a page read them directly. Episodes stream
 * straight from the podcast's own host. Subscriptions, where you stopped and what you've finished stay
 * in this browser.
 */

const STORE = 'radioly.listen.pods';
const NEWS = 'radioly.listen.podnew';
const FEED_API = '/api/podcast-feed';
const DIR_API = '/api/podcast-dir';
const ITUNES = 'https://itunes.apple.com';

/* Category rows: Apple's podcast genre ids. */
const GENRES = [
  [1489, 'News'], [1303, 'Comedy'], [1488, 'True Crime'], [1321, 'Business'], [1324, 'Society & Culture'],
  [1512, 'Health & Fitness'], [1318, 'Technology'], [1487, 'History'], [1545, 'Sports'], [1304, 'Education'],
];

export function createPodcasts(P) {
  const { $, esc, fmt, toast, IC } = P;
  const cc = (P.country || 'IN').toLowerCase();
  const countryName = P.countryName || (cc === 'in' ? 'India' : '');
  const body = document.body;

  // ---------------------------------------------------------------- what's kept in this browser

  const load = () => { try { const s = JSON.parse(localStorage.getItem(STORE) || '{}'); return { subs: s.subs || [], pos: s.pos || {}, done: s.done || {} }; } catch { return { subs: [], pos: {}, done: {} }; } };
  const st = load();
  const persist = () => {
    // Positions and finished marks are trimmed to the most recent few hundred.
    const trim = (o, n) => { const k = Object.keys(o); if (k.length <= n) return o; return Object.fromEntries(Object.entries(o).sort((a, b) => (b[1].at || b[1]) - (a[1].at || a[1])).slice(0, n)); };
    st.pos = trim(st.pos, 400); st.done = trim(st.done, 2000);
    try { localStorage.setItem(STORE, JSON.stringify(st)); } catch {}
  };
  const fnv = s => { let h = 0x811c9dc5; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 0x01000193); } return (h >>> 0).toString(36); };
  const epUid = ep => `p:${fnv(`${ep.guid}\n${ep.title}`)}`;
  const isDone = uid => !!st.done[uid];
  const posOf = uid => st.pos[uid] || null;
  /** Where to pick an episode up, in seconds, or 0. */
  const resumeAt = uid => { const p = st.pos[uid]; return p && !st.done[uid] && p.t > 15 && (!p.d || p.t < p.d - 20) ? p.t : 0; };
  const savePos = (uid, t, d) => {
    if (!uid || !isFinite(t)) return;
    if (d && isFinite(d) && d - t < 30 && t > 60) { markDone(uid); return; }
    if (t < 5) return;
    st.pos[uid] = { t: Math.round(t), d: isFinite(d) ? Math.round(d) : 0, at: Date.now() };
    persist(); markEps();
  };
  const markDone = uid => { if (!uid) return; st.done[uid] = Date.now(); delete st.pos[uid]; persist(); markEps(); };
  const showKey = s => s.id ? `i${s.id}` : `f${s.feed}`;
  const isSub = s => st.subs.some(x => showKey(x) === showKey(s));

  // ---------------------------------------------------------------- Apple's directory

  const timeout = ms => { const c = new AbortController(); setTimeout(() => c.abort(), ms); return c.signal; };
  const getJSON = async (url, ms = 9000) => { const r = await fetch(url, { signal: timeout(ms) }); if (!r.ok) throw new Error(String(r.status)); return r.json(); };
  /** Apple straight from the page when it allows it, otherwise through radioly.in. */
  const apple = async (direct, viaUs) => { try { return await getJSON(direct); } catch { return getJSON(viaUs); } };
  const big = (u, n = 600) => (u || '').replace(/\/\d+x\d+(bb)?(-\d+)?\.(jpg|png|webp)$/i, `/${n}x${n}bb.jpg`);
  const fromSearch = r => ({ id: String(r.collectionId), feed: r.feedUrl || '', title: r.collectionName || r.trackName || '', author: r.artistName || '', art: big(r.artworkUrl600 || r.artworkUrl100), thumb: big(r.artworkUrl600 || r.artworkUrl100, 300), genre: r.primaryGenreName || '', count: r.trackCount || 0 });
  const fromLegacy = e => {
    const imgs = e['im:image'] || [], img = imgs[imgs.length - 1]?.label || '';
    return { id: e.id?.attributes?.['im:id'] || '', title: e['im:name']?.label || '', author: e['im:artist']?.label || '', art: big(img), thumb: big(img, 300), genre: e.category?.attributes?.label || '' };
  };
  const fromChart = r => ({ id: String(r.id), title: r.name || '', author: r.artistName || '', art: big(r.artworkUrl100), thumb: big(r.artworkUrl100, 300), genre: r.genres?.[0]?.name || '' });

  const memo = new Map();
  const once = (key, make, ttl = 30 * 60e3) => {
    const hit = memo.get(key);
    if (hit && Date.now() - hit.at < ttl) return hit.p;
    const p = make().catch(e => { memo.delete(key); throw e; });
    memo.set(key, { at: Date.now(), p });
    return p;
  };
  /** Top shows, overall or in one category. The older iTunes feed answers pages directly; Apple's newer one only through us. */
  const chart = (genre = 0, where = cc) => once(`c:${where}:${genre}`, async () => {
    const legacy = `${ITUNES}/${where}/rss/toppodcasts/limit=50${genre ? `/genre=${genre}` : ''}/json`;
    let list = [];
    try { list = ((await getJSON(legacy)).feed?.entry || []).map(fromLegacy); }
    catch {
      const j = await getJSON(`${DIR_API}?kind=chart&cc=${where}${genre ? `&genre=${genre}` : ''}`);
      list = j.feed?.results ? j.feed.results.map(fromChart) : (j.feed?.entry || []).map(fromLegacy);
    }
    list = list.filter(s => s.id && s.title);
    if (!list.length && where !== 'us') return chart(genre, 'us');
    return list;
  });
  const search = term => once(`s:${term.toLowerCase()}`, async () => {
    const q = encodeURIComponent(term);
    const j = await apple(`${ITUNES}/search?media=podcast&entity=podcast&limit=30&country=${cc}&term=${q}`, `${DIR_API}?kind=search&cc=${cc}&term=${q}`);
    return (j.results || []).filter(r => r.feedUrl && (r.kind === 'podcast' || r.wrapperType === 'track')).map(fromSearch);
  }, 10 * 60e3);
  const lookup = id => once(`l:${id}`, async () => {
    const j = await apple(`${ITUNES}/lookup?entity=podcast&country=${cc}&id=${id}`, `${DIR_API}?kind=lookup&cc=${cc}&id=${id}`);
    const r = (j.results || []).find(x => String(x.collectionId) === String(id));
    if (!r) throw new Error('not found');
    return fromSearch(r);
  }, 24 * 3600e3);

  // ---------------------------------------------------------------- feeds

  const httpsFirst = u => /^http:/i.test(u) ? [u.replace(/^http:/i, 'https:'), u] : [u];
  /** Read a feed in the page, for when radioly.in's reader isn't there (a local copy of the site). */
  const parseInPage = text => {
    const doc = new DOMParser().parseFromString(text, 'text/xml');
    const ch = doc.getElementsByTagName('channel')[0];
    if (!ch || doc.getElementsByTagName('parsererror').length) throw new Error('not a feed');
    const kid = (el, ...names) => { for (const c of el.children) if (names.includes(c.nodeName)) return c; return null; };
    const txt = (el, ...names) => (kid(el, ...names)?.textContent || '').trim();
    const plain = (h, max) => { let s = new DOMParser().parseFromString(h || '', 'text/html').body.textContent.replace(/\s+/g, ' ').trim(); if (max && s.length > max) s = s.slice(0, max).replace(/\s+\S*$/, '') + '…'; return s; };
    const secs = d => { d = (d || '').trim(); if (!d) return 0; if (/^\d+(\.\d+)?$/.test(d)) return Math.round(+d); return d.split(':').map(Number).reduce((t, n) => t * 60 + (n || 0), 0); };
    const episodes = [...ch.getElementsByTagName('item')].slice(0, 300).map(it => {
      const enc = kid(it, 'enclosure');
      const url = enc?.getAttribute('url') || '';
      return url && !/^video\//i.test(enc.getAttribute('type') || '') ? {
        guid: txt(it, 'guid') || url, title: plain(txt(it, 'title', 'itunes:title'), 300) || 'Untitled episode', url,
        date: Date.parse(txt(it, 'pubDate')) || 0, dur: secs(txt(it, 'itunes:duration')),
        desc: plain(txt(it, 'description', 'itunes:summary', 'content:encoded'), 420), image: kid(it, 'itunes:image')?.getAttribute('href') || '',
      } : null;
    }).filter(Boolean).sort((a, b) => b.date - a.date);
    return {
      title: plain(txt(ch, 'title'), 200), author: plain(txt(ch, 'itunes:author', 'managingEditor'), 160),
      description: plain(txt(ch, 'description', 'itunes:summary'), 1600),
      image: kid(ch, 'itunes:image')?.getAttribute('href') || (kid(ch, 'image') ? txt(kid(ch, 'image'), 'url') : ''),
      episodes,
    };
  };
  const feedOf = url => once(`f:${url}`, async () => {
    let r;
    try { r = await fetch(`${FEED_API}?url=${encodeURIComponent(url)}`, { signal: timeout(15000) }); } catch { r = null; }
    if (r && (r.headers.get('content-type') || '').includes('json')) {
      const j = await r.json();
      if (!r.ok) throw Object.assign(new Error(j.error || 'feed'), { said: j.error });
      return j;
    }
    // No reader here (not on radioly.in): some hosts let the page read the feed itself.
    const d = await fetch(url, { signal: timeout(12000) });
    if (!d.ok) throw new Error('feed');
    return parseInPage(await d.text());
  }, 15 * 60e3);

  // ---------------------------------------------------------------- episodes as the player knows them

  const canTint = u => /^https:\/\/[\w.-]+\.mzstatic\.com\//.test(u || '') ? u : '';
  const toItem = (ep, show) => ({
    kind: 'pod', uid: epUid(ep), title: ep.title, artist: show.title, url: ep.url, urls: httpsFirst(ep.url),
    // Only Apple's artwork can be read for its colour (other hosts don't allow it), so only that tints the page.
    art: ep.image || show.art || '', thumb: show.thumb || show.art || ep.image || '', tint: canTint(show.thumb || show.art),
    dur: ep.dur || 0, date: ep.date || 0, guid: ep.guid, show: { id: show.id || '', feed: show.feed || '', title: show.title },
  });
  const when = ms => {
    if (!ms) return '';
    const d = new Date(ms), days = Math.floor((Date.now() - ms) / 864e5);
    if (days < 1) return 'Today';
    if (days < 2) return 'Yesterday';
    if (days < 7) return `${days} days ago`;
    return d.toLocaleDateString(undefined, { day: 'numeric', month: 'short', ...(d.getFullYear() !== new Date().getFullYear() ? { year: 'numeric' } : {}) });
  };
  const mins = s => !s ? '' : s < 3600 ? `${Math.max(1, Math.round(s / 60))} min` : `${Math.floor(s / 3600)} h ${Math.round(s % 3600 / 60)} min`;

  // ---------------------------------------------------------------- views

  const podsEl = $('pods'), showEl = $('show');
  let view = 'music', showSeq = 0, shown = null; // shown: { show, items }
  const setView = v => {
    if (v === view) return;
    const was = view; view = v;
    body.dataset.view = v;
    podsEl.hidden = v !== 'pods';
    showEl.hidden = v !== 'show';
    document.querySelectorAll('.lp-tabs a').forEach(a => a.setAttribute('aria-current', String(a.dataset.view === (v === 'show' ? 'pods' : v))));
    if (v === 'music') P.onMusic?.();
    if (v === 'pods') paintHome();
    if (was !== v) scrollTo({ top: 0, behavior: 'instant' });
  };

  const route = () => {
    const h = decodeURIComponent(location.hash.slice(1));
    if (h === 'podcasts') return setView('pods');
    const m = h.match(/^podcast\/(?:(\d+)|rss\/(.+))$/);
    if (m) { setView('show'); openShow(m[1] ? { id: m[1] } : { feed: m[2] }); return; }
    setView('music');
  };
  addEventListener('hashchange', route);

  // ---------------------------------------------------------------- the podcasts view

  const showCard = s => `<a class="card pod" href="${esc(hrefOf(s))}" title="${esc(s.title)}">
    <span class="card-art">${s.thumb || s.art ? `<img src="${esc(s.thumb || s.art)}" alt="" loading="lazy" decoding="async" data-alts="">` : IC.mic}</span>
    <b>${esc(s.title)}</b><span class="who">${esc(s.author || s.genre || '')}</span></a>`;
  const hrefOf = s => s.id ? `#podcast/${s.id}` : `#podcast/rss/${encodeURIComponent(s.feed)}`;
  const skel = n => Array.from({ length: n }, () => '<div><div class="skel-card"></div></div>').join('');
  const fill = (row, list, html) => { row.innerHTML = list.map(html).join(''); };

  let homeDone = false;
  const paintHome = () => {
    paintSubs();
    paintNew();
    if (homeDone) return;
    homeDone = true;
    $('podsTopH').textContent = countryName ? `Top podcasts in ${countryName}` : 'Top podcasts';
    const top = $('podsTop'); top.innerHTML = skel(8);
    chart().then(l => fill(top, l, showCard)).catch(() => { top.innerHTML = '<p class="shelf-sub wrap">Apple’s charts couldn’t be reached just now.</p>'; });
    // Category rows load as they scroll near.
    const host = $('podsGenres');
    host.innerHTML = GENRES.map(([g, name]) => `<section class="shelf" data-genre="${g}" aria-labelledby="pg-${g}"><div class="shelf-head wrap"><div><h2 id="pg-${g}">${esc(name)}</h2><p class="shelf-sub">Top shows in ${esc(name.toLowerCase())}${countryName ? ` in ${esc(countryName)}` : ''}.</p></div>${P.navBtns}</div><div class="row-scroll">${skel(8)}</div></section>`).join('');
    const io = new IntersectionObserver(es => es.forEach(e => {
      if (!e.isIntersecting) return;
      io.unobserve(e.target);
      const sec = e.target, row = sec.querySelector('.row-scroll');
      chart(+sec.dataset.genre).then(l => { if (l.length < 4) sec.hidden = true; else fill(row, l, showCard); }).catch(() => { sec.hidden = true; });
    }), { rootMargin: '400px 0px' });
    host.querySelectorAll('.shelf').forEach(s => io.observe(s));
  };

  const paintSubs = () => {
    const on = st.subs.length > 0;
    $('podsSubsShelf').hidden = !on;
    if (on) fill($('podsSubs'), st.subs, showCard);
    // The music page's podcast shelf leads with your shows too.
    paintMusicShelf();
  };

  /* New episodes from your shows: the latest few from each, newest first. Kept for half an hour. */
  let newEps = [];
  const paintNew = async () => {
    const shelf = $('podsNewShelf'), row = $('podsNew');
    if (!st.subs.length) { shelf.hidden = true; return; }
    const key = st.subs.map(showKey).join('|');
    let saved = null; try { saved = JSON.parse(localStorage.getItem(NEWS) || 'null'); } catch {}
    const put = list => {
      newEps = list;
      shelf.hidden = !list.length;
      row.innerHTML = list.map((it, i) => `<button class="card ep-card" data-new="${i}" data-id="${esc(it.uid)}">
        <span class="card-art">${it.thumb ? `<img src="${esc(it.thumb)}" alt="" loading="lazy" decoding="async" data-alts="">` : IC.mic}<span class="lp-eq" aria-hidden="true"><i></i><i></i><i></i></span><span class="go" aria-hidden="true">${IC.play}</span></span>
        <b>${esc(it.title)}</b><span class="who">${esc(it.artist)}${it.date ? ` · ${esc(when(it.date))}` : ''}</span></button>`).join('');
      P.markRows();
    };
    if (saved && saved.key === key && Date.now() - saved.at < 30 * 60e3) return put(saved.items);
    if (!row.children.length) { shelf.hidden = false; row.innerHTML = skel(6); }
    const got = await Promise.allSettled(st.subs.slice(0, 12).map(s => feedOf(s.feed).then(f => (f.episodes || []).slice(0, 3).map(ep => toItem(ep, { ...s, title: s.title || f.title })))));
    const items = got.flatMap(r => r.status === 'fulfilled' ? r.value : []).sort((a, b) => b.date - a.date).slice(0, 18);
    try { localStorage.setItem(NEWS, JSON.stringify({ key, at: Date.now(), items })); } catch {}
    put(items);
  };

  /* The music page: a row of podcasts (your shows first, then the chart), filled when it scrolls near. */
  let musicChart = null;
  const paintMusicShelf = () => {
    const row = $('podRow'); if (!row) return;
    if (!musicChart) return;
    const seen = new Set(st.subs.map(showKey));
    fill(row, [...st.subs, ...musicChart.filter(s => !seen.has(showKey(s)))].slice(0, 24), showCard);
  };
  const musicShelf = $('podShelf');
  if (musicShelf) {
    $('podNote').textContent = countryName ? `What people in ${countryName} are listening to on Apple Podcasts.` : 'What people are listening to on Apple Podcasts.';
    const io = new IntersectionObserver(([e]) => {
      if (!e.isIntersecting) return;
      io.disconnect();
      $('podRow').innerHTML = skel(8);
      chart().then(l => { musicChart = l; paintMusicShelf(); }).catch(() => { if (!st.subs.length) musicShelf.hidden = true; else { musicChart = []; paintMusicShelf(); } });
    }, { rootMargin: '500px 0px' });
    io.observe(musicShelf);
  }

  // ---------------------------------------------------------------- search and RSS links

  const looksLikeFeed = q => /^(https?:\/\/|feed:\/\/|www\.)\S+$/i.test(q.trim());
  const normFeed = q => { q = q.trim().replace(/^feed:\/\//i, 'https://'); return /^www\./i.test(q) ? `https://${q}` : q; };
  const openFeed = q => { location.hash = `#podcast/rss/${encodeURIComponent(normFeed(q))}`; };

  const foundEl = $('podsFound'), homeEl = $('podsHome');
  let findSeq = 0, findT = 0;
  const runFind = async q => {
    const mine = ++findSeq;
    if (!q) { foundEl.hidden = true; homeEl.hidden = false; return; }
    foundEl.hidden = false; homeEl.hidden = true;
    if (looksLikeFeed(q)) { foundEl.innerHTML = `<div class="wrap"><p class="s-note">Press Enter to open this RSS link.</p></div>`; return; }
    foundEl.innerHTML = `<div class="wrap"><p class="s-note">Looking for “${esc(q)}”…</p></div>`;
    let list = [];
    try { list = await search(q); } catch { if (mine === findSeq) foundEl.innerHTML = '<div class="wrap"><p class="s-note">Search couldn’t be reached just now. Try again in a moment.</p></div>'; return; }
    if (mine !== findSeq) return;
    foundEl.innerHTML = list.length
      ? `<section class="shelf" aria-label="Shows found"><div class="wrap"><h2 class="found-h">Shows</h2><div class="pod-grid">${list.map(showCard).join('')}</div></div></section>`
      : `<div class="wrap"><p class="s-note">Nothing found for “${esc(q)}”. If the show has an RSS link, paste that instead.</p></div>`;
  };
  const qEl = $('podsQ');
  qEl.addEventListener('input', () => { clearTimeout(findT); const q = qEl.value.trim(); if (!q) return runFind(''); if (q.length < 2) return; findT = setTimeout(() => runFind(q), 320); });
  $('podsFind').addEventListener('submit', e => {
    e.preventDefault(); clearTimeout(findT);
    const q = qEl.value.trim(); if (!q) return;
    if (looksLikeFeed(q)) openFeed(q); else runFind(q);
  });
  $('rssForm').addEventListener('submit', e => {
    e.preventDefault();
    const q = $('rssUrl').value.trim();
    if (!q) return;
    if (!looksLikeFeed(q)) { toast('That doesn’t look like a link. It should start with https://'); return; }
    openFeed(q);
  });

  /** Shows for the header search, as rows. */
  const searchRows = async q => {
    if (looksLikeFeed(q)) return `<section class="s-sec"><h3>Podcasts</h3><ol class="rows s-rows"><li class="row" data-href="#podcast/rss/${esc(encodeURIComponent(normFeed(q)))}" tabindex="0"><span class="art">${IC.mic}</span><span class="t"><b>Open this RSS link</b><span>${esc(q)}</span></span><span class="d"></span></li></ol></section>`;
    const list = (await search(q)).slice(0, 6);
    if (!list.length) return '';
    return `<section class="s-sec"><h3>Podcasts</h3><ol class="rows s-rows">${list.map(s => `<li class="row" data-href="${esc(hrefOf(s))}" tabindex="0"><span class="art">${s.thumb ? `<img src="${esc(s.thumb)}" alt="" loading="lazy" data-alts="">` : IC.mic}</span><span class="t"><b>${esc(s.title)}</b><span>${esc([s.author, s.genre].filter(Boolean).join(' · '))}</span></span><span class="d">Podcast</span></li>`).join('')}</ol></section>`;
  };

  // ---------------------------------------------------------------- a show

  const PAGE = 60;
  const openShow = async ref => {
    const mine = ++showSeq;
    const same = shown && ((ref.id && shown.show.id === ref.id) || (ref.feed && shown.show.feed === ref.feed));
    if (same) { markEps(); return; }
    shown = null;
    showEl.innerHTML = `<div class="show-hero"><div class="wrap show-head"><a class="show-back" href="#podcasts">${IC.left}<span>Podcasts</span></a><div class="show-grid"><div class="show-art skel-card"></div><div class="show-meta"><p class="s-note show-wait">Opening the show…</p></div></div></div></div>`;
    let show = { id: ref.id || '', feed: ref.feed || '', title: '', author: '', art: '', thumb: '', genre: '' };
    try {
      if (ref.id) {
        const sub = st.subs.find(s => s.id === ref.id);
        show = { ...show, ...(sub || {}), ...(await lookup(ref.id).catch(e => { if (sub?.feed) return sub; throw e; })) };
        if (!show.feed) throw Object.assign(new Error('no feed'), { said: 'This show has no public feed, so it can’t play here. Shows exclusive to one app work only in that app.' });
      }
      if (mine !== showSeq) return;
      const f = await feedOf(show.feed);
      if (mine !== showSeq) return;
      show = { ...show, title: show.title || f.title || 'Podcast', author: show.author || f.author || '', art: show.art || f.image || '', thumb: show.thumb || f.image || '', description: f.description || '', link: f.link || '', genre: show.genre || f.category || '' };
      const items = (f.episodes || []).map(ep => ({ ...toItem(ep, show), desc: ep.desc || '' }));
      shown = { show, items, limit: PAGE, truncated: !!f.truncated };
      paintShow();
    } catch (e) {
      if (mine !== showSeq) return;
      const why = e.said || 'This show couldn’t be opened just now. Its feed may be down, or the link may not be a podcast feed.';
      showEl.querySelector('.show-meta').innerHTML = `<h1 class="show-title">${esc(show.title || 'Podcast')}</h1><p class="s-note show-wait">${esc(why)}</p>`;
    }
  };

  const paintShow = () => {
    const { show, items } = shown;
    const sub = isSub(show);
    showEl.innerHTML = `<div class="show-hero">
      <div class="show-bg" aria-hidden="true">${show.art ? `<img src="${esc(show.art)}" alt="" data-alts="">` : ''}</div>
      <div class="wrap show-head">
        <a class="show-back" href="#podcasts">${IC.left}<span>Podcasts</span></a>
        <div class="show-grid">
          <div class="show-art">${show.art ? `<img src="${esc(show.art)}" alt="" data-alts="">` : IC.mic}</div>
          <div class="show-meta">
            <h1 class="show-title">${esc(show.title)}</h1>
            ${show.author ? `<p class="show-by">${esc(show.author)}</p>` : ''}
            <p class="show-facts">${esc([show.genre, items.length ? `${items.length}${shown.truncated ? '+' : ''} episode${items.length === 1 ? '' : 's'}` : ''].filter(Boolean).join(' · '))}</p>
            <div class="show-btns">
              ${items.length ? `<button class="btn btn-volt btn-sm" data-act="latest">${IC.play}<span>${resumeAt(items[0].uid) ? 'Resume latest' : 'Play latest'}</span></button>` : ''}
              <button class="btn btn-ghost btn-sm sub-btn" data-act="sub" aria-pressed="${sub}">${sub ? 'Subscribed' : 'Subscribe'}</button>
            </div>
          </div>
        </div>
        ${show.description ? `<p class="show-desc" id="showDesc">${esc(show.description)}</p>${show.description.length > 260 ? '<button class="show-more" data-act="desc" aria-controls="showDesc" aria-expanded="false">More</button>' : ''}` : ''}
      </div>
    </div>
    <div class="wrap show-eps">
      <h2>Episodes</h2>
      ${items.length ? `<ol class="eps" id="eps"></ol>` : '<p class="s-note">This feed has no episodes that can play here.</p>'}
    </div>`;
    paintEps();
    // The page around the show takes the colour of its artwork.
    const key = canTint(show.thumb || show.art);
    P.artColor(key).then(c => { if (shown?.show !== show) return; showEl.style.setProperty('--show', c ? c.art : ''); showEl.style.setProperty('--show-d', c ? c.dark : ''); });
  };
  const epHTML = (it, i) => `<li><button class="ep" data-ep="${i}" data-id="${esc(it.uid)}">
      <span class="ep-play" aria-hidden="true">${IC.play.replace('<svg', '<svg class="i-play"')}${IC.pause.replace('<svg', '<svg class="i-pause"')}</span>
      <span class="ep-body">
        <span class="ep-meta">${esc([when(it.date), mins(it.dur)].filter(Boolean).join(' · '))}<span class="ep-state"></span></span>
        <span class="ep-title">${esc(it.title)}</span>
        ${it.desc ? `<span class="ep-desc">${esc(it.desc)}</span>` : ''}
        <span class="ep-bar" aria-hidden="true"><i></i></span>
      </span></button></li>`;
  const paintEps = () => {
    const ol = $('eps'); if (!ol || !shown) return;
    const { items, limit } = shown;
    ol.innerHTML = items.slice(0, limit).map(epHTML).join('');
    const more = showEl.querySelector('.eps-more');
    if (items.length > limit) {
      if (!more) ol.insertAdjacentHTML('afterend', `<button class="btn btn-ghost btn-sm eps-more" data-act="more">Show more episodes</button>`);
    } else more?.remove();
    markEps();
  };
  /** Played, part-played and playing marks on the episode rows. */
  const markEps = () => {
    const cur = P.current()?.uid || '';
    showEl.querySelectorAll('.ep[data-id], .ep-card[data-id]').forEach(markOne(cur));
    const latest = showEl.querySelector('[data-act="latest"] span');
    if (latest && shown?.items[0]) latest.textContent = resumeAt(shown.items[0].uid) ? 'Resume latest' : 'Play latest';
    podsEl.querySelectorAll('.ep-card[data-id]').forEach(markOne(cur));
  };
  const markOne = cur => b => {
    const uid = b.dataset.id, done = isDone(uid), p = posOf(uid);
    b.classList.toggle('on', uid === cur);
    b.classList.toggle('done', done);
    const s = b.querySelector('.ep-state');
    const it = shown?.items[+b.dataset.ep];
    const d = p?.d || it?.dur || 0;
    if (s) s.textContent = done ? ' · Played' : p && d ? ` · ${mins(Math.max(60, d - p.t))} left` : '';
    const bar = b.querySelector('.ep-bar');
    if (bar) { bar.hidden = !(p && d) || done; if (p && d) bar.style.setProperty('--f', Math.min(1, p.t / d).toFixed(3)); }
    const lbl = b.querySelector('.ep-title')?.textContent || '';
    if (b.classList.contains('ep')) b.setAttribute('aria-label', `${uid === cur && P.isPlaying() ? 'Pause' : 'Play'} ${lbl}${done ? ', played' : ''}`);
  };
  showEl.addEventListener('click', e => {
    const ep = e.target.closest('.ep[data-ep]');
    if (ep && shown) { P.play(shown.items, +ep.dataset.ep); return; }
    const act = e.target.closest('[data-act]')?.dataset.act;
    if (!act || !shown) return;
    if (act === 'latest') P.play(shown.items, 0);
    else if (act === 'more') { shown.limit += PAGE; paintEps(); }
    else if (act === 'desc') { const d = $('showDesc'), b = e.target.closest('button'), open = d.classList.toggle('open'); b.textContent = open ? 'Less' : 'More'; b.setAttribute('aria-expanded', String(open)); }
    else if (act === 'sub') toggleSub(shown.show, e.target.closest('button'));
  });
  podsEl.addEventListener('click', e => {
    const c = e.target.closest('.ep-card[data-new]');
    if (c) P.play(newEps, +c.dataset.new);
  });

  const toggleSub = (show, btn) => {
    if (isSub(show)) {
      st.subs = st.subs.filter(s => showKey(s) !== showKey(show));
      toast(`Unsubscribed from ${show.title}.`);
    } else {
      st.subs.unshift({ id: show.id || '', feed: show.feed, title: show.title, author: show.author || '', art: show.art || '', thumb: show.thumb || show.art || '' });
      st.subs = st.subs.slice(0, 100);
      toast(`Subscribed. ${show.title} is in Your podcasts.`);
    }
    persist();
    try { localStorage.removeItem(NEWS); } catch {}
    const on = isSub(show);
    if (btn) { btn.setAttribute('aria-pressed', String(on)); btn.textContent = on ? 'Subscribed' : 'Subscribe'; }
    paintSubs();
  };

  return {
    route, searchRows, resumeAt, savePos, markDone, isDone, mark: markEps,
    get view() { return view; },
  };
}
