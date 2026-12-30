import unittest
import json
import shutil
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET

import design_review as review


class EvidenceTest(unittest.TestCase):
    def report(self):
        return dict(author="A", reviewer="B", functional=True, accessible=True, dataSafe=True,
                    approved=True, findings=[], scores={
                        key: dict(points=value, evidence="light.png") for key, value in review.WEIGHTS.items()
                    })

    def test_review_requires_evidence_and_independence(self):
        report = self.report()
        review.accept(report)
        report["scores"]["color"]["evidence"] = ""
        with self.assertRaisesRegex(ValueError, "color"):
            review.accept(report)

    def test_gallery_checks_pairs(self):
        with TemporaryDirectory() as directory:
            before = Path(directory) / "before"
            after = Path(directory) / "after"
            before.mkdir()
            for state in review.STATES:
                (before / f"{state}.png").write_bytes(b"\x89PNG\r\n\x1a\nIEND\xaeB\x60\x82")
                label = {
                    "loading": "Library", "empty": "Choose a file", "error": "Couldn’t open the library.",
                    "list": "Show covers", "preview": "Resume",
                }.get(state, "Harbor Lanterns, Clara Vermeer")
                (before / f"{state}.xml").write_text(
                    f'<node package="dev.readonmob.reader" text="{label}"/>', encoding="utf8")
            (before / "motion.mp4").write_bytes(b"clip")
            (before / "logcat-errors.txt").touch()
            (before / "device.json").write_text(json.dumps({"width": 360}))
            shutil.copytree(before, after)
            review.gallery(after, before)
            self.assertEqual((after / "index.html").read_text(encoding="utf8").count("<img "), 2 * len(review.STATES))
            (before / "preview.xml").write_text('<node package="dev.readonmob.reader" text="Library"/>')
            with self.assertRaisesRegex(ValueError, "preview"):
                review.gallery(after, before)
            (before / "light.png").write_bytes(b"truncated")
            with self.assertRaisesRegex(ValueError, "light"):
                review.gallery(after, before)

    def test_destination_requires_selected_parent(self):
        xml = ET.fromstring('<node selected="true" package="dev.readonmob.reader">'
                            '<node text="Library"/></node>')
        self.assertTrue(review.selected(xml, "Library"))
        self.assertFalse(review.selected(xml, "Notes"))
        xml.set("selected", "false")
        self.assertFalse(review.selected(xml, "Library"))

    def test_incomplete_run(self):
        with TemporaryDirectory() as directory:
            with self.assertRaises(FileNotFoundError):
                review.validate(Path(directory), ["light"])

    def test_changed_dimensions(self):
        with self.assertRaises(ValueError):
            review.match({"width": 360}, {"width": 420})

    def test_unresolved_review(self):
        report = self.report()
        report["findings"] = [dict(status="deferred", blocking=True, id="1", evidence="list.png",
                                   reason="incorrect edition", nextCheck="Resume")]
        with self.assertRaises(ValueError):
            review.accept(report)

    def test_self_review(self):
        with self.assertRaises(ValueError):
            review.accept(dict(self.report(), reviewer=" a "))


if __name__ == "__main__":
    unittest.main()
