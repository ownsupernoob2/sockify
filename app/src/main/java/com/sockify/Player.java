package com.sockify;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.MediaSession;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebRequestError;
import org.mozilla.geckoview.WebExtensionController;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The browser page and its playback state. It lives for the whole process, not for the
 * activity, so closing the screen does not touch the page that is playing.
 */
final class Player {
    private static final String TAG = "Sockify";
    private static final String DEFAULTS = "defaults";
    static final String HOME = "https://open.spotify.com/";
    private static final String TWEAKS = "resource://android/assets/extensions/tweaks/";
    private static final String TWEAKS_ID = "tweaks@sockify";

    interface Listener {
        void onPlaybackChanged();
    }

    private static Player instance;

    final GeckoRuntime runtime;
    final GeckoSession session;
    /** Music files on the phone. While it is active, the web page is paused. */
    final LocalPlayer local;
    private final Context app;
    private final SharedPreferences prefs;

    MediaSession media;
    boolean playing;
    String title = "";
    String artist = "";
    String album = "";
    Bitmap art;
    double position;
    /** When "position" was true, on the SystemClock.elapsedRealtime() clock. */
    long positionAt;
    double duration;
    double rate = 1;
    boolean canGoBack;
    /** We sent the user to Spotify, so ask what they want when they come back. */
    boolean handedOff;
    /** Set by the activity while it can be seen. */
    boolean onScreen;

    Listener listener;

    /** True while the page shows our phone look, which has its own way into the app menu. */
    boolean skinned;
    /** Set by the activity: showMenu opens the app menu, skinChanged follows "skinned". */
    Runnable showMenu;
    Runnable skinChanged;
    /** Set by the activity: the session was closed and opened again. */
    Runnable reopened;
    /** Status bar colour the page asks for, so it blends with what is under it. */
    int color = 0xFF121212;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebExtension.Port page;
    /** The page the extension has for when there is no connection, once it is installed. */
    private String offlinePage;
    private Runnable whenPlaying;
    private final Runnable started = () -> {
        Runnable then = whenPlaying;
        cancelStart();
        if (then != null) then.run();
    };

    /**
     * Plays the last song here and then runs "then", for handing over to the Spotify app,
     * which only lists us as playing once there is something playing.
     */
    void startPlaying(Runnable then) {
        whenPlaying = then;
        // The mobile site has no script of ours to press play with.
        if (playing || !desktop()) started.run();
        else if (skinned) askPageToPlay();
        // Otherwise the page asks for it when it reports "ready".
    }

    boolean starting() {
        return whenPlaying != null;
    }

    void cancelStart() {
        whenPlaying = null;
        handler.removeCallbacks(started);
    }

    /** From the lock screen and notification: each goes to whichever player is in use. */
    void play() {
        if (local.active) local.resume();
        else if (media != null) media.play();
    }

    void pause() {
        if (local.active) local.pause();
        else if (media != null) media.pause();
    }

    void next() {
        if (local.active) local.next();
        else if (media != null) media.nextTrack();
    }

    void previous() {
        if (local.active) local.previous();
        else if (media != null) media.previousTrack();
    }

    void seek(double seconds) {
        if (local.active) {
            local.seek(seconds);
        } else if (skinned && page != null) {
            try {
                page.postMessage(new JSONObject().put("command", "seek").put("seconds", seconds));
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        } else if (media != null) {
            media.seekTo(seconds, false);
        }
    }

    private void askPageToPlay() {
        if (page == null) return;
        try {
            page.postMessage(new JSONObject().put("command", "play"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Set by the activity: the page could not be loaded, so list the saved playlists. */
    Runnable offline;

    /** Set by the activity: opens Android's folder picker for local music. */
    Runnable pickFolder;

    /** Sends the page a message, if it is there to receive it. */
    void tellPage(JSONObject message) {
        if (page != null) page.postMessage(message);
    }

    /** Set by the activity: the page has drawn its first real content. */
    Runnable contentReady;

    /** Set by the activity: the page's Download button was pressed, with the playlist's id. */
    java.util.function.Consumer<String> downloadRequested;

    /** Set by the activity: the 3 dots of a song row were pressed; {t, a, c}. */
    java.util.function.Consumer<JSONObject> songMenuRequested;

    /** Opens Spotify's own menu for the song whose 3 dots were pressed. */
    void openSpotifyMenu() {
        try {
            tellPage(new JSONObject().put("command", "spotifymenu"));
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Set by the activity: the user has signed in to Spotify. */
    Runnable signedIn;
    boolean isSignedIn;

    /** skin.js connects here when it starts. */
    private final WebExtension.MessageDelegate pageMessages = new WebExtension.MessageDelegate() {
        @Override
        public void onConnect(WebExtension.Port port) {
            page = port;
            port.setDelegate(new WebExtension.PortDelegate() {
                @Override
                public void onPortMessage(Object message, WebExtension.Port from) {
                    if (message instanceof String) message((String) message);
                    else if (message instanceof JSONObject) {
                        // A playlist the page is showing, to keep for when there is no signal.
                        JSONObject seen = (JSONObject) message;
                        if (seen.has("playlist")) {
                            SavedPlaylists.save(app, seen.optJSONObject("playlist"));
                            local.playlistsChanged();
                        }
                        if (seen.has("songMenu") && songMenuRequested != null) {
                            songMenuRequested.accept(seen.optJSONObject("songMenu"));
                        }
                        if (seen.has("download") && downloadRequested != null) {
                            downloadRequested.accept(seen.optString("download"));
                        }
                    }
                }

                @Override
                public void onDisconnect(WebExtension.Port from) {
                    if (page == from) page = null;
                }
            });
        }
    };

    private void setSkinned(boolean on) {
        skinned = on;
        if (skinChanged != null) skinChanged.run();
    }

    static Player get(Context context) {
        if (instance == null) instance = new Player(context.getApplicationContext());
        return instance;
    }

    private Player(Context context) {
        app = context;
        prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE);
        local = new LocalPlayer(this, app);
        EventLog.add(app, "app started");

        runtime = GeckoRuntime.create(app, new GeckoRuntimeSettings.Builder()
                .consoleOutput(false)
                .configFilePath(engineConfig())
                .build());
        runtime.getWebExtensionController().setPromptDelegate(new InstallPrompt());

        session = new GeckoSession(new GeckoSessionSettings.Builder()
                .suspendMediaWhenInactive(false)
                .userAgentMode(userAgentMode())
                .viewportMode(viewportMode())
                .build());
        session.setPermissionDelegate(new Permissions());
        session.setNavigationDelegate(new Navigation());
        session.setMediaSessionDelegate(new Media());
        session.setContentDelegate(new Titles());
        session.open(runtime);
        session.setActive(true);
        session.setPriorityHint(GeckoSession.PRIORITY_HIGH);
        // Load the page only once the tweaks are installed, or its first load misses them.
        runtime.getWebExtensionController().ensureBuiltIn(TWEAKS, TWEAKS_ID).accept(
                ext -> {
                    session.getWebExtensionController().setMessageDelegate(ext, pageMessages, "sockify");
                    if (ext.metaData != null && ext.metaData.baseUrl != null) {
                        offlinePage = ext.metaData.baseUrl + "offline.html";
                    }
                    installDefaults(newDefaults(), 0);
                },
                e -> {
                    Log.e(TAG, "Built-in tweaks failed to load", e);
                    installDefaults(newDefaults(), 0);
                });
    }

    /** Whether the phone has a working connection right now. */
    private boolean connected() {
        android.net.ConnectivityManager manager = app.getSystemService(android.net.ConnectivityManager.class);
        android.net.Network network = manager == null ? null : manager.getActiveNetwork();
        android.net.NetworkCapabilities caps = network == null ? null : manager.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** The shipped extensions that this phone has not been given yet. */
    private List<String> newDefaults() {
        Set<String> had = prefs.getStringSet("defaults", new HashSet<>());
        List<String> names = new ArrayList<>();
        try {
            for (String name : app.getAssets().list("")) {
                if (name.endsWith(".xpi") && !had.contains(name)) names.add(name);
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not list the default extensions", e);
        }
        return names;
    }

    /** Installs them one after another, then opens Spotify so its first load has them all. */
    private void installDefaults(List<String> names, int next) {
        if (next == names.size()) {
            session.loadUri(connected() || offlinePage == null ? HOME : offlinePage);
            return;
        }
        String name = names.get(next);
        File file = new File(new File(app.getCacheDir(), DEFAULTS), name);
        file.getParentFile().mkdirs();
        try (InputStream in = app.getAssets().open(name);
             OutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
        } catch (IOException e) {
            Log.e(TAG, "Could not unpack " + name, e);
            installDefaults(names, next + 1);
            return;
        }
        runtime.getWebExtensionController().install(Uri.fromFile(file).toString()).accept(
                extension -> {
                    Set<String> had = new HashSet<>(prefs.getStringSet("defaults", new HashSet<>()));
                    had.add(name);
                    prefs.edit().putStringSet("defaults", had).apply();
                    file.delete();
                    installDefaults(names, next + 1);
                },
                e -> {
                    // Tried again at the next start.
                    Log.e(TAG, "Could not install " + name, e);
                    file.delete();
                    installDefaults(names, next + 1);
                });
    }

    /** Engine preferences that have no setter. Returns the file's path. */
    private String engineConfig() {
        File file = new File(app.getFilesDir(), "geckoview-config.yaml");
        // Spotify's service worker fails to fetch cover art in this engine.
        try (FileWriter out = new FileWriter(file)) {
            // Fewer animations make the large desktop page lighter on a slow phone.
            out.write("prefs:\n  dom.serviceWorkers.enabled: false\n  ui.prefersReducedMotion: 1\n");
        } catch (IOException e) {
            Log.e(TAG, "Could not write the engine config", e);
        }
        return file.getAbsolutePath();
    }

    boolean desktop() {
        return prefs.getBoolean("desktop", true);
    }

    void setDesktop(boolean on) {
        prefs.edit().putBoolean("desktop", on).apply();
        session.getSettings().setUserAgentMode(userAgentMode());
        session.getSettings().setViewportMode(viewportMode());
        setSkinned(false);
        session.reload();
    }

    private int userAgentMode() {
        return desktop() ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                : GeckoSessionSettings.USER_AGENT_MODE_MOBILE;
    }

    private int viewportMode() {
        // The desktop player at phone width; the skin in the built-in extension reshapes it.
        return GeckoSessionSettings.VIEWPORT_MODE_MOBILE;
    }

    void changed() {
        if (listener != null) listener.onPlaybackChanged();
    }

    private class Permissions implements GeckoSession.PermissionDelegate {
        @Override
        public GeckoResult<Integer> onContentPermissionRequest(GeckoSession s, ContentPermission perm) {
            // Spotify needs DRM and autoplay; nothing else is granted.
            boolean wanted = perm.permission == PERMISSION_MEDIA_KEY_SYSTEM_ACCESS
                    || perm.permission == PERMISSION_AUTOPLAY_AUDIBLE
                    || perm.permission == PERMISSION_AUTOPLAY_INAUDIBLE
                    || perm.permission == PERMISSION_PERSISTENT_STORAGE;
            return GeckoResult.fromValue(wanted ? ContentPermission.VALUE_ALLOW
                    : ContentPermission.VALUE_DENY);
        }
    }

    private boolean adPlaying;
    private long adStartedAt;
    private boolean resuming;
    private final Runnable giveUpResume = this::endResume;

    /** True from reloading until the music is back, so the phone must stay awake. */
    boolean resuming() {
        return resuming;
    }

    private void endResume() {
        handler.removeCallbacks(giveUpResume);
        if (!resuming) return;
        resuming = false;
        changed();
    }

    /** For adswap.js, which the page passes this on to. */
    private void tellSkipAds() {
        if (page == null) return;
        try {
            page.postMessage(new JSONObject().put("command", "swap").put("on", skipAds()));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean skipAds() {
        return prefs.getBoolean("skipAds", true);
    }

    void setSkipAds(boolean on) {
        prefs.edit().putBoolean("skipAds", on).apply();
        tellSkipAds();
    }

    /**
     * skin.js asks for this when it could not fast-forward an advertisement, and presses play
     * on the new page.
     */
    private void reloadPastAd() {
        if (!skipAds()) return;
        // With the screen off or another app in front, a reloaded page can stay unfinished
        // until we are opened again, which leaves silence. Muting is all that is safe then.
        if (!onScreen) {
            EventLog.add(app, "not on screen, so muting the advertisement instead");
            return;
        }
        resuming = true;
        EventLog.add(app, "reloading past an advertisement");
        // First, so that the service keeps the phone awake while nothing plays.
        changed();
        setSkinned(false);
        // The browser stays muted across a reload, so unmute first. An ad that returns is muted again.
        if (adPlaying) countBreak();
        adPlaying = false;
        applyMute();
        handler.removeCallbacks(giveUpResume);
        handler.postDelayed(giveUpResume, 40000);
        session.reload();
    }

    /** An advertisement break has just ended, one way or another. */
    private void countBreak() {
        int seconds = (int) Math.round((SystemClock.elapsedRealtime() - adStartedAt) / 1000.0);
        AdStats.record(app, seconds, skipAds(), muteAds());
    }

    private class Navigation implements GeckoSession.NavigationDelegate {
        @Override
        public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest request) {
            Uri uri = Uri.parse(request.uri);
            // Blocks "open in app" links such as spotify: and intent:.
            if (!"https".equals(uri.getScheme()) && !"about".equals(uri.getScheme())
                    && !"moz-extension".equals(uri.getScheme())) {
                return GeckoResult.deny();
            }
            if (request.target == TARGET_WINDOW_NEW) {
                // There is one page only, so sign-in pop-ups open in it.
                if (isSpotifyOrSignIn(uri)) {
                    s.loadUri(request.uri);
                } else {
                    app.startActivity(new Intent(Intent.ACTION_VIEW, uri)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                }
                return GeckoResult.deny();
            }
            setSkinned(false);
            return GeckoResult.allow();
        }

        @Override
        public void onCanGoBack(GeckoSession s, boolean value) {
            canGoBack = value;
        }

        @Override
        public GeckoResult<String> onLoadError(GeckoSession s, String uri, WebRequestError error) {
            // No connection: show what is saved on the phone over the error page.
            if (uri != null && uri.startsWith("https://open.spotify.com")) {
                // The page of our own looks the same as over Spotify, from what is on the phone.
                if (offlinePage != null) return GeckoResult.fromValue(offlinePage);
                if (offline != null) offline.run();
            }
            return null;
        }
    }

    /** A request from skin.js, such as "color/aa2200". Anything unexpected is ignored. */
    private void message(String text) {
        String[] parts = text.split("/");
        if (parts.length == 2 && parts[0].equals("log") && parts[1].matches("[a-z-]{1,40}")) {
            EventLog.add(app, "page: " + parts[1]);
        } else if (parts[0].equals("local")) {
            local.fromPage(parts);
        } else if (parts[0].equals("ready")) {
            EventLog.add(app, "page: ready");
            setSkinned(true);
            local.sendState();
            tellSkipAds();
            if (starting()) askPageToPlay();
        } else if (parts[0].equals("rush")) {
            if (skipAds() && page != null) {
                try {
                    page.postMessage(new JSONObject().put("command", "rush"));
                } catch (JSONException e) {
                    throw new IllegalStateException(e);
                }
            }
        } else if (parts[0].equals("offline")) {
            // Spotify's page came from the cache and never filled in: show the one of our own.
            if (offlinePage != null && !connected()) session.loadUri(offlinePage);
        } else if (parts[0].equals("online")) {
            // The offline page saw a connection again.
            session.loadUri(HOME);
        } else if (parts[0].equals("content")) {
            if (contentReady != null) contentReady.run();
        } else if (parts[0].equals("ad")) {
            reloadPastAd();
        } else if (parts[0].equals("resumed")) {
            EventLog.add(app, "page: music back");
            endResume();
        } else if (parts[0].equals("signedin")) {
            isSignedIn = true;
            if (signedIn != null) signedIn.run();
        } else if (parts[0].equals("menu")) {
            if (showMenu != null) showMenu.run();
        } else if (parts.length == 2 && parts[0].equals("color") && parts[1].matches("[0-9a-f]{6}")) {
            color = 0xFF000000 | Integer.parseInt(parts[1], 16);
            if (skinChanged != null) skinChanged.run();
        }
    }

    private static boolean isSpotifyOrSignIn(Uri uri) {
        String host = uri.getHost();
        if (host == null) return false;
        for (String domain : new String[]{"spotify.com", "accounts.google.com", "facebook.com",
                "appleid.apple.com"}) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }

    boolean muteAds() {
        return prefs.getBoolean("muteAds", true);
    }

    void setMuteAds(boolean on) {
        prefs.edit().putBoolean("muteAds", on).apply();
        applyMute();
    }

    /** Silences the page from outside, as muting a browser tab does; Spotify's volume is untouched. */
    private void applyMute() {
        if (media != null) media.muteAudio(adPlaying && muteAds());
    }

    /**
     * Android may kill the page's process to get memory back, and it can crash. Either leaves
     * the session closed, with nothing able to play, until it is opened again.
     */
    private void revive(String why) {
        EventLog.add(app, why + ", so opening it again");
        media = null;
        playing = false;
        adPlaying = false;
        page = null;
        endResume();
        setSkinned(false);
        changed();
        session.open(runtime);
        session.setActive(true);
        session.setPriorityHint(GeckoSession.PRIORITY_HIGH);
        session.loadUri(HOME);
        if (reopened != null) reopened.run();
    }

    /** Spotify names the page after what is playing, and says so when that is an advertisement. */
    private class Titles implements GeckoSession.ContentDelegate {
        @Override
        public void onCrash(GeckoSession s) {
            revive("the page crashed");
        }

        @Override
        public void onKill(GeckoSession s) {
            revive("the system closed the page");
        }

        @Override
        public void onTitleChange(GeckoSession s, String title) {
            boolean ad = title != null && (title.equals("Advertisement")
                    || title.startsWith("Spotify \u2013 Advertisement"));
            if (ad == adPlaying) return;
            adPlaying = ad;
            if (ad) adStartedAt = SystemClock.elapsedRealtime();
            else countBreak();
            EventLog.add(app, ad ? "advertisement started" : "advertisement over");
            applyMute();
        }
    }

    private class Media implements MediaSession.Delegate {
        @Override
        public void onActivated(GeckoSession s, MediaSession m) {
            media = m;
        }

        @Override
        public void onDeactivated(GeckoSession s, MediaSession m) {
            media = null;
            if (local.active) return;
            EventLog.add(app, "media ended");
            playing = false;
            changed();
        }

        @Override
        public void onMetadata(GeckoSession s, MediaSession m, MediaSession.Metadata data) {
            media = m;
            if (local.active) return;
            title = data.title == null ? "" : data.title;
            artist = data.artist == null ? "" : data.artist;
            album = data.album == null ? "" : data.album;
            art = null;
            changed();
            if (data.artwork != null) {
                String forTitle = title;
                data.artwork.getBitmap(512).accept(bitmap -> {
                    // The track may have changed while the cover was downloading.
                    if (forTitle.equals(title)) {
                        art = bitmap;
                        changed();
                    }
                }, e -> Log.w(TAG, "No cover art", e));
            }
        }

        @Override
        public void onPlay(GeckoSession s, MediaSession m) {
            media = m;
            // The page is playing again, so the files stop.
            local.stop();
            applyMute();
            if (!playing) EventLog.add(app, "playing");
            playing = true;
            changed();
            if (starting()) {
                // A moment for Spotify's servers to hear that we are playing.
                handler.removeCallbacks(started);
                handler.postDelayed(started, 2000);
            }
        }

        @Override
        public void onPause(GeckoSession s, MediaSession m) {
            if (local.active) return;
            if (playing) EventLog.add(app, "paused");
            playing = false;
            changed();
        }

        @Override
        public void onStop(GeckoSession s, MediaSession m) {
            if (local.active) return;
            playing = false;
            changed();
        }

        @Override
        public void onPositionState(GeckoSession s, MediaSession m, MediaSession.PositionState state) {
            if (local.active) return;
            position = state.position;
            positionAt = SystemClock.elapsedRealtime();
            duration = state.duration;
            rate = state.playbackRate;
            changed();
        }
    }

    private static class InstallPrompt implements WebExtensionController.PromptDelegate {
        @Override
        public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                WebExtension extension, String[] permissions, String[] origins,
                String[] dataCollectionPermissions) {
            // The ones shipped with the app are not put to the user.
            String from = extension.metaData.downloadUrl;
            if (from != null && from.startsWith("file:") && from.contains("/cache/" + DEFAULTS + "/")) {
                return GeckoResult.fromValue(
                        new WebExtension.PermissionPromptResponse(true, false, false));
            }
            return MainActivity.confirmInstall(extension, permissions, origins);
        }
    }
}
