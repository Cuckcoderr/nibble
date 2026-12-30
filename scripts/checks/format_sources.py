"""Check tracked Kotlin, Gradle Kotlin and workflow files from the repository root."""
import argparse
import subprocess
from pathlib import Path


def formatted(source):
    lines = [line.rstrip(" \t") for line in source.replace("\r\n", "\n").split("\n")]
    return "\n".join(lines).rstrip("\n") + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="normalize line endings and trailing whitespace")
    args = parser.parse_args()
    names = subprocess.check_output(["git", "ls-files", "-z", "*.kt", "*.kts", ".github/*.yml", ".github/*.yaml"])
    failed = False
    for name in names.decode().split("\0"):
        if not name:
            continue
        path = Path(name)
        source = path.read_bytes().decode("utf-8")
        clean = formatted(source)
        if source != clean:
            if args.write:
                path.write_bytes(clean.encode("utf-8"))
            else:
                print(f"{name} needs formatting. Run python scripts/checks/format_sources.py --write")
                failed = True
        for number, line in enumerate(clean.split("\n"), 1):
            if "\t" in line[:len(line) - len(line.lstrip())]:
                print(f"{name}:{number} use spaces for indentation")
                failed = True
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
