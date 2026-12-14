"""Prepare a locally signed, source-linked Android release. Never uploads or reads a signing key."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess


def signer_digest(output):
    matches = re.findall(r"^(?:Signer #\d+|V\d+ Signer):? certificate SHA-256 digest:\s*([0-9a-f:]+)\s*$",
                         output, re.M | re.I)
    digests = {value.replace(":", "").lower() for value in matches}
    if len(digests) != 1 or any(not re.fullmatch(r"[0-9a-f]{64}", value) for value in digests):
        raise ValueError("APK signer verification failed")
    return digests.pop()


APPLICATION_ID = "io.github.aron7awol.opencapture"
# The feed file copies of a previous application ID read. Only a hand-over
# build is ever published there again.
PREVIOUS_FEED = "android.json"


def feed_plan(package_name, build, hand_over_from=None, replaces_build=None):
    """Return (feed file name, is hand-over) or raise for an APK that must not be published."""
    if hand_over_from is None:
        if replaces_build is not None:
            raise ValueError("--replaces-build is only for a hand-over build")
        if package_name != APPLICATION_ID:
            raise ValueError("Not an OpenCapture APK")
        return APPLICATION_ID + ".json", False
    if hand_over_from == APPLICATION_ID or package_name != hand_over_from:
        raise ValueError("Hand-over APK does not carry the previous application ID")
    if replaces_build is None or build <= replaces_build:
        raise ValueError("Hand-over build must be newer than the last build published under the previous ID")
    return PREVIOUS_FEED, True


def package(apk, output, sdk, hand_over_from=None, replaces_build=None):
    root = Path(__file__).resolve().parents[1]
    tools = sorted((sdk / "build-tools").iterdir(),
                   key=lambda p: tuple(map(int, p.name.split("."))) if re.fullmatch(r"\d+\.\d+\.\d+", p.name) else (0,))[-1]
    suffix = ".exe" if os.name == "nt" else ""
    aapt = tools / ("aapt" + suffix)
    signer = tools / ("apksigner.bat" if os.name == "nt" else "apksigner")
    badging = subprocess.check_output([str(aapt), "dump", "badging", str(apk)], text=True)
    match = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    if not match:
        raise ValueError("Not an OpenCapture APK")
    version, build = match[3], int(match[2])
    feed_name, hand_over = feed_plan(match[1], build, hand_over_from, replaces_build)
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version) or len(version) > 80 or not 1 <= build <= 2_100_000_000:
        raise ValueError("Invalid release version/build")
    minimum = re.search(r"^sdkVersion:'(\d+)'", badging, re.M)
    if not minimum or not 28 <= int(minimum[1]) <= 10000:
        raise ValueError("Invalid Android minimum SDK")
    signing = subprocess.check_output([str(signer), "verify", "--print-certs", str(apk)], text=True)
    certificate = signer_digest(signing)
    digest = hashlib.sha256(apk.read_bytes()).hexdigest()
    if not 0 < apk.stat().st_size <= 128 * 1024 * 1024:
        raise ValueError("APK exceeds updater bounds")
    tag = f"android-v{version}-b{build}"
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
    feed = dict(schemaVersion=1, packageName=match[1], versionName=version,
                versionCode=build, minSdk=int(minimum[1]), size=apk.stat().st_size,
                sha256=digest, downloadUrl=f"https://github.com/aron7awol/OpenCapture/releases/download/{tag}/OpenCapture-android.apk")
    output.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(apk, output / "OpenCapture-android.apk")
    (output / feed_name).write_text(json.dumps(feed, indent=2) + "\n", encoding="utf-8")
    release = dict(tag=tag, sourceCommit=commit, sourceUrl=f"https://github.com/aron7awol/OpenCapture/tree/{commit}/android",
                   signerSha256=certificate, feedFile=feed_name, **feed)
    if hand_over:
        release["handOverTo"] = APPLICATION_ID
    (output / "release.json").write_text(json.dumps(release, indent=2) + "\n", encoding="utf-8")
    for source, target in ((root.parent / "LICENSE", "LICENSE"), (root / "README.md", "BUILDING.md"),
                           (root / "THIRD_PARTY_NOTICES.md", "THIRD_PARTY_NOTICES.md")):
        shutil.copyfile(source, output / target)
    names = ["OpenCapture-android.apk", feed_name, "release.json", "LICENSE", "BUILDING.md", "THIRD_PARTY_NOTICES.md"]
    (output / "SHA256SUMS.txt").write_text("".join(f"{hashlib.sha256((output / name).read_bytes()).hexdigest()}  {name}\n" for name in names), encoding="utf-8")
    print(json.dumps(release, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, default=Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or Path.home() / "AppData/Local/Android/Sdk"))
    parser.add_argument("--hand-over-from", help="previous application ID; packages the last update published under it")
    parser.add_argument("--replaces-build", type=int, help="last build number published under the previous application ID")
    args = parser.parse_args()
    package(args.apk.resolve(), args.output.resolve(), args.sdk.resolve(), args.hand_over_from, args.replaces_build)
