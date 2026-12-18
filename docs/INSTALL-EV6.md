# EV6 ev6.25 update and test

For the owner's existing installation, use **cp-climate-1.3.3-ev6.25-usb.zip**.
Use the standard build for an existing Wireless installation. The separate wired variant uses the same
mod ID and version. Install only one. The two builds target the 2024 EV6 CVEV USA 260507.
The receiver applies each session's accepted theme and video features to the stream handlers.
The video bridge now checks a separate token per connection and preserves large stream IDs.
Keep video off unless testing in Park. Playback requires fresh Park and zero speed.
The crash guard keeps two attempts per ten minutes. A recorded version change starts a fresh count.
Older timestamp-only records still count until they expire or a session stays connected for a minute.
This includes the ev6.22 fix for video startup when the iPhone sends Play or requests the screen before the video item.
It also reports unsupported protection and returns to CarPlay if playback is rejected. Apple TV titles
that require FairPlay remain unsupported. The ev6.21 USB, theme and climate features are included.
It includes ev6.19’s filter for repeat requests for Kia’s active-call controls after answering in CarPlay.
It includes the ev6.18 changes to conditioning service startup, charge targets and receiver recovery.
These changes still need a parked test on the target firmware.
Open **EV6 Dashboard** from
**CarPlay → Vehicle → Head unit** or Kia's app menu.
The dashboard's **Now Playing** card provides **Previous**, **Play**, **Pause** and **Next**.
The Home request waits for the first foreground opening of CarPlay. Shared theme registration and HMG-API
preconditioning remain optional.
For fresh-air learning, Kia's app hands the
observed command to CarPlay, which confirms the state change and saves in its own files. It can learn an
unnamed front selector from a confirmed ON/OFF pair. Charging information, real vehicle notifications and
Park-only charge-port requests are retained. Automatic audio resume remains removed. The feature coverage and remaining
prerequisites from the owner's photo are in [EV6-CONTROLS-CHECKLIST.md](EV6-CONTROLS-CHECKLIST.md).

To also update HMG-API and Wireless, use the separate staged **hmg-1.1.0-upgrade-usb.zip**.
Keep **Shared CarPlay identity OFF** in Wireless while using the legacy themed-routing mod.
The optional migration to EV Routing 0.5.2 and the shared theme is described in [HMG-UPGRADE.md](HMG-UPGRADE.md).

## Standard wireless update

1. Confirm HMG-API is **1.1.0-rc.1 or later**. The new video observer hooks require that version.
2. Unzip the update USB ZIP. Copy **HMGAPI** and **CarPlayUltraLite-Logs** to the USB stick root.
3. In HMG-API, select **Check USB updates**, install **CarPlay Ultra-Lite 1.3.3-ev6.25**, apply and restart the unit.
   Keep the working official wireless mod and the existing theme-enabled routing mod enabled.
4. Keep **CarPlay Ultra** on in this mod and the matching **CarPlay theme** on in the routing mod.
5. Reconnect CarPlay. Remove the installation USB stick while establishing wireless CarPlay.
   If CarPlay still shows or opens Apple's **Radio** app, or the Climate controls remain absent, forget the car
   on both the head unit and the iPhone (**Settings → General → CarPlay**, plus Bluetooth), then pair again to
   refresh the cached vehicle description.
6. Check for **1.3.3-ev6.25** under CarPlay's **Vehicle → Head unit** section.

### Parked checks for ev6.25

Keep the current Wireless and routing providers for the standard update. The separate Wireless 2.2.0
source patch and the offline calibration tool are not part of either update. Keep a known working
update available. The new features have been checked with host simulations only.

1. While parked, open **Vehicle → Trip and Energy**. Check observed time, distance and efficiency,
   estimated energy use, the battery profile and power readings. A dash means the input or observation
   period is missing. Net use is estimated from battery percentage and the detected capacity.
   Reconnect and check that readings start unavailable. A stalled sample expires after 12 seconds.
2. Answer an incoming call on the CarPlay touchscreen. Confirm the active screen stays with CarPlay.
   A single missing call reading gets a short resample. Check normal hang-up, deliberate opening of
   Kia Phone and Bluetooth fallback after an actual disconnect. This filter only addresses automatic
   screen launches. Audio routing remains with the provider and Kia.
3. After the call, try **Vehicle → Head unit → Switch phone or connection** with CarPlay in front.
   When available, this opens Kia’s device selection screen. Choose a phone or connect USB using
   the provider’s normal controls. Check the CarPlay connection row on return. USB availability
   alone does not indicate a transfer. The selection indicator expires after one minute. No forced
   disconnect or seamless call transfer is implemented.
4. Optional settings take effect after a restart. Try one at a time.
   - **Vehicle favorites** requests Charging, Comfort and Trip tiles. If iOS ignores the first
     format, try the alternate format. The regular rows remain available.
   - **Live CarPlay layout** requires Ultra, the Vehicle page, a 1920 × 720 main display and a
     negotiated view-area offer. Use the Head unit buttons in Park with CarPlay visible.
     The receiver can request a side or bottom dock. The split option requests a right-hand
     1280 × 720 view and requests a full layout again after 15 seconds on the same connection.
     A request confirms only local submission. Check what the iPhone actually draws and where
     touches land. If the display stays narrow, request the bottom dock or restore **Use startup
     dock only** and reconnect. This adds no second app to the unused part of the screen.
   - **Tire status diagnostics** samples raw values when Park is confirmed. A dash means unavailable.
     Verify wheel order and codes against Kia before interpreting anything. Use Kia’s own tire display
     for pressures and warnings.
5. For parked video, follow the clear-video test below. If the show request stalls for four seconds,
   the receiver requests the screen back. On a decoder error, a successful keyframe request can produce
   a four-second `VIDEO decoder observation` in the diagnostic log. A counter reset does not verify a
   visible frame. No automatic screen restart is performed. Protected Apple TV video remains unsupported.
6. Leave charge-door timing, disconnect-during-command, speed loss and delayed Park responses to the
   automated fixtures. Verify charging transitions through normal use. Two distinct observations
   are required and a data gap over 30 seconds starts a new baseline.

### Parked checks for ev6.24

Connect for over a minute, disconnect, then reconnect. Confirm the theme, climate controls
and call screen still work. With video enabled, use the [clear video test](#wireless-video-check-for-ev622).
In the USB diagnostic log look for `VEH session=`, `VEH SETUP end` and `VS0 transport ready`.
`usbReady` and `wlanReady` describe available interfaces. The vehicle channel reports its
actual interface as `link=wireless`, `link=USB` or `link=unknown`. A SETUP value of
`discovery` means the receiver has yet to record a feature offer. Check that a replacement
session has its own settings and the healthy-session message appears only after a full minute.
For a parked video test, check for `videoPlayback=true` in the session log and
`VIDEO eligibility Park and zero speed confirmed`. Disconnect while playing a clear item,
reconnect and confirm the old item stays closed. Select the test video again and verify
both picture and audio. Check call handling and climate controls after leaving the player.
Test loss of Park and speed feedback only in the host fixtures.

## Wired setup

Use **cp-climate-1.3.3-ev6.25-wired-usb.zip** only for standalone USB CarPlay without Wireless.
For USB alongside Wireless, keep the standard build and its existing theme provider, then enable
**Wired CarPlay Ultra**. Both options require working stock wired CarPlay.

1. Park the car. Check the HMG-API version and copy only your chosen archive’s **HMGAPI** and
   **CarPlayUltraLite-Logs** folders to the USB stick root. Keep a copy of your previous build and settings.
2. For standalone use, disable Wireless and any EV Routing identification provider. Install the wired
   build via **Check USB updates**. Verify **CarPlay Ultra**, **Wired CarPlay Ultra** and **Standalone Ultra theme**
   are on. Saved settings from an earlier installation may override defaults.
3. For either wired configuration, the owner must add \`cp-climate\` to the \`overrides.allow_network\` list
   in HMG-API’s \`hmgapi.json\`, preserving other entries. Review the network plan before applying.
   Without approval HMG-API skips the USB rules. The rules cover TCP 7130–7135 on \`ncm+\` for the
   vehicle and theme channels. Optional parked video over USB is outside this test.
4. Apply and restart. Remove the installation stick and connect the iPhone by USB. USB ADB keepalive
   is suppressed in wired mode. Verify the Vehicle page, climate feedback, theme, call handling and reconnect.
   Re-pair if iOS cached an old layout. Check logs for \`VEH standalone theme armed\` on standalone installations.
   If another provider is active or the stock iAP2 library differs, standalone registration is withheld.
5. The local Universal 1.1.6 wired variant adds **Experimental USB session start**, off by default.
   First complete a normal USB session to save the receiver identity. To test while parked, turn
   the experiment on, restart, reconnect over USB and check for `VEH USB session declared`,
   `armed 0x4301` and an increase in `sent` when the phone offers availability. Unplug and
   check for `clear code=0`, then reconnect. The log includes the offered transport,
   selected transport and a reason for failed requests. Repeated failures stop after ten attempts. If the session fails, switch the experiment off
   and restart. A restart also clears the native declaration. The 1.1.2 theme build lacks this setting.
6. To return to wireless use, disable the experimental and wired options, remove this mod’s USB network approval if unused,
   and restore the standard variant and previous provider settings. HMG-API may require removing the
   same-version variant before installing the other. Save your settings first.

## ev6.21 parked checks

- Allow 20 seconds after startup for incomplete equipment readings. If already connected, disconnect
  and let the detection retry before reconnecting. The layout stays fixed during an active session.
- **Rear temperature indicators** needs rear heat detection. Confirm each detected side mirrors the
  driver’s setpoint and has no independent temperature commands.
- **Steering wheel heat control** defaults to EV6 VR and BCM. The experimental USM switch requires
  a confirmed option and both feedback values. It reports on or off. Allow eight seconds between presses.
- **Ultra feature profile** defaults to Full. After selecting Non-audio, check music, Siri, an incoming call
  answered on the CarPlay touchscreen, and return to music. Restore Full if audio behavior changes.
- Leave **Compatible climate callbacks** and **Receiver memory placement** off on a working receiver.
  They are opt-in compatibility tests. Check the log for listener registration and receiver load results.

## ev6.20 comfort and reconnect checks

Use **HMG-API → Mods → CarPlay Ultra-Lite → Settings**. Apply and restart after changing these options.
Leave your existing Wireless and theme provider settings in place. Verify each control while parked.

| Setting | Default | What to check |
|---|---|---|
| Vent direction card | Driver side | Try Passenger side, reconnect, then check both upper and lower controls. Confirm AUTO and the wheel button remain accessible. |
| Detect front comfort equipment | On | Check both front seat controls against Kia’s equipment. If an option was unavailable during startup, try a restart or turn detection off to use the manual layout. |
| Rear seat heat in Climate and Vehicle | Off | Enable only for equipped seats. Check low, high and off separately on each side. Watch Kia’s feedback. |
| Restore manual fan speed after AUTO | Off | If enabled, choose a manual speed with climate running. Turn AUTO on and then off using only the AUTO button in CarPlay. Check the blower returns to the previous manual speed. |

Rear Climate controls require Kia to report a two-step heater and a known level at startup. Controls
can appear on one side only. When a reading is missing, try **Vehicle → Comfort** once Kia has initialized.
The iPhone decides which seat panels it displays. The mod checks live support again before sending.

Set distinct temperatures, let them appear on CarPlay and turn climate off. After restarting the receiver,
confirm the previous targets display while climate is off and that live readings take priority once it is on.
The receiver stores only the latest temperature targets and manual fan speed in its private
`cpc-climate-memory` file. Loading this file sends no vehicle commands.

Disconnect and reconnect wireless CarPlay twice. Check for current climate readings, working controls
and the selected theme after each reconnect. Confirm media audio and the incoming-call behavior below.

## Incoming calls

1. While parked, connect wireless CarPlay, put it on screen and receive a test call. Confirm that the call
   appears in CarPlay, then answer on the CarPlay touchscreen. Check that CarPlay stays visible after
   connection, that both sides can hear and that Kia’s mute and hang-up screen stays closed. Open Kia’s
   phone controls manually and verify that they still work. End the call and test declining another call.
2. Disconnect wireless CarPlay with Bluetooth still connected and receive another test call. Confirm Kia's
   call screen opens and the call can be answered there.
3. While parked on a test call, disconnect wireless projection with Bluetooth still connected. If Kia takes over
   the call, check that its controls become available. The filter checks for the same hands-free phone on two
   consecutive polls. It can restore Kia over DiPO or over the stock launcher after disconnection. Opening a
   different app or the factory camera takes priority.
4. If Kia still takes over during an active wireless CarPlay connection, collect the USB log just after the test.
   `CALLUI` lines record the decision without caller numbers or Bluetooth addresses. The setting is under
   **HMG-API → Mods → CarPlay Ultra-Lite → Settings** and takes effect after restarting the head unit.
   Only DiPO controller value `1` confirms initial CarPlay ownership. This filter leaves audio routing unchanged.

The Bluetooth app also retains recent screen decisions across restarts in its private files directory
`/data/data/com.hkmc.bluetooth/files/`. Read `cpc-call-screen.log.1` (older) and `cpc-call-screen.log`
(current) through the existing diagnostic connection if the USB log has rotated. Each is limited to 16 KiB.
They contain timestamps, decision labels, screen categories and call-state flags. A `blocked active repeat`
entry identifies a second automatic request after answer. A `tracking ended SHOW_KIA` entry indicates a
confirmed handoff. Check for a subsequent fallback launch entry to see whether Kia was opened.

## Energy, trip and history

- **Settings** changes the start page, distance units, battery temperature scale, climate strip and seat shortcuts.
  The fan opens Kia Climate. Seat and wheel buttons open level selectors. Cabin setpoints follow the car.
- **Energy** and **Vehicle → Charging** show the AC target first and the DC target second.
  Compare both with Kia’s charge limits. The Gen 2 reader converts half-percent counts to 50–100%.
  Invalid values appear as dashes. The mod cannot change these limits. EVSE ready describes
  the on-board charger's equipment signal. A connected cable, active charging and a warm pack are separate facts.
  Compare minimum cell temperature and conditioning with the car. Unknown values appear as dashes.
  The chart keeps the last verified kW sample for each whole SOC in the latest observed charge.
- **Trip** uses the odometer and a matching 58, 77.4 or 84 kWh battery profile. Estimated net energy requires
  a drop of at least half a percentage point. Efficiency starts after one kilometer. The propulsion estimate
  subtracts sampled cabin, pack and accessory consumption from net use. It includes losses and regeneration.
  Coarse SOC and short trips can produce large errors. Keep using Kia's readings for driving decisions.
- In Park, open **Settings → Enter remaining trip distance**. The estimate reduces the entered distance by
  odometer progress and applies the ratio of remaining distance to the car's current range to SOC.
  This assumes constant consumption. The entry stays in memory for up to a day and uses no Apple Maps data.
- **Vehicle** shows the last available door, lock, hood and trunk feedback. Compare each position with the car
  while parked. Kia remains the source for tire pressures and maximum cell temperature. The 12V alert requires
  two readings at or below 40% and rearms at 50%. These are software thresholds, independent of Kia warnings.
- **History** shows observed segments only. Tap the list to page. The worker samples during projection or recent
  dashboard activity. Idle periods, head-unit shutdown and gaps over 30 seconds split segments. Charging energy
  integrates verified kW over time or estimates it from SOC gain and capacity. History distances use kilometers.
  The 12V chart shows sample order, with up to one reading per minute of observation.
  **Save EV6 energy history locally** defaults on. The private DiPO file holds up to 24 timestamped entries,
  96 auxiliary samples and one charging curve. An abrupt shutdown can lose the latest minute.
  Disable the setting and restart DiPO to clear the file and keep history in memory only.
- **System** shows firmware, snapshot age, active data sources and error counters. With the USB log folder
  present, **ev6-health.txt** contains only receiver and vehicle counters, availability flags and charge state.
  The separate **ev6-carplay.log** includes more detail, including vehicle readings. Review it before sharing.

## Display and navigation

**CarPlay picture recovery** queues a fresh frame immediately after a screen timeout. Decoder errors
get 100 ms to clear. A timeout takes priority over a queued decoder retry. A reset, an existing key-frame
request, a hidden CarPlay screen, parked video or disconnection can cancel recovery. Requests are at least
ten seconds apart and limited to three per rolling minute per session. If the image freezes, look for
`VIDEO frame request` in the diagnostic log. It records the actual scheduling delay and whether the receiver
accepted the request. Acceptance cannot confirm that the picture returned. A lost connection may still
require reconnecting. Disable the setting and restart to turn off automatic requests.

Wireless 2.2.0 already offers **Turn-by-turn on the cluster and HUD** (`tbt`) and its optional car-format
mode (`tbt_standard`). Use those controls in Wireless. Test with a supported route while parked.
This ZIP leaves Wireless and routing unchanged. It provides no physical cluster video, replacement Apple
vehicle theme, camera activation or front and side camera recording.

## Dashboard and split screen

1. Open **EV6 Dashboard** from Kia's **All Menus** or **CarPlay → Vehicle → Head unit**. If the Kia tile is missing,
   look in **All Menus → Menu → Edit Home Icons**. HMG-API adds the tile automatically when the profile has a free
   slot. The head unit draws the dashboard, with track metadata and album art from CarPlay's media feed.
2. Connect CarPlay, start a track, then return to **EV6 Dashboard**. Confirm **Media volume** below the driver
   temperature and **Navigation volume** below the passenger temperature. Each changes one step of its own
   CarPlay audio stream. A dash and disabled controls indicate that the app could not read that stream.
3. In Kia's **Settings → Theme/Layout → Split Screen**, select **HMG-API**. Choose **EV6** if there are multiple
   HMG-API panels. The widget refreshes when it is added, on its normal Android widget schedule, or when tapped on
   **↻**. **Dashboard** opens the full head-unit screen. Kia controls whether a split-screen page can appear
   alongside CarPlay with the selected projection layout.
4. Try **Seats & wheel**, **Ambient light**, and **Open charge port** while parked. HMG-API may ask you to authorize
   the command. Ambient colour requires Kia's **Custom colour** setting. **Restore vehicle setting** gives up the
   ambient-light lease. Use Kia's physical readouts to confirm each effect. **Condition battery** requires the
   mod's **Battery conditioning through HMG-API** setting.
5. With a song playing in CarPlay, return to the dashboard and try **Pause**, **Play**, **Next** and **Previous**.
   Confirm the phone's playback and track details change. Disconnect CarPlay and confirm that the buttons
   dim, then reconnect and try them again.

If tapping **EV6 Dashboard** in CarPlay displays **EV6 Dashboard unavailable on the head unit**, save the
`CarPlayUltraLite-Logs/ev6-carplay.log` file. It records when DiPO could not find the dashboard activity.

**Seat ventilation in the Climate app** and **Steering wheel heat in the Climate app** default on in HMG-API → Mods → CarPlay Ultra-Lite → Settings.
If the wheel widget obscures another button in your iOS Climate layout, switch **Steering wheel heat in the Climate app** off,
apply and restart; **Vehicle → Comfort → Steering-wheel heat** still uses the working EV6 command.
**AirPlay video while parked (experimental)** defaults off and has its own restart setting.
The default preconditioning switch uses the existing Precondition app. To use HMG-API 1.1.0 instead, finish
any outstanding Precondition request, turn on **Battery conditioning through HMG-API**, and restart.
With HMG-API enabled, the helper starts the conditioning service at boot without requesting battery heat.
Check **Vehicle → Charging → Preconditioning request** for an initial status such as **Off**.
After a manual request, use the adjacent conditioning indicator to confirm activity from the car.
If the status stays unavailable, check `hmgapid services cp-climate` for a running conditioning service
and `hmgapid service-log cp-climate helper` for startup errors.

**CarPlay dock position** defaults to Bottom with climate bar. Side uses the edge and removes that climate bar.
**Hide duplicate Kia climate pop-ups in CarPlay** defaults off. Enable it and restart to check on the EV6.
**Rear seat heat in Climate and Vehicle** defaults off. See the [comfort checks](#ev620-comfort-and-reconnect-checks).
With CarPlay on screen, compare **Vehicle → Body** against Kia's displays. Unknown readings appear as a dash.

The update uses the same private author key as ev6.1, UUID `51951394-274a-8d4b-8396-c831913a9a44`.
Do not uninstall that existing private mod to update it. An upstream copy signed by another author cannot
be updated with this key; it must be removed before installing this fork.

## Test while parked

1. With CarPlay connected, open Kia's **touchscreen** climate page. Ensure recirculation is **OFF** (fresh air),
   wait **three seconds**, turn it **ON**, wait **three seconds**, then **OFF** and wait **three seconds**.
   Return to CarPlay → Vehicle → Comfort. **Fresh-air control** should say
   **Kia command learned**. Physical buttons may bypass the Java calls, so use the touchscreen for learning.
   The initial OFF establishes a fresh-air baseline before the ON/OFF pair; readings alone do not authorize a command.
   If it instead says **Kia state changed; command not captured**, export the USB diagnostic log. Repeating the
   same cycle alone will not repair a missing hook. Candidate, handoff and confirmation failures now have separate logs.
2. Turn recirculation on, then turn it off in CarPlay or tap **Use fresh outside air**. Check Kia's actual state.
   The captured command must reproduce two fresh-air readings within four seconds. A failure invalidates the
   profile, posts a notification and requires another learning cycle; no alternate enums are tried.
3. Open **Vehicle → Charging** while plugged in and actually charging. Check battery/range and conditioning.
   Charging state/connection require a real typed value or an unambiguous OEM enum. If unknown, they stay unavailable.
4. Compare the logged **VEH charge raw** power/time values against Kia's charging screen. In HMG-API's mod settings,
   select **Charging power display units** and **Charging time display units** only after the scale is verified;
   then restart. Explicitly kW/W/minutes/seconds-named OEM getters are automatic. Invalid values stay unavailable.
   Power and remaining time are hidden whenever the car is not known to be charging, to avoid old unplugged values.
5. Check **Open charge port / Close charge port** in the Charging section, with the car in P. Allow five seconds
   between requests and confirm actual movement at the port. The row reports a request, not measured door position.
6. Real events populate Vehicle's notification history: low SOC, confirmed charging transitions/faults and
   conditioning changes. No test startup entry is posted. Two samples debounce transitions; gaps do not imply completion.

Check startup by disconnecting, reconnecting in the background, waiting at least ten seconds, then opening CarPlay.
**Open the CarPlay app grid at startup** submits one Home press on the first opening if DiPO exposes that control.
If Apple Radio still appears, capture the `MEDIA`, `VIDEO CarPlay` and `VS0/VS1 transport` lines from the USB diagnostics.
The logs record when Home was requested and whether DiPO accepted the key. Confirm the resulting iPhone view on screen.
Changing this setting requires a restart.
Confirm **Resume CarPlay audio** is absent from **Vehicle → Head unit**. Its old setting is removed, and any
previously saved enabled value is ignored. Play audio directly from the desired CarPlay app.

In CarPlay's Climate app, check both front seats' cooling steps and OFF, heat then OFF, and wheel heat ON/OFF.
The four cooling dots map to the EV6's three physical levels: the middle two dots share medium ventilation.
With HVAC on, choose distinct driver/passenger temperatures. Turn HVAC off: the displayed setpoints should stay
at their last valid settings, without turning the system back on. Use Kia's screen to confirm actual states.

1. Compare **battery, range and odometer** against Kia's own displays. They should occupy their correct rows.
2. Use the existing Climate page to try seat heat at **3 → 2 → 1 → Off**. Confirm physical feedback,
   and confirm Kia's buttons update CarPlay. If it remains stuck, turn it off with Kia's controls.
3. Open **Vehicle → Comfort**. Check the seat-status lines, then ventilation low/medium/high/off and wheel heat on/off.
   “State unavailable” means the required feedback is missing and the command is withheld. Ventilation requires option 6.
   Native Climate ventilation/wheel widgets remain separately switchable in the mod's settings.
4. Recheck temperature, fan and SYNC, which worked in ev6.1. Check defrost separately; rear defrost requires READY.
5. Reconnect twice and check that the CarPlay app grid appears on startup. Use Kia's own menu for FM radio.
6. Observe whether the center image still freezes. Check the System page for timeouts and frame requests.
   The virtual-cluster stream remains separate from the driver’s instrument display.

## Optional parked video

### Wireless video check for ev6.22

With the EV6 in Park, use Safari on the connected iPhone to play
[Apple’s H.264/AAC Bip Bop sample](https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/bipbop_4x3_variant.m3u8).
Use the video player’s AirPlay button and select the car. Confirm both a moving picture and sound.
If this works but a protected title fails, the two sources have different playback requirements.
This build cannot play FairPlay-protected Apple TV movies or shows. A rejected protection scheme
should give a short notice, pause the phone and release the screen. A source that supplies no playable
link is reported separately. Try the sample again without reconnecting.

If the sample also fails, export the USB diagnostics right after the test. Look for
\`VIDEO Park feedback=1\`, \`item prepared\`, \`playRequested\`, \`first picture shown\` and any \`player error\`.
An early proxy handshake error may be followed by a successful retry.

### Setup

Enable **AirPlay video while parked (experimental)** in the mod's HMG-API settings, apply and restart.
Leave **Keep video picture with the phone audio** on initially. With the car in **P** and CarPlay connected, open a video app on the iPhone that
offers AirPlay video and select the car as its output. Ordinary screen mirroring and FairPlay-protected services
are not supported. Start with an unprotected H.264/AAC MP4 or HLS stream; there is no new video-app launcher on the car.

The car shows video with a separate overlay containing close, pause/play, seek, fit/fill/stretch and captions when
the stream supplies them. Audio stays on the phone's normal CarPlay path. Close or use the car's Home key to return
to CarPlay. Confirm that normal CarPlay still works after closing video and after disconnect/reconnect.
While parked, disconnect during playback and reconnect. Confirm the old video disappears, the new session
starts without resuming it, and a newly selected video opens normally.

Video requires getGearPStatus() to report Park and getCarSpeed(0) to report zero. The receiver
samples both independently of the Vehicle page. It measures the 1.5-second freshness window from
the start of both reads and checks again on the player loop. Nonzero speed, missing or stale data
and session loss stop playback. If no picture opens, check **VIDEO eligibility**, **VIDEO playback
disabled** and **VEH SETUP** in the diagnostic log while remaining parked. Both getters, codecs
and actual phone-to-car playback still need verification on this unit.
Disable the optional feature and restart to return to the default build behavior.

## Capture the remaining faults

**Log Kia touchscreen climate commands** is on by default. For recirculation diagnosis:

1. From Kia's own **touchscreen** climate page, switch recirculation on, wait a few seconds, then off.
   Physical buttons may bypass the Java methods being observed.
2. Repeat on/off in CarPlay, waiting for the state after each tap. The current OFF mapping is unchanged.
3. If the image freezes, note the time, then use the Kia menu round trip that restores the display.
4. Insert the USB stick containing **CarPlayUltraLite-Logs**. Wait at least 15 seconds after reproducing
   the problem. The root helper copies a recent filtered log to **CarPlayUltraLite-Logs/ev6-carplay.log**.
   Remove the stick and share that file. It excludes receiver handshakes and unrelated mods.

Useful lines start with **CAR seat feedback**, **CAR learned Kia fresh-air**, **CAR fresh-air**, **VEH charge**,
**VEH notification**, **VS phone set**, **CAR sent**, **STOCK**, **VIDEO**, **MEDIA**, **VS OPACK**, or **VEH**.
New `VS OPACK` failures identify the lane and layer, byte counts, reason, cursor offset and tag location.
Offsets are relative to the named outer or pluginData buffer; no payload bytes are exported.
`VIDEO` events include the foreground package, a CarPlay-visibility estimate and the last Vehicle-shortcut
launch's result and age. `carplayVisible` uses Android's foreground-task snapshot, so it cannot prove that
video frames are updating. `lastVehicleLaunch` covers this mod's shortcuts; other app launches have no recorded
shortcut timestamp. If the task snapshot is unavailable, visibility is `unknown`.

The export is a recent log snapshot. Collect it soon after the test. Video diagnostics include the CarPlay
session number, start and end, and up to 160 decoder, frame-request and timeout callbacks per connection.
For a freeze with HMG-API 1.1.0, start **Logs → Record a problem** before reproducing it and note the time.
If no file appears, use HMG-API → Mods → CarPlay Ultra-Lite → Log, or Logs → Mods → Refresh; photos remain useful.
The old compatibility Markdown report is not required to proceed.

The charging API names are inventoried once by signature under **VEH charging candidate**. New power/time displays
and charging callbacks are not enabled until units and interfaces are verified. `getBatSoc()` is mapped by HMG-API
to the 12 V battery and is not used for traction-battery percentage.

## Complete install bundle

For an installation missing the theme dependency, the alternative
**carplay-ultra-lite-ev6-1.3.3-ev6.8-install-usb.zip** contains the private mod and the original signed
**E-GMP CarPlay EV Routing 0.4.3-ioniq6.15**, plus that routing build's source and notices.
Install routing first, then CarPlay Ultra-Lite, and apply the ev6.10 update above. The routing package's signed
profiles include EV6 USA 260507.
Routing author UUID: `4bec7579-9d68-8e3c-b667-2804d05a20b9`.
If a routing mod with a different author is already installed, remove it before installing this one;
its prior settings are removed with it. The existing working wireless mod is retained.

The optional **ev6-carplay-check-1.1.0-ev6.4-usb.zip** identifies the 260903 CarPlayCore fingerprint as unverified. It still fails the compatibility check.
Copy both its HMGAPI and CarPlayUltraLite-Check folders to the USB root to export reports.
A rerun is optional for this car; the functional logs are the next useful evidence.

## Return to the previous wireless setup

Disable CarPlay Ultra-Lite and the theme-enabled routing mod, apply and restart; keep official wireless enabled.
Forget/re-pair if the iPhone retains the theme identity. Alternatively, when testing classic CarPlay climate,
turn **both** CarPlay Ultra and the routing mod's CarPlay theme off together, then restart and re-pair.

## Attribution

Based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI).
CarPlay Ultra-Lite and E-GMP CarPlay EV Routing are GPL-3.0-or-later. See the included licenses and notices.
