#!/usr/bin/env python3
"""Save reproducible checks for a completed local Preview build (Python stdlib)."""
import argparse
import hashlib
import json
import re
import shutil
import struct
import subprocess
import xml.etree.ElementTree as ET
import zipfile
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--lite", action="store_true")
parser.add_argument("--version", default="0.6.1")
parser.add_argument("--version-code", type=int, default=8)
parser.add_argument("--min-tests", type=int, default=585)
parser.add_argument("--abi", default="arm64-v8a")
parser.add_argument("--apk", type=Path, default=ROOT / "app/build/outputs/apk/preview/app-preview.apk")
parser.add_argument("--log", type=Path)
parser.add_argument("--output", type=Path)
options = parser.parse_args()
APK = options.apk.resolve()
kind = "lite" if options.lite else "standard"
OUTPUT = options.output or ROOT / f"docs/verification-{options.version}/{kind}"
LOG = options.log or ROOT / f"app/build/xingchen-{options.version}-{kind}-final.log"
VERSION_NAME = f"{options.version}-preview" + ("-lite" if options.lite else "")


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def save(name, content):
    OUTPUT.joinpath(name).write_text(content, encoding="utf-8")


def command(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True)


def main():
    log = LOG.read_text()
    success = re.search(r"BUILD SUCCESSFUL in ([^\n]+)", log)
    tasks = re.search(r"\d+ actionable tasks:[^\n]+", log)
    assert success and tasks, "Build has not finished successfully"
    OUTPUT.mkdir(exist_ok=True, parents=True)
    suites = []
    keys = ("tests", "failures", "errors", "skipped")
    for source in sorted(ROOT.glob("app/build/test-results/testDebugUnitTest/TEST-*.xml")):
        test = ET.parse(source).getroot()
        suites.append({
            "suite": test.get("name"),
            **{key: int(test.get(key, "0")) for key in keys},
            "seconds": float(test.get("time", "0")),
        })
        shutil.copyfile(source, OUTPUT / source.name)
    totals = {key: sum(suite[key] for suite in suites) for key in keys}
    assert totals["tests"] >= options.min_tests and not any(totals[k] for k in ("failures", "errors", "skipped")), totals
    for source in ROOT.glob("app/build/reports/lint-results-preview.*"):
        if source.suffix in {".html", ".xml", ".sarif", ".txt"}:
            content = source.read_text().replace("file://" + str(ROOT) + "/", "").replace(str(ROOT) + "/", "")
            save(source.name, content)
    issues = ET.parse(OUTPUT / "lint-results-preview.xml").getroot().findall("issue")
    counts = Counter(issue.get("severity") for issue in issues)
    assert not counts["Error"] and not counts["Fatal"], counts
    summary = {
        "command": "./scripts/build-local.sh " + ("-Pxingchen.lite=true " if options.lite else "") + ":app:testDebugUnitTest :app:assemblePreview :app:lintPreview",
        "variant": kind, "abis": options.abi.split(","),
        "result": success.group() + "; " + tasks.group(),
        "totals": totals, "suites": suites,
        "lint": {"errors": counts["Error"] + counts["Fatal"], "warnings": counts["Warning"], "hints": counts["Hint"]},
    }
    save("test-summary.json", json.dumps(summary, ensure_ascii=False, indent=2) + "\n")
    save("build-final.txt", log.replace(str(ROOT) + "/", "").replace("/root/workspace/.android-build", "$XINGCHEN_BUILD_ROOT"))
    signature = command("apksigner", "verify", "--verbose", "--print-certs", str(APK))
    assert "Verified using v2 scheme (APK Signature Scheme v2): true" in signature
    assert "909322de5c1e3f85546cd1ef8db4cee4cb72fc7b19612554b7a349e481f066a9" in signature
    save("apk-signature.txt", signature)
    badging = command("aapt", "dump", "badging", str(APK))
    assert f"name='app.xingchen.toolbox' versionCode='{options.version_code}' versionName='{VERSION_NAME}'" in badging
    abis = options.abi.split(",")
    native_line = next(line for line in badging.splitlines() if line.startswith("native-code:"))
    assert "sdkVersion:'33'" in badging and set(re.findall(r"'([^']+)'", native_line)) == set(abis), badging
    save("apk-badging.txt", badging)
    manifest = command("aapt", "dump", "xmltree", str(APK), "AndroidManifest.xml")
    assert 'android:extractNativeLibs(0x010104ea)=(type 0x12)0xffffffff' in manifest
    save("apk-manifest.txt", manifest)
    native = []
    with zipfile.ZipFile(APK) as archive, APK.open("rb") as raw:
        assert archive.testzip() is None
        save("apk-zip-test.txt", f"{len(archive.infolist())} ZIP entries passed CRC validation.\n")
        dex = [name for name in archive.namelist() if re.fullmatch(r"classes\d*\.dex", name)]
        assert dex == ["classes.dex"], dex
        for item in archive.infolist():
            if item.compress_type == zipfile.ZIP_STORED:
                raw.seek(item.header_offset + 26)
                name_size, extra_size = struct.unpack("<HH", raw.read(4))
                offset = item.header_offset + 30 + name_size + extra_size
                alignment = 16384 if item.filename.startswith("lib/") and item.filename.endswith(".so") else 4
                assert offset % alignment == 0, (item.filename, offset, alignment)
            if not item.filename.startswith("lib/") or not item.filename.endswith(".so"):
                continue
            with archive.open(item) as entry:
                header = entry.read(64)
                if header.startswith(b"PK\x03\x04"):
                    detail = "ZIP runtime resource container"
                else:
                    assert header[:6] == b"\x7fELF\x02\x01", item.filename
                    elf = struct.unpack("<16sHHIQQQIHHHHHH", header)
                    entry.seek(elf[5])
                    segments = [struct.unpack_from("<IIQQQQQQ", entry.read(elf[9])) for _ in range(elf[10])]
                    loads = [segment for segment in segments if segment[0] == 1]
                    assert loads and all(segment[7] >= 16384 and (segment[3] - segment[2]) % 16384 == 0 for segment in loads), item.filename
                    detail = "ELF PT_LOAD " + ", ".join(hex(segment[7]) for segment in loads)
                native.append({"name": item.filename, "type": detail, "zip_method": item.compress_type,
                               "bytes": item.file_size, "compressed_bytes": item.compress_size})
        required = {"libandroidx.graphics.path.so", "libmlkit_google_ocr_pipeline.so"}
        runtime = {"libpython.so", "libpython.zip.so", "libqjs.so", "libffmpeg.so", "libffprobe.so", "libffmpeg.zip.so"}
        expected = required if options.lite else required | runtime
        assert {item["name"] for item in native} == {f"lib/{abi}/{name}" for abi in abis for name in expected}, native
        assert sum("ELF" in item["type"] for item in native) == len(abis) * (2 if options.lite else 6)
        licenses = [name for name in archive.namelist() if name.startswith("assets/licenses/")]
        assert any(name.endswith("NOTICE.txt") for name in licenses), licenses
        assert any(name.endswith("commonmark-LICENSE.txt") for name in licenses), licenses
        save("apk-payload.txt", "\n".join(dex + licenses + [item["name"] for item in native]) + "\n")
    save("zipalign.txt",
         "SDK zipalign is x86_64 and cannot run on this aarch64 host.\n"
         "Independent ZIP check: all stored entries satisfy 4-byte alignment.\n"
         "Native entries are ZIP-deflated; extractNativeLibs=true.\n"
         "Independent program-header check: all top-level ELF LOAD segments satisfy 16 KiB alignment.\n" +
         "\n".join(item["name"] + ": " + item["type"] for item in native) + "\n")
    names = command("git", "ls-files", "-co", "--exclude-standard", "--",
                    "app/src", "app/build.gradle.kts", "app/proguard-rules.pro",
                    "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradle/wrapper").splitlines()
    inputs = sorted(set(names))
    assert inputs and all(ROOT.joinpath(name).stat().st_mtime <= APK.stat().st_mtime for name in inputs), "Build inputs changed after APK"
    save("source-sha256.json", json.dumps({name: digest(ROOT / name) for name in inputs}, indent=2) + "\n")
    save("source-consistency.txt", f"{len(inputs)} source/config/test inputs recorded; none newer than final APK.\n")
    checksum = digest(APK)
    save("apk-sha256.txt", checksum + "  " + str(APK.relative_to(ROOT)) + "\n")
    save("apk-and-tests.json", json.dumps({
        "apk_sha256": checksum, "apk_bytes": APK.stat().st_size, "native": native,
        "totals": totals, "lint": summary["lint"], "build_result": summary["result"],
        "inputs": len(inputs),
    }, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({"build": summary["result"], "tests": totals, "lint": summary["lint"],
                      "apk_bytes": APK.stat().st_size, "sha256": checksum, "inputs": len(inputs)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
