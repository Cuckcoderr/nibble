"""Run on a fresh local emulator through scripts/check.sh smoke."""
import hashlib
import io
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from PIL import Image

import credit_rules

if not re.fullmatch(r'emulator-\d+', os.environ.get('ANDROID_SERIAL', '')):
    raise SystemExit('Use a disposable emulator.')

import phone  # The shared helper checks device state on import.

TITLE = 'Morning Tide'


def wait_for(description, probe, timeout=30):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = probe()
        if result is not None and result is not False:
            return result
        time.sleep(.25)
    tree = phone.screen()
    labels = [n.get('content-desc') or n.get('text') for n in tree.iter('node')]
    phone.say('Emulator labels:', [s[:50] for s in labels if s][:20])
    raise SystemExit(f'Failed while waiting for {description}.')


def tap(point):
    phone.sh(f'input tap {point[0]} {point[1]}')


def choose(label):
    tap(wait_for(label, lambda: phone.spot(label)))


def picker_target(tree, path):
    # Downloads can also be the toolbar title. Only tap a row with a clickable ancestor.
    parents = {child: parent for parent in tree.iter() for child in parent}
    targets = {}
    for node in tree.iter('node'):
        label = node.get('text') or node.get('content-desc')
        if label not in (path.name, path.stem, 'Downloads', 'Show roots', 'Show navigation'):
            continue
        while node is not None and node.get('clickable') != 'true':
            node = parents.get(node)
        if node is None or node.get('enabled') == 'false':
            continue
        x, y, right, bottom = map(int, re.findall(r'-?\d+', node.get('bounds')))
        if right > x and bottom > y:
            targets[label] = ((x + right) // 2, (y + bottom) // 2)
    return next(((key, targets[key]) for key in
                 (path.name, path.stem, 'Downloads', 'Show roots', 'Show navigation') if key in targets), None)


def select_epub(path):
    opened_roots = in_downloads = False

    def navigate():
        nonlocal opened_roots, in_downloads
        target = picker_target(phone.screen(), path)
        if not target:
            return False
        label, point = target
        if label in (path.name, path.stem):
            tap(point)
            return True
        # The toolbar reappears before Downloads has listed its files.
        # Never reopen the drawer while waiting for the EPUB.
        if in_downloads:
            return False
        if label == 'Downloads':
            in_downloads = True
        elif opened_roots:
            return False
        opened_roots = True
        tap(point)
        return False

    wait_for(path.name, navigate, timeout=45)


def import_book(folder):
    path = folder / f'morning-{folder.name[-6:]}.epub'
    credit_rules.write_book(path, TITLE)
    book_id = hashlib.sha256(path.read_bytes()).hexdigest()
    subprocess.run(['adb', '-s', phone.S, 'push', str(path), f'/sdcard/Download/{path.name}'],
                   check=True, timeout=30, stdout=subprocess.DEVNULL)
    phone.sh(f'am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/{path.name}')
    phone.launch(0)
    choose('Choose a file')
    wait_for('Android file picker', lambda: 'documentsui' in phone.front().lower())
    select_epub(path)
    choose('Open book')
    choose('Got it')
    copied = phone.sh(f'run-as {phone.P} sha256sum files/library/books/{book_id}/book.epub')
    if not copied.startswith(book_id + ' '):
        raise SystemExit('Imported EPUB bytes differ from the chosen file.')
    phone.say('Passed Android storage import.')
    return book_id


def page(sentence, bookmark='Bookmark'):
    def ready():
        tree = phone.screen()
        labels = {node.get(key) for node in tree.iter('node') if node.get('package') == phone.P
                  for key in ('text', 'content-desc')}
        return bookmark in labels and any(sentence in (label or '') for label in labels)

    wait_for(f'passage starting with {sentence[:24]} and {bookmark}', ready)


def viewport():
    with Image.open(io.BytesIO(phone.adb('exec-out', 'screencap', '-p'))) as image:
        w, h = image.size
        area = image.crop((w // 10, h // 5, w * 9 // 10, h * 4 // 5)).convert('L')
        low, high = area.getextrema()
        if high - low < 20:
            raise SystemExit('The passage area is blank.')
        return area.tobytes()


def restart(folder, book_id, sentence, word):
    old_pid = phone.pid()
    if not old_pid:
        raise SystemExit('Reader process missing before restart.')
    phone.sh('input keyevent HOME')

    def backgrounded():
        focus = phone.front()
        return bool(focus and 'mCurrentFocus=null' not in focus and '/' in focus and phone.P not in focus)

    wait_for('the reader to enter the background', backgrounded)
    phone.sh(f'am force-stop {phone.P}')
    wait_for('the old process to stop', lambda: not phone.pid())
    # Inspect the stopped database before opening the app can change it.
    database = phone.pull(folder / 'snapshot') / 'databases/reader.db'
    _, tables = phone.rows(database)
    for table, field in [('reading_runs', 'resumeWord'), ('bookmarks', 'wordOffset')]:
        saved = [row[field] for row in tables[table].values() if row['bookId'] == book_id]
        if saved != [word]:
            raise SystemExit(f'{table} stored {saved}, expected word {word}.')
    phone.launch(0)
    choose(TITLE)
    page(sentence, 'Bookmarked')
    if not phone.pid() or phone.pid() == old_pid:
        raise SystemExit('Expected a new process.')
    phone.say(f'Passed cold restart with the bookmark and reading position at word {word}.')


def settle(quiet=8, limit=120):
    """A phone that has just started runs short of memory and closes programs. If it closes the reader as the file picker
    opens, before Android has saved the page, the chosen book leads to the home screen. No app can prevent that."""
    deadline = time.monotonic() + limit
    while time.monotonic() < deadline:
        phone.sh('logcat -b events -c')
        time.sleep(quiet)
        if 'killinfo' not in phone.sh('logcat -b events -d -s killinfo'):
            return
    phone.say(f'The phone was still closing programs after {limit} seconds.')


def main():
    phone.wake()
    settle()
    with tempfile.TemporaryDirectory() as scratch:
        folder = Path(scratch)
        book_id = import_book(folder)
        sentences = credit_rules.sentences()
        first = sentences['Dedication'][0][1]
        second = sentences['Morning'][0][1]
        page(first)
        before = viewport()
        width, height = phone.size()
        forward = (int(width * .93), int(height * .62))
        tap(forward)
        page(second)
        if before == viewport():
            raise SystemExit('The passage did not change on screen.')
        tap((forward[0], int(height * .30)))
        page(first)
        tap(forward)
        page(second)
        phone.say('Passed rendering and turns in both directions.')
        choose('Bookmark')
        page(second, 'Bookmarked')
        restart(folder, book_id, second, credit_rules.passages()[1].start)


def check_errors():
    errors = phone.crashes()
    if errors:
        raise SystemExit('Reader errors:\n' + '\n'.join(errors))


if __name__ == '__main__':
    phone.use('dev.readonmob.reader.smoke')
    if sys.argv[1:] == ['--check-errors']:
        check_errors()
    else:
        try:
            main()
        except BaseException:
            # check_errors clears the log, so keep it first.
            log = phone.MAIN / 'scripts/out/smoke-failed.logcat'
            log.write_bytes(phone.adb('logcat', '-b', 'all', '-v', 'time', '-d'))
            phone.say(f"The phone's log is in {log}")
            raise
        finally:
            check_errors()
