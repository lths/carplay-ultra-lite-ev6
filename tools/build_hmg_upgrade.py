#!/usr/bin/env python3
"""Stage stable HMG-API and Wireless with an optional shared-identity EV Routing migration."""
import argparse
import hashlib
import json
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path, PurePosixPath

ROOT = Path(__file__).resolve().parents[1]
CORE = "hmgapi-1.1.0-update.zip"
WIRELESS = "wireless-carplay-aa-2.2.0.zip"
ADB = "adb-1.0.1.zip"
ROUTING = "egmp-carplay-ev-routing-v0.5.2.zip"
ROUTING_SOURCE = "egmp-carplay-ev-routing-v0.5.2-source.zip"
ASSETS = {
    CORE: "636f0ddb8353c1d1a8f4776dbaa5bb98c75a66b71f1cde8145fa808cd15c0ae7",
    WIRELESS: "382ed2f40d96a0e20fb1be7535037295169ebbe68a5af3ff69049520a359b727",
    ADB: "04198ed3955a0ada9af913a1fcbe5c3c49103e4698b6f408be6f332358423041",
    ROUTING: "5612de2758e93b64c8a5aad244eb822aba4800e040d07961f8a4d383d8e15d14",
    ROUTING_SOURCE: "fc90a1da1bf58813380584ea351733a29bb02afc15c97bc90f3962221451796a",
}


def digest(data):
    return hashlib.sha256(data).hexdigest()


def unpack(path, destination):
    with zipfile.ZipFile(path) as z:
        for name in z.namelist():
            p = PurePosixPath(name)
            if p.is_absolute() or ".." in p.parts or "\\" in name:
                raise ValueError("unsafe archive path")
        z.extractall(destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, required=True)
    parser.add_argument("--mod-package", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    args = parser.parse_args()
    for name, sha in ASSETS.items():
        if digest((args.assets / name).read_bytes()) != sha:
            raise ValueError("official release digest mismatch: " + name)
    engine = args.sdk.resolve() / "lib/hmgapi-engine.jar"
    output = ROOT / "out/upgrade"
    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="ev6-hmg-upgrade-") as tmp:
        work = Path(tmp)
        unpack(args.assets / CORE, work / "core")
        subprocess.run(["java", "-cp", str(engine), "hmgapi.engine.Signing", "verify", str(work / "core/hmgapi-1.1.0")], check=True)
        for name in (WIRELESS, ADB, ROUTING):
            folder = work / name.removesuffix(".zip")
            unpack(args.assets / name, folder)
            verify = ["java", "-cp", str(engine), "hmgapi.engine.Signing", "verify", str(folder)]
            if name == ROUTING:
                verify.append("b45fb2d9-e6e8-83a2-bce9-cd5c40d2232d")
            subprocess.run(verify, check=True)
        wireless_dir = work / WIRELESS.removesuffix(".zip")
        wireless = json.loads((wireless_dir / "mod.json").read_text())
        if not any("CVEV" in s["model"] and s["region"] == "USA" and s["firmware"] == "260507" for s in wireless["system"]):
            raise ValueError("wireless package does not support the owner's target")
        routing = json.loads((work / ROUTING.removesuffix(".zip") / "mod.json").read_text())
        if routing["version"] != "0.5.2" or routing["hooks"].get("native") or not any("CVEV" in row["model"] for row in routing["system"]):
            raise ValueError("routing package is not the shared-identity version for EV6")
        unpack(args.mod_package, work / "climate")
        subprocess.run(["java", "-cp", str(engine), "hmgapi.engine.Signing", "verify", str(work / "climate"),
                        "51951394-274a-8d4b-8396-c831913a9a44"], check=True)
        own = json.loads((work / "climate/mod.json").read_text())
        if own["version"] != json.loads((ROOT / "mod/mod.json").read_text())["version"]:
            raise ValueError("mod package version differs from source")
        recipe = (wireless_dir / "recipes/carplay-identification-fc7.recipe").read_text()
        if "branch 0x1aa04 " not in recipe or "patch 0x129c6 " not in recipe:
            raise ValueError("wireless identity recipe changed; re-review legacy compatibility")
        contents = work / "contents"
        stages = [("01-update-hmgapi", args.assets / CORE), ("02-update-wireless", args.assets / WIRELESS),
                  ("03-update-carplay", args.mod_package), ("04-optional-shared-routing", args.assets / ROUTING),
                  ("optional-adb-update", args.assets / ADB)]
        for stage, source in stages:
            folder = contents / stage / "HMGAPI/updates"
            folder.mkdir(parents=True)
            shutil.copy2(source, folder / source.name)
        routing_source = contents / "04-optional-shared-routing/source"
        routing_source.mkdir()
        shutil.copy2(args.assets / ROUTING_SOURCE, routing_source / ROUTING_SOURCE)
        logs = contents / "03-update-carplay/CarPlayUltraLite-Logs"
        logs.mkdir()
        (logs / "README.txt").write_text("Filtered EV6 climate/charging/video diagnostics export here while this folder is on the USB root.\n")
        for source, target in (("docs/HMG-UPGRADE.md", "README.md"), ("docs/HMG-UPGRADE.md", "HMG-UPGRADE.md"),
                               ("docs/INSTALL-EV6.md", "INSTALL-EV6.md"),
                               ("docs/EV6-CONTROLS-CHECKLIST.md", "EV6-CONTROLS-CHECKLIST.md"), ("LICENSE", "LICENSE"), ("NOTICE", "NOTICE")):
            shutil.copy2(ROOT / source, contents / target)
        (contents / "SOURCES.txt").write_text("Official update packages\nhttps://github.com/Open-HMG/HMG-API/releases/tag/v1.1.0\n"
                "https://github.com/Open-HMG/hmgapi-wireless-cp-aa/releases/tag/v2.2.0\n"
                "https://github.com/isaacwisdom/egmp-carplay-ev-routing/releases/tag/v0.5.2\n"
                "EV6 fork\nhttps://github.com/lths/carplay-ultra-lite-ev6\n")
        commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
        dirty = bool(subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT, text=True).strip())
        plan = {"source_base_commit": commit, "source_worktree_dirty": dirty,
                "mod_version": own["version"], "target": "CVEV USA 260507",
                "official_packages": ASSETS, "mod_sha256": digest(args.mod_package.read_bytes()),
                "mandatory_legacy_compatibility": {"wireless-carplay-aa.shared_identity": False},
                "optional_shared_identity_migration": {"egmp-carplay-ev-routing": "0.5.2", "wireless-carplay-aa.shared_identity": True,
                                                        "cp-climate.shared_carplay_theme": True},
                "shared_serializer_hook_address": "0x1aa04", "staged_install": True, "on_car_validation": "pending"}
        (contents / "UPGRADE.json").write_text(json.dumps(plan, indent=2) + "\n")
        files = sorted(p for p in contents.rglob("*") if p.is_file())
        (contents / "SHA256SUMS").write_text("".join(digest(p.read_bytes()) + "  " + p.relative_to(contents).as_posix() + "\n" for p in files))
        destination = output / ("carplay-ultra-lite-ev6-" + own["version"] + "-hmg-1.1.0-upgrade-usb.zip")
        with zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as z:
            for p in sorted(contents.rglob("*")):
                if p.is_file():
                    z.write(p, p.relative_to(contents).as_posix())
        with zipfile.ZipFile(destination) as z:
            for stage, source in stages:
                if z.read(stage + "/HMGAPI/updates/" + source.name) != source.read_bytes():
                    raise ValueError("stage changed a signed package")
        print("Verified staged HMG update:", destination)
        print("SHA256:", digest(destination.read_bytes()))


if __name__ == "__main__":
    main()
