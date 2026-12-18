# Attribution

- Universal CarPlay Ultra (1.1.0) for HMG-API is derived from CarPlay Ultra / cp-climate (CarPlay Ultra-Lite),
  updated for universal Gen5W compatibility (wired and wireless CarPlay). GPL-3.0-or-later; see `LICENSE`.
- Credit for the CarPlay Ultra feature flags and handshake work goes to SafariForest.
- Based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI). Copyright (C) 2025-2026 Lasse Heitgres,
  GPL-3.0-or-later, with an additional term under GPLv3 §7(b); see `NOTICE`.
- `recipes/cp-climate-theme-fc7.recipe` and `lib/libcpultheme.so` derive their iAP2 gate pattern from the
  E-GMP CarPlay EV Routing mod (GPL-3.0-or-later).

The EV6 wired build accepts the original 1.1.2 theme library or the 1.1.6 library with
USB session start. Both use the same fc7 recipe. The USB message format and negotiation
behavior are based on Universal CarPlay Ultra 1.1.6. The supplied distributions include
compiled JNI code without its corresponding source. Keep these optional builds local.
