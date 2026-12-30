"""Reads a book by the clock and compares what the app saved with the documented rules. usage: credit.py NAME-app.apk [PART...] (see scripts/ready.sh)
The book has passages of 4 to 190 words, so each one needs another time. credit_rules.py holds the book and the rules."""
import sys, time
import phone
from phone import *
from credit_rules import *

app, wanted, bad = sys.argv[1], sys.argv[2:], 0
TITLE = 'Passages of Every Length'
PAGES = passages()
NEAR = .35  # Seconds by which one turn can differ from the others.
EDGE = 2.5  # Seconds that opening and closing one cover can take on a busy PC. The page is partly in view then. A cover stays at least 12.
OPENING = 1.3  # Seconds from the touch on a book until its passage stands still. It differs by about half a second.


def check(good, *what):
    global bad
    bad += not good
    say('ok   ' if good else 'FAULT', *what)


def saved():
    """What the app stored: the word where the book opens, the words read, the times, and the reader's speed."""
    folder = pull()
    con = sqlite3.connect(folder / 'databases/reader.db')
    word, millis = con.execute('select resumeWord, activeMillis from reading_runs').fetchone() or (None, 0)
    ranges = con.execute('select startWord, endWordExclusive from read_word_ranges').fetchall()
    day, day_words = con.execute('select coalesce(sum(activeMillis), 0), coalesce(sum(creditedWords), 0) from reading_activity_days').fetchone()
    con.close()
    settings = folder / 'shared_prefs/reader_settings.xml'
    pace = re.search(r'observed_wpm" value="([\d.]+)', settings.read_text('utf-8') if settings.exists() else '')
    shutil.rmtree(folder, ignore_errors=True)
    words = [w for a, b in ranges for w in range(a, b)]
    check(len(words) == len(set(words)), 'no word is stored twice') if len(words) != len(set(words)) else None
    return dict(word=word, words=set(words), time=millis / 1000, day=day / 1000, day_words=day_words, pace=float(pace.group(1)) if pace else 240.0)


def names(words):
    """The passages that a set of words belongs to, for a person who reads the result."""
    return ', '.join(f'{number} ({len(words & set(range(p.start, p.end)))} of {p.words} words)' for number, p in enumerate(PAGES) if words & set(range(p.start, p.end))) or 'none'


class Part:
    """One stay in the book. It notes when each passage was in view, and compares at the end."""

    def __init__(self, title):
        say(f'\n{title}')
        self.before, self.visits, self.settles, self.edges, self.edge = saved(), [], [], [], 0.0
        word = self.before['word'] or 0
        self.at = next((i for i, p in enumerate(PAGES) if p.start == word), None)
        if self.at is None:
            check(False, f'the book is at word {word}, which is not the start of a passage')
            self.at = next(i for i, p in enumerate(PAGES) if p.end > word)
        self.model = Reader(self.before['pace'])
        self.model.words = set(self.before['words'])
        launch(1.5)
        spots = screen()
        tap('Books', .8) if not spot(TITLE, spots) else None
        x, y = spot(TITLE)
        in_front()
        self.since = float(sh(f'cut -d" " -f1 /proc/uptime; input tap {x} {y}').split()[0]) + OPENING
        self.seen, self.slack = 0.0, .7
        time.sleep(1.2)

    def steps(self, plan):
        """Runs (seconds, way) on the phone itself, so the PC and its cable take no time. A way is a touch, and it gives the time after it."""
        script = 'n() { cut -d" " -f1 /proc/uptime; }; ' + ''.join(f'sleep {max(0, seconds):.2f}; {way}; n; ' for seconds, way in plan)
        return [float(line) for line in sh(script, timeout=600).split()]

    def rest(self):
        """How long the open passage has been in view."""
        return self.seen + float(sh('cut -d" " -f1 /proc/uptime')) - self.since

    def leave(self, now, forward=True, step=1):
        self.visits.append((PAGES[self.at], self.seen + now - self.since, forward))
        self.settles.append(len(self.visits) > 1)
        self.edges.append(self.edge)
        self.edge = 0.0
        self.at, self.since, self.seen = self.at + step, now, 0.0

    def turn(self, plan):
        """Turns the passage after each of these seconds. The first count includes the time that has already passed."""
        plan = [plan[0] - self.rest(), *plan[1:]] if plan else []
        for now in self.steps([(seconds, f'input tap {right} {lower}') for seconds in plan]):
            self.leave(now)

    def cover(self, ways, inside, close, stay):
        """Opens something over the page, stays there, and closes it. [inside] does what happens in between."""
        start = float(sh(f'cut -d" " -f1 /proc/uptime; {ways}').split()[0])
        self.seen += start - self.since
        inside()
        time.sleep(stay)
        self.since = float(sh(f'{close}; cut -d" " -f1 /proc/uptime').split()[-1])
        self.slack += EDGE
        self.edge += EDGE

    def end(self, way='input keyevent 4', settle=True):
        now = float(sh(f'cut -d" " -f1 /proc/uptime; {way}').split()[0])
        self.leave(now, step=0)
        time.sleep(1.2)
        if settle:
            self.compare()

    def compare(self, closed=False):
        """With [closed], Android ended the app on the last passage. That one counts, but it does not change the learned speed.
        A passage needs a moment to stand still after a turn. That moment is the same for every turn, so one number must explain everything."""
        after = saved()

        def model(wait, near=()):
            reader = Reader(self.model.pace)
            reader.words = set(self.model.words)
            kinds = [reader.visit(page, max(0.0, seconds - wait * turned + dict(near).get(n, 0)), forward, learns=not closed or n < len(self.visits) - 1)
                     for n, ((page, seconds, forward), turned) in enumerate(zip(self.visits, self.settles))]
            return (len(reader.words ^ after['words']), abs(reader.run_time - (after['time'] - self.before['time']))), wait, reader, kinds, near
        best = min((model(n / 100) for n in range(0, 91, 5)), key=lambda one: one[0])
        # One turn can take a little longer than the others. A visit that stood right at a limit may fall on either side of it.
        for _ in range(2 + sum(edge > 0 for edge in self.edges)):
            if best[0][0]:
                tries = [model(best[1], (*best[4], (n, shift))) for n in range(len(self.visits)) if n not in dict(best[4]) for shift in (-NEAR, NEAR, self.edges[n] / 2, self.edges[n])]
                better = min(tries, key=lambda one: one[0])
                best = better if better[0][0] < best[0][0] else best
        (_, off), wait, reader, kinds, near = best
        for n, _ in near:
            say(f'note  passage {PAGES.index(self.visits[n][0])} stood within {self.edges[n] or NEAR} s of a limit, so both results are right')
        for (page, seconds, _), kind in zip(self.visits, kinds):
            say(f'      {PAGES.index(page):3} {page.words:4} words {seconds:6.1f} s  {kind}')
        count, allowed = len(self.visits), self.slack + .06 * len(self.visits)
        missing, extra = reader.words - after['words'], after['words'] - reader.words
        check(not missing and not extra, f'the words of {count} visits. Read before and now: {len(after["words"])} words.' + (f' Missing: {names(missing)}.' if missing else '') + (f' Counted by mistake: {names(extra)}.' if extra else ''))
        check(off <= allowed, f'the reading time: {after["time"] - self.before["time"]:.1f} s saved, {reader.run_time:.1f} s expected, {allowed:.1f} s allowed. A page settles in {wait} s.')
        check(abs(after['day'] - self.before['day'] - reader.day_time) <= allowed, f'the time of the day: {after["day"] - self.before["day"]:.1f} s saved, {reader.day_time:.1f} s expected')
        check(after['day_words'] - self.before['day_words'] == reader.day_words, f'the words of the day: {after["day_words"] - self.before["day_words"]} saved, {reader.day_words} expected')
        check(abs(after['pace'] - reader.pace) <= 6, f'the reading speed: {after["pace"]:.0f} saved, {reader.pace:.0f} expected')
        check(after['word'] == PAGES[self.at].start, f'the place: word {after["word"]}, expected {PAGES[self.at].start}')
        return after


def lengths():
    part = Part('Passages of different length, each with a time of its own')
    guess, plan = Reader(part.model.pace), []
    for number, page in enumerate(PAGES[part.at:part.at + 25]):
        read = guess.rule(page)[2]
        seconds = [read * 1.7, read + 1.0, max(.6, read - .8), read * 1.3, .5][number % 5] + .4
        if number == 0:
            seconds = 4
        plan.append(seconds)
        guess.visit(page, seconds - .4)
    part.turn(plan)
    part.end()


def equal():
    part = Part('The same 5 seconds on every passage. Short ones count, long ones do not')
    part.turn([5.4] * 14)
    part.end()


def back():
    part = Part('Going back, reading again, turning the phone, and a page that is left open')
    part.turn([9, 6])
    now, = part.steps([(5, f'input tap {right} {upper}')])
    part.leave(now, forward=False, step=-1)
    part.turn([7, 8])
    sh('settings put system user_rotation 1; sleep 2; settings put system user_rotation 0; sleep 1.5')
    part.slack += 2.5  # The timer stands still while the page is built again.
    part.turn([12])
    part.turn([max(60, 4 * part.model.rule(PAGES[part.at])[1] * 60 / 150) + 5])
    part.turn([9])
    part.end()


def covered():
    note = Part('Something covers the page: the menu for words, the journal and Ask AI')
    long_press = f'input swipe {width * 3 // 10} {{0}} {width * 3 // 10} {{0}} 800'

    def middle():
        node = max((n for n in screen().iter('node') if len(n.get('text') or '') > 20), key=lambda n: len(n.get('text')))
        _, y1, _, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
        return y1 + min(60, (y2 - y1) // 2)

    def write_note():
        tap('Note', 1.2)
        sh('input text harbor')
        time.sleep(12)
        tap('Save', 1.2)
    note.cover(long_press.format(middle()), write_note, 'true', 0)
    note.turn([note.rest() + 1])
    y = middle()
    note.cover(long_press.format(y), lambda: None, 'input keyevent 4', 20)
    note.turn([note.rest() + 1])

    def journal():
        time.sleep(1)
        # Notes on the reading page selects the passage. Note opens its editor.
        button('Note', 1.2)
        sh('input text meadownote')
        time.sleep(.5)
        button('Save', 1.2)
        # From Chapters, Notes opens the list. A long press would offer deletion.
        sh(f'input tap {chapters[0]} {chapters[1]}')
        time.sleep(.8)
        tap('Notes', 1.2)
        tap('meadownote', .8)
        tap('Send to journal', 1.2)
    # Back dismisses the keyboard first when the journal has focused its editor.
    close = 'if dumpsys input_method | grep -q mInputShown=true; then input keyevent 4; sleep .6; fi; input keyevent 4'
    note.cover(f'input tap {notes[0]} {notes[1]}', journal, close, 25)
    if not spot('Chapters'):
        raise SystemExit('Back from the journal did not return to the reading page')
    note.turn([note.rest() + 1])
    note.cover(f'input tap {look[0]} {look[1]}', lambda: (time.sleep(1), sh('input text harbor'), time.sleep(1)), close, 15)
    if not spot('Chapters'):
        raise SystemExit('Back from lookup did not return to the reading page')
    note.turn([note.rest() + 1])
    note.end()


def stopped():
    part = Part('The book is closed and the app is left at once')
    part.turn([8, 8])
    time.sleep(8)
    part.end('input keyevent 4; input keyevent 4; input keyevent 4')
    part = Part('Android closes the app in the middle of a passage. The time must be there before a book is opened')
    part.turn([5])  # Too short for a long passage and enough for a short one.
    time.sleep(9)
    part.end('input keyevent 3', settle=False)
    sh(f'sleep 1; am kill {phone.P}; sleep .5; am force-stop {phone.P}')
    launch(4)
    part.slack += .5  # Opening the book again is not timed as closely as a turn.
    part.compare(closed=True)


def copies():
    say('\nA backup, restored twice')

    def everything():
        version, tables = rows(pull() / 'databases/reader.db')
        return {name: tables[name] for name in ('books', 'reading_runs', 'read_word_ranges', 'reading_activity_days', 'notes', 'highlights')}
    sh('rm -f /sdcard/Download/*.zip /sdcard/Download/*.rom*')
    before = everything()

    def settings():
        sh(f'am force-stop {phone.P}')
        launch(2)
        tap('Profile', 1)
        tap('Settings', 1)
        tap('Backup', 1)
    settings()
    button('Save', 2.5)
    button('SAVE', 3)
    copy = sh('ls /sdcard/Download | grep zip')
    if not copy:
        return check(False, 'no backup file was saved')
    for _ in range(2):
        settings()
        tap('Bring back a copy', 2.5)
        choose(copy, 3)
        # Match only the action, never the title "Bring back a copy".
        button('Bring back', 3)
        problems, compared, extra = lost(before, everything())
        check(not problems and not extra, f'{compared} values are the same after a restore. {problems[:4]} {extra or ""}')


def choose(name, wait):
    """Takes a file from Downloads in Android's file chooser. Its panel slides in, so an early touch can miss."""
    for _ in range(4):
        if spot(name):
            return tap(name, wait)
        tap('Show roots', 1.8) if spot('Show roots') else time.sleep(1)
        tap('Downloads', 1.8) if spot('Downloads') else None
    raise SystemExit(f'Not in Downloads: {name}')


def button(name, wait):
    """Touches the last thing on the screen with exactly this name. "Save" also starts a sentence on the backup page."""
    found = [n for n in screen().iter('node') if (n.get('content-desc') or n.get('text') or '').lower() == name.lower()]
    if not found:
        raise SystemExit(f'Not on the screen: {name}')
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', found[-1].get('bounds')))
    sh(f'input tap {(x1 + x2) // 2} {(y1 + y2) // 2}')
    time.sleep(wait)


def shown():
    say('\nProfile')
    now = saved()
    sh(f'am force-stop {phone.P}')  # Another part may have left it on a deeper page.
    launch(1.5)
    tap('Profile', 1.5)
    texts = ' | '.join(n.get('content-desc') or n.get('text') for n in screen().iter('node') if n.get('content-desc') or n.get('text'))
    minutes = int(now['day'] // 60)
    check(re.search(rf'\b{minutes}\s*min', texts), f'it shows {minutes} minutes. The page says: {texts[:300]}')


wake()
must_install(app)
width, height = size()
# Turn in the margin. A tap on the full-passage highlight opens its note.
right, lower, upper = int(width * .97), int(height * .62), int(height * .3)
sh(f"am force-stop {phone.P}; run-as {phone.P} sh -c 'rm -rf databases shared_prefs files'")
file = Path(tempfile.gettempdir()) / 'credit.epub'
write_book(file, TITLE)
adb('push', file, '/sdcard/Download/credit.epub')
launch(0)
# The activity can be running before Compose exposes the first action.
deadline = time.monotonic() + 15
while not spot('Choose a file'):
    if time.monotonic() >= deadline:
        found = crashes()
        if found:
            raise SystemExit('Startup failed: ' + ' '.join(found))
        say('Reader process:', pid() or 'stopped', 'Focused window:', sh('dumpsys window | grep mCurrentFocus'))
        break
tap('Choose a file', 2.5)
choose('credit.epub', 3.5)
tap('Open book', 2)
tap('Got it', 1)  # The first book shows how to turn the page.
bar = screen()
notes, look, chapters = (spot(label, bar) for label in ('Notes', 'Look up', 'Chapters'))
sh('input keyevent 4')
time.sleep(1)
parts = dict(lengths=lengths, equal=equal, back=back, covered=covered, stopped=stopped, copies=copies, shown=shown)
for name in wanted or parts:
    try:
        parts[name]()
    except SystemExit as stop:  # The other parts still say what they find.
        check(False, f'{name} stopped: {stop}')
        Path('scripts/out/credit').mkdir(parents=True, exist_ok=True)
        Path(f'scripts/out/credit/{name}.png').write_bytes(adb('exec-out', 'screencap -p'))
        sh(f'am force-stop com.google.android.documentsui; am force-stop {phone.P}')
found = crashes()
check(not found, *(found or ['no crash']))
say('RESULT credit', Path(app).name, 'faults:', bad)
sys.exit(bool(bad))
