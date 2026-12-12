#!/usr/bin/env python3
"""Prepare verified shared RVC assets and check that an APK contains them."""

import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "model_assets"
SOURCE = "https://cnb.build/taocrypt/MicMask/-/lfs"
MODELS = (
    (
        "hubert_dyn8.onnx",
        123262434,
        "a2e68d92b6f172c5bbffcae0c957c21e2edfd638f91bd1833ecdd6c176f65cd0",
        (
            "88b24f987d2e17bc4579af0aaf0b20b13cde697553be79b1f97bdc42bc42fe43",
            "1443234cd445970c2ee8f0dcebbf7e457133882f9272a811f220bd5e0cc59645",
            "0e6d82789b3c3de6d197a2301c2f4d0d0e3ac8fcc952efcb94347e0603f03129",
            "be1df4ffc5067e1452e748c1fe5618d1b2daecb263a968bb5ad9332f7fb9dd53",
            "171f903003a9ef7653e461e3856d9a7fff4798a10bf6b3b7c22fdfb5d8d49c75",
            "cbb90755b687e848fe8b1f22f75a89a0f9f764f1cbede2a0f153402a6ab988de",
            "a5aff004c1eed75c8dfc51e115e7fe1bfe5cf85a5f69ccb87a911d96e19a5588",
            "bfbd25149af35731c9461fbc92d8c79a9fb91f566a107e51400777b4b0f5cccc",
        ),
    ),
    (
        "rmvpe_q8.onnx",
        98579742,
        "ef3d4ffedb4da891b5535c055211d39918fd45839159191e7588c847bbb84129",
        (
            "8b65c8b06f536213eccd58108ae64ef19953b7ffb86ef0705f585fa0ac9f6424",
            "a3317e919cd36b3b7a392054e32ed900bf38aded6a5c43f307160c88f02e6305",
            "23688b6a15eed0528383d73fb75c468fc62a4f2276fb73a99c0abc14de84bb94",
            "4e69873a04075487b9eda721e23e94468eea67c150eb574d46b6a5a7840d2d4a",
            "935dc312abf98d76977d7c3293354cf4839b57fb132bd45c0a531224a4ab40d1",
            "fe43342d7bc9eadd05d3470f897079a31f8ffbe5d1178467a28d60fa6ea15ef7",
        ),
    ),
)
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


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-apk", type=Path)
    args = parser.parse_args()
    if args.verify_apk:
        verify_apk(args.verify_apk)
    else:
        prepare()
