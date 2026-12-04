"""Economy exploits: shop/merchant arbitrage, profitable or looping exchanges, free or zero-count multisell entries.

Model (all from the Java, cited per check): a merchant pays item.referencePrice/2 for a sellable item; a shop charges
price*(1+tax) with price = list price or the item's reference price when the list gives none. Only lists that name
at least one NPC are reachable (BuyListHolder.isNpcAllowed / ListContainer.isNpcAllowed are false for a null set).
"""

import re
import sys
import xml.etree.ElementTree as ET
from fractions import Fraction

from index import line_of, read, xml_elements

AREA = "economy"
ADENA, ANCIENT_ADENA = 57, 5575
CB_LIST = 423  # RequestBuyItem.java:50,116,129: bought with no merchant, so no tax at all (tax is only set from a merchant, :148-157)

CHECKS = {
    "BUY_SELL_ARBITRAGE": "a reachable shop sells an item for less than a merchant pays for it: RequestBuyItem.java:193,227 (price*(1+tax)) vs RequestSellItem.java:185 (referencePrice/2, item.isSellable)",
    "MULTISELL_PROFIT": "an exchange whose products sell to a merchant for more than its ingredients cost from shops: MultiSellChoose.java:196-262 takes ingredients (ALT_BLACKSMITH_USE_RECIPES also takes maintainIngredient), :364-375 gives products; sale/buy prices as BUY_SELL_ARBITRAGE",
    "MULTISELL_LOOP": "a cycle of one-item-for-one-item exchanges that ends with more of the item (or the same count and more adena): MultiSellChoose.java:196-262,364-375",
    "MULTISELL_ZERO_COUNT": "product/ingredient count 0 or an entry with nothing to pay: PreparedEntry.java:44-65 drops 0 adena, MultiSellChoose.java:196-222,240 (an item ingredient with count 0 aborts as a cheat only when the player holds none of that item; a player holding at least one pays nothing, Inventory.java:431-433 destroy of 0 succeeds, so the product is free to them), :364-375 gives product*amount",
}
REVIEWED = {}


def ini(path, key, default):
    m = re.search(rf"^\s*{key}\s*=\s*(\S+)", read(path), re.M) if path.exists() else None
    return m.group(1) if m else default


def tax_floor(ix):
    """Lowest shop tax factor: MerchantPriceConfig baseTax (Merchant price = base*(1+baseTax+castleTax), castle tax >= 0; RequestBuyItem.java:152-157,227)."""
    taxes = [int(t) for t in re.findall(r'baseTax="(\d+)"', read(ix.data / "MerchantPriceConfig.xml"))]
    return 1 + min(taxes) / 100 if taxes else 1.0


def ref_price(ix, iid):
    it = ix.items.get(iid)
    if not it:
        return None
    if iid == ANCIENT_ADENA:  # ItemData.java:230-235
        p = int(ini(ix.config / "Feature.ini", "AncientAdenaPrice", "11"))
        if p >= 0:
            return p
    return int(it["sets"].get("price", "0"))


def sell_value(ix, iid):
    """What a merchant pays: referencePrice/2 when the item is sellable (RequestSellItem.java:185; is_sellable default true, ItemTemplate.java:150)."""
    it = ix.items.get(iid)
    if not it or it["sets"].get("is_sellable", "true").lower() != "true":
        return 0
    return ref_price(ix, iid) // 2


def list_files(ix, sub, custom_key):
    """Files the loader reads: the folder itself, then custom/ when its General.ini switch is on, later ids replacing earlier (MultisellData.java:81-87, BuyListData.java:63-67)."""
    out = {}
    folders = [ix.data / sub]
    if ini(ix.config / "General.ini", custom_key, "False").lower() == "true":
        folders.append(ix.data / sub / "custom")
    for d in folders:
        for f in sorted(d.glob("*.xml")):
            if re.fullmatch(r"\d+", f.stem):
                out[int(f.stem)] = f
    return out


def buylists(ix):
    """[(list id, file, item id, price or None, line, npc ids)] for reachable lists; applies the CORRECT_PRICES load-time fix only where the loader does (BuyListData.java:165-170: the <npcs> block must come before the item)."""
    correct = ini(ix.config / "General.ini", "CorrectPrices", "True").lower() == "true"
    out = []
    for lid, f in list_files(ix, "buylists", "CustomBuyListLoad").items():
        try:
            root = ET.fromstring(read(f))
        except ET.ParseError:
            continue
        npcs = [int(n.text) for n in root.iter("npc") if (n.text or "").strip().isdigit()]
        if not npcs and lid != CB_LIST:
            continue
        lines = iter(xml_elements(f, "item"))
        seen_npcs = False
        for ch in root:
            if ch.tag == "npcs":
                seen_npcs = True
            elif ch.tag == "item":
                _, line = next(lines, (None, 0))
                iid = int(ch.get("id"))
                price = int(ch.get("price")) if ch.get("price") is not None else None
                rp = ref_price(ix, iid)
                if rp is None:
                    continue
                if correct and seen_npcs and price is not None and price > -1 and rp // 2 > price:
                    price = rp // 2
                out.append((lid, f, iid, price if price is not None and price >= 0 else rp, line))
    return out


def unit_cost(price, lid, tax):
    return price if lid == CB_LIST else int(price * tax)


def buy_costs(ix, lists):
    """item id -> lowest shop price per unit incl. the lowest tax (RequestBuyItem.java:227)."""
    tax, best = tax_floor(ix), {}
    for lid, _, iid, price, _ in lists:
        best[iid] = min(best.get(iid, 1 << 60), unit_cost(price, lid, tax))
    return best


def multisells(ix):
    """[(list id, file, entry no, line, ingredients, products)] with ingredients/products as [(id, count, is_tax)]; reachable lists only; CORRECT_PRICES entry fix applied (MultisellData.java:226-250)."""
    correct = ini(ix.config / "General.ini", "CorrectPrices", "True").lower() == "true"
    out = []
    for lid, f in list_files(ix, "multisell", "CustomMultisellLoad").items():
        try:
            root = ET.fromstring(read(f))
        except ET.ParseError:
            continue
        if not any(n.text and n.text.strip().lstrip("-").isdigit() for n in root.iter("npc")):
            continue
        lines = iter(xml_elements(f, "item"))
        no = 0
        for e in root.findall("item"):
            no += 1
            _, line = next(lines, (None, 0))
            ing = [(int(i.get("id")), int(i.get("count")), (i.get("isTaxIngredient") or "false").lower() == "true") for i in e.findall("ingredient")]
            prod = [(int(i.get("id")), int(i.get("count")), False) for i in e.findall("production")]
            if correct and len(ing) == 1 and len(prod) == 1 and ing[0][0] == ADENA:
                total = prod[0][1] * (ref_price(ix, prod[0][0]) or 0) // 2 if prod[0][0] in ix.items else 0
                if total > ing[0][1]:
                    ing = [(ADENA, total, ing[0][2])]
            out.append((lid, f, no, line, ing, prod))
    return out


def scan(ix):
    out = []

    def add(check, key, f, line, msg):
        out.append({"check": check, "key": key, "file": ix.rel(f), "line": line, "message": msg})

    # BUY_SELL_ARBITRAGE
    tax = tax_floor(ix)
    lists = buylists(ix)
    for lid, f, iid, price, line in lists:
        cost = unit_cost(price, lid, tax)
        sv = sell_value(ix, iid)
        if cost < sv:
            add("BUY_SELL_ARBITRAGE", f"buylists/{lid}.xml:item:{iid}", f, line, f"item {iid} {ix.items[iid]['name']}: shop price {price} (>= {cost} with the lowest tax) < merchant pays {sv}")

    ms = multisells(ix)
    costs = buy_costs(ix, lists)

    for lid, f, no, line, ing, prod in ms:
        # MULTISELL_ZERO_COUNT
        for kind, rows in (("ingredient", ing), ("production", prod)):
            for n, (iid, cnt, _) in enumerate(rows):
                if cnt <= 0:
                    add("MULTISELL_ZERO_COUNT", f"multisell/{lid}.xml:entry:{no}:{kind}:{iid}:{n}", f, line, f"entry {no}: {kind} {iid} count {cnt}")
        paid = [r for r in ing if not r[2] and r[1] > 0]
        if prod and not paid:
            add("MULTISELL_ZERO_COUNT", f"multisell/{lid}.xml:entry:{no}:free", f, line, f"entry {no}: nothing is paid for {[p[0] for p in prod]}")

        # MULTISELL_PROFIT
        cost, ok = 0, True
        for iid, cnt, tax in ing:
            if tax or cnt <= 0:
                continue
            if iid == ADENA:
                cost += cnt
            elif iid in costs:
                cost += cnt * costs[iid]
            else:
                ok = False  # shortcut: only ingredients a shop sells are priced, others (drops, specials) skip the entry; upgrade by pricing drops
                break
        if not ok or not paid:
            continue
        value = sum(cnt * (1 if iid == ADENA else sell_value(ix, iid)) for iid, cnt, _ in prod if iid > 0 and cnt > 0)
        if value > cost:
            add("MULTISELL_PROFIT", f"multisell/{lid}.xml:entry:{no}", f, line, f"entry {no}: ingredients cost {cost} from shops, products sell for {value}")

    # MULTISELL_LOOP: 1 item -> 1 item edges, best edge per pair; simple cycles up to 6 items
    # shortcut: multi-ingredient entries and recipes are not in the graph, add when a case needs it
    edges = {}
    for lid, f, no, line, ing, prod in ms:
        items = [r for r in ing if r[0] > 0 and r[0] != ADENA and not r[2]]
        outs = [r for r in prod if r[0] > 0 and r[0] != ADENA]
        if len(items) != 1 or len(outs) != 1 or items[0][1] <= 0 or outs[0][1] <= 0:
            continue
        adena = sum(c for i, c, _ in prod if i == ADENA) - sum(c for i, c, t in ing if i == ADENA and not t)
        a, b = items[0][0], outs[0][0]
        e = (Fraction(outs[0][1], items[0][1]), adena, f"multisell/{lid}.xml:entry:{no}", f, line)
        if (a, b) not in edges or e[:2] > edges[(a, b)][:2]:
            edges[(a, b)] = e
    adj = {}
    for (a, b), e in edges.items():
        adj.setdefault(a, []).append((b, e))
    # Per start node, the best (items ratio, adena) path of k exchanges to every node, k <= 8; a path back to the start that beats (1, 0) is a loop.
    # shortcut: best path is picked by ratio then adena, so a loop that only wins through a worse-ratio detour with more adena can be missed; add the full search if a case shows it
    seen = set()
    for s0 in sorted(adj):
        best = {s0: (Fraction(1), 0, ())}
        for _ in range(8):
            nxt = {}
            for a, (r, d, path) in best.items():
                for b, e in adj.get(a, []):
                    cand = (r * e[0], d + e[1], path + (e,))
                    if b not in nxt or cand[:2] > nxt[b][:2]:
                        nxt[b] = cand
            if s0 in nxt and (nxt[s0][0], nxt[s0][1]) > (1, 0):
                r, d, path = nxt[s0]
                ents = tuple(e[2] for e in path)
                if frozenset(ents) not in seen:
                    seen.add(frozenset(ents))
                    add("MULTISELL_LOOP", "loop:" + ">".join(sorted(ents)), path[0][3], path[0][4], f"{len(path)} exchanges from item {s0} back to it: items x{r}, adena {d:+d} per round: " + ", ".join(ents))
                break
            nxt.pop(s0, None)
            best = nxt
    return out
