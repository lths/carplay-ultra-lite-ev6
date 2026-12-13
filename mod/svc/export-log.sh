#!/system/bin/sh
# Root helper, called every ten seconds. Export only this mod's climate/video/media diagnostics,
# excluding receiver handshakes and unrelated mods. hmgapid usb <id> returns one path per line.
[ -n "$HMGAPI_DATA" ] || exit 1
hmgapid usb cp-climate > "$HMGAPI_DATA/diagnostic-usb-paths"
[ -s "$HMGAPI_DATA/diagnostic-usb-paths" ] || exit 0
{
    echo "CarPlay Ultra-Lite EV6 diagnostics (recent saved HMG-API log)"
    hmgapid log | grep -E '\[cp-climate\] (CAR |VEH |VS phone set |VS phone may not write |VS OPACK |VS[01] transport |VIDEO |STOCK |MEDIA |AUDIO |CALLUI )'
} > "$HMGAPI_DATA/diagnostic.tmp"
if grep -q '\[cp-climate\]' "$HMGAPI_DATA/diagnostic.tmp"; then
    mv "$HMGAPI_DATA/diagnostic.tmp" "$HMGAPI_DATA/ev6-carplay.log"
fi
# Keep the small report suitable for sharing. Strip log prefixes and allow only a fixed schema.
hmgapid log | grep -F '[cp-climate] HEALTH ' | while IFS= read -r entry; do
    echo "${entry#*HEALTH }"
done | grep -E '^session=[0-9]+ decoderErrors=[0-9]+ timeouts=[0-9]+ keyframes=[0-9]+ failed=[0-9]+( readErrors=[0-9]+ soc=(true|false) charge=(UNKNOWN|IDLE|DISCONNECTED|CHARGING|COMPLETE|FAULT) energy=(true|false))?$' > "$HMGAPI_DATA/health.tmp"
if [ -s "$HMGAPI_DATA/health.tmp" ]; then
    mv "$HMGAPI_DATA/health.tmp" "$HMGAPI_DATA/ev6-health.txt"
fi
while IFS= read -r folder; do
    [ -d "$folder" ] || continue
    for report in ev6-health.txt ev6-carplay.log; do
        if [ -f "$HMGAPI_DATA/$report" ]; then
            cp "$HMGAPI_DATA/$report" "$folder/$report"
        fi
    done
done < "$HMGAPI_DATA/diagnostic-usb-paths"
