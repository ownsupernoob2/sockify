// Tells the page it is always visible, so it does not pause when the screen turns off.
// (This runs as a content script; the name refers to background playback.)
const page = document.wrappedJSObject;

for (const [name, value] of [["hidden", false], ["visibilityState", "visible"]]) {
  Object.defineProperty(page, name, {
    configurable: true,
    get: exportFunction(() => value, window),
  });
}

// Other Spotify apps list this player by the name it sends, "Web Player (Firefox)".
const pageWindow = window.wrappedJSObject;
const realFetch = pageWindow.fetch;
pageWindow.fetch = exportFunction((input, init) => {
  const options = init?.wrappedJSObject || init;
  const body = options?.body;
  if (typeof body === "string" && body.includes("Web Player (")) {
    options.body = body.replace(/Web Player \([^)"\\]*\)/g, "Sockify");
  }
  const reply = realFetch.call(pageWindow, input, init);
  if (String(input?.url || input).includes("/track-playback/")) {
    // A copy is read; Spotify gets its own reply untouched.
    const ignore = exportFunction(() => {}, window);
    reply.then(exportFunction((response) => {
      response.clone().text().then(exportFunction(readQueue, window), ignore);
    }, window), ignore);
  }
  return reply;
}, window);

// Spotify's audio players, which need not be anywhere in the page, noted so that skin.js can
// fast-forward one that is playing an advertisement. They are noted as Spotify listens to
// them: wrapping play() instead breaks playback, as its promise cannot be handed back.
// Only the latest few: holding every one Spotify ever made would keep them all in memory.
const players = new Set();
const hooked = new WeakSet();
let playerStarted = null; // Set by skin.js.
const listen = pageWindow.EventTarget.prototype.addEventListener;
pageWindow.HTMLMediaElement.prototype.addEventListener = exportFunction(function (type, listener, options) {
  if (!hooked.has(this)) {
    hooked.add(this);
    listen.call(this, "playing", exportFunction(() => {
      players.delete(this);
      players.add(this);
      if (players.size > 4) players.delete(players.values().next().value);
      playerStarted?.();
    }, window));
  }
  listen.call(this, type, listener, options);
}, window);

// Spotify sends its player the queue a little ahead, as states that lead into one another,
// with any advertisement already in it. Read it, changing nothing, to know one is coming.
const queue = { read: false, adNext: false };
const isAd = (track) => track?.content_type === "AD" || !!track?.metadata?.ad_id
  || String(track?.metadata?.uri).startsWith("spotify:ad:");
function readQueue(text) {
  if (typeof text !== "string" || !/"(state_machine|payloads)"/.test(text)) return;
  let message;
  try {
    message = JSON.parse(text);
  } catch {
    return;
  }
  // The reply to the player's own report, or a command pushed to it, which may be packed.
  for (let part of [message, ...(message.payloads || [])]) {
    if (typeof part === "string") {
      try {
        part = JSON.parse(atob(part));
      } catch {
        continue;
      }
    }
    const machine = part?.state_machine;
    // Tell adswap.js which files are advertisements, before the player asks for them.
    const files = (machine?.tracks || []).filter(isAd)
      .flatMap((track) => JSON.stringify(track).match(/\b[0-9a-f]{40}\b/g) || []);
    if (files.length) browser.runtime.sendMessage({ adFiles: files });
    const now = (part?.updated_state_ref || part?.state_ref)?.state_index;
    const next = machine?.states?.[now]?.transitions?.advance?.state_index;
    if (next === undefined) continue;
    const track = machine.tracks?.[machine.states[next]?.track];
    queue.read = true;
    queue.adNext = isAd(track);
  }
}
// Pushed commands arrive on a socket that Spotify keeps alive by sending to it.
const sockets = new WeakSet();
const send = pageWindow.WebSocket.prototype.send;
pageWindow.WebSocket.prototype.send = exportFunction(function (data) {
  if (!sockets.has(this)) {
    sockets.add(this);
    listen.call(this, "message", exportFunction((event) => readQueue(event.data), window));
  }
  send.call(this, data);
}, window);

window.addEventListener("visibilitychange", (e) => e.stopImmediatePropagation(), true);

// The "Open App" button has no stable selector, so find it by its label.
let pending = false;
function hideOpenApp() {
  pending = false;
  for (const el of document.querySelectorAll("button, a")) {
    if (el.textContent.trim().toLowerCase() === "open app") el.style.display = "none";
  }
}
new MutationObserver(() => {
  if (!pending && /Mobile|Android/.test(navigator.userAgent)) {
    pending = true;
    setTimeout(hideOpenApp, 500);
  }
}).observe(document, { childList: true, subtree: true });
