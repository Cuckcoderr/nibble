"""Compares the app pictures of a build with the approved ones, point by point. usage: pictures.py APPROVED_FOLDER RUN_FOLDER (see scripts/checks/pictures.sh)"""
import shutil, sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageChops

approved, run = Path(sys.argv[1]), Path(sys.argv[2])
changed = run / 'changed'
shutil.rmtree(changed, ignore_errors=True)
bad, names = 0, sorted(p.name for p in approved.glob('*.png'))
if len(names) != 51:
    raise SystemExit(f'{approved} holds {len(names)} pictures and not 51.')
# The app no longer has these screens.
names = [name for name in names if name not in ('10-journal-wheel-cloth.png', '10-journal-wheel-stamp.png', '11-journal-stickers.png', '26-badges.png', '26-sticker-packs.png')]
for name in names:
    old, new = Image.open(approved / name).convert('RGB'), run / 'app' / name
    if not new.exists():
        print('CHANGED', name, 'was not taken')
        bad += 1
        continue
    new = Image.open(new).convert('RGB')
    if new.size != old.size:
        print('CHANGED', name, 'has another size:', old.size, new.size)
        bad += 1
        continue
    clock = 42 * old.width // 390  # the phone's own bar with the time
    difference = ImageChops.difference(old, new)
    points = np.asarray(difference).max(axis=2)[clock:]
    if points.max(initial=0) == 0:
        continue
    bad += 1
    down, across = np.nonzero(points)
    per_dp = old.width / 390
    print(f'CHANGED {name}: {len(down)} points, up to {points.max()} of 255, from {across.min() / per_dp:.0f},{(down.min() + clock) / per_dp:.0f} to {across.max() / per_dp:.0f},{(down.max() + clock) / per_dp:.0f} dp')
    changed.mkdir(exist_ok=True)
    sheet = Image.new('RGB', (old.width * 3 + 40, old.height), 'white')
    for place, picture in enumerate((old, new, difference.point(lambda v: min(255, v * 8)))):
        sheet.paste(picture, (place * (old.width + 20), 0))
    sheet.save(changed / name)
print('RESULT pictures', len(names) - bad, 'the same, changed:', bad)
sys.exit(bool(bad))
