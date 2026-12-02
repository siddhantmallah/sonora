/* Radioly Connect, on a music site.
 *
 * Reads what the site already tells the browser about the song (the media
 * session: title, artist, artwork, playing or not) and passes it to the
 * extension, so Radioly on the web can show it. Takes play, pause, skip and
 * "search for this" back. Nothing else on the page is read, and nothing is sent
 * anywhere but the Radioly page open in this same browser.
 */
(() => {
  const enc = encodeURIComponent;
  const SITES = {
    'music.youtube.com': { name: 'YouTube Music', play: '#play-pause-button', next: '.next-button', prev: '.previous-button', search: q => `https://music.youtube.com/search?q=${enc(q)}` },
    'open.spotify.com': { name: 'Spotify', play: '[data-testid="control-button-playpause"]', next: '[data-testid="control-button-skip-forward"]', prev: '[data-testid="control-button-skip-back"]', search: q => `https://open.spotify.com/search/${enc(q)}/playlists` },
    'soundcloud.com': { name: 'SoundCloud', play: '.playControl', next: '.skipControl__next', prev: '.skipControl__previous', search: q => `https://soundcloud.com/search/sets?q=${enc(q)}` },
    'music.apple.com': { name: 'Apple Music', search: q => `https://music.apple.com/search?term=${enc(q)}` },
    'www.deezer.com': { name: 'Deezer', search: q => `https://www.deezer.com/search/${enc(q)}/playlist` },
    'listen.tidal.com': { name: 'TIDAL', search: q => `https://listen.tidal.com/search?q=${enc(q)}` },
    'www.jiosaavn.com': { name: 'JioSaavn', search: q => `https://www.jiosaavn.com/search/${enc(q)}` },
    'gaana.com': { name: 'Gaana', search: q => `https://gaana.com/search/${enc(q)}` },
    'wynk.in': { name: 'Wynk Music' },
    'music.amazon.com': { name: 'Amazon Music', search: q => `https://music.amazon.com/search/${enc(q)}` },
    'music.amazon.in': { name: 'Amazon Music', search: q => `https://music.amazon.in/search/${enc(q)}` },
    'music.amazon.co.uk': { name: 'Amazon Music', search: q => `https://music.amazon.co.uk/search/${enc(q)}` },
  };
  const site = SITES[location.hostname] || { name: location.hostname.replace(/^www\./, '') };

  const media = () => {
    const all = [...document.querySelectorAll('video, audio')];
    return all.find(m => !m.paused && !m.ended) || all[0] || null;
  };
  const isPlaying = () => {
    const ps = navigator.mediaSession && navigator.mediaSession.playbackState;
    if (ps === 'playing') return true;
    if (ps === 'paused') return false;
    const m = media();
    return !!(m && !m.paused && !m.ended);
  };
  const read = () => {
    const md = navigator.mediaSession && navigator.mediaSession.metadata;
    const art = md && md.artwork && md.artwork.length ? md.artwork[md.artwork.length - 1].src : '';
    return {
      siteName: site.name,
      title: (md && md.title) || '',
      artist: (md && md.artist) || '',
      album: (md && md.album) || '',
      art: /^https:/.test(art) ? art : '',
      playing: isPlaying(),
      canSearch: !!site.search,
    };
  };

  let lastJson = '', lastSent = 0;
  const send = force => {
    const s = read();
    if (!s.title && !s.playing && !lastJson) return; // nothing has played in this tab yet
    const j = JSON.stringify(s);
    if (!force && j === lastJson && Date.now() - lastSent < 15000) return;
    lastJson = j; lastSent = Date.now();
    try { chrome.runtime.sendMessage({ type: 'state', state: s }); } catch { /* the extension was updated; this page needs a reload */ }
  };

  const click = sel => {
    const el = sel && document.querySelector(sel);
    if (el) { el.click(); return true; }
    return false;
  };
  const byLabel = re => {
    const el = [...document.querySelectorAll('button[aria-label], [role="button"][aria-label], button[title]')].find(b => re.test(b.getAttribute('aria-label') || b.getAttribute('title') || ''));
    if (el) { el.click(); return true; }
    return false;
  };

  chrome.runtime.onMessage.addListener(msg => {
    const m = media();
    const playing = isPlaying();
    switch (msg.cmd) {
      case 'play':
        if (!playing && !click(site.play) && !byLabel(/^play\b/i) && m) m.play().catch(() => {});
        break;
      case 'pause':
        if (playing && !click(site.play) && !byLabel(/^pause\b/i) && m) m.pause();
        break;
      case 'next':
        click(site.next) || byLabel(/^(next|skip forward|skip to next)/i);
        break;
      case 'prev':
        click(site.prev) || byLabel(/^(previous|prev|skip back|skip to previous)/i);
        break;
      case 'search':
        if (site.search && typeof msg.q === 'string' && msg.q.length < 120) location.href = site.search(msg.q);
        break;
    }
    setTimeout(() => send(true), 400);
  });

  ['play', 'pause', 'ended', 'loadedmetadata'].forEach(t => document.addEventListener(t, () => setTimeout(send, 150), true));
  setInterval(send, 1500);
  send();
})();
