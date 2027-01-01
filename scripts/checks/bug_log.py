"""Keeps the bug log going for hours without any help. usage: bug_log.py run|report|status FOLDER (scripts/tools/bug-log.sh starts it)

It gives one round after another to the emulators and to the owner's phone. When a round breaks off, for example because an
emulator crashed, it starts the phone again and the round goes on after its last step. Everything it knows is in FOLDER, so a new
start of this program after a power cut goes on too. It needs no internet, no build and no AI."""
import ctypes, json, msvcrt, os, re, shutil, subprocess, sys, threading, time
from pathlib import Path

command, home = sys.argv[1], Path(sys.argv[2]).resolve()
ROOT = Path(__file__).resolve().parents[2]
CHECKS = 'scripts/checks'
APKS = ROOT / 'scripts/out/apks'
STOP, HAVE_TO_WAIT = home / 'stop', 15
FIXED = ['upright', 'side', 'largest-text', 'hunt-stops-11', 'random-1', 'no-books', 'forgets-screens', 'narrow', 'dark-left-hand', 'hunt-read-12',
         'side-largest-text', 'no-animations', 'large-text', 'cream', 'german', 'right-to-left', 'tablet']
HIDDEN = subprocess.CREATE_NO_WINDOW
LEVELS = {'sure': 'Wrong for every reader', 'likely': 'Probably wrong', 'look': 'For a person to judge'}
guard = threading.Lock()


def write(path, text):
    """In one move, so a stop in the middle never leaves half a file."""
    part = path.with_suffix(path.suffix + '.part')
    part.write_text(text, encoding='utf-8', newline='\n')
    for _ in range(20):
        try:
            return os.replace(part, path)
        except PermissionError:  # Somebody reads the old file at this moment.
            time.sleep(.3)


def say(*words):
    line = time.strftime('%d.%m. %H:%M:%S ') + ' '.join(map(str, words))
    print(line, flush=True)
    with guard, open(home / 'log.txt', 'a', encoding='utf-8') as file:
        file.write(line + '\n')


def lines_of(name):
    path, found = home / name / 'steps.jsonl', []
    if path.is_file():
        for line in path.read_bytes().splitlines():
            try:
                found.append(json.loads(line))
            except ValueError:  # Cut off by a stop.
                pass
    return found


def add_line(name, **line):
    (home / name).mkdir(parents=True, exist_ok=True)
    with open(home / name / 'steps.jsonl', 'ab') as file:
        file.write(b'\n' + json.dumps(dict(line, at=time.strftime('%Y-%m-%d %H:%M:%S'))).encode() + b'\n')


def progress(name):
    return sum(line['t'] in ('end', 'checked', 'chunk', 'skip') for line in lines_of(name))


def is_done(name):
    return any(line['t'] == 'done' for line in lines_of(name))


# ---- The plan ------------------------------------------------------------------------------------------------------------
def rounds(on_phone):
    if on_phone:
        yield from ('phone-walk', 'phone-side', 'phone-side-rest', 'phone-long-1')
    else:
        # Full checks have already run both hunt conditions.
        yield from (name for name in FIXED if command != 'after-hunt' or not name.startswith('hunt-'))
        yield 'long-1'


busy = set()


def next_round(on_phone):
    with guard:
        for name in rounds(on_phone):
            if name not in busy and not is_done(name):
                busy.add(name)
                return name


# ---- Phones --------------------------------------------------------------------------------------------------------------
def quiet(*args, timeout=40):
    try:
        return subprocess.run(args, capture_output=True, stdin=subprocess.DEVNULL, timeout=timeout, creationflags=HIDDEN).stdout.decode('utf-8', 'replace')
    except (subprocess.TimeoutExpired, OSError):
        return ''


def phone_is_free():
    """True if the owner's phone is connected and unlocked and shows the test app or the home screen."""
    names = [line.split('\t')[0] for line in quiet('adb', 'devices').splitlines() if line.strip().endswith('\tdevice') and not line.startswith('emulator-')]
    if len(names) != 1:
        return False
    front = quiet('adb', '-s', names[0], 'shell', 'dumpsys window | grep mCurrentFocus')
    menu = re.search(r'Window\{(\w+) u\d+ Pop-?Up ?Window', front, re.I)
    if menu:  # A menu is a window of its own. It counts only if the test app opened it.
        return 'package=dev.readonmob.reader.speedtest.a ' in quiet('adb', '-s', names[0], 'shell', f"dumpsys window windows | grep -A3 'Window{{{menu.group(1)} '")
    return bool(re.search(r'dev\.readonmob\.reader\.speedtest\.a/|launcher', front, re.I))


def end_emulator(port, plan):
    """Ends a small emulator that hangs. turn.sh started it: nobody else uses this phone with these words on this port."""
    if plan.get('cloud'):  # The next cloud turn stops the old phone on its port before it starts a new one.
        return
    say(f'Ending the emulator on port {port} by force.')
    quiet('powershell', '-NoProfile', '-Command', "Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(qemu-system|emulator)' -and "
          f"$_.CommandLine -match 'Small_Test' -and $_.CommandLine -match '-port {port}\\b' -and $_.CommandLine -match '-read-only' }} | "
          'ForEach-Object { Stop-Process -Id $_.ProcessId -Force }')


def end_old_walkers():
    """If this program was cut off alone, its last turns still run or wait. They end first."""
    quiet('powershell', '-NoProfile', '-Command', "Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(bash|python)' -and "
          f"$_.CommandLine -match 'bug_walk\\.py' -and $_.CommandLine -match '{re.escape(home.relative_to(ROOT).as_posix())}/' }} | ForEach-Object {{ Stop-Process -Id $_.ProcessId -Force }}")
    time.sleep(8)


def run_round(name, on_phone, plan):
    """One start of a round in its own turn. Returns the code of bug_walk.py, or another number if the turn itself failed."""
    folder = home / name
    folder.mkdir(parents=True, exist_ok=True)
    apk = plan['app']
    place = f'{home.relative_to(ROOT).as_posix()}/{name}'
    if name.startswith('hunt-'):
        _, kind, seed = name.split('-')
        (ROOT / 'scripts/out/hunt' / apk).mkdir(parents=True, exist_ok=True)
        what = [f'{CHECKS}/hunt.py', kind, seed, f'scripts/out/apks/{apk}-app.apk']
    else:
        what = [f'{CHECKS}/bug_walk.py', name, place, f'scripts/out/apks/{apk}{"-a-release" if on_phone else "-app"}.apk']
    log, began = folder / 'run.log', time.time()
    start_of_log = log.stat().st_size if log.is_file() else 0
    with open(log, 'ab') as file:
        turn = subprocess.Popen([plan['bash'], 'scripts/turn.sh', 'phone' if on_phone else 'cloud' if plan.get('cloud') else 'test', 'python', '-X', 'utf8', *what],
                                cwd=ROOT, stdout=file, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, creationflags=HIDDEN)
    while turn.poll() is None:
        time.sleep(5)
        last = max(p.stat().st_mtime for p in (log, folder / 'steps.jsonl') if p.is_file())
        if time.time() - max(last, began) > (45 if name.startswith('hunt-') else 20) * 60:
            say(name, 'does not move. Its turn is ended by force.')
            quiet('taskkill', '/PID', str(turn.pid), '/T', '/F')
            ports = [line['serial'][-4:] for line in lines_of(name) if line['t'] == 'start' and line['serial'].startswith('emulator-')]
            ports and end_emulator(ports[-1], plan)
            break
    text = log.read_bytes()[start_of_log:].decode('utf-8', 'replace')
    if 'An emulator that this script did not start is running' in text:  # Left behind by a turn that was cut off.
        for port in (5556, 5558):
            lock = ROOT / '.git' / f'readonmob-port-{port}'
            if not lock.exists():
                end_emulator(port, plan)
    if name.startswith('hunt-') and re.search(r'^RESULT', text, re.M):
        if not re.search(r'^RESULT .* faults: 0$', text, re.M):
            add_line(name, t='failed')
        add_line(name, t='done')
        return 0
    return turn.poll() if turn.poll() is not None else 9


def keep_busy(on_phone, plan):
    """One line of work: takes round after round and starts each again until it is finished."""
    who = 'Phone' if on_phone else 'Cloud phone' if plan.get('cloud') else 'Emulator'
    while not STOP.exists():
        name = next_round(on_phone)
        if name is None:
            return
        useless = 0
        while not STOP.exists() and not is_done(name):
            if on_phone:
                told = False
                while not STOP.exists() and not (phone_is_free() and (time.sleep(HAVE_TO_WAIT) or phone_is_free())):
                    if not told:
                        say('Phone: waiting. It must be connected and unlocked, with the test app or the home screen in front.')
                        told = True
                    time.sleep(45)
                if STOP.exists():
                    break
            before = progress(name)
            say(f'{who}: {name} {"goes on after step" if before else "starts"}', before or '')
            code = run_round(name, on_phone, plan)
            before_turn = home / name / 'rotation-before.txt'
            if before_turn.is_file():  # Also when the round was cut off. Without a phone, nothing happens.
                quiet('adb', '-d', 'shell', f'settings put system user_rotation {before_turn.read_text().strip()}')
            after = progress(name)
            if is_done(name):
                say(f'{who}: {name} is finished after {after} steps.')
                break
            useless = 0 if after > before else useless + 1
            say(f'{who}: {name} broke off with {code} at step {after}. It goes on there.')
            if useless >= 3:
                say(f'{name} made no progress after two restarts.')
                add_line(name, t='gave-up')
                break
            for _ in range(min(300, 10 * 2 ** useless) // 5):
                if STOP.exists():
                    break
                time.sleep(5)
        with guard:
            if is_done(name):
                busy.discard(name)


# ---- What a person reads -------------------------------------------------------------------------------------------------
def report():
    """All findings of all rounds in one list, each once, the surest first. judged.json says what became of the ones already looked at."""
    judged = json.loads((home / 'judged.json').read_text(encoding='utf-8')) if (home / 'judged.json').is_file() else {}
    all_found, facts = {}, []
    for folder in sorted(p for p in home.iterdir() if p.is_dir()):
        lines = lines_of(folder.name)
        facts.append((folder.name, sum(l['t'] == 'end' for l in lines) or sum(l['t'] == 'chunk' for l in lines), sum(l['t'] == 'page' for l in lines),
                      sum(l['t'] == 'start' for l in lines), any(l['t'] == 'done' for l in lines)))
        for line in lines:
            if line['t'] == 'find':
                seen = all_found.setdefault(line['id'], dict(line, rounds=[], folder=folder.name))
                if folder.name not in seen['rounds']:
                    seen['rounds'].append(folder.name)
        if folder.name.startswith('hunt-') and (folder / 'run.log').is_file():
            text = (folder / 'run.log').read_text(encoding='utf-8', errors='replace')
            for number, fault in enumerate(dict.fromkeys(re.findall(r'^FAULT (.*(?:\n      .*)*)', text, re.M))):
                all_found[f'{folder.name}-{number}'] = dict(id=f'{folder.name}-{number}', level='sure', what='The search for unknown faults', detail=' '.join(fault.split())[:400],
                                                            page='', picture='', way=[], more=[], rounds=[folder.name], folder=folder.name)
    text = ['# Bug log', '', f'Written on {time.strftime("%d.%m.%Y at %H:%M")}. The program writes this file. Notes go into judged.json.', '']
    waiting = [f for f in all_found.values() if f['id'] not in judged]
    for level, title in LEVELS.items():
        group = [f for f in waiting if f['level'] == level]
        text += [f'## {title}: {len(group)}', '']
        for what in sorted({f['what'] for f in group}):
            same = sorted((f for f in group if f['what'] == what), key=lambda f: -len(f['rounds']))
            text += [f'### {what}: {len(same)}', '']
            for f in same:
                picture = f' [picture]({f["folder"]}/{f["picture"]})' if f['picture'] else ''
                text += [f'- `{f["id"]}` {f["detail"]} **Page:** {f["page"]}. **Rounds:** {", ".join(f["rounds"])}.{picture}']
                if level == 'sure':
                    text += [f'  - {step}' for step in f['way']] + ['  - `' + m.replace('`', "'") + '`' for m in f['more'][:6]]
            text += ['']
    text += [f'## Already judged: {len(all_found) - len(waiting)}', ''] + [f'- `{i}` {all_found[i]["what"]}: {all_found[i]["detail"][:100]} → {words}' for i, words in judged.items() if i in all_found]
    text += ['', '## Rounds', '', '| Round | Steps | Pages | Starts | Finished |', '| --- | --- | --- | --- | --- |'] + [f'| {n} | {s} | {p} | {t} | {"yes" if d else "not yet"} |' for n, s, p, t, d in facts]
    write(home / 'findings.md', '\n'.join(text) + '\n')
    counts = ', '.join(f'{sum(f["level"] == level for f in waiting)} {level}' for level in LEVELS)
    status = f'{time.strftime("%d.%m. %H:%M")} | {sum(f[1] for f in facts)} steps in {len(facts)} rounds, {sum(f[4] for f in facts)} finished | new notes: {counts}'
    write(home / 'status.txt', status + '\n')
    return status


def run():
    lock = open(home / 'lock', 'w')
    try:
        msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)  # Windows opens it again when this program ends in any way.
    except OSError:
        print('The bug log is already running.')
        raise SystemExit(1)
    plan = json.loads((home / 'plan.json').read_text(encoding='utf-8'))
    STOP.unlink(missing_ok=True)
    if command == 'run' and any(home.glob('*/steps.jsonl')):
        end_old_walkers()
    say(f'The bug log runs with {plan["app"]}, {plan["emulators"]} {"cloud phones" if plan.get("cloud") else "emulators"}{f", {plan['pc']} on this PC" if plan.get("pc") else ""}{" and the phone" if plan["phone"] else ""}. {plan["minutes"] / 60:.1f} hours are left.')
    # Cloud phones and emulators of this PC can share the rounds. Each worker knows where its own phone is.
    places = [(False, plan)] * plan['emulators'] + [(False, dict(plan, cloud=False))] * plan.get('pc', 0) + [(True, plan)] * plan['phone']
    team = [threading.Thread(target=keep_busy, args=place, daemon=True) for place in places]
    for worker in team:
        worker.start()
        time.sleep(2)
    while plan['minutes'] > 0 and not STOP.exists() and any(w.is_alive() for w in team):
        ctypes.windll.kernel32.SetThreadExecutionState(0x80000001)  # The PC does not go to sleep while this program runs.
        for _ in range(12):
            if STOP.exists() or not any(w.is_alive() for w in team):
                break
            time.sleep(5)
        plan['minutes'] -= 1
        write(home / 'plan.json', json.dumps(plan, indent=1))
        if plan['minutes'] % 3 == 0:
            try:
                report()
            except OSError as error:
                say('The list was not written this time:', error)
    STOP.touch()
    say('Stopping after the running steps.')
    for worker in team:
        worker.join(timeout=600)
    say('The bug log ended.', report())
    STOP.unlink(missing_ok=True)

    expected = [name for phone in (False, True) if (plan['phone'] if phone else plan['emulators'] + plan.get('pc', 0)) for name in rounds(phone)]
    missing = [name for name in expected if not is_done(name)]
    if missing:
        say('Incomplete:', ', '.join(missing))
    if command in ('check', 'after-hunt'):
        raise SystemExit(bool(missing or not expected or any(
            line['t'] == 'failed' or line['t'] == 'find' and line['level'] == 'sure' for name in expected for line in lines_of(name))))


if command in ('run', 'check', 'after-hunt'):
    run()
else:
    print(report())
