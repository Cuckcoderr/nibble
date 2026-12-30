"""Looks for faults that a planned test does not think of. usage: hunt.py read|stops|random|walk SEED APP.apk (see scripts/ready.sh)"""
import random, re, sys, time
from phone import *

kind, seed, app = sys.argv[1], int(sys.argv[2]), sys.argv[3]
chance, bad = random.Random(seed), 0


def fault(*words):
    global bad
    bad += 1
    picture = Path('scripts/out/hunt') / Path(app).name.replace('-app.apk', '') / f'{kind}-{seed}-fault{bad}.png'
    picture.write_bytes(adb('exec-out', 'screencap -p'))
    say('FAULT', *words, f'\n      picture: {picture}')


def look():
    found = crashes()
    if found:
        fault('The app crashed or froze:')
        for line in found:
            say('     ', line[:220])
    return bool(found)


def passage():
    """The words of the passage that is being read. The ones above and below are hidden from the tree on purpose."""
    return ' '.join(node.get('text') for node in screen().iter('node') if len(node.get('text') or '') > 25)


def turn(times, pause=0.0):
    sh(f'for i in $(seq {times}); do input tap {int(width * .9)} {int(height * .62)}; sleep {pause}; done')


def memory():
    return int(re.search(r'TOTAL PSS:\s+(\d+)', sh(f'dumpsys meminfo {P}')).group(1)) // 1024


def place(title):
    """The saved word of every reading of a book with this title. The invented books repeat sentences, so equal words on the
    screen prove nothing. Several of them have the same title, so the one that moves is the one that is open."""
    con = sqlite3.connect(pull() / 'databases/reader.db')
    found = dict(con.execute('select r.id, r.resumeWord from reading_runs r join books b on b.id = r.bookId where lower(b.title) = lower(?)', (title,)).fetchall())
    con.close()
    return found


def moved(before, after):
    return any(word > before.get(run, -1) for run, word in after.items())


def open_book(title):
    tap(title, 2.5)
    words = passage()
    if len(words) < 40:
        fault('No passage after opening', title)
    return words


must_install(app)
wake()
load_books()
width, height = size()
launch(6)
titles = ['To the Lighthouse', 'Emma', 'Moby Dick', 'Frankenstein', 'Ulysses']
titles = [title for title in titles if spot(title)] or titles[:1]

if kind == 'read':  # A long evening of reading. The app must keep running, and memory must not keep growing.
    turns, used = 0, []
    for title in (titles * 3)[:3]:
        open_book(title)
        before = place(title)
        for _ in range(4):
            mine = pid()
            turn(60)
            turns += 60
            time.sleep(1)
            if look() or pid() != mine:
                fault('The app did not stay open after', turns, 'turns')
                launch()
                break
            after = place(title)
            if not moved(before, after):
                fault(title, 'stands still at word', sorted(after.values()), 'after', turns, 'turns. The screen shows:', passage()[:160] or 'no passage')
                break
            before = after
            used.append(memory())
        sh('input keyevent 4')
        time.sleep(1.5)
    say(turns, 'turns. Memory in MB:', used)
    if len(used) > 6 and min(used[-3:]) > 1.35 * max(used[:3]):
        fault('Memory grew by more than a third and stayed there.')
elif kind == 'stops':  # Whatever stops the app, the reader comes back to the same sentence.
    ways = {
        'a full stop': f'am force-stop {P}',
        'Android closing it behind another app': f'input keyevent 3; sleep 2; am kill {P}',
        'Home and back': 'input keyevent 3; sleep 2',
        'the screen going dark': 'input keyevent 26; sleep 2; input keyevent 26; wm dismiss-keyguard',
        'turning the phone twice': 'settings put system user_rotation 1; sleep 2; settings put system user_rotation 0; sleep 2',
        'little memory': f'am send-trim-memory {P} RUNNING_CRITICAL; sleep 1',
        'a stop right after a turn': None,
    }
    good, opened = 0, None
    for number, name in enumerate(ways):
        if not opened:
            opened = titles[number % len(titles)]
            open_book(opened)
        turn(chance.randint(1, 9), .25)
        if ways[name]:
            time.sleep(1)
            before, word = passage(), place(opened)
            sh(ways[name])
        else:  # The last turn must already be saved when the app stops half a second later.
            word = place(opened)
            sh(f'input tap {int(width * .9)} {int(height * .62)}; sleep .5; am force-stop {P}')
            now = place(opened)
            launch()
            tap(opened, 2.5)
            if look() or not moved(word, now) or len(passage()) < 40:
                fault(f'{opened}: the last turn before a stop was not saved. It was at word {word} and is at {now}.')
            else:
                good += 1
            continue
        launch()
        after = passage()
        if after != before:  # A stopped app opens on Books. The book must then open at the same passage.
            if spot(opened):
                tap(opened, 2.5)
            after = passage()
        if look():
            pass
        elif after == before and len(before) > 40 and place(opened) == word:
            good += 1
        else:
            fault(f'After {name}, {opened} opened at another place.\n      before: {before[:110]!r}\n      after:  {after[:110]!r}')
            sh(f'am force-stop {P}')
            launch()
            opened = None
    say(good, f'of {len(ways)} stops came back to the same passage.')
elif kind == 'walk':  # Touches everything that can be touched, under conditions that readers have and testers forget.
    conditions = [
        ('as it is', '', {}),
        ('text twice as large on a narrow phone', 'settings put system font_scale 2.0; wm size 1080x2340; wm density 480', {}),
        ('left hand in the dark', '', {'left_handed': True, 'theme': 'dark', 'dark': True}),
        ('on its side', 'settings put system user_rotation 1', {}),
        ('Android closes every screen it can', 'settings put global always_finish_activities 1', {}),
        ('in German', f'cmd locale set-app-locales {P} --locales de-DE', {}),
    ]
    reset = f'settings put system font_scale 1.0; wm size reset; wm density reset; settings put system user_rotation 0; settings put global always_finish_activities 0; cmd locale set-app-locales {P} --locales en-US'
    chosen = conditions[seed % len(conditions)::3]  # Seeds 0, 1 and 2 together cover all of them.
    notes, crashed = {}, set()  # A control that closed the app once is not touched again.

    def name_of(node):
        """What TalkBack would say for a control: its own name, or the names inside it."""
        return ' '.join(filter(None, ((n.get('content-desc') or n.get('text') or '').strip() for n in node.iter('node'))))[:70]

    def still():
        """The screen's tree. A screen that never stands still gives none. That is noted once, and Back leaves it."""
        for _ in range(3):
            try:
                return screen()
            except SystemExit:
                if notes.setdefault('never stands still, picture ' + re.sub(r'\W+', '-', where)[:80], where) == where:
                    (Path('scripts/out/hunt') / Path(app).name.replace('-app.apk', '') / f'{kind}-{seed}-moving.png').write_bytes(adb('exec-out', 'screencap -p'))
                sh('input keyevent 4')
                time.sleep(1)
                launch(2)
        raise SystemExit('The phone gave no screen tree.')

    def controls(tree, dp):
        """Everything of this app that can be touched. Notes what has no name or is too small on the way."""
        found = []
        for node in tree.iter('node'):
            if node.get('package') != P or 'true' not in (node.get('clickable'), node.get('long-clickable')):
                continue
            x1, y1, x2, y2 = map(int, re.findall(r'-?\d+', node.get('bounds')))
            name, wide, high = name_of(node), (x2 - x1) / dp, (y2 - y1) / dp
            if wide <= 0 or high <= 0:
                continue
            if not name:
                notes.setdefault(f'no name: {node.get("class")} of {wide:.0f} by {high:.0f} dp', where)
            elif min(wide, high) < 47 and y2 < height - 2 and y1 > 60 * dp:
                notes.setdefault(f'small: "{name}" is {wide:.0f} by {high:.0f} dp', where)
            found.append((name or node.get('bounds'), (x1 + x2) // 2, (y1 + y2) // 2))
        return found

    for condition, command, settings in chosen:
        sh(reset)
        sh(f'am force-stop {P}')
        if settings:
            xml = ''.join(f'<boolean name="{k}" value="{str(v).lower()}" />' if isinstance(v, bool) else f'<string name="{k}">{v}</string>' for k, v in settings.items())
            sh(f"""echo "<?xml version='1.0' encoding='utf-8'?><map>{xml.replace('"', chr(92) + '"')}</map>" > /data/local/tmp/s.xml; chmod 644 /data/local/tmp/s.xml; run-as {P} sh -c 'mkdir -p shared_prefs; cat /data/local/tmp/s.xml > shared_prefs/reader_settings.xml'""")
        sh(command)
        time.sleep(2)
        launch()
        dp = int(re.findall(r'(\d+)', sh('wm density'))[-1]) / 160
        height = size()[1] if 'side' not in condition else size()[0]
        seen, touched = set(), 0
        for number in range(5):  # the five words of the bottom bar
            for step in range(26):
                where = f'{condition}, tab {number + 1}'
                bar = [c for c in controls(still(), dp) if c[0].split(',')[0] in ('Books', 'Notes', 'Journal', 'Search', 'Profile')]
                if len(bar) >= 5 and step == 0:
                    sh(f'input tap {bar[number][1]} {bar[number][2]}')
                    time.sleep(1.2)
                here = controls(still(), dp)
                fresh = [c for c in here if (number, c[0]) not in seen and c[0] not in crashed and c not in bar]
                if not fresh:
                    if step and len(bar) < 5:
                        sh('input keyevent 4')
                        time.sleep(1)
                        continue
                    break
                name, at_x, at_y = chance.choice(fresh)
                seen.add((number, name))
                where = f'{condition}, tab {number + 1}, after "{name}"'
                sh(f'input tap {at_x} {at_y}')
                time.sleep(1.1)
                touched += 1
                if look():
                    say('      The last touch was:', where)
                    crashed.add(name)
                    launch()
                elif not pid() or f'{P}/' not in sh('dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -2'):
                    launch(2)
            sh('input keyevent 4')
            time.sleep(.6)
            launch(1.5)
        say(condition, '|', touched, 'things touched')
        for note, place_seen in sorted(notes.items()):
            say('NOTE', note, '|', place_seen)
        notes.clear()
        shown = re.search(r'Activities:\s+(\d+)', sh(f'dumpsys meminfo {P}'))
        if shown and int(shown.group(1)) > 2:
            fault(f'{condition}: {shown.group(1)} copies of the screen stay in memory.')
    sh(reset)
else:  # Thousands of random touches, always the same ones for the same seed.
    text = sh(f'monkey -p {P} -s {seed} --throttle 70 --pct-syskeys 0 --pct-anyevent 0 --pct-majornav 4 --pct-rotation 2 '
              '--ignore-crashes --ignore-timeouts --ignore-security-exceptions -v 5000', timeout=1200)
    done = re.search(r'Events injected: (\d+)', text)
    say('Random touches:', done.group(1) if done else text[-300:], 'with seed', seed)
    if not done:
        fault('The random touches did not finish.')
    if 'NOT RESPONDING' in text:
        fault('The app froze.')
    look()

sh('input keyevent 3')
launch(4)
look()
if not pid():
    fault('The app does not open any more.')
sh(f'am force-stop {P}')
try:
    version, _ = rows(pull() / 'databases/reader.db')
    say('The database is whole, version', version)
except AssertionError as broken:
    fault(str(broken))
say('RESULT hunt', kind, seed, 'faults:', bad)
sys.exit(bool(bad))
