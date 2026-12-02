# Radioly Connect

A small browser extension for Chrome, Edge, Brave and other Chromium browsers. With it, [Radioly on the web](https://radioly.com/listen/) can:

- show the song playing in the music tabs you already have open, with its artwork
- play, pause and skip them from the Radioly page
- look up music for the place you picked (office, gym, cooking, relaxing, party) in that tab
- step back: when one of those tabs starts playing, Radioly pauses, and the other way round

It works with the music sites listed in `manifest.json`. It reads only what a site already tells the browser about the current song (its media session: title, artist, artwork and whether it's playing). It doesn't read pages, cookies or accounts. What it sees goes only to the Radioly page open in the same browser, never to a server.

## Install it yourself

Until it's on the Chrome Web Store:

1. Download this folder (or the whole repository) and unzip it.
2. Open `chrome://extensions` (in Edge, `edge://extensions`).
3. Switch on **Developer mode**.
4. Click **Load unpacked** and choose the `extension` folder.
5. Open radioly.com/listen, go to **Connected tab**, and start a song in another tab.

## Files

- `music.js` runs on the music sites: reads the media session, and takes play, pause, skip and search.
- `bridge.js` runs on radioly.com: relays between the page and the extension.
- `background.js` keeps the list of music tabs.

## Publishing

Zip the contents of this folder (with `manifest.json` at the top level) and upload it in the Chrome Web Store developer dashboard. For the "single purpose" field: *Shows and controls the music playing in the user's other tabs from radioly.com.* The only permission is `storage`, used to remember the open music tabs while the browser runs.
