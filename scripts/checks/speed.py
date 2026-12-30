"""Measures one or more release builds in turns on one phone. usage: speed.py PLACE ROUNDS WHAT [OLD.apk...] NEW.apk (see scripts/speed.sh)
It only writes the numbers of this phone. score.py compares them, because the numbers of two phones must never be mixed."""
import json, os, statistics as st, sys, tempfile, time
import phone
from phone import *

if os.name == 'nt':  # Windows stays awake until this script ends. A PC that falls asleep spoils a whole run.
    import ctypes
    ctypes.windll.kernel32.SetThreadExecutionState(0x80000003)

place, rounds, what_to_do, apps = sys.argv[1], int(sys.argv[2]), sys.argv[3].split(), sys.argv[4:]
output = place
place = place.removesuffix("-retry")
groups = {}
group = "pictures"
names = [Path(app).name.replace('-release.apk', '') for app in apps]
if OWNERS:
    names = [name[:-2] for name in names]  # without -a and -b
    packages = dict(zip(names, map(package_of, apps)))
results = {name: {} for name in names}
BOOK = 'To the Lighthouse'
PICTURES = os.environ.get('PICTURES') == '1'  # Two invented books with and without large pictures, in place of the library.
if PICTURES:
    from picture_books import BOOKS, name_of, write_book
    if OWNERS:  # It empties the app's data.
        raise SystemExit('PICTURES=1 runs on a test phone only.')


def keep(name, what, value):
    groups[what] = group
    results[name].setdefault(what, []).append(value)


def frames():
    """When each frame was due and when it was ready, in ms, from Android's own list of the last 120 frames."""
    found = {}
    for block in sh(f'dumpsys gfxinfo {phone.P} framestats').split('---PROFILEDATA---')[1::2]:
        lines = [line.split(',') for line in block.strip().splitlines()]
        due, ready, flags = (lines[0].index(key) for key in ('IntendedVsync', 'FrameCompleted', 'Flags'))
        for line in lines[1:]:
            if len(line) >= len(lines[0]) - 1 and line[flags] == '0':
                found[int(line[due])] = (int(line[due]) / 1e6, int(line[ready]) / 1e6)
    return found


def work():
    """Processor time of the app so far, in ms."""
    parts = sh(f'cat /proc/$(pidof {phone.P})/stat').rsplit(')', 1)[1].split()
    return (int(parts[11]) + int(parts[12])) * 10


def memory(name, what):
    """Keeps the app's memory and writes its parts in the log, because one part can jump by itself."""
    text = sh(f'dumpsys meminfo {phone.P}')
    keep(name, what, int(re.search(r'TOTAL PSS:\s+(\d+)', text).group(1)) / 1024)
    parts = re.findall(r'^ +(Java Heap|Native Heap|Code|Stack|Graphics|Private Other|System): +(\d+)', text, re.M)
    say(f'{name}: {what}:', *(f'{part} {int(size) / 1024:.1f}' for part, size in parts))


def movement(name, what, steps):
    """Runs the steps and keeps the middle frame, the slow frames, the late frames and the app's own work for one frame."""
    sh(f'dumpsys gfxinfo {phone.P} reset')
    seen, before = {}, work()
    for step in steps:
        in_front()
        sh(step)
        seen.update(frames())
    used, text = work() - before, sh(f'dumpsys gfxinfo {phone.P}')
    times = sorted(ready - due for due, ready in seen.values())
    total = int(re.search(r'Total frames rendered: (\d+)', text).group(1))
    late = float(re.search(r'Janky frames: \d+ \(([\d.]+)%\)', text).group(1))
    if total < 30 or not times:
        raise SystemExit(f'{what}: only {total} frames. The screen did not move.')
    keep(name, f'{what}: middle frame, ms', times[len(times) // 2])
    keep(name, f'{what}: slow frame (95 of 100 are faster), ms', times[int(len(times) * .95)])
    keep(name, f'{what}: late frames, %', late)
    keep(name, f'{what}: work for one frame, ms', used / total)


def traced(steps, wait, tags='view'):
    """Runs the steps under Android's own trace. Returns the frames as (due, ready) in ms, the time of the first touch, and the trace.
    The time of a touch comes from the app's side, so the start of the test tool does not count."""
    in_front()
    sh(f'dumpsys gfxinfo {phone.P} reset; atrace --async_start -b 24000 -a {phone.P} {tags}')
    try:
        sh(f'{steps}; sleep {wait}')
        seen = sorted(frames().values())
    finally:
        text = sh('atrace --async_stop')
    touches = [int(number) / 1e6 for number in re.findall(r'deliverInputEvent src=0x[0-9a-f]*2 eventTimeNano=(\d+)', text)]
    return seen, min(touches, default=None), text


def touch(name, what, steps, wait=1.3):
    """One touch: the first change, when the page stands still, and the longest frame, which a reader sees as a jerk."""
    seen, began, _ = traced(steps, wait)
    after = [(due, ready) for due, ready in seen if began and ready > began]
    if not after:
        raise SystemExit(f'{what}: no frame after the touch, so nothing was measured.')
    ends = [ready for _, ready in after]
    # A held finger first presses the thing in, and the page can come much later, even only when the finger lifts.
    held = HOLD if f' {HOLD}' in steps else 0
    still = next((a for a, b in zip(ends, ends[1:]) if b - a > 300 and b - began > held + 150), ends[-1])  # Later frames are often only the blinking cursor.
    keep(name, f'{what}: first change, ms', ends[0] - began)
    keep(name, f'{what}: page stands still, ms', still - began)
    keep(name, f'{what}: longest frame, ms', max(ready - due for due, ready in after if ready <= still))


HOLD = 650  # How long a finger holds, in ms. A page that opens when the finger lifts cannot be there sooner.


def press(words, hold=False):
    """The command that touches a control, found once by its name."""
    at = words if isinstance(words, tuple) else spot(words)
    if not at:
        raise SystemExit(f'Not on the screen: {words}')
    return f'input swipe {at[0]} {at[1]} {at[0]} {at[1]} {HOLD}' if hold else f'input tap {at[0]} {at[1]}'


def leave(times=1):
    for _ in range(times):
        in_front()
        sh('input keyevent 4')
        time.sleep(1)


def again(name, what, steps, back=1):
    """The first time after a start is often the slowest, so it has a line of its own. The others give their middle."""
    for number in range(3):
        touch(name, f'{what}, first time' if number == 0 else what, steps)
        leave(back)


def fresh_start(wait=2.5):
    """Begins on the first page. Without the flags, the app would open the page it was left on."""
    sh(f'am force-stop {phone.P}; am start -W -f 0x10008000 -n {phone.ACTIVITY}')
    time.sleep(wait)
    in_front()


def open_book():
    tap(BOOK, 2)
    if spot('Got it'):  # Only the very first book shows how to turn the page.
        tap('Got it', 1)


def word():
    return int(width * .35), int(height * .45)


def start(times):
    text = sh(f'for i in $(seq {times}); do am force-stop {phone.P}; sleep .8; am start -W -n {phone.ACTIVITY} | grep TotalTime; done')
    return [int(number) for number in re.findall(r'TotalTime: (\d+)', text)][1:]


def as_readers_have_it():
    """Android prepares the code that the app's own list names. That is what a reader has a day after an install."""
    sh(f'cmd package compile --reset {phone.P}')
    sh(f'am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE {phone.P}/androidx.profileinstaller.ProfileInstallReceiver')
    time.sleep(1)
    sh(f'cmd package compile -m speed-profile -f {phone.P}')


def measure_start(name):
    sh(f'cmd package compile --reset {phone.P}; cmd package compile -m verify -f {phone.P}')  # Nothing is prepared on the first day.
    fresh_start(4)
    keep(name, 'start on the first day, ms', st.median(start(3)))
    as_readers_have_it()
    keep(name, 'start, ms', st.median(start(3)))


def measure_lists(name):
    fresh_start()
    fling = [f'input swipe {x} {a} {x} {b} 180; sleep .45' for a, b in [(low, high)] * 6 + [(high, low)] * 6]
    movement(name, 'scroll Reading', fling)
    tap('Library', 1.5)
    movement(name, 'scroll Library', fling)
    tap('Reading', 1.5)


def measure_book(name):
    fresh_start()
    again(name, 'open a book', press(BOOK))
    open_book()
    movement(name, 'turn passages', [f'for i in 1 2 3 4; do input tap {int(width * .9)} {int(height * .62)}; sleep .35; done'] * 8)
    # A turn without movement is one or two frames, so its share of late frames says little. This is how long a reader waits.
    for number in range(3):
        touch(name, 'turn one passage', press((int(width * .9), int(height * .62))), .8)
    memory(name, 'memory after reading, MB')
    leave()


def measure_hold(name):
    fresh_start()
    open_book()
    again(name, 'hold a word', press(word(), hold=True))
    leave()


def choose_words():
    """Holds a word and opens the rest of its menu."""
    sh(press(word(), hold=True))
    time.sleep(1)
    tap('More', 1.2)


def measure_quote(name):
    fresh_start()
    open_book()
    for number in range(3):
        choose_words()
        touch(name, f'Quote picture{"" if number else ", first time"}', press('Quote picture'))
        leave()
        if not spot('Bookmark'):  # The menu can still be open.
            leave()


def measure_panels(name):
    fresh_start()
    open_book()
    for words in ('Chapters', 'Notes', 'Look up'):
        again(name, words, press(words))
    leave()


def measure_tabs(name):
    fresh_start()
    home = press('Books')
    for words in ('Notes', 'Journal', 'Search', 'Profile'):
        steps = press(words)
        for number in range(3):
            touch(name, f'{words} tab, first time' if number == 0 else f'{words} tab', steps)
            sh(home)
            time.sleep(1.2)


def measure_journal(name):
    fresh_start()
    tap('Journal', 1.5)
    for number in range(3):
        fresh = '' if number else ', first time'
        if spot('Write your first entry'):  # A new journal shows its cover first.
            tap('Write your first entry', 2)
            for _ in range(2):  # An older build opens the writing page at once.
                if spot('Done'):
                    tap('Done', 2)
            leave()  # The keyboard first, then the page.
            time.sleep(1)
            if not spot('Write'):
                leave()
                time.sleep(1.5)
        steps = press('Write')
        touch(name, f'write in Journal{fresh}', steps, 1.6)
        sh('input text harbor')
        time.sleep(1.5)
        touch(name, f'save in Journal{fresh}', press('Save'))
        if not spot('Write'):
            tap('Journal', 1.5)


def reading_settings_label():
    return 'Reading settings' if spot('Reading settings') else 'Aa'


def measure_settings(name):
    fresh_start()
    tap('Profile', 1.5)
    again(name, 'Settings', press('Settings'))
    tap('Settings', 1.5)
    again(name, 'Aa in Settings', press(reading_settings_label()))


def swipe(from_x, from_y, to_x, to_y, ms=200):
    return f'input swipe {int(width * from_x)} {int(height * from_y)} {int(width * to_x)} {int(height * to_y)} {ms}'


missed = []  # What the newest build could not do, or any build in a group that every build has. It ends the run with a fault.


def attempt(name, what, steps, may_be_missing):
    """If the steps fail, it takes back their numbers, so no half action is ever compared, and the run goes on."""
    had = {key: len(values) for key, values in results[name].items()}
    try:
        steps()
    except SystemExit as missing:
        in_front()  # On the owner's phone, another app in front ends the whole run here. Nothing of it is read or touched.
        say(f'{name} did not do "{what}": {str(missing)[:160]}')
        say('  On the screen:', *[words for node in screen().iter('node') if node.get('package') == phone.P and (words := (node.get('content-desc') or node.get('text') or '')[:30])][:14], sep=' / ')
        for key in list(results[name]):
            del results[name][key][had.get(key, 0):]
            if not results[name][key]:
                del results[name][key]
        if not may_be_missing or name == names[-1]:
            missed.append(f'{name}: {what}')
        fresh_start()


def part(name, what, steps):
    """One action that an older build may not have. Then it has no numbers, and score.py calls the action new."""
    fresh_start()
    attempt(name, what, steps, True)


def measure_moves(name):
    """The book that opens, closes and turns up, and the swipes between pages."""
    def close(what, steps):
        for number in range(3):
            tap(BOOK, 2.2)
            if not spot('Chapters'):
                raise SystemExit('The book did not open.')
            touch(name, what + (', first time' if number == 0 else ''), steps, 1.7)
            if spot('Chapters'):
                raise SystemExit('The book is still open.')

    def tabs():
        aside, back = swipe(.88, .48, .14, .48, 180), swipe(.14, .48, .88, .48, 180)
        touch(name, 'swipe to the next view, first time', aside)
        if not spot('Filter notes'):
            raise SystemExit('The swipe did not open Notes.')
        movement(name, 'swipe between views', [f'{back}; sleep .7; {aside}; sleep .7'] * 5)

    part(name, 'close a book with the arrow', lambda: close('close a book with the arrow', press_arrow()))
    part(name, 'close a book with a swipe', lambda: close('close a book with a swipe', swipe(.23, .46, .93, .46, 250)))
    part(name, 'swipe between views', tabs)


def press_arrow():
    """The arrow at the top. The Back key has no touch in the trace, so only the arrow can be timed."""
    return f'input tap {int(width * .08)} {int(height * .078)}'


def measure_library(name):
    """The pages that Library opens."""
    def book_position():
        tree = screen()
        for label in ('Copy', 'Edition'):
            at = spot(f'Persuasion, Test Author, {label} 12', tree)
            if at:
                return at
        raise SystemExit('Persuasion, Test Author, copy 12 is missing.')

    def about():
        tap('Library', 1.5)
        again(name, 'About this book', press(book_position(), hold=True))

    def shelves():
        tap('Library', 1.5)
        steps = press('All shelves')
        for number in range(3):
            touch(name, 'All shelves' + ('' if number else ', first time'), steps)
            in_front()
            sh(steps)
            time.sleep(1.2)

    def move():
        tap('Library', 1.5)
        at_x, at_y = book_position()
        path = '; '.join(f'input motionevent MOVE {at_x + dx} {at_y + dy}' for dx, dy in [(12 * i, -6 * i) for i in range(1, 9)] + [(96 - 24 * i, -48 + 6 * i) for i in range(1, 17)])
        for number in range(3):
            movement(name, 'move a book in Library', [f'input motionevent DOWN {at_x} {at_y}; sleep .7; {path}; input motionevent MOVE {at_x} {at_y}; sleep .3; input motionevent UP {at_x} {at_y}; sleep .8'])

    part(name, 'About this book', about)
    part(name, 'All shelves', shelves)
    part(name, 'move a book in Library', move)


def measure_cover(name):
    """A journal book: it opens, closes, and gets its color."""

    def write_one():
        tap('Journal', 1.5)
        if spot('Write your first entry'):
            tap('Write your first entry', 2)
            for _ in range(3):  # An older build has more pages before the first word.
                if spot('Done'):
                    tap('Done', 2)
            in_front()
            sh('input text harbor')
            time.sleep(1.5)
            tap('Save', 2.5)

    def book():
        """The journal on its shelf. The word Journal is also in the bar, so the largest thing with that name counts."""
        found = [list(map(int, re.findall(r'\d+', node.get('bounds')))) for node in screen().iter('node') if (node.get('content-desc') or node.get('text') or '').startswith('Journal')]
        big = [box for box in found if box[3] - box[1] > height * .15]
        if not big:
            raise SystemExit('There is no journal on the shelf.')
        x1, y1, x2, y2 = big[0]
        return (x1 + x2) // 2, (y1 + y2) // 2

    def shut():
        write_one()
        fresh_start()
        tap('Journal', 2)
        if spot('Close the journal'):
            leave()
        at = book()
        for number in range(3):
            fresh = '' if number else ', first time'
            touch(name, 'open a journal' + fresh, press(at), 1.7)
            if not spot('Close the journal'):
                raise SystemExit('The journal did not open.')
            touch(name, 'close a journal' + fresh, swipe(.5, .3, .5, .72, 250), 1.7)
            if spot('Close the journal'):
                raise SystemExit('The journal is still open.')

    def shelf():
        tap('Journal', 2)
        if spot('Close the journal'):
            leave()

    def page():
        shelf()
        again(name, 'the page of a journal cover', press(book(), hold=True))

    def wheel():
        shelf()
        in_front()
        sh(press(book(), hold=True))
        time.sleep(1.5)
        at_x, at_y = spot('Color wheel') or (0, 0)
        if not at_x:
            raise SystemExit('There is no color wheel.')
        reach = int(width * .17)
        around = f'input swipe {at_x - reach} {at_y} {at_x + reach} {at_y - reach // 2} 700; input swipe {at_x + reach} {at_y} {at_x - reach // 2} {at_y + reach} 700; sleep .3'
        movement(name, 'finger on the color wheel', [around] * 4)

    part(name, 'open and close a journal', shut)
    part(name, 'the page of a journal cover', page)
    part(name, 'finger on the color wheel', wheel)


GROUPS = dict(moves=measure_moves, library=measure_library, cover=measure_cover, start=measure_start, lists=measure_lists, book=measure_book, hold=measure_hold, quote=measure_quote, panels=measure_panels, tabs=measure_tabs,
              journal=measure_journal, settings=measure_settings)
WHY = dict(open=lambda: press(BOOK), hold=lambda: (open_book(), press(word(), hold=True))[1], turn=lambda: (open_book(), press((int(width * .9), int(height * .62))))[1],
           quote=lambda: (open_book(), choose_words(), press('Quote picture'))[2],
           chapters=lambda: (open_book(), press('Chapters'))[1], notes=lambda: (open_book(), press('Notes'))[1], lookup=lambda: (open_book(), press('Look up'))[1],
           journal=lambda: press('Journal'), write=lambda: (tap('Journal', 1.5), press('Write'))[1], profile=lambda: press('Profile'),
           settings=lambda: (tap('Profile', 1.5), press('Settings'))[1], aa=lambda: (tap('Profile', 1.5), tap('Settings', 1.5), press(reading_settings_label()))[2])


def ready_to_measure(name):
    if OWNERS:
        use(packages[name])
    else:  # Every build begins with the same data. A newer build changes the database, and then an older one could not open it.
        for command in ('debug', name):  # Only the debug build can take the data. The release build then replaces it.
            if 'Success' not in (answer := sh(f'pm install -r -d /data/local/tmp/{command}.apk')):
                raise SystemExit(f'{command} was not installed: {answer}')
            if command == 'debug':
                forget_app_data()
                sh(f'cat /data/local/tmp/speed-data.tar | run-as {phone.P} tar xf -')
    as_readers_have_it()
    fresh_start(4)
    if not pid():
        raise SystemExit(f'{name} does not open. It may be too old for the data on this phone.')
    open_book()  # The first book of a new app explains how to turn the page. That must not cover the test.
    leave()


def measure(name):
    global group
    ready_to_measure(name)
    for group in what_to_do:
        attempt(name, group, lambda: GROUPS[group](name), False)
    sh(f'am force-stop {phone.P}')


def record_profile(name):
    """Uses the app as a reader does and writes down which code that needed. The build puts the list in the app, and Android
    prepares that code before the first use. Record it again after a large change of the code, with a build that is not shrunk."""
    use(phone.P)
    must_install(f'scripts/out/apks/{name}-release.apk')
    sh(f'cmd package compile --reset {phone.P}')
    for _ in range(2):
        fresh_start(4)
        open_book()
        for _ in range(6):
            sh(press((int(width * .9), int(height * .62))))
            time.sleep(.6)
        for words in ('Chapters', 'Notes', 'Look up'):
            tap(words, 1.5)
            leave()
        choose_words()
        leave(2)
        fresh_start()
        for words in ('Library', 'Reading', 'Notes', 'Journal', 'Search', 'Profile', 'Settings', 'Aa'):
            tap(reading_settings_label() if words == 'Aa' else words, 1.5)
            if words in ('Library', 'Reading', 'Profile'):
                sh(f'input swipe {x} {low} {x} {high} 180; sleep .6; input swipe {x} {high} {x} {low} 180; sleep .6')
    answer = sh(f'am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE {phone.P}/androidx.profileinstaller.ProfileInstallReceiver')
    time.sleep(2)
    say(answer.splitlines()[-1], sh(f'pm dump-profiles --dump-classes-and-methods {phone.P}'))
    rules = adb('exec-out', f'cat /data/misc/profman/{phone.P}-primary.prof.txt').decode().replace('\r', '').split('\n')
    rules = sorted({rule for rule in rules if re.match(r'[HSP]*L[\w/$-]+;', rule)})
    if len(rules) < 1000:
        raise SystemExit(f'Only {len(rules)} lines were recorded.')
    Path('android/app/src/main/baseline-prof.txt').write_text('\n'.join(rules) + '\n', encoding='utf-8', newline='\n')
    say(len(rules), 'lines,', sum('dev/readonmob' in rule for rule in rules), 'of the app itself')


def slices(text):
    """The named work of the main thread as (began, ended, own time, name, depth), in ms. Own time leaves out the named parts inside."""
    main, open_ones, found = pid(), [], []
    # The clock of the trace can also count the time the phone slept. A touch has both times, so it shows the difference.
    gaps = [float(now) * 1000 - int(at) / 1e6 for now, at in re.findall(r' (\d+\.\d+): tracing_mark_write: B\|\d+\|deliverInputEvent src=\S+ eventTimeNano=(\d+)', text)]
    slept = min(gaps, default=0) if min(gaps, default=0) > 200 else 0
    for line in text.splitlines():
        part = re.match(rf'.*-{main} +\(.*?\) .*? +(\d+\.\d+): tracing_mark_write: ([BE])\|\d+(?:\|(.*))?', line)
        if not part:
            continue
        now = float(part[1]) * 1000 - slept
        if part[2] == 'B':
            open_ones.append([now, 0, part[3] or ''])
        elif open_ones:
            began, inside, title = open_ones.pop()
            found.append((began, now, now - began - inside, title, len(open_ones)))
            if open_ones:
                open_ones[-1][1] += now - began
    return found


def why(name, action):
    """Shows where the time of one action goes on the main thread, the first time after a start and the second time."""
    fresh_start()
    steps = WHY[action]()
    for number in range(1 if action in ('quote', 'write') else 2):  # These two cannot be repeated from the page they leave.
        seen, began, text = traced(steps, 1.3, 'view input dalvik')
        after = [(due, ready) for due, ready in seen if began and ready > began]
        if not after:
            raise SystemExit(f'{action}: no frame after the touch.')
        (folder / f'why-{action}-{number + 1}.txt').write_text(text, encoding='utf-8')
        longest = max(after, key=lambda f: f[1] - f[0])
        say(f'\n{action}, {"first time after a start" if number == 0 else "second time"}: first change after {after[0][1] - began:.0f} ms, longest frame {longest[1] - longest[0]:.0f} ms, '
            f'{longest[0] - began:.0f} ms after the touch. Main thread, own time:')
        work = [s for s in slices(text) if s[1] > began]
        for label, part in (('in the longest frame', [s for s in work if s[0] >= longest[0] - 2 and s[1] <= longest[1] + 2]), ('in the whole action', work)):
            total = {}
            for _, _, own, title, _ in part:
                title = 'load class ' + title[1:-1].split('/')[0] + '...' if re.fullmatch(r'L[\w/$]+;', title) else re.sub(r'0x[0-9a-f]+|\d{3,}', '#', title)[:90]
                count, spent = total.get(title, (0, 0))
                total[title] = count + 1, spent + own
            say(f'  {label}:')
            for title, (count, spent) in sorted(total.items(), key=lambda item: -item[1][1])[:12]:
                say(f'    {spent:7.1f} ms  {count:4} x  {title}')
        if number == 0 and action != 'turn':  # The second turn goes on from the page of the first.
            leave()


def forget_app_data():
    sh(f"am force-stop {phone.P}; run-as {phone.P} sh -c 'rm -rf databases shared_prefs files'")


def tap_when_there(words, wait):
    """An emulator that has just started can need several seconds for a page."""
    for _ in range(12):
        if spot(words):
            break
        time.sleep(1)
    tap(words, wait)


def show_library(title):
    launch(2.5)
    if not spot(title):
        tap('Books', 1)


def prepare_picture_books(debug):
    """Imports each invented book alone with the debug build and keeps the app's data of each, without any list of pictures."""
    must_install(debug)
    adb('push', debug, '/data/local/tmp/debug.apk', timeout=600)
    folder = Path(tempfile.mkdtemp(prefix='readonmob-plates-'))
    for kind, title in BOOKS.items():
        write_book(folder / f'speed-{kind}.epub', title, kind == 'plates')
        adb('push', folder / f'speed-{kind}.epub', f'/sdcard/Download/speed-{kind}.epub')
        forget_app_data()
        launch(3)
        tap_when_there('Choose a file', 2.5)
        for _ in range(4):  # The file chooser's panel slides in, so an early touch can miss.
            if spot(f'speed-{kind}'):
                break
            tap('Show roots', 1.8) if spot('Show roots') else time.sleep(1)
            tap('Downloads', 1.8) if spot('Downloads') else None
        tap(f'speed-{kind}', 3)
        tap_when_there('Open book', 3)
        tap('Got it', 1) if spot('Got it') else None  # The first book shows how to turn the page.
        sh('input keyevent 4')
        time.sleep(1.5)
        sh(f"am force-stop {phone.P}; run-as {phone.P} sh -c 'find files -name \"pictures-*\" -delete'")
        sh(f'run-as {phone.P} tar cf - databases shared_prefs files > /data/local/tmp/speed-{kind}.tar')


def go_to(chapter, part):
    """Turns forward until the passage with this name is on the page."""
    for _ in range(12):
        if spot(name_of(chapter, part)):
            return
        in_front()
        sh(f'input tap {int(width * .9)} {int(height * .62)}')
        time.sleep(.8)
    raise SystemExit(f'Not reached: {name_of(chapter, part)}')


def measure_pictures(name):
    """The same steps in both books. A build that shows pictures turns to one where the others turn to the next passage."""
    forward, back = (f'input tap {int(width * .9)} {int(height * at)}; sleep .6' for at in (.62, .3))
    for kind, title in BOOKS.items():
        what = 'with pictures' if kind == 'plates' else 'no pictures'
        for command in ('debug', name):  # Only the debug build can take the data. The release build then replaces it.
            if 'Success' not in (answer := sh(f'pm install -r -d /data/local/tmp/{command}.apk')):
                raise SystemExit(f'{command} was not installed: {answer}')
            if command == 'debug':
                forget_app_data()
                sh(f"cat /data/local/tmp/speed-{kind}.tar | run-as {phone.P} tar xf -")
        as_readers_have_it()
        show_library(title)
        for number in ('first', 'second'):
            touch(name, f'{what}, {number} opening', press(title), 1.6)
            leave()
        tap(title, 2)
        go_to(0, 2)
        movement(name, f'{what}, turn across the middle of a chapter', [f'{forward}; {back}'] * 8)
        go_to(0, 5)
        movement(name, f'{what}, turn across a chapter end', [f'{forward}; {back}'] * 8)
        memory(name, f'{what}, memory after reading, MB')
        sh(f'input keyevent 4; am force-stop {phone.P}')


only_the_copy(*apps)
wake()
if OWNERS:  # Both apps stand side by side. Installing asks the owner, so it happens once and not in every round.
    for name, app in zip(names, apps):
        use(packages[name])
        if not installed(app):
            say(f'Installing {name}. The phone may ask about it.')
            must_install(app.replace('-release.apk', '-app.apk'))
            load_books()
            must_install(app)
    sh('rm -f /data/local/tmp/books.tgz')
else:
    for name, app in zip(names, apps):  # Sent once, so a slow line to a cloud phone costs its time only once.
        adb('push', app, f'/data/local/tmp/{name}.apk', timeout=600)
    if place != 'pc':  # A cloud phone starts empty. Only the debug build can take the books. The release build then replaces it.
        sh('settings put global window_animation_scale 1; settings put global transition_animation_scale 1; settings put global animator_duration_scale 1')
        if not PICTURES:
            must_install(next(file for file in (Path(app.replace('-release.apk', '-app.apk')) for app in apps) if file.is_file()))
            load_books()
    if not PICTURES:
        # The newest one, because Android puts a debug build only over the same or an older version.
        debug = next(file for file in (Path(app.replace('-release.apk', '-app.apk')) for app in reversed(apps)) if file.is_file())
        adb('push', debug, '/data/local/tmp/debug.apk', timeout=600)
        must_install(debug, '-d')
        sh(f'am force-stop {phone.P}; run-as {phone.P} tar cf - databases shared_prefs files > /data/local/tmp/speed-data.tar')
    if PICTURES:
        prepare_picture_books(next(file for file in (Path(app.replace('-release.apk', '-app.apk')) for app in apps) if file.is_file()))
width, height = size()
x, low, high = width // 2, int(height * .79), int(height * .24)
folder = Path('scripts/out/speed') / '-'.join(names)
folder.mkdir(parents=True, exist_ok=True)
if what_to_do[0] == 'profile':
    record_profile(names[0])
    say('RESULT profile', place, *names, 'faults: 0')
    sys.exit()
if what_to_do[0] == 'why':
    ready_to_measure(names[0])
    for action in what_to_do[1:]:
        why(names[0], action)
    say('RESULT why', place, *names, 'faults: 0')
    sys.exit()
for number in range(rounds):
    for name in names[::1 if number % 2 == 0 else -1]:  # old new, new old, so drift hits both the same
        before = {key: len(values) for key, values in results[name].items()}
        (measure_pictures if PICTURES else measure)(name)
        # One vote per round, even for actions measured several times.
        for key, values in results[name].items():
            at = before.get(key, 0)
            if len(values) > at:
                values[at:] = [st.median(values[at:])]
        say(f'round {number + 1} of {rounds}: {name} measured')
    (folder / f'{output}.groups.json').write_text(json.dumps(groups))
    (folder / f'{output}.json').write_text(json.dumps(results, indent=1))  # After each round, so a cut run keeps its numbers.

found = crashes()
say(*found, sep='\n') if found else None
say('Not measured:', *missed, sep='\n  ') if missed else None
say('RESULT speed', place, *names, 'faults:', int(bool(found)) + len(missed))
sys.exit(bool(found or missed))
