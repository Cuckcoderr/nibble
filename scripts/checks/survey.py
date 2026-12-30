"""Goes through every page of the app, touches every control it finds and times each touch. usage: survey.py MINUTES APP-release.apk
(see scripts/tools/survey.sh). It remembers which touch leads to which page, so it can go back to a page that still has untouched controls.
A row of a long list counts as one kind of control, and two rows of each kind are touched."""
import atexit, json, pickle, sys
from collections import Counter, deque
import phone
from phone import *

minutes, app = float(sys.argv[1]), sys.argv[2]
name = Path(app).name.replace('-release.apk', '')
out = Path('scripts/out/survey') / name
state = out / 'state.bin'
more = os.environ.get('CONTINUE') == '1' and state.is_file()
if not more:
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
# These hand something to another app or to the clipboard. On the owner's phone nobody touches them. The emulators cover them.
OUTSIDE = re.compile(r'\b(ask|share|send|copy|chatgpt|claude|gemini|assistant|save picture|open with)\b', re.I)
LAST = re.compile(r'\b(delete|remove|discard|restore|erase|stop|reset|finish)\b', re.I)  # They take away things others need.
SETTLE = 1.6
TURNS = os.environ.get('TURN') == '1' and not OWNERS  # The settings of the owner's phone stay as they are.
touches, pages, edges, tried, skipped, everywhere, open_work = pickle.loads(state.read_bytes()) if more else ([], {}, {}, {}, set(), Counter(), {})
end = time.time() + minutes * 60


def own_words():
    """The app's own texts as patterns. A control with other words, such as a title, belongs to the reader's data."""
    found = []
    for file in Path('android/app/src/main/res/values').glob('*.xml'):
        for text in ET.parse(file).getroot().iter():
            words = ''.join(text.itertext()).strip().strip('"').replace("\\'", "'").replace('\\"', '"') if text.tag in ('string', 'item') else ''
            fixed = re.sub(r'%(\d\$)?[sd]', '', words)
            if len(re.findall(r'[A-Za-z]', fixed)) >= 3:
                found.append('.{1,60}'.join(map(re.escape, re.split(r'%(?:\d\$)?[sd]', words))))
    return re.compile('|'.join(found))


OWN = own_words()


def bounds(node):
    return tuple(map(int, re.findall(r'-?\d+', node.get('bounds'))))


def label(node):
    words = [' '.join(w.split()) for w in (n.get('content-desc') or n.get('text') or '' for n in node.iter('node')) if w.strip()]
    return words[0][:60] if words else ''


def plain(words):
    return re.sub(r'\d+', '#', words)


def words_on(tree):
    """Every word group that the app shows, also what stands in a text field."""
    return [plain(w) for n in tree.iter('node') if n.get('package') == phone.P for w in (n.get('text'), n.get('content-desc')) if w and w.strip()]


def turned(tree, title, picture):
    """Turns the phone on its side and back. The page must look as before. Returns True if it does not."""
    mine = pid()
    sh('settings put system user_rotation 1')
    time.sleep(2)
    (out / f'{picture}-side.png').write_bytes(adb('exec-out', 'screencap -p'))
    sh('settings put system user_rotation 0')
    time.sleep(2)
    closed = pid() != mine
    if closed:
        say('FAULT the app closed when the phone turned on', title, *('\n      ' + line[:200] for line in crashes()))
        turn_faults.append(title)
        fresh()
    now = Counter(words_on(screen()))
    gone = list((Counter(words_on(tree)) - now).elements())
    if gone and not closed:
        say(f'TURN {title}: {len(gone)} of {len(words_on(tree))} are gone after a turn:', ' / '.join(w[:40] for w in gone[:5]))
    return closed or bool(gone)


turn_faults = []


class Page:
    def __init__(self):
        tree = screen()
        dp, high = density, height
        found, chosen = [], []
        self.scrolls = None
        for node in tree.iter('node'):
            if node.get('package') != phone.P:
                continue
            x1, y1, x2, y2 = bounds(node)
            if node.get('scrollable') == 'true' and (y2 - y1) > 200 * dp and not self.scrolls:
                self.scrolls = (x1 + x2) // 2, y1, y2
            if 'true' in (node.get('selected'), node.get('checked')):
                chosen.append(plain(label(node))[:24])
            if 'true' not in (node.get('clickable'), node.get('long-clickable')) or x2 - x1 < 4 or y2 - y1 < 4:
                continue
            field = node.get('class', '').endswith('EditText')
            shape = 'field' if field else f'{round((x2 - x1) / dp / 12)}x{round((y2 - y1) / dp / 30)}'
            found.append(dict(name=label(node) or node.get('bounds'), at=((x1 + x2) // 2, (max(y1, 0) + min(y2, high)) // 2), shape=shape,
                              field=field, tap=node.get('clickable') == 'true', hold=node.get('long-clickable') == 'true'))
        self.controls = []
        for c in found:
            own = OWN.fullmatch(c['name'])
            c['kind'] = 'field' if c['field'] else plain(c['name'])[:40] if own else f'row {c["shape"]}'  # Typed words make no new page.
            self.controls.append(c)
        kinds = sorted({'row' if c['kind'].startswith('row ') else c['kind'] for c in self.controls})
        self.key = ' | '.join(sorted(set(chosen))) + ' || ' + ' | '.join(kinds)
        if self.key not in pages:
            heading = next((n.get('text') for n in tree.iter('node') if n.get('package') == phone.P and 2 < len(n.get('text') or '') < 40), 'no words')
            pages[self.key] = f'{len(pages) + 1:03} {heading}'
            picture = re.sub(r'\W+', '-', pages[self.key]).strip('-')
            in_front()
            (out / f'{picture}.png').write_bytes(adb('exec-out', 'screencap -p'))
            if TURNS and turned(tree, pages[self.key], picture):
                return self.__init__()  # What stands there now is what the next touch meets.
        self.title = pages[self.key]
        if {'Chapters', 'Look up', 'Library'} <= set(kinds) and 'Close' not in kinds:  # The open book also reacts to touches in its text.
            self.controls += [dict(name=name, kind=name, at=(int(width * x), int(height * y)), shape='text', field=False, tap=not hold, hold=hold)
                              for name, x, y, hold in (('next passage', .9, .62, False), ('previous passage', .9, .35, False), ('a word', .35, .45, True))]

    def left(self):
        """What nobody has touched yet, the harmless things first."""
        done, rows = tried.setdefault(self.key, set()), Counter()
        ready = []
        if again:
            for c in self.controls:
                rows[c['kind']] += 1
                ready += [(what, c) for way in ('tap', 'hold') if again[self.key, what := f'{way} {c["kind"]} {rows[c["kind"]]}'] > 0]
            return ready
        if self.scrolls and 'scroll' not in done:
            ready.append(('scroll', None))
        for c in self.controls:
            rows[c['kind']] += 1
            if rows[c['kind']] > 2 or c['kind'].startswith('row ') and sum(' row ' in what for what in done) > 7:
                continue
            which = f'{c["kind"]} {rows[c["kind"]]}'
            if OWNERS and OUTSIDE.search(c['name']) and not c['kind'].startswith('row '):
                skipped.add(c['name'])
                continue
            for way in ('type',) if c['field'] else ('tap',) * c['tap'] + ('hold',) * c['hold']:
                if f'{way} {which}' not in done and everywhere[way, 'field' if c['field'] else c['name'], c['shape']] < (3 if c['field'] else 2):
                    ready.append((f'{way} {which}', c))
        return sorted(ready, key=lambda item: bool(item[1] and LAST.search(item[1]['name'])))


def stands_still(ready):
    """When the picture stood still: before the first pause of 0.4 s. Later frames are often only the blinking cursor."""
    ready = sorted(ready)
    return round(next((a for a, b in zip(ready, ready[1:]) if b - a > 400), ready[-1])) if ready else None


def do(what, control, page):
    """One touch, and what the screen did after it: the first change, when it stood still, late frames and the worst frame."""
    way = what.split()[0]
    if way == 'scroll':
        x, y1, y2 = page.scrolls
        low, high = int(y1 + (y2 - y1) * .8), int(y1 + (y2 - y1) * .25)
        action = f'input swipe {x} {low} {x} {high} 160; sleep .5; ' * 3 + '; '.join([f'input swipe {x} {high} {x} {low} 160'] * 3)
    else:
        x, y = control['at']
        action = {'tap': f'input tap {x} {y}', 'hold': f'input swipe {x} {y} {x} {y} 700', 'type': f'input tap {x} {y}; sleep .7; input text harbor'}[way]
    in_front()
    before, slept = pid(), ahead()
    text = sh(f'dumpsys gfxinfo {phone.P} reset >/dev/null; cat /proc/uptime; {action}; sleep {SETTLE}; cat /proc/uptime; dumpsys gfxinfo {phone.P} framestats')
    lines = text.splitlines()
    began, over = float(lines[0].split()[0]) * 1000 - slept, next(float(l.split()[0]) * 1000 - slept for l in lines[1:] if re.fullmatch(r'[\d.]+ [\d.]+', l))
    seen = []
    for block in text.split('---PROFILEDATA---')[1::2]:
        part = [line.split(',') for line in block.strip().splitlines()]
        due, ready = part[0].index('IntendedVsync'), part[0].index('FrameCompleted')
        seen += [(int(l[due]) / 1e6, int(l[ready]) / 1e6) for l in part[1:] if len(l) >= len(part[0]) - 1 and began < int(l[ready]) / 1e6 < over]
    late = re.search(r'Janky frames: (\d+)', text)
    total = re.search(r'Total frames rendered: (\d+)', text)
    row = dict(page=page.title, way=way, control=control['name'] if control else '', what=what, frames=int(total.group(1)) if total else 0,
               late=int(late.group(1)) if late else 0, first=round(min(r for _, r in seen) - began) if seen else None,
               still=stands_still([r - began for _, r in seen]), last=round(max(r for _, r in seen) - began) if seen else None, worst=round(max(r - d for d, r in seen)) if seen else None)
    touches.append(row)
    if control:
        everywhere[way, 'field' if control['field'] else control['name'], control['shape']] += 1
    now = pid()
    if now != before:
        row['closed'] = crashes() or ['The app closed and Android wrote nothing about it.']
        say('FAULT the app closed after', page.title, '|', what)
        say(*('      ' + line[:200] for line in row['closed']), sep='\n')
    return row


def fresh():
    """Starts the app again and closes what stood over it, such as the file picker, without a touch in that window."""
    sh(f'am force-stop {phone.P}; am start -W -f 0x10008000 -n {phone.ACTIVITY}')
    time.sleep(2.5)
    in_front()


def outside():
    """True if a touch opened something that is not the app, such as the file picker. It is left at once and never touched."""
    if f' {phone.P}/' in front():
        return False
    fresh()
    return True


def way_to_work(here):
    """The touches from a page to the nearest page with something left."""
    line, known = deque([(here, [])]), {here}
    while line:
        key, path = line.popleft()
        if path and open_work.get(key):
            return path
        for what, there in edges.get(key, {}).items():
            if there not in known:
                known.add(there)
                line.append((there, path + [(what, there)]))


def save():
    (out / 'state.bin').write_bytes(pickle.dumps((touches, pages, edges, tried, skipped, everywhere, open_work)))
    (out / 'touches.json').write_text(json.dumps(dict(touches=touches, pages=pages, skipped=sorted(skipped),
        left={pages[k]: n for k, n in open_work.items() if n}), indent=1, ensure_ascii=False), encoding='utf-8')


atexit.register(save)  # A stop, for example because the owner uses the phone, keeps everything found so far.
only_the_copy(app)
wake()
if OWNERS:
    use(package_of(app))
if not installed(app):
    say(f'Installing {name}. The phone may ask about it.')
    must_install(app.replace('-release.apk', '-app.apk'))
    load_books()
    must_install(app)
    sh('rm -f /data/local/tmp/books.tgz')
    sh(f'cmd package compile -m speed -f {phone.P}')
width, height = size()
density = int(re.findall(r'(\d+)', sh('wm density'))[-1]) / 160
lost_ways, plan, fruitless = Counter(), [], 0
again = Counter()
if os.environ.get('AGAIN') == '1' and more:  # The slowest touches of the tour, twice more each. One touch alone can be unlucky.
    best = {}
    for t in touches:
        if t['way'] in ('tap', 'hold') and t['still'] and not t.get('outside') and not t.get('closed'):
            best.setdefault((t['page'], t['what']), []).append(t)
    title = {name: key for key, name in pages.items()}
    slowest = {spot for what in ('first', 'still', 'worst') for spot in sorted(best, key=lambda b: -min(t[what] for t in best[b]))[:15]}
    again.update({(title[place], what): 2 for place, what in slowest})
    open_work = Counter(key for key, _ in again)
    touches.append(dict(page='', way='again', control='', what='', frames=0, late=0, first=None, still=None, last=None, worst=None))
fresh()
page = Page()
while time.time() < end:
    ready = page.left()
    open_work[page.key] = len(ready)
    if plan:  # On the way to a page with work.
        what, there = plan.pop(0)
        control = next((c for w, c in [(f'{way} {c["kind"]} {n}', c) for way in ('tap', 'hold', 'type') for c, n in
                        zip(page.controls, [sum(o['kind'] == c['kind'] for o in page.controls[:i + 1]) for i, c in enumerate(page.controls)])] if w == what), None)
        if what == 'back':
            sh('input keyevent 4')
        elif control:
            sh(f'input tap {control["at"][0]} {control["at"][1]}' if what.startswith('tap') else f'input swipe {control["at"][0]} {control["at"][1]} {control["at"][0]} {control["at"][1]} 700')
        time.sleep(1.2)
        outside()
        before, page = page, Page()
        if page.key != there:  # The app remembers more than this map, so a way can change. After two failures it is forgotten.
            plan = []
            lost_ways[before.key, what] += 1
            if lost_ways[before.key, what] > 1:
                edges.get(before.key, {}).pop(what, None)
                edges.get(before.key, {}).update({'back': page.key if lost_ways[before.key, what] < 4 else before.key} if what == 'back' else {})
        continue
    if ready:
        fruitless = 0
        what, control = ready[0]
        tried[page.key].add(what)
        if again:
            again[page.key, what] -= 1
        row = do(what, control, page)
        if outside():
            row['outside'] = True
        before, page = page, Page()
        row['leads'] = page.title
        if what != 'scroll' and not row.get('outside') and not row.get('closed'):
            edges.setdefault(before.key, {})[what] = page.key
        open_work[before.key] = len(before.left())
        if len(touches) % 10 == 0:
            save()
            say(f'{len(touches)} touches, {len(pages)} pages, {sum(open_work.values())} controls left')
        continue
    plan = way_to_work(page.key) or []
    if plan:
        continue
    if again and not any(open_work.values()) or fruitless > 6:
        break
    if 'back' not in edges.get(page.key, {}):
        before = page
        sh('input keyevent 4')
        time.sleep(1.2)
        gone = outside()
        page = Page()
        edges.setdefault(before.key, {})['back'] = before.key if gone else page.key
        continue
    fresh()
    fruitless += 1
    page = Page()
    open_work[page.key] = len(page.left())
    plan = [] if open_work[page.key] else way_to_work(page.key) or []
    if not plan and not open_work[page.key]:
        break
save()
sh(f'am force-stop {phone.P}')
sh('settings put system user_rotation 0') if TURNS else None
closed = sum('closed' in t for t in touches) + len(turn_faults)
say(f'{len(touches)} touches, {len(pages)} pages, {sum(open_work.values())} controls left')
say('RESULT survey', name, 'faults:', closed)
sys.exit(bool(closed))
