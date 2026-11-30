"""Correct UIToolWnd tab captions in the supported Classic P110 interface layout."""
import argparse
import hashlib
import json
from pathlib import Path
import struct


def patch(data):
    """Return patched bytes and exact edit offsets; refuse unknown/ambiguous layouts."""
    output = bytearray(data)
    edits = []
    for label, target, width in (("Basic", "Tab0", 78), ("HTML", "Tab1", 78), ("showWindow", "Tab2", 110)):
        encoded = label.encode("ascii") + b"\0"
        before = struct.pack("<i", -9999) + bytes([len(encoded)]) + encoded
        tail = bytes([len(target) + 1]) + target.encode("ascii") + b"\0" + struct.pack("<ii", width, 23)
        old = before + struct.pack("<ii", 0, -8) + tail
        new = before + struct.pack("<ii", 0, 0) + tail
        if data.count(old) != 1:
            raise ValueError("Expected one original UIToolWnd tab: " + label)
        pos = data.index(old)
        parent = data.rfind(b"\x0aUIToolWnd\0", max(0, pos - 2000), pos)
        if parent < 0:
            raise ValueError("Tab is outside UIToolWnd: " + label)
        output[pos:pos + len(old)] = new
        edits.append({"label": label, "offset": pos + len(before) + 4, "oldY": -8, "newY": 0})
    changed = {i for i, (a, b) in enumerate(zip(data, output)) if a != b}
    expected = {i for edit in edits for i in range(edit["offset"], edit["offset"] + 4)}
    if len(data) != len(output) or changed != expected:
        raise AssertionError("Unexpected layout changes")
    return bytes(output), edits


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.source.resolve() == args.output.resolve():
        parser.error("Use a separate output file and keep the original as backup")
    original = args.source.read_bytes()
    patched, edits = patch(original)
    # Refuse already-patched or unsupported inputs before creating the output.
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("xb") as stream:
        stream.write(patched)
    print(json.dumps({"sourceSha256": hashlib.sha256(original).hexdigest(),
                      "patchedSha256": hashlib.sha256(patched).hexdigest(),
                      "changedBytes": 12, "edits": edits}, indent=2))


if __name__ == "__main__":
    main()
