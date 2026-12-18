# CarPlay Ultra-Lite for EV6

Development port for a **2024 Kia EV6, Gen5W USA firmware 260507**. Current test version:
**1.3.3-ev6.25**. Based on [SafariForest's CarPlay Ultra-Lite 1.3.3](https://github.com/SafariForest/carplay-ultra-lite-gen5w/releases/tag/v1.3.3-test).
Both builds require **HMG-API 1.1.0-rc.1 or later**. The standard update keeps the current Wireless
and theme provider setup. The separate wired build uses stock USB CarPlay and requires network approval.
The owner uses iOS 27.2 and confirms **ventilation, wheel heat, range, odometer and battery percentage work**
on ev6.2. The November 17 control trace also confirms passenger seat-heat OFF, wheel on/off, and low ventilation
on/off for both front seats through vehicle feedback. For installations using the separate Launchpad /
Precondition app, see the [original diagnostic and USB installation path](docs/PRECONDITIONING-DIAGNOSTICS.md).
The HMG-API conditioning service has its own startup path described below.

This independently hosted repository retains upstream history and an `upstream` remote.
[UPSTREAM.md](UPSTREAM.md) preserves the original documentation.

## Changes in ev6.25

- Vehicle commands expire after five seconds and require an open channel for the originating session.
  Charge-door requests recheck Park after reading it. Ambiguous replies are never retried.
- A confirmed CarPlay call can survive one missing status poll. Replacement sessions have separate
  feature negotiation. A failed or unacknowledged parked-video window returns the screen.
- The iPhone Vehicle page adds **Trip and Energy** and a connection selector. Stale readings expire.
  Charging and conditioning alerts use separate observations. Optional favorites, dock requests,
  15-second split preview and raw tire codes are disabled by default.
- [Parked checks and limitations](docs/INSTALL-EV6.md#parked-checks-for-ev625) cover this test build.
  [Wireless HUD changes](integrations/wireless/README.md) are a separate provider patch.
  [EV6 calibration](docs/EV6-CALIBRATION.md) is an offline report for the routing project.

## Changes in ev6.24

- The receiver waits for the video engine and its local command listener before advertising
  playback. A failed player transition, screen integration or session cleanup revokes video.
- Theme and video streams follow SETUP. The receiver records feature decisions and Java
  connection boundaries in order, preserving an early replacement offer across disconnect.
- The local video bridge checks a fresh token for each connection. Replies preserve the
  stream ID beyond 32 bits. Invalid IDs are rejected and the all-ones value remains reserved.
- Playback requires fresh Park and zero speed on the current connection. It stays off
  if either getter is unavailable. Protected Apple TV titles still require FairPlay.
- Experimental standalone USB logs show offered and selected transports, failure reasons
  and exhausted retries. Standard Wireless and the 260507 firmware checks are unchanged.
- See [parked checks](docs/INSTALL-EV6.md#parked-checks-for-ev624). This build needs in-car verification.

## Changes in ev6.23

- After SETUP, the receiver advertises only the theme sync and parked video options accepted
  with this iPhone. Discovery still uses local settings. Playback capabilities follow video.
- Startup protection records the version and attempts together. A confirmed version change
  starts a new count. Only a continuous minute on the same connection clears recent attempts.
- Logs distinguish USB and wireless vehicle channels, link availability, provider configuration
  and negotiated options. The existing wireless provider continues to handle session start.
- The local wired package can use Universal 1.1.6 for experimental USB session start. Pass
  `--wired-theme-lib /path/to/1.1.6/lib/libcpultheme.so` to `tools/package.py mod` with
  the usual build flags. Both known library hashes are pinned. The 1.1.2 library builds
  the theme-only variant. See [wired setup and parked tests](docs/INSTALL-EV6.md#wired-setup).
- The checker identifies Universal's 260903 receiver fingerprint. The EV6 release remains
  restricted to CVEV USA 260507. Protected Apple TV content still requires FairPlay.

## Changes in ev6.22

- Parked video remembers an early Play or Pause command. An item arriving after the video screen
  opens can start without waiting for a second Play command.
- Unsupported content protection and missing video links now trigger a playback notice and return
  the screen to CarPlay. This receiver still cannot play FairPlay-protected Apple TV titles.
- See the [wireless video check](docs/INSTALL-EV6.md#wireless-video-check-for-ev622) for a clear H.264/AAC test stream.

## Changes in ev6.21

[Installation and parked checks](docs/INSTALL-EV6.md) cover both builds. Use the standard USB update
for the existing EV6. The wired-only package under `out/mod/wired/` shares its mod ID and signing key.
Install one variant at a time. Both keep the CVEV USA 260507 firmware restriction.

- Wired Ultra uses the existing vehicle, cluster and theme channels over USB networking. The optional
  standalone theme uses the unmodified ARM32 JNI library and matching fc7 recipe from Universal CarPlay
  Ultra 1.1.2. See [attribution](wired/UNIVERSAL-NOTICE.md). Packaging checks both file hashes.
  The public prerelease includes the standard USB update only. To also build the standalone wired
  variant locally, place the original Universal 1.1.2 library at `wired/lib/libcpultheme.so` before
  running `tools/package.py mod`. The standard build works without it.
- The receiver checks the stock build, logs the selected provider and cleans up retired experiment files.
  Standalone identification yields to active Wireless or EV Routing. Shared registration checks for legacy routing.
  Receiver placement hints are optional and limited to the receiver library load.
- Equipment detection retries incomplete readings while idle. Rear temperature indicators mirror the driver
  setpoint on detected rear heated seats. A selectable USM wheel switch reads both heat indicators.
- Optional callback matching checks the full listener contract when the original fingerprint differs.
  Additional Hyundai, Kia and Genesis model labels affect presentation only.
- The full LIVI feature profile stays selected by default. The non-audio profile omits extra advertised audio
  capabilities. It does not change call-screen ownership or redirect phone audio.

## Changes in ev6.20

This build adapts selected ideas from Universal CarPlay Ultra 1.1.2 for the EV6. The EV6 receiver,
theme provider, call filter and audio settings are retained. Install only the EV6 package.

- CarPlay Climate can place both vent direction controls on either front seat. Driver stays the default.
  The iPhone controls the final layout. The vehicle description uses Kia and EV6 labels.
- Front ventilation and wheel heater availability are checked at startup. Both wheel buttons recheck
  reported state before sending. Optional rear heat adds low, high and off to the Climate app on
  supported sides. **Vehicle → Comfort** remains available.
- The receiver saves the two temperature targets and last manual blower step in its private files.
  Climate can display previous targets while off. Restoring the blower when leaving AUTO is opt-in.
- The vehicle-state receiver validates a replacement stream before switching away from a working one.
  The theme and virtual cluster streams wait for the session phone. Consumed vehicle-state and theme
  keys are removed from disk and cleared from the session cache at disconnect.
- See the [settings and parked checks](docs/INSTALL-EV6.md#ev620-comfort-and-reconnect-checks).
  The physical EV6 and iPhone still need testing.

## Changes in ev6.19

- When you answer on the CarPlay touchscreen, the filter now catches a second automatic request from Kia
  for the active-call controls. It keeps the original ownership deadline and handoff checks for that phone.
  Manual controls and calls already active when first seen still go through to Kia.
- The Bluetooth app keeps two small local files with call-screen decisions and changes in foreground screen
  and audio state. See [incoming-call checks](docs/INSTALL-EV6.md#incoming-calls) for details. A parked test
  on the EV6 is pending.

## Changes in ev6.18

This test build addresses the three findings from the ev6.17 wireless session on CVEV USA 260507.

- The root helper supplies the mod ID for both HMG-API commands. When **Battery conditioning through HMG-API**
  is enabled, it requests startup of the local service, with up to three attempts on command failure.
  Heating still requires an explicit request and the existing HMG-API checks.
- A screen timeout schedules an immediate key-frame request on the main queue. Decoder errors get 100 ms
  to clear. A timeout takes priority over a pending decoder retry. Superseded callbacks and callbacks from
  previous sessions cannot consume a fresh request. Visibility, parked video and retry limits still apply.
- The Vehicle page and EV6 Dashboard use Kia's Gen 2 half-percent conversion for the AC and DC targets.
  Raw values from 100 through 200 are valid. Each side is checked separately before rounding. This is read-only.
- The tests cover the root daemon syntax, transient startup failures, the 230 ms timeout-to-disconnect
  interval and charge target handling across the dashboard connection. Confirmation in the EV6 is pending.

## Changes in ev6.17

This is a signed **test build** for CVEV USA 260507. The dashboard and receiver changes need a parked EV6 test.

- Open **EV6 Dashboard** for Overview, Energy, Trip, Vehicle, History and System. Choose a start page,
  units and front seat shortcuts in Settings. The optional climate strip shows both zones, fan and wheel heat.
  The head unit draws the vehicle plan and charts. CarPlay keeps its own Maps, Now Playing and Climate surfaces.
- **CarPlay → Vehicle** gains 12V charge, observed trip distance and efficiency, estimated charging energy
  and experimental AC/DC targets. Existing rows retain their accessory identifiers.
- A DiPO worker reads EV6 data every five seconds during projection or dashboard demand. A peer-checked local
  socket serves snapshots to the dashboard and widget. Samples expire after 12 seconds or on a session change.
  Direct reads remain available when the worker is unavailable. The System page reports current availability.
- Local history covers observed activity. See [the measurement and privacy notes](docs/INSTALL-EV6.md#energy-trip-and-history)
  for limits on estimates, storage, charging units and 12V alerts. No location or route is stored.
- After suppression, the call filter follows the same hands-free phone through a wireless handover.
  A sustained disconnect or Bluetooth audio takeover with lost projection ownership can restore Kia's UI.
  The filter sends no audio-routing commands.
- **CarPlay picture recovery** can ask the phone for a fresh frame on decoder errors or a screen timeout.
  It skips hidden projection and parked video, cancels stale work and caps retries. Silent display freezes
  without a receiver event remain unobservable. The USB health report contains counters and availability only.
- The host suite includes a synthetic EV6 drive and charging session, corrupted storage, telemetry expiry,
  repeated handovers and 500 reconnects. Run `python3 tools/test.py` without a car.

## Changes in ev6.16

- The incoming-call filter checks for DiPO's controller value (`1`) both at launch and after the 450 ms wait.
  Kia handles an unconfirmed call. This setting controls the screen and leaves audio routing unchanged.
- Replacing a CarPlay connection closes the old parked-video player and clears its saved video credentials.
  A late disconnect from the old service leaves the new connection alone.
- Vehicle button and switch callbacks release the page lock before checking session ownership.
  This fixes a freeze during reconnects reproduced in host tests.

These changes still need validation on the EV6.

## Changes in ev6.15

- **Keep incoming calls on the CarPlay screen** waits up to 450 ms before opening Kia's automatic call screen
  when the same iPhone is already projected. It keeps CarPlay on screen when CarPlay reports the call and
  Bluetooth call audio is inactive. The normal Kia screen opens if ownership is unconfirmed. Enabled by default
  on the verified EV6 Bluetooth app, with a restart setting to turn it off. Incoming calls need an on-car test.

## Changes in ev6.14

- **CarPlay → Vehicle → Head unit → EV6 Dashboard** opens the dashboard directly. The button looks up
  the installed dashboard when tapped, so it works even if Kia's menu has no room for a new tile.

## Changes in ev6.13

- **EV6 Dashboard → Now Playing** has Previous, Play, Pause and Next buttons. They send the same
  named DiPO media commands used by CarPlay's own controls. The buttons follow the active
  connection, and queued taps expire when the phone disconnects.

## Changes in ev6.12

- Open **EV6 Dashboard** from the Kia app menu. The head unit draws the dashboard, with CarPlay track details, EV battery,
  range, charging and conditioning, and separate media and navigation volume controls below the two temperatures.
  The smaller **EV6** widget uses Kia's HMG-API split-screen panel and shows EV battery, 12V battery and conditioning.
- The dashboard uses HMG-API's guarded vehicle commands for Park-only charge-port open, seat heat and ventilation, wheel heat,
  battery conditioning, and ambient colour and brightness. Kia's own climate screen is available from the dashboard.
- CarPlay sends one Home request when first opened after connecting, even if it connects in the background.
  Audio and climate writes carry their originating session. The CarPlay Volume page omits the unmapped **Musik** row.
  The optional stock pop-up filters require fresh feedback from the corresponding CarPlay panel.

See [EV6 install and test](docs/INSTALL-EV6.md) for dashboard setup and first checks.

## Changes in ev6.11

- Choose a bottom or side CarPlay dock in HMG-API. The bottom dock is the default and includes the climate bar.
- **Vehicle → Body** shows door, lock, trunk, parking-brake and speed readings. Unavailable readings appear as a dash.
- Optional rear seat heat in **Vehicle → Comfort** uses the EV6's two-step heater option and live state for each seat.
- Optional climate pop-up filtering targets the two stock notification tags observed in Geijoh's Santa Fe port.
- At startup, ask for the CarPlay app grid once if DiPO exposes a named Home control and CarPlay is on screen.
  Host testing covers the request and its cancellation. The EV6 receiver and iPhone still need an on-car check.
- Volume selection is available in **Vehicle → Volume**. The current layout interface offers dock position and
  climate placement. A supported way to place volume controls beneath both temperatures has not been found.

## Changes in ev6.10

- Build against HMG-API 1.1.0. The [stable upgrade bundle](docs/HMG-UPGRADE.md) includes Wireless 2.2.0 and an
  optional EV Routing 0.5.2 stage. The current themed-routing setup remains the default.
- Register the Ultra theme through Wireless's shared CarPlay identity API when selected. The migration needs a
  fresh pairing to validate theme download, climate and Apple Maps routing together.
- Add optional HMG-API battery preconditioning. The Vehicle app shows controller progress and actual vehicle
  feedback. HMG-API applies the start checks and this mod checks ownership before requesting a stop.
- Record video diagnostics per connection, establish notification baselines on reconnect, and reuse the charging
  sample in the diagnostic log. Charging power and time scales still need a comparison with Kia's EV page.

## Changes in ev6.9

Remove the inherited DAB/FM tuner from the vehicle description the iPhone reads on connection and during the session.
Cached tuner requests return an unavailable or unsupported response. Manual phone media buttons and volume integration
are still available. Confirm the connection behavior on the EV6 after updating and restarting.

## Changes in ev6.8

The owner confirmed ev6.7 reads Kia's recirculation ON/OFF correctly but never shows a learned command.
ev6.8 corrects the capture path: stock apps send a fixed-size, credential-checked local handoff; DiPO reads
the live state and saves in its own private files. Framework proxy observers are installed before apps start,
with an app-loader fallback. Both DATC setter paths are observed even without a named front intake alias.
An unnamed front selector requires confirmed ON and OFF calls on the same selector with distinct values;
readings alone cannot create a replayable command. A newer candidate invalidates an older pending confirmation.

In Kia's touchscreen climate screen, **ensure recirculation is OFF, then turn it ON, then OFF**, waiting
**three seconds at each step**, with CarPlay connected. Vehicle → Comfort → Fresh-air control shows progress
or a specific capture/confirmation failure. **Kia command learned** still requires an actual saved profile.
Replay confirms fresh-air feedback for up to four seconds and deletes an unconfirmed profile without retries.
Host checks cover packet/peer boundaries, paired selectors, cross-client supersession, timeouts and persistence.
The new Android local-socket path and the resulting command still need an owner test; no ADB device is connected.

This is a private-mod update. The existing HMG rc.7/Wireless rc.8 versions need no reinstall if already present.
Charging, notifications, Park-only charge-port controls and the removed audio-resume behavior are retained.
The video player is unchanged: the Crunchyroll photo shows an item without an accepted HTTP(S) content location,
not proof of a decoder or DRM failure. This release does not claim Crunchyroll compatibility.

## Changes in ev6.7

- Add a learned stock-command path for recirculation OFF. From Kia's touchscreen, turn recirculation ON then OFF
  once while CarPlay remains connected. A command is saved only after ON→fresh feedback is confirmed twice,
  and is bound to the exact EV6 firmware. Unlearned or unknown-state requests are withheld. Native and Comfort
  fresh-air controls use the same path; the previous ineffective OFF value is no longer sent.
- Add **Vehicle → Charging**: SOC, range, decoded charging state/connection, power/time with explicit units,
  conditioning indication and data availability. Untyped status codes and raw numbers with unverified scales
  are not displayed as measurements. See the power/time unit settings and test steps.
- Replace the startup notification with real low-battery, charging-state and conditioning events. Two-sample
  debounce, SOC hysteresis and stale-session handling prevent repeated alerts and false completion messages.
- Add Park-gated charge-port open/close requests, with a five-second rate limit and explicit unconfirmed status.
- Inventory every visible control in the supplied [Live Car Controls screenshot](docs/EV6-CONTROLS-CHECKLIST.md).
  Existing climate/seat/audio functions are covered; unsupported body/roof/rear-HVAC actions remain documented work.

These functions need owner validation. The Charging page's unmapped state/units remain unavailable until its
OEM enums or measured scales are confirmed. Automatic audio resume remains removed; parked video remains optional.

Built/tested with the verified HMG-API **rc.7 SDK**, with hook compatibility retained at rc.1. A separate
[staged upgrade bundle](docs/HMG-RC7-UPGRADE.md) carries official HMG-API **1.1.0-rc.7**, Wireless **2.2.0-rc.8**
and optional ADB **1.0.1-rc.1**. **Shared CarPlay identity must be OFF** with the existing themed-routing build;
its native serializer overlaps Wireless's new optional serializer. Official packages are preserved unmodified.

## Changes in ev6.6

- Remove automatic last-audio resume, its setting and the **Resume CarPlay audio** shortcut after the owner
  reported that it kept opening Now Playing. Existing saved resume settings are ignored.
- Connection and reconnection send no UI or playback requests. Radio source/tuning commands no longer redirect
  to phone audio. Explicit play/pause/next/previous buttons send their media keys without a screen request.
- Reserve the removed shortcut's old IID, so later shortcuts and battery/range/odometer readings keep their IDs.
  Both connection and runtime descriptions omit the removed action; cached writes to its old IID are rejected.

Climate controls and optional parked video retain the ev6.5 behavior. Confirm the corrected connection behavior
on the car after installing and restarting.

## Changes in ev6.5

Selected improvements from [joshuaauger v1.1.15](https://github.com/joshuaauger/carplay-ultra-lite-gen5w/releases/tag/v1.1.15):

- Accept OPACK's compact `-1` value, used by native seat-cooling controls. Advertise front cooling and wheel heat
  in CarPlay's Climate app, using this fork's existing EV6-tested seat/wheel commands and feedback guards.
  **Seat ventilation in the Climate app** and **Steering wheel heat in the Climate app** default on; the existing Comfort controls remain available.
- Declare the missing HVAC power characteristic and send the same complete vehicle description at connection and
  over the live protocol. Schema versions change with control options; live battery/temperature values do not reset them.
- Retain the last valid temperature setpoints while HVAC is off, for the life of the receiver process.
- Clear the forced initial **DAB** media-source value. This does not implement CarPlay FM tuning or prove audio resume.
- Add **AirPlay video while parked (experimental)**, **off by default**. Includes the fork's ExoPlayer player, separate
  controls above the video surface, seek/fit/captions, network retries, VOD/live synchronization and screen handoff.
  Playback requires an active CarPlay session and fresh Park feedback; loss of either releases the player and hides
  its window. The phone supplies normal CarPlay audio. Protected FairPlay streams are unsupported.

The new Climate widgets and parked video still need on-car testing. The wheel widget may
overlap another Climate control in some iOS layouts; disable its native toggle and use **Vehicle → Comfort** if needed.
Unreleased home tiles and the physical instrument cluster are not implemented. The fork's rear-seat, ambient-light,
other-firmware and raw-video-recording experiments are omitted. See the [port audit](docs/JOSHUA-1.1.15-PORT.md).

## Changes in ev6.4

- Reuse decoded vehicle-state messages for bounded field/type/size summaries. Remove the second pretty-decode
  and nested route serialization from logging; route addresses, coordinates and app text are omitted.
- Report OPACK failures with lane, outer/pluginData layer, packet and data sizes, reason, cursor offset,
  tag and tag offset. Offsets refer to the named layer's buffer; repeated failures are capped per session.
- Add session state, foreground package and recent Vehicle-shortcut launch context to the existing bounded
  video-event log. A denied foreground query is unknown. Pending, opened and failed launches are distinguished.
- Skip empty climate callbacks after page-only actions and remove the misleading “nothing to send” message.
  Accepted control values, response messages, climate mappings and receiver recovery behavior are retained.

These are diagnostic changes. They do not identify the old 73,861-byte packet's failure or repair spontaneous
video freezes without a new on-car capture. Native changes only refresh the embedded version label.

## Changes in ev6.3 (resume behavior removed in ev6.6)

- Replace **Vehicle → Head unit → Radio** with **Resume CarPlay audio**, keeping its existing identifier and IID.
  The action requests the iPhone's **Now Playing** screen and sends an explicit **Play** press/release through
  DiPO's own CarPlay service. It no longer launches Kia's FM app or chooses a fixed iPhone app.
- Enable **Resume last CarPlay audio on connect** by default. It makes one attempt three seconds after connection;
  turn this setting off in HMG-API for manual resume only. The iPhone retains the audio app, queue and position.
  A disconnect or a manual media action cancels pending autoplay. Repeated session callbacks do not repeat it.
- Forward the existing media controls to CarPlay and include `MEDIA` diagnostics in the filtered USB export.
  No Play/Pause toggle fallback or retry loop is used: a resume request must not pause existing playback.

The owner later reported unwanted Now Playing navigation, so ev6.6 removes resume and the Radio redirection.
Integrated CarPlay Radio still has no station backend.

## Changes in ev6.2

- Fix the Vehicle page's identities: optional apps no longer shift battery/range/odometer or shortcut IDs.
  The connect-time native description and runtime page are generated from the same Java schema and checked together.
- Prefer BCM seat feedback. The owner's previous USM reads returned `-1/-1`, leaving CarPlay without seat-state updates.
  Conflicting heat-level and OFF writes now resolve to one OFF command. Unknown or stale seat feedback withholds commands.
- Add **Vehicle → Comfort**: wheel heat, seat status, ventilation low/medium/high and seat-off buttons.
  Ventilation requires reported option 6 and valid feedback; wheel commands require a checked method and recognized
  state from the existing, fingerprint-verified BCM listener. The owner confirms ventilation and wheel heat work.
- Add bounded, passive stock-touchscreen climate tracing and decoder-event logging. Filtered diagnostics can export to USB.
- Request 5 fps for the discarded virtual cluster, reducing its advertised workload. This is an unverified freeze mitigation;
  the center display's frame rate is unchanged. No automatic decoder-recovery loop has been added.
- Correct the checker: `-1` seat readings no longer pass. Inventory the owner's charging-method leads by signature only.
  No new charging listener is registered and no unverified power/time reading is displayed.

The target remains **CVEV / USA / 260507**. Climate flag, method-signature, stock-library and listener checks remain enabled.
The ev6.5 native segment retains the original stock guards and 33 bindings, and adds the fork's guarded `/command`
hook and 14 bindings for the **same** `libCarPlayCore.so` MD5 `d3a47296437df56fb1ffc7ac3dfca4cb`.
No manufacturer binary is included; no other firmware recipe is imported.

## Install and test

For the existing installation, use **`cp-climate-1.3.3-ev6.25-usb.zip`**.
Keep the existing wireless and theme-enabled routing mods. See [installation and test steps](docs/INSTALL-EV6.md).
The complete `carplay-ultra-lite-ev6-1.3.3-ev6.25-install-usb.zip` also carries the unchanged signed routing dependency
and its source for an installation that needs it. The checker USB ZIP is optional for this car.

The owner's evidence and unresolved issues are recorded in [EV6-VALIDATION.md](docs/EV6-VALIDATION.md).
The original eight YES results established interface compatibility; they did not prove working controls.
The old checker also accepted invalid seat-state values, which is corrected here.

## Current limits

- The old recirculation OFF command `vr(11, 2, 0)` left the observed intake state on.
  ev6.7's learning prompt did not advance on the owner's unit. ev6.8 corrects the capture and persistence path;
  successful learning and subsequent fresh-air operation still need an on-car check.
- Use Kia's own menu for FM radio. The EV6 mod omits the integrated tuner from its CarPlay description.
- Visual freezing needs on-car diagnosis. A running discarded cluster stream does not prove the center video is healthy.
- Themes do not replace the EV6 driver's instrument display; `ClusterSink` discards the separate Ultra cluster video.
- Charging-method names do not establish units or callbacks. HMG-API's EV6 map identifies `getBatSoc()` as **12 V SOC**;
  retain the working `remainBatteryPercentage()` traction-battery reading. Charging/energy calibration in Apple Maps
  remains the separate routing mod's responsibility.
  The new Charging page uses the existing traction SOC and verified typed states/units; unknown values stay unavailable.
- Audio streams 14/13/11/12, maximum volume 45, and Launchpad preconditioning retain upstream assumptions.
  Volume-key interception, ADB keepalive and drive logging remain off by default.
- Missing optional apps keep their rows to preserve the schema; their shortcuts have no action.
- The battery-preconditioning switch defaults to the separate Precondition app. For that path, diagnose rejected
  requests and missing feedback with the [local offline collector](docs/PRECONDITIONING-DIAGNOSTICS.md).

Primary interface references: [HMG vehicle commands](https://github.com/Open-HMG/HMG-API/blob/main/docs/vehicle-commands.md),
[EV6 framework map](https://github.com/Open-HMG/HMG-API/blob/main/maps/kia/ev6/usa/260507/framework.json),
[EV6 DiPO map](https://github.com/Open-HMG/HMG-API/blob/main/maps/kia/ev6/usa/260507/dipo.json).

## Build

Fast host checks need Python 3.9+, JDK 11+ and clang. Full checks compile against Android API 19 and the HMG SDK:

```sh
python3 tools/test.py --android-jar /path/to/android.jar --sdk /path/to/hmgapi-sdk
python3 tools/test_video.py --player
```

After changing page rows or version, regenerate the description and native segment before testing/packaging:

```sh
python3 tools/build_description.py --android-jar /path/to/android.jar --sdk /path/to/hmgapi-sdk
python3 tools/rebuild_segment.py --zig /path/to/zig
python3 tools/test.py --android-jar /path/to/android.jar --sdk /path/to/hmgapi-sdk
python3 tools/package.py mod --d8-jar /path/to/r8.jar --sdk /path/to/hmgapi-sdk --android-jar /path/to/android.jar --android-build-tools /path/to/build-tools/34.0.0
python3 tools/package.py check --d8-jar /path/to/r8.jar --sdk /path/to/hmgapi-sdk --android-jar /path/to/android.jar
python3 tools/bundle.py --upstream-bundle /path/to/carplay-ultra-lite-bundle-1.0.0.zip --mod-package out/mod/cp-climate-1.3.3-ev6.25.zip --sdk /path/to/hmgapi-sdk
python3 tools/build_hmg_upgrade.py --assets /path/to/verified-stable-assets --mod-package out/mod/cp-climate-1.3.3-ev6.25.zip --sdk /path/to/hmgapi-sdk
```

`test.py` also uses Python `cryptography` for the independent encrypted transport test.
`test_video.py` uses only local TLS/HTTP fixtures and verifies the pinned library downloads.
Mod packaging signs the Android 4.4 dashboard APK with `dashboard-key.p12` and `dashboard-key.pass` stored alongside
the mod's author key. Keep both files for later APK updates.
`rebuild_segment.py` needs clang, Zig's linker and pyelftools. It reuses pinned stock bindings and guards;
it cannot port another stock library. That still requires its stock file and the original `tools/build.py` workflow.
Tool versions and checksums are in [tools/toolchain.json](tools/toolchain.json).
The mod build merges the optional video engine into one DEX with pinned R8 8.5.35; checker builds use D8 8.3.37.
Application sources compile against API 19. R8 links against a verified API 34 jar to resolve ExoPlayer's guarded
newer-platform code, while retaining DEX 035 / minimum API 19. Dependencies and hashes are in `video/fetch-libs.sh`.

Packages target DEX 035 / API 19 and use the persistent author key at
`~/.config/carplay-ultra-lite-ev6/author.key`. Only [the public key](signing/author.pub) belongs in Git.
Expected author UUID: `51951394-274a-8d4b-8396-c831913a9a44`. Updates must retain that key.
The separate checker, `ev6-carplay-check` version `1.1.0-ev6.4`, sends no commands or listener registrations.
It exports to the included `CarPlayUltraLite-Check` folder; ADB alternative: `sh check/check.sh`.

No manufacturer binaries or private diagnostic files belong in Git.

## Attribution

Based on [LIVI by Lasse Heitgres](https://github.com/f-io/LIVI).
CarPlay Ultra-Lite and this fork are GPL-3.0-or-later; retain [LICENSE](LICENSE), [NOTICE](NOTICE),
[mod/NOTICE.md](mod/NOTICE.md) and the source-data notices. Upstream source archive SHA-256:
`ea679ecf94764d71b550704d0d69fce8cf0a0f16dd94b554b9bd8d7c4f5e2f45`.
The ev6.5 port also credits joshuaauger v1.1.15; bundled video dependency licenses are in [video/licenses](video/licenses).
