/* Radioly Connect, on radioly.com: a two-way relay between the page and the extension.
 * The page talks with window.postMessage; only messages from the page itself are passed on. */
(() => {
  let port = null;
  const connect = () => {
    try { port = chrome.runtime.connect({ name: 'radioly' }); } catch { port = null; return; }
    port.onMessage.addListener(m => window.postMessage({ from: 'radioly-connect', ...m }, location.origin));
    port.onDisconnect.addListener(() => { port = null; setTimeout(connect, 1500); });
  };
  window.addEventListener('message', e => {
    if (e.source !== window || !e.data || e.data.to !== 'radioly-connect') return;
    if (!port) connect();
    const { to, ...m } = e.data;
    try { port && port.postMessage(m); } catch {}
  });
  connect();
  // Keeps the extension's worker awake while a Radioly page is open.
  setInterval(() => { try { port && port.postMessage({ type: 'keepalive' }); } catch {} }, 20000);
})();
