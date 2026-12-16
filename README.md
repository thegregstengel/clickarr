<p align="center">
  <img src="brand/png/logo-stacked-transparent-1024.png" alt="Clickarr" width="320">
</p>

<h3 align="center">Turn your media library into TV.</h3>

<p align="center">
  An open-source Android TV app that gives your Plex or Jellyfin library a channel lineup, a program guide, and a remote-control experience. Something is always on. Just change the channel.
</p>

<p align="center">
  <a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/badge/license-MIT-1479FD"></a>
  <a href="https://github.com/thegregstengel/clickarr/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/thegregstengel/clickarr?color=7E4DFD&label=release"></a>
  <img alt="Platforms" src="https://img.shields.io/badge/platforms-Android%20TV%20%7C%20Google%20TV%20%7C%20Fire%20TV-0CE568">
  <a href="https://clickarr.net"><img alt="Website" src="https://img.shields.io/badge/web-clickarr.net-00ACFF"></a>
  <img alt="Server" src="https://img.shields.io/badge/server-Plex%20%7C%20Jellyfin-E5A00D">
</p>

---

## The idea

Media servers all work the same way: open the app, browse, pick a show, pick an episode, press play. That is a video store, not television.

Clickarr flips it:

**Open the app. Something is already playing. Change channels. Watch.**

You build virtual channels out of your own library. Channel 10 is sitcoms, channel 20 is Star Trek, channel 50 is Christmas movies in December. Each channel runs a schedule. Tune to channel 10 at 7:17 PM and you land seventeen minutes into whatever is airing, exactly like turning on a TV. Leave and come back later and the channel has kept going without you.

<p align="center">
  <img src="site/assets/screens/player.png" alt="Playback with the channel overlay" width="760">
</p>

## What it looks like

Screens from the app as it stands, taken on the Android TV emulator by the test suite on every push.

<table>
  <tr>
    <td width="50%"><img src="site/assets/screens/guide.png" alt="Program guide"><br><sub><b>Guide.</b> Two hours across, a now-line, a 16:9 live inset of what is playing, a preview card with artwork, air dates, ratings, and synopsis, plus Favorites and channel groups in the top bar.</sub></td>
    <td width="50%"><img src="site/assets/screens/editor.png" alt="Channel editor"><br><sub><b>Channel editor.</b> Build from a library (genres, decades, years, ratings, exclude collections, title multi-select), combined cross-library sources, Recently Added, or bulk collections and playlists; in order or shuffled.</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="site/assets/screens/suggest.png" alt="Suggested channels"><br><sub><b>Suggest channels.</b> A practical starting lineup from what you own: rerun channels, collections, genre themes, decades, a movie channel.</sub></td>
    <td width="50%"><img src="site/assets/screens/household.png" alt="Household settings"><br><sub><b>Household.</b> Several TVs in one home share channels and agree on the schedule over your Wi-Fi. No extra server required.</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="site/assets/screens/holidays.png" alt="Holiday channels"><br><sub><b>Holiday channels.</b> Valentine's Day, Easter, Halloween, Thanksgiving, and Christmas, on air only in the run-up and back every year.</sub></td>
    <td width="50%"><img src="site/assets/screens/setup.png" alt="First-run setup"><br><sub><b>Setup.</b> Plex: a code on your phone, or an address and token. Jellyfin: the server's address, then Quick Connect or a password. Your sign-in stays on the TV and is never synced.</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="site/assets/screens/jellyfin.png" alt="Jellyfin sign-in"><br><sub><b>Jellyfin.</b> Quick Connect from any Jellyfin app, or a username and password sent once; only the token is kept.</sub></td>
    <td width="50%"><img src="site/assets/screens/jellyfin-settings.png" alt="Jellyfin settings"><br><sub><b>One server per TV.</b> Settings has a Plex section and a Jellyfin section; the one you do not use is switched off.</sub></td>
  </tr>
</table>

## Get it

Clickarr is a single APK that you sideload. There is no Clickarr server, container, or cloud account.

- **Nightly** (debug build of `main`, changes daily): in the Fire TV Downloader app enter `clickarr.net/nightly`, or fetch it from the [nightly pre-release](https://github.com/thegregstengel/clickarr/releases/tag/nightly). Once installed, Settings, About updates Clickarr in place from then on.
- **Release** (signed, minified, updated when something is worth releasing): in Downloader enter `clickarr.net/apk`, or fetch it from [GitHub Releases](https://github.com/thegregstengel/clickarr/releases/latest). Settings, About on the Release channel updates it in place.

Nightlies are signed with one long-lived key, so each one installs over the last. Release builds use a different key; switching channels means uninstalling once.

## What it does today

Everything below is in the nightly and has been exercised on real Fire TV Sticks as well as the emulator.

- **Plex or Jellyfin.** One server per TV, chosen at first run ([ADR 0022](docs/adr/0022-jellyfin-alongside-plex.md)). Plex signs in with a code at plex.tv/link; Jellyfin with Quick Connect or a password. Settings has a section for each; the one you do not use is disabled.
- **Channels** from a library (genre, decade, year range, content-rating, and exclude-collection filters, multi-select titles with 0-9 / A-Z jump), combined cross-library sources, **Recently Added**, collections, and playlists (including bulk creation for multiple collections or playlists at once). In order (with **Restart from episode 1 / start**) or shuffled with Scheduler v3 anti-repeat spacing. Back to back, or padded to 15, 30, or 60-minute slots with a "Coming up next" promo between programs: the next show's backdrop, time, and synopsis over its theme music.
- **Channel groups, reorder, and delete** on Settings, Channels: create named mood or household views (such as Kids or Background TV) that appear in the top bar alongside Guide and Favorites and sync across your household without duplicating channels. Reorder or delete regular channels in place; holiday channels keep their numbers and support genres, collections, playlists, TV shows, or hand-picked movies.
- **Episodes in a row.** A shuffled channel can still play two, three, or a range of one show's episodes back to back in aired order before moving on; a channel of several shows alternates between them.
- **Suggest channels.** Reads your library once and proposes up to 24 starter channels: rerun channels, collections (including merged cross-library collections), playlists, Recently Added, TV networks and movie studios, genre themes, strong decades, and a shuffled movie channel.
- **Keep lineups current.** Once a day Clickarr re-reads every channel's source from your server, so new episodes join at the next program boundary without anyone pressing Refresh.
- **Guide** two hours across with a now-line, a live 16:9 playing video inset while you browse, a preview card with original air/release dates and content ratings, favorites, channel groups, Menu-to-Settings shortcuts, and numeric channel entry. In the player, Left focuses the Audio & video gear; Right opens the mini-guide of upcoming programs.
- **Player** that tunes in mid-program like television, with pause, resume, **Start Over**, **Instant Replay (`-10s`)**, **Last Channel / Recall**, **Jump to Live**, an overlay with channel icons, a subtle stream-delivery badge (**Direct Play**, **Remux**, or **Transcode**), Up Next, live channel-name preview during numeric entry (OK commits immediately), and automatic advancement at each boundary. **Playback & streams** from Left → OK offers quick controls (Pause/Resume, Start Over, Previous channel, and an in-player **Sleep timer** including **End of this program**) alongside server version, audio, and **Subtitles** track pickers (Plex and Jellyfin). Right opens a **surfable mini-guide** where Up/Down peeks other channels and OK tunes straight in. **Captions** in your language: off by default, on in Settings or with a hold of OK (including burned-in Plex transcode captions). A mid-programme stream drop reconnects at the live position. Double-Back asks before leaving Clickarr; Home stops the tune so channel audio cannot resume under another app.
- **Sleep timer** and still-watching stop playback and show a bouncing Clickarr logo on black; any button tunes back in live. Back on the sleep UI wakes or dismisses instead of dumping to the TV home screen.
- **Deterministic schedules.** A channel is a function from time to program; every TV computes the same answer from the same frozen lineup, so nothing drifts and nothing streams between TVs.
- **Households.** TVs pair over the LAN with a PIN over TLS with pinned certificates. One coordinates, the others cache the lineup and keep playing if it is off; members pick up new channels after join. Manual coordinator migration when the coordinating TV moves on.
- **Google Drive sync** as the alternative to a LAN household: backup, restore, and TVs in different homes on one lineup, as long as they use the same media server. TV code sign-in, no Google Play Services ([ADR 0020](docs/adr/0020-sync-mode-lan-household-or-google-drive.md)).
- **Tell Plex or Jellyfin what you watched,** off unless you turn it on. Episodes you sit through are marked watched, measured from the player's own position so tuning in for the ending does not count; optionally the running position too, for Continue Watching.
- **Settings lock.** A four-digit code on an on-screen pad covers Settings and the channel editor; the guide and watching stay open. Per TV, never synced.
- **Appearance and time.** Five themes (Clickarr navy, Dark, a slate Light, Dracula, and **80s Cable**), three sizes, a clock in the shell, automatic network time and a time zone. The Favorites tab can be hidden.
- **Updates and diagnostics.** Check, download with checksum, and install from Settings, About, on a nightly or release channel. Settings, Diagnostics provides D-pad scrollable, searchable, filterable logs persisted across restarts, a System & channels summary, and an opt-in **View in browser** temporary LAN web viewer — tokens never included. Reproducible release builds verified in CI.

## How it works

```text
                 Plex or Jellyfin server
                             │
                             │  metadata + direct video stream
                             ▼
                      ┌──────────────┐
                      │ Clickarr APK │
                      │  channels    │
                      │  scheduler   │
                      │  guide       │
                      │  player      │
                      └──────────────┘
```

A few decisions shape everything else:

- **A channel is a function from time to program.** Schedules are never stored or synced. They are recomputed from a frozen lineup, a start time, and a seed, so every device gets the same answer for "what is on channel 10 at 7:17 PM" without talking to each other.
- **Video goes straight from your server to the TV.** Clickarr never proxies media. The server still does direct play or transcoding; Clickarr asks for the right item at the right offset.
- **Multiple TVs form a household over the LAN, or sync through Google Drive.** Pick one in Settings. Either way the household shares channels, never credentials.
- **Media server credentials never leave the device they were entered on.** Each TV signs in itself, and the token lives in that TV's Android Keystore.
- **Fire TV is a first-class target.** Nothing depends on Google Play Services. Sideload the APK and go.

The full reasoning, with the options that were considered and rejected, is in the [architecture proposal](docs/architecture-proposal.md). The living summary is [docs/architecture.md](docs/architecture.md), and each decision has an [ADR](docs/adr/README.md).

## Platforms

Clickarr targets **Android TV**, **Google TV**, and **Fire TV** (Fire OS 6+ via sideload). That is the supported product.

Phones and tablets may sideload the APK and open it (the app declares a normal `LAUNCHER` entry alongside `LEANBACK_LAUNCHER`, and does not require Leanback to install). Mobile and tablet are **unsupported**: the UI is built for a D-pad remote and a TV, not touch. Web, Apple TV, and other platforms are not planned.

| Target | Status |
|---|---|
| Amazon Fire TV (Fire OS 6+) via sideload | Maintainer-tested on Fire TV Sticks (including a two-Stick household). The home-row tile is square by Fire OS design for sideloaded apps; the full-width tile comes with an Appstore listing. |
| Android TV / Google TV (Android 7.1+) | Runs end to end on the Android TV emulator in CI on every push. Community and maintainer reports from real sets and boxes below. |
| Phones and tablets | Install and Open can work after sideload; not supported and not a product goal. |
| Web, Apple TV, and other platforms | Not planned. Clickarr is a television interface. |

### Devices exercised in the wild

Community and maintainer reports, not a certification list or a guarantee that every SKU of a brand works:

- Fire TV Sticks (maintainer)
- TCL Smart TV Pro with built-in Google TV
- Xiaomi TV Box
- Roku TV with a Google TV dongle
- LG TV with an Nvidia Shield Pro
- Sceptre TV with a Xiaomi box

If your set or box works (or does not), an issue with the device name and Settings, Diagnostics lines helps everyone.

## Website

[clickarr.net](https://clickarr.net) is the project's home on the web: the pitch, the screens, [release notes](https://clickarr.net/releases/) synced from GitHub Releases (stable and nightly), and the short URLs for Downloader (`clickarr.net/nightly`, and `clickarr.net/apk` once there is a release). It is a static page in [`site/`](site/), deployed by GitHub Pages on every push.

## Documentation

- [Architecture overview](docs/architecture.md)
- [Architecture proposal](docs/architecture-proposal.md) (the approved original, with every option and tradeoff)
- [Architecture decision records](docs/adr/README.md)
- [Design language](docs/design/design-language.md) and [mockups](docs/design/README.md)
- [Releasing](docs/release.md), [developing](docs/development.md), [security](SECURITY.md)
- [Brand assets](brand/README.md)

## How to help develop Clickarr

Clickarr is developed in the open and help is welcome. The most useful things right now, in order:

1. **Run the nightly on a real TV and report what breaks.** Chromecast with Google TV, Shield, Sony and TCL sets, older Fire TV models: each one is a little different, and CI only has an emulator. Open an issue with the device, the Plex or Jellyfin server version, and the lines from Settings, Diagnostics.
2. **Try your library against Suggest channels and the channel editor.** Odd metadata (specials, multi-part episodes, mixed libraries) is where schedulers go wrong.
3. **Send a pull request** for a bug you can reproduce or a small, well-scoped feature. Open an issue first for anything bigger than an afternoon so we agree on the shape before you write it.

How a change gets in:

- Fork the repo and work on a branch in your fork. Nobody but the maintainer can push to `main`, and `main` only takes squash-merged pull requests that pass CI and have been reviewed and merged by the maintainer. That is deliberate: one person is paying attention to every line, and there is no second remote to drift.
- CI (detekt, unit tests, lint, a debug build) runs on your pull request after the maintainer approves the run; the emulator suite and the nightly publish run only on `main`. Please run `./gradlew detekt test` yourself first.
- Read [CONTRIBUTING.md](CONTRIBUTING.md) for the rules that will not change: no code copied from other media clients (Clickarr is MIT and stays clean-room), no secrets or server tokens in the repo, Plex and Jellyfin only, and tests alongside scheduler and protocol changes. [docs/development.md](docs/development.md) has the toolchain.

## License

MIT. See [LICENSE](LICENSE). Inter is bundled under the SIL Open Font License, and channel glyphs come from [Lucide](https://lucide.dev) (ISC); see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Plex is a trademark of Plex, Inc.; Clickarr is an independent project and is not affiliated with or endorsed by Plex or the Jellyfin project.
