"""High-priority recipe inventory: shots, top armor sets, top weapons, dual-sword parts. args: dist/game/data"""
import glob, os, re, sys, xml.etree.ElementTree as ET
D = sys.argv[1]
items = {}
for f in glob.glob(os.path.join(D, 'stats/items/*.xml')):
    for it in ET.parse(f).getroot().iter('item'):
        g = {s.get('name'): s.get('val') for s in it.findall('set')}
        st = {s.get('type'): s.text for s in it.iter('stat')}
        num = lambda k: float(st[k]) if st.get(k) and re.match(r'^[\d.]+$', st[k].strip()) else 0
        items[int(it.get('id'))] = dict(name=it.get('name'), type=it.get('type'), grade=g.get('crystal_type', 'NONE'),
            wtype=g.get('weapon_type'), part=g.get('bodypart'), magic=g.get('is_magic_weapon') == 'true',
            patk=num('pAtk'), matk=num('mAtk'), price=int(g.get('price', 0)), etc=g.get('etcitem_type'))
npcs = {}
for f in glob.glob(os.path.join(D, 'stats/npcs/*.xml')):
    for n in ET.parse(f).getroot().iter('npc'):
        npcs[int(n.get('id'))] = n
giran = set(int(x) for x in re.findall(r'<npc id="(\d+)"', open(os.path.join(D, 'spawns/Giran/GiranNPCs.xml')).read()))
sold = {}  # item -> set of seller names
for b in glob.glob(os.path.join(D, 'buylists/*.xml')):
    npc = int(os.path.basename(b)[:-4]) // 100
    if npc == 31756 or npc not in npcs or npcs[npc].get('type') not in ('Merchant', 'Fisherman', 'PetManager'): continue  # GM/custom lists out
    for it in ET.parse(b).getroot().iter('item'):
        if it.get('price') != '0':
            sold.setdefault(int(it.get('id')), set()).add(('Giran ' if npc in giran else '') + npcs[npc].get('name'))
recipes = {}  # product -> [(recipe item, rate, craftLevel)]
for r in ET.parse(os.path.join(D, 'Recipes.xml')).getroot().iter('item'):
    p = r.find('production')
    if r.get('type') == 'dwarven':
        recipes.setdefault(int(p.get('id')), []).append((int(r.get('recipeId')), int(r.get('successRate')), int(r.get('craftLevel'))))
# sources of each recipe item: death drops and spoil, per npc
src = {}
for nid, n in npcs.items():
    dl = n.find('dropLists')
    if dl is None: continue
    for kind in dl:
        for it in kind.iter('item'):
            src.setdefault(int(it.get('id')), []).append((nid, kind.tag, float(it.get('chance', 0))))
        for grp in kind.findall('group'):  # grouped: per-kill chance = group chance x item share
            for it in grp.findall('item'):
                lst = src[int(it.get('id'))]
                lst[[i for i, e in enumerate(lst) if e[0] == nid and e[1] == kind.tag][-1]] = (nid, kind.tag, float(grp.get('chance')) * float(it.get('chance', 0)) / 100)
def where(rid):
    out = []
    s = sold.get(rid)
    if s: out.append('shop: ' + ', '.join(sorted(s)))
    raids = [(npcs[n].get('name'), int(npcs[n].get('level'))) for n, k, c in src.get(rid, []) if npcs[n].get('type') in ('RaidBoss', 'GrandBoss')]
    mobs = [(int(npcs[n].get('level')), k, c) for n, k, c in src.get(rid, []) if npcs[n].get('type') not in ('RaidBoss', 'GrandBoss')]
    for kind in ('drop', 'spoil'):
        m = [x for x in mobs if x[1] == kind]
        if m: out.append(f"{kind} {len(m)} mobs lv{min(x[0] for x in m)}-{max(x[0] for x in m)}, best {max(x[2] for x in m):.3g}%")
    if raids: out.append('raid: ' + ', '.join(f'{a} {b}' for a, b in sorted(set(raids), key=lambda x: x[1])[:4]) + (' +more' if len(set(raids)) > 4 else ''))
    return '; '.join(out) or 'no source found'
made_from = {}  # product -> ingredients with a recipe, from any multisell (Sealed pieces unsealed at a blacksmith)
for f in glob.glob(os.path.join(D, 'multisell/**/*.xml'), recursive=True):
    try: root = ET.parse(f).getroot()
    except ET.ParseError: continue
    for e in root.iter('item'):
        for pr in e.findall('production'):
            ing = [int(i.get('id')) for i in e.findall('ingredient') if int(i.get('id')) in recipes]
            if ing: made_from.setdefault(int(pr.get('id')), ing)
def recipe_line(pid):
    rs = recipes.get(pid)
    if not rs and pid in made_from:
        sub = made_from[pid][0]
        return f"{items[pid]['name']}: via {recipe_line(sub)}"
    if not rs: return f"{items[pid]['name']}: NO RECIPE"
    return f"{items[pid]['name']}: " + ' | '.join(f"{items[r]['name'] if r in items else r} ({rate}%, craft {cl}) [{where(r)}]" for r, rate, cl in sorted(rs, key=lambda x: -x[1]))
mode = sys.argv[2]
if mode == 'shots':
    for nm in ('Soulshot', 'Blessed Spiritshot'):
        for g in 'DCBAS':
            pid = next(i for i, x in items.items() if x['grade'] == g and re.fullmatch(nm + r':? \(?' + g + r'[- ]?[Gg]rade\)?', x['name']))
            print(recipe_line(pid), '| product sold:', ', '.join(sorted(sold.get(pid, []))) or 'no')
elif mode == 'names':
    for i, x in items.items():
        if re.search(sys.argv[3], x['name']): print(i, x['name'], x['grade'], x['type'], x['part'], x['etc'])
elif mode == 'weapons':
    for g in 'DCBAS':
        print(f'\n## {g}')
        by = {}
        for i, x in items.items():
            if x['type'] == 'Weapon' and x['grade'] == g and x['wtype'] not in ('ETC', 'FISHINGROD', None) and ' - ' not in x['name'] and 'Shadow' not in x['name'] and 'Common' not in x['name']:
                key = (x['wtype'], 'magic' if x['magic'] else ('2h' if x['part'] == 'lrhand' and x['wtype'] in ('SWORD', 'BLUNT') else ''))
                by.setdefault(key, []).append(i)
        for key in sorted(by):
            ids = sorted(by[key], key=lambda i: -(items[i]['matk'] if key[1] == 'magic' else items[i]['patk']))
            top = items[ids[0]]['matk'] if key[1] == 'magic' else items[ids[0]]['patk']
            row = []
            for i in ids:
                v = items[i]['matk'] if key[1] == 'magic' else items[i]['patk']
                flag = ('G' if any(s.startswith('Giran') for s in sold.get(i, [])) else 'S' if i in sold else '') + ('' if i in recipes else 'x')
                row.append(f"{items[i]['name']} {100 * v / top:.0f}{'(' + flag + ')' if flag else ''}")
            print(f"{key[0]}{' ' + key[1] if key[1] else ''} [top {top:.0f}]: " + '; '.join(row))
elif mode == 'duals':
    for f in glob.glob(os.path.join(D, 'multisell/*.xml')):
        root = ET.parse(f).getroot()
        for e in root.iter('item'):
            prod = [int(p.get('id')) for p in e.findall('production')]
            ing = [int(p.get('id')) for p in e.findall('ingredient')]
            if prod and items.get(prod[0], {}).get('wtype') == 'DUAL' and sum(1 for i in ing if items.get(i, {}).get('type') == 'Weapon') >= 1:
                p = items[prod[0]]
                print(p['grade'], int(p['patk']), p['name'], '<=', ' + '.join(items[i]['name'] for i in ing if items.get(i, {}).get('type') == 'Weapon'), '|', os.path.basename(f), [npcs[int(n.text)].get('name') for n in root.iter('npc') if int(n.text) in npcs][:2])
elif mode == 'item':
    for pid in map(int, sys.argv[3].split(',')):
        print(recipe_line(pid), '| sold:', ', '.join(sorted(sold.get(pid, []))) or 'no')
if mode == 'armor':
    SETS = {'D': ['Clan Oath Armor', 'Clan Oath Brigandine', 'Clan Oath Aketon', 'Brigandine Tunic', 'Manticore Skin Shirt', 'Mithril Tunic', 'Tunic of Knowledge'],
            'C': ['Plated Leather', 'Full Plate Armor', 'Karmian Tunic', 'Divine Tunic'],
            'B': ['Leather Armor of Doom', 'Blue Wolf Breastplate', 'Doom Plate Armor', 'Avadon Robe', 'Blue Wolf Tunic'],
            'A': ['Majestic Plate Armor', 'Tallum Plate Armor', 'Armor of Nightmare', 'Dark Crystal Leather Armor', 'Majestic Leather Armor', 'Dark Crystal Robe', 'Majestic Robe', 'Tallum Tunic'],
            'S': ['Imperial Crusader Breastplate', 'Draconic Leather Armor', 'Major Arcana Robe']}
    byname = {}
    for f in glob.glob(os.path.join(D, 'stats/armorsets/*.xml')):
        for s in ET.parse(f).getroot().iter('set'):
            parts = [int(x.get('id')) for x in s if x.tag in ('chest', 'legs', 'head', 'gloves', 'feet', 'shield') and x.get('id')]
            if parts and parts[0] in items: byname.setdefault(items[parts[0]]['name'], parts)
    for g, names in SETS.items():
        print(f'\n## {g}')
        for nm in names:
            print(f'- {nm}:')
            for p in byname[nm]:
                gs = any(x.startswith('Giran') for x in sold.get(p, []))
                print(f"    {items[p]['name']}: " + ('SOLD IN GIRAN' if gs else recipe_line(p).split(': ', 1)[1]))
if mode == 'dualtop':
    best = {}
    for f in glob.glob(os.path.join(D, 'multisell/*.xml')):
        for e in ET.parse(f).getroot().iter('item'):
            prod = [int(p.get('id')) for p in e.findall('production')]
            ing = [int(p.get('id')) for p in e.findall('ingredient') if items.get(int(p.get('id')), {}).get('wtype') == 'SWORD']
            if prod and items.get(prod[0], {}).get('wtype') == 'DUAL' and len(ing) >= 2:
                p = items[prod[0]]
                best.setdefault(p['grade'], []).append((p['patk'], p['name'], tuple(ing)))
    for g in 'DCBAS':
        rows = sorted(set(best.get(g, [])), reverse=True)
        if not rows: print(g, 'none'); continue
        top = rows[0][0]
        print(f'\n## {g} top {top:.0f}: ' + '; '.join(f'{n} {100 * a / top:.0f}' for a, n, _ in rows[:6]))
        for i in sorted({i for a, n, ing in rows if a >= top * 0.97 for i in ing}):
            print('   part', recipe_line(i), '| sold:', ', '.join(sorted(sold.get(i, []))) or 'no')
if mode == 'wtop':
    for g in 'DCBAS':
        print(f'\n## {g}')
        by = {}
        for i, x in items.items():
            if x['type'] == 'Weapon' and x['grade'] == g and x['wtype'] not in ('ETC', 'FISHINGROD', None) and ' - ' not in x['name'] and 'Shadow' not in x['name'] and 'Common' not in x['name'] and '*' not in x['name'] and x['price'] > 0:
                key = x['wtype'] + (' magic' if x['magic'] else (' 2h' if x['part'] == 'lrhand' and x['wtype'] in ('SWORD', 'BLUNT') else ''))
                by.setdefault(key, []).append(i)
        for key in sorted(by):
            val = (lambda i: items[i]['matk']) if key.endswith('magic') else (lambda i: items[i]['patk'])
            ids = sorted(by[key], key=lambda i: -val(i)); top = val(ids[0])
            def tag(i):
                if any(s.startswith('Giran') for s in sold.get(i, [])): return 'Giran shop'
                if i in sold: return 'shop'
                r = recipe_line(i).split(': ', 1)[1]
                return 'no recipe' if r == 'NO RECIPE' else 'recipe'
            print(f"{key}: " + '; '.join(f"{items[i]['name']} {100 * val(i) / top:.0f} ({tag(i)})" for i in ids[:5]))
            print('   top: ' + recipe_line(ids[0])[:260])
if mode == 'goals':
    # The seed recipe goals file: tier 1 shots, tier 2 the top armor not sold in Giran, the top weapons and the dual parts.
    byname = {}
    for f in glob.glob(os.path.join(D, 'stats/armorsets/*.xml')):
        for s in ET.parse(f).getroot().iter('set'):
            parts = [int(x.get('id')) for x in s if x.tag in ('chest', 'legs', 'head', 'gloves', 'feet', 'shield') and x.get('id')]
            if parts and parts[0] in items: byname.setdefault(items[parts[0]]['name'], parts)
    SETS = ['Brigandine Tunic', 'Manticore Skin Shirt', 'Mithril Tunic', 'Plated Leather', 'Full Plate Armor', 'Karmian Tunic', 'Divine Tunic',
            'Leather Armor of Doom', 'Blue Wolf Breastplate', 'Doom Plate Armor', 'Avadon Robe', 'Blue Wolf Tunic', 'Majestic Plate Armor', 'Tallum Plate Armor',
            'Armor of Nightmare', 'Dark Crystal Leather Armor', 'Majestic Leather Armor', 'Dark Crystal Robe', 'Majestic Robe', 'Tallum Tunic',
            'Imperial Crusader Breastplate', 'Draconic Leather Armor', 'Major Arcana Robe']
    WEAPONS = ['Elven Long Sword', 'Bonebreaker', 'Mithril Dagger', 'Glaive', 'Light Crossbow', 'Atuba Hammer', 'Scallop Jamadhr', 'Claymore',
               'Samurai Longsword', 'Berserker Blade', 'Yaksa Mace', 'Dwarven Hammer', "Deadman's Staff", 'Eminence Bow', 'Crystal Dagger', 'Great Pata', 'Orcish Poleaxe', 'Ecliptic Sword',
               'Sword of Damascus', 'Guardian Sword', "Deadman's Glory", 'Star Buster', 'Staff of Evil Spirits', 'Bow of Peril', "Demon's Dagger", 'Bellion Cestus', 'Lance', "Wizard's Tear",
               "Sirra's Blade", 'Sword of Ipos', "Shyeed's Bow", 'Naga Storm', "Sobekk's Hurricane", "Tiphon's Spear", "Behemoth's Tuning Fork", 'Branch of the Mother Tree', "Themis' Tongue", "Barakiel's Axe",
               'Forgotten Blade', "Heaven's Divider", 'Angel Slayer', 'Draconic Bow', 'Shining Bow', 'Basalt Battlehammer', 'Dragon Hunter Axe', 'Imperial Staff', 'Demon Splinter', 'Saint Spear',
               'Spinebone Sword', 'Spirit Sword', 'Shamshir', 'Katana', 'Raid Sword', 'Tallum Blade', "Dark Legion's Edge"]
    wid = {}
    for i, x in items.items():
        if x['type'] == 'Weapon' and x['name'] in WEAPONS and ' - ' not in x['name']: wid.setdefault(x['name'], i)
    targets = [(1, i) for i, x in items.items() if x['type'] == 'EtcItem' and re.fullmatch(r'(Soulshot|Blessed Spiritshot):? \(?[DCBAS][- ]?[Gg]rade\)?', x['name'])]
    targets += [(2, p) for nm in SETS for p in byname[nm] if not any(s.startswith('Giran') for s in sold.get(p, []))]
    missing = [w for w in WEAPONS if w not in wid]
    DUAL_PARTS = {'Spinebone Sword', 'Spirit Sword', 'Shamshir', 'Katana', 'Raid Sword', 'Tallum Blade', "Dark Legion's Edge"}
    def wkey(x):
        return x['grade'] + '-' + x['wtype'] + ('-MAGIC' if x['magic'] else ('-2H' if x['part'] == 'lrhand' and x['wtype'] in ('SWORD', 'BLUNT') else ''))
    def wval(x):
        return x['matk'] if x['magic'] else x['patk']
    # Each weapon type of each grade, among the weapons a bot can craft: the best one sets 100 and the others rank under it.
    pool = {}
    for i, x in items.items():
        if x['type'] == 'Weapon' and x['grade'] in 'DCBAS' and x['wtype'] not in ('ETC', 'FISHINGROD', None) and ' - ' not in x['name'] and '*' not in x['name'] and x['price'] > 0 and i in recipes:
            pool.setdefault(wkey(x), []).append(i)
    group = {}
    for key, ids in pool.items():
        top = max(wval(items[i]) for i in ids) or 1
        for i in ids:
            if items[i]['name'] not in DUAL_PARTS:
                group[i] = f"{key}/{round(100 * wval(items[i]) / top)}"
    targets += [(2, wid[w]) for w in WEAPONS if w in wid]
    # Tier 3: the weaker weapons of each type a crafter can make and Giran does not sell, worth finding while nothing better is.
    tops = {wid[w] for w in WEAPONS if w in wid}
    targets += [(3, i) for key in sorted(pool) for i in sorted(pool[key], key=lambda i: -wval(items[i])) if (i not in tops) and not any(x.startswith('Giran') for x in sold.get(i, []))]
    seen = set(); rows = []
    for tier, pid in targets:
        prod = pid if pid in recipes else (made_from.get(pid, [None])[0])
        for rid, rate, cl in recipes.get(prod, []):
            if rid in seen or not any(True for _ in src.get(rid, [])): continue
            seen.add(rid)
            g = items[pid]['grade'] if items[pid]['grade'] != 'NONE' else 'D'
            rows.append((tier, 'DCBAS'.index(g), rid, g, items[rid]['name'], items[pid]['name'], group.get(pid, '')))
    print('# Recipe goals: recipes the server wants found, posted to the wanted list when bots near the grade and nobody holds one.')
    print('# Columns: recipe item id, grade (D C B A S), tier (1 shots, 2 top gear and dual parts, 3 weaker weapons), town the want')
    print('# is posted in, and for a weapon its group/rank (type and grade / its attack as a share of the best). A goal is not')
    print('# wanted once a better one of its group is held. Rest of the line is a note.')
    print('# Generated from the datapack (only recipes some monster drops or spoils); edit freely.')
    for tier, _, rid, g, rn, pn, grp in sorted(rows, key=lambda r: r[:3]):
        print(f"{rid}\t{g}\t{tier}\t{'Gludio' if g == 'D' else 'Giran'}" + (f"\t{grp}" if grp else '') + f"\t# {rn} -> {pn}")
    print(f'# weapons not found by name: {missing}', file=sys.stderr)
