"""The rules for read passages and reading time, written again from docs/01-screens-and-flows.md and docs/02-analytics-and-badge-signals.md.
credit.py compares the app with them. They are not copied from the app, so a fault in the app does not hide here too."""
import random, zipfile

LIMIT = 50  # Words in a passage, as the app starts.
LEAST, MOST = 35, 55  # Below LEAST, the next whole sentence may bring the passage up to MOST.

SHOWN = 95  # Words of the longest passage that Medium_Phone shows with a new app's settings. Only shown words count. Every other passage fits.

# The words of each sentence. A number in brackets is a heading. Each chapter gives passages of very different length.
CHAPTERS = {
    'Dedication': [6],
    'Morning': [4, 60, 9, 58, 14, 56, 20, 15, 30, 20, 25, 9, 21, 75, 22, 20, 16, 52, 40, 7, 90],
    'Noon': [12, 57, 27, 54, 8, 66, 18, 17, 33, 48, 5, 71, 45, 3, 80, 24, 60, 38, 51],
    'Evening': [31, 4, 62, 10, 59, 44, [4], 63, 19, 55, 50, 6, 73, 28, 7, 36, 53, 11, 61, 47],
    'Night': [190, 13, 58, 41, 26, 70, 9, 52, 34, 49, 15, 65, 37, 56, 21, 54, 46, 5, 68, 43],
}
VOCABULARY = ('amber bright calm dawn early field garden harbor island journey kettle lantern meadow narrow orchard pebble quiet river silver '
              'timber under valley window yellow after before slowly gently always never often maybe above below beside along people children '
              'sailors walked waited carried opened closed followed answered remembered watched listened crossed the a and with over into from').split()


def sentences():
    """The chapters as lists of (is it a heading, text). The same book every time."""
    chance = random.Random(7)
    return {name: [(isinstance(size, list), ' '.join(chance.choice(VOCABULARY) for _ in range(size[0] if isinstance(size, list) else size)).capitalize())
                   for size in sizes] for name, sizes in CHAPTERS.items()}


def write_book(path, title):
    page = '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{0}</title></head><body>{1}</body></html>'
    names = list(CHAPTERS)
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as book:
        def put(name, text, how=None):  # A fixed date, so the file and its SHA-256 stay the same.
            book.writestr(zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)), text, how)
        put('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
        put('META-INF/container.xml', '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
            '<rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        put('book.opf', '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
            f'<dc:identifier id="id">credit-check</dc:identifier><dc:title>{title}</dc:title><dc:creator>Test Author</dc:creator><dc:language>en</dc:language></metadata><manifest>'
            '<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>'
            + ''.join(f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(len(names)))
            + '</manifest><spine>' + ''.join(f'<itemref idref="c{i}"/>' for i in range(len(names))) + '</spine></package>')
        put('nav.xhtml', '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><ol>'
            + ''.join(f'<li><a href="c{i}.xhtml">{name}</a></li>' for i, name in enumerate(names)) + '</ol></nav></body></html>')
        for i, (name, parts) in enumerate(sentences().items()):
            body, open_paragraph = '', False
            for heading, text in parts:
                if heading:
                    body += ('</p>' if open_paragraph else '') + f'<h2>{text}</h2>'
                    open_paragraph = False
                else:
                    body += ('' if open_paragraph else '<p>') + text + '. '
                    open_paragraph = True
            put(f'c{i}.xhtml', page.format(name, body + ('</p>' if open_paragraph else '')))


class Passage:
    def __init__(self, start, end, chapter, structural):
        self.start, self.end, self.chapter, self.structural = start, end, chapter, structural
        self.words = end - start


def passages(limit=LIMIT, least=LEAST, most=MOST):
    """Whole sentences in order. A passage ends at a chapter, before a heading that follows prose, and where the next sentence does not fit."""
    found, word = [], 0
    for name, sizes in CHAPTERS.items():
        start, only_headings = word, True
        for size in sizes:
            heading = isinstance(size, list)
            size = size[0] if heading else size
            have = word - start
            fits = have + size <= limit or (have < least and have + size <= most and size <= limit)
            if have and (not fits or heading and not only_headings):
                found.append(Passage(start, word, name, only_headings or name == 'Dedication'))
                start, only_headings = word, True
            word += size
            only_headings = only_headings and heading
        found.append(Passage(start, word, name, only_headings or name == 'Dedication'))
    return found


class Reader:
    """What the app should have saved after the visits. Times are in seconds."""

    def __init__(self, pace=240.0):
        self.pace, self.words, self.run_time, self.day_time, self.day_words, self.waiting = pace, set(), 0.0, 0.0, 0, []

    def rule(self, passage):
        """The new words, the time that makes them read, the time below which it is a skip, and the time after which nobody reads."""
        shown = range(passage.start, min(passage.end, passage.start + SHOWN))
        new = [w for w in shown if w not in self.words]
        count = len(new) or len(shown)
        expected = count * 60 / self.pace
        floor = 0 if passage.structural else 1.0 if count < 10 else 1.5
        return new, count, max(.55 * expected, floor), min(2.0, .25 * expected), max(60.0, 4 * expected)

    def visit(self, passage, seconds, forward=True, learns=True):
        new, count, read, skip, idle = self.rule(passage)
        shown = new or list(range(passage.start, min(passage.end, passage.start + SHOWN)))
        if seconds > idle:
            kind, self.waiting = 'idle', []
        elif seconds >= read:
            kind = 'read'
            self.run_time += seconds
            self.day_time += seconds
            for one in self.waiting:  # One earlier passage that was almost long enough may count now.
                if one['seconds'] + seconds >= one['read'] + read:
                    self.credit(one['words'])
                    one['left'] = 0
                    kind = 'read, and one before it'
                    break
            self.credit(shown)
            if learns and not passage.structural and count >= 10:
                self.pace = min(500, max(100, .95 * self.pace + .05 * min(500, max(100, count * 60 / seconds))))
            self.age()
        elif seconds < skip:
            kind, self.waiting = 'skipped', []
        else:
            kind = 'too short'
            self.run_time += seconds
            self.age()
            if forward and seconds >= .7 * read:
                self.waiting.append(dict(words=shown, seconds=seconds, read=read, left=2))
        if not forward:
            self.waiting = []
        return kind

    def credit(self, words):
        self.day_words += len(words)
        self.words.update(words)

    def age(self):
        for one in self.waiting:
            one['left'] -= 1
        self.waiting = [one for one in self.waiting if one['left'] > 0]


if __name__ == '__main__':
    for number, one in enumerate(passages()):
        reader = Reader()
        print(number, one.chapter, one.start, one.end, 'words', one.words, 'read after %.1f s' % reader.rule(one)[2], 'structural' if one.structural else '')
