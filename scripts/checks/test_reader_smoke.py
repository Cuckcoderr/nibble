"""Exercise picker transitions with recorded shapes and no Android connection."""
import os
import unittest
from pathlib import Path
from unittest.mock import patch
from xml.etree.ElementTree import fromstring

with patch.dict(os.environ, ANDROID_SERIAL="emulator-5554"):
    import reader_smoke


def screen(label, left):
    return fromstring(
        f'<tree><node clickable="true" bounds="[{left},0][{left + 2},2]" text="{label}"/></tree>'
    )


class PickerTest(unittest.TestCase):
    def test_toolbar_does_not_reopen_the_drawer_while_downloads_loads(self):
        roots = screen("Show roots", 0)
        downloads = screen("Downloads", 10)
        book = screen("test.epub", 20)
        frames = [roots, roots, downloads, downloads, roots, roots, book, book]
        taps = []
        with patch.object(reader_smoke, "phone") as phone, patch.object(reader_smoke, "tap", taps.append), patch("time.sleep"):
            phone.screen.side_effect = frames
            reader_smoke.select_epub(Path("test.epub"))
        self.assertEqual(taps, [(1, 1), (11, 1), (21, 1)])


if __name__ == "__main__":
    unittest.main()
