"""Check the debug APK produced by this checkout using Android SDK 35 and Python 3."""

import argparse
import os
from pathlib import Path
import struct
import subprocess
import xml.etree.ElementTree as ET
from zipfile import ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "dev.gestureos"
MODELS = ("hand_landmarker.task", "face_landmarker.task")


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def check_manifest(xml):
    manifest = ET.fromstring(xml)
    require(manifest.get("package") == PACKAGE, "Unexpected application ID")
    require(manifest.get(ANDROID + "versionName") == "0.3.0", "Unexpected version name")
    require(manifest.get(ANDROID + "versionCode") == "15", "Unexpected version code")
    required = {"android.permission." + name for name in (
        "CAMERA", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CAMERA",
        "POST_NOTIFICATIONS", "MODIFY_AUDIO_SETTINGS",
    )}
    allowed = required | {PACKAGE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
    actual = {node.attrib[ANDROID + "name"] for node in manifest
              if node.tag.startswith("uses-permission")}
    print("APK permissions:", *sorted(actual), sep="\n  ")
    require(required <= actual, f"Missing permissions: {required - actual}")
    require(actual <= allowed, f"Unexpected permissions: {actual - allowed}")
    for service in manifest.findall("application/service"):
        require(service.get(ANDROID + "name") !=
                "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery",
                "DataTransport backend discovery is enabled")


def check_arm64(name, data):
    # zipalign checks APK offsets. ELF load segments have a separate alignment.
    require(data[:6] == b"\x7fELF\x02\x01", f"Expected little-endian ELF64 in {name}")
    offset = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    for i in range(count):
        header = struct.unpack_from("<IIQQQQQQ", data, offset + size * i)
        if header[0] == 1:  # PT_LOAD
            require(header[-1] >= 16384, f"{name} lacks 16 KiB page alignment")


def check_contents(apk):
    prepared = ROOT / "app/build/generated/modelAssets"
    with ZipFile(apk) as archive:
        for model in MODELS:
            asset = archive.getinfo("assets/" + model)
            require(asset.compress_type == ZIP_STORED, f"{model} is compressed")
            require(archive.read(asset) == (prepared / model).read_bytes(), f"{model} differs from verified input")
            print(f"Verified {model} ({asset.file_size} bytes)")
        require(archive.read("assets/LICENSE") == (ROOT / "LICENSE").read_bytes(),
                "Upstream MIT notice changed")
        for abi in ("arm64-v8a", "armeabi-v7a"):
            library = f"lib/{abi}/libmediapipe_tasks_vision_jni.so"
            require(library in archive.namelist(), f"Missing {library}")
        for name in archive.namelist():
            if name.startswith("lib/arm64-v8a/") and name.endswith(".so"):
                check_arm64(name, archive.read(name))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    apk = parser.parse_args().apk
    require(apk.is_file() and apk.stat().st_size, f"Missing or empty APK: {apk}")
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    subprocess.run([tools / "apksigner", "verify", "--verbose", "--print-certs", apk], check=True)
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    check_manifest(subprocess.check_output(["apkanalyzer", "manifest", "print", apk]))
    check_contents(apk)
    print(f"Verified {apk}")


if __name__ == "__main__":
    main()
