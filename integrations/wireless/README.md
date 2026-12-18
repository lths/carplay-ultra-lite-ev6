# Optional CarPlay HUD continuity for Wireless 2.2.0

This source patch targets [Open-HMG Wireless v2.2.0](https://github.com/Open-HMG/hmgapi-wireless-cp-aa/tree/v2.2.0)
at `41aff814374730c46cec52ab49c953d0f6368eb9`. The patch modifies that AGPL-3.0 project and is
provided under its license. It belongs with the Wireless maintainer. Neither receiver ZIP installs
it. Keep the existing signed Wireless provider on the car.

With turn-by-turn enabled, the experimental `ev6_route_continuity` switch defaults off.
With the switch on, a ready wireless route can clear stale guidance and request a refresh once after
90 seconds without a usable maneuver update. A later update starts a new interval. The existing
provider retains ownership. A handoff to Kia, disconnect or link replacement cancels pending work.
With `tbt_standard` on, two recent plausible readings for the same maneuver can also show an intermediate
HUD distance for 150 ms, at least 80 metres from the turn. This uses observed distances only.
An unusually long quiet stretch may look stale. Check this on the target firmware before enabling it.

## Reproduce from a clean upstream checkout

Set `PATCH_DIR` to the absolute directory containing this README, `ANDROID_JAR` to an Android 19
platform jar and `HMGAPI_SDK` to the unpacked 1.1.0 SDK. In a disposable Wireless checkout, run

```sh
git checkout --detach 41aff814374730c46cec52ab49c953d0f6368eb9
git apply --check "$PATCH_DIR/ev6-continuity.patch"
git apply "$PATCH_DIR/ev6-continuity.patch"
classes=$(mktemp -d)
javac --release 8 -cp "$ANDROID_JAR:$HMGAPI_SDK/lib/*" -d "$classes" \
  $(find wireless-carplay-aa/src wireless-carplay-aa/stubs -name '*.java') \
  "$PATCH_DIR/RouteContinuityTest.java"
java -cp "$classes" hmgapi.mods.wireless.dipo.RouteContinuityTest
```

These host checks cover distance, timing and cancellation policy. They cannot confirm HUD output
or iAP2 behavior. Before packaging upstream, verify route end, a long straight road, switching to
Kia navigation and a reconnect during refresh. Do not install two guidance providers.
