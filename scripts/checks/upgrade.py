"""Upgrades invented data of older versions to a new build and compares every saved value. usage: upgrade.py versions|stops|installs LIST OLD_DATA NEW.apk (see scripts/ready.sh)"""
import json, os, re, subprocess, sys, tarfile, time
from phone import *

kind, versions, data, new_app = sys.argv[1], [int(n) for n in sys.argv[2].split(',')], Path(sys.argv[3]), sys.argv[4]
last = max(int(p.stem) for p in Path('android/app/schemas/dev.readonmob.reader.data.ReaderDatabase').glob('*.json'))
old_app, out, bad = STATE / 'books-app.apk', Path(f'scripts/out/upgrade/{kind}-{versions[0]}'), 0
# What an upgrade changes on purpose. Version 1 held comics. From version 9 an unfinished page keeps its section inside its own text.
ON_PURPOSE = {1: ('read_comic_pages', 'books.comicPageCount', 'reading_runs.resumePageIndex', 'notes.pageIndex')}
DRAFTS = ('writing_drafts.sectionId:',)
SETTINGS = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="reading_font">atkinson</string><int name="font_size" value="29" /><boolean name="dark" value="true" /><int name="word_limit" value="65" /><string name="a_later_key">kept</string></map>"""
CHOSEN = ('"font_size" value="29"', '"word_limit" value="65"', '"dark" value="true"', 'a_later_key')


def fault(*words):
    global bad
    bad += 1
    say('FAULT', *words)


def put(version, settings, files=False):
    sh(f'am force-stop {P}')
    pack = out / 'put.tar'
    pack.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(pack, 'w') as tar:
        def add(name, content):
            info = tarfile.TarInfo(name)
            info.size, info.mode = len(content), 0o600
            tar.addfile(info, io.BytesIO(content))
        for name in ('databases', 'shared_prefs'):
            info = tarfile.TarInfo(name)
            info.type, info.mode = tarfile.DIRTYPE, 0o771
            tar.addfile(info)
        add('databases/reader.db', (data / f'v{version}/reader.db').read_bytes())
        if settings:
            add('shared_prefs/reader_settings.xml', settings.encode())
    adb('push', pack, '/data/local/tmp/put.tar')
    sh(f"chmod 644 /data/local/tmp/put.tar; run-as {P} sh -c 'rm -rf databases shared_prefs; tar xf - < /data/local/tmp/put.tar'")


def saved(name):
    sh(f'am force-stop {P}')
    folder = pull(out / name)
    return folder, rows(folder / 'databases/reader.db')


def allowed(version):
    changes = ON_PURPOSE.get(version, ()) + (DRAFTS if version < 9 else ())
    if version < 13 <= last:
        # MIGRATION_12_13 retired badges and decorations. Check every surviving journal value.
        changes += tuple(f'{table}: the table is gone,' for table in (
            'earned_badges', 'journal_appearance', 'journal_stickers', 'journal_book_stickers',
        ))
        changes += tuple(f'journal_books.{column}: the column is gone' for column in (
            'edge', 'font', 'paper', 'stamp',
        ))
    return changes


def judge(name, version, base):
    """Compares what the phone holds now with the data from before the upgrade."""
    _, (now, tables) = saved('now')
    problems, compared, extra = lost(base, tables)
    problems = [p for p in problems if not p.startswith(allowed(version) or ('-',))]
    if now != last:
        problems.append(f'The database is at version {now} and not {last}.')
    if problems:
        fault(name, *('\n      ' + p for p in problems[:8]))
    else:
        say('good', name, f'| {compared} saved values the same | new rows {extra}')
    return tables


wake()
sh('settings put global package_verifier_enable 0')
say('Android', sh('getprop ro.build.version.release'), 'to database version', last)
if kind == 'versions':
    must_install(old_app, '-d')
    load_books()
    files = f"run-as {P} sh -c 'find files/library/books -type f | sort | head -400 | xargs sha256sum'"
    before = sh(files)
    for version in versions:
        must_install(old_app, '-d')
        chosen = SETTINGS if version % 2 else None
        put(version, chosen)
        base = rows(data / f'v{version}/reader.db')[1]
        must_install(new_app)
        launch(5)
        if not pid() or crashes():
            fault(f'Version {version}: the app does not stay open after the upgrade.')
        after = judge(f'version {version}', version, base)
        if sh(files) != before:
            fault('A book file changed.')
        settings = (out / 'now/shared_prefs/reader_settings.xml').read_text(encoding='utf-8')
        # A reader who never changed a setting keeps the page of version 1.3.0, whose text size was 20.
        if not all(part in settings for part in (CHOSEN if chosen else ('"font_size" value="20"',))):
            fault(f'Version {version}: the reading settings changed.')
        launch(3)
        problems, _, _ = lost(after, saved('again')[1][1])
        if problems:
            fault(f'Version {version}: opening again changed saved data:', problems[:4])
elif kind == 'stops':  # The upgrade is cut off at many moments. Then everything is old or everything is new, never half.
    must_install(new_app)
    ended = 0
    for version in versions:
        base = rows(data / f'v{version}/reader.db')[1]
        for wait in (.2, .4, .6, .8, .9, 1.0, 1.1, 1.3, 1.7, 2.4):
            put(version, SETTINGS)
            sh(f'am start -n {P}/.MainActivity >/dev/null; sleep {wait}; am force-stop {P}')
            _, (now, middle) = saved('stopped')
            problems = [p for p in lost(base, middle)[0] if now == version or not p.startswith(allowed(version) or ('-',))]
            if now not in (version, last) or problems:
                fault(f'Stopped after {wait} s: half an upgrade, version {now}', problems[:4])
            ended += now == last
            launch(3)
            judge(f'version {version}, stopped after {wait} s at version {now}, then opened', version, base)
    say(ended, 'stops came after the upgrade had ended.')
else:  # A broken app file, installs cut off halfway, trying again, and the older app over the newer data.
    version = versions[0]
    base = rows(data / f'v{version}/reader.db')[1]
    must_install(old_app, '-d')
    put(version, SETTINGS)
    broken = out / 'broken.apk'
    broken.write_bytes(Path(new_app).read_bytes()[:30_000_000])
    if 'Success' in install(broken):
        fault('A broken app file was installed.')
    broken.unlink()
    for wait in (.3, .8, 1.5):
        job = subprocess.Popen(['adb', '-s', S, 'install', '-r', new_app], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(wait)
        job.kill()
        job.wait()
        time.sleep(2)
        if lost(base, saved('halfway')[1][1])[0]:
            fault(f'An install cut off after {wait} s changed saved data.')
    must_install(new_app)
    must_install(new_app)
    launch(5)
    judge('installed again after four failed tries', version, base)
    if 'Success' in install(old_app):  # Android allows this only while both have the same version code.
        launch(4)
        crashes()
        say('note: the older app can replace the newer one. It opens:', bool(pid()))
        must_install(new_app)
        launch(5)
        judge('back to the newer app', version, base)
say('RESULT upgrade', kind, sys.argv[2], 'faults:', bad)
sys.exit(bool(bad))
