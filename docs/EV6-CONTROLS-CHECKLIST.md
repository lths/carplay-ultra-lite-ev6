# EV6 controls checklist from the Live Car Controls photo

The owner supplied this photo on 2026-11-20 as a feature checklist. The screen's source was not supplied.
The public joshuaauger v1.1.15 source and its main/climate development branches do not contain that console.
A visible button is not evidence of its vehicle command, enum, feedback or compatibility with this EV6.
This list separates implemented functions from remaining work; it does not advertise unsupported controls.

## Implemented in this EV6 build

| Photo controls | EV6 integration / validation |
| --- | --- |
| Power, AUTO, A/C, SYNC, Driver Only | Existing native Climate controls; preserve tested EV6 mappings and feedback. Passenger-zone power is Driver Only. |
| Driver/passenger temperatures, LO/HI and quick temperatures | Existing native target-temperature controls. The photo's preset buttons do not add a new vehicle function. |
| Fan OFF and levels 1–8 | Existing native fan slider/power with the checked raw-step conversion. |
| Face, bi-level, floor, windshield/defrost | Existing mapped vent and defrost controls. Any additional combined floor/defrost enum still needs stock-command evidence. |
| Front defrost / maximum defrost, rear defrost | Existing native controls; rear defrost requires READY and verified body-listener feedback. |
| Maximum A/C | Existing ON action combines A/C, recirculation and fan. A separate reversible OEM maximum-A/C mode has not been established. |
| Recirculation / fresh air | ev6.8 corrects ev6.7's unsuccessful learning path with a local handoff and CarPlay-owned persistence. Unknown front selectors require confirmed stock ON/OFF calls using the same selector. Learning and replay need an on-car check. |
| Front seat heat / ventilation, wheel heat | Existing native/Comfort controls, preserving the owner's confirmed commands and feedback guards. |
| Rear-left/right seat heat | Optional **Vehicle → Comfort** rows offer low, high and off. Requires HMG-API's documented two-step equipment option and valid live feedback via the named stock calls. Needs a check on the equipped EV6. |
| Door, lock, trunk, parking brake and speed | Read-only **Vehicle → Body**. Invalid or missing status values appear as a dash. Needs a check on the EV6. |
| Volume up/down/mute | Existing CarPlay volume integration and manual media buttons; automatic audio resume remains removed. |
| Battery preconditioning | Launchpad remains the default integration. The last checked unit lacked the app. ev6.10 adds an optional guarded HMG-API 1.1.0 path that shows controller status in Charging beside the car's actual conditioning indicator. |
| Open / close charge port | ev6.7 adds buttons using `IBCMService.requestChargeLockDoor(boolean)`: false opens, true closes. Exact signature lookup, a fresh Park read and a 5-second rate limit apply. A submitted request is not shown as confirmed physical movement. Needs an owner test. |
| Live battery / energy information | ev6.7 adds a Charging section with battery %, range, decoded charge state/connection, unit-aware power/time, real conditioning state and data availability. Unmapped states and unverified raw units remain unavailable. |

## Missing functions requiring additional evidence or equipment checks

| Photo controls | Remaining prerequisite |
| --- | --- |
| Separate HEAT control | Identify the stock EV6 command and actual feedback; A/C OFF alone is not a verified HEAT command. |
| Smart Vent, Auto Defog, After-Blow, Air Clean | Establish supported options, settings getters, command enums and persistent-versus-temporary behavior. |
| Rear HVAC / rear temperature | Confirm actual rear-zone hardware and interface. The current EV6 integration is a two-zone front climate system; rear vents do not establish a controllable rear HVAC zone. |
| Hood status | Confirm the listener's hood values against the EV6 display. |
| Lock/unlock, Open/Close All Doors | Identify supported stock commands and guards. “Open doors” must not be assumed to mean unlocking or powered door movement. |
| Trunk open/close, height levels and speed | Check powered-tailgate equipment, stock request APIs, option limits and movement feedback. |
| All/per-window movement and 25% ventilation | Verify each window command, position encoding, stop behavior and state feedback. No generic movement enum is inferred from the photo. |
| Sunroof and sunshade | Check equipment and independent shade actuation, then verify stock commands and positions. |
| Steering angle, brake pedal and other top-bar values | Some read-only probes exist. Validate their units and freshness before offering display rows. |

Charge-port provenance: [HMG-API vehicle commands](https://github.com/Open-HMG/HMG-API/blob/main/docs/vehicle-commands.md)
and its [EV6 test record](https://github.com/Open-HMG/HMG-API/blob/main/docs/car-test.md).
## HMG-API bindings in the EV6 Dashboard

| Interface | Dashboard or panel use |
| --- | --- |
| `charge_door` | `open` with HMG-API's fresh Park check and five-second rate limit. Physical confirmation is separate. |
| `seat_heat`, `seat_vent`, `wheel_heat` | Front seat heat/ventilation, rear two-step heat and steering-wheel heat. The menu shows the named seat and wheel readings. |
| `conditioning` | Start/stop when enabled in mod settings. Ownership and HMG-API guards apply; the live indicator and controller state are displayed separately. |
| `ambient_light` | Owner-authorized colour and brightness, with an explicit release and automatic yield when the owner changes Kia's light setting. |
| Named reads | Traction SOC, 12V SOC, minimum cell temperature, Park, conditioning, and seat and wheel states. HMG-API supplies cached or existing listener readings. |
| Stock media and vehicle interfaces | DiPO's Now Playing widget broadcast supplies title, artist and album art. The existing signature-checked OEM interfaces supply cabin setpoints, range, charging and the two CarPlay volume streams. |

The reviewed catalogue also covers parking guide lines and startup notice dismissal. Those functions are outside
the dashboard controls. Lock actuation, window/roof and tailgate movement, and HVAC setpoints or audio volume via
the named command API are absent from the reviewed catalogue. Unverified charging units and OEM Binder readings
unavailable to the APK appear as a dash or unavailable. [EV6 firmware map](https://github.com/Open-HMG/HMG-API/blob/main/maps/kia/ev6/usa/260507/car.json) · [Vehicle commands](https://github.com/Open-HMG/HMG-API/blob/main/docs/vehicle-commands.md) · [Mod reference](https://github.com/Open-HMG/HMG-API/blob/main/docs/mod-reference.md).

## Next owner test

1. Connect CarPlay, open Kia's **touchscreen** climate page, ensure recirculation is **OFF**, wait three seconds,
   turn it **ON**, wait three seconds, then **OFF** and wait three seconds.
   **Vehicle → Comfort → Fresh-air control** should show **Kia command learned**.
2. Turn recirculation on, then request fresh air in CarPlay. Confirm Kia's state changes. Physical buttons alone
   may bypass the observed Java command and cannot be relied on for training.
3. While actually charging, compare the new Charging page with Kia's EV page. Capture the filtered USB log if
   state/connection is unavailable; the log inventories only allowlisted charging getter signatures and enum values.
   Choose power/time units only after comparing the recorded raw value with Kia's displayed measurement.
4. Check the charge-port buttons in Park, allowing five seconds between requests; confirm movement at the port.
5. Notifications appear in Vehicle notification history on real events while CarPlay is connected; no startup
   test entry is posted. This is not a remote phone-push service while away from the car.
