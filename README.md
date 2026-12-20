<p align="center">
  <img src="docs/screenshots/piterfy.svg" alt="" width="72">
</p>
<h1 align="center">Piterfy (Piterfy-Android)</h1>
<p align="center"><strong>Piterfy - personal music, podcast &amp; radio client for Android and web, built on Navidrome · Własna biblioteka muzyki, podcastów i radia na Androida i do przeglądarki</strong></p>
<p align="center">
  <a href="https://github.com/pi0trdotsys/Piterfy-Android/releases/latest">Download APK</a> ·
  <a href="https://piterfy.prosinski.eu/app/">Open Piterfy Web</a> ·
  <a href="USAGE.md">User guide</a>
</p>
<p align="center">🇬🇧 English · <a href="README.pl.md">🇵🇱 Polski</a></p>
<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/pi0trdotsys/Piterfy-Android" alt="License"></a>
  <a href="https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml"><img src="https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="https://scorecard.dev/viewer/?uri=github.com/pi0trdotsys/Piterfy-Android"><img src="https://img.shields.io/ossf-scorecard/github.com/pi0trdotsys/Piterfy-Android" alt="OpenSSF Scorecard"></a>
</p>

Piterfy combines a native Android app with a web player built on Navidrome. Listen to your library, discover new tracks with the DJ and return to the music you liked, even without an internet connection.

## See Piterfy

| Home | Library | Player | Settings |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/android-home.png" alt="Piterfy on Android: home screen with the DJ, Discover, favourites and the player bar" width="190"> | <img src="docs/screenshots/android-biblioteka.png" alt="Piterfy on Android: library with folders, albums and artists" width="190"> | <img src="docs/screenshots/android-odtwarzacz.png" alt="Piterfy on Android: the player with the waveform, sound quality and recommendation feedback" width="190"> | <img src="docs/screenshots/android-ustawienia.png" alt="Piterfy on Android: settings with the Most changed section" width="190"> |

![Piterfy Web: home page with the library, Discover playlists and the player bar](docs/screenshots/web-biblioteka.jpg)

| Android · separate podcast catalogue | Web · Piterfy DJ |
| :---: | :---: |
| <img src="docs/screenshots/android-podcasty.png" alt="Piterfy on Android: the Podcasts tab and the player bar" width="210"> | <img src="docs/screenshots/web-dj-current.jpg" alt="Piterfy DJ: ready-made blocks, mood changes and recommendation ratings" width="420"> |

![Piterfy Web: saved favourites and a start screen ready to work offline](docs/screenshots/web-offline-current.jpg)

**Piterfy TV · preview of your own Chromecast receiver**

![Piterfy TV preview: fixed cover art, title, artist, progress bar and controls](docs/screenshots/piterfy-tv-preview.jpg)

[Open the interactive TV preview](https://piterfy.prosinski.eu/piterfy-ui/cast-receiver.html?preview=1) · [Receiver setup](connect/README.md#piterfy-tv-chromecast)

**Piterfy on Google TV**

The native app launches from the Google TV home screen and is fully controllable
with the remote: the "Now playing" screen has a gradient derived from the cover art,
large labelled actions for lyrics/queue/playlists and an Ambient / Max OLED switch.

## Features

| Feature | How it works |
| --- | --- |
| **DJ and Discover** | The DJ announces music before it plays. Ready-made blocks shorten the wait, and "More like this" / "Less like this" influence later recommendations. |
| **Piterfy Connect** | Hand over the queue and the current position between Android and the browser on the same account. |
| **Offline favourites** | Android automatically schedules downloads of liked tracks over Wi-Fi. On the web, an open tab stores music in the current browser profile. |
| **Podcasts and radio** | Podcasts have their own category and queue, with the listening position saved. Android can automatically download new episodes of subscribed shows. |
| **Player** | Synchronised lyrics, configurable crossfades and queue editing. Android shows the current audio output, and the web offers a floating mini-player in supported browsers. |

## Piterfy on your watch

A standalone **Wear OS** app (`wear/` module): log in to the same Subsonic or Navidrome server, browse the library, play music, podcasts and radio, download for offline listening, and use a tile and a now-playing complication. A Remote screen controls playback on the phone or in the browser through Piterfy Connect. See [USAGE.md](USAGE.md#piterfy-for-wear-os).

## Tech stack

- Android app in Kotlin, built with Gradle (compileSdk 37, minSdk 24 - Android 7.0 or newer)
- Room database, Glide, Media3 and AndroidX Navigation
- Two build flavours: `tempus` (Android Auto and Chromecast) and `degoogled` (without Google services)
- Navidrome or any Subsonic-compatible server as the backend, plus additional Piterfy services (DJ, Connect) on the server side
- GitHub Actions CI (`ci.yml`)

## Getting started

1. Download the APK from the [latest release](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest). The app requires Android 7.0 or newer.
2. Choose `app-tempus-release.apk` (with Android Auto and Chromecast) or `app-degoogled-release.apk` (without Google services). The file names match the build variants; both install **Piterfy**.
3. Add the address of your Navidrome or Subsonic-compatible server and sign in. Features such as DJ and Connect require additional Piterfy services on the server. The [Piterfy web version](https://piterfy.prosinski.eu/app/) also requires an account on that server.

To prepare the web version for offline listening, open **Offline** while online and wait for the download to finish. Then open the same address in the same browser profile. On Android, the automatic download settings are under **Downloads → Download centre**.

## Code and documentation

[Releases](https://github.com/pi0trdotsys/Piterfy-Android/releases) · [Android changes and building](PITERFY.md) · [Server installation and restore](connect/stack/README.md) · [Connect documentation](connect/README.md) · [Report an issue](https://github.com/pi0trdotsys/Piterfy-Android/issues) · [CI gates and tests](docs/ci.md)

## Project status

Active

## License

GPL-3.0 - see [LICENSE](LICENSE).

Piterfy builds on the code of [Tempus](https://github.com/eddyizm/tempus), which descends from [Tempo](https://github.com/CappielloAntonio/tempo) by CappielloAntonio. Thanks also to [SeattleGuy](https://github.com/SeattleGuy) for the Tempus logo design and to the [Tempus contributors](https://github.com/eddyizm/tempus/graphs/contributors). The code is available under the [GPL-3.0](LICENSE) licence, and the Figtree typeface in use under the [SIL Open Font License](third-party/Figtree-OFL.txt).
