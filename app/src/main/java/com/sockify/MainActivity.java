package com.sockify;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static MainActivity current;
    private static boolean visible;
    private static Intent waitingUpdate;

    private Player player;
    private GeckoView view;
    private Panel panel;
    private static final int PICK_FOLDER = 7;
    private static final int PICK_DOWNLOADS = 8;
    private SavedPlaylists.Playlist waitingForFolder;
    private SavedPlaylists.Playlist openPlaylist;
    private DownloadPill pill;
    private LoadingView loading;
    private String[] waitingSong;
    private final SongDownloader.Listener downloadListener =
            () -> runOnUiThread(this::downloadChanged);
    private List<LocalLibrary.Track> songs = new ArrayList<>();
    private boolean scanning;
    private boolean onLocalPage;
    private int localLimit;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        player = Player.get(this);

        view = new GeckoView(this);
        view.setSession(player.session);

        TextView menu = new TextView(this);
        menu.setText("⋮");
        menu.setTextSize(22);
        menu.setTextColor(Color.WHITE);
        menu.setBackgroundColor(0x66000000);
        menu.setGravity(Gravity.CENTER);
        menu.setContentDescription("App menu");
        menu.setOnClickListener(v -> showMenu());

        FrameLayout root = new FrameLayout(this);
        root.addView(view);
        loading = new LoadingView(this);
        root.addView(loading);
        // If the page never says it has content (no signal, a changed page), do not hide it forever.
        loading.postDelayed(loading::finish, 15000);
        int size = (int) (32 * getResources().getDisplayMetrics().density);
        root.addView(menu, new FrameLayout.LayoutParams(size, size, Gravity.CENTER_VERTICAL | Gravity.END));
        buildPill(root);
        setContentView(root);

        player.showMenu = this::showMenu;
        player.pickFolder = this::pickFolder;
        player.offline = () -> {
            loading.finish();
            showOffline();
        };
        player.contentReady = () -> runOnUiThread(loading::finish);
        // The view goes on showing the dead page unless it is attached afresh.
        player.reopened = () -> {
            view.releaseSession();
            view.setSession(player.session);
        };
        player.skinChanged = () -> {
            menu.setVisibility(player.skinned ? View.GONE : View.VISIBLE);
            getWindow().setStatusBarColor(player.skinned ? player.color : Color.BLACK);
        };
        player.skinChanged.run();

        Intent service = new Intent(this, PlayerService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service);
        else startService(service);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        player.signedIn = this::defaultToSpotify;
        player.downloadRequested = (id) -> runOnUiThread(() -> downloadSaved(id));
        player.songMenuRequested = (song) -> runOnUiThread(
                () -> showSong(song.optString("t"), song.optString("a"), song.optString("c")));
        if (player.isSignedIn) defaultToSpotify();
        handoff = new HandoffScreen(this, root, new HandoffScreen.Choices() {
            @Override
            public void openSpotify() {
                goToSpotify();
            }

            @Override
            public void stay() {
                cancelHandOff();
                player.handedOff = false;
                handoff.hide();
            }

            @Override
            public void skipStepsFromNowOn() {
                settings().edit().putBoolean("skipSteps", true).apply();
            }

            @Override
            public void noticeRead() {
                settings().edit().putBoolean("sawNotice", true).apply();
                handoff.hide();
                if (autoSpotify()) startHandOff();
            }

            @Override
            public void account(String url) {
                settings().edit().putBoolean("sawNotice", true).apply();
                handoff.hide();
                player.session.loadUri(url);
            }
        });
        if (!sawNotice()) handoff.notice();
        else if (autoSpotify() && isIconTap(getIntent())) startHandOff();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Coming back by the icon: ask, rather than jump away again.
        if (sawNotice() && autoSpotify() && isIconTap(intent) && !player.starting()) handoff.ask();
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        player.onScreen = true;
        SongDownloader.addListener(downloadListener);
        updatePill();
        if (player.handedOff && sawNotice() && autoSpotify()) handoff.ask();
        // An update that finished downloading while we were away.
        if (waitingUpdate != null) {
            startActivity(waitingUpdate);
            waitingUpdate = null;
        }
        if (sawNotice()) Update.check(this, player.runtime, false);
    }

    /** Android does not let us open its install screen from the background. */
    static void confirmUpdate(Context context, Intent confirm) {
        if (visible) context.startActivity(confirm);
        else waitingUpdate = confirm;
    }

    private static boolean isIconTap(Intent intent) {
        return Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasCategory(Intent.CATEGORY_LAUNCHER);
    }

    private SharedPreferences settings() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    private boolean sawNotice() {
        return settings().getBoolean("sawNotice", false);
    }

    private boolean autoSpotify() {
        return settings().getBoolean("openSpotify", false) && spotifyApp() != null;
    }

    /** Opening the Spotify app is off until the user turns it on in the menu. */
    private void defaultToSpotify() {
        if (!settings().contains("openSpotify")) {
            settings().edit().putBoolean("openSpotify", false).apply();
        }
    }

    /**
     * Gets our player going before Spotify is opened to control it: Spotify only shows a
     * device that is connected, and starts on it if it is already playing.
     */
    private void startHandOff() {
        handoff.preparing();
        player.startPlaying(this::handOffReady);
        // With nothing to play we still carry on; the user can pick a song in Spotify.
        if (player.starting()) handler.postDelayed(giveUp, 25000);
    }

    private void handOffReady() {
        handler.removeCallbacks(giveUp);
        if (settings().getBoolean("skipSteps", false)) goToSpotify();
        else handoff.steps(player.title, player.artist);
    }

    private void goToSpotify() {
        Intent spotify = spotifyApp();
        if (spotify == null) return;
        // Asked from the return question while our music has stopped: start it first.
        if (handoff.asking() && !player.playing) {
            startHandOff();
            return;
        }
        handoff.hide();
        player.handedOff = true;
        startActivity(spotify);
    }

    private void cancelHandOff() {
        handler.removeCallbacks(giveUp);
        player.cancelStart();
    }

    @Override
    protected void onStop() {
        super.onStop();
        visible = false;
        player.onScreen = false;
        SongDownloader.removeListener(downloadListener);
        // The user went elsewhere; do not pull them into Spotify later.
        if (player.starting()) {
            cancelHandOff();
            handoff.hide();
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable giveUp = () -> {
        player.cancelStart();
        handOffReady();
    };
    private HandoffScreen handoff;

    private Intent spotifyApp() {
        return getPackageManager().getLaunchIntentForPackage("com.spotify.music");
    }

    @Override
    protected void onDestroy() {
        // Detach the view only. The page keeps running in Player.
        view.releaseSession();
        if (panel != null) panel.dismiss();
        player.showMenu = null;
        player.pickFolder = null;
        player.offline = null;
        player.reopened = null;
        player.skinChanged = null;
        player.contentReady = null;
        player.signedIn = null;
        player.downloadRequested = null;
        player.songMenuRequested = null;
        handler.removeCallbacks(giveUp);
        if (current == this) current = null;
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (handoff.shown()) {
            cancelHandOff();
            player.handedOff = false;
            handoff.hide();
            return;
        }
        if (player.canGoBack) player.session.goBack();
        else moveTaskToBack(true);
    }

    private void showMenu() {
        if (panel == null) panel = new Panel(this);
        SharedPreferences prefs = settings();
        panel.begin();
        panel.title("Sockify", "Version " + version());
        panel.summary(AdStats.read(this), () -> {
            panel.begin();
            panel.statistics(AdStats.read(this), this::showMenu);
        });

        panel.section("Music on this phone");
        panel.action("Saved playlists", "Download the songs you don't have yet",
                () -> showPlaylists(false));
        panel.action("Local music folders", localSummary(), () -> showLocal(200));

        panel.section("Ads");
        panel.toggle("Skip ads", "Gets past advertisements as quickly as it can",
                player.skipAds(), player::setSkipAds);
        panel.toggle("Mute ads", "Silences whatever is not skipped",
                player.muteAds(), player::setMuteAds);

        panel.section("Player");
        // Only offered on phones that can run the real app.
        if (spotifyApp() != null) {
            panel.toggle("Open Spotify on launch", "Use the Spotify app to pick music",
                    prefs.getBoolean("openSpotify", false), on -> {
                        prefs.edit().putBoolean("openSpotify", on).apply();
                        // Turning it on again also brings the instructions back.
                        if (on) prefs.edit().putBoolean("skipSteps", false).apply();
                    });
        }
        panel.toggle("App look", "Off shows Spotify's own mobile site", player.desktop(), on -> {
            panel.dismiss();
            player.setDesktop(on);
        });
        item("Reload", "If the player stops responding", () -> player.session.reload());

        panel.section("Extensions");
        item("Add extension", "From a Firefox add-on link", this::askForExtension);
        item("My extensions", null, this::listExtensions);

        panel.section("Help");
        item("Check for updates", null, () -> Update.check(this, player.runtime, true));
        item("Share problem report", null, this::shareReport);
        item("Quit", "Stops the music and closes Sockify", this::quit);
    }

    /** No connection: the playlists saved earlier, with the songs of each that are on the phone. */
    private void showOffline() {
        showPlaylists(true);
    }

    private void showPlaylists(boolean offline) {
        if (panel == null) panel = new Panel(this);
        onLocalPage = false;
        openPlaylist = null;
        List<SavedPlaylists.Playlist> all = SavedPlaylists.list(this);
        LocalMatch match = player.local.matcher();
        panel.begin();
        if (!offline) panel.back("Menu", this::showMenu);
        panel.title(offline ? "You're offline" : "Saved playlists",
                "Your playlists, with the songs that are on this phone");
        if (all.isEmpty()) {
            panel.note("Playlists you open in Sockify are saved, and will show here next time.");
        }
        List<Panel.Entry> entries = new ArrayList<>();
        for (SavedPlaylists.Playlist playlist : all) {
            int have = 0;
            String firstFile = null; // Until its own cover is kept, the first song of it on the phone.
            for (String[] song : playlist.songs) {
                int at = match.find(song[0], song[1]);
                if (at >= 0) {
                    have++;
                    if (firstFile == null) firstFile = player.local.songUri(at);
                }
            }
            String file = firstFile;
            entries.add(new Panel.Entry(playlist.name, have + " of " + playlist.songs.size() + " songs on this phone",
                    () -> {
                        String art = Thumbs.playlist(this, playlist.id);
                        if (art.isEmpty() && file != null) art = Thumbs.song(this, file);
                        return decodeCover(art);
                    }, () -> showSaved(playlist, offline)));
        }
        if (!entries.isEmpty()) panel.list("Search playlists", entries, 200);
        if (!offline) return;
        panel.section("Music on this phone");
        panel.action("All songs", localSummary(), () -> showLocal(200));
        panel.action("Try again", "Reload Spotify", () -> {
            panel.dismiss();
            player.session.reload();
        });
    }

    private android.graphics.Bitmap decodeCover(String data) {
        if (data == null || data.isEmpty()) return null;
        byte[] bytes = android.util.Base64.decode(data.substring(data.indexOf(',') + 1), android.util.Base64.DEFAULT);
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
    }

    /** The small cover of a file on the phone, read in the background. */
    private java.util.function.Supplier<android.graphics.Bitmap> coverOf(String uri) {
        return uri == null ? null : () -> decodeCover(Thumbs.song(this, uri));
    }

    private void showSaved(SavedPlaylists.Playlist playlist, boolean offline) {
        LocalMatch match = player.local.matcher();
        openPlaylist = playlist;
        panel.begin();
        panel.back("Playlists", () -> showPlaylists(offline));
        panel.title(playlist.name, "Only the songs on this phone can play");

        List<String[]> missing = new ArrayList<>();
        for (String[] song : playlist.songs) {
            if (match.find(song[0], song[1]) < 0) missing.add(song);
        }
        if (SongDownloader.isRunning()) {
            panel.note(SongDownloader.status());
        } else if (!missing.isEmpty() && !offline) {
            panel.action("Download " + missing.size() + " missing "
                            + (missing.size() == 1 ? "song" : "songs"),
                    SongDownloader.folder(this) == null ? "You'll choose where to save them first"
                            : "Looks them up on YouTube and saves them to your download folder",
                    () -> download(playlist, missing));
        } else if (!SongDownloader.status().isEmpty()) {
            panel.note(SongDownloader.status());
        }

        int shown = 0;
        List<Panel.Entry> entries = new ArrayList<>();
        for (int i = 0; i < playlist.songs.size(); i++) {
            String[] song = playlist.songs.get(i);
            int at = match.find(song[0], song[1]);
            if (at < 0) continue;
            shown++;
            int from = i;
            entries.add(new Panel.Entry(song[0], song[1], coverOf(player.local.songUri(at)), () -> {
                panel.dismiss();
                player.local.playSaved(playlist, from);
            }));
        }
        if (shown > 0) panel.list("Search this playlist", entries, 300);
        if (shown == 0) panel.note("None of these songs are on this phone.");
    }

    /** The page's Download button: save what of that playlist is not on the phone yet. */
    private void downloadSaved(String id) {
        for (SavedPlaylists.Playlist playlist : SavedPlaylists.list(this)) {
            if (!playlist.id.equals(id)) continue;
            LocalMatch match = player.local.matcher();
            List<String[]> missing = new ArrayList<>();
            for (String[] song : playlist.songs) {
                if (match.find(song[0], song[1]) < 0) missing.add(song);
            }
            if (SongDownloader.isRunning()) toast("Already downloading");
            else if (missing.isEmpty()) toast("All " + playlist.songs.size() + " songs are already on this phone");
            else download(playlist, missing);
            return;
        }
        toast("Could not read this playlist");
    }

    private void download(SavedPlaylists.Playlist playlist, List<String[]> missing) {
        if (SongDownloader.folder(this) == null) {
            waitingForFolder = playlist;
            toast("Choose a folder to save the songs in");
            pickDownloadFolder();
            return;
        }
        if (SongDownloader.start(this, playlist.id, missing)) {
            // The progress is shown in the pill at the top, not in the sheet.
            if (panel != null) panel.dismiss();
            updatePill();
        }
    }

    private void downloadChanged() {
        if (isFinishing()) return;
        updatePill();
        if (!SongDownloader.isRunning()) {
            LocalLibrary.addFolder(this, SongDownloader.folder(this));
            player.local.refresh();
            rescan();
            if (openPlaylist != null && panel != null && panel.isShowing()) {
                showSaved(openPlaylist, false);
            }
        }
    }

    /** The bar across the top while songs download; tap it to see the queue. */
    private void buildPill(FrameLayout root) {
        float density = getResources().getDisplayMetrics().density;
        pill = new DownloadPill(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        params.setMargins((int) (12 * density), (int) (8 * density), (int) (12 * density), 0);
        root.addView(pill, params);
    }

    private void updatePill() {
        if (pill != null) pill.update();
    }

    /** The 3 dots on a song: a drawer with what can be done with it on this phone. */
    private void showSong(String title, String artists, String cover) {
        LocalMatch match = player.local.matcher();
        int at = match.find(title, artists);
        if (panel == null) panel = new Panel(this);
        openPlaylist = null;
        panel.begin();
        panel.title(title, artists);
        if (at >= 0) {
            panel.action("Play", "From this phone", () -> {
                panel.dismiss();
                player.local.playFound(title, artists);
            });
            panel.action("Delete from phone", "Removes the file; it stays in your Spotify playlist", () -> {
                panel.dismiss();
                if (player.local.deleteFound(title, artists)) toast("Deleted " + title);
                else toast("Could not delete " + title);
            });
        } else {
            panel.action("Download song", SongDownloader.folder(this) == null
                            ? "You'll choose where to save it first"
                            : "Looks it up on YouTube and saves it to your download folder",
                    () -> downloadSong(title, artists, cover));
        }
        panel.action("More options", "Spotify's own menu for this song", () -> {
            panel.dismiss();
            player.openSpotifyMenu();
        });
    }

    private void downloadSong(String title, String artists, String cover) {
        String[] song = {title, artists, cover};
        if (SongDownloader.folder(this) == null) {
            waitingSong = song;
            toast("Choose a folder to save the songs in");
            pickDownloadFolder();
            return;
        }
        List<String[]> one = new ArrayList<>();
        one.add(song);
        if (SongDownloader.start(this, "", one)) {
            if (panel != null) panel.dismiss();
            updatePill();
        }
    }

    private void pickDownloadFolder() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(pick, PICK_DOWNLOADS);
    }

    private String localSummary() {
        if (LocalLibrary.folders(this).isEmpty()) return "Play music files from your phone";
        int count = LocalLibrary.remembered(this).size();
        return count + (count == 1 ? " song" : " songs");
    }

    /** The page of files on the phone, with a way to add folders and play them. */
    private void showLocal(int limit) {
        if (panel == null) panel = new Panel(this);
        onLocalPage = true;
        localLimit = limit;
        songs = LocalLibrary.sortedRemembered(this);
        drawLocal();
        rescan();
    }

    private void drawLocal() {
        panel.begin();
        panel.back("Menu", () -> {
            onLocalPage = false;
            showMenu();
        });
        panel.title("Local music", songs.isEmpty() ? "Files on this phone"
                : songs.size() + (songs.size() == 1 ? " song" : " songs")
                + (scanning ? " \u00b7 looking for more" : ""));

        String now = player.local.current();
        if (now != null) {
            boolean on = player.local.playing();
            panel.action((on ? "Pause: " : "Play: ") + player.title, player.artist, () -> {
                player.local.toggle();
                drawLocal();
            });
        }
        panel.action("Add a folder", "Choose where your music is", () -> {
            panel.dismiss();
            pickFolder();
        });

        List<String> folders = LocalLibrary.folders(this);
        if (!folders.isEmpty()) panel.section("Folders");
        for (String folder : folders) {
            panel.action(folderName(folder), "Tap to remove from Sockify", () ->
                    new AlertDialog.Builder(this)
                            .setTitle("Remove " + folderName(folder) + "?")
                            .setMessage("Your files are not deleted. Sockify only stops listing them.")
                            .setPositiveButton("Remove", (d, w) -> {
                                LocalLibrary.removeFolder(this, folder);
                                player.local.refresh();
                                showLocal(localLimit);
                            })
                            .setNegativeButton("Cancel", null)
                            .show());
        }

        if (folders.isEmpty()) {
            panel.note("Add a folder and its songs will show up here, to play with the screen "
                    + "off like anything else in Sockify.");
        } else if (songs.isEmpty() && !scanning) {
            panel.note("No music files found in those folders.");
        } else if (!songs.isEmpty()) {
            panel.section("Songs");
            List<Panel.Entry> all = new ArrayList<>();
            for (int i = 0; i < songs.size(); i++) {
                int at = i;
                LocalLibrary.Track song = songs.get(i);
                all.add(new Panel.Entry(song.title, song.artist, coverOf(song.uri), () -> {
                    panel.dismiss();
                    onLocalPage = false;
                    player.local.play(songs, at);
                }));
            }
            panel.list("Search songs", all, 300);
        }
    }

    private void pickFolder() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(pick, PICK_FOLDER);
    }

    private String folderName(String folder) {
        // "primary:Music/Rock" becomes "Music/Rock".
        String id = android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(folder));
        int colon = id.indexOf(':');
        String name = colon >= 0 ? id.substring(colon + 1) : id;
        return name.isEmpty() ? "Phone storage" : name;
    }

    /** Looks for new files in the background, and redraws the page if there are any. */
    private void rescan() {
        if (scanning || LocalLibrary.folders(this).isEmpty()) return;
        scanning = true;
        new Thread(() -> {
            List<LocalLibrary.Track> found = LocalLibrary.scan(this);
            runOnUiThread(() -> {
                scanning = false;
                if (isFinishing()) return;
                boolean changed = found.size() != songs.size();
                songs = found;
                if (onLocalPage && panel != null && panel.isShowing()) {
                    if (changed || songs.isEmpty()) drawLocal();
                }
            });
        }, "local-scan").start();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_DOWNLOADS) {
            SavedPlaylists.Playlist playlist = waitingForFolder;
            String[] pendingSong = waitingSong;
            waitingForFolder = null;
            waitingSong = null;
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            Uri chosen = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(chosen,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) {
                toast("Android would not let Sockify save to that folder");
                return;
            }
            SongDownloader.setFolder(this, chosen);
            LocalLibrary.addFolder(this, chosen);
            if (pendingSong != null) downloadSong(pendingSong[0], pendingSong[1], pendingSong[2]);
            if (playlist != null) {
                LocalMatch match = player.local.matcher();
                List<String[]> missing = new ArrayList<>();
                for (String[] song : playlist.songs) {
                    if (match.find(song[0], song[1]) < 0) missing.add(song);
                }
                download(playlist, missing);
            }
            return;
        }
        if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            toast("Android would not let Sockify keep that folder");
            return;
        }
        LocalLibrary.addFolder(this, tree);
        player.local.refresh();
        // The page's own list is the place to see them; this one is for managing folders.
        if (!player.skinned) showLocal(200);
    }

    /** A menu row that closes the menu and then acts. */
    private void item(String name, String about, Runnable run) {
        panel.action(name, about, () -> {
            panel.dismiss();
            run.run();
        });
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private void shareReport() {
        new AlertDialog.Builder(this)
                .setTitle("Share problem report")
                .setMessage("Sockify keeps a short log on this phone: your phone model, and when "
                        + "music played, paused or showed an ad. No song names or account details. "
                        + "Nothing is sent unless you share it here.")
                .setPositiveButton("Share", (d, w) -> startActivity(Intent.createChooser(
                        new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, EventLog.report(this)), null)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void quit() {
        player.local.stop();
        startService(new Intent(this, PlayerService.class).setAction(PlayerService.QUIT));
        finishAndRemoveTask();
    }

    private void askForExtension() {
        EditText input = new EditText(this);
        input.setHint("addons.mozilla.org link");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Add a Firefox extension")
                .setView(input)
                .setPositiveButton("Add", (d, w) -> install(input.getText().toString().trim()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void install(String link) {
        // Only Mozilla's add-on store is accepted; it signs what it serves.
        Matcher page = Pattern.compile("^https://addons\\.mozilla\\.org/.*?/addon/([^/?#]+)")
                .matcher(link);
        if (!page.find()) {
            toast("Paste the extension's addons.mozilla.org page link");
            return;
        }
        String file = "https://addons.mozilla.org/firefox/downloads/latest/"
                + page.group(1) + "/latest.xpi";
        player.runtime.getWebExtensionController().install(file).accept(
                extension -> {
                    toast("Extension added");
                    player.session.reload();
                },
                error -> toast("Could not add it: " + error.getMessage()));
    }

    private void listExtensions() {
        player.runtime.getWebExtensionController().list().accept(all -> {
            List<WebExtension> added = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (WebExtension extension : all) {
                if (extension.isBuiltIn) continue;
                added.add(extension);
                names.add(extension.metaData.name);
            }
            if (added.isEmpty()) {
                toast("No extensions added yet");
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("My extensions")
                    .setItems(names.toArray(new String[0]), (d, i) -> manage(added.get(i)))
                    .show();
        });
    }

    private void manage(WebExtension extension) {
        String settings = extension.metaData.optionsPageUrl;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(extension.metaData.name)
                .setNegativeButton("Remove", (d, w) ->
                        player.runtime.getWebExtensionController().uninstall(extension)
                                .accept(done -> player.session.reload()))
                .setNeutralButton("Cancel", null);
        // The settings page replaces Spotify; Back returns to it.
        if (settings != null) {
            dialog.setPositiveButton("Settings", (d, w) -> player.session.loadUri(settings));
        }
        dialog.show();
    }

    static GeckoResult<WebExtension.PermissionPromptResponse> confirmInstall(
            WebExtension extension, String[] permissions, String[] origins) {
        MainActivity activity = current;
        if (activity == null) return GeckoResult.fromValue(
                new WebExtension.PermissionPromptResponse(false, false, false));

        GeckoResult<WebExtension.PermissionPromptResponse> result = new GeckoResult<>();
        List<String> asks = new ArrayList<>();
        for (String p : permissions) asks.add(p);
        for (String o : origins) asks.add(o);
        new AlertDialog.Builder(activity)
                .setTitle("Add " + extension.metaData.name + "?")
                .setMessage("It asks for: " + (asks.isEmpty() ? "nothing" : TextUtils.join(", ", asks)))
                .setCancelable(false)
                .setPositiveButton("Add", (d, w) -> result.complete(
                        new WebExtension.PermissionPromptResponse(true, false, false)))
                .setNegativeButton("Cancel", (d, w) -> result.complete(
                        new WebExtension.PermissionPromptResponse(false, false, false)))
                .show();
        return result;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}
