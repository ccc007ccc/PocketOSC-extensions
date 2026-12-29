"""Check the independent source snapshot against the host's extension-protocol module."""
from pathlib import Path
import argparse


def sources(root):
    return {p.relative_to(root): p.read_bytes() for p in (root / "src").rglob("*") if p.is_file()}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", type=Path)
    host = sources(parser.parse_args().host / "extension-protocol")
    local = sources(Path(__file__).resolve().parents[1] / "protocol")
    if not local or not host or host != local:
        raise SystemExit("Protocol snapshot differs from host")
    print(f"PASS {len(local)} protocol sources and tests match")
