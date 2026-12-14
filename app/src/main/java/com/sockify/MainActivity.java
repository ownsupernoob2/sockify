package com.sockify;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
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
        int size = (int) (32 * getResources().getDisplayMetrics().density);
        root.addView(menu, new FrameLayout.LayoutParams(size, size, Gravity.CENTER_VERTICAL | Gravity.END));
        setContentView(root);

        player.showMenu = this::showMenu;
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

    /** Once signed in, a phone that has the Spotify app uses it, unless the user said not to. */
    private void defaultToSpotify() {
        if (!settings().contains("openSpotify") && spotifyApp() != null) {
            settings().edit().putBoolean("openSpotify", true).apply();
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
        player.skinChanged = null;
        player.signedIn = null;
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
