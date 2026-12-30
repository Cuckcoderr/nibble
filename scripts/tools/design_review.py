"""Local Android evidence collection and comparison. Python 3.10+, standard library."""
import argparse
import json
import re
import subprocess
import time
import uuid
from html import escape
from pathlib import Path
from xml.etree import ElementTree as ET

PACKAGE = "dev.readonmob.reader"
TABS = ["Books", "Notes", "Journal", "Search", "Profile"]
STATES = "loading empty error light list preview return large dark cream".split()
WEIGHTS = dict(hierarchy=15, typography=15, identity=15, usability=15,
               spacing=10, color=10, motion=10, consistency=5, content=5)
ROOT = Path(__file__).resolve().parents[2]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def selected(tree, label):
    return any(node.get("package") == PACKAGE and node.get("selected") == "true"
               and any(child.get("text") == label for child in node.iter())
               for node in tree.iter("node"))


def validate(folder, names):
    for name in names:
        data = (folder / f"{name}.png").read_bytes()
        require(data.startswith(b"\x89PNG\r\n\x1a\n") and data.endswith(b"IEND\xaeB\x60\x82"),
                f"Invalid screenshot: {name}")
        tree = ET.parse(folder / f"{name}.xml")
        require(any(n.get("package") == PACKAGE for n in tree.iter("node")), f"Missing app: {name}")
        if name in STATES:
            labels = {n.get(key) for n in tree.iter("node") for key in ("text", "content-desc")}
            marker = {
                "loading": "Library", "empty": "Choose a file",
                "error": "Couldn’t open the library.", "list": "Show covers",
                "preview": "Resume",
            }.get(name, "Harbor Lanterns, Clara Vermeer")
            require(marker in labels, f"Unexpected {name} state. Expected {marker}")


def match(before, after):
    require(before == after, "Different device, fixture or settings. Repeat the capture.")


class Device:
    def __init__(self, serial):
        require(re.fullmatch(r"emulator-\d+", serial), "Use an emulator")
        self.cmd = ["adb", "-s", serial]

    def adb(self, *args):
        return subprocess.check_output(self.cmd + list(args), timeout=120)

    def tree(self):
        remote = "/data/local/tmp/rom-" + uuid.uuid4().hex + ".xml"
        try:
            self.adb("shell", "uiautomator", "dump", remote)
            return ET.fromstring(self.adb("exec-out", "cat", remote))
        finally:
            self.adb("shell", "rm", "-f", remote)

    def tabs(self, folder):
        names = []
        for index, label in enumerate(TABS, 1):
            if index > 1:
                targets = [n for n in tree.iter("node") if n.get("text") == label
                           and n.get("package") == PACKAGE]
                require(targets, f"Missing tab: {label}")
                bounds = [list(map(int, re.findall(r"\d+", n.get("bounds")))) for n in targets]
                x, y, right, bottom = max(bounds, key=lambda b: b[3])
                self.adb("shell", "input", "tap", str((x+right)//2), str((y+bottom)//2))
            deadline = time.monotonic() + 35
            while time.monotonic() < deadline:
                try:
                    tree = self.tree()
                except ET.ParseError:
                    # Android can expose no active root while the activity starts.
                    continue
                if selected(tree, label):
                    frame = self.adb("exec-out", "screencap", "-p")
                    time.sleep(.25)
                    if frame == self.adb("exec-out", "screencap", "-p"):
                        break
            else:
                raise TimeoutError(f"Missing or moving destination: {label}")
            name = f"{index:02}-{label.lower()}"
            (folder / f"{name}.png").write_bytes(frame)
            ET.ElementTree(tree).write(folder / f"{name}.xml", encoding="utf-8")
            names.append(name)
        validate(folder, names)

    def library(self, folder):
        run = uuid.uuid4().hex
        test = PACKAGE + ".library.LibraryDesignTest"
        self.adb("install", "-r", str(ROOT / "android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"))
        video = f"/sdcard/{run}.mp4"
        with subprocess.Popen(self.cmd + ["shell", "screenrecord", "--time-limit", "24", video]) as recorder:
            result = self.adb("shell", "am", "instrument", "-w", "-e", "class", test,
                              "-e", "designRun", run, PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner")
            (folder / "instrumentation.txt").write_bytes(result)
            require(b"OK (1 test)" in result, str(result[-1500:]))
            require(recorder.wait(timeout=35) == 0, "Recording failed")
        self.adb("pull", video, str(folder / "motion.mp4"))
        self.adb("shell", "rm", "-f", video)
        self.adb("pull", f"/sdcard/Android/data/{PACKAGE}/files/{run}/.", str(folder))
        info = json.loads((folder / "baseline-evidence.json").read_bytes())
        require(info["capturedScreens"] == STATES, "Unexpected scenario order")
        return {key: info[key] for key in ("deviceModel", "sdkInt", "screenWidthPx",
                                           "screenHeightPx", "densityDpi", "fontScale")}


def accept(report):
    author = report.get("author", "").strip().casefold()
    reviewer = report.get("reviewer", "").strip().casefold()
    require(author and reviewer and author != reviewer,
            "Independent reviewer required")
    for issue in report["findings"]:
        require(issue.get("status") in ("verified", "deferred")
                and all(issue.get(key, "").strip() for key in ("id", "evidence", "reason", "nextCheck"))
                and (issue.get("blocking") is False or issue["status"] == "verified"),
                "Unresolved finding")
    require(all(report.get(key) is True for key in ("functional", "accessible", "dataSafe", "approved")),
            "Review incomplete")
    total = 0
    for category, limit in WEIGHTS.items():
        item = report["scores"][category]
        require(item["evidence"].strip() and type(item["points"]) in (int, float)
                and 0 <= item["points"] <= limit, category)
        total += item["points"]
    require(total >= 85 or report.get("exceptionReason", "").strip(),
            "Below review target. Repeat critique or document the reviewer decision.")
    print(f"Reviewer accepted. Score {total}/100")


def gallery(folder, before):
    require(before is None or before.resolve() != folder.resolve(), "Choose two distinct captures")
    columns = [folder] if not before else [before, folder]
    for path in columns:
        match(json.loads((folder / "device.json").read_bytes()), json.loads((path / "device.json").read_bytes()))
        validate(path, STATES)
        require((path / "motion.mp4").stat().st_size > 0, "Empty recording")
        require(not (path / "logcat-errors.txt").read_text().strip(), "Runtime errors")
    html = ['<!doctype html><meta charset="utf-8"><title>Library review</title>',
            '<style>body{margin:3%;background:#f5f3eb;color:#193128;font:16px system-ui}'
            'section{display:flex;gap:24px}figure{margin:0;width:min(42vw,390px)}'
            'img,video{width:100%}a{color:#155c51}h1{font:36px Georgia}</style>',
            '<h1>Library review</h1>', '<nav>' + ' · '.join(
                f'<a href="#{name}">{name.capitalize()}</a>' for name in STATES + ["motion", "findings"]
            ) + '</nav>']
    for state in STATES + ["motion"]:
        html.append(f'<h2 id="{state}">{escape(state.capitalize())}</h2><section>')
        for path in columns:
            base = path.resolve().as_uri() + "/" if path != folder else "./"
            html.append(f"<figure><p>{escape(path.name)}</p>")
            if state == "motion":
                html.append(f'<video controls src="{base}motion.mp4"></video>')
            else:
                html.append(f'<a href="{base}{state}.png"><img alt="{state}" src="{base}{state}.png"></a>'
                            f'<a href="{base}{state}.xml">Accessibility tree</a>')
            html.append("</figure>")
        html.append("</section>")
    review = folder / "review.json"
    if review.exists():
        html.append("<h2 id='findings'>Findings</h2><pre style='white-space:pre-wrap'>" +
                    escape(review.read_text(encoding="utf8")) + "</pre>")
    (folder / "index.html").write_text("\n".join(html), encoding="utf8")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["tabs", "library", "gallery", "accept"])
    parser.add_argument("folder", type=Path)
    parser.add_argument("--serial")
    parser.add_argument("--before", type=Path)
    args = parser.parse_args()
    folder = args.folder.resolve()
    if args.action in ("tabs", "library"):
        device = Device(args.serial)
        if args.action == "tabs":
            device.tabs(folder)
            return
        folder.mkdir()
        device.adb("logcat", "-c")
        info = device.library(folder)
        info["fixture"] = "library-v2"
        (folder / "device.json").write_text(json.dumps(info, indent=2))
        (folder / "review.json").write_bytes((ROOT / "docs/design/review.json").read_bytes())
        logs = device.adb("logcat", "-d", "-s", "AndroidRuntime:E", "ReadOnMob:E")
        (folder / "logcat-errors.txt").write_bytes(b"\n".join(
            line for line in logs.splitlines() if not line.startswith(b"---------")))
    gallery(folder, args.before)
    if args.action == "accept":
        require(args.before, "Acceptance needs the prior run")
        accept(json.loads((folder / "review.json").read_bytes()))


if __name__ == "__main__":
    main()
