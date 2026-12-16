"""Inspect the actual signed artifact and Gradle's JUnit XML. Run through tools/verify.sh."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile


def check(ok, reason):
    if not ok:
        raise SystemExit(reason)


def inspect():
    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    check(home, "Export ANDROID_HOME or ANDROID_SDK_ROOT")
    tools = Path(home) / "build-tools" / "35.0.0"

    def run(name, *args):
        return subprocess.check_output([str(tools / name), *args], text=True)

    apk = Path("app/build/outputs/apk/debug/app-debug.apk")
    run("apksigner", "verify", apk)
    info = run("aapt", "dump", "badging", apk)
    check("package: name='dev.waypoint.mock'" in info, "Unexpected application ID")
    entries = re.findall(r"^launchable-activity: name='([^']+)'", info, flags=re.M)
    check(entries == ["dev.waypoint.mock.MainActivity"], "Expected a single launcher")
    with zipfile.ZipFile(apk) as z:
        check(z.testzip() is None, "Failed APK CRC check")
        for abi in ("arm64-v8a", "armeabi-v7a"):
            check(z.read("lib/" + abi + "/libblackbox.so").startswith(b"\x7fELF"), "Missing native runtime")
        for path in ("assets/app.js", "assets/LICENSE.txt", "assets/THIRD_PARTY.md"):
            check(z.getinfo(path).file_size > 0, "Missing asset " + path)
        with tempfile.TemporaryDirectory() as tmp:
            guest = Path(tmp) / "test-meter.apk"
            guest.write_bytes(z.read("assets/test-meter.apk"))
            run("apksigner", "verify", guest)
            check("package: name='dev.waypoint.probe'" in run("aapt", "dump", "badging", guest),
                  "Unexpected guest identity")
    counts = dict.fromkeys(("tests", "errors", "failures", "skipped"), 0)
    for module in ("app", "sandbox"):
        reports = list(Path(module, "build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
        check(reports, "Missing tests for " + module)
        for report in reports:
            root = ET.parse(report).getroot()
            for key in counts:
                counts[key] += int(root.get(key, "0"))
    check(counts["tests"] > 0 and not (counts["errors"] or counts["failures"] or counts["skipped"]),
          "Incomplete tests " + str(counts))
    return {"apk": str(apk), "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
            "version": re.search(r"versionName='([^']+)'", info)[1], "launcher": entries[0],
            "tests": counts, "arm_device_verified": False}


if __name__ == "__main__":
    os.chdir(Path(__file__).resolve().parents[1])
    result = inspect()
    payload = json.dumps(result, indent=2) + "\n"
    Path("build").mkdir(exist_ok=True)
    Path("build/verification.json").write_text(payload, encoding="utf-8")
    print(payload, end="")
