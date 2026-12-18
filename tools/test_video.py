#!/usr/bin/env python3
"""Run local video tests. Use --player to exercise the player with Android stubs and a fake main loop."""
import argparse
import os
import subprocess
import tempfile
from pathlib import Path

from test import ROOT, run


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--player", action="store_true", help="also use the build's pinned Android platform stubs")
    args = parser.parse_args()
    subprocess.run(["sh", str(ROOT / "video/fetch-libs.sh")], cwd=ROOT, check=True)
    libraries = sorted((ROOT / ".cache/video/libs").glob("bc*.jar"))
    with tempfile.TemporaryDirectory(prefix="ev6-video-tests-") as temporary:
        work = Path(temporary)
        # Networking helpers refer only to these logger methods; never initialize an Android player on the host.
        stub = work / "Video.java"
        stub.write_text('package ioniq6.cpclimate.video; final class Video { static void log(String s) { } static void trace(String s) { } }')
        src = ROOT / "video/src/ioniq6/cpclimate/video"
        sources = [src / (name + ".java") for name in ("Sync", "ExtraRoots", "PhoneProxy", "TunnelHttp", "ParallelStream", "VideoLog")]
        sources += [stub, ROOT / "video/tests/PhoneProxyTest.java", ROOT / "video/tests/ioniq6/cpclimate/video/SyncTest.java", ROOT / "video/tests/ioniq6/cpclimate/video/VideoHostTest.java"]
        cp = os.pathsep.join(map(str, libraries))
        run("Compile video host fixtures", ["javac", "--release", "8", "-cp", cp, "-d", work, *sources])
        runtime = os.pathsep.join([str(work), cp])
        run("Video clock synchronization", ["java", "-cp", runtime, "ioniq6.cpclimate.video.SyncTest"])
        run("Local TLS 1.3 phone proxy", ["java", "-cp", runtime, "PhoneProxyTest"])
        run("Video privacy, trust roots and local HTTP ranges", ["java", "-cp", runtime, "ioniq6.cpclimate.video.VideoHostTest"])
        if args.player:
            from prepare_video_platform import prepare
            classes = work / "player"
            classes.mkdir()
            # Use the packaged Video source instead of the logger stub from the networking tests.
            cp = os.pathsep.join(map(str, [prepare(), *sorted((ROOT / ".cache/video/libs").glob("*.jar"))]))
            run("Compile player session fixture", ["javac", "--release", "8", "-cp", cp, "-d", classes,
                    *sorted(src.glob("*.java")), ROOT / "video/tests/android/os/Handler.java",
                    ROOT / "video/tests/ioniq6/cpclimate/video/VideoSessionTest.java"])
            run("Player session replacement", ["java", "-cp", str(classes) + os.pathsep + cp,
                    "ioniq6.cpclimate.video.VideoSessionTest"])
            enums = []
            for name in ("CarPlayTransferPriority", "CarPlayConstraint"):
                enum = work / (name + ".java")
                enum.write_text(f"package com.daudio.app.dipo.telechips; public enum {name} {{ UserInitiated }}")
                enums.append(enum)
            runtime = str(classes) + os.pathsep + cp
            run("Compile screen and player bridge", ["javac", "--release", "8", "-cp", runtime, "-d", classes,
                    *enums, ROOT / "mod/src/ioniq6/cpclimate/VideoUi.java", ROOT / "video/tests/ScreenLoanTest.java"])
            run("Screen loan cleanup", ["java", "-cp", runtime, "ioniq6.cpclimate.ScreenLoanTest"])


if __name__ == "__main__":
    main()
