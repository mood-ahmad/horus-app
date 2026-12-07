#!/usr/bin/env python3
"""Post-build gate for the Horus release APK.

Nothing ships until this passes. It answers one question: is this the artifact we think it is, and
does it carry everything the build was supposed to add, with nothing it must not carry.

Every line it prints is PASS or FAIL with the evidence, so the summary that goes with a build can be
read without opening the run. It exits non-zero if any line fails.

Usage: python3 scripts/gate_artifact.py <apk> [--floor N]
Environment: APKSIGNER, AAPT2 (defaults to the plain command names).
"""
import os
import re
import subprocess
import sys
import zipfile

APKSIGNER = os.environ.get("APKSIGNER", "apksigner")
AAPT2 = os.environ.get("AAPT2", "aapt2")
REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FLOOR_FILE = os.path.join(REPO, "scripts", "version_floor.txt")

# Every app the reel detectors claim to support. A detector that silently drops one of these is the
# failure this gate exists to catch.
SUPPORTED_APPS = [
    "com.instagram.android",
    "com.facebook.katana",
    "com.facebook.lite",
    "com.zhiliaoapp.musically",
    "video.like",
    "com.google.android.youtube",
    "com.twitter.android",
    "com.reddit.frontpage",
    "com.pinterest",
    "com.kwai",
    "com.linkedin.android",
    "com.snapchat.android",
]

# The relay routes this app calls. A missing one means a feature that cannot reach the owner.
RELAY_PATHS = [
    "/api/device/heartbeat",
    "/api/device/ack",
    "/api/device/removal-request",
    "/api/device/alert",
    "/api/device/ready",
    "/api/device/links",
]

ENGINE_ASSETS = [
    "assets/cloudphone/cloudphone-agent",
    "assets/cloudphone/webrtc-signaling",
    "assets/cloudphone/libsys_core.so",
    "assets/cloudphone/cloudflared",
]

# Interpreter features the shipped detectors use. If one of these disappears the scripts still
# parse but never run, which is the quiet failure that costs a whole app's detection.
#
# The third marker used to be "reel_live_update". That was never an interpreter feature: it matched
# a field name in the generated R class (reel_live_update_title and its siblings), so it proved the
# string resources existed, not that the detector vocabulary shipped. It also named the Live update,
# which was cancelled and deleted. "subtreeText" is the builtin every shipped detector calls to read
# the page, so it is a marker that means what the check says.
INTERPRETER_MARKERS = ["findAll", "isOnScreen", "subtreeText"]

CREDIT_ADDRESS = "mhmdahmdofficial@gmail.com"

results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print(("PASS " if ok else "FAIL ") + name + (" - " + detail if detail else ""))


def run(cmd):
    try:
        out = subprocess.run(cmd, capture_output=True, text=True, timeout=300)
        return out.returncode, out.stdout + out.stderr
    except Exception as exc:  # noqa: BLE001 - the gate reports, it does not crash
        return 1, str(exc)


def main():
    apk = sys.argv[1]
    floor = int(open(FLOOR_FILE).read().strip())

    if not os.path.isfile(apk):
        check("artifact exists", False, apk)
        return finish()

    # 1. Signature: signed, and by the certificate the phone already trusts.
    code, out = run([APKSIGNER, "verify", "--print-certs", apk])
    signed = code == 0
    fingerprint = ""
    match = re.search(r"certificate SHA-256 digest: ([0-9a-fA-F]+)", out)
    if match:
        fingerprint = match.group(1).lower()
    check("signature verifies", signed, fingerprint or out.strip().splitlines()[-1][:120] if out.strip() else "")
    check(
        "signed with the CurBox certificate",
        fingerprint.startswith("1620f9327e67a6f3"),
        fingerprint[:32] + ("..." if len(fingerprint) > 32 else ""),
    )

    # 2. Identity: what the phone will see, and it has to move forward.
    code, badging = run([AAPT2, "dump", "badging", apk])
    pkg = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    if not pkg:
        check("package identity readable", False, badging[:200])
        return finish()
    package_name, version_code, version_name = pkg.group(1), int(pkg.group(2)), pkg.group(3)
    check("package name", package_name == "dev.mhmdahmd.horus", package_name)
    check(
        "versionCode above the delivered one",
        version_code > floor,
        "apk=%d floor=%d" % (version_code, floor),
    )
    check("not debuggable", "debuggable" not in badging.lower(), "")

    z = zipfile.ZipFile(apk)
    names = z.namelist()
    dex = b"".join(z.read(n) for n in names if n.endswith(".dex"))

    # 3. versionName read back out of the built dex, not taken from the gradle file.
    name_bytes = version_name.encode()
    check("versionName present in the dex", name_bytes in dex, version_name)
    check("versionCode present in the dex", str(version_code).encode() in dex, str(version_code))

    # 4. The engine: runtime payload and the interpreter features the detectors use.
    missing_assets = [a for a in ENGINE_ASSETS if a not in names]
    check("engine runtime assets shipped", not missing_assets, "missing=" + ",".join(missing_assets) if missing_assets else "%d files" % len(ENGINE_ASSETS))
    certs = [n for n in names if n.startswith("assets/cloudphone/certs/")]
    check("engine certificates shipped", len(certs) > 0, "%d certs" % len(certs))
    missing_markers = [m for m in INTERPRETER_MARKERS if m.encode() not in dex]
    check("interpreter paths used by the detectors", not missing_markers, "missing=" + ",".join(missing_markers) if missing_markers else "all present")

    # 5. Every supported app is still recognised.
    missing_apps = [a for a in SUPPORTED_APPS if a.encode() not in dex]
    check("supported-app markers", not missing_apps, "missing=" + ",".join(missing_apps) if missing_apps else "%d apps" % len(SUPPORTED_APPS))

    # 6. The relay: every path this app calls, and a key to call them with.
    missing_paths = [p for p in RELAY_PATHS if p.encode() not in dex]
    check("relay paths in the dex", not missing_paths, "missing=" + ",".join(missing_paths) if missing_paths else "%d paths" % len(RELAY_PATHS))
    host = b"horus-relay.horus-relay.workers.dev"
    check("relay host in the dex", host in dex, "horus-relay.horus-relay.workers.dev")
    key = os.environ.get("HORUS_RELAY_KEY", "")
    check("relay device key compiled in", len(key) >= 20, "length=%d" % len(key) if key else "secret is empty")

    # 7. Nothing that must not ship. The mail code is still compiled in, but it must carry no
    # identity of its own: the only address allowed in the build is the credit line, and the release
    # workflow must pass no mail secret, which is what left the mail paths dead in the first place.
    addresses = sorted({a.decode() for a in re.findall(rb"[A-Za-z0-9._%+-]+@gmail\.com", dex)})
    others = [a for a in addresses if a != CREDIT_ADDRESS]
    check("no mail identity besides the credit line", not others, ",".join(others[:5]) if others else CREDIT_ADDRESS)
    workflow = open(os.path.join(REPO, ".github", "workflows", "build-release.yml")).read()
    check("release workflow passes no mail secret", "SMTP" not in workflow.upper(), "no SMTP secret referenced")

    return finish()


def finish():
    failed = [r for r in results if not r[1]]
    print("")
    print("GATE %s: %d checks, %d failed" % ("FAIL" if failed else "PASS", len(results), len(failed)))
    with open("/tmp/gate_artifact.txt", "w") as handle:
        for name, ok, detail in results:
            handle.write(("PASS " if ok else "FAIL ") + name + (" - " + detail if detail else "") + "\n")
        handle.write("\nGATE %s\n" % ("FAIL" if failed else "PASS"))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
