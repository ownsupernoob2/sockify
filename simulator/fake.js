// Stand-ins for Spotify's web player and for the Android app around it.
const SONGS = ["First Song • Band A", "Second Song • Band B", "Third Song • Band C", "Fourth Song • Band D"];
const options = () => JSON.parse(localStorage.getItem("sim-options") || "{}");
const stored = JSON.parse(sessionStorage.getItem("sim-spotify") || "null");
const reloaded = !!stored;
// Spotify's side of things. A reloaded page remembers the song, but is not playing.
const spotifyState = stored || { index: 0, playing: true, ad: false };
let muted = false;
let adTimer;

function log(text) {
  const time = new Date().toLocaleTimeString();
  localStorage.setItem("sim-log", `${localStorage.getItem("sim-log") || ""}${time}  ${text}\n`);
}

if (reloaded) {
  const after = options().after;
  log(`page reloaded; Spotify comes back on ${after === "ad" ? "the ad" : after === "next" ? "the next song" : "the same song"}`);
  spotifyState.playing = false;
  if (after === "next") spotifyState.index = (spotifyState.index + 1) % SONGS.length;
  spotifyState.ad = after === "ad" && spotifyState.ad;
}

const button = (name) => document.querySelector(`[data-testid="control-button-${name}"]`);

function show() {
  const { index, playing, ad } = spotifyState;
  sessionStorage.setItem("sim-spotify", JSON.stringify(spotifyState));
  const [name, artist] = SONGS[index].split(" • ");
  const hidden = options().blank && reloaded && !playing && !spotifyState.started;
  const widget = document.getElementById("widget");
  widget.innerHTML = hidden ? "" : `<a data-testid="context-item-link">${ad ? "Advertisement" : name}</a>`
    + `<div data-testid="now-playing-widget-v2-byline">${ad ? "" : artist}</div>`
    + '<button aria-checked="false">Add</button>';
  button("playpause").setAttribute("aria-label", playing ? "Pause" : "Play");
  document.title = !playing ? "Spotify – Web Player" : ad ? "Spotify – Advertisement" : SONGS[index];
  // The app mutes for as long as the page is named after an advertisement.
  const mute = document.title === "Spotify – Advertisement" && options().muteAds !== false;
  if (mute !== muted) log(mute ? "app: muted" : "app: unmuted");
  muted = mute;
}

function play(on) {
  spotifyState.playing = on;
  spotifyState.started ||= on;
  if (on && spotifyState.ad) finishAdSoon();
  log(on ? `playing: ${spotifyState.ad ? "advertisement" : SONGS[spotifyState.index]}` : "paused");
  show();
}

function finishAdSoon() {
  clearTimeout(adTimer);
  adTimer = setTimeout(() => {
    spotifyState.ad = false;
    spotifyState.index = (spotifyState.index + 1) % SONGS.length;
    log("advertisement finished");
    play(true);
  }, 15000);
}

window.startAd = () => {
  const begin = () => {
    spotifyState.ad = true;
    play(true);
  };
  if (!options().gap) return begin();
  play(false);
  setTimeout(begin, 1500);
};

window.describe = () => `${spotifyState.playing ? "Playing" : "Stopped"}: `
  + `${spotifyState.ad ? "advertisement" : SONGS[spotifyState.index]}${muted ? " (muted)" : ""}`;

button("playpause").onclick = () => {
  if (reloaded && options().blocked) return log("play pressed, nothing happened");
  play(!spotifyState.playing);
};
button("skip-forward").onclick = () => {
  if (spotifyState.ad) return;
  spotifyState.index = (spotifyState.index + 1) % SONGS.length;
  log("skipped to the next song");
  play(true);
};

// The app's end of the line that skin.js opens.
window.browser = { runtime: { connectNative: () => ({
  onMessage: { addListener() {} },
  postMessage(message) {
    if (message.startsWith("color/")) return;
    log(`page told the app: ${message}`);
    if (message === "ad" && options().skipAds !== false) {
      log("app: reloading the page");
      setTimeout(() => location.reload(), 500);
    }
  },
}) } };

show();
