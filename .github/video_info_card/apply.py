"""
Adds the video info card to a clean checkout of Morphe Patches.

Run from the root of this repository: python3 .github/video_info_card/apply.py <checkout>

New files are copied, and the lines of the card in files of Morphe Patches are inserted,
so updates of Morphe Patches can't cause merge conflicts.
"""
import shutil
import sys
from pathlib import Path

target = Path(sys.argv[1])

JAVA = "extensions/youtube/src/main/java/app/morphe/extension/youtube/"
SETTINGS = JAVA + "settings/Settings.java"
NEW_FILES = [
    JAVA + "patches/VideoInfoCardPatch.java",
    JAVA + "patches/components/VideoInfoCardFilter.java",
    "patches/src/main/kotlin/app/morphe/patches/youtube/layout/videoinfocard/VideoInfoCardPatch.kt",
]
STRINGS = [
    "patches/src/main/resources/addresources/values/youtube/strings.xml",
    "patches/src/main/resources/addresources/values-cs-rCZ/youtube/strings.xml",
]


def insert(path, marker, anchor, last):
    """Inserts the lines of this repository that contain the marker before the anchor."""
    lines = [line for line in Path(path).read_text(encoding="utf-8").splitlines(True) if marker in line]
    text = (target / path).read_text(encoding="utf-8")
    if not lines or marker in text:
        sys.exit(f"Can't add the lines of the card to {path}")
    index = text.rfind(anchor) if last else text.find(anchor)
    if index < 0:
        sys.exit(f"Not found in {path}: {anchor!r}")
    (target / path).write_text(text[:index] + "".join(lines) + text[index:], encoding="utf-8")


for file in NEW_FILES:
    (target / file).parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(file, target / file)

insert(SETTINGS, " VIDEO_INFO_CARD", "    static {", last=False)
for file in STRINGS:
    insert(file, 'name="morphe_video_info_card_', "</resources>", last=True)
