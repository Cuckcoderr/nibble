"""Compares scripts/out/all51/app/*.png with docs/design/identity/approved/*.jpg.  python all51.py [NAME PART ...]  (without -I)

Pairs:    all51/pairs/<name>.jpg  approved | app | difference. Each is 780 px wide, 2 px to a dp.
Measures: all51/measures.tsv, one line for each block and each flat color.

How a block is measured. Edges in the approved picture (letters, outlines of shapes) that lie close together form a block, such
as one line of text or one button. Its left, right, top and bottom strips are then looked up in the app's picture by their
pattern, and the distance each strip has moved is the difference of that edge. JPG noise and letter smoothing change the
strength of a match and not its place. A block whose pattern is not found is reported as such and gets no number.

The drawn phone's status bar, rounded corners, home bar, keyboard and caption are left out.
kind   block      an approved block with its four edges in both pictures, in dp
       missing    an approved block whose pattern is not in the app's picture within the search distance
       extra      a block in the app's picture whose pattern is not in the approved one
       color      a flat area of 150 square dp or more, middle color in both
flag   over 2 dp, color (a channel differs by more than 3 of 255), ink (letters 15 percent stronger or weaker), missing, extra
"""
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as nd
from scipy.signal import fftconvolve

ROOT = Path(__file__).resolve().parents[2]; OUT = ROOT/'scripts/out/all51'; APPROVED = ROOT/'docs/design/identity/approved'
D = 2                     # px for one dp
W = 390*D
FULL = {'13-profile-activity': 2466.7, '13-profile-kept': 1160, '14-finished-book': 1348, '15-one-word': 916}  # height of the drawn phone
KEYBOARD = {'05-write-a-note': 584, '09-journal-write': 584}
STATUS = 42; CORNER = 50; SIDE, UP = 14, 70   # dp. SIDE and UP are the search distance

def load(path, height, approved):
    im = Image.open(path).convert('RGB')
    if approved: im = im.crop((0, 0, 585, round(height*1.5)))
    else: im = im.resize((585, round(im.height*585/im.width)), Image.LANCZOS)   # the same sharpness as the drawing
    im = im.resize((W, round(im.height*W/585)), Image.BICUBIC)
    a = np.asarray(im).astype(np.float32); h = round(height*D)
    return a[:h] if len(a) >= h else np.vstack([a, np.repeat(a[-1:], h-len(a), 0)])

def measured(name, h):  # True where the pictures are compared
    m = Image.new('L', (W, h), 0); d = ImageDraw.Draw(m)
    d.rounded_rectangle((3, 3, W-4, h-4), CORNER*D, 255)
    d.rectangle((0, 0, W, STATUS*D), 0); d.rectangle((125*D, h-20*D, 265*D, h), 0)
    if name in KEYBOARD: d.rectangle((0, KEYBOARD[name]*D-4, W, h), 0)
    return np.asarray(m) > 0

def edges(a):
    g = nd.gaussian_filter(a, (.8, .8, 0))
    return np.sqrt(sum(nd.sobel(g, i)**2 for i in (0, 1)).max(2))/4

def blocks(e, mask):
    ink = (e > 9) & mask
    ink = nd.binary_closing(np.pad(ink, 20), np.ones((3, 8*D+1)))[20:-20, 20:-20] & mask
    lab, n = nd.label(ink, np.ones((3, 3))); out = []
    for i, s in enumerate(nd.find_objects(lab)):
        y0, y1, x0, x1 = s[0].start, s[0].stop, s[1].start, s[1].stop
        if (y1-y0) >= 4*D and (x1-x0) >= 4*D and (lab[s] == i+1).sum() > 40: out.append((x0, y0, x1, y1))
    return out

class Finder:
    """Finds a part of one picture in the other by its pattern (normalized correlation of three channels)."""
    def __init__(self, a, b): self.a, self.b = a, b; self.H = a.shape[0]
    def find(self, box, side=SIDE, up=UP, near=(0, 0)):
        x0, y0, x1, y1 = box; pad = 2
        x0, y0, x1, y1 = max(0, x0-pad), max(0, y0-pad), min(W, x1+pad), min(self.H, y1+pad)
        t = self.a[y0:y1, x0:x1]; t = t-t.mean((0, 1)); power = (t**2).sum()
        if power < 1: return None
        cx, cy = round(near[0]), round(near[1]); sx, sy = side*D, up*D
        X0, X1, Y0, Y1 = x0+cx-sx, x1+cx+sx, y0+cy-sy, y1+cy+sy
        p = ((max(0, -Y0), max(0, Y1-self.H)), (max(0, -X0), max(0, X1-W)), (0, 0))
        w = self.b[max(0, Y0):min(self.H, Y1), max(0, X0):min(W, X1)]
        if min(w.shape[:2]) < 2: return None
        w = np.pad(w, p, mode='edge'); base = w.mean((0, 1)); w = w-base
        num = 0; var = 0; n = t.shape[0]*t.shape[1]; one = np.ones(t.shape[:2], np.float32)
        for c in range(3):
            num = num+fftconvolve(w[..., c], t[::-1, ::-1, c], 'valid')
            m1 = fftconvolve(w[..., c], one, 'valid'); var = var+fftconvolve(w[..., c]**2, one, 'valid')-m1**2/n
        # The lower bound keeps empty ground from matching. A pattern at half the strength still counts in full.
        s = num/np.sqrt(power*np.maximum(var, power*.25))
        yy, xx = np.mgrid[-sy:sy+1, -sx:sx+1][:, :s.shape[0], :s.shape[1]]
        k = s-.0012*np.hypot(yy+cy, xx+cx)/D        # of two equal places the nearer one
        j = np.unravel_index(k.argmax(), k.shape); score = s[j]
        def fine(v, i):
            if 0 < i < len(v)-1:
                l, m, r = v[i-1], v[i], v[i+1]; q = l-2*m+r
                if q < 0: return .5*(l-r)/q
            return 0
        return float(score), j[1]-sx+cx+fine(s[j[0]], j[1]), j[0]-sy+cy+fine(s[:, j[1]], j[0])

def ink(a, box):
    x0, y0, x1, y1 = box; p = a[max(0, y0-3):y1+3, max(0, x0-3):x1+3].reshape(-1, 3)
    ground = np.median(p, 0); return float(np.abs(p-ground).max(1).sum())

GOOD = .72
def measure(find, box):
    """The four edges in the other picture, and how surely they were found. None when the block is not there."""
    x0, y0, x1, y1 = box; whole = find.find(box)
    if whole is None: return None
    w, h = x1-x0, y1-y0; s, dx, dy = whole; part = 26*D
    if w <= part*1.3 and h <= part*1.3: return (s, (dx, dy, dx, dy)) if s >= GOOD else (s, None)
    near = (dx, dy) if s >= GOOD else (0, 0); got = []
    strips = {'l': (x0, y0, min(x1, x0+part), y1), 'r': (max(x0, x1-part), y0, x1, y1)} if w > part*1.3 else {}
    if h > part*1.3: strips |= {'t': (x0, y0, x1, y0+part), 'b': (x0, y1-part, x1, y1)}
    f = {k: find.find(b, near=near) if s < GOOD else find.find(b, 8, 12, near) for k, b in strips.items()}
    ok = {k: v for k, v in f.items() if v and v[0] >= GOOD}
    if s < GOOD and len(ok) < len(strips): return s, None
    e = lambda k, i, other: ok[k][i] if k in ok else other
    return min([v[0] for v in ok.values()]+[s]) if s >= GOOD else min(v[0] for v in ok.values()), \
        (e('l', 1, dx), e('t', 2, dy), e('r', 1, dx), e('b', 2, dy))

def flats(a, e, mask):
    flat = nd.binary_erosion((nd.maximum_filter(e, 5) < 4) & mask, np.ones((3, 3)))
    q = (a/6).round().astype(int); key = q[..., 0]*10000+q[..., 1]*100+q[..., 2]; out = []
    lab, n = nd.label(flat)
    for i, s in enumerate(nd.find_objects(lab)):
        m = lab[s] == i+1; area = m.sum()/D/D
        if area < 150: continue
        px = a[s][m]
        if np.percentile(np.abs(px-np.median(px, 0)).max(1), 90) > 4: continue   # a picture or a fade, not one color
        out.append((s, m, area, np.median(px, 0)))
    return out

def hexa(c): return '#%02x%02x%02x' % tuple(int(round(v)) for v in c)

def compare(name):
    height = FULL.get(name, 844); a = load(APPROVED/f'{name}.jpg', height, True); b = load(OUT/'app'/f'{name}.png', height, False)
    mask = measured(name, len(a)); ea, eb = edges(a), edges(b); ab, ba = Finder(a, b), Finder(b, a); rows = []; moved = []
    r = lambda v: round(v/D, 1)
    for box in blocks(ea, mask):
        m = measure(ab, box)
        if m is None: continue
        s, d = m; x0, y0, x1, y1 = box; at = [r(v) for v in box]
        if d is None: rows.append(('missing', *at, '', '', '', '', '', '', '', '', f'{s:.2f}', '', 'missing')); continue
        moved.append((box, d)); dd = [v/D for v in d]
        there = (round(x0+d[0]), round(y0+d[1]), round(x1+d[2]), round(y1+d[3])); i0, i1 = ink(a, box), ink(b, there)
        ratio = i1/i0 if i0 > 0 else 1; flag = []
        if max(map(abs, dd)) > 2: flag.append('over 2 dp')
        if abs(ratio-1) > .15: flag.append('ink')
        rows.append(('block', *at, *[round(p+q, 1) for p, q in zip([v/D for v in box], dd)], *[f'{v:+.1f}' for v in dd], f'{s:.2f}', f'{ratio:.2f}', ', '.join(flag)))
    for box in blocks(eb, mask):
        m = measure(ba, box)
        if m and m[1] is None: rows.append(('extra', '', '', '', '', *[r(v) for v in box], '', '', '', '', f'{m[0]:.2f}', '', 'extra'))
    fb = nd.maximum_filter(eb, 5) < 6
    for s, m, area, color in flats(a, ea, mask):
        cy, cx = (s[0].start+s[0].stop)/2, (s[1].start+s[1].stop)/2; best = None
        near = sorted(moved, key=lambda q: abs((q[0][0]+q[0][2])/2-cx)+abs((q[0][1]+q[0][3])/2-cy))[:3]
        for dx, dy in [(0, 0)]+[(round((d[0]+d[2])/2), round((d[1]+d[3])/2)) for _, d in near]:
            ys, xs = np.nonzero(m); ys = ys+s[0].start+dy; xs = xs+s[1].start+dx
            k = (ys >= 0) & (ys < len(b)) & (xs >= 0) & (xs < W); ys, xs = ys[k], xs[k]; ok = fb[ys, xs]
            if ok.sum() < .5*m.sum(): continue
            c = np.median(b[ys, xs][ok], 0); diff = np.abs(c-color).max()
            if best is None or diff < best[0]: best = (diff, c)
        at = [r(v) for v in (s[1].start, s[0].start, s[1].stop, s[0].stop)]
        if best: rows.append(('color', *at, '', '', '', '', *[f'{v:+.0f}' for v in best[1]-color], '', f'{hexa(color)} {hexa(best[1])}', '', 'color' if best[0] > 3 else ''))
        else: rows.append(('color', *at, '', '', '', '', '', '', '', '', f'{hexa(color)} not flat', '', 'color'))
    diff = np.abs(a-b).max(2); diff[~mask] = 0
    show = 255-np.clip((diff-12)*2.2, 0, 255); pic = np.stack([np.full_like(show, 255), show, show], 2); pic[~mask] = (225, 225, 225)
    h = len(a); sheet = Image.new('RGB', (W*3+40, h), (120, 120, 120))
    for i, p in enumerate((a, b, pic)): sheet.paste(Image.fromarray(np.clip(p, 0, 255).astype(np.uint8)), (i*(W+20), 0))
    d = ImageDraw.Draw(sheet)
    for row in rows:                                   # flagged blocks have a frame in the difference picture
        if row[-1] and row[0] != 'color':
            box = row[1:5] if row[1] != '' else row[5:9]; off = W*2+40
            d.rectangle((box[0]*D+off-3, box[1]*D-3, box[2]*D+off+3, box[3]*D+3), outline=(20, 90, 220) if row[0] == 'block' else (0, 140, 60), width=2)
    (OUT/'pairs').mkdir(exist_ok=True); sheet.save(OUT/'pairs'/f'{name}.jpg', quality=90)
    return rows

HEAD = ['picture', 'kind', 'left', 'top', 'right', 'bottom', 'app left', 'app top', 'app right', 'app bottom', 'd left', 'd top', 'd right', 'd bottom', 'match or colors', 'ink', 'flag']
def main():
    names = sorted(p.stem for p in APPROVED.glob('*.jpg')); some = sys.argv[1:]; todo = [n for n in names if not some or any(s in n for s in some)]
    old = {}
    if some and (OUT/'measures.tsv').exists():
        for l in (OUT/'measures.tsv').read_text('utf8').splitlines()[1:]: old.setdefault(l.split('\t')[0], []).append(l)
    for n in [n for n in todo if not (OUT/'app'/f'{n}.png').exists()]: print('MISSING', n); old.pop(n, None); todo.remove(n)
    (OUT/'pairs').mkdir(exist_ok=True)
    with ProcessPoolExecutor(min(6, len(todo) or 1)) as pool:
        for n, rows in zip(todo, pool.map(compare, todo)):
            old[n] = ['\t'.join(map(str, (n, *r))) for r in rows]; c = lambda k: sum(k in r[-1] for r in rows)
            print(f"{n:28} {sum(r[0] == 'block' for r in rows):3} blocks  over 2 dp {c('over')}, ink {c('ink')}, missing {c('missing')}, extra {c('extra')}, colors {c('color')} of {sum(r[0] == 'color' for r in rows)}", flush=True)
    (OUT/'measures.tsv').write_text('\t'.join(HEAD)+'\n'+''.join(l+'\n' for n in names for l in old.get(n, [])), 'utf8')
if __name__ == '__main__': main()
