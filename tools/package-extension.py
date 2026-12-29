#!/usr/bin/env python3
"""Package a single signed release APK. No upload and no invented device validation claims."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZIP_STORED

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("manifest", type=Path)
parser.add_argument("apk", type=Path)
parser.add_argument("destination", type=Path)
args = parser.parse_args()
sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "37.0.0"
manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
if not 0 < args.apk.stat().st_size <= 120 * 1024 * 1024:
    raise SystemExit("Invalid APK size")
certs = subprocess.check_output([sdk / "apksigner", "verify", "--print-certs", args.apk], text=True)
signers = set(re.findall(r"certificate SHA-256 digest: ([0-9a-fA-F]{64})", certs))
if len(signers) != 1:
    raise SystemExit("Expected one APK signer")
subprocess.run([sdk / "zipalign", "-c", "-P", "16", "4", args.apk], check=True)
dump = subprocess.check_output([sdk / "aapt2", "dump", "xmltree", "--file", "AndroidManifest.xml", args.apk], text=True)
for required in [f'package="{manifest["packageName"]}"', f'"{manifest["serviceClass"]}"',
                 f'="{manifest["version"]}"', '"io.pocketosc.extension.BIND"']:
    if required not in dump:
        raise SystemExit(f"Missing expected Android manifest declaration {required}")
if re.search(r":debuggable(?:\(.*?\))?=true", dump):
    raise SystemExit("Refusing a debuggable release")

root = Path(__file__).resolve().parents[1]
args.destination.mkdir(parents=True, exist_ok=True)
filename = f'{manifest["id"]}-{manifest["version"]}.pocketoscx'
target = args.destination / filename
files = {"manifest.json": args.manifest, "extension.apk": args.apk, "licenses/NOTICE.txt": root / "NOTICE.txt",
         "licenses/Apache-2.0.txt": root / "licenses/Apache-2.0.txt"}
for notice in sorted((args.manifest.parent / "licenses").glob("*.txt")):
    files["licenses/" + notice.name] = notice
with tempfile.TemporaryDirectory(dir=args.destination) as work:
    staged = Path(work) / filename
    hashes = {}
    with ZipFile(staged, "w", compression=ZIP_STORED) as output:
        for name, path in files.items():
            digest = hashlib.sha256()
            with path.open("rb") as source, output.open(name, "w") as dest:
                while data := source.read(64 * 1024):
                    digest.update(data)
                    dest.write(data)
            hashes[name] = digest.hexdigest()
        output.writestr("checksums.json", json.dumps(hashes, sort_keys=True).encode())
    if staged.stat().st_size > 128 * 1024 * 1024:
        raise SystemExit("Package too large")
    staged.replace(target)
with target.open("rb") as source:
    checksum = hashlib.file_digest(source, "sha256").hexdigest()
target.with_suffix(".sha256").write_text(f"{checksum}  {filename}\n", encoding="ascii")
print(json.dumps({"manifest": manifest, "sizeBytes": target.stat().st_size, "sha256": checksum,
                  "signerSha256": next(iter(signers)).lower()}, ensure_ascii=False, indent=2))
