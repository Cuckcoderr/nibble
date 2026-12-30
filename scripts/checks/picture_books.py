"""The two invented books for the speed of pictures (PICTURES=1 scripts/speed.sh OLD NEW). usage: picture_books.py FOLDER
Both have the same six chapters of the same words. One also has a picture of 12 megapixels in the middle of each chapter.
Every passage is one paragraph of 50 words that begins with its own name, such as "Chapter two part four"."""
import io, random, sys, zipfile
from pathlib import Path

from PIL import Image

from credit_rules import VOCABULARY

BOOKS = {'plates': 'Speed With Plates', 'plain': 'Speed Without Plates'}
NUMBERS = 'one two three four five six'.split()
PAGE = '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{0}</title></head><body>{1}</body></html>'


def name_of(chapter, part):
    return f'Chapter {NUMBERS[chapter]} part {NUMBERS[part]}'


def photograph(chance):
    """4000 by 3000 pixels with enough grain that reading it costs what a camera's picture costs."""
    grain = Image.frombytes('RGB', (1000, 750), chance.randbytes(1000 * 750 * 3)).resize((4000, 3000), Image.Resampling.BILINEAR)
    colour = Image.new('RGB', (4000, 3000), tuple(chance.randrange(40, 215) for _ in range(3)))
    out = io.BytesIO()
    Image.blend(colour, grain, .35).save(out, 'JPEG', quality=85)
    return out.getvalue()


def write_book(path, title, with_pictures):
    chance = random.Random(12)  # The same words in both books, and the same files every time.
    pictures = random.Random(34)
    words = lambda count: ' '.join(chance.choice(VOCABULARY) for _ in range(count)).capitalize() + '.'
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as book:
        def put(name, data, how=None):
            book.writestr(zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0)), data, how)

        put('mimetype', 'application/epub+zip', zipfile.ZIP_STORED)
        put('META-INF/container.xml', '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>'
            '<rootfile full-path="book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        items, links = '', ''
        for chapter, number in enumerate(NUMBERS):
            paragraphs = [f'<p>{name_of(chapter, part)}. {words(23)} {words(23)}</p>' for part in range(6)]
            if with_pictures:
                paragraphs.insert(3, f'<p><img src="{number}.jpg" alt="Plate {number}"/></p>')
                put(f'{number}.jpg', photograph(pictures), zipfile.ZIP_STORED)
                items += f'<item id="i{chapter}" href="{number}.jpg" media-type="image/jpeg"/>'
            put(f'{number}.xhtml', PAGE.format(number, ''.join(paragraphs)))
            items += f'<item id="c{chapter}" href="{number}.xhtml" media-type="application/xhtml+xml"/>'
            links += f'<li><a href="{number}.xhtml">{number.capitalize()}</a></li>'
        put('nav.xhtml', '<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head>'
            f'<body><nav epub:type="toc"><ol>{links}</ol></nav></body></html>')
        put('book.opf', '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">'
            f'<metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">{title}</dc:identifier><dc:title>{title}</dc:title>'
            '<dc:creator>Test Author</dc:creator><dc:language>en</dc:language></metadata><manifest>'
            f'<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>{items}</manifest><spine>'
            + ''.join(f'<itemref idref="c{chapter}"/>' for chapter in range(len(NUMBERS))) + '</spine></package>')


if __name__ == '__main__':
    for kind, title in BOOKS.items():
        write_book(Path(sys.argv[1]) / f'speed-{kind}.epub', title, kind == 'plates')
