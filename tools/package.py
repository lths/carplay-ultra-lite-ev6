#!/usr/bin/env python3
"""Build and sign API 19 mod/checker packages with pinned D8/R8 and the HMG-API SDK."""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def run(*args):
    subprocess.run([str(a) for a in args], cwd=ROOT, check=True)


def archive(folder, destination, prefix=""):
    with zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as output:
        for path in sorted(folder.rglob("*")):
            if path.is_file() and path.name != ".DS_Store":
                output.write(path, prefix + path.relative_to(folder).as_posix())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("kind", choices=("check", "mod"))
    parser.add_argument("--d8-jar", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--android-jar", type=Path, required=True)
    parser.add_argument("--android-build-tools", type=Path, help="Android SDK Build Tools 34.0.0 directory (required for mod)")
    parser.add_argument("--wired-theme-lib", type=Path,
                        help="optional Universal 1.1.2 or 1.1.6 libcpultheme.so for the local wired build")
    parser.add_argument("--key", type=Path, default=Path.home() / ".config/carplay-ultra-lite-ev6/author.key")
    args = parser.parse_args()
    args.sdk = args.sdk.resolve()
    args.d8_jar = args.d8_jar.resolve()
    args.key = args.key.expanduser().resolve()
    if args.key.is_relative_to(ROOT):
        parser.error("keep the signing key outside the repository")
    engine = args.sdk / "lib/hmgapi-engine.jar"
    if not engine.is_file() or not args.d8_jar.is_file():
        parser.error("missing SDK engine or D8 jar")
    src = ROOT / "mod/src/ioniq6/cpclimate"
    template = ROOT / ("check/mod" if args.kind == "check" else "mod")
    metadata = json.loads((template / "mod.json").read_text())
    if args.kind == "mod":
        if args.android_build_tools is None or not all(
                (args.android_build_tools / name).is_file() for name in ("aapt2", "apksigner", "zipalign")):
            parser.error("mod packaging needs --android-build-tools pointing to Android SDK Build Tools 34.0.0")
        args.android_build_tools = args.android_build_tools.resolve()
        version = re.search(r'\bVERSION\s*=\s*"([^"]+)"', (src / "CpClimate.java").read_text())
        if version is None or version.group(1) != metadata["version"]:
            raise ValueError("manifest and CpClimate versions differ; refusing to overwrite another release")
        args.version = metadata["version"]
    output = ROOT / "out" / args.kind
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="ev6-package-") as temporary:
        work = Path(temporary)
        package = work / "package"
        shutil.copytree(template, package, ignore=shutil.ignore_patterns("src", "service", "app", ".DS_Store"))
        shutil.copy2(ROOT / "LICENSE", package / "LICENSE")
        classes = work / "classes"
        classes.mkdir()
        compile_args = ["javac", "--release", "8", "-Xlint:-options", "-d", classes]
        dex_args = ["java", "-cp", args.d8_jar, "com.android.tools.r8.D8", "--release", "--min-api", "19", "--lib", args.android_jar.resolve()]
        if args.kind == "check":
            sources = [src / "CarApi.java", ROOT / "check/src/ioniq6/cpclimate/check/Main.java"]
            jar = package / "cp-climate-check.jar"
        else:
            library = args.sdk / "lib"
            dependencies = [library / "hmgapi-runtime.jar", library / "hmgapi-runtime-stubs.jar"]
            cp = os.pathsep.join(str(p) for p in [args.android_jar.resolve(), *dependencies])
            compile_args += ["-cp", cp]
            sources = sorted(src.glob("*.java"))
            jar = package / "hooks.jar"
        run(*compile_args, *sources)
        if args.kind == "mod":
            from build_dashboard import build_dashboard
            from build_video import build
            build(classes, jar, args.android_jar.resolve(), args.sdk)
            build_dashboard(args, work, package, dex_args)
            service_classes = work / "conditioning-classes"
            service_classes.mkdir()
            client = args.sdk / "lib/hmgapi-client.jar"
            run("javac", "--release", "8", "-Xlint:-options", "-cp", os.pathsep.join(map(str, (args.android_jar.resolve(), client))),
                "-d", service_classes, src / "Conditioning.java", src / "ProcessIdentity.java",
                ROOT / "mod/service/ioniq6/cpclimate/ConditioningService.java")
            service_jar = package / "conditioning.jar"
            run(*dex_args, "--output", service_jar, client, *sorted(service_classes.rglob("*.class")))
            with zipfile.ZipFile(service_jar) as dex:
                if dex.namelist() != ["classes.dex"] or not dex.read("classes.dex").startswith(b"dex\n035\0"):
                    raise SystemExit("expected one Android 4.4 compatible conditioning DEX")
            shutil.copy2(args.sdk / "LICENSE", package / "HMG-API-LICENSE")
            shutil.copytree(ROOT / "video/licenses", package / "video-licenses")
        else:
            run(*dex_args, "--output", jar, *sorted(classes.rglob("*.class")))
        with zipfile.ZipFile(jar) as dex:
            if not dex.read("classes.dex").startswith(b"dex\n035\0"):
                raise SystemExit("expected Android 4.4 compatible dex version 035")

        args.key.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
        if not args.key.exists():
            previous_umask = os.umask(0o077)
            try:
                run("java", "-cp", engine, "hmgapi.engine.Signing", "keygen", args.key)
            finally:
                os.umask(previous_umask)
        pinned = ROOT / "signing/author.pub"
        public = Path(str(args.key) + ".pub")
        if pinned.exists() and pinned.read_bytes() != public.read_bytes():
            raise SystemExit("author key differs from signing/author.pub; use the original key for updates")
        def release(package, output, wired=False):
            output.mkdir(parents=True, exist_ok=True)
            run("java", "-cp", engine, "hmgapi.engine.Signing", "sign", package, args.key)
            run("java", "-cp", engine, "hmgapi.engine.Signing", "verify", package)
            name = metadata["id"] + "-" + metadata["version"]
            mod_zip = output / (name + ".zip")
            archive(package, mod_zip)
            usb = work / ("usb-wired" if wired else "usb")
            updates = usb / "HMGAPI/updates"
            updates.mkdir(parents=True)
            shutil.copy2(mod_zip, updates / mod_zip.name)
            for folder in metadata.get("usb", []):
                export = usb / folder
                export.mkdir(parents=True)
                (export / "README.txt").write_text("Keep this folder at the USB stick root for the mod's diagnostic exports.\n")
            if args.kind == "mod":
                shutil.copy2(ROOT / "docs/INSTALL-EV6.md", usb / "README.md")
                if wired:
                    guide = usb / "README.md"
                    instructions = guide.read_text().split("## Wired setup", 1)[1]
                    guide.write_text("# EV6 wired-only update " + metadata["version"] + "\n\n"
                                     "Requires HMG-API 1.1.0-rc.1 or later and EV6 CVEV USA 260507.\n\n"
                                     "## Wired setup" + instructions)
                for document_name in ("EV6-CONTROLS-CHECKLIST.md", "HMG-UPGRADE.md"):
                    shutil.copy2(ROOT / "docs" / document_name, usb / document_name)
            usb_zip = output / (name + ("-wired-usb.zip" if wired else "-usb.zip"))
            archive(usb, usb_zip)
            shutil.copy2(public, output / "author.pub")
            if args.kind == "check":
                shutil.copy2(jar, ROOT / "check/cp-climate-check.jar")
            sums = "".join(hashlib.sha256(p.read_bytes()).hexdigest() + "  " + p.name + "\n" for p in (mod_zip, usb_zip))
            (output / "SHA256SUMS").write_text(sums)
            print(sums, end="")
            print("USB package:", usb_zip)

        theme = args.wired_theme_lib or ROOT / "wired/lib/libcpultheme.so"
        if args.kind == "mod" and (args.wired_theme_lib or theme.is_file()):
            wired = work / "wired"
            shutil.copytree(package, wired)
            shutil.copy2(ROOT / "wired/UNIVERSAL-NOTICE.md", wired)
            libraries = {
                "b5235cb8424327256d95c6dd39de774945de4a331ce09274bed07570fa6a7585": "1.1.2",
                "821469878d2782a4a852d38ada9aae8343977e0253e1efd15c7aa4654f5753c9": "1.1.6",
            }
            library = theme.read_bytes()
            provider = libraries.get(hashlib.sha256(library).hexdigest())
            if not provider:
                raise ValueError("unexpected Universal theme library")
            (wired / "lib").mkdir(exist_ok=True)
            (wired / "lib/libcpultheme.so").write_bytes(library)
            for path, expected in {
                "recipes/cp-climate-theme-fc7.recipe": "9949352992a66e935fcd5956e66513fc684452a43c5d7be7e82df042a50e8bdf",
            }.items():
                (wired / path).parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ROOT / "wired" / path, wired / path)
                if hashlib.sha256((wired / path).read_bytes()).hexdigest() != expected:
                    raise ValueError("unexpected Universal theme component: " + path)
            manifest = json.loads((wired / "mod.json").read_text())
            manifest["hooks"]["native"]["libiap2session.so"] = ["recipes/cp-climate-theme-fc7.recipe"]
            manifest.pop("requires")
            manifest["name"] += " (wired)"
            (wired / "mod.json").write_text(json.dumps(manifest, indent=2) + "\n")
            settings = json.loads((wired / "settings.json").read_text())
            settings["settings"] = [s for s in settings["settings"] if s["key"] != "shared_carplay_theme"]
            settings["settings"].insert(2, json.loads((ROOT / "wired/theme.json").read_text()))
            if provider == "1.1.6":
                settings["settings"].insert(3, json.loads((ROOT / "wired/session.json").read_text()))
                (wired / "wired-session").write_text("Universal " + provider + "\n")
            for item in settings["settings"]:
                if item["key"] == "wired_carplay":
                    item["default"] = True
                if item["key"] == "carplay_ultra":
                    item["description"] = "Enable the Ultra layout and climate panels. For standalone USB use, also turn on the standalone theme. Restart and re-pair after changes."
            (wired / "settings.json").write_text(json.dumps(settings, indent=2) + "\n")
            (wired / "wired-only").write_text("No Wireless service dependency.\n")
            release(wired, output / "wired", True)
        elif args.kind == "mod":
            print("Skipping standalone wired package. Optional wired/lib/libcpultheme.so is absent.")
        release(package, output)


if __name__ == "__main__":
    main()
