"""Check relative file links in tracked Markdown, including links to directories."""
import re
import subprocess
from pathlib import Path
from urllib.parse import unquote, urlsplit

tracked = subprocess.check_output(['git', 'ls-files', '-z']).decode().split('\0')
targets = set(tracked)
for name in tracked:
    targets.update(parent.as_posix() for parent in Path(name).parents)
# These stay local, so other copies do not have them.
private = ('docs', 'android/docs', '.agents', 'AGENTS.md', 'DESIGN.md')
bad = 0
for name in tracked:
    if not name.endswith('.md') or not Path(name).is_file():
        continue
    fenced = False
    for number, line in enumerate(Path(name).read_text(encoding='utf8').splitlines(), 1):
        if line.lstrip().startswith(('```', '~~~')):
            fenced = not fenced
            continue
        if fenced:
            continue
        for match in re.finditer(r'\]\((?:<([^>]+)>|([^\s)]+))(?:\s+"[^"]*")?\)', re.sub(r'`[^`]*`', '', line)):
            url = urlsplit(match[1] or match[2])
            if url.scheme or url.netloc or not url.path:
                continue
            target = (Path(name).parent / unquote(url.path)).resolve()
            if any(target.is_relative_to(Path.cwd() / folder) for folder in private):
                continue
            if not target.is_relative_to(Path.cwd()) or target.relative_to(Path.cwd()).as_posix() not in targets or not target.exists():
                print(f'{name}:{number}: missing {url.path}')
                bad += 1
raise SystemExit(bool(bad))
