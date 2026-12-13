"""Build the dashboard APK and sign it with the persistent Android update key."""
import fcntl
import os
import secrets
import shutil
import zipfile

from package import ROOT, run


def build_dashboard(args, work, package, dex_args):
    tools = args.android_build_tools
    source = ROOT / "mod/app"
    client = args.sdk / "lib/hmgapi-client.jar"
    android = args.android_jar.resolve()
    gen = work / "dashboard-gen"
    classes = work / "dashboard-classes"
    gen.mkdir()
    classes.mkdir()
    compiled_resources = work / "dashboard-res.zip"
    base = work / "dashboard-base.apk"
    dex = work / "dashboard-dex.zip"
    aligned = work / "dashboard-aligned.apk"
    run(tools / "aapt2", "compile", "--dir", source / "res", "-o", compiled_resources)
    run(tools / "aapt2", "link", "-I", android, "--manifest", source / "AndroidManifest.xml",
        "--min-sdk-version", "19", "--target-sdk-version", "19", "--version-code", args.version.rsplit("-ev6.", 1)[1],
        "--version-name", args.version, "--java", gen, "-o", base, compiled_resources)
    shared = ROOT / "mod/src/ioniq6/cpclimate"
    common_sources = ["EvData", "CarApi", "OemBinder", "ChargingReader", "ChargingData", "VehicleReading",
                      "Conditioning", "ProcessIdentity", "DashboardMediaProtocol", "DashboardMediaLink"]
    run("javac", "--release", "8", "-encoding", "UTF-8", "-Xlint:-options",
        "-cp", os.pathsep.join(map(str, (android, client))), "-d", classes,
        *sorted((source / "java").rglob("*.java")), *sorted(gen.rglob("*.java")),
        *(shared / (name + ".java") for name in common_sources))
    run(*dex_args, "--output", dex, client, *sorted(classes.rglob("*.class")))
    with zipfile.ZipFile(dex) as compiled, zipfile.ZipFile(base, "a", zipfile.ZIP_DEFLATED) as apk:
        if compiled.namelist() != ["classes.dex"] or not compiled.read("classes.dex").startswith(b"dex\n035\0"):
            raise SystemExit("expected one Android 4.4 compatible dashboard DEX")
        apk.writestr("classes.dex", compiled.read("classes.dex"))
    run(tools / "zipalign", "-f", "4", base, aligned)

    target = package / "app/EV6Dashboard.apk"
    target.parent.mkdir()
    key_dir = args.key.parent
    key_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
    password = key_dir / "dashboard-key.pass"
    key = key_dir / "dashboard-key.p12"
    # Serialize first-time key generation so parallel builds cannot replace the APK update key.
    previous_umask = os.umask(0o077)
    try:
        with (key_dir / "dashboard-key.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            if not password.exists():
                if key.exists():
                    raise SystemExit("dashboard-key.pass is required to use the existing APK signing key")
                password.write_text(secrets.token_hex(24) + "\n")
            if not key.exists():
                pending_key = key_dir / "dashboard-key.pending.p12"
                pending_key.unlink(missing_ok=True)
                run("keytool", "-genkeypair", "-storetype", "PKCS12", "-keystore", pending_key, "-alias", "dashboard",
                    "-storepass:file", password, "-keyalg", "RSA", "-keysize", "2048", "-validity", "10950",
                    "-dname", "CN=EV6 Dashboard")
                pending_key.replace(key)
            run(tools / "apksigner", "sign", "--ks", key, "--ks-key-alias", "dashboard",
                "--ks-pass", "file:" + str(password), "--min-sdk-version", "19", "--v1-signing-enabled", "true",
                "--v2-signing-enabled", "false", "--v3-signing-enabled", "false", "--out", target, aligned)
    finally:
        os.umask(previous_umask)
    run(tools / "apksigner", "verify", "--min-sdk-version", "19", target)
    run(tools / "zipalign", "-c", "4", target)
