"""One round of the bug log on one phone. usage: bug_walk.py ROUND FOLDER APP.apk [BOOKS_APP.apk] (bug_log.py starts it, see scripts/tools/bug-log.sh)

It opens pages, touches controls and checks every page for small faults. Before and after each step it writes one line to
steps.jsonl and waits until the line is on the disk. A new start reads these lines and goes on after the last one, so a stop
of the emulator, the cable, the PC or this program loses one step at most. A step that stopped the phone twice is left out.
Exit codes: 0 the round is finished, 3 the owner uses the phone, 4 the phone or this program stopped, 5 asked to stop."""
import json, msvcrt, random, sys, threading
from collections import Counter, deque
import numpy
from PIL import Image
import phone
from phone import *

FINISHED, OWNER_BUSY, BROKEN, ASKED = 0, 3, 4, 5
# Every emulator starts empty, so a round sets its conditions again after each start. Only phone-side changes a setting of the owner's
# phone, with the owner's yes: it turns the screen. The old value waits in rotation-before.txt, and every stop puts it back.
ROUNDS = {
    'upright': dict(steps=900),
    'side': dict(steps=600, shell='settings put system user_rotation 1'),
    'large-text': dict(steps=500, shell='settings put system font_scale 1.3'),
    'largest-text': dict(steps=600, shell='settings put system font_scale 2.0'),
    'narrow': dict(steps=500, shell='wm density 540'),
    'no-books': dict(steps=500, books=False),
    'dark-left-hand': dict(steps=500, app=dict(left_handed=True, theme='dark', dark=True)),
    'cream': dict(steps=400, app=dict(theme='cream')),
    'forgets-screens': dict(steps=500, shell='settings put global always_finish_activities 1'),
    'side-largest-text': dict(steps=400, shell='settings put system font_scale 2.0; settings put system user_rotation 1'),
    'no-animations': dict(steps=400, shell='for s in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $s 0; done'),
    'german': dict(steps=400, language='de-DE'),
    'right-to-left': dict(steps=400, language='ar-EG'),
    'tablet': dict(steps=500, shell='wm size 1600x2560; wm density 320'),
    'phone-walk': dict(steps=900),
    'phone-side': dict(steps=350, shell='settings put system user_rotation 1'),
    'phone-side-rest': dict(shell='settings put system user_rotation 1'),
}
# The pages that phone-side did not reach. A step is the name of a control. '.+, .+' is the book and chapter over a slide. "cover 2" is the second book, "word" a held word.
READER, SHARE = ['cover 1'], ['cover 1', 'word', 'More', 'Quote picture']
NEW_NOTE = READER + ['Notes.*', 'New note']
SETTINGS = ['Profile', 'Settings']
REST = [
    ['hold cover 1'], ['hold cover 1', 'Marks and notes'], ['hold cover 1', 'More'], ['hold cover 2'],
    READER + ['.+, .+'], READER + ['word'], READER + ['word', 'More'], READER + ['word', 'Look up'],
    SHARE, SHARE + ['Next look.*'], SHARE + ['Previous look.*'], SHARE + ['Square'], SHARE + ['Story'], SHARE + ['Edit the words'],
    NEW_NOTE + ['Category.*'], NEW_NOTE + ['Category.*', r'\+ New'],
    ['Library', 'hold cover 1'], ['Library', 'hold cover 1', 'Shelf'], ['Library', 'hold cover 1', 'Marks and notes'], ['Library', 'hold cover 1', 'More'],
    ['Library', 'hold cover 4'], ['Library', 'hold cover 4', 'More'], ['Library', 'For rainy days'],
    ['Journal', 'Write.*'], ['Journal', 'Write.*', 'Journal.*'],
    SETTINGS + ['Backup'], SETTINGS + ['Credits'], SETTINGS + ['Credits', 'Bundled fonts'], SETTINGS + ['Credits', 'Bundled fonts', 'Literata OFL'],
    SETTINGS + ['Dictionaries', 'Credits & license'], ['Profile', 'Kept', 'Goals.*'], ['Profile', 'Kept', 'All .* books'], ['Profile', 'Kept'],
    ['Profile', 'Kept', 'Saved words.*'], ['Search', 'type'],
]
LAST = re.compile(r'\b(delete|remove|discard|restore|erase|stop|reset|finish|finished)\b', re.I)  # They take away things others need.
OUTSIDE = re.compile(r'\b(ask|share|send|copy|chatgpt|claude|gemini|assistant|save picture|open with)\b', re.I)  # Never on the owner's phone.
WAY_BACK = re.compile(r'^(back|close|cancel|done|resume|got it|save|clear|apply)\b', re.I)  # They lead to a page from before, so Back need not undo them.
BAR = {'Books', 'Notes', 'Journal', 'Search', 'Profile'}
ODD = [(re.compile(pattern), what) for pattern, what in (
    (r'\bnull\b|\bNaN\b|\bInfinity\b|\bundefined\b|kotlin\.|java\.|dev\.readonmob|@[0-9a-f]{6,}\b', 'computer words'),
    (r'%(\d\$)?[sdf]\b|\{\d?\}|\\[nu]', 'a gap that was not filled in'),
    (r'(?<![\d.,:/])(?<!Chapter )\b1 (?!is\b|was\b|has\b|less\b|this\b|plus\b|across\b|pass\b)[a-z]+s\b', 'one with a plural'),
    (r'(?<![\d.,:/])\b([02-9]|\d\d+) (book|word|day|minute|hour|note|mark|highlight|page|passage|entry|week|month|year|chapter|shelf|time)\b(?! (goal|streak|read))', 'more than one without a plural'),
    (r'(?<![\w-])-\d+ ?(%|[a-z]{3,})', 'a number below zero'),
    (r'\(\s*\)|\[\s*\]|^\s*[·;|]|[·|]\s*$|,\s*,|·\s*·', 'a separator with nothing beside it'),
    (r'\S  +\S', 'two spaces'),
    (r'(?<!\.)\.\.(?!\.)|\.\.\.', 'dots in place of …'),
    (r'\b(the the|a a|of of|to to|in in|is is|and and)\b', 'a word twice'),
)]
TYPED = ['harbor', 'x' * 120, "O%sBrien%s50%%%s\\'s", '12345', '.']

name, out, app = sys.argv[1], Path(sys.argv[2]), sys.argv[3]
books_app = sys.argv[4] if len(sys.argv) > 4 else app
settings = ROUNDS.get(name) or {}
chance = random.Random(name)
out.mkdir(parents=True, exist_ok=True)
stop_file = out.parent / 'stop'


class Journal:
    """The steps on the disk. A line that was cut off by a power cut is left out when it is read again."""

    def __init__(self, path):
        self.path, self.lines = path, []
        if path.is_file():
            raw = path.read_bytes()
            for line in raw.splitlines():
                try:
                    self.lines.append(json.loads(line))
                except ValueError:
                    pass
            if raw and not raw.endswith(b'\n'):
                with open(path, 'ab') as file:
                    file.write(b'\n')
        self.file = open(path, 'ab')

    def write(self, kind, **more):
        self.file.write((json.dumps(dict(t=kind, at=time.strftime('%Y-%m-%d %H:%M:%S'), **more), ensure_ascii=False) + '\n').encode())
        self.file.flush()
        os.fsync(self.file.fileno())
        global alive
        alive = time.time()


alone = open(out / 'lock', 'w')
try:
    msvcrt.locking(alone.fileno(), msvcrt.LK_NBLCK, 1)  # Windows opens it again when this program ends in any way.
except OSError:
    print('Another program already walks this round.')
    sys.exit(BROKEN)
alive = time.time()
journal = Journal(out / 'steps.jsonl')
steps, tried, pages, edges, left_on, everywhere = 0, {}, {}, {}, {}, Counter()
checked, found, lost_ways, app_lines, chunks_done = set(), set(), Counter(), set(), 0
open_step, broke = None, Counter()  # The step that ran when everything stopped, and how often each step did that.
trail, visited = deque(maxlen=8), set()


def remember(line):
    """Brings one line of the journal back into memory. The same code runs while the round goes on."""
    global steps, open_step, chunks_done
    kind = line['t']
    if kind == 'begin':
        open_step = (line['page'], line['what'])
    elif kind in ('end', 'skip'):
        open_step = None
        steps += kind == 'end'
        tried.setdefault(line['page'], set()).add(line['what'])
        if line.get('shape'):
            everywhere[line['shape']] += 1
        if line.get('to'):
            edges.setdefault(line['page'], {})[line['what']] = line['to']
    elif kind == 'page':
        pages[line['page']] = line['title']
    elif kind == 'left':
        left_on[line['page']] = line['n']
    elif kind == 'checked':
        open_step = None
        checked.add((line['page'], line['what']))
    elif kind == 'lost':
        lost_ways[line['page'], line['what']] += 1
        if lost_ways[line['page'], line['what']] > 1:
            edges.get(line['page'], {}).pop(line['what'], None)
    elif kind == 'visited':
        visited.add(line['route'])
    elif kind == 'find':
        found.add(line['id'])
    elif kind == 'app-line':
        app_lines.add(line['line'])
    elif kind == 'chunk':
        open_step, chunks_done = None, line['n']
    elif kind == 'pause':  # The owner took the phone. The step is not to blame.
        open_step = None
    elif kind == 'start' and open_step:
        broke[open_step] += 1
        open_step = None


def note(kind, **more):
    journal.write(kind, **more)
    remember(dict(t=kind, **more))


def plain(words):
    return re.sub(r'\d+', '#', words)


def shot():
    in_front()
    return adb('exec-out', 'screencap -p', timeout=60)


def find(level, what, detail='', page='', picture=None, more=()):
    """Writes down one fault. sure: wrong for every reader. likely: probably wrong. look: a person must judge it.
    The same fault counts once in a round. Its picture is saved first, so a line never names a picture that is not there."""
    key = hashlib.sha1(plain(f'{what}|{detail}').encode()).hexdigest()[:8]
    if key in found:
        return
    if sh('echo here', timeout=30) != 'here':  # A phone that is going down shows faults the app does not have.
        raise SystemExit('The phone is gone.')
    file = f'fault-{key}.png'
    try:
        (out / file).write_bytes(picture or shot())
    except (SystemExit, subprocess.TimeoutExpired):
        file = ''
    note('find', id=key, level=level, what=what, detail=detail[:400], page=pages.get(page, page), picture=file, way=list(trail), more=[m[:220] for m in more][:14])
    say(level.upper(), what, '|', detail[:150], '|', pages.get(page, page))


# ---- What the app wrote to the phone's log -------------------------------------------------------------------------------
since = sh("date '+%m-%d %H:%M:%S.%N' | cut -c1-18")
NOISE = re.compile(r'WindowOnBackDispatcher|OpenGLRenderer|HWUI|EGL|Choreographer|ziparchive|nativeloader|linker|ashmem|libprocessgroup|InputMethodManager|'
                   r'ViewRootImpl|InsetsController|FrameTracker|InteractionJank|AssistStructure|AutofillManager|Gralloc|mapper|SurfaceControl|BufferQueue|perf_hint|cutils|hiddenapi|Known variants|Unknown chunk|Cleared Reference|RemoteInputConnection|CompatChangeReporter|TransactionExecutor|Monitor::Inflate|SurfaceSyncGroup|Verification of|CPU variant|ImeBackDispatcher|VRI\[|InputEventReceiver', re.I)


def app_log(page):
    """Crashes and freezes since the last look, and each new kind of warning or error that the app itself wrote."""
    global since
    now = sh("date '+%m-%d %H:%M:%S.%N' | cut -c1-18")
    uid = re.search(r'uid:(\d+)', sh(f'pm list packages --user 0 -U {phone.P}'))
    own = sh(f"logcat -d -v brief -T '{since}' --uid={uid.group(1)} '*:W'") if uid else ''
    frozen = sh(f"logcat -d -v brief -T '{since}' -s ActivityManager:E | grep -A 5 'ANR in {phone.P}'")
    looked, since = since, now
    lines = [re.sub(r'\( *\d+\)', '', line) for line in own.splitlines() if line[1:2] == '/']
    crash = [line for line in lines if line.startswith('E/AndroidRuntime')]
    if crash:
        cause = next((l for l in crash if re.search(r'(Exception|Error)\b', l)), crash[0])[18:]
        find('sure', 'The app closed', cause, page, more=crash)
    if frozen:
        # On an emulator the PC's graphics can stand still. Then Android's own home screen froze too, or the app's drawing
        # waits for the emulator. A person still looks at it.
        too = sh(f"logcat -d -v brief -T '{looked}' -s ActivityManager:E | grep 'ANR in com.android.'")
        if not too and not phone.OWNERS:
            too = sh("su 0 sh -c 'cat /data/anr/$(ls -t /data/anr | head -1)' | grep -m 1 -A 16 RenderThread | grep -E 'qemu_pipe|graphics.allocator'")
        find(*(('look', 'The whole phone stood still') if too else ('sure', 'The app froze')), frozen.splitlines()[0] + ' ' + (re.search(r'Reason: .*', frozen) or [''])[0], page, more=frozen.splitlines())
    for line in lines if not crash else ():
        short = re.sub(r'0x[0-9a-f]+|@[0-9a-f]+|[0-9a-f]{12,}|\d+', '#', line)[:200]
        if short not in app_lines and not NOISE.search(line) and ': \tat ' not in line:
            note('app-line', line=short)
            find('likely' if line.startswith('E/') or 'Exception' in line else 'look', 'The app wrote a warning', short, page, more=[line])
    return bool(crash or frozen)


# ---- A page and what stands on it ----------------------------------------------------------------------------------------
def own_words():
    """The app's own texts as patterns. A control with other words, such as a title, belongs to the reader's data."""
    patterns = []
    for file in Path('android/app/src/main/res/values').glob('*.xml'):
        for text in ET.parse(file).getroot().iter():
            words = ''.join(text.itertext()).strip().strip('"').replace("\\'", "'").replace('\\"', '"') if text.tag in ('string', 'item') else ''
            if len(re.findall(r'[A-Za-z]', re.sub(r'%(\d\$)?[sd]', '', words))) >= 3:
                patterns.append('.{1,60}'.join(map(re.escape, re.split(r'%(?:\d\$)?[sd]', words))))
    return re.compile('|'.join(patterns))


OWN = own_words()


def bounds(node):
    return tuple(map(int, re.findall(r'-?\d+', node.get('bounds'))))


def label(node):
    words = [' '.join(w.split()) for w in (n.get('content-desc') or n.get('text') or '' for n in node.iter('node')) if w.strip()]
    return words[0][:60] if words else ''


class Page:
    def __init__(self):
        self.tree = screen()
        # The tree also names what lies behind the keyboard. A touch there would press a key.
        keyboard = re.search(r'type=ime.*?frame=\[\d+,(\d+)\].*?visible=true', sh("dumpsys window | grep 'type=ime'"))
        self.end = int(keyboard.group(1)) if keyboard and int(keyboard.group(1)) > 0 else 10 ** 6
        self.nodes = [n for n in self.tree.iter('node') if n.get('package') == phone.P and bounds(n)[1] < self.end - 8]
        self.controls, chosen, self.scrolls = [], [], None
        for node in self.nodes:
            x1, y1, x2, y2 = bounds(node)
            y2 = min(y2, self.end)
            if node.get('scrollable') == 'true' and y2 - y1 > 200 * dp and not self.scrolls:
                self.scrolls = (x1 + x2) // 2, y1, y2
            if 'true' in (node.get('selected'), node.get('checked')):
                chosen.append(plain(label(node))[:24])
            if 'true' not in (node.get('clickable'), node.get('long-clickable')) or x2 - x1 < 4 or y2 - y1 < 4 or node.get('enabled') != 'true':
                continue
            field = node.get('class', '').endswith('EditText')
            shape = 'field' if field else f'{round((x2 - x1) / dp / 12)}x{round((y2 - y1) / dp / 30)}'
            words = label(node) or node.get('bounds')
            kind = 'field' if field else plain(words)[:40] if OWN.fullmatch(words) else f'row {shape}'  # Typed words make no new page.
            self.controls.append(dict(name=words, at=((x1 + x2) // 2, (max(y1, 0) + min(y2, height, self.end)) // 2), shape=shape, kind=kind, field=field,
                                      chosen='true' in (node.get('selected'), node.get('checked')),
                                      tap=node.get('clickable') == 'true', hold=node.get('long-clickable') == 'true'))
        self.kinds = sorted({'row' if c['kind'].startswith('row ') else c['kind'] for c in self.controls})
        self.key = ' | '.join(sorted(set(chosen))) + ' || ' + ' | '.join(self.kinds)
        self.reader = {'Chapters', 'Look up', 'Library'} <= set(self.kinds) and 'Close' not in self.kinds
        if self.reader:  # The open book also reacts to touches in its text.
            self.controls += [dict(name=n, kind=n, at=(int(width * x), int(height * y)), shape='text', field=False, tap=not hold, hold=hold, chosen=True)
                              for n, x, y, hold in (('next passage', .9, .62, False), ('previous passage', .9, .35, False), ('a word', .35, .45, True))]
        rows = Counter()
        for c in self.controls:
            rows[c['kind']] += 1
            c['which'] = f'{c["kind"]} {rows[c["kind"]]}'
            c['number'] = rows[c['kind']]
        if self.key not in pages:
            heading = next((' '.join(n.get('text').split()) for n in self.nodes if 2 < len(n.get('text') or '') < 40), 'no words')
            title = f'{len(pages) + 1:03} {heading}'
            (out / (self.file(title) + '.png')).write_bytes(shot())
            note('page', page=self.key, title=title)

    @staticmethod
    def file(title):
        return re.sub(r'\W+', '-', title).strip('-')

    def words(self):
        return Counter(plain(w) for n in self.nodes for w in (n.get('text'), n.get('content-desc')) if w and w.strip())

    def looks(self):
        """Everything the reader could see change."""
        return [(n.get('text'), n.get('content-desc'), n.get('bounds'), n.get('checked'), n.get('selected'), n.get('enabled')) for n in self.nodes]

    def ways(self, c):
        return ('type',) if c['field'] else ('tap',) * c['tap'] + ('hold',) * c['hold']

    def allowed(self, c):
        return not (OWNERS and OUTSIDE.search(c['name']) and not c['kind'].startswith('row '))

    def left(self):
        """What nobody has touched yet, the harmless things first."""
        done, ready = tried.get(self.key, set()), []
        if self.scrolls and 'scroll' not in done:
            ready.append(('scroll', None))
        for c in self.controls:
            if c['number'] > 2 or not self.allowed(c) or c['kind'].startswith('row ') and sum(' row ' in what for what in done) > 7:
                continue
            for way in self.ways(c):
                what = f'{way} {c["which"]}'
                if what not in done and broke[self.key, what] < 2 and everywhere[shape_of(way, c)] < (len(TYPED) if c['field'] else 2):
                    ready.append((what, c))
        return sorted(ready, key=lambda item: bool(item[1] and LAST.search(item[1]['name'])))


def shape_of(way, c):
    return f'{way}|{"field" if c["field"] else c["name"]}|{c["shape"]}'


# ---- Checks of a page that stands still ----------------------------------------------------------------------------------
def light(rgb):
    part = numpy.asarray(rgb, float) / 255
    part = numpy.where(part <= .03928, part / 12.92, ((part + .055) / 1.055) ** 2.4)
    return part @ numpy.array([.2126, .7152, .0722])


def contrast_of(crop):
    """The contrast of words with the paper behind them. None when a picture or pattern stands behind them."""
    flat = crop.reshape(-1, 3)
    colors, counts = numpy.unique(flat // 8, axis=0, return_counts=True)
    if counts.max() < .45 * len(flat):
        return None
    paper = light(colors[counts.argmax()] * 8 + 4)
    inks = light(flat)
    ratios = (numpy.maximum(inks, paper) + .05) / (numpy.minimum(inks, paper) + .05)
    ink = ratios[ratios > 1.15]  # Short words in a wide box are only a few points of it.
    return float(numpy.percentile(ink, 92)) if len(ink) > 12 else 1.0


def static_checks(page):
    picture = shot()
    image = numpy.asarray(Image.open(io.BytesIO(picture)).convert('RGB'))
    if len(numpy.unique(image[::9, ::9].reshape(-1, 3) // 8, axis=0)) < 3:
        find('sure', 'An empty page', page.kinds and ' | '.join(page.kinds) or 'no controls', page.key, picture)
    parents = {child: node for node in page.tree.iter('node') for child in node}

    def above(node):
        while node in parents:
            node = parents[node]
            yield node

    def cut_off(node):
        """True if a list shows only a part of it, at the edge where it scrolls away."""
        own = bounds(node)
        return any(n.get('scrollable') == 'true' and any(abs(a - b) <= 3 for a, b in zip(own, bounds(n))) for n in above(node))

    controls = [n for n in page.nodes if 'true' in (n.get('clickable'), n.get('long-clickable')) and bounds(n)[2] - bounds(n)[0] > 3 and bounds(n)[3] - bounds(n)[1] > 3]
    for node in controls:
        x1, y1, x2, y2 = bounds(node)
        wide, high = (x2 - x1) / dp, (y2 - y1) / dp
        words = ' '.join(filter(None, ((n.get('content-desc') or n.get('text') or '').strip() for n in node.iter('node'))))[:70]
        if not words and wide * high < 60000 and not cut_off(node):
            find('likely', 'A control without a name for TalkBack', f'{node.get("class")} of {wide:.0f} by {high:.0f} dp at {x1 / dp:.0f}, {y1 / dp:.0f}', page.key, picture, page.kinds[:12])
        elif min(wide, high) < 44 and y2 < min(height, page.end) - 3 and y1 > 3 and x1 > 3 and x2 < width - 3 and not cut_off(node) and not node.get('class', '').endswith('EditText'):
            find('look', 'A control smaller than a finger', f'"{words}" is {wide:.0f} by {high:.0f} dp', page.key, picture)
    for number, one in enumerate(controls):
        for two in controls[number + 1:]:
            a, b = bounds(one), bounds(two)
            shared = max(0, min(a[2], b[2]) - max(a[0], b[0])) * max(0, min(a[3], b[3]) - max(a[1], b[1]))
            small = min((a[2] - a[0]) * (a[3] - a[1]), (b[2] - b[0]) * (b[3] - b[1]))
            if shared > .3 * small and one not in above(two) and two not in above(one):
                find('look', 'Two controls lie on each other', f'"{label(one)}" and "{label(two)}"', page.key, picture)
    texts = [n for n in page.nodes if (n.get('text') or '').strip() and not n.get('class', '').endswith('EditText')]
    for number, node in enumerate(texts):
        words, (x1, y1, x2, y2) = node.get('text'), bounds(node)
        wide, high = (x2 - x1) / dp, (y2 - y1) / dp
        if len(words) < 160 and not page.reader:
            for pattern, what in ODD:
                if pattern.search(words):
                    find('likely', f'Odd words: {what}', words, page.key, picture)
        # A row that scrolls to the side may show half a word at its edge. A page may show half a line at its end.
        rolls = any(n.get('scrollable') == 'true' and bounds(n)[3] - bounds(n)[1] < 200 * dp for n in above(node))
        at_end = y1 <= 3 or y2 >= min(height, page.end) - 3
        if rolls or at_end or wide <= 0 or high <= 0 or cut_off(node):
            continue
        if min(wide, high) < 5 and len(words) > 1:
            find('likely', 'Words without room', f'"{words[:60]}" has {wide:.0f} by {high:.0f} dp', page.key, picture)
            continue
        if (x1 < 4 * dp or x2 > width - 2 * dp) and wide < width / dp - 8:
            find('look', 'Words at the very edge of the screen', f'"{words[:60]}"', page.key, picture)
        for other in texts[number + 1:]:
            b = bounds(other)
            across, down = min(x2, b[2]) - max(x1, b[0]), min(y2, b[3]) - max(y1, b[1])
            if across > 6 * dp and down > .35 * min(y2 - y1, b[3] - b[1]) and other not in above(node) and node not in above(other):
                find('look', 'Words lie on other words', f'"{words[:50]}" and "{other.get("text")[:50]}"', page.key, picture)
        crop = image[max(y1, 0):y2, max(x1, 0):x2]
        if node.get('enabled') == 'true' and all(n.get('enabled') == 'true' for n in above(node)) and crop.shape[0] > 8 and crop.shape[1] > 8:
            ratio = contrast_of(crop)
            if ratio is not None and ratio < 1.15:
                find('look', 'Words that cannot be seen', f'"{words[:60]}"', page.key, picture)
            elif ratio is not None and ratio < (3 if high > 34 and '\n' not in words and len(words) < 30 else 4.4):
                find('look', 'Pale words', f'"{words[:60]}" has a contrast of {ratio:.1f} to 1', page.key, picture)


# ---- Checks that do something with the page ------------------------------------------------------------------------------
def gone_after(before, page_key, what, level='likely'):
    """Compares the page with what stood there before. Returns the page that is there now."""
    app_log(page_key)
    if ours_is_away():
        find(level, f'The page is gone after {what}', 'Another window stands there', page_key)
        fresh()
        return Page()
    now = Page()
    if now.key != before.key:
        find('look' if 'ended the app' in what else level, f'Another page after {what}', f'{before.key[:150]} became {now.key[:150]}', page_key)
    else:
        gone = list((before.words() - now.words()).elements())
        if gone:
            find(level, f'Words are gone after {what}', ' / '.join(w[:50] for w in gone[:5]), page_key)
    return now


def start_again(flags='0x10200000'):
    """Opens the app exactly as the home screen does. With any other start, Android puts a second copy of the screen on top."""
    sh(f'am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f {flags} -n {phone.ACTIVITY}')
    if name.startswith('phone-side'):  # Some home screens set the rotation back to upright.
        sh(settings['shell'])
    time.sleep(1.8)


def leave_and_return(page):
    in_front()
    mine = pid()
    sh('input keyevent 3')
    time.sleep(1.5)
    start_again()
    if pid() != mine:
        app_log(page.key)
        find('look', 'Android ended the app while it was away', page.key[:150], page.key)
    return gone_after(page, page.key, 'Home and back')


def end_and_return(page):
    """Android may end an app that is not in front. A reader who comes back expects the same page."""
    in_front()
    sh(f'input keyevent 3; sleep 2; am kill {phone.P}; sleep 1')
    start_again()
    time.sleep(1)
    return gone_after(page, page.key, 'Android ended the app in the background')


def turn_and_back(page):
    side = 'side' in name
    sh(f'settings put system user_rotation {0 if side else 1}')
    time.sleep(1.8)
    if not ours_is_away():
        (out / (page.file(pages[page.key]) + '-turned.png')).write_bytes(shot())
    if name == 'phone-side-rest':  # Turned the other way, the phone's own buttons stand at the left edge.
        sh('settings put system user_rotation 3')
        time.sleep(1.8)
        if not ours_is_away():
            (out / (page.file(pages[page.key]) + '-other-side.png')).write_bytes(shot())
    sh(f'settings put system user_rotation {1 if side else 0}')
    time.sleep(1.8)
    return gone_after(page, page.key, 'turning the phone and back')


PAGE_CHECKS = [('look', None), ('leave', leave_and_return)] + ([] if OWNERS and not name.startswith('phone-side') else [('turn', turn_and_back)]) + [('end', end_and_return)]


def check(page):
    """Runs each check once on each page of this round."""
    for what, run in PAGE_CHECKS:
        if (page.key, what) in checked or broke[page.key, 'check ' + what] > 1:
            continue
        key = page.key
        note('begin', page=key, what='check ' + what)
        if run:
            page = run(page)
        else:
            static_checks(page)
        note('checked', page=key, what=what)
        if page.key != key:
            break
    return page


def ours_is_away():
    return f' {phone.P}/' not in front()


def fresh():
    if OWNERS:  # Only what the app itself can have opened is left behind. In any other app, the owner is at work.
        there = front()
        if f' {phone.P}/' not in there and not re.search(r'launcher|documentsui|resolver|chooser|Application Error|Application Not Responding|permissioncontroller|=null|^$', there, re.I):
            raise SystemExit('Another app is in front. The test waits.')
    sh(f'am force-stop {phone.P}')
    start_again('0x10208000')
    time.sleep(.7)
    in_front()
    trail.append('the app is started')


def touch(way, c, typed='harbor'):
    in_front()
    x, y = c['at']
    sh({'tap': f'input tap {x} {y}', 'hold': f'input swipe {x} {y} {x} {y} 700', 'twice': f'input tap {x} {y} & input tap {x} {y}; wait',
        'type': f'input tap {x} {y}; sleep .6; input text "{typed}"'}[way])
    time.sleep(1.1)


def scroll(page):
    x, y1, y2 = page.scrolls
    low, high = int(y1 + (y2 - y1) * .8), int(y1 + (y2 - y1) * .25)
    sh(f'input swipe {x} {low} {x} {high} 160; sleep .5; ' * 3 + '; '.join([f'input swipe {x} {high} {x} {low} 160'] * 4))
    time.sleep(1)


def the_same(page, c):
    return next((o for o in page.controls if o['which'] == c['which'] and o['name'] == c['name']), None)


def door(before, what, c, page):
    """A touch opened a page for the first time. Back must lead to the page before it, and two quick touches must not open it twice."""
    if what.split()[0] != 'tap' or WAY_BACK.search(c['name']) or LAST.search(c['name']) or before.reader and c['shape'] == 'text' or BAR & set(before.kinds) and BAR & set(page.kinds):
        return page
    if (page.key, 'door') in checked or broke[page.key, 'check door'] > 1:
        return page
    first, seen_before = page.key, set(pages)
    note('begin', page=first, what='check door')

    def back(how):
        in_front()
        sh('input keyevent 4')
        time.sleep(1.1)
        if ours_is_away():
            find('likely', f'Back leaves the app {how}', c['name'], first)
            fresh()
        now = Page()
        app_log(first)
        return now

    now = back('after one touch')
    if now.key == first:
        now = back('after one touch and a second Back')  # The first Back only closed the keyboard.
    if now.key not in seen_before:  # A menu that closes with its page leads one page further back. That is meant to be so.
        find('look', 'Back leads to another page', f'"{c["name"]}" was touched on {before.key[:120]}. Back gave {now.key[:120]}', first)
    same = the_same(now, c)
    if same and now.key == before.key:
        touch('twice', same)
        if ours_is_away():
            fresh()
        double = Page()
        app_log(first)
        if double.key != first:
            double.key in (before.key, now.key) or find('look', 'Two quick touches lead to another page', f'"{c["name"]}" on {before.key[:120]} gave {double.key[:120]}', first)
            now = double
        else:
            now = back('after two quick touches')
            if now.key == first:
                now = back('after two quick touches')
                if now.key == before.key and not any(o['field'] for o in page.controls):
                    find('likely', 'Two quick touches open a page twice', f'"{c["name"]}"', first)
        same = the_same(now, c) if now.key == before.key else None
        if same:
            touch('tap', same)
            now = Page()
    note('checked', page=first, what='door')
    return now


def step(page, what, c):
    """One touch and everything that is checked after it. Returns the page that is there then."""
    way = what.split()[0]
    note('begin', page=page.key, what=what)
    trail.append(f'{pages[page.key]}: {way} {c["name"]}' if c else f'{pages[page.key]}: {way}')
    mine, before = pid(), set(pages)
    if way == 'scroll':
        in_front()
        scroll(page)
    else:
        touch(way, c, TYPED[everywhere[shape_of(way, c)] % len(TYPED)] if way == 'type' else '')
    closed = app_log(page.key)
    if not closed and pid() != mine:
        find('sure', 'The app closed without a message', f'{way} {c["name"] if c else ""}', page.key)
        closed = True
    away = ours_is_away()
    if away:
        try:
            fresh()
        except SystemExit:
            note('skip', page=page.key, what=what)  # If the touch itself opened that app, it must not do so again.
            raise
    now = Page()
    if not (closed or away) and way == 'tap' and not c['chosen'] and now.looks() == page.looks():
        find('look', 'A touch that changes nothing', f'"{c["name"]}"', page.key)
    note('end', page=page.key, what=what, to='' if closed or away or way == 'scroll' else now.key, shape=shape_of(way, c) if c else '')
    if not (closed or away) and c and now.key not in before:
        now = door(page, what, c, now)
    return now


# ---- The data ------------------------------------------------------------------------------------------------------------
def data_is_whole():
    """The app's database must have no broken link, and the same words must never count twice in one reading."""
    if OWNERS:
        return
    for attempt in range(2):
        try:
            folder = pull(out / 'data')
            _, tables = rows(folder / 'databases/reader.db')
            break
        except (AssertionError, sqlite3.Error, tarfile.TarError, OSError) as error:  # A copy taken in the middle of a write is not the app's fault.
            if attempt:
                find('sure', 'The saved data is damaged', str(error))
                return
            fresh()
    ranges = {}
    for row in tables.get('read_word_ranges', {}).values():
        ranges.setdefault(row['runId'], []).append((row['startWord'], row['endWordExclusive']))
    for run, parts in ranges.items():
        parts.sort()
        if any(a[1] > b[0] for a, b in zip(parts, parts[1:])) or any(a >= b for a, b in parts):
            find('sure', 'The same words count twice in one reading', f'run {run}')
    lengths = {key[0]: row['wordCount'] for key, row in tables.get('books', {}).items()}
    for table, first, last in (('notes', 'startWord', 'endWordExclusive'), ('highlights', 'startWord', 'endWordExclusive'), ('reading_runs', 'resumeWord', 'resumeWord'), ('bookmarks', 'wordOffset', 'wordOffset')):
        for row in tables.get(table, {}).values():
            if row['bookId'] in lengths and None not in (row[first], row[last]) and not 0 <= row[first] <= row[last] <= lengths[row['bookId']]:
                find('sure', 'A saved place lies outside its book', f'{table}: {row[first]} to {row[last]} of {lengths[row["bookId"]]}')


def memory_is_fine():
    text = sh(f'dumpsys meminfo {phone.P}')
    total, screens = re.search(r'TOTAL PSS:\s+(\d+)', text), re.search(r'Activities:\s+(\d+)', text)
    if total:
        note('memory', mb=int(total.group(1)) // 1024, screens=int(screens.group(1)) if screens else 0)
    if screens and int(screens.group(1)) > 2:
        find('likely', 'Old copies of the screen stay in memory', f'{screens.group(1)} copies')


def every_so_often(page):
    if steps and steps % 25 == 0:
        memory_is_fine()
        say(f'{steps} steps, {len(pages)} pages, {sum(left_on.values())} controls left, {len(found)} notes')
    if steps and steps % 75 == 0:
        data_is_whole()
        page = Page()
    return page


# ---- The rounds ----------------------------------------------------------------------------------------------------------
def way_to_work(here):
    """The touches from a page to the nearest page with something left."""
    line, known = deque([(here, [])]), {here}
    while line:
        key, path = line.popleft()
        if path and left_on.get(key):
            return path
        for what, there in edges.get(key, {}).items():
            if there not in known:
                known.add(there)
                line.append((there, path + [(what, there)]))
    return []


def asked_to_stop():
    if stop_file.exists():
        say('Asked to stop. The next start goes on here.')
        raise SystemExit(ASKED)


def walk(most):
    """Goes to every page it can find and touches everything on it once."""
    page, plan, idle = Page(), [], 0
    while steps < most:
        asked_to_stop()
        page = check(page)
        ready = page.left()
        if left_on.get(page.key) != len(ready):
            note('left', page=page.key, n=len(ready))
        if plan:
            what, there = plan.pop(0)
            c = next((c for c in page.controls if what.split(' ', 1)[-1] == c['which']), None)
            before = page
            if what == 'back':
                in_front()
                sh('input keyevent 4')
                time.sleep(1.1)
            elif c and what.split()[0] != 'type':
                touch(what.split()[0], c)
            app_log(before.key)
            if ours_is_away():
                fresh()
            page = Page()
            if page.key != there:  # The app remembers more than this map, so a way can change. After two failures it is forgotten.
                plan = []
                note('lost', page=before.key, what=what)
            continue
        if ready:
            idle = 0
            page = step(page, *ready[0])
            page = every_so_often(page)
            continue
        plan = way_to_work(page.key)
        if plan:
            continue
        if 'back' not in edges.get(page.key, {}) and lost_ways[page.key, 'back'] < 2:
            before = page
            in_front()
            sh('input keyevent 4')
            time.sleep(1.1)
            away = ours_is_away()
            if away:
                fresh()
            page = Page()
            if away:
                lost_ways[before.key, 'back'] = 2
            else:
                note('end', page=before.key, what='back', to=page.key)
            continue
        idle += 1
        fresh()
        page = Page()
        if not page.left() and not way_to_work(page.key) or idle > 6:
            break


def go(route):
    """Opens one page by the names of its controls. None if a control is not there, also after scrolling."""
    fresh()
    page = Page()
    for part in route:
        way, wanted = ('hold', part[5:]) if part.startswith('hold ') else ('tap', part)
        for attempt in range(6):
            covers = [c for c in page.controls if c['hold'] and c['kind'].startswith('row ')]
            if wanted == 'word':
                c, way = next((c for c in page.controls if c['name'] == 'a word'), None), 'hold'
            elif wanted == 'type':
                c, way = next((c for c in page.controls if c['field']), None), 'type'
            elif wanted.startswith('cover '):
                c = next(iter(covers[int(wanted[6:]) - 1:]), None)
            else:
                c = next((c for c in page.controls if re.fullmatch(wanted, c['name'].split('\n')[0])), None)
            if c or not page.scrolls:
                break
            x, y1, y2 = page.scrolls
            in_front()
            sh(f'input swipe {x} {int(y1 + (y2 - y1) * .75)} {x} {int(y1 + (y2 - y1) * .3)} 400')
            time.sleep(1)
            page = Page()
        if not c:
            say('NOT REACHED', ' > '.join(route), '| no', part, '| there is:', ' | '.join(page.kinds)[:300])
            return None
        trail.append(f'{pages[page.key]}: {way} {part}')
        touch(way, c, 'harbor')
        page = Page()
    return page


def visit(routes):
    """Opens each page and runs every check on it once."""
    for route in routes:
        if ' > '.join(route) in visited:
            continue
        for attempt in range(6):  # A check can leave the page, so the way is taken again for the next one.
            asked_to_stop()
            page = go(route)
            if page is None or all((page.key, what) in checked or broke[page.key, 'check ' + what] > 1 for what, _ in PAGE_CHECKS):
                break
            check(page)
        if page:
            note('visited', route=' > '.join(route))
        say(f'{pages[page.key] if page else "-"} <-', ' > '.join(route))


def long_walk(most):
    """Goes on for a long time without a plan, as a reader does over weeks. Random and without an order, so it finds what depends on the order."""
    page = Page()
    chance.seed(f'{name} {steps}')  # A new start does not repeat the old choices.
    while steps < most:
        asked_to_stop()
        dice = chance.random()
        choices = [(f'{way} {c["which"]}', c) for c in page.controls if page.allowed(c) for way in page.ways(c)
                   if broke[page.key, f'{way} {c["which"]}'] < 2 and (not LAST.search(c['name']) or chance.random() < .15)]
        if (page.key, 'look') not in checked:
            page = check(page)
        elif dice < .04 and not OWNERS:
            page = turn_and_back(page)
        elif dice < .08:
            page = leave_and_return(page)
        elif dice < .11:
            page = end_and_return(page)
        elif dice < .14 and page.scrolls:
            page = step(page, 'scroll', None)
        elif dice < .28 or not choices:
            note('begin', page=page.key, what='back')
            trail.append(f'{pages[page.key]}: Back')
            in_front()
            sh('input keyevent 4')
            time.sleep(.9)
            app_log(page.key)
            if ours_is_away():
                fresh()
            before, page = page, Page()
            note('end', page=before.key, what='back')
        else:
            page = step(page, *chance.choice(choices))
        page = every_so_often(page)


def fast_touches(parts):
    """Thousands of random touches without a pause, on an emulator only. Each part of 500 counts once it is done."""
    if OWNERS:
        raise SystemExit('Never on the owner\'s phone. They could land in another app.')
    while chunks_done < parts:
        asked_to_stop()
        seed = int(hashlib.sha1(f'{name} {chunks_done}'.encode()).hexdigest()[:6], 16)
        what = f'500 random touches with seed {seed}'
        if broke['random', what] < 2:
            note('begin', page='random', what=what)
            trail.append(what)
            start_again()
            text = sh(f'monkey -p {phone.P} -s {seed} --throttle 70 --pct-syskeys 0 --pct-anyevent 0 --pct-majornav 4 --pct-rotation 2 '
                      '--ignore-crashes --ignore-timeouts --ignore-security-exceptions -v 500', timeout=400)
            sh('settings put system user_rotation 0')
            app_log('random')
            if 'NOT RESPONDING' in text:
                find('sure', 'The app froze', what)
            data_is_whole()
            memory_is_fine()
            start_again()
            if not pid():
                find('sure', 'The app does not open any more', what)
        note('chunk', n=chunks_done + 1)


def turn_back():
    """Gives the owner's phone the rotation it had before phone-side."""
    before = out / 'rotation-before.txt'
    if name.startswith('phone-side') and before.is_file():
        sh(f'settings put system user_rotation {before.read_text().strip()}', timeout=30)


def set_up():
    """Brings a phone to the start of this round. On the owner's phone only the app is started."""
    global width, height, dp
    only_the_copy(app, books_app)
    wake()
    if OWNERS:
        use(package_of(app))
    if not installed(app):
        note('installing', app=Path(app).name)
        if OWNERS:  # The books in the test app stay. An update never takes the app's data away.
            must_install(app)
        else:
            must_install(app)
            if settings.get('books', True):
                load_books()
    if not OWNERS:
        sh('settings put global hide_error_dialogs 0; wm fixed-to-user-rotation enabled')  # The home screen alone would turn the phone upright.
        long = random.Random('conditions ' + name)
        extra = settings if settings else dict(app=dict(theme=long.choice(['light', 'dark', 'cream']), left_handed=long.random() < .3),
                                               shell=f'settings put system font_scale {long.choice([1.0, 1.0, 1.15, 1.3])}')
        if extra.get('app'):
            words = ''.join(f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in extra['app'].items())
            sh(f"""echo "<?xml version='1.0' encoding='utf-8'?><map>{words.replace('"', chr(92) + '"')}</map>" > /data/local/tmp/s.xml; chmod 644 /data/local/tmp/s.xml; run-as {phone.P} sh -c 'mkdir -p shared_prefs; cat /data/local/tmp/s.xml > shared_prefs/reader_settings.xml'""")
        if extra.get('language'):
            sh(f'cmd locale set-app-locales {phone.P} --locales {extra["language"]}')
        sh(extra.get('shell', 'true'))
        time.sleep(1.5)
    elif name.startswith('phone-side'):
        before = out / 'rotation-before.txt'
        if not before.is_file():
            before.write_text(str(int(sh('settings get system user_rotation'))))
        fresh()  # After an update the home screen is in front.
        sh(settings['shell'])
        time.sleep(1.5)
    width, height = size()
    if 'user_rotation 1' in settings.get('shell', ''):
        width, height = height, width
    dp = int(re.findall(r'(\d+)', sh('wm density'))[-1]) / 160


def watch():
    """Ends this program when a step hangs, so the emulator starts again and the round goes on."""
    while True:
        time.sleep(15)
        if time.time() - alive > 600:
            print('No step for ten minutes. This start ends, and the next one goes on here.', flush=True)
            os._exit(BROKEN)


def main():
    global alive
    for line in journal.lines:
        remember(line)
    if any(line['t'] == 'done' for line in journal.lines):
        return FINISHED
    note('start', serial=S, pid=os.getpid(), app=Path(app).name)
    for (key, what), times in broke.items():
        if times == 2:
            find('look', 'The phone or the program stopped twice at the same step', what, key)
    threading.Thread(target=watch, daemon=True).start()
    say(f'Round {name}. It goes on after step {steps}.' if steps or chunks_done else f'Round {name} starts.')
    set_up()
    alive = time.time()
    fresh()
    if name.startswith('random-'):
        fast_touches(10)
    elif '-long-' in name or name.startswith('long-'):
        long_walk(300)
    elif name == 'phone-side-rest':
        visit(REST)
    else:
        walk(settings['steps'])
    data_is_whole()
    note('done')
    say(f'RESULT round {name}: {steps} steps, {len(pages)} pages, {len(found)} notes')
    return FINISHED


if __name__ == '__main__':
    try:
        code = main()
    except subprocess.TimeoutExpired as error:
        say('The phone did not answer:', error.cmd[3:6])
        code = BROKEN
    except SystemExit as error:
        if isinstance(error.code, int):
            code = error.code
        else:
            say(error.code)
            code = OWNER_BUSY if 'in front' in str(error.code) and OWNERS else BROKEN
            if code == OWNER_BUSY:
                note('pause')
    except Exception as error:  # A broken answer of a dying phone. The next start goes on after the last step.
        import traceback
        traceback.print_exc()
        code = BROKEN
    try:
        turn_back()
    except (subprocess.TimeoutExpired, OSError):  # bug_log.py does it once more.
        pass
    sys.stdout.flush()
    os._exit(code)
