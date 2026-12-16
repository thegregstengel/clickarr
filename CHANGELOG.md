# Changelog

Notable changes to Clickarr. The format follows Keep a Changelog. Versions are dates (`2026.10.11`, and `.2` for a
second release the same day); the household protocol, scheduler, and database carry their own version numbers.

## [Unreleased]

## 2026.12.16

### Fixed

- Plex multi-version playback: pass `checkFiles=1` on `/library/metadata/{id}` for playback source and stream options and treat parts/media with `deletedAt` set as unavailable, so Clickarr skips soft-deleted or offline trash files (which otherwise trigger HTTP 503 Direct Play errors) and plays the live replacement version automatically.
- Stream error card: display the title of the program that failed under "Couldn't keep this stream" so it is clear which title errored versus the upcoming "Next programme".

## 2026.12.15.4

### Changed

- Playback surface & bitrate ceiling: restored native `SurfaceView` rendering for full-screen video (bringing back native 4K Hardware Composer output, HDR10/Dolby Vision passthrough, and hardware frame pacing) while handing off cleanly to `TextureView` via `PlayerView.switchTargetView` for the rounded Guide preview inset; raised `DeviceProfiles` LAN bitrate ceilings to 120 Mbps (4K) and 40 Mbps (1080p) so high-bitrate Blu-ray remuxes Direct Play instead of triggering server transcoding.
- Guide top bar: removed the `Ch. 0 Prevue` chip next to Guide (Channel 0 Prevue remains available by dialing `0` in the player).

## 2026.12.15.3

### Fixed

- Playback quality: restored ExoPlayer's default `LoadControl` buffering (preventing buffer starvation and low-resolution HLS ABR lock-in), exact `SeekParameters.DEFAULT` seeking (fixing `PREVIOUS_SYNC` keyframe offset re-seek jitter loops and open-GOP artifacts on HEVC MKVs), hardware-preferred default renderer setup (removing silent CPU software decoder fallback), and `DeviceProfiles` audio capability probing (restoring AC-3/E-AC-3 Direct Play on stereo HDMI TVs and stopping HDMI EDID from advertising raw DTS/TrueHD bitstreams); pinned Plex HLS transcodes to `videoQuality=100` with `autoAdjustQuality=0` and disabled `directStream` when video cannot be direct-streamed; kept display refresh-rate matching active in the Guide inset and stopped `PlaybackVideoLayer` from recomposing on 10-second playback position ticks.

## 2026.12.15.2

### Added

- **Clickarr Channel Studio, smart curation & Channel 0 Prevue**:
  - **LAN Clickarr Channel Studio**: opt-in, zero-CDN dark-mode web manager served directly from the TV (Settings, Channels) on a random port with an easy-to-type random word URL (`http://<ip>:<port>/<word>`) and 30-minute sliding idle timeout — browse live "On Now" channels, reorder, toggle favorites, edit names/numbers/network badges/fillers/daypart schedules, create channels from any library, and manage channel groups from any phone or laptop on your Wi-Fi (Diagnostics uses the same random-word URLs).
  - **Channel 0 — Prevue / TV Guide Channel**: classic 80s/90s split-screen ambient guide channel with a rotating live spotlight preview above an auto-scrolling sapphire listings grid (accessible from the Guide top bar or by dialing `0` in the player).
  - **Smart Channel Editor & Suggest upgrades**: live title search preserving checked selections, unfiltered full-library dynamic channels, Networks / Studios / Labels / Runtime filter panes (`MediaFilter.labels`, `minRuntimeMinutes`, `maxRuntimeMinutes` wired across Plex and Jellyfin), Recently Added in the Channel Editor wizard, direct numeric channel number input (`1–9999`), Suggest "Select all" / "Clear all" buttons, daily talk/news/game show deprioritization in reruns, and film-studio filtering in TV network suggestions.
- **Broadcast television identity (scheduler v4)**:
  - **Channel logos, network badges, corner station bugs & MTV lower-third chyrons (#32)**: added transparent clear-logo parsing from Plex and Jellyfin (`Artwork.logo`), 12 curated broadcast network badges (`MTV`, `HBO`, `80s`, `90s`, `SCI-FI`, `TOON`, `CINE`, `COMEDY`, `DOCS`, `HORROR`, `RETRO`, `LIVE`) rendered across the Guide, overlays, mini-guide, Settings, and Channel Editor, a translucent bottom-right **Station bug watermark** (`Fade` / `Always` / `Off`), and **MTV-style lower-third chyrons** sliding in at the start and end of programs.
  - **Deterministic trailer & bumper gap fillers (#33)**: added `FillerScheduler`, per-channel `FillerConfig`, Plex extras & Jellyfin `LocalTrailers` support, live video trailer/bumper playback between padded programs with an `UP NEXT` HUD, and an upgraded kinetic broadcast promo card with live countdown progress.
  - **Time-block daypart schedules & appointment overrides (#34)**: added `BroadcastScheduleStrategy` with DST-safe local-time `DaypartBlock`s and fixed-time `AppointmentOverride`s, multi-lineup household sync, and a 4-block daypart schedule toggle in the Channel Editor.
  - **Music videos & home videos (#37)**: added `LibraryKind.MUSIC_VIDEOS`, `LibraryKind.HOME_VIDEOS`, and first-class `Video` items across Plex, Jellyfin, Room cache, Channel Editor, and Suggest channels (automatically suggesting **MTV** and **Home Movies** channels when those libraries exist).
- **Cable & streaming remote mastery**:
  - **Last Channel / Recall** (`Key.LastChannel` and quick action in the player side panel) to bounce back to the previous channel.
  - **Start Over** (watch the current program from 0:00 on both Direct Play and HLS) and **Instant Replay (`-10s`) / Skip Forward (`+30s`)** via media rewind/fast-forward keys.
  - **Surfable mini-guide**: scrollable `LazyRow` across programs with Up/Down to peek at other channels while live video plays above and OK to tune straight in.
  - **In-player Playback & Sleep controls**: Pause/Resume (so remotes without a dedicated Play/Pause button can pause), Start Over, Previous channel, and Sleep timer (`30m`, `60m`, `End of this program`, `Cancel`) directly in the player side panel without leaving playback.
  - **Instant channel number entry**: live channel-name preview while typing digits, OK commits immediately, Back cancels, and unknown numbers show a clear notice.
  - **80s Cable mode switch**: dedicated toggle switch under Settings, General, Appearance to turn on the classic Prevue-style sapphire blue & warm amber-gold look and restore your base theme when switched off.

### Changed

- **Design system & hygiene**: fixed Dracula primary-button contrast (`#1E1F29` on `#BD93F9`), cached `ClickarrPalette.brandGradient` and `ClickarrTheme` color schemes, switched `ClickarrGlyphs.byName` to O(1) map lookup, rendered channel glyph icons in the player overlay and mini-guide, enforced the 18 sp TV readability floor and tabular channel numbers in the Guide, replaced the misleading favorite star on Group tabs with a clear remove glyph (`×`), isolated scroll state per Settings section and made the General clock tick live, removed dead Gradle/ProGuard/website AI mockup assets (2.75 MB), and updated `site/index.html`, `site/privacy/`, and `README.md`.

- **Playback & zapping speed**: configured Media3 with a fast-start TV-safe `LoadControl` (600 ms startup buffer, 1.5 s rebuffer, 20 s RAM-safe max buffer, 5 s back-buffer), `SeekParameters.PREVIOUS_SYNC` for instant Direct Play keyframe lock-on, decoder fallback, next-airing pre-resolution 12 s before slot boundaries, debounced last-channel disk writes during channel surfing, and an in-memory LRU cache for immutable `LineupSnapshot`s.
- **Guide & app UI performance**: eliminated 60 fps full-screen Guide recompositions during horizontal scrolling by deferring `NowLine` offsets into the layout phase, clipped `TimeHeader` so scrolled times never overlap `"Today"`, moved `GuideViewModel.rebuild` off the main thread, fixed the cached-preview debounce cancellation race, marked guide state models `@Immutable`, stopped 10-second playback position ticks from recomposing the app root (`AppNav`), fixed the `hasServer` startup race in `AppViewModel`, and configured a TV-safe Coil `SingletonImageLoader` sharing the app's `OkHttpClient`.
- **Database, sync, scheduler & provider speed**: switched `RoomCoordinatorStore.saveState` to targeted diff writes (starring a channel or editing a group now touches zero `lineup_entry` rows instead of rewriting every lineup), wrapped local channel mutations in Room transactions, fast-pathed `applyPendingCutovers` when nothing is pending, debounced Google Drive uploads (3 s), cached slot geometry and switched to true LRU in `CyclicLineupStrategy`, fast-pathed sequential `ShuffleOrder`, eliminated per-item lambda allocation in `MediaFilter.matches`, parallelized multi-show episode fetching (`collectAllConcurrent`) for Plex and Jellyfin, moved Channel Editor title sorting to `Dispatchers.Default`, and memoized Library picker selection checks.

### Fixed

- Plex & playback resilience: parsed Plex `Part.accessible` and `Part.exists` flags so multi-version items automatically skip unavailable/offline files, annotated offline versions in Audio & video, surfaced clear unavailable-file errors on Plex offline parts and Direct Play HTTP 404/503 responses instead of opaque `ERROR_CODE_IO_BAD_HTTP_STATUS` retries, and promoted due pending cutovers before rendering Diagnostics channel snapshots.
- Player: tapping OK twice now toggles the channel overlay open and closed instead of opening Audio & video; Left focuses the Audio & video gear on the first press.
- Player: filler/promo gap countdowns, overlay progress bars, and clocks now tick live every second instead of freezing.
- Playback: tagged Media3 events with a per-load generation ID so stale events from an earlier channel cannot corrupt a newly tuned channel, added automatic Direct Play-to-transcode fallback on decode/parse errors, applied preferred audio language on Direct Play, retried transient `playbackSource` failures once, fixed HLS watch-progress reporting in `WatchReporter`, prevented `PromoDirector`'s theme player from fighting main audio focus, resynced live TV cleanly when returning from Settings, restricted display refresh-rate switching to full screen, and stopped forcing `keepScreenOn` while paused or hidden.
- Audio capabilities: stopped assuming AC3/EAC3 on devices without decoders or HDMI passthrough and probed HDMI passthrough encodings in `DeviceProfiles`.
- Focus & safety: fixed the permanent focus trap on repeated wrong Settings lock PINs, restored focus after deleting a channel, fixed `GuideFocus` row registration when toggling favorites/group members, wrapped Guide `DetailsCard` in a focus-trapping modal dialog, stopped the top-bar Settings cog from stealing focus while arrowing across tabs, added `BackHandler` and proper step-back/retry routing in Setup, made text cursors visible in Setup and Channel Editor, focused Cancel first in delete confirmation dialogs, and added a confirmation dialog before deleting a channel in the Channel Editor.
- Holiday channels: editing an existing holiday channel now updates its source and lineup atomically in place (preserving its channel ID, favorites, and group memberships) instead of deleting it before creating a replacement.
- Security, sync, and providers: hardened `SecretStore` so a transient Android Keystore failure can never overwrite saved credentials, fixed `RollingLogFile` byte-ceiling compaction to prevent flash thrashing, aligned household coordinator/Drive clocks with SNTP time, serialized household `syncOnce` with a mutex and skipped redundant `/v1/state` pulls when revisions match, failed closed when a member's pinned coordinator fingerprint is missing, removed `runBlocking` from member token lookups, fixed trailing-slash WebSocket URLs in `HouseholdClient`, prevented Drive sync from writing to Drive root on transient folder lookup errors, cleaned up stale update APKs on startup, chunked Plex `items()` metadata requests to avoid HTTP 414, fixed Jellyfin reverse-proxy subpath duplication, and added a global BoxSet fallback for Jellyfin 10.8+ collections.

## 2026.12.15

### Added

- **Channel groups and mood views (#41)**: create named channel groups under Settings, Channels to filter the guide from the top bar, synced across your household without duplicating channels or numbers. Database schema 7 preserves all existing data on upgrade.
- Settings, Diagnostics: rebuilt the Diagnostics screen with D-pad scrollable logs (newest first, with timestamps and root-cause exception details), category filters (**All**, **Warnings & errors**, **Playback**, **Sync**), inline text search, a separate **System & channels** tab, persistent rolling log storage across restarts, and an opt-in **View in browser** temporary local web viewer to search, copy, or download redacted diagnostics from a phone or computer on the same network.
- Player: added pause, resume, and **Jump to Live**. Pause holds the current program, including when that hold slips behind the live schedule. Jump to Live tunes the channel back to the schedule (#16).
- Guide: the channel that is playing stays on screen in a 16:9 inset above the grid while you browse the Guide, Favorites, or any channel group. Choosing the current channel returns to full screen without tuning again. Choosing another channel tunes that channel and opens full screen (#21).
- Custom channel Library picker: added a **Years** range and **Exclude** collections, so a library channel can keep a release-year window and leave selected collections out of the schedule (#50).
- Custom channel and Suggest channels: added **Recently Added**, which follows the latest movies and episodes. A channel that uses only that source updates on its own, and Edit Selections stays hidden (#42).
- Custom channel: Collections and Playlists can be selected in bulk while creating channels. One selection still opens the channel form. Two or more create a channel each, then show what was saved and what failed. The library picker can also select every visible title or clear the selection (#36).
- Custom channel: added combined cross-library channels (`ProgrammingSource.Union`) in channel creation, Edit Selections, and merged cross-library collection suggestions (#44).
- Holiday channels: added **Playlists** and **TV shows** source modes (#35).
- Edit channel: sequential TV show channels can **Restart from episode 1**, and other sequential channels (movies, collections, playlists, and combined channels) can **Restart from start** (#43).
- Guide: press Menu from anywhere in the Guide or Favorites (or Settings on remotes with a Settings key) to jump directly to Settings; press Menu again to return to Guide. Pressing Left from any channel column also jumps focus to the top tab bar without scrolling up (#25).
- Custom channel Library picker: added a **Ratings** multi-select filter (backed by Plex `contentRating` and Jellyfin `OfficialRating`), active filter counts on filter buttons, and content-rating display on title rows (#48).
- Suggest channels: expanded suggestions from 12 to up to 24 channels, adding TV network and movie studio starters alongside reruns, collections, genres, decades, movie channels, and playlists (#15).
- Player Audio & video panel: added a **Subtitles** track picker (Off, Auto, and every embedded or external subtitle track for the current program) for Plex and Jellyfin (#39).
- Guide preview and details cards: display original air or release dates (Plex `originallyAvailableAt`, Jellyfin `PremiereDate`) and content ratings, and widened the guide channel column to reduce channel-name truncation (#38).
- Playback polish: added a subtle stream-delivery badge (**Direct Play**, **Remux**, or **Transcode**) to the channel overlay and an opt-in **Match frame rate** setting (`Off`, `Seamless`, or `Always`) under Settings, Playback (#40).
- Scheduler v3: prevented immediate same-item and same-show repeats across shuffled cycle boundaries and evenly spaced sparse shows inside mixed shuffled pools while keeping schedules deterministic in O(1) cycle lookback (#49).

### Fixed

- Plex transcode captions: disabled `directStream` whenever burning subtitles so audio-only movie transcodes actually composite captions into the video stream, and stopped Plex-selected forced subtitle tracks from shadowing full subtitle tracks (#39).
- Reliability and hardening across household sync, playback, guide, and editor: bounded coordinator request reads and TLS handshake timeouts, full remote/Drive state validation, non-redirecting Media3 HTTP client, pending lineup cutover checks at program boundaries, scoped Audio & video track choices per airing, release-channel update URL fix, Custom channel editor focus and duplicate-fetch fixes, and synchronized scheduler cache access (#51).

## 2026.11.5

### Added

- Edit channel: **Edit Selections** reopens the create-time Library / Collections / Playlists picker
  with current filters and titles (or the chosen collection/playlist) pre-checked. Apply updates the
  editor draft only; **Save Changes** commits the new source and queues a lineup refresh. Holiday
  channels keep their own setup flow and have no Edit Selections (#22).
- Sideload on phones and tablets: the main activity also declares `LAUNCHER` (alongside
  `LEANBACK_LAUNCHER`), and `android.software.leanback` is no longer required to install, so the
  installer Open button and a touch launcher icon can appear. Mobile and tablet remain unsupported;
  Clickarr targets Android TV, Fire TV, and Google TV (#26).

### Changed

- Custom channel: removed the separate Shows mode. Whole library is now Library: Genres and Decades
  open multi-select panes with Apply on the right, Clear filters resets, the title list supports
  multi-select with a 0-9 / A-Z jump, and Create stays gray only when there are no filters and no
  titles selected. A filter alone creates the whole filtered library; picked titles create a shows
  or explicit channel (#20).
- Edit channel bottom actions are now Refresh Lineup | Edit Selections | Save Changes | Delete Channel.
- README and clickarr.net: platforms section lists community and maintainer-tested devices and states
  that phones/tablets may sideload and open but are unsupported (#26).

### Fixed

- Guide on some Google TV devices (TCL, Android 11): opening or focusing Guide no longer closes the app.
  Focus waits until the target guide row is composed, and Up/Down only link to attached cells in the
  LazyColumn (#23).
- Guide scrolls past the on-screen channel rows again on Google TV / Shield (and similar). Down no longer
  parks focus under the preview without moving the list; Up/Down only jump to fully visible neighbors so
  beyond-bounds search can bring the next row into view (#19).

## 2026.11.3

### Added

- Website: [clickarr.net/releases](https://clickarr.net/releases/) shows the latest stable release notes and the
  nightly channel by fetching GitHub Releases in the browser.

### Fixed

- LAN household: member TVs pick up new channels after join again. The TLS front door no longer applies a 30s read
  timeout that closed idle WebSocket bridges (application pings only write server to member). Sync now forces a full
  state pull, and the regular sync path trusts `/v1/info` revision before sending If-None-Match.
- Home (and other backgrounding) stops the tune session and promo theme so channel audio cannot resume under another
  app. ExoPlayer now handles audio focus. Leave Clickarr clears the task (`finishAndRemoveTask`).
- Player Back always consumes the key: when sleep UI is up it wakes or dismisses instead of finishing to Google TV Home.
- Settings: opening focuses the selected left-rail item (Custom channel under Channels). Up from the top item returns
  to the settings cog instead of jumping to Guide. Back from Custom channel restores Channels focus instead of Guide.

## 2026.11.1

### Added

- Player: Audio & video panel from the gear under the channel badge. Pick a server version and an audio track for the
  current programme (Plex and Jellyfin). Settings, Playback adds Preferred audio (device language, original, or English).
  Hold OK still toggles captions.
- Double-Back (or Back with nothing left to leave) asks "Leave Clickarr?" before exiting. About, Exit Clickarr uses the
  same confirm. Keep watching stays focused first; Back dismisses the dialog.
- Sleep timer and unanswered still-watching: playback still stops, and Clickarr shows a bouncing logo screensaver on
  black with keep-screen-on so the animation can run. Press any button to tune back in live.
- Settings, Channels: each regular channel row has a reorder handle on the left and Delete on the right. Select the
  handle to enter move mode, then Up/Down or drag to reorder among regulars; select again to commit. Outside move
  mode, Up/Down moves focus down the reorder column. Delete asks for confirmation first. Holiday channels keep their
  numbers and do not show either control. Reordering syncs through the household or Drive.
- Custom channel (renamed from Create channel): pick a library first, then Whole library, Shows (TV libraries),
  Collections, or Playlists. Whole library offers multi-select genre and decade filters, a live title list for what
  the channel will include, an A–Z jump index, and Create / Cancel on the far right so they stay reachable from the
  list. Decades may be combined with genres.

### Fixed

- Player: Left moves focus to the Audio & video gear; Right still opens the mini-guide; Left from the first
  mini-guide card returns to the gear. While the Audio & video panel is open, Up/Down move in the list instead of
  changing channel. Hold OK still toggles captions from the gear.
- When the Favorites tab is hidden, Up from the guide reaches the top row again (Guide, then Settings) instead of trapping focus in the grid.
- A stream that drops in the middle of a programme, for example when the server ends a transcode, now reconnects at the live position, up to four times. A successful first frame resets that budget. When reconnects are exhausted, the card says "Couldn't keep this stream" and "Next programme" instead of reading like an intentional Up next interstitial. The log still records the HTTP status and path. Diagnostics notes which lines to copy for a report.
- Custom channel, Whole library, decade filter: later decades (1990s and after) wrap onto following rows and stay
  reachable with the D-pad instead of laying out vertically and trapping focus on 1990.
- Custom channel, Whole library (and Shows): the title list loads every page from the server, not only the first
  container page, so titles past early letters (A/B) appear. Pagination advances by how many items came back when a
  page is shorter than requested.

### Changed

- Sleep no longer hands the panel to the TV's own screensaver while Clickarr is asleep; Clickarr keeps the screen on for
  its bounce screensaver instead. The TV may still blank under its display-sleep settings.

## 2026.10.12

### Security
- Pairing uses SPAKE2 (RFC 9382): a rogue device answering a typed coordinator address can no longer test PINs offline;
  each attempt is one guess and three cancel the PIN. Household protocol version 2: both TVs need this build to pair;
  TVs already paired keep working.

### Added
- Jellyfin, alongside Plex (ADR 0022, replacing the Plex-only ADR 0019). Setup offers Jellyfin: type the server's
  address, then approve a Quick Connect code in a Jellyfin app or sign in with username and password (sent once; only
  the token is kept, on the TV). Channels, the guide, captions, "Coming up next" (without theme music for now),
  watch reporting, households, and Drive sync work the same. Jellyfin picks direct play or HLS from Clickarr's
  device profile; a file whose default audio track the TV cannot decode, but which carries another it can, plays
  as it is rather than being re-encoded.
- Holiday channels (Settings, Channels): Valentine's Day and Easter (the week before), Halloween, Thanksgiving, and
  Christmas (from the 1st of the month to the day). Switch one on and fill it from genres, Plex collections, or
  hand-picked movies; it shows in the guide only in its window and returns each year. Easter and US Thanksgiving are
  worked out per year. Holiday channels can share a channel number (100 by default), since only one is ever on.
  Database schema 6 keeps everything on upgrade.
- Captions, off by default. Turn them on in Settings, Playback, or hold OK while watching to switch them. Clickarr picks
  the program's subtitles in the TV's language; separate subtitle files and those inside the video both work, and a
  transcode has the chosen track burned in. Clickarr draws them in its own style: Inter in white with an outline and
  no box, the same for every program.
- "Coming up next" between programs on channels with 15, 30, or 60-minute slots: the next program's backdrop, time, and
  synopsis, the rest of the evening, and the show's theme music, all from what Plex already has. Settings, Playback,
  Between programs switches back to the countdown.
- Sleep timer (30 minutes to 2 hours) and "Are you still watching?" after 2, 3, or 4 hours without a button press,
  in Settings, Playback. With no answer in a minute, playback stops and the TV's own screensaver can take over; any
  button tunes back in live.

### Changed
- A TV is signed in to one server, Plex or Jellyfin. Settings has a Plex section and a Jellyfin section in place of
  Plex Server; the one this TV does not use is disabled. Signing in to a different server needs a disconnect first.
- A LAN household records its server, and a TV signed in to another server, or another kind, is refused when it
  joins; Drive sync checks the kind as well as the server.
- Tell Plex what you watched moved to Settings, Plex Server, and is now off by default. A TV that already chose a
  setting keeps it.
- Every picker and list sorts alphabetically, ignoring a leading The, A, or An (the guide keeps channel order).

### Known issues
- Captions may not appear on some movies that Plex transcodes; TV episodes are fine. Under investigation.

## 2026.10.11.2

### Changed
- New installs check the Release channel for updates by default; nightly is one choice away in Settings, About.

### Removed
- The Phase 0 spike screens and the `spike` module; the shipped app answered every question they were built for.

## 2026.10.11

The first release: everything below, built and verified on Fire TV Stick 4K Max (Fire OS 8) and the Android TV emulator.

### Added
- Plex sign-in (plex.tv PIN or manual address and token) and library browsing through the provider contract.
- Channels from shows, whole libraries with decade and genre filters, Plex collections, and playlists; in order or
  shuffled; back-to-back, 15, or 30 minute slots; Lucide icons.
- Deterministic schedules: every device computes the same program at the same offset from a frozen lineup.
- Player with tune-in offset, overlay, Up Next, boundary advancement, filler card, numeric channel entry.
- Program guide with time-column focus, details card, current-program progress, row and time jumps; Favorites.
- Settings: General, Media Server, Channels (refresh lineups), Appearance, Playback, Household, Diagnostics, About.
- Households: one TV coordinates, others join with a PIN over the LAN and follow the same lineup.
- Device profile probed from the device's decoders and display (4K, HEVC, HDR flags).
- Settings, Appearance, Size: Small, Medium (default), or Large scale for the whole interface, sized for a real TV.
- Edit existing channels; 1 hour time slots; a Reality glyph and friends; show picker with a side panel.
- Settings, Appearance, Theme: Clickarr (navy), Dark, Light (a cool slate, picked on a real TV from six candidates), and Dracula.
- Shell is Guide and Favorites with a settings cog; channels are created and edited under Settings, Channels. New channels default to back-to-back slots.
- Guide: the focused program scrolls its title and episode when they do not fit; OK on a channel cell stars it as a favorite.
- Settings, Sync: Off, Local household, or Google Drive (ADR 0020). Drive mode signs in with a TV code, keeps the household document in a Clickarr folder in your Drive (the permission covers only files Clickarr created), replays local edits over a newer remote state, and refuses a backup from a different Plex server. Needs a Google client in the build.
- Settings, Channels, Suggest channels: a practical starting lineup. Rerun channels for the shows with the most episodes,
  collections and playlists with enough in them, genre themes (Sitcoms, Cartoons, Horror Movies) and decades with plenty of
  titles, and one shuffled movie channel; everything back to back, thresholds relaxed for a small library.
- Settings, About and Updates: nightly or release channel, check, download with checksum, and install.
- Updates: nightlies are signed with one long-lived key so they install over each other; the install goes through a
  package-installer session and reports the system's verdict on the pane; one button carries check, download (with
  a progress bar), and install so focus stays put; the app says up front when a build is signed with another key.
- Settings, General, Time: automatic network time and a time zone; the manual clock nudge is gone.
- Launcher icon is the square TV mark again. Fire TV shows every sideloaded app as a square icon on its own wide tile and ignores the banner, so a 16:9 icon only got letterboxed; a full-width tile needs an Amazon Appstore listing. Android TV and Google TV keep using the 16:9 banner.
- Guide preview card with thumbnail and synopsis; player mini-guide on Left and Right.
- Episodes in a row: a channel can play 2, 3, or a range of one show's episodes back to back in aired order, shuffled between runs or alternating shows in order (scheduler version 2).
- Clock in the shell beside the settings cog; Settings, General, Time: zone and automatic network time (SNTP).
- Guide shows two hours across the screen at any size and starts at the current half hour.
- Channel editor: the number starts at the next one not in use (counting from 1), the form says when a number is taken and by
  which channel, and Save stays on the form instead of failing out.
- Settings, General is rows that open a picker (Theme, Size, Overlay stays for, Clock, Time zone): each row shows its current
  value, OK opens a modal list, OK on a choice returns to the pane. The chip rows are gone from General.
- Settings, Channels, Favorites tab: Show or Hide. Hide takes Favorites out of the top row for lineups small enough not to
  need it; the stars in the guide keep working.
- Settings, General, Settings lock: a four-digit code (entered on an on-screen pad) that covers Settings and the channel editor
  whenever they are opened; the guide, favorites, and watching stay open. The code lives on one TV and is never synced;
  five wrong tries earn a thirty-second wait; clearing the app's data is the recovery for a forgotten code.
- Settings, Plex Server, Tell Plex what you watched: Off (default), Mark watched (an episode counts once this TV has played most of
  it in one sitting, so tuning in for the ending or leaving a channel on overnight does not), or Progress too (also sends the
  running position, so episodes appear in Continue Watching).
- Settings, Channels, Keep lineups current: once a day Clickarr re-reads every channel's source from Plex, so new episodes
  join at the next program boundary without anyone pressing Refresh. Members of a household leave it to the coordinator.
- Nightly debug builds at clickarr.net/nightly.

### Security
- Plex tokens stay in the Android Keystore on each device and are never synchronized between devices.
- Hardening from the 2026-10-10 review (SECURITY.md): household is TLS only with proofs bound to the observed certificate,
  PIN guesses counted per PIN, channel bounds enforced on every device, request and pool limits on the coordinator, Drive
  sync forgets its base on leave, Plex client follows no redirects, SNTP replies verified, exception text redacted,
  nightlies non-debuggable, CI actions pinned and keystores wiped.
- Household transport is TLS from each device's Keystore certificate, with trust-on-first-use pinning, and the
  pairing proof binds the PIN to both certificate fingerprints. Plain HTTP only as a loudly labelled fallback.
