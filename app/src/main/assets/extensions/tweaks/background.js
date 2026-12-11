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
  return realFetch.call(pageWindow, input, init);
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
