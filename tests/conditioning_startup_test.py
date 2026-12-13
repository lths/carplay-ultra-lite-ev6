"""Run the installed helper's boot section with the HMG-API root command grammar."""
import os
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
helper = (ROOT / "mod/svc/helper.sh").read_text()
startup, marker, _ = helper.partition("while true; do")
assert marker, "expected the helper poll loop after startup"
GET = "setting-get cp-climate"
START = "service-start cp-climate conditioning"

with tempfile.TemporaryDirectory(prefix="ev6-startup-") as tmp:
    work = Path(tmp)
    daemon = work / "hmgapid"
    daemon.write_text("""#!/bin/sh
echo "$*" >> commands
case "$*" in
    "setting-get cp-climate")
        if [ "$OUTAGE" = read ]; then exit 2; fi
        echo "$SETTINGS"
        ;;
    "service-start cp-climate conditioning")
        if [ "$OUTAGE" = start ]; then exit 1; fi
        if [ "$OUTAGE" = once ] && [ ! -f retry ]; then touch retry; exit 1; fi
        ;;
    *) echo "unknown op or wrong arguments" >&2; exit 2 ;;
esac
""")
    daemon.chmod(0o755)
    commands = work / "commands"

    def test(settings, expected, outage=""):
        commands.write_text("")
        env = dict(os.environ, PATH=tmp + os.pathsep + os.environ["PATH"], SETTINGS=settings, OUTAGE=outage)
        result = subprocess.run(["sh"], input="sleep() { :; }\n" + startup, cwd=tmp, env=env, text=True,
                                capture_output=True, check=True, timeout=5)
        assert commands.read_text().splitlines() == expected, commands.read_text()
        assert "unknown op" not in result.stderr
        assert ("startup unavailable" in result.stdout) == (outage in ("read", "start"))

    enabled = '{"vehicle_page":true, "hmg_conditioning" : true }'
    test(enabled, [GET, START])
    test('{"hmg_conditioning":true,"other":false}', [GET, START])
    for disabled in ('{}', '{"hmg_conditioning":false}', '{"hmg_conditioning":"true"}',
                     '{"other_hmg_conditioning":true}', '{"hmg_conditioning":trueish}'):
        test(disabled, [GET])
    test(enabled, [GET, START] * 2, "once")
    test(enabled, [GET] * 3, "read")
    test(enabled, [GET, START] * 3, "start")
    print("ok   Root helper starts only the enabled service, retries transient errors and sends no heating commands")
