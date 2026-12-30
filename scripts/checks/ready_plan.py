"""List merge checks for paths read from stdin. The first field is the check."""
import re
import sys

ASSETS = 'android/app/src/main/assets/'
checks = {}


def choose(path):
    # Every merge check runs all PC tests, so a change of one needs nothing on a phone.
    # A text file among the app's assets is a part of the app, not a document.
    if path.endswith('.md') and not path.startswith(ASSETS) or path.startswith('android/app/src/test/'):
        return
    # Nothing on this PC uses the settings of GitHub.
    if path.startswith('.github/'):
        return
    # A changed test cannot change the app, so the long checks of the app are not needed.
    test = re.match(r'android/app/src/(sharedTest|androidTest)/(?:java/dev/readonmob/reader/([a-z]+)/)?', path)
    if test:
        checks.setdefault('package-' + test[2] if test[1] == 'androidTest' and test[2] else 'all-phone', path)
        if 'Pictures' in path:
            checks.setdefault('pictures', path)
        return
    match = re.fullmatch(r'android/app/src/main/java/dev/readonmob/reader/([a-z]+)/.+\.kt', path)
    package = match[1] if match else ''
    if package in ('data', 'backup', 'appearance', 'library', 'lookup', 'notes', 'profile', 'text', 'epub'):
        checks.setdefault('package-' + package, path)
        if package in ('data', 'backup') or re.search('Migration|Database|Dao|Backup|Entit', path):
            checks.setdefault('upgrade', path)
            checks.setdefault('package-backup', path)
        if package in ('text', 'epub', 'data') or re.search('Credit|ReadingRecord', path):
            checks.setdefault('credit', path)
        if package not in ('data', 'epub') or re.search('Screen|Style|Dialog|Sheet|View|Theme|Color', path):
            checks.setdefault('pictures', path)
    elif path.startswith('android/app/schemas/'):
        for part in ('upgrade', 'package-data', 'package-backup', 'credit'):
            checks.setdefault(part, path)
    elif path.startswith('android/app/src/main/res/'):
        for part in ('pictures', 'all-phone'):
            checks.setdefault(part, path)
    elif path.startswith('android/'):
        # A shared file can change any screen. A build file or the manifest can also change how an update installs.
        # The hunt takes over an hour, so only the full check runs it, when the owner asks.
        for part in ('all-phone', 'pictures', 'credit') if path.endswith('.kt') else ('all-phone', 'pictures', 'credit', 'upgrade'):
            checks.setdefault(part, 'shared or unknown file ' + path)
    elif path.startswith('scripts/'):
        # A script cannot change the app. Run the phone tests, and the check that the script belongs to.
        checks.setdefault('all-phone', path)
        for part in ('pictures', 'upgrade', 'credit'):
            if part in path:
                checks.setdefault(part, path)


for line in sys.stdin:
    choose(line.rstrip('\n'))
for check, why in checks.items():
    print(check, why)
