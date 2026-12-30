"""Compare the old and new build in the same round on the same device."""
import json, os, statistics as st, sys
from pathlib import Path


def verdict(pairs, points=False):
    # Keep the old noise floors, but require both rounds to clear them independently.
    if len(pairs) != 2:
        return 'INCOMPLETE'
    votes = []
    for before, after in pairs:
        delta = after - before
        limit = 1 if points else max(.3, .04 * abs(before))
        votes.append(1 if delta > limit else -1 if delta < -limit else 0)
    if votes == [1, 1]:
        return 'SLOWER'
    if votes == [-1, -1]:
        return 'better'
    return 'unclear' if min(votes) < 0 < max(votes) else 'same'


def main():
    olds, new, places = sys.argv[1], sys.argv[2], sys.argv[3:]
    data = {}
    for place in places:
        file = Path('scripts/out/speed') / (olds.replace(',', '-') + (f'-{new}' if new else '')) / f'{place}.json'
        if file.is_file():
            data[place] = json.loads(file.read_text())
        else:
            print(f'{place} gave no numbers.')
    if not data:
        raise SystemExit(2)

    if ',' in olds:  # Several older builds were measured together. Each gets its own table.
        old = os.environ['OLD']
    else:
        old = olds

    if not new:  # One build has nothing to compare with. Its numbers only show what is slow.
        for place, numbers in data.items():
            print(place)
            for what, values in numbers[old].items():
                print(f'  {what:58}{st.median(values):10.1f}')
        print('RESULT score', old, 'slower: nothing to compare')
        sys.exit(len(data) < len(places))

    failed, retry = len(data) != len(places), set()
    for place, numbers in data.items():
        print(place, old, 'to', new)
        path = file.parent / f'{place}.groups.json'
        groups = json.loads(path.read_text()) if path.exists() else {}
        before, after = numbers[old], numbers[new]
        if place.endswith('-retry'):
            original = json.loads((file.parent / f'{place.removesuffix("-retry")}.json').read_text())
            for key, a in original[old].items():
                b = original[new].get(key, [])
                if verdict(list(zip(a, b)), '%' in key) == 'unclear' and (key not in before or key not in after):
                    print(key, 'INCOMPLETE on retry')
                    failed = True
        if not before or not after:
            print('INCOMPLETE: no measurements')
            failed = True
        for key in dict.fromkeys([*before, *after]):
            a, b = before.get(key, []), after.get(key, [])
            if not a and len(b) == 2:
                print(key, 'new', st.median(b))
                continue
            result = verdict(list(zip(a, b)), '%' in key) if len(a) == len(b) else 'INCOMPLETE'
            print(f'{key:58} {a} to {b} {result}')
            if result == 'unclear' and key in groups:
                retry.add(groups[key])
            elif result not in ('same', 'better'):
                failed = True
    for group in sorted(retry):
        print('RETRY', group)
    print('RESULT score', old, new, 'failed' if failed else 'unclear' if retry else 'complete')
    return 1 if failed else 3 if retry else 0


if __name__ == '__main__':
    sys.exit(main())
