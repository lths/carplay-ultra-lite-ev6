# cp-climate

Based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI)

`recipes/carplay-climate-m1.recipe` embeds `vehicleStateProtocolInfo` as produced by LIVI's
`vehicle_state` code (GPL-3.0-or-later, see data/LICENSE and data/NOTICE in the source
folder; LIVI commit in data/LIVI-COMMIT). The rest is this mod's own code, GPL-3.0-or-later.

EV6 ev6.5 adapts front Climate/schema/protocol improvements, native video hooks and the optional video engine
from joshuaauger/carplay-ultra-lite-gen5w v1.1.15, commit `4f739c79c3d884f47f914468148213994d46ca46`,
under GPL-3.0-or-later: https://github.com/joshuaauger/carplay-ultra-lite-gen5w/tree/v1.1.15/source.
Changes include EV6 command/feedback retention, an enforced fresh-Park/session gate, diagnostic redaction,
and replacing raw video side-stream recording with an acknowledging sink. Dependency notices and license texts
ship in `video-licenses/` in the signed package and `video/licenses/` in source.

EV6 ev6.11 adapts the dock setting, Body readings and optional stock climate pop-up filter from
Geijoh's Santa Fe branch, under GPL-3.0-or-later.
https://github.com/Geijoh/carplay-ultra-lite-ev6/tree/dd21b6c9a5dc45f5e8d841d42a29064479f1d5e7

`conditioning.jar` and `app/EV6Dashboard.apk` include the HMG-API 1.1.0 client from the official SDK, under AGPL-3.0.
The signed package includes its license as `HMG-API-LICENSE`. The corresponding client source is at
https://github.com/Open-HMG/HMG-API/tree/v1.1.0/core/client. They use the documented vehicle API.

EV6 ev6.12 uses the per-session command and feedback approach from Nyx-Asteria's K5 port as a reference.
https://github.com/Nyx-Asteria/carplay-ultra-k5
The DiPO media widget broadcast and field names were cross-checked in ccnc-gen5w.
https://github.com/JacobPantuso/ccnc-gen5w

The ev6.17 energy estimates use the Gen 2 auxiliary load scales and battery profile matching approach
documented in the GPL-3.0-or-later EGMP CarPlay EV Routing 0.5.2 source, VehicleSource.java.
The EV6 worker resolves selectors by name and keeps its own local observation history.
