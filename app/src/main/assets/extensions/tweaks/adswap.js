// Hands Spotify's player a second of silence in place of an advertisement's audio. It gets
// something it can play, so it moves on instead of stalling. (This is the background script.)
const SILENCE = browser.runtime.getURL("silence.mp4");
// Addresses that only ever serve advertisements.
const ADS = /^https:\/\/(adstudio-assets\.scdn\.co\/|[^/]+\.scdn\.co\/mp3-ad\/|([^/]+\.)?(2mdn\.net|amillionads\.com)\/)/;

let wanted = false; // The app's "Skip ads" setting.
let stalled = false; // Set once a swap leaves the player stuck, and kept until the app restarts.
let swapped = 0;
// Files the queue has named as belonging to an advertisement.
const adFiles = new Set();

browser.runtime.onMessage.addListener((message) => {
  if ("swap" in message) wanted = message.swap;
  if (message.stalled) stalled = true;
  for (const file of message.adFiles || []) {
    adFiles.add(file);
    if (adFiles.size > 200) adFiles.delete(adFiles.values().next().value);
  }
  if (message.count) {
    const count = swapped;
    swapped = 0;
    return Promise.resolve(count);
  }
});

browser.webRequest.onBeforeRequest.addListener(
  (request) => {
    if (!wanted || stalled) return {};
    if (!ADS.test(request.url) && ![...adFiles].some((file) => request.url.includes(file))) return {};
    swapped++;
    return { redirectUrl: SILENCE };
  },
  {
    urls: ["*://*.scdn.co/*", "*://*.spotifycdn.com/*", "*://*.2mdn.net/*", "*://*.amillionads.com/*"],
    types: ["media", "xmlhttprequest"],
  },
  ["blocking"],
);
