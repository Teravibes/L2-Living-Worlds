"""html validator: every link in an html page must lead somewhere the server actually answers.

Reads the dispatch the server uses (RequestBypassToServer -> Npc.onBypassFeedback -> instance class override -> BypassHandler registry)
and the pages / lists / teleport tables it ends in. Nothing is guessed: each check cites the Java that makes the link dead.
"""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from index import line_of, read, strip_comments  # noqa: E402

AREA = "html"

_J = "java/org/l2jmobius/gameserver"
_H = "dist/game/data/scripts/handlers/bypass/npc"
CHECKS = {
    "BYPASS_NOT_CACHED": f"'bypass' text in a page that is not an action=\"bypass ...\" attribute: HtmlUtil.buildHtmlBypassCache ({_J}/util/HtmlUtil.java:163) only caches `=\"bypass `, so Player.validateHtmlAction rejects the click (RequestBypassToServer.java:96)",
    "NPC_BYPASS_FORM": f"npc_ link that is not npc_%objectId%_<cmd>: RequestBypassToServer.java:140-155 needs a numeric id then '_' then the command, else nothing happens",
    "CHAT_PAGE_MISSING": f"'Chat N' resolves via ChatLink ({_H}/ChatLink.java:42) -> Npc.showChatWindow(player,N) -> <class>.getHtmlPath ({_J}/model/actor/Npc.java:793, instance/*.java getHtmlPath): missing file shows 'My Text is missing' (AbstractHtmlPacket.java:93) or, for the default dir, npcdefault.htm",
    "CHAT_N_IGNORED": f"Doorman/DawnPriest/DuskPriest handle 'Chat' themselves and call showChatWindow(player) without N ({_J}/model/actor/instance/Doorman.java:44, DawnPriest.java:44): 'Chat N' with N>0 re-shows page 0",
    "LINK_BLANK": f"'Link <path>' shows a blank page unless <path> is in Link.VALID_LINKS and the file exists ({_H}/Link.java:77-86)",
    "MULTISELL_BAD": f"multisell/exc_multisell N: list must exist (MultisellData.separateAndSend {_J}/data/xml/MultisellData.java:284-305) and the NPC must be in its <npcs> (ListContainer.isNpcAllowed, ListContainer.java:102), else the player gets nothing",
    "BUY_BAD": f"Buy N: NPC must be a Merchant ({_H}/Buy.java:41), list must exist and allow the NPC (Merchant.showBuyWindow {_J}/model/actor/instance/Merchant.java:88-101, BuyListHolder.isNpcAllowed)",
    "SELL_NOT_MERCHANT": f"Sell only works on a Merchant ({_H}/Sell.java:38)",
    "WEAR_BAD": f"Wear N needs buylist N ({_H}/Wear.java:75, BuyListData.getBuyList)",
    "LOTO_PAGE_MISSING": f"Loto N shows npc.getHtmlPath(npcId, 1..6) ({_H}/Loto.java:98-231): every page it can reach must exist",
    "TELEPORT_BAD": f"showTeleports/teleport (Teleporter.java:61-105), Doorman tele (Doorman.java:81), DungeonGatekeeper goto/exit/necro/cata (DungeonGatekeeper.java:174) need the NPC's list in data/teleporters and a location index inside it (TeleportHolder.java:82,168)",
    "COMMAND_UNHANDLED": f"npc_ command that neither the NPC's instance class chain nor the BypassHandler registry accepts: Npc.onBypassFeedback logs 'Unknown NPC bypass' ({_J}/model/actor/Npc.java:671-703)",
    "COMMAND_UNKNOWN": f"non-npc bypass whose first word is in no BypassHandler/admin/board/other RequestBypassToServer branch: logs 'not handled RequestBypassToServer' ({_J}/network/clientpackets/RequestBypassToServer.java:262-268)",
}
_DEAD_FISH = "orphan page of an older chronicle: no page links Chat 2/3/5 on NPC 32007 and no script shows it (Q00426 uses its own pages)"
_DEAD_DOOR = "page of Defender 35337, a class that never shows doorman/ pages (Npc.getHtmlPath default dir); the Goddard doormen are 35356-35360"
_DEAD_FORT = "fortress/ cluster: only linked from other fortress pages, no NPC type or script opens it (no fortress in Interlude)"
REVIEWED = {
    **{("BUY_BAD", f"html/fisherman/32007-{n}.htm:Buy 3198900"): _DEAD_FISH for n in (2, 3, 5)},
    **{("MULTISELL_BAD", f"html/fisherman/32007-{n}.htm:multisell 517"): _DEAD_FISH for n in (2, 3, 5)},
    **{("COMMAND_UNHANDLED", f"html/doorman/35337.htm:{c}"): _DEAD_DOOR for c in (
        "open_doors 5, 24180016", "close_doors 5, 24180016",
        "open_doors 5, 24180001, 24180002, 24180004, 24180005, 24180012, 24180013, 24180014, 24180015, 24180016",
        "close_doors 5, 24180001, 24180002, 24180004, 24180005, 24180012, 24180013, 24180014, 24180015, 24180016")},
    **{("COMMAND_UNHANDLED", f"html/fortress/{f}:{c}"): _DEAD_FORT for f, c in (
        ("foreman.htm", "receive_report"), ("foreman.htm", "operate_door"), ("foreman.htm", "expel"), ("logistics-rewards.htm", "blood"),
        ("logistics-supplylvl.htm", "supply"), ("logistics.htm", "supplylvl"), ("logistics.htm", "rewards"))},
    ("COMMAND_UNKNOWN", "html/CommunityBoard/favorite/favorite_list.html:%fav_bypass%"): "placeholder the FavoriteBoard Java fills in before sending",
    **{("COMMAND_UNHANDLED", f"scripts/ai/others/ClassMaster/test_server_helper001a.html:Buy{n}"): "latent: ClassMaster ships disabled (config/ClassMaster.xml:3), later-chronicle helper page" for n in range(8)},
}

# RequestBypassToServer.java:51-62 + 119-262: prefixes that never reach BypassHandler.
_OTHER_PREFIXES = ("admin_", "_", "bbs", "item_", "manor_menu_select", "report", "OlympiadArenaChange", "come_here")
# Npc.showChatWindow(Player,int) Npc.java:1019-1100 handles these ids itself (Seven Signs, rift, olympiad): not resolved here.
# shortcut: ids copied from the switch, re-check when that switch changes
_SPECIAL_CHAT = set(range(31127, 31132)) | set(range(31137, 31142)) | {31092, 31113, 31126, 31688, 30298} | set(range(31132, 31137)) | set(range(31142, 31147)) | {31690, 31769, 31770, 31771, 31772} | set(range(31865, 31919)) | {31093, 31094} | set(range(31172, 31202)) | set(range(31239, 31255))
# shortcut: pages and handlers of modules (dist/game/modules) are not read, none of them ship html/multisell/buylist/teleporter data


def _body(src, name):
    """Source of the first method called `name` (brace matched), comments removed."""
    m = re.search(rf"\b{name}\s*\([^)]*\)\s*\{{", src)
    if not m:
        return None
    depth, i = 1, m.end()
    while i < len(src) and depth:
        depth += {"{": 1, "}": -1}.get(src[i], 0)
        i += 1
    return src[m.end():i]


class Model:
    """What the server accepts, read from the Java: instance classes, registry commands, link whitelist, lists."""

    def __init__(self, ix):
        self.ix = ix
        self.parent, self.dir, self.matchers, self.chat_n_ignored = {}, {}, {}, set()
        inst = ix.java / "org/l2jmobius/gameserver/model/actor/instance"
        for f in sorted(inst.glob("*.java")):
            src = strip_comments(read(f))
            m = re.search(r"\bclass\s+(\w+)\s+extends\s+(\w+)", src)
            if not m:
                continue
            c = m.group(1)
            self.parent[c] = m.group(2)
            body = _body(src, "getHtmlPath")
            d = re.search(r'"data/html/([^"]+)/"', body or "")
            if d:
                self.dir[c] = d.group(1)
            ob = _body(src, "onBypassFeedback")
            if ob is not None:
                delim = ";" if "tokenizer" in ob else " "
                ms = [(kind, lit, recv in ("command", "commandValue"), delim) for recv, kind, lit in re.findall(r'\b(command|commandValue|actualCommand|currentCommand)\.(startsWith|equals|equalsIgnoreCase)\("([^"]+)"\)', ob)]
                if "switch (st.nextToken())" in ob:
                    ms += [("equals", lit, False, " ") for lit in re.findall(r'case "([^"]+)":', ob)]
                self.matchers[c] = ms
                if any(k == "startsWith" and lit == "Chat" for k, lit, _, _ in ms):
                    self.chat_n_ignored.add(c)
        self.registry = self._registry()
        self.valid_links = set(re.findall(r'VALID_LINKS\.add\("([^"]+)"\)', read(ix.scripts / "handlers/bypass/npc/Link.java")))
        cfg = ix.config / "General.ini"
        flags = dict(re.findall(r"^\s*(\w+)\s*=\s*(\w+)", read(cfg), re.M)) if cfg.exists() else {}
        self.multisell = self._lists(ix.data / "multisell", flags.get("CustomMultisellLoad", "False").lower() == "true")
        self.buylist = self._lists(ix.data / "buylists", flags.get("CustomBuyListLoad", "False").lower() == "true")
        self.teleports = self._teleports()

    def _registry(self):
        out = set()
        for f in list(self.ix.java.rglob("*.java")) + list(self.ix.scripts.rglob("*.java")):
            src = read(f)
            if "implements IBypassHandler" not in src:
                continue
            m = re.search(r"COMMANDS\s*=\s*\{(.*?)\}", src, re.S)
            out |= {s.lower() for s in re.findall(r'"([^"]+)"', m.group(1))} if m else set()
        return out

    def _lists(self, base, custom):
        """list id -> allowed npc ids (None when the file has no <npcs>). MultisellData/BuyListData load the folder non-recursively, custom/ only on the General.ini flag, later file wins."""
        out = {}
        for folder in [base] + ([base / "custom"] if custom else []):
            for f in sorted(folder.glob("*.xml")) if folder.is_dir() else []:
                if not re.fullmatch(r"\d+\.xml", f.name.lower()):
                    continue
                try:
                    root = ET.fromstring(read(f))
                except ET.ParseError:
                    continue
                npcs = [int(n.text) for n in root.findall("./npcs/npc") if (n.text or "").strip().lstrip("-").isdigit()]
                out[int(f.stem)] = set(npcs) if root.find("npcs") is not None else None
        return out

    def _teleports(self):
        """npc id -> {list name: location count}; TeleporterData.parseDocument (a list is named by `name`, else its type, <npcs> shares it)."""
        out = {}
        for f in sorted((self.ix.data / "teleporters").rglob("*.xml")):
            try:
                root = ET.fromstring(read(f))
            except ET.ParseError:
                continue
            for npc in root.iter("npc"):
                if npc.get("id") is None or npc.find("teleport") is None:
                    continue
                lists = {t.get("name") or t.get("type"): len(t.findall("location")) for t in npc.findall("teleport")}
                for nid in [int(npc.get("id"))] + [int(n.get("id")) for n in npc.findall("./npcs/npc")]:
                    out.setdefault(nid, {}).update(lists)
        return out

    def chain(self, c):
        out = []
        while c and c not in out:
            out.append(c)
            c = self.parent.get(c)
        return out

    def npc_class(self, npc_id):
        n = self.ix.npcs.get(npc_id)
        return n["type"] if n else None

    def html_dir(self, c):
        """Directory the class's getHtmlPath answers in; None = Npc.getHtmlPath (data/html/default with npcdefault.htm fallback)."""
        return next((self.dir[k] for k in self.chain(c) if k in self.dir), None)

    def _match(self, c, cmd):
        first = {" ": cmd.split(" ")[0], ";": cmd.split(";")[0]}
        for k in self.chain(c):
            for kind, lit, whole, delim in self.matchers.get(k, []):
                s = cmd if whole else first[delim]
                if (kind == "startsWith" and s.startswith(lit)) or (kind == "equals" and s == lit) or (kind == "equalsIgnoreCase" and s.lower() == lit.lower()):
                    return k
        return None

    def accepts(self, c, cmd):
        """True when class c handles cmd: its chain's onBypassFeedback, else the BypassHandler registry (Npc.java:694)."""
        return bool(self._match(c, cmd)) or cmd.split(" ")[0].lower() in self.registry

    def any_class(self, cmd):
        return [c for c in self.matchers if self._match(c, cmd)]


def _links(text):
    """(line, kind, action) for every ="bypass ..." / ="link ..." the way HtmlUtil.buildHtmlBypassCache (HtmlUtil.java:163-200) cuts them."""
    low, out, pos = text.lower(), [], 0
    while True:
        start = low.find('="bypass ', pos)
        if start < 0:
            return out
        s = start + 9
        end = low.find('"', s)
        if end < 0:
            return out
        h = low.find("-h ", s)
        out.append((line_of(text, start), (text[h + 3:end] if 0 <= h < end else text[s:end]).strip()))
        pos = end


def _pages(ix):
    for base in (ix.html, ix.scripts):
        for p in sorted(base.rglob("*.htm*")):
            if base is ix.scripts and "quests" in p.relative_to(ix.scripts).parts:
                continue
            yield p


def _owner(ix, p):
    """npc id a page belongs to: its file name's leading number (the brief's rule); None for named pages (common/, seven_signs/...)."""
    m = re.match(r"(\d+)(?:-.*)?$", p.stem)
    return int(m.group(1)) if m else None


def scan(ix):
    md = Model(ix)
    out, seen = [], set()
    for p in _pages(ix):
        text = read(p)
        rel = ix.rel(p)
        key_base = str(p.relative_to(ix.data)).replace("\\", "/")
        owner = _owner(ix, p)
        cls = md.npc_class(owner) if owner is not None else None
        if owner is not None and p.parent == ix.html / "default" and (cls is None or md.html_dir(cls) is not None):
            continue  # dead page (brief): no live NPC resolves default/ for it
        # shortcut: a page is only judged by the class of the NPC named in its file name; pages of other dirs shown to other NPCs by scripts are not followed

        def add(check, line, cmd, msg):
            k = f"{key_base}:{cmd}"
            if (check, k) not in seen:
                seen.add((check, k))
                out.append({"check": check, "key": k, "file": rel, "line": line, "message": msg})

        for m in re.finditer(r"(?i)\b(?:action|href)\s*=\s*['\"]?\s*bypass\b[^\"'<>]*", text):
            if not re.match(r'(?i)(?:action|href)="bypass ', text[m.start():m.start() + 16]):
                add("BYPASS_NOT_CACHED", line_of(text, m.start()), m.group(0).strip(), f"'{m.group(0).strip()}' is not written as =\"bypass ...\"")
        links = _links(text)
        for line, cmd in links:
            _check(md, ix, add, line, cmd, owner, cls)
    return out


def _num(s, default=0):
    try:
        return int(s)
    except ValueError:
        return default


def _check(md, ix, add, line, cmd, owner, cls):
    if not cmd.startswith("npc_"):
        if not cmd or cmd.startswith(_OTHER_PREFIXES) or "$" in cmd.split(" ")[0]:
            return
        if cmd.split(" ")[0].lower() not in md.registry:
            add("COMMAND_UNKNOWN", line, cmd, f"'{cmd}': first word is in no handler")
        return
    m = re.fullmatch(r"npc_%objectId%_(.+)", cmd, re.S)
    if not m:
        add("NPC_BYPASS_FORM", line, cmd, f"'{cmd}' is not npc_%objectId%_<command>")
        return
    c = m.group(1).strip()
    if "$" in c.split(" ")[0]:
        return
    word = c.split(" ")[0]
    wl = word.lower()
    known = owner is not None and cls is not None
    # --- dispatch
    if known:
        if not md.accepts(cls, c):
            others = md.any_class(c)
            add("COMMAND_UNHANDLED", line, c, f"'{c}' on a {cls} NPC ({owner}): not accepted by {'/'.join(md.chain(cls))} or the registry" + (f"; only {','.join(others)} accept it" if others else ""))
            return
    elif not md.any_class(c) and wl not in md.registry:
        add("COMMAND_UNHANDLED", line, c, f"'{c}': no instance class and no handler accepts it")
        return
    # --- chat
    if wl == "chat":
        n = _num(c[5:].strip()) if len(c) > 4 else 0
        if known and set(md.chain(cls)) & md.chat_n_ignored:
            if n > 0:
                add("CHAT_N_IGNORED", line, c, f"'{c}' on a {cls} NPC {owner}: shows page 0, page {n} is never shown")
            return
        if known and owner not in _SPECIAL_CHAT and cls != "BroadcastingTower" and not (cls == "Auctioneer" and n == 0):
            d = md.html_dir(cls)
            rel = f"data/html/{d or 'default'}/{owner}{'-%d' % n if n else ''}.htm"
            if rel not in ix.html_files:
                add("CHAT_PAGE_MISSING", line, c, f"'{c}' on NPC {owner} ({cls}) shows {rel}" + (" which does not exist (npcdefault.htm instead)" if d is None else " which does not exist ('My Text is missing')"))
        return
    # --- shops
    if wl in ("multisell", "exc_multisell"):
        lid = _num(c[9:].strip() if wl == "multisell" else c[13:].strip(), -1)
        if lid not in md.multisell:
            add("MULTISELL_BAD", line, c, f"'{c}': multisell list {lid} does not exist")
        elif known and owner not in (md.multisell[lid] or set()) and -1 not in (md.multisell[lid] or set()):
            add("MULTISELL_BAD", line, c, f"'{c}': NPC {owner} is not in the <npcs> of list {lid}" + (" (list has no <npcs>: unusable)" if md.multisell[lid] is None else ""))
    elif wl in ("buy", "sell", "wear") or re.fullmatch(r"buy\d+", wl):
        merchant = known and "Merchant" in md.chain(cls)
        if wl == "sell":
            if known and not merchant:
                add("SELL_NOT_MERCHANT", line, c, f"'{c}' on NPC {owner} ({cls}) is not a Merchant")
            return
        toks = c.split()
        if wl == "buy" and known and not merchant:
            add("BUY_BAD", line, c, f"'{c}' on NPC {owner} ({cls}) is not a Merchant")
            return
        if len(toks) < 2:
            return
        lid = _num(toks[1], -1)
        if lid not in md.buylist:
            add("WEAR_BAD" if wl == "wear" else "BUY_BAD", line, c, f"'{c}': buylist {lid} does not exist")
        elif wl == "buy" and known and owner not in (md.buylist[lid] or set()):
            add("BUY_BAD", line, c, f"'{c}': NPC {owner} is not in the <npcs> of buylist {lid}" + (" (list has no <npcs>)" if md.buylist[lid] is None else ""))
    # --- Link
    elif wl == "link":
        path = c[4:].strip()
        if not path or ".." in path or path not in md.valid_links:
            add("LINK_BLANK", line, c, f"'{c}': '{path}' is not in Link.VALID_LINKS, blank page")
        elif f"data/html/{path}" not in ix.html_files:
            add("LINK_BLANK", line, c, f"'{c}': data/html/{path} does not exist, blank page")
    # --- loto
    elif wl == "loto" and known:
        v = _num(c[5:], 0)
        n = 1 if v == 0 else 5 if v <= 21 else {22: 6, 23: 3, 24: 4, 25: 2}.get(v)
        d = md.html_dir(cls)
        if n and owner not in _SPECIAL_CHAT and f"data/html/{d or 'default'}/{owner}-{n}.htm" not in ix.html_files:
            add("LOTO_PAGE_MISSING", line, c, f"'{c}' on NPC {owner} ({cls}) shows data/html/{d or 'default'}/{owner}-{n}.htm which does not exist")
    # --- teleports (class-specific commands)
    elif known and "Teleporter" in md.chain(cls) and word in ("showTeleports", "teleport"):
        toks = c.split()
        lst = toks[1] if len(toks) > 1 else "NORMAL"
        lists = md.teleports.get(owner, {})
        if word == "teleport" and (len(toks) != 3 or not toks[2].isdigit()):  # Teleporter.java:79-93: exactly two tokens after 'teleport', the index numeric (StringUtil.isNumeric)
            add("TELEPORT_BAD", line, c, f"'{c}': teleport needs a list name and a non-negative numeric index, the server ignores the command")
        elif lst not in lists:
            add("TELEPORT_BAD", line, c, f"'{c}': NPC {owner} has no teleport list '{lst}' (has {sorted(lists) or 'none'})")
        elif word == "teleport" and _num(toks[2], -1) >= lists[lst]:
            add("TELEPORT_BAD", line, c, f"'{c}': list '{lst}' of NPC {owner} has {lists[lst]} locations, index {toks[2]} is out of range")
    elif known and (("Doorman" in md.chain(cls) and word.startswith("tele")) or (cls == "DungeonGatekeeper" and word.startswith(("necro", "cata", "exit", "goto")))):
        toks = c.split()
        n = _num(toks[-1], -1) if len(toks) > 1 else -1
        lists = md.teleports.get(owner, {})
        if "OTHER" not in lists:
            add("TELEPORT_BAD", line, c, f"'{c}': NPC {owner} has no OTHER teleport list")
        elif n >= lists["OTHER"] or n < 0:
            add("TELEPORT_BAD", line, c, f"'{c}': OTHER list of NPC {owner} has {lists['OTHER']} locations, index {n} is out of range")
