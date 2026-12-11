# sockify
Sockify: a Spotify web player wrapper for old Android phones (6.0 and up). App downloads are under Releases. (and a special feature 🥹✌️)


> Sockify is an unofficial, personal project. It is not made, endorsed or supported by Spotify.
> You need your own Spotify account. It has bugs.

## Install

Download an APK from [Releases](https://github.com/ownsupernoob2/sockify/releases/latest):
`Sockify-arm32.apk` for most phones, including old ones, or `Sockify-arm64.apk` for
64-bit-only phones. The app offers newer versions itself.

## What it does

- Keeps Spotify's web player going with the screen off, with lock screen and notification controls
- Reshapes the web player to look more like a phone app
- Hands playback over from the Spotify app, if the phone has it
- Installs Firefox extensions from addons.mozilla.org

## Build it

You need JDK 17, the Android SDK and Gradle 8.13.

    gradle assembleRelease

The APKs appear under `app/build/outputs/apk/`. Without `signing/sockify.keystore` they are
signed with your own debug key, so they cannot update a copy installed from Releases.

If you distribute your own builds, change the releases address in
`app/src/main/java/com/sockify/Update.java`.

To ship extensions already installed, see [default-extensions](default-extensions/README.txt).

## Licence

[MIT](LICENSE). The browser engine, [GeckoView](https://mozilla.github.io/geckoview/), is
Mozilla's and is under the MPL 2.0. Spotify is a trademark of Spotify AB.
