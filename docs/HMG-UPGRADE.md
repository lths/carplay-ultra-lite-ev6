# EV6 staged update for HMG-API 1.1.0 and Wireless 2.2.0

This bundle targets the existing **Kia EV6 CVEV USA 260507** installation. It contains the official signed
HMG-API 1.1.0, Wireless CarPlay + Android Auto 2.2.0, optional ADB 1.0.1 and EV Routing 0.5.2 packages,
plus the EV6 fork update signed with its existing key. The bundle has been checked off-car.

## Update the existing setup

Copy the contents of one stage at a time to the USB stick root. Clear that stage's ZIPs from `HMGAPI/updates`
on the stick before moving to the next stage. The stages through **03** use the existing themed-routing package.

1. **01-update-hmgapi**. Use **HMG-API → Check USB updates**, install HMG-API **1.1.0** and restart.
   Check that HMG-API shows **Hooks on**.
2. **02-update-wireless**. Install **Wireless CarPlay + Android Auto 2.2.0**. In its settings, turn **Shared CarPlay
   identity OFF** before applying and restarting with the legacy themed-routing mod. The two packages patch the
   same serializer addresses in `libiap2session.so`. Remove the stick and verify wireless CarPlay.
3. **03-update-carplay**. Install the **CarPlay Ultra-Lite** version listed in `UPGRADE.json`, apply and restart.
   Copy `CarPlayUltraLite-Logs` to the USB stick too. Check the displayed version in **Vehicle → Head unit**
   and confirm that CarPlay reconnects without opening the integrated Radio app. The bundle includes the EV6 test instructions.
4. **optional-adb-update**. Install **ADB 1.0.1** if you use the ADB mod. Existing settings are retained.

For preconditioning through HMG-API, finish any pending request in Precondition first. Enable **Battery
conditioning through HMG-API** in CarPlay Ultra-Lite's settings and restart. Use **Vehicle → Battery
preconditioning** to submit a request. **Vehicle → Charging → Preconditioning request** shows the HMG-API
state and a recent reply. **Battery conditioning** in the Charging section shows the car's actual indicator.
HMG-API applies its READY, battery-setting, temperature and timeout checks. Turning the CarPlay switch off
checks that Ultra-Lite owns the pending or running request before sending Stop.

## Optional migration to the shared theme and EV Routing 0.5.2

Use **04-optional-shared-routing** only when you are ready to test a fresh pairing. Have the previous signed
`egmp-carplay-ev-routing-0.4.3-ioniq6.15.zip` from the legacy installation bundle available for rollback.

1. Record any routing settings you want to retain. The old package and EV Routing 0.5.2 have the same mod ID
   and different signing authors. Remove the legacy themed-routing package before installing the new one.
2. Install **E-GMP CarPlay EV Routing 0.5.2** from this stage. In Wireless, turn **Shared CarPlay identity ON**.
   In CarPlay Ultra-Lite, enable **CarPlay Ultra** and **Use Wireless shared CarPlay theme**. Apply and restart.
3. Forget the car under **iPhone Settings → General → CarPlay** and forget the Bluetooth pairing on both sides.
   Remove the stick and pair again. Check that Themes loads, climate works, and Apple Maps recognizes the Kia EV6
   with live battery data. The EV6 charging and consumption model in EV Routing 0.5.2 still needs on-car calibration.

If the shared theme fails, turn off **Use Wireless shared CarPlay theme** and **CarPlay Ultra**, restart and re-pair
to test classic CarPlay with EV Routing 0.5.2. To return to the legacy theme, remove 0.5.2, reinstall the saved
legacy routing ZIP, switch Wireless **Shared CarPlay identity** and **Use Wireless shared CarPlay theme** off,
turn **CarPlay Ultra** back on, restart and pair.

Official release notes cover the new wireless behavior and the outstanding cold-boot Bluetooth Audio focus issue.
[HMG-API 1.1.0](https://github.com/Open-HMG/HMG-API/releases/tag/v1.1.0) ·
[Wireless 2.2.0](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/releases/tag/v2.2.0) ·
[EV Routing 0.5.2](https://github.com/isaacwisdom/egmp-carplay-ev-routing/releases/tag/v0.5.2)
