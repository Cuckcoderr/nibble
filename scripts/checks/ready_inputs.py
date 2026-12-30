"""Fingerprint local fixtures outside the committed tree for remembered checks."""
import hashlib
import subprocess
from pathlib import Path

common = subprocess.check_output(['git', 'rev-parse', '--path-format=absolute', '--git-common-dir'], text=True)
out = Path(common.strip()).parent / 'scripts/out'
digest = hashlib.sha256()
for folder in ('golden51', 'identity/round-2/covers', 'identity-build/books-state'):
    for path in sorted((out / folder).rglob('*')):
        if path.is_file():
            digest.update(path.relative_to(out).as_posix().encode())
            with path.open('rb') as stream:
                digest.update(hashlib.file_digest(stream, 'sha256').digest())
print(digest.hexdigest())
