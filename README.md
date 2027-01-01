<div align="center">

<img src="docs/screenshots/piterfy.svg" width="96" alt="">

# Piterfy

**Your own music, podcasts and radio on Android, on a watch, on TV and in the browser, played from your own server.**

🇬🇧 English · [🇵🇱 Polski](README.pl.md)

[![CI](https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml/badge.svg)](https://github.com/pi0trdotsys/Piterfy-Android/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/pi0trdotsys/Piterfy-Android)](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest)
![Android 7+](https://img.shields.io/badge/Android-7%2B-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/github/license/pi0trdotsys/Piterfy-Android)](LICENSE)
[![OpenSSF Scorecard](https://img.shields.io/ossf-scorecard/github.com/pi0trdotsys/Piterfy-Android)](https://scorecard.dev/viewer/?uri=github.com/pi0trdotsys/Piterfy-Android)

[**Download APK**](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest) · [Piterfy Web](https://piterfy.prosinski.eu/app/) · [User guide](USAGE.md) · [Report a problem](https://github.com/pi0trdotsys/Piterfy-Android/issues)

</div>

Piterfy is for people who keep their music on their own server. It combines a native Android app with a web player built on [Navidrome](https://www.navidrome.org/): you listen to your library, discover new tracks with the DJ and come back to the music you liked, also without internet.

The app does not provide any music itself. You need a Navidrome server or another one compatible with Subsonic. The DJ, Connect and other extras need additional Piterfy services on that server. They are in this repository too.

## Screenshots

| Home | Library | Player |
|---|---|---|
| ![Home screen with the DJ, Discover, liked songs and albums](docs/screenshots/en/android-home.png) | ![Library with folders, albums and artists](docs/screenshots/en/android-library.png) | ![Player with the cover, sound quality and playback controls](docs/screenshots/en/android-player.png) |
| **Podcasts** | **Settings** | |
| ![Podcasts tab with shows, new episodes and the player bar](docs/screenshots/en/android-podcasts.png) | ![Settings with the section of the most frequently changed options](docs/screenshots/en/android-settings.png) | |

*Taken on a phone in December 2026, with made-up music. The Android app, the web player and the TV screen are available in English and Polish.*

![Piterfy in the browser: the home page with the mix of the day and discovered playlists](docs/screenshots/en/web-home.png)

<details>
<summary>More screenshots: the DJ, offline music and the TV</summary>

| DJ in the browser | Offline page |
|---|---|
| <img src="docs/screenshots/en/web-dj.png" alt="Piterfy DJ with ready blocks, a mood change and ratings" width="420"> | <img src="docs/screenshots/en/web-offline.png" alt="Offline page with liked songs saved in the browser" width="420"> |

![Preview of the Piterfy screen on a TV with Chromecast: cover, title, artist, progress bar and controls](docs/screenshots/en/tv.png)

</details>

*The web and TV screenshots show the real Piterfy pages on a test page with made-up music, without the menus that come from Navidrome.*

## Features

- **DJ and Discover.** The DJ announces music before it plays. Ready-made blocks shorten the wait, and "More like this" and "Less like this" influence later recommendations.
- **Smart playback.** When the queue ends, similar songs from your library follow, and a suggestion is mixed in every few tracks.
- **Piterfy Connect.** The phone, the watch and the browser on one account share a queue. You move playback between them together with the current position.
- **Offline music.** Android downloads liked tracks over Wi-Fi by itself. On the web, an open tab saves them in the current browser profile.
- **Podcasts.** They have their own catalogue and queue, and every episode remembers where you stopped. Android can download new episodes of subscribed shows. Transcripts, chapters and skipping ads work where the data exists.
- **Radio.** 18 Polish and foreign stations are ready to play. You can edit and delete them.
- **Player.** Synchronised lyrics, crossfades with adjustable length and queue editing. Android shows the current audio output, and the web has a floating mini player in supported browsers.
- **Film Canvas.** Behind the player, on Android and the web, you can have short silent clips matched to the lyrics: rain, neon lights, the sea or dancing. The lyrics can be in any of 10 languages, the current line shows above the title, and you can change a clip yourself. It needs the Piterfy server and is off by default: turn it on in **Settings → Player background (Canvas)**. [How it works](USAGE.md#now-playing-screen)
- **Watch, TV and car.** A separate Wear OS app, a remote-friendly screen for Google TV, Chromecast and Android Auto.
- **Statistics and Wrapped.** A summary of any recent month or year, and a check of how many lossless files are really lossless.
- **Your look.** 17 themes and 11 app icons, which can change by themselves on special days.

## Getting started

### Install

1. Download the right file from the [latest release](https://github.com/pi0trdotsys/Piterfy-Android/releases/latest):

   | File | For |
   |---|---|
   | `app-tempus-release.apk` | phone and Google TV, with Android Auto and Chromecast |
   | `app-degoogled-release.apk` | phone, without Google services |
   | `piterfy-wear-tempus-release.apk` | Wear OS watch |
   | `piterfy-wear-degoogled-release.apk` | Wear OS watch, without Google services |

   The phone needs Android 7.0 or newer and the watch Wear OS 3 or newer. The file names come from the build variants; all of them install **Piterfy**.
2. Enter the address of your Navidrome or Subsonic-compatible server and sign in.

The first installation on a watch needs a computer with `adb`. The steps are in the [user guide](USAGE.md#piterfy-for-wear-os).

[Piterfy Web](https://piterfy.prosinski.eu/app/) also requires an account on its server. To listen in the browser without internet, open **Offline** while you are online and wait until saving ends. Then open the same address in the same browser profile. On Android, the settings of automatic downloads are in **Downloads → Download center**.

### Update

Piterfy finds new releases by itself, also in the background, and sends one notification per version, with the changes since yours and an **Update** button. It downloads the file for your variant, checks its checksum, version and signature, and the system asks you to confirm. You can also check by hand in **Settings → Updates**, or turn the checks off there. In the `tempus` variant the phone can update the watch as well.

### Set up a server

`connect/stack/` builds the whole server with Docker Compose: Navidrome, the web player, Connect, DJ, Discover and podcasts. You need Linux x86-64, Python 3.10 or newer and Docker Compose 2 or newer. The [installation and restore guide](connect/stack/README.md) (in Polish) leads you through it.

### Build from source

You need the Android SDK and JDK 21.

```bash
git clone https://github.com/pi0trdotsys/Piterfy-Android.git
cd Piterfy-Android
./gradlew assembleTempusDebug
```

The file appears in `app/build/outputs/apk/tempus/debug/`. More about building, signing and the differences from Tempus: [PITERFY.md](PITERFY.md) (in Polish).

## Watch, TV and car

- **Wear OS.** A standalone app (`wear/` module). You sign in to the same server, browse the library, play music, podcasts and radio and download them for offline listening. It has a tile and a "Now playing" complication, and the Devices screen controls playback on the phone or in the browser through Piterfy Connect.
- **Google TV.** The native app starts from the Google TV home screen and is fully controlled with the remote. The "Now playing" screen has a gradient taken from the cover, large labelled buttons for lyrics, queue and playlists, and an Ambiente / Max OLED switch.
- **Chromecast.** Piterfy has its own receiver: [open the interactive preview](https://piterfy.prosinski.eu/piterfy-ui/cast-receiver.html?preview=1) or see the [receiver setup](connect/README.md#piterfy-tv-chromecast).
- **Android Auto.** Available in the `tempus` variant. Setup and tips are in the [user guide](USAGE.md#android-auto).

## Privacy

- The app connects to the server whose address you enter. It has no ads and no analytics of its own. The `tempus` variant uses Google services for Chromecast, Android Auto and the watch; `degoogled` does without them.
- When your library has no lyrics for a song, the app asks [LRCLIB](https://lrclib.net) and sends only the title, artist, album and length.
- It asks GitHub about new releases. Radio stations play directly from the broadcaster.
- A crash report goes only to your own server, and only if you agree.
- If you run your own server: the DJ's voice comes by default from Microsoft's speech service, which receives the text of the announcement. `DJ_VOICE_ENGINE=local` switches to a local voice. The "My taste" page (`/gust/`) and its data are visible to anyone who can open your server's address.

## Tech stack

- Android app: Kotlin and Java, Media3, Room, Glide, AndroidX Navigation, Gradle (compileSdk 37, minSdk 24)
- Watch app: Kotlin, Compose for Wear OS and Media3 (minSdk 30)
- Two build variants: `tempus` (Android Auto and Chromecast) and `degoogled` (without Google services)
- Web: JavaScript on top of the Navidrome player
- Server: Navidrome or another Subsonic-compatible server, Piterfy services in Python, Docker Compose, Caddy
- GitHub Actions

## Development

| Path | What is inside |
|---|---|
| `app/` | the phone and TV app |
| `wear/` | the watch app |
| `connect/web/` | the web player |
| `connect/server/`, `connect/stack/` | Connect, DJ, Discover and the server configuration |
| `docs/` | CI, performance, UI rules and release notes |

```bash
./gradlew testTempusDebugUnitTest testDegoogledDebugUnitTest
node --test connect/web/*.test.cjs
python3 -m unittest discover -s connect/server -p 'test_*.py'
```

Documentation: [Android changes and building](PITERFY.md) · [server installation and restore](connect/stack/README.md) · [Connect](connect/README.md) · [CI gates and tests](docs/ci.md) · [contributing](CONTRIBUTING.md) · [security](SECURITY.md) · [sources of the radio stations](RADIO-SOURCES.md)

## Project status

Active. Known limits:

- With a plain Navidrome or Subsonic server you get the library, player and downloads. The DJ, Discover, Connect and other extras need the Piterfy services.
- Piterfy Connect is a preview. It moves queues of up to 500 tracks, without radio and without a shared shuffle order.
- Some manufacturers' phones stop apps in the background and can interrupt music. The **Background activity** setting shows when it happened and what to change.
- The detailed documentation is partly in English and partly in Polish.

## License

[GPL-3.0](LICENSE)

Piterfy builds on the code of [Tempus](https://github.com/eddyizm/tempus), which descends from [Tempo](https://github.com/CappielloAntonio/tempo) by CappielloAntonio. Thanks also to [SeattleGuy](https://github.com/SeattleGuy) for the Tempus logo design and to the [Tempus contributors](https://github.com/eddyizm/tempus/graphs/contributors).

The Figtree typeface is available under the [SIL Open Font License](third-party/Figtree-OFL.txt). Radio station logos are trademarks of their owners and serve only as station icons.
