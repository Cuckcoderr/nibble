import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from score import verdict


class ScoreTest(unittest.TestCase):
    def test_agreement(self):
        self.assertEqual(verdict([(100, 105), (200, 210)]), 'SLOWER')
        self.assertEqual(verdict([(100, 95), (200, 190)]), 'better')
        self.assertEqual(verdict([(100, 106), (100, 94)]), 'unclear')
        self.assertEqual(verdict([(100, 106), (100, 99)]), 'same')
        self.assertEqual(verdict([(100, 106)]), 'INCOMPLETE')

    def test_retry_must_include_the_unclear_measurement(self):
        script = Path(__file__).with_name('score.py').resolve()
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / 'scripts/out/speed/old-new'
            folder.mkdir(parents=True)
            for place, key, after in [('pc', 'open', [110, 90]), ('pc-retry', 'scroll', [100, 100])]:
                data = {'old': {key: [100, 100]}, 'new': {key: after}}
                (folder / f'{place}.json').write_text(json.dumps(data))
                (folder / f'{place}.groups.json').write_text(json.dumps({key: 'book'}))
                result = subprocess.run([sys.executable, '-B', script, 'old', 'new', place], cwd=tmp, capture_output=True, text=True)
                self.assertEqual(result.returncode, 3 if place == 'pc' else 1)
                self.assertIn('RETRY book' if place == 'pc' else 'INCOMPLETE on retry', result.stdout)

    def test_noise(self):
        self.assertEqual(verdict([(1, 1.2)] * 2), 'same')
        self.assertEqual(verdict([(100, 104)] * 2), 'same')
        self.assertEqual(verdict([(0, 1)] * 2, True), 'same')
        self.assertEqual(verdict([(0, 2)] * 2, True), 'SLOWER')


if __name__ == '__main__':
    unittest.main()
