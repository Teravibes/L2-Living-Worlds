"""Exercise release-note input handling without uploads or announcements."""

import os
from pathlib import Path
import shutil
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[1]
PUBLISHER = ROOT / "dist/launcher/publish-release.sh"


class ReleaseNotesTest(unittest.TestCase):
    def normalize(self, notes):
        # Execute the actual publisher input section, stopping before any credentials,
        # files, uploads or Discord calls are used.
        prefix = PUBLISHER.read_text(encoding="utf-8").split('BASE_URL=', 1)[0]
        bash = os.environ.get("TEST_BASH")
        if not bash and os.name == "nt":
            bash = r"C:\Program Files\Git\bin\bash.exe"
        bash = bash or shutil.which("bash")
        env = dict(os.environ, NOTES=notes)
        for key in ["VERSION", "ASSET_DIR", "R2_ACCOUNT_ID", "R2_ACCESS_KEY_ID",
                    "R2_SECRET_ACCESS_KEY", "R2_BUCKET", "UPDATES_BASE_URL"]:
            env[key] = "unused-test-value"
        script = prefix + '\nprintf \'%s\' "$NOTES"'
        result = subprocess.run([bash, "-s"], input=script.encode("utf-8"),
                                env=env, capture_output=True, check=True)
        return result.stdout.decode("utf-8")

    def test_single_line_form_can_publish_multiple_lines(self):
        self.assertEqual(self.normalize(r"- Fixed NPC dialogue\n- Added actions\n\nThanks!"),
                         "- Fixed NPC dialogue\n- Added actions\n\nThanks!")

    def test_windows_escaped_line_breaks(self):
        self.assertEqual(self.normalize(r"First\r\nSecond"), "First\nSecond")

    def test_real_multiline_notes_stay_multiline(self):
        self.assertEqual(self.normalize("First\n\nSecond\n"), "First\n\nSecond\n")

    def test_no_other_escapes_or_shell_expressions_are_evaluated(self):
        notes = r'''Quotes: "hello"; $(printf hacked); `printf hacked`; \t \u0041 \x41 %s'''
        self.assertEqual(self.normalize(notes), notes)

    def test_unicode_and_empty_notes(self):
        self.assertEqual(self.normalize("Ενημέρωση\\nNew actions"), "Ενημέρωση\nNew actions")
        self.assertEqual(self.normalize(""), "")


if __name__ == "__main__":
    unittest.main()
