#!/usr/bin/env python3
"""Build a single ARM64 offline engine from verified numerical modules and local JNI bindings."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tempfile
import urllib.request

REVISION = "55a023969d5184af94d31608595e5ff8dc3813df"
MODULES = {
    "fbank.rs": "08809501b422f23c46082586fed0ff478f390d5dd062b6db665e4c206b9d24ff",
    "kernels.rs": "718334f5e0802f05d3b45c5a8956413c3a8b21343902fe8684775649bec0a6ab",
    "model.rs": "62108e205777a4b8e82b0451d5ba09e05a312ec142b821628ca4dfd1f4896ad0",
    "stream.rs": "5e6f7f1215d10f644675a7d5b6f50dec3f1e486a01974306a9bef1acdda1a8c2",
    "xnet.rs": "6eae15982d7b5f70544e1719149d2a0dd9dc15885ff33e496baea67b534b539c",
}
ROOT = Path(__file__).resolve().parents[1] / "wetype"
TARGET = "aarch64-linux-android"
LIB = "libpocketosc_wetype.so"


def verified_sources(build):
    supplied = os.environ.get("WETYPE_ENGINE_SRC")
    source = Path(supplied).resolve() if supplied else build / "sources" / REVISION
    if not supplied:
        source.mkdir(parents=True, exist_ok=True)
    for name, digest in MODULES.items():
        path = source / name
        if not path.exists() and not supplied:
            url = f"https://raw.githubusercontent.com/anyshu/voicekey/{REVISION}/crates/wtlocal/src/{name}"
            with urllib.request.urlopen(url, timeout=30) as reply:
                data = reply.read(128 * 1024)
            if hashlib.sha256(data).hexdigest() != digest:
                raise SystemExit(f"Unexpected upstream module: {name}")
            with tempfile.TemporaryDirectory(dir=source) as temp:
                staging = Path(temp) / name
                staging.write_bytes(data)
                staging.replace(path)
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != digest:
            raise SystemExit(f"Expected {name} from anyshu/voicekey {REVISION}")
    return source


def android_linker():
    llvm = os.environ.get("NDK_LLVM_HOME")
    if llvm:
        tools = Path(llvm)
    else:
        ndk = os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT")
        if not ndk:
            raise SystemExit("Set ANDROID_NDK_HOME or NDK_LLVM_HOME")
        host = {"Linux": "linux", "Darwin": "darwin", "Windows": "windows"}[platform.system()]
        tools = Path(ndk) / "toolchains/llvm/prebuilt" / (host + "-x86_64")
    linker = tools / "bin" / (TARGET + "28-clang" + (".cmd" if os.name == "nt" else ""))
    if not linker.is_file():
        raise SystemExit(f"Missing NDK linker: {linker}")
    return str(linker)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--test", action="store_true", help="Run the native host tests instead")
    args = parser.parse_args()
    build = ROOT / "build" / "native"
    env = dict(os.environ, WETYPE_ENGINE_SRC=str(verified_sources(build)), CARGO_TARGET_DIR=str(build / "target"))
    command = ["cargo", "test" if args.test else "build", "--release", "--locked"]
    if args.test:
        if env.get("WETYPE_TEST_MODEL") and env.get("WETYPE_TEST_PCM"):
            command += ["--", "--include-ignored"]
    else:
        env["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = android_linker()
        env["CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS"] = "-Clink-arg=-Wl,-z,max-page-size=16384"
        command += ["--target", TARGET]
    subprocess.run(command, cwd=ROOT / "native", env=env, check=True)
    if not args.test:
        destination = build / "jniLibs" / "arm64-v8a"
        destination.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(build / "target" / TARGET / "release" / LIB, destination / LIB)


if __name__ == "__main__":
    main()
