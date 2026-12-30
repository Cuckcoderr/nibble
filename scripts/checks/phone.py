"""What the checks share: one test phone, the invented books and the app's data. Only a turn may start these checks."""
import hashlib, io, os, re, shutil, sqlite3, subprocess, tarfile, tempfile, time
import xml.etree.ElementTree as ET
from pathlib import Path

P = 'dev.readonmob.reader'
S = os.environ.get('ANDROID_SERIAL', '')
OWNERS = not S.startswith('emulator-')  # The owner's phone. There, everything goes to the separate apps "Nibble Test A" and "B".
if OWNERS:
    if not S or os.environ.get('OWNER_SAID_YES') != '1':
        raise SystemExit('Run this through its script in scripts/. It only uses a test phone and never the owner\'s phone.')
    P += '.speedtest.a'
USER = ['--user', '0'] if OWNERS else []  # Not in another profile of the phone.
TREE = '/data/local/tmp/readonmob-screen.xml'
ACTIVITY = f'{P}/dev.readonmob.reader.MainActivity'
# The invented books and older builds are too large for Git. They stay in the main folder and every worktree reads them there.
MAIN = Path(subprocess.run(['git', 'rev-parse', '--path-format=absolute', '--git-common-dir'], capture_output=True, text=True).stdout.strip()).parent
STATE = MAIN / 'scripts/out/identity-build/books-state'


def adb(*args, timeout=240):
    return subprocess.run(['adb', '-s', S, *map(str, args)], capture_output=True, stdin=subprocess.DEVNULL, timeout=timeout).stdout


def sh(command, timeout=240):
    return adb('shell', command, timeout=timeout).decode('utf-8', 'replace').replace('\r', '').strip()


def say(*words, **how):
    print(*words, flush=True, **how)


def package_of(apk):
    tools = sorted((Path(os.environ['ANDROID_HOME']) / 'build-tools').iterdir())[-1]
    return subprocess.run([tools / 'aapt2', 'dump', 'packagename', str(apk)], capture_output=True, text=True).stdout.strip()


def only_the_copy(*apks):
    """On the owner's phone, a file with the name of the real app would replace that app. So it never gets there."""
    for apk in apks:
        if OWNERS and not re.fullmatch(r'dev\.readonmob\.reader\.speedtest\.[ab]', package_of(apk)):
            raise SystemExit(f'{apk} is {package_of(apk)} and not a test app. It does not go on the owner\'s phone.')


def use(package):
    """The app that every later command goes to."""
    global P, ACTIVITY
    P, ACTIVITY = package, f'{package}/dev.readonmob.reader.MainActivity'


def installed(apk):
    """True if the phone already has exactly this file, so nobody has to install it again."""
    path = sh(f'pm path --user 0 {P}').removeprefix('package:')
    return path.startswith('/data/app/') and sh(f'sha256sum {path}').split()[0] == hashlib.sha256(Path(apk).read_bytes()).hexdigest()


def front():
    """What is in front: "package/activity" with spaces around it. A menu of an app is a window of its own without that name, so its owner is looked up."""
    line = sh('dumpsys window | grep mCurrentFocus')
    menu = re.search(r'Window\{(\w+) u\d+ Pop-?Up ?Window', line, re.I)
    if menu:
        line += ' ' + sh(f"dumpsys window windows | grep -A3 'Window{{{menu.group(1)} ' | grep -o -m1 'package=[^ ]*'").removeprefix('package=') + '/ its menu'
    return line


def in_front():
    """Stops when another app or the lock screen is in front, so no touch ever lands in the owner's apps."""
    if OWNERS and f' {P}/' not in front():
        raise SystemExit('Another app or the lock screen is in front. The test stopped, so it touches nothing else.')


def install(apk, *flags):
    only_the_copy(apk)
    done = subprocess.run(['adb', '-s', S, 'install', '-r', '--no-incremental', *USER, *flags, str(apk)], capture_output=True, text=True, timeout=900)
    return ' '.join((done.stdout + done.stderr).split())[-160:]


def must_install(apk, *flags):
    answer = install(apk, *flags)
    if 'Success' not in answer:
        raise SystemExit(f'{apk} was not installed: {answer}')


SINCE = sh("date '+%m-%d %H:%M:%S.000'") if OWNERS else ''


def wake():
    if OWNERS:  # The owner's settings stay as they are.
        return
    # The small Android draws nothing by default.
    sh('setprop debug.hwui.drawing_enabled 1; settings put system accelerometer_rotation 0; settings put system user_rotation 0; '
       'input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; logcat -G 8M; logcat -c')


def load_books():
    """Puts the 200 invented books in the app. The debug build must be installed."""
    adb('push', STATE / 'books.tgz', '/data/local/tmp/books.tgz')
    sh(f"am force-stop {P}; chmod 644 /data/local/tmp/books.tgz; run-as {P} sh -c 'rm -rf databases shared_prefs files; gzip -dc < /data/local/tmp/books.tgz | tar xf -'")


def launch(wait=3.0):
    sh(f'am start -W -n {ACTIVITY}')
    time.sleep(wait)
    in_front()


def ahead():
    """How far /proc/uptime runs ahead of the clock of the frames, in ms. Only /proc/uptime counts the time the phone slept."""
    text = sh('cat /proc/uptime; log -t ROMCLOCK now; sleep .2; logcat -d -v monotonic -s ROMCLOCK | tail -1')
    return max(0, float(text.split()[0]) * 1000 - float(re.match(r'\s*(\d+\.\d+)', text.splitlines()[-1]).group(1)) * 1000)  # Below 0 is only the few ms between the two commands.


def pid():
    return sh(f'pidof {P}')


def crashes():
    """The first lines of every crash or freeze since the last look."""
    if OWNERS:  # Other apps write there too. Their lines are not read into a file, and nothing is cleared.
        text = sh(f"logcat -d -b crash -v brief -T '{SINCE}' | grep -A 12 'Process: dev.readonmob.reader.speedtest'")
        return [line[:200] for line in text.splitlines()[:14]]
    text = sh('logcat -d -v brief -s AndroidRuntime:E ReadOnMob:E ActivityManager:E; logcat -c')
    lines = [re.sub(r'^E/\w+ *\( *\d+\): ', '', line) for line in text.splitlines() if not line.startswith('-----')]
    found, known = [], set()
    for at, line in enumerate(lines):  # Android's own messages stand between them. Each different crash of the app counts once.
        if f'ANR in {P}' in line:
            found += lines[at:at + 6]
        elif line.startswith(f'Process: {P},'):
            block = lines[at + 1:at + 60]
            block = block[:next((i for i, l in enumerate(block) if l.startswith('FATAL EXCEPTION')), None)]
            mine = next((l.strip() for l in block if 'dev.readonmob' in l), '')
            if (block[0], mine) not in known:
                known.add((block[0], mine))
                found += [block[0], *(l for l in block[1:] if 'dev.readonmob' in l or l.startswith('Caused by'))][:12] + block[1:5]
    return found or [line for line in text.splitlines() if 'ReadOnMob' in line][:14]


def screen():
    for _ in range(4):
        in_front()
        sh(f'uiautomator dump {TREE}')
        text = adb('exec-out', f'cat {TREE}; rm -f {TREE}').decode('utf-8', 'replace')
        if '<?xml' in text:
            return ET.fromstring(text[text.index('<?xml'):])
        time.sleep(1)
    raise SystemExit('The phone gave no screen tree.')


def spot(words, tree=None):
    """The middle of the first thing on the screen whose name starts with these words."""
    for node in (tree if tree is not None else screen()).iter('node'):
        name = node.get('content-desc') or node.get('text') or ''
        if name.lower().startswith(words.lower()):
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds')))
            return (x1 + x2) // 2, (y1 + y2) // 2


def tap(words, wait=1.2):
    tree = screen()
    at = spot(words, tree)
    if not at:
        names = dict.fromkeys((n.get('content-desc') or n.get('text') or '')[:30] for n in tree.iter('node') if n.get('package') == P)
        raise SystemExit(f'Not on the screen: {words}. There is: ' + ' / '.join(name for name in names if name)[:400])
    in_front()
    sh(f'input tap {at[0]} {at[1]}')
    time.sleep(wait)


def size():
    return tuple(map(int, re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1]))


def pull(folder=None):
    """The app's databases and settings, copied to a folder. Needs the debug build."""
    out = Path(folder or tempfile.mkdtemp(prefix='readonmob-'))
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    data = adb('exec-out', f'run-as {P} tar cf - databases shared_prefs')
    tarfile.open(fileobj=io.BytesIO(data)).extractall(out, filter='data')
    return out


def rows(database):
    """The version and every row of a database, by table and key. Fails if the file or a link between rows is broken."""
    con = sqlite3.connect(database)
    con.row_factory = sqlite3.Row
    assert con.execute('pragma integrity_check').fetchone()[0] == 'ok', 'The database file is broken.'
    assert not con.execute('pragma foreign_key_check').fetchall(), 'A row points to a row that is gone.'
    version, tables = con.execute('pragma user_version').fetchone()[0], {}
    for (table,) in con.execute("select name from sqlite_master where type='table'").fetchall():
        if table.startswith('sqlite_') or table in ('android_metadata', 'room_master_table'):
            continue
        keys = [column[1] for column in con.execute(f'pragma table_info(`{table}`)') if column[5]]
        tables[table] = {tuple(row[key] for key in keys): dict(row) for row in con.execute(f'select * from `{table}`')}
    con.close()
    return version, tables


def lost(old, new):
    """Every old row must still be there with every old value. Returns what is not, the values compared, and the new rows."""
    problems, compared, extra = [], 0, {}
    for table, old_rows in old.items():
        if table not in new:
            problems.append(f'{table}: the table is gone, {len(old_rows)} rows')
            continue
        for key, row in old_rows.items():
            now = new[table].get(key)
            if now is None:
                problems.append(f'{table} {key}: the row is gone')
                continue
            for column, value in row.items():
                if column not in now:
                    note = f'{table}.{column}: the column is gone'
                    if note not in problems:
                        problems.append(note)
                    continue
                compared += 1
                if now[column] != value:
                    problems.append(f'{table}.{column}: {str(value)[:40]!r} became {str(now[column])[:40]!r}')
    for table in new:
        more = len(new[table]) - len(old.get(table, {}))
        if more:
            extra[table] = more
    return problems, compared, extra
