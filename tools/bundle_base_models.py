#!/usr/bin/env python3
"""Prepare verified shared RVC assets and check that an APK contains them."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "model_assets"
MANIFEST = json.loads((ROOT / "app/src/main/assets/base-models.json").read_text(encoding="utf-8"))
SOURCE = MANIFEST["source"]
MODELS = tuple((model["name"], model["size"], model["sha256"], model["parts"]) for model in MANIFEST["models"])
NOTICES = ("MicMask-base-models.txt", "Apache-2.0.txt")


def sha256(stream):
    return hashlib.file_digest(stream, "sha256").hexdigest()


def valid(path, size, digest):
    if not path.is_file() or path.stat().st_size != size:
        return False
    with path.open("rb") as stream:
        return sha256(stream) == digest


def download_model(destination, size, digest, parts):
    output = tempfile.NamedTemporaryFile(dir=destination.parent, prefix=".micmask-", delete=False)
    staged = Path(output.name)
    chunk = staged.with_suffix(".chunk")
    try:
        with output:
            for index, part_digest in enumerate(parts):
                url = f"{SOURCE}/{part_digest}?name=base__{destination.name}.p{index:02d}"
                subprocess.run(
                    ["curl", "--fail", "--silent", "--show-error", "--location",
                     "--proto", "=https", "--proto-redir", "=https", "--retry", "3",
                     "--connect-timeout", "15", "--max-time", "180",
                     "--output", str(chunk), url],
                    check=True,
                )
                with chunk.open("rb") as stream:
                    if sha256(stream) != part_digest:
                        raise ValueError(f"{destination.name} part {index + 1}: SHA-256 mismatch")
                    stream.seek(0)
                    shutil.copyfileobj(stream, output, length=1 << 20)
                print(f"Verified {destination.name} part {index + 1}/{len(parts)}", flush=True)
        if not valid(staged, size, digest):
            raise ValueError(f"{destination.name}: assembled size or SHA-256 mismatch")
        staged.replace(destination)
    finally:
        staged.unlink(missing_ok=True)
        chunk.unlink(missing_ok=True)


def prepare():
    directory = ASSETS / "models"
    directory.mkdir(parents=True, exist_ok=True)
    for name, size, digest, parts in MODELS:
        destination = directory / name
        if not valid(destination, size, digest):
            download_model(destination, size, digest, parts)
        print(f"Ready: {name} ({size} bytes)", flush=True)

    notices = ASSETS / "licenses" / "base-models"
    notices.mkdir(parents=True, exist_ok=True)
    for name in NOTICES:
        shutil.copyfile(ROOT / "notices" / name, notices / name)


def verify_apk(path):
    with ZipFile(path) as apk:
        for name, size, digest, _ in MODELS:
            entry = apk.getinfo(f"assets/models/{name}")
            with apk.open(entry) as stream:
                if entry.file_size != size or sha256(stream) != digest:
                    raise ValueError(f"{name}: APK size or SHA-256 mismatch")
            print(f"APK contains verified {name}")
        for name in NOTICES:
            expected = (ROOT / "notices" / name).read_bytes()
            if apk.read(f"assets/licenses/base-models/{name}") != expected:
                raise ValueError(f"{name}: APK notice mismatch")


def verify_installer(path):
    with ZipFile(path) as apk:
        if json.loads(apk.read("assets/base-models.json")) != MANIFEST:
            raise ValueError("APK model download manifest mismatch")
        for name, *_ in MODELS:
            if f"assets/models/{name}" in apk.namelist():
                raise ValueError(f"Small installer unexpectedly contains {name}")
    print("APK contains the verified model download manifest")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    verify = parser.add_mutually_exclusive_group()
    verify.add_argument("--verify-apk", type=Path)
    verify.add_argument("--verify-installer", type=Path)
    args = parser.parse_args()
    if args.verify_apk:
        verify_apk(args.verify_apk)
    elif args.verify_installer:
        verify_installer(args.verify_installer)
    else:
        prepare()
