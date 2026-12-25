"""Checks the //admin menu pages against the admin command handlers and AdminCommands.xml.

A button for a command nobody registers does nothing, a link to a missing page shows "My text is missing",
a page over 8192 characters is cut before it reaches the client, and a command without an AdminCommands.xml
row can only be used by the highest access level.
"""

import glob
import os
import re
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
GAME = os.path.join(HERE, "..", "dist", "game")
PAGES = os.path.join(GAME, "data", "html", "admin")
SCRIPTS = os.path.join(GAME, "data", "scripts")
HANDLERS = os.path.join(SCRIPTS, "handlers", "chat", "commands", "admin")
CORE = os.path.join(HERE, "..", "java")
XML = os.path.join(GAME, "config", "AdminCommands.xml")

# Sent with HtmlUtil.sendCBHtml, which has no length limit.
BOARD_PAGES = {"geoedit.htm", "geoedit_cell.htm"}

BYPASS = re.compile(r"bypass\s+(?:-h\s+)?(admin_\w+)")
LINK = re.compile(r"bypass\s+(?:-h\s+)?admin_(?:load)?html\s+([^\"\\<>\s]+)")
COMMAND_LIST = re.compile(r"String\[\]\s+\w*COMMANDS?\w*\s*=\s*\{(.*?)\}", re.S)


def read(path):
    with open(path, encoding="utf-8", errors="replace") as f:
        return f.read()


def pages():
    found = glob.glob(os.path.join(PAGES, "**", "*.htm"), recursive=True)
    return {os.path.relpath(path, PAGES).replace(os.sep, "/"): read(path) for path in found}


def handler_sources():
    return {os.path.basename(path): read(path) for path in glob.glob(os.path.join(HANDLERS, "*.java"))}


def commands(source):
    match = COMMAND_LIST.search(source)
    return re.findall(r'"(admin_\w+)"', match.group(1)) if match else []


def all_registered():
    registered = set()
    for root in (SCRIPTS, CORE):
        for path in glob.glob(os.path.join(root, "**", "*.java"), recursive=True):
            source = read(path)
            if "IAdminCommandHandler" in source:
                registered.update(commands(source))
    return registered


class AdminMenuTest(unittest.TestCase):
    maxDiff = None

    def test_every_button_command_is_registered(self):
        registered = all_registered()
        dead = sorted(
            "%s: %s" % (name, command)
            for name, text in {**pages(), **handler_sources()}.items()
            for command in set(BYPASS.findall(text))
            if command not in registered
        )
        self.assertEqual([], dead, "buttons whose command no handler registers")

    def test_every_page_link_exists(self):
        existing = pages()
        missing = sorted(
            "%s: admin_html %s" % (name, target)
            for name, text in {**existing, **handler_sources()}.items()
            for target in set(LINK.findall(text))
            if "$" not in target and "%" not in target and target not in existing
        )
        self.assertEqual([], missing, "links to pages that do not exist")

    def test_every_page_fits_in_one_message(self):
        too_long = []
        for name, text in sorted(pages().items()):
            if name in BOARD_PAGES:
                continue
            # The same stripping HtmCache does before the page is sent.
            sent = re.sub(r"[\r\n\t]", "", re.sub(r"<!--.*?-->", "", text, flags=re.S))
            if len(sent) > 8192:
                too_long.append("%s: %d characters" % (name, len(sent)))
        self.assertEqual([], too_long, "pages the server cuts at 8192 characters")

    def test_every_command_has_access_rights(self):
        rows = set(re.findall(r'<admin\s+command="([^"]+)"', read(XML)))
        missing = sorted(
            "%s: %s" % (name, command)
            for name, source in handler_sources().items()
            for command in commands(source)
            if command[len("admin_"):] not in rows
        )
        self.assertEqual([], missing, "commands with no row in AdminCommands.xml")


if __name__ == "__main__":
    unittest.main()
