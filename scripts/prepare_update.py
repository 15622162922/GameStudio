"""Prepare a signed GameStudio APK and its signed GitHub Release manifest offline."""

import argparse
import base64
from getpass import getpass
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory

PACKAGE = "studio.handheld.sidebar"
REPOSITORY = 1502912675
RELEASE_CERT = "6b1685e94067e99ced17d1acb23a7add2c3a98ce2057d1d210497bf75f2ae024"


def require(value, error):
    if not value:
        raise SystemExit(error)


def prepare(args):
    tools = args.build_tools
    signer = tools / "lib/apksigner.jar"
    aapt = tools / ("aapt2.exe" if os.name == "nt" else "aapt2")
    require(signer.is_file() and aapt.is_file(), "Specify a valid --build-tools directory")
    require(args.test_only or args.lineage is not None, "Provide the release signing lineage")
    require(not args.out.exists(), "Choose a new output directory")
    notes = args.notes.read_text(encoding="utf-8-sig").strip()
    require(0 < len(notes.encode("utf-16-le")) <= 8000, "Provide 1-4000 characters of release notes")
    env = os.environ.copy()
    env["GS_STORE_PASS"] = env.get("GS_STORE_PASS") or getpass("Keystore password: ")
    env["GS_KEY_PASS"] = env.get("GS_KEY_PASS") or env["GS_STORE_PASS"]

    def run(*cmd):
        return subprocess.check_output(cmd, env=env, encoding="utf-8", errors="replace")

    with TemporaryDirectory() as tmp:
        apk = Path(tmp) / "GameStudio.apk"
        # minSdk 31 supports v3 rotation. Use the same current signer on all supported APIs.
        rotation = [
            "--lineage", args.lineage, "--rotation-min-sdk-version", "28",
            "--v1-signing-enabled", "false", "--v2-signing-enabled", "false",
            "--v3-signing-enabled", "true", "--v4-signing-enabled", "false",
        ] if args.lineage else []
        run("java", "-jar", signer, "sign", *rotation, "--ks", args.keystore, "--ks-key-alias", args.alias,
            "--ks-pass", "env:GS_STORE_PASS", "--key-pass", "env:GS_KEY_PASS",
            "--out", apk, args.apk)
        verification = run("java", "-jar", signer, "verify", "--print-certs", apk)
        certs = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})", verification)
        require(len(certs) == 1, "Expected one verified APK signing certificate")
        if not args.test_only:
            require(certs[0] == RELEASE_CERT, "Unexpected release certificate")
            for level in (31, 33, 35):
                result = run("java", "-jar", signer, "verify", "--min-sdk-version", str(level),
                             "--max-sdk-version", str(level), "--print-certs", apk)
                require(f"Signer #1 certificate SHA-256 digest: {RELEASE_CERT}" in result,
                        f"Inconsistent signer at API {level}")
        badging = run(aapt, "dump", "badging", apk)

        def field(pattern):
            match = re.search(pattern, badging, re.MULTILINE)
            require(match, "Missing APK metadata: " + pattern)
            return match[1]

        package = field(r"^package: name='([^']+)'")
        version = field(r"^package: .*versionName='([^']+)'")
        code = int(field(r"^package: .*versionCode='(\d+)'"))
        sdk = int(field(r"^(?:minSdkVersion|sdkVersion):'(\d+)'"))
        abis = re.findall(r"'([^']+)'", field(r"^native-code: (.+)$"))
        require(package == PACKAGE and re.fullmatch(r"\d+\.\d+\.\d+", version), "Unexpected package or version")
        require(0 < apk.stat().st_size <= 256 * 1024 * 1024, "Unexpected APK size")
        require(args.abi in abis, "Requested ABI missing from APK")
        if not args.test_only:
            require("application-debuggable" not in badging and "application-testOnly" not in badging
                    and args.abi == "arm64-v8a", "Use a non-debug arm64 release APK")
        digest = hashlib.sha256(apk.read_bytes()).hexdigest()
        fields = {
            "format": 1, "repositoryId": REPOSITORY, "channel": "public",
            "file": apk.name, "packageName": package, "versionName": version, "versionCode": code,
            "minSdk": sdk, "abi": args.abi, "bytes": apk.stat().st_size, "sha256": digest, "notes": notes,
        }
        payload = json.dumps(fields, separators=(",", ":"), ensure_ascii=False).encode()
        path = Path(tmp) / "manifest"
        path.write_bytes(payload)
        signature = run("java", Path(__file__).with_name("SignManifest.java"),
                        args.keystore, args.alias, certs[0], path).strip()
        envelope = {"payload": base64.b64encode(payload).decode(), "signature": signature}
        encoded = json.dumps(envelope, separators=(",", ":")).encode()
        require(len(encoded) <= 65536, "Manifest too large")
        args.out.mkdir(parents=True)
        shutil.copyfile(apk, args.out / apk.name)
        (args.out / "update.json").write_bytes(encoded)
        print(f"v{version} ({code}) public {args.abi} SHA-256 {digest}")
        print(f"Certificate SHA-256 {certs[0]}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ["apk", "notes", "keystore", "out", "build-tools"]:
        parser.add_argument("--" + argument, type=Path, required=True)
    parser.add_argument("--alias", required=True)
    parser.add_argument("--lineage", type=Path, help="Android signing certificate lineage")
    parser.add_argument("--abi", choices=["arm64-v8a", "x86_64"], default="arm64-v8a")
    parser.add_argument("--test-only", action="store_true", help="Allow isolated emulator artifacts")
    prepare(parser.parse_args())
