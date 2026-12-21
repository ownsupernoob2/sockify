# sockify
Sockify: a Spotify web player wrapper for old Android phones (6.0 and up) (and a special feature for newer phones 🥹✌️). App downloads are under Releases. 


> Sockify is an unofficial, personal project. It is not made, endorsed or supported by Spotify.
> You need your own Spotify account. It has bugs. (dw I don't have access to your account)

## Install

Download an APK from [Releases](https://github.com/ownsupernoob2/sockify/releases/latest):
`Sockify-arm32.apk` for most phones, including old ones, or `Sockify-arm64.apk` for
64-bit-only phones. The app offers newer versions itself.

## What it does

- Keeps Spotify's web player going with the screen off, with lock screen and notification controls
- Reshapes the web player to look more like a phone app
- Hands playback over from the Spotify app, if the phone has it
- Plays music files already on your phone (the **On device** tab): pick the folders once and the songs are listed like a playlist, play in the usual mini and full player, and get the same lock screen and notification controls
- Installs Firefox extensions from addons.mozilla.org
- Tries to skip or shorten Spotify's ads, and mutes what is left (both are on to start with and can be switched off in the app menu), and keeps a count of how that went
- Keeps a short event log on your phone (no song names or account details). It is only sent if you share it from the app menu, under **Share problem report**

## Build it

You need JDK 17, the Android SDK and Gradle 8.13.

## Licence

[MIT](LICENSE). The browser engine, [GeckoView](https://mozilla.github.io/geckoview/), is
Mozilla's and is under the MPL 2.0. Spotify is a trademark of Spotify AB.
