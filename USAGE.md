# Piterfy Usage Guide

## Google TV

Install the universal `app-tempus-release.apk` on the TV and open **Piterfy**
from the Google TV app row. For ADB installation, run
`adb -s TV_ADDRESS install -r app-tempus-release.apk` after authorizing the
computer on the TV. Add your music server and sign in from Piterfy.

Use the directional pad to move the animated mint focus spotlight and OK to
activate the highlighted control. Home, Library and Downloads are in the bottom
bar. Open the mini player to reach the dedicated TV player: previous, pause and
next are deliberately grouped in one row, followed by labelled **Lyrics**,
**Queue** and **Playlists** actions.

Ambiente derives a dark, readable gradient from every current cover; **Max OLED**
removes that illumination for a true-black screen. Back returns from the queue
or lyrics to the player before closing it. On remotes that send a Menu key, it
opens the app drawer.
Playback takes place on the TV using the same native app and server account.

## Piterfy for Wear OS

A standalone watch app (Wear OS 3 or newer, round or square screen). Install
`piterfy-wear-tempus-release.apk` (or `piterfy-wear-degoogled-release.apk`) with
`adb -s WATCH_ADDRESS install -r piterfy-wear-tempus-release.apk`. It works without the phone.

- **First install:** a phone app cannot install an app on a watch, so this one step needs a
  computer with `adb` (developer options and wireless debugging on the watch). The steps and
  commands are also on the phone: Settings → Account → **Piterfy on your watch** → **First install**.
- **Update from the phone** (`tempus` on both devices): the same screen → **Check and update**.
  The phone asks the watch for its version, downloads the watch APK of the latest release, checks
  its checksum, package, signature and version, and sends it to the watch. On the watch open Piterfy
  and tap **Install update**; the first time, allow Piterfy to install unknown apps, then tap it
  again. The system asks you to confirm, and the app closes while it updates. A watch app older
  than the one that added this feature has to be updated once with `adb`.

- **Sign in:** either hand the account over from the phone (below) or enter the
  server, user and password on the first screen (tap a row, then type on the watch
  keyboard or dictate).
- **Hand over the account from the phone** (standard `tempus` build on both devices; not in
  the `degoogled` build): on the phone open Settings → Account → **Send account to
  watch** and confirm. The server address, user and password are sent once, as a single message
  to a paired watch with Piterfy installed (the message is not stored in the Wear OS data
  layer). The watch shows **Use account from phone** with the user and server; tap it to
  sign in, or **Ignore**. Nothing signs in without that tap, and an unused offer is deleted
  after 15 minutes. If the phone has no password to send, the watch fills in the server and
  user and asks you for the password. If a watch is already signed in, the offer
  appears in the watch's Settings. The password is
  stored on the watch encrypted with a key from the Android Keystore and is never
  shown on screen or written to logs. Use an `https://` address: Piterfy Connect and
  podcast progress refuse plain HTTP.
- **Library:** Recently played, Albums, Artists, Playlists, Favourites and Search.
  Tap an album or playlist for Play all, Shuffle and Download all.
- **Podcasts:** shows, episodes, **Continue** (episodes you started, with the saved
  position) and **Listen later** (a list kept on the watch; long-press an episode to
  add it). Playback resumes where you stopped, the same position the phone and the web
  use. Position is saved at most every 15 seconds and on pause.
- **Radio:** your server's internet radio stations.
- **Downloads:** tracks and episodes are stored on the watch and play without a
  connection. Settings has *Download on Wi-Fi only* (on by default; with it on, items
  show "Waiting" until the watch is on an unmetered network) and a storage limit.
- **Now playing:** previous / play / next, shuffle, repeat, queue and favourites.
  The watch shows the Wear OS media controls and an ongoing-activity icon on the watch face.
- **Tile and complication:** add the **Piterfy** tile for play/pause/next from the tile,
  and the **Now playing** complication (short text, long text or a progress ring).
- **Devices (Piterfy Connect):** the watch is a player like the phone and the browser.
  When something plays elsewhere, the home screen shows *Playing on …*: open it to control it,
  move it to another device or pick **Play on this watch**. Choosing music on the watch while
  another device is playing plays it there; if that device is paused, it plays on the watch.

Settings also has *Streaming quality* (Original, 96, 128, 192, 320 kbit/s) and **Sign out**,
which removes the stored password.

## Piterfy discovery and podcasts

Home â†’ Music shows the latest server **Odkrywaj** playlists. Each card opens the playlist and offers play/download actions. **MĂłj gust** opens the configured serverâ€™s `/gust/` page in your browser.

Home â†’ Podcasts is a separate catalogue of albums tagged `Podcast`. Pull to refresh or retry a failed request; a cached catalogue remains visible while refreshing. **Downloaded** shows episodes available locally. Played episodes resume from their saved position, and **Continue episode** provides direct access to unfinished listening.

**Your mixes** on Home lists themed playlists that the server rebuilds by itself: Happy Mix, Dark Mix, Electronic Mix, Bass Boost, Chill Mix, Workout Mix, Rock Mix and Hip-Hop Mix. Each one is refreshed daily and right after new music arrives, grows with your library, favours starred and highly rated songs and rotates the rest. Tap to open, the green button plays, long-press downloads. A mix appears once the library has at least 12 matching songs; a mix you delete on the server is not recreated.

**Smart playback** (Android: Settings → Smart playback, web: the sparkle button on the player bar) keeps music going with songs similar to what you have just been listening to, not only the current track: it looks at the last few artists, avoids artists and songs you have just heard, favours what you like and respects the discovery slider. One suggested song is mixed in every few tracks and more are added when the queue runs out. In the background the server also fetches similar songs you do not have yet (at most three batches per hour, shared with the DJ download budget); once imported they are added to the queue one at a time and the app says so. Playback driven by Piterfy DJ or Discover, podcasts, radio and remote receivers are left alone.

**Updates** (Android: Settings → Updates) work inside the app: Piterfy looks at the latest GitHub release on start and whenever you return to it (at most every 3 hours) and in the background every 6 hours, and shows one notification per new version. **Download and install** fetches the APK for your variant with a progress bar, checks the GitHub checksum, the package name, that the version is newer and that it is signed with the same key, and hands it to the system installer, which asks you to confirm. The first time Android asks you to allow Piterfy to install apps. **Later** hides that version for 24 hours; **Check for updates now** always asks. Debug builds are not updated. The first build that contains this feature has to be installed manually.

**Look: themes and icons** (Android: Settings → Piterfy look; web: user menu → Piterfy look) offers 17 colour themes and 11 app icons. With **Switch automatically on special days** on, the app changes its theme and icon by itself from 2 days before to 2 days after New Year's Eve, Valentine's Day, Easter, Music Day (21 June), Independence Day (11 November), Halloween, St. Nicholas Day, Christmas and the Piterfy birthday (12 October); outside those days your own choice applies. On Android the icon changes when you leave the app (and from a background job), because the launcher can restart an app whose icon changes while it is open. The first update that contains this feature may remove the old icon from your home screen: add Piterfy again from the app drawer. On the web the light themes are not offered; a light holiday theme (Easter) uses a dark equivalent there.

**Statistics for nerds** (Android: Home → Statistics, or Settings → Statistics for nerds; web: user menu → Statistics for nerds, or the Statistics item in the side panel) has two tabs. **Library** shows how many songs, albums and artists you have, total time and size, formats, bitrate and sampling-rate histograms, hi-res files, decades, records and a **quality ledger**: how many files are truly lossless, how many are fake (a FLAC made from an MP3) and a list of the most played fakes to replace. **Server** shows weekly library growth, free disk space, the last scan and discovery run, how often Soulseek delivers a file and how many discoveries you kept.

**Wrapped** is a separate page next to the statistics (Android: Home → Wrapped or Settings → Wrapped; web: Wrapped in the side panel and the user menu). It summarises any recent month or year (listening time, top artists and songs, new artists, longest streak), compares it with the previous period and names your **listener type** (Explorer, Loyal fan, Night owl, Marathoner, Repeater, Time traveller, On the wave or Steady rhythm). Share or save the Wrapped card as an image, or press **Play story** for the full-screen version: swipeable slides (listening time, top artist, top 5 tracks with covers and music that follows the slides — the hit of the period on the intro, your top artist's song on the artist slide, other top songs on genres, listener type and comparison, and the hit again in the finale, genres, listener type, comparison, finale). Tap the right or left side, swipe or use the arrow keys to move, hold to pause, mute the music with the speaker button, and save any slide as an image (on the web also the whole story as a video). The numbers are computed on your server every six hours; Night owl needs Last.fm scrobbles.

The expanded player displays the current audio route and device name when Android exposes it. The source-analysis label comes from the optional Piterfy server extension; the existing codec/bitrate details describe the playback stream.

Search suggestions wait briefly while typing, stale requests are cancelled, and **Play all results** fetches the complete queue on demand. GitHub update prompts now link to Piterfy releases.


## Experimental local-network playback

Local-network playback adds **Settings â†’ Remote player** as a
standalone entry and **Play onâ€¦** in the player's overflow menu. Two Tempus phones
can pair by comparing a code, then choose music and control playback
over the LAN. The receiver resolves track IDs using its own server account;
both phones must use the same server address. The receiving service is opt-in,
has a visible notification and can be stopped or have controller access revoked.

The mini player has a two-phone device icon, and the expanded player has a **Play onâ€¦** button with the same icon. The overflow entry also opens the device selector. Select an already paired receiver to
control its existing playback without transferring or replacing either queue.
The main player and mini player show the receiver's title, artwork, position and
playback state. Updates arrive on playback events and about once per second.
The original Tempus player remains visible: its controls, swipeable artwork,
queue page and lyrics page are reused. The device button shows **Playing on
[device name]** while remote control is selected. Playback controls, shuffle,
repeat, speed, lyrics seeking and the sleep timer act on the receiver. Device
audio effects are configured on the receiver itself. There is no separate
remote-player screen. Tap the device button again to return to the local player:
the receiver continues playing and local playback does not automatically resume.

Physical volume keys control the receiver's Android music output,
including its Bluetooth output, rather than the controller's volume. Relative
steps are applied on the receiver, and its actual volume/range are reported back
to Android's remote-volume session. The system session also routes playback
commands to the receiver. In-app keys are consumed while reconnecting to avoid
changing local volume. Background and screen-off routing depends on Android
selecting this active media session and the controller process remaining alive;
verify it on physical phones. Releasing remote control releases that session.
Both phones need a version supporting LAN remote playback.
Settings uses the same preference rows, switch style and toolbar as the original
settings. **This device** contains the editable device name. **Receiver** enables
local network control on the phone that plays music. Only while that receiver is
running, **Make available for pairing** appears as a switch with a two-minute
countdown, followed by an inline list of **Paired controllers**. Tap a controller
to review and confirm revoking its access. Switching pairing off cancels
pending requests; expiry prevents late confirmations. An incoming pairing request
opens a confirmation dialog on the receiver with the code to compare against the
controller. It also remains in **Pairing requests** if the dialog is dismissed.
Already paired controllers
do not need the window open. **Controller** searches for receiving phones and
shows the selected device with **Release remote control**. Selecting an approved
receiver opens the normal player directly. Both roles can be used on one phone;
there is no master/slave mode selector. Playback/queue/volume controls belong in
the player, not this settings page. Diagnostic export is absent.

The device list updates as receivers are found. Discovery results expire after
45 seconds and the search restarts, because Android may not report when a
receiver disappears. Tap **Find devices** to scan again at any time.

While a receiver is selected, the library's **Play**, **Add to queue** and
**Play next** actions apply to that receiver, including playlists and albums.
An empty receiver queue does not release the selection: choose music normally
to start it on the receiver. Adding to an empty queue prepares it without
automatically starting playback. The controller's local queue remains intact.
**Queue** opens the regular queue list, showing the receiver's tracks. Tap to
play/pause, swipe to remove, drag to reorder, and use the queue menu to shuffle
upcoming tracks, clear upcoming tracks or save the list to a playlist. Queue
revisions prevent edits from applying to different tracks after a concurrent
change on the receiver. Changes on either phone refresh the displayed list.
Remote playback supports up to 500 music tracks, including repeated tracks; radio
and podcasts are rejected while remote control is selected. Songs downloaded
on the controller still require server access on the receiver.
The selection survives screen rotation but
not process termination. On a brief interruption commands are disabled and the
controller retries the same endpoint; if the receiver restarts or changes network
address, release control and select it again. Failed remote actions never fall
back to local playback. Use compatible LAN playback versions on both phones.
In Settings â†’ Remote player, discovering/selecting a phone checks pairing and
opens the normal player once pairing is confirmed. Previously approved certificates do not
require another pairing code; new identities still require approval.
English and Italian labels are included.

If a discovered phone cannot connect, the controller reports whether the failure
occurred while preparing its certificate, reaching the phone, negotiating TLS,
verifying identity, or receiving the pairing response. Discovery alone does not
confirm that a connection can be established. Report the message shown on screen.
Internal Android diagnostics still exclude device names, addresses, pairing
codes, credentials and queue contents. No diagnostic export button is shown.

Connections use mutual TLS and manual approval of certificate identities; there is no plaintext fallback.
[<- back home](README.md)

## Table of Contents
- [Prerequisites](#prerequisites)
- [Getting Started](#getting-started)
- [Server Configuration](#server-configuration)
- [Main Features](#main-features)
- [Navigation](#navigation)
- [Playback Controls](#playback-controls)
- [Playing on another device](#playing-on-another-device)
- [Favorites](#favorites)
- [Playlist Management](#playlist-management)
- [Android Auto](#android-auto)
- [Settings](#settings)
- [Known Issues](#known-issues)

## Prerequisites

**Important Notice**: This app is a Subsonic-compatible client and does not provide any music content itself. To use this application, you must have:

- An active Subsonic API server (or compatible service) already set up
- Valid login credentials for your Subsonic server
- Music content uploaded and organized on your server

Tempus offers advanced features such as Instant Mix, Continuous Play, Artists Page, and many others, which require a properly configured server capable to respond to "similar songs" requests and correctly tagged music files.

### Verified backends
This app works with any service that implements the Subsonic API, including:
- [LMS - Lightweight Music Server](https://github.com/epoupon/lms) -  *personal fave and my backend*
- [Navidrome](https://www.navidrome.org/)
- [Gonic](https://github.com/sentriz/gonic)
- [Ampache](https://github.com/ampache/ampache)
- [NextCloud Music](https://apps.nextcloud.com/apps/music)
- [Airsonic Advanced](https://github.com/kagemomiji/airsonic-advanced)



## Getting Started

### Installation
1. Download the APK from the [Releases](https://github.com/eddyizm/tempus/releases) section
2. Enable "Install from unknown sources" in your Android settings
3. Install the application

### First Launch
1. Open the application
2. You will be prompted to configure your server connection
3. Grant necessary permissions for media playback and background operation

## Server Configuration

### Initial Setup
**IN PROGRESS**
1. Enter your server URL (e.g., `https://your-subsonic-server.com`)
2. Provide your username and password. Or in some cases, API key (eg LMS: https://github.com/epoupon/lms/discussions/562).
3. Test the connection to ensure proper configuration

If you intend to play to a TV or a network speaker, the address you enter here also has to be reachable from that device, because it fetches the music from your server itself. See [Playing on another device](#playing-on-another-device).

### Advanced Settings
**TODO**

## Main Features

### Library View

**Multi-library**

Tempus handles multi-library setups gracefully. They are displayed as Library folders. 

If your server reports more than one music folder, Tempus can limit browsing and search to a single one of them.

Tap the app name in the toolbar on the Music tab of Home, or on Library. A second line under it names the library in use, and tapping opens a checked list of the server's libraries. The same setting lives in Settings under General as "Music library". Either one takes effect on the screen you are looking at, with no restart and no navigating away.

<p align="left">
    <img src="mockup/usage/library_switcher.jpg" width=317>
</p>

"All libraries" is the default and keeps the old merged view. The filter reaches browsing and search only, so it never touches your starred items, your playlists or your downloads. On the Podcast and Radio tabs that second line names your server instead of a library, and it is not tappable there. On Downloads there is no second line at all.

<p align="left">
    <img src="mockup/usage/toolbar_server_name.jpg" width=317>
</p>

The setting is hidden when there is only one library to choose from.

### Folder or index playback

If your Subsonic-compatible server exposes the folder tree **or** provides an artist index (for example Gonic, Navidrome, or any backend with folder browsing enabled), Tempus lets you play an entire folder from anywhere in the library hierarchy:

<p align="left">
    <img src="mockup/usage/music_folders_root.png" width=317 style="margin-right:16px;">
    <img src="mockup/usage/music_folders_playback.png" width=317>
</p>

- The **Library â–¸ Music folders** screen shows each top-level folder with a play icon only after you drill into it. The root entry remains a simple navigator.
- When viewing **inner folders** **or artist index entries**, tap the new play button to immediately enqueue every audio track inside that folder/index and all nested subfolders.
- Video files are excluded automatically, so only playable audio ends up in the queue.

No extra config is neededâ€”Tempus adjusts based on the connected backend.

### Now Playing Screen

On the main player control screen, tapping on the artwork will reveal a small collection of 4 buttons/icons. 
<p align="left">
    <img src="mockup/usage/player_icons.png" width=159>
</p>

*marked the icons with numbers for clarity* 

1. Downloads the track (there is a notification if the android screen but not a pop toast currently )
2. Adds track to playlist - pops up playlist dialog.
3. Adds tracks to the queue via instant mix function
    * TBD: what is the _instant mix function_?
    * Uses [getSimilarSongs](https://opensubsonic.netlify.app/docs/endpoints/getsimilarsongs/) of OpenSubsonic API.
      Which tracks to be mixed depends on the server implementation. For example, Navidrome gets 15 similar artists from LastFM, then 20 top songs from each.
4. Saves play queue (if the feature is enabled in the settings) 
    * if the setting is not enabled, it toggles a view of the lyrics if available (slides to the right) 

**Format and bitrate**

The player's format and bitrate label gives what was actually decoded, not the transcode Tempus asked for. If your server ignored the request, or had no rule matching the track, the label shows what it really sent. A track the server did transcode reads as the new format followed by "(Transcoding)".

Downloaded tracks show the format on disk. When Tempus transcodes a download, the row and the track info dialog carry the transcoded format and bitrate instead of the source values.

**Listy przebojów (Top 100 Polska)**

On the home screen (app and web) the **Listy przebojów** shelf shows chart playlists the server builds from the public Deezer chart "Top Poland". Because a playlist can only contain tracks from your library, a chart playlist holds the chart tracks you already have, in chart order, and the card says how many ("W bibliotece 9 z 100"). The playlist refreshes every 12 hours and right after new downloads; nothing is downloaded for it unless the server owner switches on `DISCOVER_CHART_FILL=1`, which fetches up to 5 missing tracks from the top 30 per refresh through the usual Soulseek discovery pipeline and rebuilds the playlist once they arrive. Delete the playlist in Navidrome and it stays deleted; a playlist of yours with the same name is never overwritten.

**Liquid Glass (Android)**

In **Settings → UI → Piterfy appearance** switch on **Liquid Glass** and set its strength; it works with every colour theme. The bottom navigation and the mini player become frosted glass (real background blur on Android 12 and newer; older versions get translucent glass with a bright edge and no blur), cards and tiles get a glassy fill and edge, dialogs and bottom sheets blur what is behind them when the system allows window blur, and slow coloured glows drift behind the whole app. Pressing cards and buttons springs, the selection pill in the bottom navigation glides between tabs and dialogs pop in. The glows stop when battery saver is on or system animations are off, and changing the setting restarts the screen like a theme change does. The full-screen **Now Playing** view gets the glass look too: a blurred cover behind (or the Canvas animation when it is on), one large frosted card with the title, progress bar and controls, glass round transport buttons with a larger play/pause orb, a glass progress pill, a glass dock with a spring-sliding page indicator, and glass highlights on the playing queue row and the current lyric line; the card slides in when you expand the player and the cover blur breathes while music plays.

**Feel and look (Piterfy, app and web)**

- **Haptics and gestures:** controls, likes and dragging give a short haptic tick (switch it off in **Wygląd**). Double-tap the left or right part of the cover to seek 10 s back or forward; pulling the cover past the end of the queue springs back. On the phone the web player does the same: swipe the cover to change track, swipe down to minimise, double-tap the sides to seek, swipe the mini bar. On Android 14+ the back gesture previews the player collapsing.
- **Waveform:** the progress bar becomes a waveform once the server has computed it (a few seconds after the first play, the whole library in the background); dragging shows the time under your finger. Until then, or if the server does not have it, the plain bar stays.
- **Undo:** removing from the queue, clearing it, a 1★ rating and "Zagraj następny" / "Dodaj na koniec" show a "Cofnij" bar. In the web "Twoja kolejka" drag the ⋮⋮ handle to reorder and swipe a row left to remove it.
- **Colours:** the accent now fades between tracks (600 ms) and is kept readable on white and yellow covers.
- **Wygląd (app: Settings → Piterfy look; web: user menu → "Wygląd Piterfy"):** one page with a live preview of Now Playing: Liquid Glass (on + strength), cover colours, motion (system / full / reduced), haptics, true black (OLED), text size 85–130 % and list density; on Android also "home by time of day". Note: the web player keeps full motion unless you choose "system" or "reduced".
- **Home:** a greeting and the order of mixes follow the time of day (calmer in the morning, Dark Mix and radio in the evening); sections only move if you never rearranged the home layout. "Kontynuuj" shows a progress ring on episodes; on the web it also lists the queue saved by the phone app.
- **Speed:** covers show their colour while loading, the home page paints from the last known data and refreshes in the background (web: `pf-swr=0` turns the data cache off).
- **Artist page:** a larger hero with a gradient from the cover colour that collapses on scroll, "Popularne z Twojej biblioteki" and a discography timeline by year that marks new releases from the radar.

**Tryb Lite (web) and repeat one**

- **Tryb Lite (strona):** for old or slow devices such as the iPad mini 4. Turn it on in "Wygląd Piterfy" → "Tryb Lite — dla słabych urządzeń", or open the site with `?lite=1` (`?lite=0` turns it off). Lite uses a flat interface without blur, shadows or animations, a lighter home page and a big player: a bar with a large play button and a full-screen "Teraz gra" with large prev/play/next, a seek bar, shuffle, repeat, like and queue buttons. On a device that looks slow (Safari older than 16, 2 CPU cores or 2 GB of memory) the page offers Lite once; it never switches on by itself. The page also works on Safari 15 without Lite.
- **Repeat one:** repeating a single track now lasts until you change the track yourself (next, previous, picking another track in the queue, from Android Auto, the notification or the widget); then repeat goes back to off. Letting the same track loop does not turn it off.

**Google TV and Android Auto**

- **Google TV:** holding the left or right arrow on the progress bar scrubs faster and faster (the first press is 5 s). MENU in the player opens the track options and SEARCH opens search. After changing screens the focus lands on the first item of the list by itself, and after collapsing the player it returns to the mini bar. "Cofnij" can be reached with the remote and waits 9 s. Screen margins are 5 %, buttons and texts are larger, and on TV Liquid Glass is capped at strength 40, haptics are off and animations are shorter.
- **Android Auto:** "play" (steering wheel, headset, screen) with an empty player resumes the last queue from where it stopped, and without a saved queue plays your liked songs. Under "More" after "Downloaded" there are "Kontynuuj" (resume the last queue, episodes and long tracks with a progress bar) and "Dla Ciebie" (mixes, Odkrywaj, charts and soundtracks from the server). Piterfy playlists sit at the top of the playlist list. Without internet only downloads are shown. Long lists load in pages and empty ones show a message. Voice: "zagraj Taco Hemingway", "zagraj album Wolność od Taco Hemingway", "zagraj coś od X", "zagraj Dark Mix", "zagraj muzykę". A playback error is a short sentence with an "Otwórz Piterfy" button. Choosing a new queue in the car turns repeat one off.

**Podcasts you might like**

- **More podcasts:** the list now includes the Easy Languages shows (Spanish, French, German, Italian, Dutch, Turkish, English, Russian, Greek, Super Easy Greek, Super Easy Polish, Catalan, Stories of Language Learning), Coffee Break Spanish / French / German / Italian, Slow German, the Duolingo Spanish Podcast, Radio Ambulante, Futura Podcast and "O przyszłości teraz".
- **Learning and weekly picks:** the server learns which shows you actually listen to (plays, stars, ratings; episodes untouched for two weeks count against a show). Once a week it searches for similar shows, adds up to two on a 21-day trial (3 latest episodes each) and tells you by email and Telegram. A trial show you listen to stays; one you ignore is removed with its unplayed episodes and never returns. Keep or drop a show by hand with `--podcast-keep "Name"` / `--podcast-block "Name"`. Your own list in `podcasts.txt` is never changed.

**Smart playback and discovery learn from you**

- **Skips (app and web):** a track you skip within the first 30 seconds (or 20 % of a short track) never comes back for 30 days and is not used to pick similar tracks. Skipping the same artist once quiets them for 3 days, twice in a row for 14 days, and finishing one of their tracks clears it. Ratings count: 1★ is never recommended, 4–5★ is boosted like a star, 2★ slightly less. If you keep skipping recommended tracks they appear every 5th track instead of every 3rd, and if you keep finishing them every 2nd.
- **Discovery (server):** new suggestions are weighed by what you actually liked. Sources (the tracks and artists you listen to) whose suggestions you liked count more, sources that you ignored or trashed count less, and so do the Last.fm tags of the artists you liked or dropped. A track played at least once without a star counts as a small plus. Once there are enough decided discoveries, the share of artists you already have versus new ones adapts to which group you liked more. See what it learned with `--discovery-stats`; `DISCOVER_LEARN=0` and `DISCOVER_FAMILIAR_ADAPT=0` switch it off.
- **Podcasts:** 22 more shows on topics (true crime, Sherlock Holmes audio, biographies, geopolitics, practical tech, electronics, games), and `DISCOVER_PODCAST_DISCOVER_LANGS=zh` lets the weekly podcast picks include Chinese.
- **Top 1000 Polska:** the server now fills the chart toward 1000 tracks, up to 40 per refresh, every 6 hours (`DISCOVER_CHART_TARGET`, `_FILL_CATCHUP`, `_EVERY_HOURS`).

**Why recommended, weekly summary, context mixes, podcast player, offline, disk budget, deploys**

- **Why was this recommended?** A track Piterfy picked for you shows a short reason (for example "Podobne do: Taco Hemingway · pop rap", a chart position, a trial podcast) in the full player on Android and below the artist on the web, with two buttons. "Mniej takich" rates a server discovery 1★ (the server drops it and shows that artist less; "Cofnij" restores the rating) and, for a library track the smart playback picked, only quiets that artist for 14 days and hides the track for 30 days. "Więcej takich" stars the track.
- **Weekly summary:** every Monday at 8:00 you get an email and a Telegram message, and Statistics → Server has a "Tydzień" card: new discoveries, what the algorithm learned (best and weakest sources and genres, share of artists you already have), podcasts on trial, Top 1000 progress and the disk forecast. `DISCOVER_WEEKLY_MAIL=0` stops the message.
- **Context mixes:** the server makes **Poranek**, **Skupienie**, **Wieczór** and **W drodze** (familiar, upbeat songs for the road, at least 40, none played in the last 3 days). The home row puts the fitting one first (morning, evening, weekdays 9–16 with headphones, a connected car), and with nothing to resume Android Auto prepares "W drodze".
- **Podcast player:** speed (0.8×–3×) and, in the app, "Skip silence" are remembered per show; the app shows chapters when the file has them, and "Do posłuchania" is one list of up to 100 episodes across all shows (add from an episode's menu, reorder, swipe to remove with "Cofnij"; played ones leave by themselves and the next one starts). On the web: speed per show and the "Do posłuchania" list; silence skipping and chapters are not available in the browser.
- **Prepare offline (Android):** Settings → "Przygotuj offline". Over unmetered Wi-Fi (by default only while charging, about every 6 hours or with "Przygotuj teraz") the app downloads ahead the next tracks of your queue, what you are continuing, the newest episodes of the 5 shows you listen to most, the mix that fits the time of day and, with room to spare, starred tracks. It keeps to 0.5–8 GB (default 2 GB) and removes only files it prepared itself, oldest first. Off by default.
- **Disk budget (server):** the status card shows a forecast ("Prognoza": full in ~N days; a warning below 60 days, an alert below 14, with what grew most). Only when free space falls below 12 % of the disk or 40 GB are safe candidates moved to the trash (played podcast episodes, old unplayed episodes, then unplayed discoveries, chart and game tracks older than 14 days) until about 17 % is free; it never touches starred or rated 3+ tracks, tracks played twice or more, your own playlists, downloads from the last 7 days or your own library. Preview or run by hand: `--disk-budget` (`--need-gb N`, `--yes`); `DISCOVER_DISK_AUTOCLEAN=0` turns the cleanup off.
- **Server deploys:** `connect/stack/ops/deploy.sh deploy` ships changed discover/beets/web files with a drift check, a backup per deploy (last 10 kept), smoke tests after the restart and an automatic rollback if one fails; `deploy.sh rollback [STAMP]` undoes a deploy, `deploy.sh status` shows what is pending (see `connect/stack/ops/DEPLOY.md`).

**Smoother transitions, transcripts, quality upgrade, library audit, outside alarm, container updates**

- **Smoother transitions (DJ):** the server analyses every track in the background (tempo, key as a Camelot code such as 8A, energy, quiet intro and tail) at low priority; the whole library takes hours. With that data each fade is matched to the pair: tracks with the same tempo and compatible keys get a fade of 4, 8 or 16 beats (never longer than your crossfade setting), clashing tracks a short fade or a quick cut, and a quiet intro or tail is skipped. Data below 0.6 confidence is ignored and the fade stays as before. "Po energii" in the queue arranges the upcoming tracks so energy, tempo and key change smoothly (pinned and not-yet-analysed tracks stay put; "Cofnij" restores the order); smart playback prefers recommendations that flow from the last track ("Płynne dobieranie utworów" / app: Settings → Piterfy · playback; "Fala energii" is optional). "128 BPM · 8A" appears under the quality line. The context mixes (Poranek, Skupienie, Wieczór, W drodze) follow an energy curve. App and web; Lite mode does no analysis.
- **Podcast transcripts:** shows that publish a transcript in their feed (Radio Ambulante, Behind the Bastards, Giant Bombcast, Porozmawiajmy o IT, Raport o stanie świata and a few others; not Easy Languages or Coffee Break) get it with the episode and for episodes already on the disk. The app shows it on the lyrics page of the player, the web as "☰ Transkrypcja": the spoken line is highlighted, tap a passage to jump there, search the text (accents ignored), and "Szukaj w transkrypcjach" on the Podcasty page finds episodes by what was said and opens them at that moment. `DISCOVER_TRANSCRIPTS=0` turns the download off.
- **Quality upgrade (server, off by default):** it can look for a better copy of tracks you love (starred, rated 4–5★ or played at least 3 times) that sit in the library in poor quality (MP3 up to 160 kb/s, or FLAC files that are really upsampled MP3s). Each night it searches Soulseek for up to 3 of them, checks the new file (quality, length, size), moves your star, rating and playlist places to it and only then moves the old file to the trash (it comes back within `DISCOVER_TRASH_DAYS`); if anything fails the old file stays. Play counts start from zero on the new file. Turn on with `DISCOVER_UPGRADE=1`; preview with `--quality-upgrade`, run one batch now with `--quality-upgrade --yes`.
- **Import from Spotify:** web: user menu → "Import ze Spotify". Export your liked songs or a playlist to CSV with Exportify and upload it (several files at once work; so do `YourLibrary.json` and `Playlist1.json` from your Spotify account data, or a pasted "Artist - Title" list). Piterfy creates a playlist from the songs already in your library and lists the missing ones with links to shops that sell files (Bandcamp, Qobuz) and a CSV download. Files you buy go into the server's `incoming` folder; the playlist then fills itself within half an hour. Live, remix and slowed versions are never matched to the original. Songs you remove from the playlist do not come back, and removing an import keeps the playlist. The import itself downloads nothing. The playlist also appears in the Android app.
- **Library audit:** once a day the server scans for duplicates (the same song in several files), albums without a cover and wrong tags (the same artist or album written in several ways, albums split in two, "Unknown"). Web: user menu → "Audyt biblioteki" shows what a fix would do ("Podgląd") and, for an administrator, applies it ("Zastosuj poprawkę"): duplicates keep the best copy (or the one you pick; star, rating and playlist places move to it) and the other copies go to the trash for 30 days, a cover is fetched (from the files, then iTunes and Deezer) and saved as `cover.jpg`, a tag is rewritten in the files that still have the old value. Every fix can be undone ("Cofnij", 7 days). Nothing is deleted permanently and at most 5 files (duplicates) or 20 (tags) change per click. Server-side: `--audit`, `--audit ID`, `--audit ID --yes`, `--audit-undo TOKEN`; `DISCOVER_AUDIT=0` turns the daily scan off.
- **Outside alarm (heartbeat):** discover pings a service outside your server every 5 minutes; if the pings stop (power, internet or tunnel down) or the server reports a critical state, you get a Telegram message from that service. Set it up with your own free Cloudflare Worker (`connect/stack/heartbeat/worker/README.md`) or Healthchecks.io plus `DISCOVER_HEARTBEAT_URL`. It is off until you set the URL.
- **Container updates:** once a week the status card and the weekly summary list which containers have a newer image (information only). `connect/stack/ops/update.sh apply <service>` updates one service with a volume backup, post-update tests and automatic rollback; `update.sh rollback` undoes it (see `connect/stack/ops/UPDATES.md`).

**Server status card, radio, release radar and lyrics translation**

- **Stan serwera:** the Server tab in Statistics starts with a status card (green, amber or red) listing alarms and items: the music disk (mounted, writable, free space), when discover last ran, Last.fm and Deezer errors and the backup status. When the status turns red (for example the USB disk is unmounted), the server also sends an email and a Telegram message, a reminder every 6 hours while it lasts and a note when it recovers (`HEALTH_NOTIFY`, `TELEGRAM_BOT_TOKEN`/`TELEGRAM_CHAT_ID`, `DISCOVER_MAIL_TO`).
- **Radio:** "Radio" starts an endless queue of similar tracks from your library, from a track (song menu, the Now Playing view, the player menu), an artist or an album. It adds ten more when three tracks are left and stops when you start something else.
- **Nowości od Twoich artystów:** a home shelf with new releases (last 60 days) of your top artists that you do not have yet; **Dociągnij** queues the album for download (needs the server's download option) and the card shows "W kolejce…" and "Gotowe". **Rok temu o tej porze** is a daily mix of what you played around this date a year ago (needs your Last.fm scrobbles).
- **Lyrics:** the **Tłumaczenie** switch shows a translation under every line (Korean, Japanese, Spanish… into your language) and **Udostępnij linijkę** (or a long press on a line in the app) makes a picture of that line with the cover, title and artist to share.

**Lyrics in the Apple Music style (app and web)**

Synced lyrics are big and kinetic: the current line is large and bold with a soft glow and a fill that sweeps across it as the line is sung, the neighbouring lines shrink and dim and the farther ones blur (blur needs Android 12+ in the app), and the view glides the current line to the upper middle with a spring. Tap a line to jump there, drag to scroll freely (following pauses until you press the follow button), and plain unsynced lyrics stay big, calm text. With Liquid Glass the current line sits on a glass pill.

**Generated covers, cover colours and morph transitions (Android)**

Mix, chart and game-soundtrack cards on the home screen use generated covers (a gradient with a big emoji and the name, the same as on the web) instead of the playlist picture, and the gradient drifts slowly while animations are on. Album, artist and playlist pages tint their header with the colour of their own cover (darkened or lightened so the title stays readable, translucent with Liquid Glass), and the colour fades smoothly when it changes. Expanding the mini player makes the cover fly from the mini player to the big cover, and opening an album, artist or playlist from a list makes the tapped card grow into the new page and shrink back when you return (home-screen tiles use a normal navigation for now). All of it is off when system animations are off.

**Cover colours and morph transitions (web)**

While music plays, the page takes the colour of the playing cover: the top of the main panel, the player bar and, with Liquid Glass, the background glows and the side-panel pill fade smoothly to it when the track changes (switch it off in **Wygląd Piterfy → Kolory z okładki**). Clicking a card or row that opens an album, artist or playlist makes its cover glide to the cover on the new page while the page cross-fades (Chromium and recent Safari; other browsers navigate normally).

**Liquid Glass (web)**

In **Wygląd Piterfy** (user menu) switch on **Liquid Glass** and set its strength: the side panel, top bar, player bar, queue, menus and dialogs turn into frosted, translucent glass with a bright edge and a sheen that follows the pointer, cards and tiles get a glassy fill, slow coloured glows drift behind the app, and the interface gets spring animations (pressing cards and buttons, pop-in menus and dialogs, a sliding selection pill in the side panel, a blur-in when you change pages, a breathing glow on the player bar while music plays). It works with every colour theme, including the occasion themes, and stays on after a reload. Browsers without background blur show plain solid panels instead.

**Soundtracki z gier i miksy według pochodzenia**

The home screen also has a **Soundtracki z gier** shelf: playlists such as "Soundtrack: Minecraft", "Soundtrack: The Witcher 3" or "Soundtrack: Elden Ring" for 18 of the most popular games, built from the soundtrack albums you have (a playlist appears from 5 tracks). With `DISCOVER_CHART_FILL=1` the server also fetches missing tracks, one game at a time starting with the most popular. The mixes shelf gained "French Music", "Latin Music", "Polska Muzyka", "Polski Rap", "German Music", "Asia Pop", "Brazil Music", "Phonk Mix" and decade mixes ("Lata 80.", "Lata 90.", "Lata 2000."); origin mixes combine the artist's Last.fm tags, the track's language tag and its ISRC country, and a mix appears only when the library has at least 12 matching tracks. The chart playlist now aims for 100 chart tracks in your library: when the top 100 is not enough it reaches deeper (top 200, 300, 500, 1000, renamed accordingly) and, with downloading enabled, fetches up to 20 missing tracks per refresh.

**Canvas (Android)**

The full-screen player has an animated backdrop that Piterfy draws from the cover colours: auras, waves, fireflies, sonar rings, soft gradients or a vinyl glow. Every track always gets the same style, picked from its ID. The backdrop is cut like a music video: every few seconds (about 6–11) a new shot starts, in another style and colour shade, with a slow camera move and a cut, fade, iris, slide, zoom or flash between shots, always the same for the same track and matching the position in the song. It moves only while the player is expanded and the music is playing, never runs faster than 30 frames per second, and stays a still picture in battery saver or when system animations are off. Choose what you want in **Settings → Player background (Canvas)**: films, animation (the default) or off (the backdrop is also skipped on Android TV, for radio, podcasts and while playing on another device).

**Films** replace the animation with short vertical clips picked from the lyrics: rain, neon lights, the sea, dancing. It understands Polish, English, Spanish, Portuguese, French, German, Italian, Russian, Japanese and Korean lyrics. A new shot starts with a line that mentions its subject and lasts at least 8 seconds; intros and long breaks get a calm shot, and a track without timed lyrics plays one clip. The cover shrinks to a small picture above the title, and swiping or double-tapping where the big cover was still works. When the lyrics are timed, the current line shows on the film above the title and disappears in instrumental breaks; switch it off in **Settings → Lyrics on the film (Canvas)**. **⋮ → Change clip** swaps the current shot for another one on the same subject and remembers it for that track. The clips come from your Piterfy server (other servers keep the animation), have no sound and are kept in a cache of up to 100 MB, so the ones you have seen also work offline. On mobile data one clip plays per track, and in battery saver or with animations off you see a still picture.

**Canvas (web)**

On the web page the **◉ Teraz gra** button (next to the lyrics button, visible while something plays) opens a full-screen Now Playing view with the same kind of animated backdrop, the cover, title, progress bar (click or use the arrow keys to seek) and previous / play / next buttons. The backdrop works like a music video: every 6–11 seconds a new shot starts with its own style, a slow camera move and a cut or transition (fade, iris, slide, zoom-through or flash), and a given moment of a song always shows the same shot. The button in the corner opens the background settings: films matched to the lyrics, the animation or no background, and with films the list of clips to choose from (remembered in the browser) and the **Lyrics on the video** switch for the current line above the title; the backdrop also stays still when your system asks for reduced motion, and moves only while the view is open and the music plays. Esc closes the view.

### Podcasts  
If your server supports it - add a podcast rss feed
<p align="left">
    <img src="mockup/usage/add_podcast_feed.png" width=317>
</p>

### Radio Stations
If your server supports it - add a internet radio station feed
<p align="left">
    <img src="mockup/usage/add_radio_station.png" width=326>
</p>

## Navigation

### Bottom Navigation Bar
**IN PROGRESS**
- **Home**: Recently played and server recommendations
- **Library**: Your server's complete music collection
- **Download**: Locally downloaded files from server 

## Playback Controls

### Streaming Controls
**TODO**

### Advanced Controls
**TODO**

## Playing on another device

Tempus can hand playback to a UPnP or DLNA renderer on your network, such as a TV, an AV receiver or a network speaker. Tap the cast button in the toolbar, pick the device, and the queue, the position and the play state move to it while the app keeps the controls. On the GitHub build the same button lists Chromecast devices and network renderers together.

The renderer fetches the music from your server itself. Nothing is streamed through the phone, which is how the protocol works. Downloaded tracks are played from your server too, because the renderer cannot reach what is stored on the phone.

**Your server address has to be one the renderer can reach.** If Tempus is configured with an address only the phone can use, the device still appears in the list and still accepts being selected, and then plays nothing. Addresses that fail this way:

- a VPN or mesh network address, a Tailscale or WireGuard address for example, when the renderer is not on that network
- `localhost` or `127.0.0.1`
- an address on a different subnet from the renderer, which is easy to end up with when there is a second router

Use the address your server has on the same network as the renderer.

Volume is left to the renderer's own remote, because some renderers report a volume that does not match what they are doing. The sleep timer's fade out has no effect on a renderer, so playback stops at full volume when the timer runs out. Discovery uses SSDP, which is UDP and lossy, so if your device does not appear the first time, close the picker and open it again.

## Favorites

### Favorites (aka heart aka star) to albums and artists
- Long pressing on an album gives you access to heart/unheart an album   

<p align="center">
    <img src="mockup/usage/fave_album.png" width=376>
</p>

- Long pressing on an artist cover gets you the same access to to heart/unheart an album   

<p align="center">
    <img src="mockup/usage/fave_artist.png" width=376>
</p>


## Playlist Management

### Editing a playlist

Open a playlist and pick Edit playlist from its menu to rename it, drag tracks into a new order, or remove tracks. Saving writes the list exactly as it stands on screen, so a removal or a reorder takes effect on the server instead of being added on top of the tracks already there.

Two things to know:
- A playlist has to keep at least one track. A save that would leave it empty is refused and the editor says so, use Delete if you want the playlist gone.
- Saving needs the server. The editor will not save from the offline cache, because writing that older copy back would drop anything added to the playlist since it was cached.

### Server Playlists
**TODO**

### Creating Playlists
**TODO**

## Settings

### Language

Select **Settings â†’ UI â†’ Language** to choose an app language. Swedish is available as **Swedish** (or **Svenska**, depending on the current language). Select **System language** to follow your device language.

## Android Auto

**Enabling on your head unit**

To allow the Tempus app on your car's head unit, "Unknown sources" needs to be enabled in the Android Auto "Developer settings". This is because Tempus isn't installed through Play Store. Note that the Android Auto developer settings are different from the global Android "Developer options".
1. Switch to developer mode in the Android Auto settings by tapping ten times on the "Version" item at the bottom, followed by giving your permission.
<p align="left">
   <img width="270" height="600" alt="1a" src="https://github.com/user-attachments/assets/f09f6999-9761-4b05-8ec7-bf221a15dda3" />
   <img width="270" height="600" alt="1b" src="https://github.com/user-attachments/assets/0795e508-ba01-41c5-96a7-7c03b0156591" />
   <img width="270" height="600" alt="1c" src="https://github.com/user-attachments/assets/51c15f67-fddb-452e-b5d3-5092edeab390" />
</p>
   
2. Go to the "Developer settings" by the menu at the top right.
<p align="left">
   <img width="270" height="600" alt="2" src="https://github.com/user-attachments/assets/1ecd1f3e-026d-4d25-87f2-be7f12efbac6" />
</p>

3. Scroll down to the bottom and check "Unknown sources".
<p align="left">
   <img width="270" height="600" alt="3" src="https://github.com/user-attachments/assets/37db88e9-1b76-417f-9c47-da9f3a750fff" />
</p>

**Light car mode (small and portable screens)**

Piterfy runs on the phone; a portable wireless display only shows the picture that Android Auto sends to it, so nothing is installed on the display. What the app can do for a small or slow screen is send less and answer faster. **Settings → Android Auto → Light car mode** does that and is on by default:

- Four fixed tabs: **Home** (resume the last queue, interrupted episodes, shortcuts; opens without asking the server), **Music**, **Podcasts** and **Radio**. If the car shows fewer tabs, the missing ones move to the end of Home.
- Lists instead of tiles. Covers are at most 320 px on lists and 512 px in the player, resized by the server.
- Turn it off to choose the four tabs and the tile views yourself (see below).

In both modes:

- **Podcasts** shows your shows with the number of unplayed episodes, "New episodes" and "Listen later". An interrupted episode has a progress bar and starts where you stopped. The player has a speed button that is remembered per show.
- "Resume" on Home follows what is playing: it changes a moment after the track does, without reconnecting to the car.
- A list you opened in the last few minutes opens again at once. When the connection drops, a list loaded in the last 24 hours is shown instead of an error (after at most 4 s).

Connecting a portable wireless display:

1. On the phone turn on Bluetooth and Wi-Fi, and allow "Unknown sources" as described above.
2. Power the display, pair the phone with it over Bluetooth and accept the Android Auto prompts on the phone. The first connection may need the phone to be unlocked.
3. If Piterfy is not on the car screen, open Android Auto settings on the phone → "Customize launcher" and check that Piterfy is selected.
4. For drives with weak coverage, download music and episodes at home: without internet the car shows the downloaded songs.

**Interface Configuration**

The Android Auto interface can be configured by user to best suit their preferences.

<p align="left">
    <img src="mockup/usage/aa_preferences.png" width=317 style="margin-right:16px;">
    <img src="mockup/usage/aa_functions.png" width=317>
</p>

4 tabs can be configured with the following functions:
- Do not display : This tab is not used
- Home : Displays all functions not used in other tabs
- Recent : The 15 recently listened-to albums
- Albums : Albums sorted by name
- Artists : Albums sorted by artist or Artists, selected by preference
- Playlists
- Podcast : Your shows with their episodes, new episodes and "Listen later" (on servers with their own podcast API: the 100 newest episodes)
- Radio : Your server's stations together with any you added locally in the app. The local ones show even when the server reports no stations of its own
- Folder : Navigation through music directories
- Albums most played : The 15 most played albums
- Tracks played : The 100 last tracks that were completely played
- Albums added : The 15 recently added albums
- For You bundle
- Starred bundle
- Tracks bundle
- Genres : 500 songs of the chosen genre OR 100 random songs if "shuffle genre songs" is selected
- Downloads : the 500 first downloaded tracks OR 100 random downloaded tracks if "shuffle downloaded tracks" is selected. Shown at the top of the Home tab and playable without connectivity

<p align="left">
    <img src="mockup/usage/aa_thumbnails.jpg" width=317 style="margin-right:16px;">
    <img src="mockup/usage/aa_list.jpg" width=317>
</p>

For You bundle includes:
- Quick mix : features 12 tracks chosen randomly from the 15 last played albums
- My mix : features 15 tracks chosen randomly from the 15 last played albums, and starred artists or starred albums, following preference
- Discovery mix : features 18 tracks, as My mix, with similar songs
- Starred artists
- Starred albums
- Starred tracks : the 500 first starred tracks OR 100 random starred tracks if "shuffle starred tracks" is selected

Starred bundle includes:
- Starred artists
- Starred albums
- Starred tracks : the 500 first starred tracks OR 100 random starred tracks if "shuffle starred tracks" is selected

Tracks bundle includes:
- Random : 100 random songs
- Genres : 500 songs of the chosen genre OR 100 random songs if "shuffle genre songs" is selected
- Tracks played : The 100 recently listened-to tracks
- Starred tracks : the 500 first starred tracks OR 100 random starred tracks if "shuffle starred tracks" is selected


<p align="left">
    <img src="mockup/usage/aa_tracks.jpg" width=317 style="margin-right:16px;">
    <img src="mockup/usage/aa_for_you.jpg" width=317>
</p>

If all tabs are set to "Do not display", then "Home" tab will be created with all functions inside.

If "Home" is selected after another tab, it becomes "More".

In addition, you can choose to display the following functions as thumbnails or lists:
- Home, For You bundle, Starred bundle and Tracks bundle
- Albums (Last played, Most played, Recently added, Artists, Starred albums, Starred artists)
- Playlists
- Radio
- Podcast

As they displayed tracks, Tracks played, Starred tracks, Random and Genres are always be displayed as a list.

Artists view and View by albums:
<p align="left">
    <img src="mockup/usage/aa_artists_view1.jpg" width=317>
    <img src="mockup/usage/aa_artists_view2.jpg" width=317 style="margin-right:16px;">
</p>

Starred Artists view:
<p align="left">
    <img src="mockup/usage/aa_starred_artists_view.jpg" width=317>
</p>

On an artist's page, if they have at least 2 albums with a minimum of 20 tracks, an "Instant Mix by Tempus" album is added at the beginning.
This album features 12, 15 ou 18 tracks chosen randomly from their discography and is an one click play.
The number of tracks on the album depends on the size of the artist's discography (>20, >30 or >40)

<p align="left">
    <img src="mockup/usage/aa_instantMix.jpg" width=317>
</p>

The A-Z button allows you to jump to items starting with the chosen letter.

Search button returns albums or artists, even if they are not displayed by the selected function.

Results of the A-Z jump will always be displayed as a list.

<p align="left">
    <img src="mockup/usage/aa_AZ.jpg" width=317 style="margin-right:16px;">
    <img src="mockup/usage/aa_search.jpg" width=317>
</p>

Display of albums and artists is limited to 500. For large libraries, it's preferable to use star albums or star artists.

Shortcuts are displayed only if the function is selected from root level:
- On albums page: jump to starred albums
- On starred albums page: jump to albums
- On artists page: jump to starred artists
- On starred artists page: jump to artists

### Server Settings
**IN PROGRESS**
- Manage multiple server connections
- Configure sync intervals
- Set data usage limits for streaming

### Audio Settings
**IN PROGRESS**
- Streaming quality settings
- Offline caching preferences

### Appearance
**TODO**

## Known Issues

### Piterfy web mini player

In desktop Chrome/Edge, click the small window icon beside the queue to open the floating mini player. Drag its edges to resize, or use its size button to switch between compact and cover views. It includes play/pause, previous/next, seeking and volume. Keep the original Piterfy tab open; closing only the mini player does not stop the music.

To keep it on all Windows virtual desktops, use **Win+Tab â†’ right-click the window â†’ Show this window on all desktops**, if your browser exposes that option. The help button inside the mini player also explains this limitation.

### Piterfy discovery, podcasts and playback (Piterfy 6)

**Odkrywaj** is available in the web header and on Android's music home screen. **WiÄ™cej takich / Mniej takich** changes future suggestions and intelligent playback. **Poziom eksperymentowania** ranges from familiar music to new sounds; settings and reactions follow the signed-in account between the browser and phone. Deliberate early skips (after three seconds, within the first thirty seconds and first 30% of the song) lower its recommendation score. Pausing, buffering and seeking within a track do not count as skips.

Music and podcasts have separate saved queues. In the browser's discovery panel, choose **Kolejka muzyki / Kolejka podcastĂłw**; the podcast page also offers queue shortcuts and **Kontynuuj sĹ‚uchanie**. On Android, use the player's overflow menu to return to either queue. Each saved queue retains its selected item and position. Radio remains independent of these library queues. A queue that already mixes both (for example one started in the car by an older version) still works with Connect and can be moved between devices.

On Android's **Podcasty** tab choose **Subskrypcje**, or use **Podcast Â· automatyczne pobieranie** from a playing episode's menu. Subscriptions sync with the web album's **Subskrybuj** button. The phone checks hourly over an unmetered connection and can run later when Android schedules background work. Enabling a show queues at most its three newest episodes initially; subsequent refreshes queue new episodes. Existing completed/requested downloads are retained and deduplicated. The **Pobrane** podcast filter and the bottom **Pobrane** destination provide offline access. A playlist's toolbar download button queues its missing songs; **Keep synced** remains available from its menu.

Podcast positions sync while online, periodically and when pausing. Older device revisions cannot overwrite a newer server position. Android also retains its existing local resume points for offline playback. The web's automatic podcast downloads are performed by the Android app.

Android **Settings â†’ Piterfy Â· odtwarzanie i odkrywanie** now contains **PĹ‚ynne przejĹ›cia** and a 1â€“10 second duration (default: five seconds). Crossfade applies to music playing locally on the phone. Podcasts, radio, remote receivers, repeat-one and an active sleep timer use normal transitions. Both outgoing and incoming buffers must be ready; otherwise normal playback takes priority. The web has its separate per-browser crossfade setting on the player.

The desktop web player uses a full-width timeline with controls above it. On a narrow web screen, a bottom mini player provides the current track, cover and play/pause; tap its title to open the full player. Android's timeline has a larger touch target in portrait, landscape and tablet layouts. Both use dark surfaces and restrained cover-color accents.

### Piterfy web crossfade

Click **PrzejĹ›cie Â· 5 s** on the browser player to configure **PĹ‚ynne przejĹ›cia**. Crossfade is enabled by default at five seconds; choose 1â€“10 seconds or turn it off. The setting is saved per account in this browser. It starts the next track under the fading end of the current one, so its quiet introduction overlaps existing music. It does not detect silence or cut a fixed number of seconds from recordings.

Applies to local library music, including shuffled queues and repeat-all. Podcasts, radio, repeat-one and the end of a non-repeating queue play normally. The next track is prepared near the end of the current track; if it is not buffered, normal playback takes priority. Pause, seeking, queue changes and Connect transfer cancel the overlap. This feature is web-only; it does not change Android playback.

### Piterfy DJ and on-demand discoveries

The main DJ button starts a ready session, pauses the current one or resumes it. **ZmieĹ„ klimat** stays alongside it. Voice, exploration and summary options are under **Ustawienia audycji**. The current and prepared blocks appear first; **Zobacz utwory** expands individual songs and **Historia blokĂłw** reveals earlier blocks with their ratings. Expanded content survives ordinary state refreshes. Android uses the same hierarchy and mint accent as the web, with larger player controls and a more visible seek thumb. Mobile web adds a next-track button to the compact player; native web player controls also support Enter/Space and descriptive accessibility labels.

DJ and interactive discovery prepare a silent, account-scoped start reserve as the app opens. Two ready blocks and one alternative are kept ahead; **ZmieĹ„ klimat** selects the ready alternative. **Uruchom** consumes an already prepared block when available, while a separate worker continues acquiring discoveries. If acquisition is slow, indexed library tracks provide the prepared fallback. A background job never grants playback permission. The ready-block count excludes the playing block. New feedback replaces unheard reserves without changing the current music.

Reserves expire after 24 hours and preparation expires after two inactive hours. Android preloads a limited audio prefix into the existing streaming cache and caches voice clips (12 MB/24 hours) on unmetered networks. Disabling streaming cache disables prefix caching. Web caches queue metadata/voice clips in memory and attempts a bounded next-track range preload. Browser cache policies and network conditions affect this optimization. These buffers do not mark tracks as downloaded or provide a complete offline session.

**Uruchom** pauses the current music and selects a complete ready block, preparing a library fallback if no reserve exists yet. The indicator shows the ready reserve count or background matching/search/download/index/voice progress. Missing new files do not hold up a complete library block. Opening DJ, refreshing recommendations or receiving background blocks never starts music on its own. Android keeps an explicit start request while the dialog is closed. A cold library fallback can begin with a short cached greeting while richer per-song introductions are prepared in the background. With narration enabled, crossfade is suspended so speech finishes before the next song. **DJ / Odkrywaj** labels identify the active source on the playback bar and now-playing view.

In the browser, open **DJ** or **Odkrywaj â†’ Piterfy DJ**. On Android, choose **Piterfy DJ Â· Twoja audycja** on the home screen. Start a session, adjust exploration, and use **ZmieĹ„ klimat** to request another block. Each block lists its songs and can be played directly. **WiÄ™cej takich / Mniej takich** records feedback about the current song. Voice can be disabled independently of music.

The animated DJ symbol moves during music/announcements and rests on pause. **PomiĹ„ zapowiedĹş** moves straight to the music. More upbeat multilingual introductions still finish before music starts. **Podsumowania e-mail / Telegram** independently toggle a short report after an auditioned block ends or is left. **Blok OK / Nie mĂłj klimat** evaluates the whole block; these soft preferences guide future DJ and interactive discoveries. The report's **OceĹ„ ten blok** link opens a confirmation page with an undo option and expires after 30 days. Reports use the server's existing recipient account; other accounts cannot send music summaries to that recipient. An internet connection is required for delivery and new voice synthesis.

Introductions use a multilingual voice for mixed Polish/English names and titles. Their text is synthesized through Microsoft's speech service and cached on your server. They name the opening artist/song and, when supported by the selected tracks, the explored genre. The introduction plays before the music starts. Speech is not a library song or a scrobble. Connect receivers claim an introduction once; a transfer will not replay an already claimed introduction. If voice generation or delivery fails, music takes priority.

**Odkrywaj â†’ Nowe utwory Â· pobieranie** opens an independent acquisition session. Refreshing interactive discovery also requests its own background batch. DJ and interactive discovery have separate sessions and never run the daily discovery mailer. They reuse the existing acquisition/import adapters, avoid duplicate interactive searches, and only queue new music after it is indexed in Navidrome. Until then, library music is available as fallback.

Each account may request eight acquisition batches per hour, with up to five new acquisitions per batch and a shared check for at most two active downloader transfers. Source availability and import delays affect results. During a pause, bounded preparation may finish filling the reserve; no further work is scheduled when it is full. Stopping a session cancels queued work. Transfers already submitted to the downloader may finish. Imported music stays in the library; there is no automatic deletion of these discoveries.

### Piterfy lyrics

Open the full Android player and select the lyrics icon. In the browser, use **Tekst** in the bottom strip. Timed lyrics highlight the current line and follow playback. Tap a line to seek, scroll to read ahead, then use **WrĂłÄ‡ do tekstu** to resume following. The timing button adjusts synchronization in half-second steps and remembers the correction for that song.

**Offline** saves lyrics on Android. Library lyrics are preferred; if missing, Piterfy looks up the exact recording on LRCLIB using song metadata. Availability and timing depend on the source. Plain lyrics are displayed without invented timestamps.

### Piterfy Connect preview

Phone, watch and browser signed in to the same server account share one queue, one of them playing at a time.
Connect is on by default on Android, on the watch and in the browser (after sign-in); turn it off in the device picker or the browser Connect panel.

- Press play on a device when nothing else is active and it becomes the active device.
- The bottom line always says where the sound comes from: **Odtwarzane na: …** under the phone mini player and at the bottom of the full player, and in one strip at the very bottom of the website. It names this phone, headphones, a speaker or the other device; paused elsewhere reads **Wstrzymano na: …**. Tap it to change the device.
- In the device window tap a whole row to move playback. The line reads **Przenoszę na: …** straight away, and once the other device confirms, **Cofnij** brings playback back to where it was. The slider sets the other device's volume; on the phone the volume keys do the same.
- The website strip also holds **Tekst**, **Teraz gra**, **Transkrypcja** and the radio switch, which used to float over the page. In Lite mode it stays under the player bar; on screens lower than 700 px the opened full-screen player covers it.
- If the other device is paused, pressing play on headphones, in the car or in the notification plays on the phone.
- A device is listed only while Piterfy is open or playing on it, so open Piterfy on the watch to move playback there.
- A device that loses the network keeps playing what it has.

The preview supports library music and podcast queues up to 500 tracks; radio transfer and shared shuffle order are not yet supported. See `connect/README.md` for deployment and testing details.

### Airsonic Distorted Playback

First reported in issue [#226](https://github.com/eddyizm/tempus/issues/226)  
The work around is to disable the cache in the settings, (set to 0), and if needed, cleaning the (Android) cache fixes the problem.

### Support
For additional help:
- Question? Start a [Discussion](https://github.com/eddyizm/tempus/discussions)
- Open an [issue](https://github.com/eddyizm/tempus/issues) if you don't find a discussion solving your issue. 
- Consult your Subsonic server's documentation

---

*Note: This app requires a pre-existing Subsonic-compatible server with music content.*


### Kolejka, reakcje i pobieranie Piterfy

W webie otwĂłrz **Odkrywaj â†’ Edytuj kolejkÄ™**; w mobilnym pasku sĹ‚uĹĽy do tego przycisk kolejki. Na Androidzie uĹĽyj menu przy utworze. PrzypiÄ™cie zachowuje nadchodzÄ…cy utwĂłr po zmianie klimatu DJ-a. UsuniÄ™cie moĹĽna cofnÄ…Ä‡, dopĂłki kolejka nie ulegĹ‚a dalszej zmianie (lokalnie oraz w Connect; starszy protokĂłĹ‚ odbiornika LAN zachowuje dotychczasowe operacje).

Przy **Mniej takich** moĹĽesz wskazaÄ‡ powĂłd. **Ile mĂłwi DJ** w ustawieniach audycji wybiera zapowiedĹş na poczÄ…tku bloku, co drugi utwĂłr albo kaĹĽdy utwĂłr. PamiÄ™Ä‡ zapowiedzi jest oddzielna dla kont i trwa miÄ™dzy sesjami.

Na Androidzie **Pobrane â†’ Centrum pobierania** pokazuje postÄ™p i bĹ‚Ä™dy oraz pozwala ponowiÄ‡, wstrzymaÄ‡ lub wznowiÄ‡ pobieranie. Limit pamiÄ™ci wewnÄ™trznej zatrzymuje pobieranie po osiÄ…gniÄ™ciu progu; nie usuwa muzyki. Opcjonalne sprzÄ…tanie po 24 godzinach obejmuje ukoĹ„czone podcasty z pobraĹ„, ktĂłrych konto jest rozpoznane, z ochronÄ… przypiÄ™tych i aktualnie odtwarzanych odcinkĂłw. Nie usuwa plikĂłw w folderach zewnÄ™trznych. W webie panel **Pobieranie i gotowe bloki** pokazuje postÄ™p przygotowania na serwerze; pamiÄ™Ä‡ offline telefonu jest zarzÄ…dzana na telefonie.


### Ulubione offline i oddzielne podcasty

Android domyślnie synchronizuje **ulubione utwory** do pobierania przez połączenie bez naliczania opłat (zwykle Wi-Fi). Obejmuje obecne i kolejne polubienia, także z webu; albumy oznaczone sercem nie są pobierane w całości. Nowe polubienie na telefonie zleca sprawdzenie, a okresowa synchronizacja wychwytuje pozostałe. Android może opóźnić pracę w tle. W **Pobrane** stały przycisk pod paskiem tytułu otwiera **Centrum pobierania** z przełącznikiem automatycznych ulubionych, stanem i przyciskiem „Sprawdź ulubione teraz”. Istniejące pliki są pomijane, cofnięcie polubienia ich nie usuwa, a limit offline wstrzymuje kolejne pobrania. Pobieranie respektuje ogólne ustawienia sieci pobierania aplikacji.

**Utwory** zawierają muzykę; podcasty mają własną kategorię i kolejkę. Odcinki są rozpoznawane po typie, gatunku oraz folderach `Podcast`, `Podcasts` lub `Podcasty`, również gdy brakuje tagów. Tytuł ani wspólny wykonawca nie decydują o klasyfikacji. Webowy katalog Utworów, jego wyszukiwanie, odtwarzanie i tasowanie używają listy muzycznej. Podcasty z pustym gatunkiem są dostępne w katalogu Podcasty. Connect odrzuca próbę połączenia odcinków i muzyki w jedną kolejkę.


### Ulubione offline w przeglądarce

Otwórz [Piterfy](https://piterfy.prosinski.eu/app/) z dostępem do sieci w docelowej przeglądarce, zaloguj się i wybierz **Offline**. Poczekaj na zakończenie zapisu i komunikat o gotowym ekranie startowym. Możesz wtedy ponownie otworzyć ten sam adres `/app/` bez dostępu do sieci i odtworzyć zapisane utwory, także losowo. Synchronizacja nowych polubień działa podczas otwartej karty. Pliki są przechowywane osobno dla każdego konta i profilu przeglądarki; po cofnięciu polubienia pozostają dostępne. Wyczyszczenie danych witryny usuwa zapis.


### Chromecast w pełnym odtwarzaczu

W wariancie z usługami Google przycisk Cast w pełnym odtwarzaczu otwiera wybór odbiornika lub sterowanie aktywną sesją. Po połączeniu pasek wyjścia pokazuje **Chromecast · nazwa urządzenia**. Dla okładek z biblioteki Piterfy prosi serwer o obraz do 1024 px, aby lepiej wyglądał na dużym ekranie. Wygląd samego ekranu odbiornika nadal określa domyślny odtwarzacz Google.


### Wrażenia z korzystania (4.29.0-piterfy.38)

#### Start i praca bez serwera

**Natychmiastowy start.** Zapisana kolejka z pozycją wraca zaraz po uruchomieniu, spauzowana i bez ruchu w sieci. Dotąd
aplikacja czekała na ping serwera, a przy wolnym albo niedostępnym serwerze pasek odtwarzacza bywał pusty przez kilka sekund.
Teraz czeka najwyżej 0,7 s; jeśli ping trwa dłużej, kolejka wchodzi od razu, a po pingu aplikacja dokończy: przygotuje
źródło albo, gdy adres się zmienił (lokalny ↔ publiczny), przemapuje adresy utworów zachowując miejsce i pozycję.

**Zapamiętane półki.** Półki strony głównej (Ostatnio odtwarzane, Najczęściej odtwarzane, Ostatnio dodane, Nowości) oraz próbka
albumów i gatunków w Bibliotece pokazują się od razu z dysku, a serwer podmienia je po chwili. Poprawka: dotąd puste „zerowe”
dane z odświeżenia kasowały zapamiętaną półkę w tej samej chwili (albo przy błędzie sieci); teraz zapamiętana lista zostaje,
dopóki serwer nie powie czegoś prawdziwego (pusta odpowiedź serwera ją usuwa).

**Szkielety.** Zamiast pustej strony: szare prostokąty w kształcie półek (Strona główna, Biblioteka) i siatki albumów
(Albumy). Pojawiają się po 150 ms (szybkie ładowanie nie miga), zostają co najmniej 0,4 s, znikają przy awarii serwera
(belka to wyjaśnia) i rezygnują po 12 s. Połysk stoi w miejscu, gdy ruch jest ograniczony (Wygląd → Ruch albo systemowe
wyłączenie animacji). Przełącznik: Ustawienia → Piterfy · odtwarzanie i odkrywanie → „Szkielety podczas ładowania”.

**Belka stanu połączenia.** Wąski pasek u góry: „Brak połączenia” (telefon bez sieci) albo „Serwer nie odpowiada” (sieć jest,
serwer dwa razy z rzędu zawiódł albo odpowiedział 502–504), z przyciskiem „Spróbuj ponownie” (przy braku sieci także „Pobrane”,
które otwiera pobrane utwory). Po powrocie połączenia na chwilę pokazuje „Połączono” i znika sama. Zawartość ekranu przesuwa
się o wysokość belki, więc nie zasłania nagłówka. „Spróbuj ponownie” pinguje serwer od razu i po udanym powrocie odświeża
bieżący ekran; samoistny powrót tylko chowa belkę. Aplikacja sama ponawia ping z rosnącym odstępem (2, 4, 8, 16, potem co 30 s).
Przełącznik: „Belka stanu połączenia” (domyślnie włączony). Zastępuje stary, wąski napis „Tryb offline”.

**Graj pobrane, gdy brak połączenia.** Gdy utwór pada z powodu sieci, a telefon nie ma sieci albo serwer nie odpowiada,
odtwarzacz przeskakuje do najbliższego (w kolejności odtwarzania, także przy losowej) utworu pobranego albo w całości zapisanego
w pamięci strumieniowej, zamiast milczeć. Nie rusza powtarzania jednego utworu, nie skacze w pauzie i zostawia kolejkę, w której
nic nie jest dostępne (wtedy zostaje belka „offline”). Przełącznik: „Graj pobrane, gdy brak połączenia” (domyślnie włączony).

**Przygotuj kolejne utwory.** Domyślnie włączone: w tle zapisuje w pamięci trzy następne utwory kolejki, więc przeskoki są
natychmiastowe, a krótkie zaniki zasięgu nie przeszkadzają. Szanuje sieć komórkową: przy „Pre-cache na Wi-Fi” (domyślnie)
albo włączonym systemowym Oszczędzaniu danych nic nie pobiera w sieci z pomiarem; w trybie oszczędzania baterii robi najwyżej
jeden utwór; bez sieci nie robi nic. Starsze ustawienie „Pre-cache upcoming tracks” nadal działa i wygrywa, gdy ustawiono
w nim więcej niż trzy. Wymaga niezerowej pamięci podręcznej strumieni (Dane → Rozmiar pamięci; domyślnie 256 MB).

#### Błędy po ludzku

Zamiast „HTTP 503”, „40 - Wrong username or password” albo pustego ekranu Piterfy mówi, co się stało, co działa mimo to i co zrobić. Każdy komunikat ma tytuł, jedną wskazówkę i najwyżej jeden przycisk:

| Sytuacja | Komunikat | Przycisk |
|---|---|---|
| Brak internetu | „Brak internetu. Pobrane utwory i podcasty nadal grają bez sieci.” | Spróbuj ponownie |
| Serwer nie odpowiada | „Serwer nie odpowiada. Sprawdź, czy serwer działa. Pobrane utwory nadal grają.” (przy logowaniu: sprawdź adres) | Spróbuj ponownie / Ustawienia serwera |
| Zły login lub hasło, wygasła sesja | „Logowanie nie powiodło się” | Zaloguj ponownie |
| Certyfikat, zablokowane http, adres bez Subsonica | osobne, konkretne komunikaty | Ustawienia serwera |
| Serwer ma kłopot (5xx) | „Serwer ma kłopot. Spróbuj za chwilę.” | Spróbuj ponownie |
| Brak miejsca w telefonie (pobieranie) | „Brak miejsca w telefonie. Pobieranie wstrzymane.” | Zwolnij miejsce |

Pod komunikatem jest krótki kod techniczny (np. „HTTP 503”, „Subsonic 40”) dla tych, którzy chcą go sprawdzić na serwerze.

- **Odtwarzanie.** Gdy winny jest sam utwór (nie ma pliku na serwerze, nieczytelny format, serwer odrzuca strumień), Piterfy pomija go i gra dalej, z paskiem „Pominąłem go, kolejka gra dalej”. Najwyżej trzy utwory z rzędu bez ani jednego udanego odtworzenia; dalej kolejka staje, żeby nie przelecieć jej w sekundę. Przy kłopotach z siecią albo logowaniem kolejka zostaje nietknięta, a pasek ma „Spróbuj ponownie” albo „Zaloguj ponownie”. Przy powtarzaniu jednego utworu zepsuty utwór nie jest pomijany.
- **Listy i ekrany.** Gdy ekran główny, biblioteka, playlisty albo szukanie nie mogą się załadować, pojawia się jeden pasek (nie kilkanaście). Ten sam błąd wraca najwcześniej po 45 s. „Spróbuj ponownie” ładuje ekran od nowa.
- **Logowanie.** Test połączenia i wybór serwera na liście opisują wynik tak samo. „Ustawienia serwera” otwiera edycję tego serwera.
- **Pobrania.** Powiadomienie o nieudanych pobraniach po rozwinięciu podaje powód (przy braku miejsca ma przycisk „Zwolnij miejsce”), a Centrum pobrań pisze „Błąd pobierania: …” z powodem zamiast ogólnego „błąd”. Gdy aplikacja jest otwarta, ten sam powód pojawia się też jako pasek.
- Na telewizorze pasek zostaje 12 s, a fokus jest na przycisku, więc pilot sięga do akcji.

#### Kolory z okładki

Tło pełnego odtwarzacza, fala postępu i okrągły przycisk odtwarzania biorą barwy okładki; tekst zawsze ma kontrast co najmniej 4,5:1, a zmiana koloru jest płynna (bez animacji przy ograniczonym ruchu). Przełącznik **Wygląd → Kolory z okładek** obejmuje nagłówki stron i odtwarzacz, a zmiana działa od razu. Przy włączonej **Prawdziwej czerni OLED** (domyślnie) dół gradientu jest czarny. Widget ma statyczne tło, a na Google TV przycisk odtwarzania nie jest zabarwiany.

#### Karaoke i teksty

Teksty z czasami podświetlają bieżącą linię, a dotknięcie linii przewija utwór. Starsze serwery oddające LRC jako zwykły tekst też działają jako karaoke. Ręczne przewinięcie wstrzymuje śledzenie, które wraca po 4 s bez ruchu (na TV po 9 s); „Wróć do tekstu” wraca od razu. Przyciski **A−/A+** pod tekstem i ustawienie „Rozmiar tekstu piosenki” (5 poziomów, na TV ×1,4) zmieniają wielkość czcionki. Przełącznik **Teksty zsynchronizowane (karaoke)** wyłącza podświetlanie. Na Google TV linie reagują na pilota: OK przewija do czasu linii, strzałki góra/dół przewijają ręcznie.

#### Kolejka i historia

Na listach utworów (album, playlista, wyszukiwarka, wykonawca) przeciągnięcie wiersza **w prawo** daje „Zagraj następny”, **w lewo** „Dodaj na koniec”; po obu pojawia się „Cofnij”. Wyłącznik: Wygląd → „Przeciągnij, by dodać do kolejki” (nie działa na TV). Playlista zapisana z kolejki dostaje nazwę „Kolejka rrrr-MM-dd GG:mm”. **Historia** w menu kolejki pokazuje ostatnie 50 odsłuchów (dziś, wczoraj, wcześniej, osobno dla każdego konta); stuknięcie gra utwór ponownie bez ruszania reszty kolejki. Odsłuch krótszy niż 3 s nie wchodzi do historii. Po przypadkowym pominięciu (słuchane co najmniej 45 s, do końca co najmniej 60 s) pojawia się pasek „Cofnij”, a w historii przez 10 minut „Wróć”.

#### Strona (WEB)

- **Natychmiastowy start.** Strona startowa, „Podcasty”, „Statystyki”, „Wrapped” i „Audyt biblioteki” rysują się od razu z danych zapamiętanych przy
  poprzedniej wizycie (localStorage, klucz `pf-snap-v1:<użytkownik>:<strona>`, ważne 7 dni, do 300 KB na stronę), a świeże dane dochodzą w tle.
  Nad treścią pojawia się znacznik „Zapamiętane dane · 3 godz. temu — odświeżam…”; gdy odświeżenie się nie uda, znacznik mówi dlaczego i ma przycisk
  „Spróbuj ponownie”, a zapamiętane dane zostają. Listy „Ulubione” i „Utwory” nie są zapamiętywane (tysiące rekordów). Dane innych użytkowników
  tego samego urządzenia są kasowane przy starcie, a zapamiętane dane nie zawierają tokenów.
- **Szkielety zamiast pustych miejsc.** Pozostałe strony (Podcasty, Ulubione, Utwory) pokazują szkielet w układzie gotowej strony. Szkielet stoi w miejscu
  (bez pulsowania), gdy włączony jest tryb Lite, „ograniczony ruch” w „Wygląd”, oszczędzanie danych w przeglądarce albo urządzenie ma do 2 GB pamięci
  (`html[data-pf-skel="static"]`).
- **Belka „brak połączenia”.** Dwa nieudane zapytania z rzędu do `/rest/`, `/api/` albo `/piterfy-api/` (błąd sieci, przekroczenie czasu, 502/503/504) albo
  zdarzenie „offline” przeglądarki włączają jedną belkę u góry: „Nie mogę połączyć się z serwerem” / „Brak internetu”, z przyciskiem „Spróbuj ponownie”
  i informacją, kiedy będzie kolejna próba. Strona sama ponawia z rosnącym odstępem (2, 4, 8, 15, 30 s, potem co minutę), pytając lekkiego `/rest/ping`,
  a po odpowiedzi serwera belka zmienia się na „Połączenie wróciło”, znika po 2,5 s, a bieżąca strona odświeża dane. „×” ukrywa belkę do końca awarii.
  Po wybudzeniu tabletu albo powrocie sieci pierwsza próba jest natychmiastowa. Pojedyncze potknięcia (jedno nieudane zapytanie, 401, 500) belki
  nie włączają, a odpowiedzi z podręcznego SWR nie liczą się jako dowód łączności. Nie używa service workera.
- **Bramka dla usług Piterfy.** Gdy działa tylko Navidrome, a usługa Piterfy (`/piterfy-api/`: Dlaczego polecone, Statystyki, Radar…) nie odpowiada,
  trzy nieudane zapytania z rzędu zamykają dla niej „bramkę”: kolejne zapytania kończą się od razu zwykłym błędem sieci, zamiast czekać na
  przekroczenie czasu w każdym panelu osobno. Przerwa trwa 30 s, potem 1, 2 i 5 min; po niej przepuszczana jest jedna próba (porażka otwiera bramkę
  ponownie, sukces ją zamyka). Muzyka z `/rest/` gra dalej, a „Spróbuj ponownie” otwiera bramkę od razu. Aplikacja na Androida ma to samo dla
  wszystkich zapytań do `/piterfy-api/` (`PiterfyApiGate`, bez przerwy dla innego serwera lub konta).
- **Błędy po ludzku.** Jedno miejsce (`status-core.js` → `PiterfyStatus.describe`) zamienia błąd sieci, status HTTP, kod błędu Subsonic/Navidrome i błędy
  `/piterfy-api/` na tytuł, podpowiedź i akcję (ponów / zaloguj się / nic). Używają go: strona startowa, Ulubione, Podcasty, Statystyki, Wrapped, Audyt
  oraz komunikaty w oknach i toastach (dlaczego polecone, podcasty, transkrypcje, radio, radar nowości, wykonawca, „Kontynuuj”, teksty, „Po energii”,
  zmiana zdjęcia profilowego). Strona startowa i Ulubione przy braku serwera pokazują wyjaśnienie z przyciskiem zamiast „Pusto”.
- **Tryb Lite** nie pogarsza się: moduł jest mały (dwa pliki, `status.css`), belka i przyciski mają w Lite duże cele dotykowe (48 px), bez cieni i animacji,
  a serializacja do pamięci dzieje się po narysowaniu strony. Kod trzyma się Safari 15 (test `safari15-compat.test.cjs`).


### Podcasty: tekst, spis treści, reklamy i okładki (4.29.0-piterfy.39)

**Tekst i tłumaczenie.** Strona tekstu w odtwarzaczu podcastu składa transkrypcję w akapity (zmiana mówcy, pauza, czas), podświetla bieżącą wypowiedź i przewija się za nią; ręczne przewinięcie wstrzymuje śledzenie (po 4 s, na TV po 9 s wraca), stuknięcie wypowiedzi przewija odcinek, a długie przytrzymanie kopiuje akapit. **A−/A+** zmieniają rozmiar, jak w tekstach piosenek. Przełącznik **Tłumaczenie** pokazuje pod oryginałem polski przekład (przygaszony, mniejszy); tłumaczy serwer, więc świeży odcinek może przez jakiś czas pokazywać „tłumaczę…” i ponawiać. Dla odcinków już po polsku przełącznika nie ma. Na stronie to samo, w panelu transkryptu.

**Spis treści.** Odcinek ma spis treści z pierwszego dostępnego źródła: rozdziałów w pliku, rozdziałów z RSS, znaczników czasu w opisie odcinka („00:00 Wstęp”) albo automatycznego podziału tematycznego z transkrypcji (oznaczone „automatyczny”; tytuły to słowa kluczowe z rozdziału). Stuknięcie rozdziału przewija i odtwarza (także z pauzy), **Tekst** otwiera transkrypcję na początku rozdziału bez przewijania odcinka. Na pasku postępu są kreski rozdziałów, tytuł bieżącego rozdziału widać pod nazwą audycji, a długie przytrzymanie „następny/poprzedni” przeskakuje o rozdział. Odcinki bez żadnego źródła (około 56% kanałów) nie mają spisu; nie ma on wtedy pustego bloku.

**Pomijanie reklam.** Ustawienia → „Pomijaj reklamy w podcastach” (domyślnie włączone). Aplikacja pomija reklamy, prośby o wsparcie (Patronite) i bloki z listą sponsorów (np. „Najhojniejsi patroni raportu to…” w Raporcie o stanie świata), wykryte z rozdziałów „Reklama/Sponsor” albo z transkrypcji z czasami, tylko gdy pewność wynosi co najmniej 0,8. Po skoku pojawia się „Pominięto reklamę (0:45) [Cofnij]”; „Cofnij” wraca na początek reklamy i nie pomija jej ponownie. Jeśli sam przewiniesz do środka reklamy, nic nie jest pomijane. „Pomijaj też intro/outro” jest domyślnie wyłączone, a w menu odtwarzacza można wyłączyć pomijanie dla jednej audycji. Ustawienia pokazują licznik pominiętych minut. Odcinki bez rozdziałów i bez transkrypcji z czasami nic nie pomijają.

**Powrót po przewinięciu.** Gdy przewiniesz o co najmniej 30 s w odcinku (utworze, miksie) dłuższym niż 10 minut, pojawia się pasek „Przewinięto do 45:10 · Wróć do 12:03” i chip w odtwarzaczu, który zostaje do minuty grania w nowym miejscu. Seria szybkich przewinięć zapamiętuje pozycję sprzed całej serii, a „Wróć” można odwrócić („Do 45:10”). Pozycja przetrwa blokadę ekranu. Wyłącznik: „Podpowiedź powrotu po przewinięciu”.

**Okładki.** Okładki mają jedną oprawę (zaokrąglenia rosnące z rozmiarem, delikatny cień i obrys, poprawne proporcje), są pobierane w rozmiarze dopasowanym do miejsca i pojawiają się płynnie (bez animacji przy ograniczonym ruchu). Gdy utworu albo podcastu nie ma okładki, aplikacja i strona rysują deterministyczny zamiennik: gradient z dobranej palety, delikatny wzór i monogram albo ikonę (nuta dla muzyki, mikrofon dla podcastów). W trybie Lite zamiennik jest płaski i bez filtrów. W aplikacji powiadomienie, Android Auto, Chromecast i widget nadal pokazują domyślną ikonę.

**Nowe podcasty.** Lista ma 89 kanałów; doszło 19 polskich (technologia, bezpieczeństwo, telefony i gry: m.in. Nadgryzieni, Techstorie, Techlove, Przerwa Techniczna, Gram/OFF/ON z Komputer Świat, TyfloPodcast). Nie ma polskich, żywych podcastów o Linuxie; seria „Szpany i Dzbany” Komputer Świata jest tylko na YouTube (bez audio nie da się jej dodać).

**Serwer: tłumaczenie.** Domyślny MyMemory przyjmuje kilka tysięcy znaków dziennie, więc godzinny odcinek tłumaczy się przez kilka dni. Do codziennego użycia ustaw własny `LIBRETRANSLATE_URL` albo `OLLAMA_URL` + `OLLAMA_MODEL` w `.env` serwera (opis w `connect/stack/discover/README.md`).

#### Przewijanie w podcastach

W trakcie odcinka podcastu „następny” i „poprzedni” z powiadomienia, ekranu blokady, słuchawek, Android Auto i widgetu przewijają o 10 sekund (do przodu i do tyłu), zamiast przeskakiwać do kolejnego odcinka; powiadomienie pokazuje wtedy przyciski „−10 s” i „+10 s”. Przyciski przewijania w odtwarzaczu też przewijają o równe 10 s. Do innego odcinka przechodzi się przeciągnięciem okładki, z kolejki, albo samoczynnie po końcu odcinka. W muzyce „następny/poprzedni” działa jak dotąd. Dolny zapas listy w transkrypcji rośnie teraz z wysokością okna, więc ostatnie akapity da się przewinąć w górę widoku.

#### Stabilność serwera (4.29.0-piterfy.42)

Analiza DJ (tempo, tonacja, energia) działa w osobnym procesie z limitem 120 s, więc jeden uszkodzony lub dziwny plik nie zatrzyma kolejki; strażnik restartuje kontener beets, gdy wątek analizy milczy dłużej niż 15 minut (kontener ma `restart: unless-stopped`). Wątek audytu biblioteki startuje zawsze. Proces DJ nie zapisuje już ciągle na dysk (stałe połączenie z bazą i odpytywanie co 0,5 s zamiast 0,2 s). Po trzech odmowach klucza Last.fm (HTTP 401/403) serwer na 6 godzin przestaje pytać i zapisuje w logu: sprawdź `LASTFM_API_KEY`.

### Tryb nauki języków i stan pracy w tle (4.29.0-piterfy.43)

#### Tryb nauki języków

W oknie transkrypcji odcinka w obcym języku (aplikacja: strona tekstu w odtwarzaczu, strona: panel transkryptu) włącz **Tryb nauki**. Oryginał i tłumaczenie po polsku są wtedy widoczne obok siebie (aplikacja: od 600 dp szerokości, w poziomie i na TV; strona: na szerokim oknie), a na wąskim ekranie jedno pod drugim. Dla odcinków już po polsku przełącznika nie ma, a bez transkrypcji tryb się nie włączy (około 44% kanałów; Easy Languages i Coffee Break jej nie publikują).

- **Słowo:** dotknięcie (kliknięcie) słowa w oryginale otwiera arkusz: znaczenie, zakładka „Inne znaczenia”, zdanie z kontekstu oraz przyciski **Dodaj do powtórek** i **Odtwórz zdanie** (gra raz i się zatrzymuje). Znacznik czasu nad akapitem nadal przewija odcinek, a długie przytrzymanie akapitu go kopiuje.
- **Pętla:** **Powtarzaj zdanie** i **Powtarzaj rozdział** zapętlają fragment ze wskaźnikiem „Pętla: zdanie 3 ×2”. Pętla uwzględnia prędkość odtwarzania i kończy się po ręcznym przewinięciu poza fragment, zmianie odcinka albo zamknięciu okna.
- **Powtórki:** ekran **Powtórki** pokazuje należne słówka jedno po drugim: odsłoń tłumaczenie i oceń **Znów / Trudne / Dobrze / Łatwe**. Termin kolejnej powtórki liczy metoda SM-2 (pierwszy odstęp 1 dzień, potem 6 dni, potem odstęp razy współczynnik łatwości; ocena poniżej „Trudne” zaczyna od nowa). Słowniczek mieści do 5000 słówek na konto i jest zapisany na serwerze, więc jest wspólny dla aplikacji i strony.
- **Serwer:** tłumaczenie słów korzysta z tych samych silników co teksty piosenek (LibreTranslate, MyMemory, Ollama); do nauki ustaw własny `LIBRETRANSLATE_URL` albo `OLLAMA_URL` i `OLLAMA_MODEL`. Trasy `lang/lookup` i `vocab` opisuje `connect/stack/discover/README.md`.

#### Stan serwera: praca w tle

Karta „Stan serwera” ma grupę **Praca w tle**: wiek najstarszej prośby w kolejkach analizy DJ, fal i audytu (ostrzeżenie po 30 minutach, krytyczny po 3 godzinach), tętno wątków beets (alarm, gdy milczą, oraz osobno gdy CPU rośnie bez postępu, co oznacza zapętlenie), tempo zapisów dysku procesu DJ (ostrzeżenie powyżej 100 KB/s przez 10 minut), status Last.fm i obciążenie hosta. Alerty idą na Telegram i mail jak dotąd; domyślnie `HEALTH_NOTIFY=crit` wysyła tylko krytyczne, a ostrzeżenia dopiero po `HEALTH_NOTIFY=warn`.

#### Wdrażanie kodu DJ

`ops/deploy.sh` wdraża też kod kontenera DJ (`connect/server/*.py`, kategoria `dj`, `--only dj`): kopia zapasowa, przebudowa obrazu i odtworzenie kontenera `piterfy-dj`, restart `piterfy-connect`, test zgodności kodu w kontenerze z repo oraz cofnięcie razem z przebudową. Zmiany `Dockerfile.dj` nadal trzeba skopiować na serwer ręcznie. Szczegóły: `connect/stack/ops/DEPLOY.md`.

### Nowa strona główna, podcasty, biblioteka, ustawienia i powiadomienia (4.29.0-piterfy.44)

#### Strona główna „Teraz dla Ciebie”

Pod skrótami jest jedna lista w stałej kolejności: **Kontynuuj** (wyróżniona karta ostatniego odsłuchu z paskiem postępu i druga, mniejsza, dla drugiego rodzaju treści), **Nowe odcinki** ulubionych audycji, **Miks dnia** (miks kontekstowy dobrany do pory dnia, pozostałe jako chipy), **Odkrycia** i zwijane **Więcej** (listy przebojów, radar, półki biblioteki). Puste sekcje chowają się razem z nagłówkiem. Przycisk **Układ** pozwala wyłączać sekcje i zmieniać ich kolejność (strzałki góra/dół, „Domyślne”). Od 600 dp szerokości i w poziomie karty układają się w 2–3 kolumny.

#### Podcasty

Zakładka Podcasty pokazuje siatkę audycji ze znaczkiem liczby nieodsłuchanych odcinków (od 100 „99+”) i podpisem „N nowe” (ostatnie 7 dni). Strona audycji ma przycisk **Odtwórz** (zaczęty odcinek, a w serii najstarszy nieodsłuchany), filtry **Wszystkie / Nieodsłuchane / Pobrane / Z rozdziałami / Z transkrypcją** i sortowanie najnowsze/najstarsze, zapamiętane osobno dla każdej audycji. Lista odcinków pokazuje pasek postępu i „Zostało N min”, ukończone są przygaszone z ✓. Szczegóły odcinka (na telefonie arkusz, na tablecie panel obok listy) mają opis z linkami, spis treści i podgląd transkrypcji z „Otwórz pełną”. Postęp i stan „odsłuchany” są wspólne z biblioteką na serwerze i ze stroną. Znaczki nieodsłuchanych liczą się z indeksu budowanego w tle (tuż po instalacji ich nie ma, potem odświeżają się co 6 godzin), a filtry rozdziałów i transkrypcji sprawdzają do 25 najnowszych jeszcze niesprawdzonych odcinków.

#### Biblioteka

Listy albumów, wykonawców i playlist mają **pasek liter** (bez diakrytyków; „The ” pomijane; cyfry i inne pisma jako „#”), przełącznik **siatka/lista** (zapamiętany) i adaptacyjne kolumny. W Albumach działają łączone chipy **Pobrane**, **Z gwiazdką**, **Gatunek** i **Ostatnio dodane** (30 dni) z licznikiem „Pokazano N z M” i „Wyczyść”; wykonawcy mają filtr „Z gwiazdką”, a listy utworów „Pobrane” i „Z gwiazdką” na wczytanych utworach. Sortowanie jest zapamiętane na każdym ekranie.

#### Ustawienia

Ustawienia mają **wyszukiwarkę** (wszystkie słowa zapytania muszą wystąpić w tytule, opisie albo nazwie grupy; ignoruje wielkość liter i polskie znaki) oraz dziewięć grup: Wygląd, Odtwarzanie, Podcasty, Nauka, Powiadomienia, Pobieranie i pamięć, Serwer i połączenie, Konto i prywatność, Zaawansowane. Grupy zwijają się, a opcje mają krótkie opisy. Klucze i domyślne wartości opcji nie zmieniły się.

#### Odtwarzacz na dużym ekranie, widżet i kafelki

Od 600 × 480 dp (tablet, składany, nie TV) pełny odtwarzacz ma dwa panele: okładka i sterowanie po lewej, po prawej zakładki **Kolejka** i **Tekst** (w podcaście **Transkrypcja**); wybór zakładki i pozycja przewijania zostają po obrocie. Telefon w poziomie zachowuje dotychczasowy układ. **Widżet „Teraz gra”** ma pięć układów (od samej okładki z przyciskiem do dużego z paskiem postępu), kolory z okładki i dla podcastu bieżący rozdział oraz przyciski −10 s/+10 s (przełącznik w Ustawieniach → „Widżet i kafelki”). Kafelki szybkich ustawień: **Mix dla mnie** (miks kontekstowy jednym stuknięciem) i **Sleep timer** (15 → 30 → 60 min → do końca utworu → wyłączony).

#### Powiadomienia o nowościach i Last.fm

**Ustawienia → Powiadomienia o nowościach:** włącznik główny (domyślnie wyłączony do czasu zgody), przełączniki grup (nowe odcinki ulubionych audycji, nowe albumy ulubionych wykonawców, „odkrycie gotowe”), lista wyciszonych audycji i wykonawców, cisza nocna (domyślnie 22:00–07:00), częstotliwość sprawdzania (30 min, 1 h, 3 h, 12 h), „Sprawdź teraz” i „Wyślij próbne powiadomienie”. Aplikacja odpytuje serwer (bez FCM, więc działa też w wariancie degoogled), a powiadomienia mogą się spóźnić o okres sprawdzania i o oszczędzanie baterii producenta. „Ulubiona” audycja to oceniona jako lubiana albo z co najmniej dwoma odsłuchanymi odcinkami. Na stronie jest dzwonek **Nowości** z listą, oznaczaniem jako przeczytane, wyciszaniem i przełącznikami grup. Gdy Last.fm odrzuca klucz (403), serwer przechodzi na rekomendacje z Deezera i pokazuje w karcie zdrowia ostrzeżenie „Last.fm odrzuca klucz, używam Deezera” zamiast alarmu krytycznego; sprawdź wtedy `LASTFM_API_KEY`.

#### Jeden system wyglądu

Wspólne tokeny (odstępy 4–32 dp, promienie, typografia, kolory z wariantami jasny, ciemny i OLED oraz szklany i klasyczny) i wspólny wygląd stanów pustych, ładowania, błędu i braku sieci, każdy z jedną akcją. Belka „Brak połączenia” jest teraz bursztynowym ostrzeżeniem, a awaria serwera zostaje błędem.

### Kopie zapasowe, odporność sieci, stan usług, poranny przegląd i strona (4.29.0-piterfy.45)

#### Poranny przegląd podcastów

Przycisk **Poranny przegląd · N odcinków · ~M min** (sekcja „Nowe odcinki” strony głównej i zakładka Podcasty, w aplikacji i na stronie) składa kolejkę z nieodsłuchanych odcinków ulubionych audycji z ostatnich 3 dni, od najkrótszych. Zaczęty odcinek wznawia się od pozycji i liczy tylko pozostałym czasem. Limit łącznego czasu (20/30/45/60 min lub bez) pomija odcinek, który się nie mieści; domyślnie wchodzi najnowszy odcinek każdej audycji. Pomijanie reklam działa jak zawsze, a po starcie pojawia się „Cofnij” (przywraca poprzednią kolejkę). Bez sieci wchodzą tylko odcinki pobrane. Ustawienia (grupa Podcasty): limit czasu, „Jeden odcinek na audycję” i „Tylko ulubione audycje”.

#### Strona: Teraz dla Ciebie i podcasty

Strona startowa Piterfy ma te same sekcje co aplikacja (Kontynuuj, Odcinki, Miksy, Odkrywaj, Więcej; przycisk „Układ” ukrywa je i przestawia). Podcasty pokazują siatkę audycji ze znaczkiem nieodsłuchanych, a strona audycji filtry (nieodsłuchane, ze spisem treści, z transkrypcją), sortowanie i postęp odcinków oraz szczegóły odcinka (opis, spis treści, podgląd transkrypcji, „Oznacz jako odsłuchany”). Filtry spisu treści i transkrypcji sprawdzają 25 najnowszych odcinków audycji.

#### Stan serwera: usługi zewnętrzne i sieć

Karta „Stan serwera” ma sekcję **Usługi zewnętrzne** (Last.fm, Deezer, silniki tłumaczenia, Telegram, poczta, głos DJ, Navidrome, slskd, kanały RSS) ze stanem, czasem ostatniego sukcesu i ostatnim błędem. Odmowa klucza (HTTP 401/403) daje jeden alert z instrukcją („Popraw … w `.env`, potem `docker compose up -d --no-deps piterfy-discover`”). Grupa **Sieć** pokazuje stan Tailscale i bramy oraz informację o niedawnym restarcie, jeśli na serwerze działa `ops/netwatch.sh`.

#### Kopie zapasowe (serwer)

`ops/backup.sh` robi nocną kopię (domyślnie 03:15 po zainstalowaniu crona): spójne migawki baz SQLite (Navidrome, DJ, beets), stan discovera, ustawienia i sekrety (uprawnienia 600), z weryfikacją, retencją 7 + 4 i opcjonalnym `PITERFY_BACKUP_REMOTE`. `ops/restore.sh list` i `restore <stamp|latest> [--only …] [--dry-run]` przywracają z kopią bezpieczeństwa tego, co nadpisują. Karta zdrowia ostrzega po 36 godzinach bez kopii i alarmuje po 72. **Kopia na tym samym dysku nie chroni przed awarią dysku**; ustaw kopię zdalną. Szczegóły: `connect/stack/ops/BACKUP.md`. Cron instaluje się osobno: `ops/install-backup-cron.sh --dry-run`.

#### Wdrożenia z wieloma adresami i CI

`deploy.sh` i `update.sh` próbują adresów w kolejności: `--host`, `PITERFY_HOST`, `PITERFY_HOSTS`, plik `~/.config/piterfy/hosts` (wzór: `ops/hosts.example`), alias `thinkcentre`, i wybierają pierwszy, który jest właściwym serwerem (ma katalog stosu i kontener `piterfy-discover`). `ops/where-is-server.sh` pokazuje, który adres działa. Na GitHubie `ci.yml` uruchamia bramki na PR i push (zbiorczy status `ci-gate`), a publikacja wydania wymaga ich przejścia; opis i ochrona gałęzi: `docs/ci.md`.

### Maile Piterfy, wysyłka przez Resend i napisy w trybie Lite (4.29.0-piterfy.47)

#### Wygląd maili

Wszystkie maile serwera (alerty zdrowia, podsumowanie tygodnia, raport z odkryć, bloki DJ, kopie zapasowe, kontenery, slskd) mają jeden szablon: nagłówek z logo Piterfy i etykietą rodzaju, kolor zależny od ważności (ok, informacja, uwaga, krytyczne), przycisk „Otwórz Piterfy” i stopkę z logo, nazwą serwera i godziną. Logo jest wbudowane w wiadomość (bez zewnętrznych obrazków), mail działa w trybie ciemnym i na telefonie, a każdy ma wersję tekstową. Alerty mają sekcję „Co zrobić” z poleceniem. Nadawca: `MAIL_FROM_NAME` (domyślnie „Piterfy”), `MAIL_FROM_ADDR`, `MAIL_REPLY_TO`; nazwa serwera w stopce: `PITERFY_SERVER_NAME`; adres przycisku: `PITERFY_PUBLIC_URL`. Podgląd bez wysyłania: `python3 connect/stack/discover/mail_preview.py /tmp/podglad`; próbny mail: `docker compose run --rm --no-deps piterfy-discover --test-mail`.

#### Wysyłka przez Resend (własna domena nadawcy)

Dopóki maile idą przez Gmail, adres nadawcy to konto Gmail (Gmail podmienia obcy adres). Żeby nadawcą był `piterfy@prosinski.eu`, skonfiguruj Resend (darmowy plan: 100 maili dziennie, 3000 miesięcznie): załóż konto na resend.com, utwórz klucz z pełnym dostępem (`https://resend.com/api-keys`) oraz token Cloudflare „Edit zone DNS” ograniczony do `prosinski.eu` (`https://dash.cloudflare.com/profile/api-tokens`), po czym uruchom `ops/setup-resend.sh --dry-run`, a gdy plan się zgadza, `ops/setup-resend.sh --test`. Skrypt prosi o klucze w terminalu bez echa (albo bierze `RESEND_API_KEY` i `CLOUDFLARE_API_TOKEN` ze środowiska), dodaje domenę, wpisuje rekordy DNS (DKIM i subdomena `send`; poczty OVH na domenie głównej nie rusza), czeka na weryfikację, tworzy klucz tylko do wysyłki i wywołuje `ops/set-smtp.sh`, który wpisuje ustawienia do `.env` serwera (kopia `.env.bak-smtp-…`) i odtwarza kontenery. Bez tokenu Cloudflare `--print-records` wypisze rekordy do ręcznego wklejenia. Alert o zajętości dysku (`ops/check-disk.sh`, uruchamiany na hoście, nie w kontenerze) czyta te same ustawienia z `.env` stosu, więc po tej zmianie też przychodzi z adresu Piterfy; zapasowo, gdy wysyłka się nie uda, nadal próbuje przez msmtp. Cofnięcie: przywróć `.env.bak-smtp-…`, usuń rekordy w DNS i domenę w Resend. Szczegóły: `connect/stack/ops/DEPLOY.md`.

#### Tryb Lite: napisy z tłumaczeniem i głośność

W odtwarzaczu Lite przycisk napisów otwiera panel: bieżąca linia (tekstu piosenki albo transkrypcji podcastu) jest podświetlona i śledzona, ręczne przewinięcie wstrzymuje śledzenie (wraca po 6 s albo przez „Śledź”), dotknięcie linii przewija utwór, **A−/A+** zmienia rozmiar, a przełącznik tłumaczenia pokazuje pod linią polskie tłumaczenie. W DOM jest tylko kilka linii wokół bieżącej. Na pasku odtwarzacza i na ekranie „Teraz gra” jest dotykowa głośność (suwak, −/+ i wyciszenie). Na iPadzie Safari ignoruje `audio.volume`, więc głośność idzie przez Web Audio (wzmocnienie), uruchamiane po pierwszym dotknięciu; gdy się nie da, suwak jest nieaktywny z podpowiedzią „użyj przycisków głośności na boku”. W Lite nie ma już osobnych okien „♫ Tekst”, pełnego transkryptu, „Szukaj w transkrypcjach” ani trybu nauki języków (są w pełnym trybie). Start Lite jest lżejszy: 28 plików zamiast 39 i o 31% mniej bajtów.

### Szybszy start aplikacji i płynniejsze listy (wydajność)

Aplikacja robi mniej przy zimnym starcie: planowanie zadań w tle i kanały powiadomień idą do osobnego wątku, a ręcznie napisany Baseline Profile mówi systemowi, które ścieżki (start, ekran główny, listy, odtwarzacz, podcasty) skompilować z góry. Okresowe zadania synchronizacji ulubionych i podcastów nie zerują już swojego okresu przy każdym otwarciu aplikacji, a powrót do aplikacji nie zostawia po sobie nowego wątku. Efekt zależy od telefonu; pomiary i instrukcja ręcznego sprawdzenia: `docs/performance.md`.

### Zużycie i pamięć podręczna (Android)

W **Ustawieniach → Pobieranie i pamięć → Zużycie i pamięć podręczna** widać, ile miejsca zajmują okładki, transkrypcje i rozdziały podcastów oraz inne pliki tymczasowe (głosy DJ, karty do udostępnienia, pobrane aktualizacje). Każda z tych kategorii ma przycisk **Wyczyść** z potwierdzeniem; poniżej, tylko do odczytu, są rozmiary Twoich pobrań i pamięci strumieniowania. Czyszczone są wyłącznie dane, które aplikacja może pobrać albo zbudować od nowa: pobrań nie kasuje nigdy ani to okno, ani sprzątanie w tle (usuwasz je jak dotąd w Pobranych).

Mniej więcej raz na dobę, tylko podczas ładowania telefonu, aplikacja sprząta sama: transkrypcje i rozdziały starsze niż 90 dni (i ponad 30 MB, od najstarszych), głosy DJ starsze niż doba (i ponad 30 MB), osierocone pliki tymczasowe `dj-*.wav` starsze niż godzina, karty do udostępnienia starsze niż 7 dni i pobrane paczki aktualizacji starsze niż 7 dni. Pliki świeże zostają, bo mogą być w użyciu. Rozmiar okładek nadal ogranicza ustawienie „Rozmiar cache dla okładek”.

### Spójność pobrań (Android)

Gdy plik pobrania zniknie poza aplikacją (czyszczenie danych, menedżer plików), lista pobrań może pokazywać utwór, którego już nie ma. Raz na dobę, podczas ładowania, aplikacja porównuje listę z indeksem pobrań i usuwa wpisy wskazujące na nic; to samo zrobi przycisk **Sprawdź spójność pobrań teraz** w oknie „Zużycie i pamięć podręczna”.
Nigdy nie kasuje pobranego utworu, który nadal jest na urządzeniu: wpisy bez listy zostają i są tylko zgłaszane, a przy trwających pobraniach, zewnętrznym folderze albo podejrzanie wielu rozbieżnościach naraz nie zmienia niczego.

### Wyszukiwanie zunifikowane: biblioteka, podcasty, transkrypcje i słówka

Jedno pole szuka teraz we wszystkim naraz. **Aplikacja:** ekran Szukaj pokazuje sekcje Wykonawcy, Albumy, Utwory, **Podcasty** (audycje poziomo i odcinki pod spodem), **W transkrypcjach** (fragment rozmowy ze zaznaczoną frazą, audycją i momentem; stuknięcie otwiera odcinek od tego miejsca) oraz **Słówka** (słowo, znaczenie i zdanie z trybu nauki; stuknięcie otwiera kartę słowa). Pasujące fragmenty są podświetlone (bez względu na wielkość liter i znaki diakrytyczne, a słowa zapytania mogą stać osobno), a odcinki podcastów nie mieszają się już z muzyką: „Odtwórz wszystkie wyniki” gra tylko muzykę. Audycja z wyników otwiera stronę audycji. Sekcje pojawiają się, gdy źródło odpowie, puste znikają; jeśli któreś źródło zawiedzie, a inne mają wyniki, widać je z cichą uwagą „Część źródeł nie odpowiedziała”, a nie błąd. **Bez sieci** szukasz tylko w pobranych utworach i odcinkach oraz w ostatnio znanych słówkach (uwaga „Offline: szukam tylko w pobranych i w zapisanych słówkach”); gdy nic tam nie ma, ekran mówi, że jesteś offline, a nie „nic nie znaleziono”. Słówka są przeszukiwane tylko wtedy, gdy używasz trybu nauki. Nie ma nowego endpointu serwera: korzysta z `search3` Navidrome, `GET /piterfy-api/transcript/search` i `GET /piterfy-api/vocab`, a zapytania nie trafiają do żadnych innych usług.

**Strona (pełny tryb, nie Lite):** karta na stronie Podcasty nazywa się teraz „Szukaj w podcastach i słówkach”: pod trafieniami z transkrypcji dokłada sekcje **Audycje** (link do audycji), **Odcinki** (przycisk „Odtwórz”) i **Słówka**. Tryb Lite zostaje bez zmian (bez wyszukiwania w transkrypcjach i słówkach).

### Tryb Lite na iPhonie SE (2016) i innych starych telefonach: mniej pracy w tle

Tryb Lite robi teraz mniej pracy, gdy po prostu gra muzyka i nic się nie dzieje na ekranie:

- **Regulator timerów** (`lite-governor.js`, tylko w Lite): krótkie cykliczne odświeżanie (co 0,25-1 s), których w aplikacji Navidrome i dodatkach było kilkanaście, tyka najwyżej co 1 s. Przy ukrytej karcie bez muzyki nie tyka wcale, a przy zablokowanym ekranie z muzyką co najwyżej co 5 s (zapis postępu i dokładanie utworów dalej działają). Krótkie „poczekaj, aż moduł się załaduje” (poniżej 250 ms) i długie timery (od 5 s) zostają bez zmian.
- **Mniej przeglądania strony przy odtwarzaniu:** odtwarzacz Navidrome przerysowuje czas i pasek postępu co chwilę, a każda taka zmiana uruchamiała pełne przeglądanie strony przez Piterfy. W Lite zmiany wewnątrz odtwarzacza nie uruchamiają go, a kolejne przeglądania dzieli co najmniej 400 ms.
- **Lżejszy start:** interfejs podcastów (`why.js`, `podcast.js`, `podcast-ux.js`, ok. 68 KB) ładuje się po załadowaniu strony i chwili spokoju albo przy pierwszym dotyku, a nie na starcie. Start Lite to 25 plików i ok. 417 KB (było 28 i 485 KB, a przed pierwszym odchudzaniem 39 i 701 KB), plus mały regulator timerów.
- **Głośność na iPhonie:** iPhone ma przyciski głośności na boku, więc Lite nie pokazuje tam suwaka i **nie dotyka Web Audio**. Wcześniej suwak kierował cały dźwięk przez dodatkowy graf `AudioContext`, co na starym iPhonie może przerywać dźwięk i psuć odtwarzanie przy zablokowanym ekranie. Na iPadzie suwak działa jak dotąd (tam bez Web Audio nie ma regulacji z aplikacji).

**Małe ekrany (320×568):** na iPhonie SE pierwszej generacji pełny ekran „Teraz gra” mieści się teraz w 320 pt bez przewijania w bok: rząd poprzedni/odtwarzaj/następny i pięć małych przycisków poniżej zwężają się (przyciski ≥ 48 px, odtwarzaj 88 px), tytuł zawija się do dwóch linii, a wykonawca do jednej z „…”. Przy niskim oknie (pasek adresu i dolny pasek Safari zostawiają ok. 460 pt) okładka się zmniejsza, a poniżej 480 pt znika, żeby wszystkie przyciski były widoczne bez przewijania. Sprawdzone w wbudowanej przeglądarce przy 320×568, 320×460 i 568×320 (poziomo: bez przewijania w bok, ekran przewija się w pionie); prawdziwego iPhone'a SE z Safari 15 nie było.

Czego nie sprawdzono: nie było fizycznego iPhone'a SE, więc wszystko wyżej to zmiany z przeglądu kodu i testów (`lite-perf.test.cjs`, `lite-governor.test.cjs`, `lite-budget.test.cjs`), a nie zmierzony zysk.

**Jak zmierzyć na iPhonie SE (z Maca):** w iPhonie włącz Ustawienia → Safari → Zaawansowane → Inspektor WWW, podłącz kablem, na Macu Safari → menu Develop → [nazwa iPhone'a] → aplikacja Piterfy. W zakładce **Osie czasu** nagraj 30 s przy grającej muzyce i przewijaniu listy, potem sprawdź:

- **CPU:** średnie obciążenie wątku głównego podczas samego odtwarzania (przy ekranie „Teraz gra”) powinno być niskie, bez regularnych pików co 0,5-1,5 s; piki co 1 s to wciąż odświeżanie z timerów.
- **Rendering (klatki):** klatki dłuższe niż 16 ms przy przewijaniu strony startowej i listy; sprawdź, czy przy zwykłym odtwarzaniu pojawia się „Layout”/„Styles” bez dotyku ekranu.
- **JavaScript i zdarzenia:** które funkcje wołają timery (`heroCover`, `qualityBadge`, `smartPlay`, `mount`, `observe`); jeśli jakaś dominuje, to ona jest następnym kandydatem do odchudzenia.
- **Sieć:** liczba i rozmiar żądań przy zimnym starcie PWA (próg orientacyjny: 25 plików Lite).

Dla porównania nagraj to samo z `?lite=0` (pełna wersja) i z Lite z poprzedniej wersji aplikacji.

### Strona: spójny wygląd, jedne komunikaty i dostępność (web)

Strona ma teraz tokeny projektowe `--pf-*` w `piterfy.css` (skala czcionek 11–28 px, promienie, odstępy, kolory stanów i nakładek); opis, zasady i test pilnujący, żeby „gołych” kolorów i rozmiarów czcionek nie przybywało, są w `docs/design-tokens-web.md`. Wygląd się praktycznie nie zmienił (rozmiary idą do najbliższego stopnia skali). Akcent zielony podąża teraz za kolorem motywu okolicznościowego także tam, gdzie wcześniej był na stałe zielony.

Komunikaty w całej stronie (zapisano, nie udało się, „Cofnij”) idą przez jedno wejście `PiterfyStatus.toast`, a puste panele i błędy mają wspólny wygląd i role dla czytników ekranu (`stateHtml`/`stateNode`). Gdy urządzenie jest offline albo serwer nie odpowiada, akcje wymagające serwera (radio wykonawcy i albumu, przyciski DJ-a) są wyszarzone, a dotknięcie mówi dlaczego, zamiast kończyć się błędem. Dostępność: widoczny fokus z klawiatury, cele dotykowe co najmniej 44 px na telefonie, w Lite okno „Teraz gra” przenosi fokus do siebie i oddaje go przyciskowi, który je otworzył, a przycisk otwierający ma `aria-expanded`. Nazewnictwo: „Ulubione” zamiast „Polubione”.


### Spójne odstępy, kolory i dostępność w układach Androida

To porządki w wyglądzie od środka, bez zmiany tego, jak aplikacja wygląda (poza poprawkami kontrastu niżej):

- **Odstępy z tokenów:** margines i dopełnienie w układach idą z `@dimen/piterfy_space_*` zamiast ~1800 twardych `Ndp` (skala 4/8/12/16/24/32 dp i drobne stopnie 1/2/6/10/18/20 dp). Nowy układ nie może mieć twardego dp, a test pilnuje, żeby ich liczba nie rosła.
- **Kolory bez `#RRGGBB`:** kolory zależne od motywu idą z atrybutów Material3, a te o stałej wartości (na okładce, na stałej ciemnej powierzchni odtwarzacza, ekran TV) z `piterfy_fixed_colors.xml`.
- **Kontrast:** nowy test liczy kontrast WCAG dla motywu jasnego, ciemnego, OLED i wszystkich motywów wyglądu. Poprawione: obrys w motywie ciemnym i OLED jest wyraźniejszy, a w kilku motywach wyglądu (Noir Neon, Boże Narodzenie, Biało-czerwony, Sakura, Złoto, Halloween, Wiosna) tekst na przyciskach akcentu ma lepszy kontrast (czasem czerń zamiast bieli).
- **Dostępność:** wszystkie ikony i przyciski bez opisu dostały opis dla TalkBack (albo zostały oznaczone jako ozdobne), przyciski sterowania odtwarzaczem na tablecie i w poziomie oraz przyciski „więcej” na listach mają obszar dotyku 48 dp, a przyciski narzędzi tekstu piosenki rosną razem z rozmiarem czcionki.
- **Nie sprawdzono na urządzeniu:** wygląd po zamianach (głównie 3/5/7/9 dp na najbliższy token, powiększone przyciski) oraz czytanie przez TalkBack i czcionka 200%.

Szczegóły i lista wyjątków: `docs/design-tokens-android.md`.

## Spójność i UX: komunikaty, ustawienia, język (Piterfy)

- **Jeden system komunikatów.** Krótkie komunikaty (sukces, informacja, błąd, „Cofnij”) pokazują się teraz zawsze w tym samym miejscu i stylu, nad dolną nawigacją lub w oknie, które jest otwarte, a nie jako różne dymki systemowe. Błędy zostają dłużej, mają wyjaśnienie po ludzku i, gdy ma to sens, akcję „Spróbuj ponownie”. Czytnik ekranu ogłasza je od razu.
- **Najczęściej zmieniane.** Na górze Ustawień jest rozwinięta sekcja z kilkoma opcjami, które zmienia się najczęściej (domyślnie motyw, język, ciągłe odtwarzanie, tylko Wi-Fi…). Z czasem dopasowuje się do tego, co zmieniasz na tym telefonie; licznik jest tylko lokalny i nigdzie nie jest wysyłany.
- **Przywróć domyślne.** Na końcu każdej grupy ustawień (poza Serwerem i Kontem) jest wiersz „Przywróć domyślne”. Pyta o potwierdzenie i cofa tylko opcje tej grupy; adres serwera, konto, uprawnienia, foldery i pobrana muzyka są nietykalne.
- **Jednolite nazwy.** W całej polskiej wersji: „utwór” (nie piosenka), „wykonawca”, „audycja” (podcast, nie kanał), „ulubione” (nie polubione). Pełny słownik: `docs/terminology.md`. Wersja angielska jest teraz kompletna i nie zawiera polskich opisów.
- **Testy UI.** W `.maestro/` jest sześć krótkich przepływów (start, odtwarzanie, podcast z rozdziałami, wyszukiwanie, ustawienia, pamięć podręczna). Uruchamianie: `docs/ui-testing.md`.

## Stany ekranów i brak sieci (Piterfy)

- **Jeden wygląd pustych list, ładowania i błędów.** Zakładki Podcasty i Radio na ekranie głównym, wyszukiwarka stacji radiowych i wybór playlisty używają tego samego wspólnego stanu co reszta aplikacji (ikona, jedno zdanie, jedna akcja). Przy braku sieci pusta lista nie twierdzi „nic tu nie ma”, tylko proponuje „Spróbuj ponownie”. Lista utworów playlisty ma szkielet zamiast kręciołka.
- **Jedna belka o połączeniu.** Belka u góry używa tych samych słów co komunikaty błędów; gdy już mówi o braku sieci lub niedostępnym serwerze, ten sam błąd nie pojawia się drugi raz na dolnym pasku. HTTP 501 nie jest traktowany jak awaria.
- **Akcje bez serwera nie znikają ani nie czekają na błąd.** Miks, DJ (nowa sesja i zmiana klimatu), odświeżanie audycji i pobieranie (kolejka, playlista, odcinki) bez sieci pokazują krótko, czego brakuje; przyciski pobierania są dodatkowo wygaszone. Radio internetowe działa przy martwym serwerze, a bez internetu mówi, że brakuje sieci.
- **Nie sprawdzono na urządzeniu:** wygląd stanów w oknach, wygaszanie przycisków i opisy dla TalkBack oraz zachowanie belki i paska błędów przy zmianie sieci.

Szczegóły: `docs/ui-states.md`.

## Jedno menu akcji i jedno „Kontynuuj” (Piterfy)

- **Te same akcje w tej samej kolejności wszędzie.** Menu utworu, albumu, wykonawcy, playlisty, odcinka, kolejki, historii i „Posłuchaj później” układa się według jednej reguły: odtwarzanie, kolejka, pobrania, porządkowanie, udostępnianie i przejścia, edycja, a **usuwanie zawsze na końcu**. Ta sama akcja ma wszędzie ten sam napis („Odtwórz jako następne”, „Dodaj do kolejki”, „Usuń pobranie”…). Na listach, na których menu otwierało się tylko długim przytrzymaniem, TalkBack ma teraz czynność „Więcej opcji”.
- **Menu odcinka na stronie audycji i kolejka odtwarzacza** korzystają z tego samego budowniczego co arkusze, więc znikły angielskie i polskie napisy wpisane na stałe (np. „Natychmiastowy mix mix”).
- **„Kontynuuj” działa wszędzie tak samo.** Zaczęte = co najmniej 10 s odsłuchu; skończone = do końca zostało nie więcej niż 15 s albo 5% (zależnie od tego, co mniejsze), jak na serwerze. Ta sama zasada obowiązuje na ekranie głównym, w Muzyce i Podcastach, w Androidzie Auto, w przygotowaniu offline i na stronie; półka ma najwyżej 20 pozycji, od ostatnio słuchanego. Odcinek, który oznaczysz jako odsłuchany, znika z „Kontynuuj” także na serwerze. Wcześniej ten sam odcinek bywał „do kontynuowania” na ekranie głównym i „skończony” w Androidzie Auto.
- **Nie sprawdzono na urządzeniu:** kolejność wierszy w arkuszach i wygląd po przestawieniu, menu w historii i „Posłuchaj później”, czynność „Więcej opcji” w TalkBack, półki „Kontynuuj” z prawdziwymi danymi.

Szczegóły i dodawanie akcji: `docs/ui-actions.md`.

## Odtwarzanie przy zmianie i zrywaniu sieci (Piterfy)

- **Błąd sieci nie kończy już grania.** Przejście Wi‑Fi ↔ LTE, tunel albo restart serwera przy wdrożeniu: odtwarzacz ponawia próbę po 1, 2, 4, 8, 15 i 30 s (najwyżej 6 razy), od tego samego miejsca utworu. Ponawiane są błędy przejściowe (sieć, przekroczenie czasu, 408/429/502/503/504).
- **Bez sieci wcale** próby nie są zużywane: odtwarzanie czeka na jej powrót (do 30 min) i rusza od razu, gdy sieć się pojawi.
- **Błędy trwałe** (logowanie, brak pliku, zły format) i wyczerpany limit prób działają jak dotąd: pasek z błędem i „Spróbuj ponownie”. Pauza albo wybór innego utworu przerywa ponawianie, nic nie rusza samo.
- **Bufor:** po przerwie na doładowanie granie rusza po 8 s zapasu zamiast 5 s (nigdy więcej niż „bufor wstępny” z ustawień).
- **Nie sprawdzono na urządzeniu:** prawdziwe przełączanie Wi‑Fi ↔ LTE, tryb samolotowy i tunel; testy sprawdzają tylko logikę decyzji.
### Praca w tle: gdy system zatrzymuje muzykę (Android)

Telefony Xiaomi, Redmi i POCO (HyperOS/MIUI) oraz kilku innych producentów zatrzymują aplikacje w tle, żeby oszczędzać baterię, i potrafią przerwać odtwarzanie.
**Ustawienia → Odtwarzanie → Praca w tle** pokazuje, czy optymalizacja baterii jest włączona dla Piterfy, jedno zdanie o ostatnich 7 dniach
(np. „telefon zamknął Piterfy 10 razy, ani razu w trakcie muzyki”; gdy zamknięcia trafiały w muzykę, a oszczędzanie baterii jest włączone, dochodzi rada), pięć
ostatnich zatrzymań (godzina i powód) oraz osobno, szarym tekstem, zwykłe zamknięcia, które do podsumowania się nie liczą. Wszystko zostaje na telefonie; dane są dostępne od Androida 11.
Przyciski **Otwórz ustawienia baterii** (lista aplikacji: wybierz dla Piterfy „Nie optymalizuj”) i, na Xiaomi, **Otwórz Autostart** są przypięte na dole okna i zawsze widoczne; przewija się tylko treść.
Po dwóch zatrzymaniach w tygodniu aplikacja raz na dwa tygodnie podpowie to sama. Nie sprawdzono na prawdziwym HyperOS.

### Dziennik awarii (Android)

Gdy aplikacja się wywróci (nieobsłużony wyjątek), Piterfy zapisuje na telefonie krótki wpis: datę, wątek, klasę wyjątku, komunikat i skrócony ślad stosu (do 5 tys. znaków, z początkiem i z końcem, żeby zostało miejsce awarii i przyczyna „Caused by”).
**Ustawienia → Zaawansowane → Dziennik awarii** pokazuje ostatnie 15 awarii (data, klasa, komunikat). **Kopiuj** wkłada cały dziennik do schowka razem z wersją aplikacji i modelem telefonu, żeby można go było wkleić do zgłoszenia; **Wyczyść** usuwa wpisy (z „Cofnij”).

- **Bez zgody nic nie jest wysyłane.** Dziennik leży w jednym pliku w pamięci aplikacji. Raport trafia tylko na serwer Piterfy, na którym jesteś zalogowany (HTTPS), i tylko gdy stukniesz **Wyślij na mój serwer** (dziennik albo ekran awarii) lub włączysz **Ustawienia → Zaawansowane → Wysyłaj raporty awarii na mój serwer** (domyślnie wyłączone; wtedy idzie przy następnym starcie aplikacji). Raport zawiera wersję aplikacji i Androida, model telefonu, klasę wyjątku, komunikat i ślad stosu; bez identyfikatorów urządzenia. Nie ma nowych uprawnień.
- **Na serwerze** raporty są w `discover/state/connect/crash-<skrót konta>.json` (100 najnowszych na konto, najwyżej 60 nowych na godzinę, powtórki pomijane, sekrety maskowane drugi raz). Zestawienie, najczęstsze na górze: `docker exec piterfy-connect python /app/crash_core.py`.
- **Sekrety są usuwane przed zapisem:** zapytania w adresach URL (`?u=…&t=…&s=…`), loginy w adresie, nagłówki `Authorization` i `Cookie`, tokeny `Bearer`/`Basic` oraz parametry `u=`, `t=`, `s=`, `p=`, `token=`, `apiKey=`, `password=` zamieniają się na `[redacted]`.
- **Ekran awarii** pozwala wysłać raport, włączyć automatyczne wysyłanie i uruchomić aplikację ponownie (wcześniej ten ostatni przycisk sam kończył się awarią). Dziennik zawija obsługę z CustomActivityOnCrash i zawsze oddaje jej ten sam wyjątek; błąd zapisu dziennika nigdy nie zastępuje prawdziwej awarii.
- **Czego tu nie ma:** awarie natywne (SIGSEGV), brak odpowiedzi aplikacji (ANR) i zabicie procesu przez system, bo to nie są wyjątki Javy; zabicia są w oknie **Praca w tle**. Sprawdzono na emulatorze (awaria wywołana z adb), nie na fizycznym telefonie.
## Diagnostyka głównego wątku: StrictMode (Piterfy, tylko debug)

- **Co to jest.** W buildach debug aplikacja włącza StrictMode i tylko loguje: odczyty i zapisy dysku, sieć na głównym wątku oraz niezamknięte strumienie, bazy i wycieki aktywności. W wydaniu nie robi nic.
- **Jak zobaczyć naruszenia.** Podłącz telefon i uruchom `adb logcat -s StrictMode`; każdy wpis ma ślad stosu wskazujący miejsce w kodzie.
- **Pamięć „ostatnio znane” list** (półki ekranu głównego i Biblioteki) czyta i zapisuje plik w tle (`PiterfyBackground`), a świeża odpowiedź serwera nigdy nie jest przykrywana starszą listą z dysku.

## Funkcje, których serwer nie ma (Piterfy)

- **Pamięć o niewspieranych funkcjach.** Navidrome nie obsługuje podcastów Subsonica. Po pierwszej odpowiedzi HTTP 501 aplikacja zapamiętuje, że ten serwer nie ma danej funkcji, i przez dobę nie pyta o nią ponownie (dotąd każde wejście w Podcasty wysyłało 2–3 zbędne zapytania). Ekrany wyglądają tak samo jak wcześniej, bo odpowiedź i tak nie była „udana”.
- **Co NIE jest zapamiętywane.** Błędy 500/502/503/504, przekroczenia czasu i brak sieci nigdy nie wyłączają funkcji; 404 liczy się tylko dla kilku opcjonalnych list (podcasty, stacje radiowe, udostępnienia, zakładki) bez identyfikatora. Pamięć dotyczy jednego adresu serwera, więc po przełączeniu na inny serwer zaczyna od zera, a po dobie wygasa sama (serwer mógł zostać zaktualizowany).
- **Foldery muzyczne bez zapytań o okładki.** Lista „Foldery z muzyką” i indeks wykonawców nie wysyłają już do serwera `getCoverArt` z nazwą w roli identyfikatora (zawsze błąd 70 „Artwork not found”); od razu pokazują ikonę folderu.
