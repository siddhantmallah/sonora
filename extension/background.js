/* Radioly Connect: keeps a list of music tabs and what they're playing, and
 * passes it to Radioly pages; passes their play/pause/skip/search back. */

const tabs = new Map(); // tabId -> state from music.js
const ports = new Set();
let restored = chrome.storage.session.get('tabs').then(r => { for (const [id, s] of r.tabs || []) if (!tabs.has(+id)) tabs.set(+id, s); });

const snapshot = startedId => [...tabs.entries()].map(([tabId, s]) => ({ tabId, ...s, justStarted: tabId === startedId }));
const persist = () => chrome.storage.session.set({ tabs: [...tabs.entries()] }).catch(() => {});
const broadcast = startedId => {
  const list = snapshot(startedId);
  for (const p of ports) { try { p.postMessage({ type: 'tabs', tabs: list }); } catch {} }
};

chrome.runtime.onMessage.addListener((msg, sender) => {
  if (msg?.type !== 'state' || !sender.tab || sender.tab.id == null) return;
  restored.then(() => {
    const prev = tabs.get(sender.tab.id);
    tabs.set(sender.tab.id, msg.state);
    persist();
    broadcast(msg.state.playing && !(prev && prev.playing) ? sender.tab.id : null);
  });
});

// A closed tab drops off; one that left its music site drops off the first time a command can't reach it.
chrome.tabs.onRemoved.addListener(id => { if (tabs.delete(id)) { persist(); broadcast(); } });

chrome.runtime.onConnect.addListener(port => {
  if (port.name !== 'radioly') return;
  ports.add(port);
  restored.then(() => port.postMessage({ type: 'hello', tabs: snapshot() }));
  port.onMessage.addListener(m => {
    if (m?.type === 'ping') { restored.then(() => port.postMessage({ type: 'hello', tabs: snapshot() })); return; }
    if (m?.type !== 'cmd' || !tabs.has(m.tabId)) return;
    if (!['play', 'pause', 'next', 'prev', 'search'].includes(m.cmd)) return;
    chrome.tabs.sendMessage(m.tabId, { cmd: m.cmd, q: m.q }).catch(() => { tabs.delete(m.tabId); persist(); broadcast(); });
  });
  port.onDisconnect.addListener(() => ports.delete(port));
});
