// The phone-app look on top of Spotify's desktop player: tab bar, mini player, full-screen
// player and account menu. Spotify's own controls stay in the page, invisible, and ours
// click them. Nothing reloads the page, so music keeps playing. skin.css does the layout.
(() => {
  // The mobile site has its own layout.
  if (/Mobile|Android/.test(navigator.userAgent) || window.swSkin) return;
  window.swSkin = true;
  // With no signal the app shows a page of its own, which this draws from what is on the phone.
  const OFFLINE = location.protocol === "moz-extension:";

  const html = document.documentElement;
  const $ = (selector, from = document) => from.querySelector(selector);
  const id = (name, from) => $(`[data-testid="${name}"]`, from);
  // The line to the app. Not a link: following one makes Spotify think the page is closing,
  // and it then drops off Spotify Connect.
  const port = browser.runtime.connectNative("sockify");
  const app = (message) => port.postMessage(message);

  const stroke = (d) => `<svg viewBox="0 0 24 24"><path d="${d}"/></svg>`;
  const solid = (d) => `<svg class="fill" viewBox="0 0 24 24"><path d="${d}"/></svg>`;
  const icons = {
    home: stroke("M3 11l9-8 9 8v10h-6v-6H9v6H3z"),
    search: stroke("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM16 16l5 5"),
    library: stroke("M4 3v18M10 3v18M15 5l5 15"),
    create: stroke("M12 4v16M4 12h16"),
    play: solid("M7 4l14 8-14 8z"),
    pause: solid("M6 4h4v16H6zM14 4h4v16h-4z"),
    prev: solid("M5 4h2v7l12-7v16L7 13v7H5z"),
    next: solid("M19 4h-2v7L5 4v16l12-7v7h2z"),
    shuffle: stroke("M3 7h3l10 10h5M3 17h3L16 7h5M18 4l3 3-3 3M18 14l3 3-3 3"),
    repeat: stroke("M17 4l3 3-3 3M20 7H8a4 4 0 0 0-4 4M7 20l-3-3 3-3M4 17h12a4 4 0 0 0 4-4"),
    add: stroke("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 8v8M8 12h8"),
    added: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="11" fill="#1ed760" stroke="none"/><path d="M7 12.500l3.500 3.500L17 9" stroke="#000"/></svg>',
    device: stroke("M4 17v-5a8 8 0 0 1 16 0v5M4 14h3v6H4zM17 14h3v6h-3z"),
    queue: stroke("M5 5h14v4H5zM4 14h16M4 19h16"),
    share: stroke("M18 5a2 2 0 1 0 .1 0M6 12a2 2 0 1 0 .1 0M18 19a2 2 0 1 0 .1 0M8 11l8-5M8 13l8 5"),
    down: stroke("M5 8l7 8 7-8"),
    back: stroke("M20 12H4M11 5l-7 7 7 7"),
    more: solid("M12 3a2 2 0 1 0 .1 0M12 10a2 2 0 1 0 .1 0M12 17a2 2 0 1 0 .1 0"),
    clock: stroke("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM12 7v5l4 2"),
    bell: stroke("M4 10v4h4l9 5V5l-9 5zM20 9v6"),
    gear: stroke("M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M5 19l2-2M17 7l2-2"),
    local: stroke("M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2"),
    note: stroke("M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"),
    people: stroke("M9 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM2 21c0-4 3-6 7-6s7 2 7 6M16 4a4 4 0 0 1 0 8M18 15c3 1 4 3 4 6"),
  };

  function el(tag, className, ...children) {
    const node = document.createElement(tag);
    node.className = className;
    node.append(...children);
    return node;
  }
  function icon(name) {
    const span = el("span", "sw-icon");
    span.innerHTML = icons[name]; // Static strings from above only.
    span.dataset.icon = name;
    return span;
  }
  function setIcon(node, name) {
    if (node.dataset.icon !== name) {
      node.innerHTML = icons[name];
      node.dataset.icon = name;
    }
  }
  function button(className, label, run, ...children) {
    const node = el("button", className, ...children);
    node.setAttribute("aria-label", label);
    node.addEventListener("click", (event) => {
      event.stopPropagation();
      run();
    });
    return node;
  }
  function setText(node, text) {
    if (node.textContent !== text) node.textContent = text;
  }
  // A line of text that scrolls sideways when it does not fit.
  function marquee(className) {
    const node = el("div", "sw-marquee " + className, el("span", ""));
    node.set = (text) => {
      if (node.dataset.text === text) return;
      const span = node.firstChild;
      node.classList.remove("sw-scroll");
      if (span.textContent !== text) span.textContent = text;
      // Nothing can be measured while hidden, so look again on the next pass.
      if (!node.clientWidth) return;
      node.dataset.text = text;
      if (span.scrollWidth <= node.clientWidth) return;
      span.textContent = `${text}     ${text}     `;
      span.style.animationDuration = `${text.length / 3 + 4}s`;
      node.classList.add("sw-scroll");
    };
    return node;
  }

  function go(path) {
    if (location.pathname === path) return;
    under = null;
    history.pushState(null, "", path);
    dispatchEvent(new PopStateEvent("popstate"));
  }

  // ---- Spotify's own controls -------------------------------------------------------
  const spotify = {
    widget: () => id("now-playing-widget-v2"),
    play: () => {
      if (local.active) { local.playing = !local.playing; local.at = performance.now(); showPlaying(local.playing); app("local/toggle"); return; }
      const control = id("control-button-playpause");
      if (!control || control.disabled) return;
      // Show the change at once; Spotify can take a second to report it.
      expected = { playing: control.getAttribute("aria-label") !== "Pause", until: Date.now() + 2500 };
      control.click();
      showPlaying(expected.playing);
    },
    prev: () => (local.active ? app("local/previous") : id("control-button-skip-back")?.click()),
    next: () => (local.active ? app("local/next") : id("control-button-skip-forward")?.click()),
    repeat: () => id("control-button-repeat")?.click(),
    shuffleButton: () => id("general-controls")?.querySelector("button"),
    shuffle: () => spotify.shuffleButton()?.click(),
    addButton: () => spotify.widget()?.querySelector("button[aria-checked]"),
    add: () => spotify.addButton()?.click(),
    device: () => $('[data-testid="now-playing-bar"] button[aria-label*="device" i]'),
    // The same menu a right click on the song would open.
    menu: () => id("context-item-link")?.dispatchEvent(new MouseEvent("contextmenu",
      { bubbles: true, cancelable: true, clientX: innerWidth - 40, clientY: 60 })),
  };

  // What the play buttons should show while Spotify catches up with a tap.
  let expected = null;
  function showPlaying(playing) {
    setIcon(miniPlay.firstChild, playing ? "pause" : "play");
    setIcon(play.firstChild, playing ? "pause" : "play");
  }

  // ---- Tabs -------------------------------------------------------------------------
  let tab = "home";
  let page = "home";
  function setPage(name) {
    page = name;
    if (name !== "other") tab = name;
    for (const p of ["home", "search", "library", "local", "other"]) html.classList.toggle("sw-" + p, p === name);
    for (const b of tabs.children) b.classList.toggle("sw-on", b.dataset.tab === tab);
  }
  function pageForPath() {
    if (OFFLINE) return "local";
    if (location.pathname === "/") return "home";
    return location.pathname.startsWith("/search") ? "search" : "other";
  }
  function openLibrary() {
    setPage("library");
    $('#Desktop_LeftSidebar_Id button[aria-label="Open Your Library"]')?.click();
  }

  // Spotify takes seconds to build a page, and nothing is drawn meanwhile. So draw our own
  // response first, with the old page dimmed, and only then ask for the new one.
  const afterDraw = (run) => requestAnimationFrame(() => setTimeout(run, 0));
  function turn(run) {
    html.classList.add("sw-loading");
    afterDraw(() => {
      run();
      afterDraw(() => html.classList.remove("sw-loading"));
    });
  }

  const tabs = el("nav", "sw-tabs");
  function addTab(name, label, run) {
    // Offline, each tab shows what is on the phone: Spotify itself is not there to open.
    if (OFFLINE && name === "create") return;
    // Offline only this phone's music is reachable: the rest waits for the connection.
    const locked = OFFLINE && name !== "local";
    if (locked) run = () => {};
    const b = button("", label, run, icon(name), el("span", "", label));
    b.dataset.tab = name;
    if (locked) { b.classList.add("sw-locked"); b.setAttribute("aria-disabled", "true"); }
    tabs.append(b);
  }
  addTab("home", "Home", () => {
    setPage("home");
    turn(() => { id("home-button")?.click(); go("/"); });
  });
  addTab("search", "Search", () => {
    setPage("search");
    turn(() => { go("/search"); id("search-input")?.focus(); });
  });
  addTab("library", "Your Library", openLibrary);
  addTab("local", "On device", () => {
    setPage("local");
    app("local/list");
  });
  addTab("create", "Create", () => {
    openLibrary();
    setTimeout(() => $('#Desktop_LeftSidebar_Id button[aria-label="Create"]')?.click(), 300);
  });

  // ---- Overlays ---------------------------------------------------------------------
  // Each gets a history entry, so that the phone's Back button closes it.
  const overlays = ["sw-full", "sw-drawer-open", "sw-queue", "sw-lyrics"];
  // The overlay Back returns to: the full player, when queue or lyrics were opened from it.
  let under = null;
  function open(name) {
    const current = overlays.find((other) => html.classList.contains(other));
    if (current === name) return;
    under = current === "sw-full" ? current : null;
    if (!current || under) history.pushState(history.state, "", location.href);
    html.classList.remove(...overlays);
    html.classList.add(name);
  }
  addEventListener("popstate", () => {
    if (html.classList.contains("sw-queue")) panelButton?.click();
    if (html.classList.contains("sw-lyrics")) id("lyrics-button")?.click();
    html.classList.remove(...overlays);
    if (under) html.classList.add(under);
    under = null;
  });

  let panelButton;
  function openPanel(control, title) {
    panelButton = control;
    if (!panelButton) return;
    panelTitle.textContent = title;
    open("sw-queue");
    if (panelButton.getAttribute("aria-pressed") !== "true" && panelButton.dataset.active !== "true") panelButton.click();
  }
  function openLyrics() {
    const lyrics = id("lyrics-button");
    if (!lyrics) return;
    panelTitle.textContent = "Lyrics";
    open("sw-lyrics");
    lyrics.click();
  }
  const panelTitle = el("span", "", "");
  const panelHead = el("div", "sw-panelhead", button("", "Close", () => history.back(), icon("down")), panelTitle);

  // ---- Mini player ------------------------------------------------------------------
  const miniArt = el("img", "");
  const miniText = marquee("sw-minitext");
  const miniAdd = button("", "Add to library", spotify.add, icon("add"));
  const miniPlay = button("", "Play or pause", spotify.play, icon("play"));
  const miniBar = el("i", "");
  const mini = el("div", "sw-mini", miniArt, miniText,
    button("", "Devices", () => openPanel(spotify.device(), "Devices"), icon("device")), miniAdd, miniPlay, el("div", "sw-line", miniBar));
  mini.addEventListener("click", () => open("sw-full"));

  // ---- Signed out -------------------------------------------------------------------
  // Spotify's own buttons are in the top bar we hide, so offer them here.
  const account = el("div", "sw-account",
    button("sw-signup", "Sign up", () => id("signup-button")?.click(), "Sign up"),
    button("sw-login", "Log in", () => id("login-button")?.click(), "Log in"));

  // ---- Full player ------------------------------------------------------------------
  const from = el("small", "", "");
  const fromName = el("b", "", "");
  const art = el("img", "sw-art");
  const title = marquee("sw-title");
  const artist = marquee("sw-artist");
  const lyricsText = el("span", "", "Show lyrics");
  const add = button("sw-add", "Add to library", spotify.add, icon("add"));
  const seek = el("input", "sw-seek");
  seek.type = "range";
  seek.max = 1000;
  let seeking = false;
  seek.addEventListener("input", () => { seeking = true; paint(seek.value / 1000); });
  seek.addEventListener("change", () => {
    if (length) seekTo((seek.value / 1000) * length);
    setTimeout(() => { seeking = false; }, 1500);
  });
  // Move Spotify's own progress bar: that works whichever device is playing, and before
  // this one has played anything. The engine's media controls only reach what plays here.
  function seekTo(seconds) {
    if (local.active) {
      local.position = seconds;
      local.at = performance.now();
      app("local/seek/" + Math.round(seconds));
      return;
    }
    const bar = $('[data-testid="playback-progressbar"] input');
    if (!bar) return;
    bar.step = 1;
    bar.value = Math.round(seconds * 1000);
    bar.dispatchEvent(new Event("input", { bubbles: true }));
    bar.dispatchEvent(new Event("change", { bubbles: true }));
  }
  const now = el("span", "", "0:00");
  const end = el("span", "", "0:00");
  const shuffle = button("sw-shuffle", "Shuffle", spotify.shuffle, icon("shuffle"));
  const repeat = button("sw-repeat", "Repeat", spotify.repeat, icon("repeat"));
  const play = button("sw-play", "Play or pause", spotify.play, icon("play"));
  const full = el("div", "sw-full-player",
    el("header", "",
      button("", "Close player", () => history.back(), icon("down")),
      el("div", "", from, fromName),
      button("", "More", spotify.menu, icon("more"))),
    art,
    el("div", "sw-song", el("div", "", title, artist), add),
    seek,
    el("div", "sw-times", now, end),
    el("div", "sw-controls", shuffle,
      button("", "Previous", spotify.prev, icon("prev")), play,
      button("", "Next", spotify.next, icon("next")), repeat),
    el("div", "sw-extras",
      button("", "Devices", () => openPanel(spotify.device(), "Devices"), icon("device")),
      button("sw-push", "Share", spotify.menu, icon("share")),
      button("", "Queue", () => openPanel(id("control-button-queue"), "Queue"), icon("queue"))),
    button("sw-lyricscard", "Lyrics", openLyrics, el("b", "", "Lyrics"), lyricsText));

  // ---- Account menu -----------------------------------------------------------------
  const drawerArt = el("span", "sw-face");
  const drawerName = el("b", "", "");
  const userName = () => id("user-widget-link")?.getAttribute("aria-label") || "";
  // Profile and friends have no address we know in advance, so go through Spotify's menu.
  function userMenu(label) {
    id("user-widget-link")?.click();
    setTimeout(() => {
      [...document.querySelectorAll('[role="menuitem"]')].find((m) => m.textContent.trim() === label)?.click();
    }, 300);
  }
  const drawer = el("div", "sw-drawer");
  function item(name, label, run) {
    drawer.append(button("", label, () => {
      html.classList.remove(...overlays);
      run();
    }, icon(name), el("span", "", label)));
  }
  drawer.append(button("sw-who", "View profile", () => {
    html.classList.remove(...overlays);
    userMenu("Profile");
  }, drawerArt, el("span", "", drawerName, el("small", "", "View profile"))));
  item("clock", "Recents", () => go("/recents"));
  item("bell", "Your Updates", () => id("whats-new-feed-button")?.click());
  item("people", "Friend activity", () => openPanel(id("friend-activity-button"), "Friend activity"));
  item("gear", "Settings and privacy", () => go("/preferences"));
  item("more", "App options", () => app("menu"));

  const avatar = button("sw-avatar", "Account", () => {
    drawerName.textContent = userName() || "Account";
    open("sw-drawer-open");
  });
  const shade = el("div", "sw-shade");
  shade.addEventListener("click", () => history.back());
  const back = button("sw-back", "Back", () => history.back(), icon("back"));

  // ---- Taps on Spotify's pages ------------------------------------------------------
  let allowMenu = false;
  let lastDots = null;
  addEventListener("click", (event) => {
    const target = event.target;
    if (!(target instanceof Element)) return;

    // The 3 dots on a song open a drawer in the app (download, delete, play) instead of the
    // desktop pop-up menu; its "More options" shows Spotify's own menu again.
    const dots = target.closest('[data-testid="tracklist-row"] button[data-testid="more-button"], [data-testid="tracklist-row"] button[aria-label^="More options"]');
    if (dots && !allowMenu) {
      event.preventDefault();
      event.stopPropagation();
      event.stopImmediatePropagation();
      const songRow = dots.closest('[data-testid="tracklist-row"]');
      lastDots = dots;
      port.postMessage({ songMenu: {
        t: $('[data-testid="internal-track-link"]', songRow)?.textContent || "",
        a: [...songRow.querySelectorAll('a[href^="/artist/"]')].map((a) => a.textContent).join(", "),
        c: songRow.querySelector('img[src^="https://i.scdn.co/"]')?.src || "",
      } });
      return;
    }

    // A song that is also on the phone plays from there, as if it were downloaded.
    const trackRow = target.closest('[data-testid="tracklist-row"]');
    const pressed = target.closest("button");
    if (trackRow && localSongs.length && !target.closest("input")
        && (!pressed || /^Play/.test(pressed.getAttribute("aria-label") || ""))) {
      const mine = matchLocal(trackRow);
      if (mine >= 0) {
        const rows = [...(trackRow.closest("#main-view") || document).querySelectorAll('[data-testid="tracklist-row"]')];
        const queue = [mine];
        for (const row of rows.slice(rows.indexOf(trackRow) + 1)) {
          const other = matchLocal(row);
          if (other >= 0 && !queue.includes(other)) queue.push(other);
        }
        event.preventDefault();
        event.stopPropagation();
        app("local/queue/" + queue.join(","));
        return;
      }
    }

    // Remember what is being played from, for the top of the full player.
    if (target.closest('[data-testid="tracklist-row"], [data-testid="play-button"]')) {
      const heading = $('#main-view [data-testid="entityTitle"]');
      if (heading) localStorage.setItem("sw-from", heading.textContent);
    }

    // The desktop player needs a double click to play a song, and its titles are links.
    // A phone expects one tap anywhere on the row to play.
    const row = target.closest('[data-testid="tracklist-row"]');
    const rowPlay = row && $('button[aria-label^="Play"], button[aria-label^="Pause"]', row);
    if (rowPlay && !target.closest("button, input")) {
      event.preventDefault();
      event.stopPropagation();
      rowPlay.click();
      return;
    }

    // Tapping the playlist that is already open does not change the address.
    const entry = page === "library" && target.closest('#Desktop_LeftSidebar_Id [role="row"]');
    const current = location.pathname.split("/").pop();
    if (entry && current && entry.innerHTML.includes(current)) setPage("other");
  }, true);

  // ---- Keeping up with the page -----------------------------------------------------
  let length = 0;
  const toSeconds = (text) => (text || "").replace("-", "").split(":").reduce((a, b) => a * 60 + +b, 0);
  function paint(fraction) {
    const percent = `${fraction * 100}%`;
    seek.style.setProperty("--done", percent);
    miniBar.style.width = percent;
  }

  let shownArt = "";
  let pageArt = "";
  let songColor = [51, 51, 51];
  let pageColor = [18, 18, 18];
  let statusColor = "";
  function setArt(src) {
    if (!src || src === shownArt) return;
    shownArt = src;
    // Spotify's image codes: 4851 is the 64px cover, b273 the 640px one.
    miniArt.src = src;
    art.src = src.replace("ab67616d00004851", "ab67616d0000b273").replace("ab67616d00001e02", "ab67616d0000b273");
    sampleColor(src, (color) => {
      songColor = color;
      html.style.setProperty("--sw-color", `rgb(${color})`);
    });
  }
  // The manifest gives us access to Spotify's image host, so the pixels can be read.
  async function sampleColor(src, done) {
    try {
      const image = await createImageBitmap(await (await fetch(src)).blob());
      const canvas = el("canvas", "");
      canvas.width = canvas.height = 8;
      const context = canvas.getContext("2d");
      context.drawImage(image, 0, 0, 8, 8);
      const data = context.getImageData(0, 0, 8, 8).data;
      // Favour colourful pixels, then darken so that white text stays readable.
      const sum = [0, 0, 0];
      let total = 0;
      for (let i = 0; i < data.length; i += 4) {
        const rgb = [data[i], data[i + 1], data[i + 2]];
        const weight = (Math.max(...rgb) - Math.min(...rgb)) ** 2 + 1;
        rgb.forEach((c, j) => { sum[j] += c * weight; });
        total += weight;
      }
      const average = sum.map((c) => c / total);
      const scale = Math.min(1, 120 / Math.max(...average, 1));
      done(average.map((c) => Math.round(c * scale)));
    } catch (error) { html.dataset.swError = String(error); }
  }

  // The phone's status bar takes the colour of whatever is at the top of the screen.
  function colorStatusBar() {
    const header = page === "other" && $('#main-view [data-testid="entity-header"]');
    const cover = header && $("img", header);
    if (cover && cover.src !== pageArt) {
      pageArt = cover.src;
      sampleColor(cover.src, (color) => {
        pageColor = color;
        html.style.setProperty("--sw-page", `rgb(${color})`);
      });
    }
    const rgb = html.classList.contains("sw-full") ? songColor
      : html.classList.contains("sw-drawer-open") ? [31, 31, 31]
      : page === "local" ? LOCAL_COLOR
      : header ? pageColor : [18, 18, 18];
    const hex = rgb.map((c) => c.toString(16).padStart(2, "0")).join("");
    if (hex !== statusColor) {
      statusColor = hex;
      app("color/" + hex);
    }
  }

  // Spotify's panels are found by what they contain. React may drop a class we added,
  // so they are tagged again on every pass.
  function tag() {
    const grid = id("root")?.firstElementChild;
    if (!grid) return;
    let afterMain = false;
    for (const child of grid.children) {
      if (id("now-playing-bar", child)) child.classList.add("sw-npb");
      else if (child.id === "main-view") afterMain = true;
      else if (afterMain && child.id !== "lyrics-cinema") child.classList.add("sw-panel");
    }
    let box = id("search-input");
    while (box && box.parentElement?.id !== "global-nav-bar") box = box.parentElement;
    box?.classList.add("sw-searchbox");
  }

  // The app asks for the last song to be played here before it switches to Spotify.
  let wantPlay = false;
  let triedAt = 0;
  port.onMessage.addListener((message) => {
    if (message.command === "locallist") showSongs(message);
    if (message.command === "localcover") gotCover(message.key, message.art);
    if (message.command === "localstate") {
      Object.assign(local, message, { at: performance.now() });
      if (!message.active) local.index = -1;
      markPlaying();
      update();
    }
    if (message.command === "seek") seekTo(message.seconds);
    if (message.command === "rush") rushing = true;
    if (message.command === "spotifymenu") {
      allowMenu = true;
      lastDots?.click();
      allowMenu = false;
    }
    if (message.command === "swap") tell({ swap: message.on });
    if (message.command !== "play") return;
    wantPlay = true;
    triedAt = 0;
  });
  // While another device holds the playback, the play button only controls that device.
  const elsewhere = () => /Playing on /.test(id("now-playing-bar")?.parentElement.textContent || "");
  function takeOver() {
    spotify.device()?.click();
    setTimeout(() => {
      const mine = [...document.querySelectorAll("li, li *")].reverse()
        .find((e) => e.textContent.trim().endsWith("This web browser"));
      mine?.click();
      setTimeout(() => spotify.device()?.click(), 500);
    }, 1500);
  }
  function startHere(playing) {
    const control = id("control-button-playpause");
    if (!control || control.disabled) return;
    const away = elsewhere();
    if (!away && playing) {
      wantPlay = false;
    } else if (Date.now() - triedAt > 6000) {
      triedAt = Date.now();
      app(away ? "log/taking-over-from-other-device" : "log/pressing-play");
      if (away) takeOver();
      else control.click();
    }
  }

  // To adswap.js. The simulator has none.
  const tell = (message) => browser.runtime.sendMessage?.(message);

  // ---- Advertisements ---------------------------------------------------------------
  // Spotify names the page after what is playing: "Song \u2022 Artist", or an advertisement.
  // We fast-forward one, which works with the screen off. Failing that, the app reloads the
  // page, and we carry on from this note after.
  const AD_NOTE = "sw-ad";
  const note = JSON.parse(sessionStorage.getItem(AD_NOTE) || "null");
  // The song heard before the last reload.
  let reloadedAfter = note?.song;
  // Set while this page is the one that was reloaded and the music is not back yet.
  let resume = note && !note.done && Date.now() - note.at < 40000 ? note : null;
  if (resume) wantPlay = true;
  let song = "";
  let heardAt = 0;
  let backAt = 0;
  let onAd = false;
  // The app's answer that ads are to be skipped, and the players we have sped up.
  let rushing = false;
  const rushed = new Set();
  let adAt = 0;
  let reloadFor = null;
  let reported = false;

  function fastForward(ad) {
    if (!ad) {
      for (const player of rushed) player.playbackRate = 1;
      rushed.clear();
      return;
    }
    // "players" comes from background.js.
    for (const player of rushing && typeof players !== "undefined" ? players : []) {
      if (player.paused) continue;
      if (player.playbackRate !== 16) player.playbackRate = 16; // The most Firefox allows.
      rushed.add(player);
    }
    if (rushing && !reported && (rushed.size || Date.now() - adAt > 3000)) {
      reported = true;
      app(rushed.size ? "log/fast-forwarding-ad" : "log/found-nothing-to-fast-forward");
    }
  }

  // Said ahead of time by the queue, so that the app's answer is in before the ad starts.
  let warned = false;
  let readingQueue = false;
  function watchQueue() {
    if (typeof queue === "undefined") return; // From background.js.
    if (queue.read && !readingQueue) {
      readingQueue = true;
      app("log/reading-the-queue");
    }
    if (queue.adNext === warned) return;
    warned = queue.adNext;
    if (warned) {
      app("log/ad-comes-after-this-song");
      app("rush");
    }
  }
  // Do not leave a starting ad to the timer, which is slow with the screen off.
  if (typeof players !== "undefined") {
    playerStarted = () => setTimeout(() => update(), 100);
  }

  // How the swap for silence went, for the problem report; and stop it if the player sticks.
  let counted = false;
  let swaps = 0;
  let wasAd = false;
  function watchSwap(ad) {
    const ended = wasAd && !ad;
    wasAd = ad;
    if (!ad) {
      // A swapped advertisement can be over before the count below was asked for.
      if (ended && !counted) {
        tell({ count: true })?.then((count) => {
          app(count ? "log/swapped-ad-for-silence" : "log/ad-audio-was-not-swapped");
        });
      }
      counted = false;
      swaps = 0;
      return;
    }
    if (!counted && Date.now() - adAt > 3000) {
      counted = true;
      tell({ count: true })?.then((count) => {
        swaps = count;
        app(count ? "log/swapped-ad-for-silence" : "log/ad-audio-was-not-swapped");
      });
    }
    if (swaps && Date.now() - adAt > 15000) {
      swaps = 0;
      tell({ stalled: true });
      app("log/swap-stalled-so-stopped");
    }
  }

  function watchAds(playing) {
    watchQueue();
    // Give up if the music does not come back, or we would keep pressing play for ever.
    if (resume && Date.now() - resume.at > 40000) {
      resume = null;
      wantPlay = false;
      app("log/gave-up-on-play");
    }
    const title = document.title;
    const ad = title === "Advertisement" || title.startsWith("Spotify \u2013 Advertisement");
    if (!ad && title.includes(" \u2022 ")) {
      if (playing) {
        song = title;
        heardAt = Date.now();
      }
      if (resume && playing) {
        backAt ||= Date.now();
        // Give Spotify a moment, then move on if it came back on the song already heard.
        if (Date.now() - backAt > 1500) {
          if (title === resume.song) spotify.next();
          sessionStorage.setItem(AD_NOTE, JSON.stringify({ ...resume, done: true }));
          resume = null;
          app("resumed");
        }
      }
    }
    if (ad !== onAd) {
      onAd = ad;
      if (!ad) rushing = false;
      reported = false;
      adAt = Date.now();
      // Reloading is only for music that was playing here a moment ago. If no new song has
      // been heard since the last reload, the ad has come straight back: leave it, or we
      // would loop.
      reloadFor = ad && !elsewhere() && Date.now() - heardAt <= 8000 && song !== reloadedAfter
        ? song : null;
      if (ad) app("rush");
    }
    fastForward(ad);
    watchSwap(ad);
    // Still on the advertisement after all that time: fast-forwarding did not work.
    if (ad && reloadFor !== null && Date.now() - adAt > 8000) {
      reloadedAfter = reloadFor;
      sessionStorage.setItem(AD_NOTE, JSON.stringify({ song: reloadFor, at: Date.now() }));
      reloadFor = null;
      app("ad");
    }
  }

  // ---- Music on the phone -----------------------------------------------------------
  // The app plays the files. Here they look like any other playlist, and while one plays
  // the mini player and full player show it, with the same buttons.
  const LOCAL_COLOR = [31, 58, 46];
  const local = { active: false, playing: false, title: "", artist: "", art: "", position: 0,
    duration: 0, index: -1, at: 0 };
  const noArt = "data:image/svg+xml," + encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><rect width="24" height="24" fill="#282828"/>'
    + '<g fill="none" stroke="#b3b3b3" stroke-width="1.200" stroke-linecap="round" stroke-linejoin="round" transform="translate(6 6) scale(.5)">'
    + '<path d="M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM20 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z"/></g></svg>');

  const localSearch = document.createElement("input");
  localSearch.type = "search";
  localSearch.className = "sw-localsearch";
  localSearch.placeholder = "Search songs and playlists";
  localSearch.setAttribute("enterkeyhint", "search");
  let searchTimer = 0;
  localSearch.addEventListener("input", () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(() => drawLocal(), 120);
  });
  const localCount = el("small", "", "");
  const localRows = el("div", "sw-rows");
  const localPlay = button("sw-bigplay", "Play", () => {
    if (local.active && local.index >= 0) spotify.play();
    else app("local/play/0");
  }, icon("play"));
  const localHeading = el("h1", "", "On this device");
  const localHead = el("div", "sw-localhead",
    button("sw-backlist", "Back", () => { viewing = null; drawLocal(); }, icon("back")), localHeading, localCount);
  const localEmpty = el("div", "sw-localempty",
    el("b", "", "Your music, right here"),
    el("span", "", "Pick the folders your songs are in and they will play like everything else."),
    button("sw-signup", "Add a folder", () => app("local/folder"), "Add a folder"));
  localEmpty.style.display = "none";
  const localView = el("div", "sw-localpage", localHead,
    el("div", "sw-localbar", localPlay, button("sw-addfolder", "Add a folder", () => app("local/folder"), icon("create"))),
    localSearch, localRows, localEmpty);

  // Names compared loosely: case, accents, "(Remastered)" and the like do not matter.
  const plain = (text) => (text || "").toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "")
    .replace(/\(.*?\)|\[.*?\]/g, "").replace(/ - .*$/, "").replace(/[^a-z0-9]+/g, " ").trim();
  let localSongs = [];
  function setLocalSongs(songs) {
    localSongs = songs.map(([name, by]) => ({
      titles: new Set([plain(name), plain(name.split(" - ").slice(1).join(" - "))].filter(Boolean)),
      artists: by === "Unknown artist" ? null
        : by.split(/;|,|&|\/| feat\.? | x /i).map(plain).filter(Boolean),
    }));
  }
  function matchLocal(row) {
    const name = plain($('[data-testid="internal-track-link"]', row)?.textContent);
    if (!name) return -1;
    const by = [...row.querySelectorAll('a[href^="/artist/"]')].map((a) => plain(a.textContent));
    return localSongs.findIndex((song) => song.titles.has(name)
      && (!song.artists || song.artists.some((a) => by.some((b) => b === a || b.includes(a) || a.includes(b)))));
  }

  // Songs that are on the phone have a small downloaded mark by the artist, like Spotify's own.
  setInterval(() => {
    if (document.hidden || !localSongs.length) return;
    for (const row of document.querySelectorAll('#main-view [data-testid="tracklist-row"]')) {
      const have = matchLocal(row) >= 0;
      row.querySelectorAll('a[href^="/artist/"]').forEach((a, i) => a.classList.toggle("sw-dlfirst", have && i === 0));
    }
  }, 800);

  // What the app last said: the songs, and the playlists saved earlier. Looking at one
  // playlist swaps the songs for its own.
  let lastList = null;
  let viewing = null;
  const plural = (n, word) => `${n} ${word}${n === 1 ? "" : "s"}`;
  // Small covers, asked for from the app as rows come into view: they come from the phone itself,
  // so they show with no signal too.
  const covers = new Map();
  const asked = new Set();
  const coverWatch = new IntersectionObserver((entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      const img = entry.target;
      coverWatch.unobserve(img);
      const key = img.dataset.cover;
      if (covers.has(key)) {
        if (covers.get(key)) img.src = covers.get(key);
      } else if (!asked.has(key)) {
        asked.add(key);
        app("local/cover/" + key);
      }
    }
  }, { root: localView, rootMargin: "300px" });
  function gotCover(key, art) {
    covers.set(key, art);
    asked.delete(key);
    if (!art) return;
    for (const img of localRows.querySelectorAll("img.sw-cover")) if (img.dataset.cover === key) img.src = art;
  }
  function songRow(name, by, run, index, cover) {
    const img = document.createElement("img");
    img.className = "sw-cover";
    img.alt = "";
    img.src = noArt;
    if (cover) {
      img.dataset.cover = cover;
      coverWatch.observe(img);
    }
    const row = el("button", "sw-songrow" + (run ? "" : " sw-gone"), img,
      el("span", "", el("b", "", name), el("small", "", by)));
    if (index >= 0) row.dataset.song = index;
    if (run) row.addEventListener("click", run);
    return row;
  }
  function showSongs(message) {
    // Covers are found by the song's place in the list, which a changed list shuffles.
    if (!lastList || lastList.tracks !== message.tracks) {
      covers.clear();
      asked.clear();
    }
    lastList = message;
    const songs = JSON.parse(message.tracks);
    setLocalSongs(songs);
    drawLocal();
  }
  function drawLocal() {
    const message = lastList;
    if (!message) return;
    const songs = JSON.parse(message.tracks);
    const playlists = JSON.parse(message.playlists || "[]");
    const open = viewing && playlists.find((p) => p.id === viewing);
    if (viewing && !open) viewing = null;
    const rows = document.createDocumentFragment();
    localView.classList.toggle("sw-inlist", !!open);
    const norm = (text) => (text || "").toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "");
    const query = norm(localSearch.value).trim();
    const hit = (...parts) => !query || parts.some((part) => norm(part).includes(query));
    let shown = 0;
    if (open) {
      const have = open.songs.filter((s) => s[2] >= 0).length;
      localHeading.textContent = open.name;
      localCount.textContent = `${have} of ${plural(open.songs.length, "song")} on this phone`;
      localView.classList.remove("sw-nosongs");
      localEmpty.style.display = "none";
      // From a song on, as in a playlist.
      open.songs.forEach(([name, by, at], i) => {
        if (!hit(name, by)) return;
        const queue = () => open.songs.slice(i).map((s) => s[2]).filter((n, j, all) => n >= 0 && all.indexOf(n) === j);
        rows.append(songRow(name, at >= 0 ? by : `${by} · not on this phone`,
          at >= 0 ? () => app("local/queue/" + queue().join(",")) : null, at, at >= 0 ? "s-" + at : ""));
        shown++;
      });
    } else {
      const empty = !songs.length && !playlists.length;
      localHeading.textContent = OFFLINE ? "You're offline" : "On this device";
      localEmpty.style.display = empty && !message.scanning ? "" : "none";
      localCount.textContent = (OFFLINE ? "Showing what is on this phone  ·  " : "") + (!songs.length
        ? (message.scanning ? "Looking for songs" : "") : plural(songs.length, "song"));
      localView.classList.toggle("sw-nosongs", empty);
      const found = playlists.filter((p) => hit(p.name));
      if (found.length) {
        rows.append(el("h2", "sw-sub", "Playlists"));
        for (const p of found) {
          const have = p.songs.filter((s) => s[2] >= 0).length;
          rows.append(songRow(p.name, `${have} of ${plural(p.songs.length, "song")} on this phone`,
            () => { viewing = p.id; drawLocal(); localView.scrollTop = 0; }, -1, "p-" + p.id));
          shown++;
        }
      }
      const mine = [];
      songs.forEach(([name, by], i) => { if (hit(name, by)) mine.push([name, by, i]); });
      if (mine.length && playlists.length) rows.append(el("h2", "sw-sub", "Songs"));
      for (const [name, by, i] of mine) {
        rows.append(songRow(name, by, () => app("local/play/" + i), i, "s-" + i));
        shown++;
      }
    }
    if (query && !shown) rows.append(el("div", "sw-nomatch", `Nothing matches "${localSearch.value.trim()}"`));
    localRows.replaceChildren(rows);
    markPlaying();
  }
  function markPlaying() {
    localMarked?.classList.remove("sw-now");
    localMarked = local.active && local.index >= 0 ? localRows.querySelector(`[data-song="${local.index}"]`) : null;
    localMarked?.classList.add("sw-now");
    setIcon(localPlay.firstChild, local.active && local.playing ? "pause" : "play");
  }
  let localMarked = null;

  // ---- Saving playlists ---------------------------------------------------------------
  // What a playlist page shows is kept on the phone, for when there is no signal. Spotify only
  // draws the rows near the screen, so each is added as it is seen.
  const seen = {};
  let seenChanged = 0;
  function watchPlaylist() {
    const at = location.pathname.match(/^\/playlist\/([A-Za-z0-9]+)/);
    const id = at ? at[1] : location.pathname === "/collection/tracks" ? "liked" : null;
    if (!id) return;
    const name = id === "liked" ? "Liked Songs" : $('#main-view [data-testid="entityTitle"]')?.textContent.trim();
    // The page also lists recommended songs below, numbered from the top again, so only the
    // grid of the first row (the playlist itself) is read.
    const first = $('#main-view [data-testid="tracklist-row"]');
    const grid = first && (first.closest('[role="grid"]') || first.closest("[data-testid]:not([data-testid=\"tracklist-row\"])"));
    const rows = grid ? grid.querySelectorAll('[data-testid="tracklist-row"]') : [];
    if (!name || !rows.length) return;
    const mine = seen[id] ||= { id, name, total: 0, songs: new Map() };
    mine.name = name;
    mine.cover = [...document.querySelectorAll('#main-view img[src^="https://i.scdn.co/"]')]
      .find((img) => !img.closest('[data-testid="tracklist-row"]'))?.src || mine.cover || "";
    mine.total = +$('#main-view [aria-rowcount]')?.getAttribute("aria-rowcount") - 1 || 0;
    for (const row of rows) {
      const title = $('[data-testid="internal-track-link"]', row)?.textContent;
      const by = [...row.querySelectorAll('a[href^="/artist/"]')].map((a) => a.textContent).join(", ");
      const place = +(row.getAttribute("aria-rowindex") || row.closest("[aria-rowindex]")?.getAttribute("aria-rowindex"));
      if (!title || !place) continue;
      const cover = row.querySelector('img[src^="https://i.scdn.co/"]')?.src || "";
      const song = [place - 2, title, by, cover]; // The grid's header is its first row.
      const old = mine.songs.get(song[0]);
      if (!old || old[1] !== title || old[2] !== by || (cover && old[3] !== cover)) {
        mine.songs.set(song[0], song);
        mine.dirty = true;
        seenChanged = Date.now();
      }
    }
  }
  // The page's own Download button saves the playlist on the phone instead. Spotify draws only
  // the rows near the screen, so the list is scrolled through first to see every song.
  let downloading = false;
  function playlistId() {
    const at = location.pathname.match(/^\/playlist\/([A-Za-z0-9]+)/);
    return at ? at[1] : location.pathname === "/collection/tracks" ? "liked" : null;
  }
  function scroller() {
    for (let el = $('#main-view [data-testid="tracklist-row"]'); el; el = el.parentElement) {
      if (el.scrollHeight > el.clientHeight + 50 && /(auto|scroll)/.test(getComputedStyle(el).overflowY)) return el;
    }
    return null;
  }
  async function downloadThis() {
    const id = playlistId();
    if (!id || downloading) return;
    downloading = true;
    // The page scrolls itself to read every song; a box over it explains the movement.
    const looking = el("div", "sw-looking");
    looking.append(el("div", "sw-looking-bars"), el("strong", "", "Looking through this playlist"),
      el("span", "", "Finding every song to download"));
    for (let i = 0; i < 4; i++) looking.firstChild.append(el("i"));
    document.body.append(looking);
    try {
      const box = scroller();
      const top = box ? box.scrollTop : 0;
      if (box) {
        box.scrollTop = 0;
        for (let i = 0; i < 400; i++) {
          watchPlaylist();
          await new Promise((done) => setTimeout(done, 250));
          watchPlaylist();
          const before = box.scrollTop;
          box.scrollTop += box.clientHeight * 0.8;
          if (box.scrollTop === before) break;
        }
        box.scrollTop = top;
      }
      watchPlaylist();
      const mine = seen[id];
      if (mine) {
        mine.dirty = false;
        const songs = [...mine.songs.values()].map(([p, t, a, c]) => ({ p, t, a, c }));
        port.postMessage({ playlist: { id: mine.id, name: mine.name, cover: mine.cover, total: mine.total, songs } });
      }
      port.postMessage({ download: id });
    } finally {
      looking.classList.add("sw-out");
      setTimeout(() => looking.remove(), 300);
      downloading = false;
    }
  }
  document.addEventListener("click", (event) => {
    const button = event.target.closest?.('[data-testid="action-bar-row"] button[aria-label="Download"]');
    if (!button || !playlistId()) return;
    event.preventDefault();
    event.stopPropagation();
    event.stopImmediatePropagation();
    downloadThis();
  }, true);
  // Said once the page has been still for a moment.
  setInterval(() => {
    if (!seenChanged || Date.now() - seenChanged < 2000) return;
    seenChanged = 0;
    for (const mine of Object.values(seen)) {
      if (!mine.dirty) continue;
      mine.dirty = false;
      // Objects, not arrays of arrays: the app never receives a message with those.
      const songs = [...mine.songs.values()].map(([p, t, a, c]) => ({ p, t, a, c }));
      port.postMessage({ playlist: { id: mine.id, name: mine.name, cover: mine.cover, total: mine.total, songs } });
    }
  }, 1000);

  // The mini player and full player, drawn from what the app says about the song.
  function showLocalSong() {
    html.classList.add("sw-local-on", "sw-playing");
    title.set(local.title);
    artist.set(local.artist);
    miniText.set(`${local.title} • ${local.artist}`);
    setArt(local.art || noArt);
    if (!local.art && songColor.join() !== LOCAL_COLOR.join()) {
      songColor = LOCAL_COLOR;
      html.style.setProperty("--sw-color", `rgb(${LOCAL_COLOR})`);
    }
    showPlaying(local.playing);
    setText(from, "Playing from");
    setText(fromName, "On this device");
    length = local.duration;
    const position = Math.min(local.duration || Infinity,
      local.position + (local.playing ? (performance.now() - local.at) / 1000 : 0));
    if (!seeking && length) {
      const fraction = Math.min(1, position / length);
      seek.value = Math.round(fraction * 1000);
      paint(fraction);
      setText(now, clock(position));
      setText(end, clock(length));
    }
  }
  const clock = (s) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}`;

  let lastPath = location.pathname;
  let ready = false;
  let signedIn = false;
  let warmed = false;
  function update() {
    if (!id("now-playing-bar") && !$("#Desktop_LeftSidebar_Id")) return;
    if (!tabs.isConnected) {
      document.body.append(tabs, localView, mini, full, avatar, back, panelHead, shade, drawer, account);
      html.classList.add("sw");
      setPage(pageForPath());
    }
    html.classList.toggle("sw-liked", location.pathname === "/collection/tracks");
    watchPlaylist();
    // Lets the app hide its own menu button, since our menu has "App options".
    if (!ready) {
      ready = true;
      app("ready");
      app("local/list");
    }
    if (!signedIn && id("user-widget-link")) {
      signedIn = true;
      app("signedin");
    }
    {
      colorStatusBar();
      // Spotify builds the library list when first opened. Do that now, out of sight.
      html.classList.toggle("sw-signedout", !!id("login-button"));
      if (!warmed && signedIn) {
        warmed = true;
        $('#Desktop_LeftSidebar_Id button[aria-label="Open Your Library"]')?.click();
      }
    }
    tag();
    if (location.pathname !== lastPath) {
      lastPath = location.pathname;
      setPage(pageForPath());
    }

    const face = $('[data-testid="user-widget-link"] img');
    const picture = face ? `url("${face.src}")` : "";
    if (avatar.style.backgroundImage !== picture) {
      avatar.style.backgroundImage = drawerArt.style.backgroundImage = picture;
    }
    setText(avatar, face ? "" : userName().slice(0, 1));

    if (local.active) {
      showLocalSong();
      return;
    }
    html.classList.remove("sw-local-on");
    watchAds(id("control-button-playpause")?.getAttribute("aria-label") === "Pause");
    // A reloaded page may show no song until asked to play.
    if (wantPlay && !id("context-item-link")) startHere(false);

    const link = id("context-item-link");
    html.classList.toggle("sw-playing", !!link);
    if (!link) return;
    const songName = link.textContent;
    const artists = id("now-playing-widget-v2-byline")?.textContent || "";
    title.set(songName);
    artist.set(artists);
    miniText.set(`${songName} • ${artists}`);
    setArt(spotify.widget()?.querySelector("img")?.src);

    const playing = id("control-button-playpause")?.getAttribute("aria-label") === "Pause";
    if (wantPlay) startHere(playing);
    if (expected && (expected.playing === playing || Date.now() > expected.until)) expected = null;
    showPlaying(expected ? expected.playing : playing);
    const added = spotify.addButton()?.getAttribute("aria-checked") === "true";
    setIcon(miniAdd.firstChild, added ? "added" : "add");
    setIcon(add.firstChild, added ? "added" : "add");
    shuffle.classList.toggle("sw-active", spotify.shuffleButton()?.getAttribute("aria-checked") === "true"
      || /disable/i.test(spotify.shuffleButton()?.getAttribute("aria-label") || ""));
    repeat.classList.toggle("sw-active", id("control-button-repeat")?.getAttribute("aria-checked") !== "false");

    setText(from, localStorage.getItem("sw-from") ? "Playing from" : "");
    setText(fromName, localStorage.getItem("sw-from") || "Now playing");

    // Spotify only has the words loaded while its "now playing" panel is.
    const lines = [...document.querySelectorAll('[data-testid="lyrics-npv-section"] [data-testid="lyrics-line"]')];
    const words = lines.map((line) => line.textContent.trim()).filter(Boolean);
    setText(lyricsText, words.slice(0, 4).join("\n") || "Show lyrics");

    const position = id("playback-position")?.textContent;
    length = toSeconds(id("playback-duration")?.textContent);
    if (!seeking && length) {
      const fraction = Math.min(1, toSeconds(position) / length);
      seek.value = Math.round(fraction * 1000);
      paint(fraction);
      setText(now, position);
      setText(end, id("playback-duration").textContent);
    }
  }
  // Spotify's controls report a change the moment they make it, so do not wait for the timer.
  let watched = null;
  let queued = false;
  const changes = new MutationObserver(() => {
    if (queued) return;
    queued = true;
    setTimeout(() => {
      queued = false;
      update();
    }, 30);
  });
  function watchBar() {
    const bar = id("now-playing-bar");
    if (!bar || bar === watched) return;
    watched = bar;
    changes.disconnect();
    changes.observe(bar, { subtree: true, childList: true,
      attributes: true, attributeFilter: ["aria-label", "aria-checked", "src"] });
  }
  setInterval(() => {
    watchBar();
    update();
  }, 500);
  // ---- Loading and pop-ups ---------------------------------------------------------------
  // Tells the app when the page has real content, so its loading screen can fade out.
  (() => {
    if (OFFLINE) { app("content"); return; }
    const waited = Date.now();
    const check = setInterval(() => {
      // No connection and the page came from the cache: the app shows its own offline page.
      if (!navigator.onLine && Date.now() - waited > 4000) {
        clearInterval(check);
        app("offline");
        return;
      }
      if (document.querySelectorAll("#main-view a[href]").length >= 6 || Date.now() - waited > 20000) {
        clearInterval(check);
        app("content");
      }
    }, 300);
  })();

  // Spotify's Premium offers cover the page, and on a phone their close button can be off the
  // screen. They are hidden as soon as they appear.
  (() => {
    const gone = new WeakSet();
    setInterval(() => {
      for (const box of document.querySelectorAll('[role="dialog"], [aria-modal="true"]')) {
        if (gone.has(box) || !/premium/i.test(box.textContent)) continue;
        gone.add(box);
        // The dim layer is a parent or neighbour of the box: hide the whole overlay.
        let top = box;
        while (top.parentElement && top.parentElement !== document.body
            && !top.parentElement.querySelector("#main-view")) top = top.parentElement;
        top.style.setProperty("display", "none", "important");
        document.body.style.removeProperty("overflow");
        document.body.style.removeProperty("pointer-events");
      }
    }, 500);
  })();

  // Offline page: go back to Spotify as soon as there is a connection again.
  if (OFFLINE) {
    const back = () => app("online");
    addEventListener("online", back);
    setInterval(() => {
      fetch("https://open.spotify.com/robots.txt", { mode: "no-cors", cache: "no-store" }).then(back, () => {});
    }, 8000);
  }
})();
