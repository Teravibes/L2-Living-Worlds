"""Rank every armor set by role and grade from datapack stats (formulas only, no fight sim).
args: dist/game/data [tsv]
tsv: one row per role, grade and set for the server (armor_ranks.tsv): role grade chestId scores..."""
import glob, math, os, sys, xml.etree.ElementTree as ET
D = os.path.join(sys.argv[1], 'stats')
B = {s.tag: {int(x.get('value')): float(x.get('bonus')) for x in s.iter('stat')} for s in ET.parse(os.path.join(D, 'statBonus.xml')).getroot()}
items, shop = {}, set()
for f in glob.glob(os.path.join(D, 'items/*.xml')):
    for it in ET.parse(f).getroot().iter('item'):
        g = {s.get('name'): s.get('val') for s in it.findall('set')}
        st = {s.get('type'): float(s.text) for s in it.iter('stat') if s.text and s.text.strip()}
        items[int(it.get('id'))] = dict(name=it.get('name'), part=g.get('bodypart'), atype=g.get('armor_type', 'NONE'),
            grade=g.get('crystal_type', 'NONE'), price=int(g.get('price', 0)), pdef=st.get('pDef', 0), mp=st.get('maxMp', 0))
for f in glob.glob(os.path.join(sys.argv[1], 'buylists/*.xml')):
    for it in ET.parse(f).getroot().iter('item'):
        if it.get('price') != '0': shop.add(int(it.get('id')))
skills = {}
for f in glob.glob(os.path.join(D, 'skills/*.xml')):
    for sk in ET.parse(f).getroot().iter('skill'):
        eff = []
        for e in sk.iter('effect'):
            if e.get('name') != 'Buff': continue
            for op in e:
                if op.tag not in ('mul', 'add'): continue
                v = op.find('value'); kind = op.find('using')
                val = (v.text if v is not None else op.text) or ''
                if val.strip() and not val.strip().startswith('#'): eff.append((op.tag, op.get('stat'), float(val), kind.get('kind') if kind is not None else None))
        skills[sk.get('id')] = eff
def tmpl(name):
    r = ET.parse(glob.glob(os.path.join(D, f'players/templates/*/{name}.xml'))[0]).getroot()
    s = r.find('staticData'); base = {k: int(s.find('base' + k).text) for k in ('STR', 'DEX', 'CON', 'INT', 'WIT', 'MEN')}
    lv = {int(l.get('val')): l for l in r.iter('level')}
    return base, lambda L: float(lv[L].find('hp').text), lambda L: float(lv[L].find('mp').text)
LEVEL = {'D': 30, 'C': 46, 'B': 56, 'A': 68, 'S': 78}
SLOTS = ('chest', 'legs', 'head', 'gloves', 'feet')
# filler for slots a set leaves empty: the best P.Def piece of that grade for the slot (same for every set of the grade)
fill = {}
for i in items.values():
    if i['part'] in ('gloves', 'feet', 'head', 'legs'):
        k = (i['grade'], i['part']); fill[k] = max(fill.get(k, 0), i['pdef'])
sets = []
for f in glob.glob(os.path.join(D, 'armorsets/*.xml')):
    for s in ET.parse(f).getroot().iter('set'):
        parts = [int(x.get('id')) for x in s if x.tag in ('chest', 'legs', 'head', 'gloves', 'feet') and x.get('id')]
        if not parts or parts[0] not in items: continue
        ch = items[parts[0]]; grade = ch['grade']
        if grade not in LEVEL and grade != 'NONE': continue
        covered = set(); pdef = mp = price = 0
        for p in parts:
            it = items[p]; pdef += it['pdef']; mp += it['mp']; price += it['price']
            covered |= {'chest', 'legs'} if it['part'] in ('fullarmor', 'onepiece') else {it['part']}
        stat = {k.upper(): int(x.get('val')) for x in s if x.tag in ('str', 'dex', 'con', 'int', 'wit', 'men') for k in [x.tag]}
        eff = [e for sk in s.findall('skill') for e in skills.get(sk.get('id'), [])]
        sets.append(dict(chest=parts[0], covered=covered, name=ch['name'], grade=grade, atype=ch['atype'], pdef=pdef, mp=mp, price=price,
                         sold=all(p in shop for p in parts), stat=stat, eff=eff))
def mul(st, stat, bow=False):
    return math.prod(v for t, s, v, k in st['eff'] if t == 'mul' and s == stat and (k is None or (k == 'BOW' and bow)))
def add(st, stat): return sum(v for t, s, v, k in st['eff'] if t == 'add' and s == stat)
def b(stat, base, st): return B[stat][base[stat] + st['stat'].get(stat, 0)] / B[stat][base[stat]]
def defense(st, base, hp, L):
    HP = hp(L) * B['CON'][base['CON'] + st['stat'].get('CON', 0)] + add(st, 'maxHp')
    pd = st['pdef'] + sum(fill.get((GRADE, sl), 0) for sl in SLOTS if sl not in st['covered'])
    return HP * (4 + pd) * mul(st, 'pDef')
def phys(st, base, bow=False, crit=8, hit=0.88):
    dex = base['DEX'] + st['stat'].get('DEX', 0)
    c = crit * B['DEX'][dex] * 10 / 1000; c0 = crit * B['DEX'][base['DEX']] * 10 / 1000
    ce = (1 + c * (2 * mul(st, 'critDmg') - 1)) / (1 + c0)
    h = min(0.98, hit + 0.02 * (6 * (math.sqrt(dex) - math.sqrt(base['DEX'])) + add(st, 'accCombat'))) / hit
    return b('STR', base, st) * mul(st, 'pAtk', bow) * b('DEX', base, st) * mul(st, 'pAtkSpd') * ce * h
def magic(st, base, mpf, L):
    dmg = math.sqrt(b('INT', base, st) * mul(st, 'mAtk')); casts = b('WIT', base, st) * mul(st, 'mAtkSpd')
    maxmp = (mpf(L) * B['MEN'][base['MEN'] + st['stat'].get('MEN', 0)] + st['mp'] + add(st, 'maxMp'))
    return dmg, casts, maxmp, b('MEN', base, st) * mul(st, 'regMp')
FB, FH, _ = tmpl('Gladiator'); MB, MH, MM = tmpl('Sorcerer'); HB, HH, HM = tmpl('Bishop')
print('fighter', FB, 'mage', MB, 'healer', HB, file=sys.stderr)
TSV = len(sys.argv) > 2 and sys.argv[2] == 'tsv'
KEY = {'Heavy damage': 'HEAVY', 'Tank': 'TANK', 'Light damage (melee)': 'LIGHT', 'Light damage (bow)': 'BOW', 'Damage mage': 'MAGE', 'Healer': 'HEALER'}
if TSV:
    print('# role grade chestId scores (100 = best of the role at that grade; fighters: main/second, casters: cast/MP/defense)')
    print('# Generated by tools/gear_data/rank_sets.py dist/game/data tsv. Do not edit by hand.')
ROLES = {'Heavy damage': ('HEAVY', 'LIGHT'), 'Tank': ('HEAVY',), 'Light damage (melee)': ('LIGHT',), 'Light damage (bow)': ('LIGHT',),
         'Damage mage': ('MAGIC', 'LIGHT'), 'Healer': ('MAGIC', 'LIGHT')}
PREV = {'D': 'NONE', 'C': 'D', 'B': 'C', 'A': 'B', 'S': 'A'}
for grade in LEVEL:
    L = LEVEL[grade]; GRADE = grade
    if not TSV: print(f'\n## {grade} grade (level {L})')
    for role, types in ROLES.items():
        rows = []
        for st in (x for x in sets if x['grade'] in (grade, PREV[grade]) and x['atype'] in types):
            tag = ('' if st['grade'] == grade else f"[{st['grade'].replace('NONE', 'NG')}] ") + st['name'] + ('' if st['atype'] == types[0] else f" ({st['atype'].lower()})") + ('' if st['sold'] else ' *')
            tag = (tag, st['chest'])
            if role in ('Heavy damage', 'Tank', 'Light damage (melee)', 'Light damage (bow)'):
                off = phys(st, FB, bow=role.endswith('(bow)')); dfn = defense(st, FB, FH, L)
                rows.append((tag, off, dfn) if role != 'Tank' else (tag, dfn, off))
                if grade == 'B' and role == 'Heavy damage': print('  raw', tag, round(off, 3), st['stat'], [(e[1], e[2]) for e in st['eff']], file=sys.stderr)
            elif role == 'Damage mage':
                dmg, casts, maxmp, reg = magic(st, MB, MM, L)
                rows.append((tag, dmg * casts, dmg * math.sqrt(maxmp * reg), defense(st, MB, MH, L)))
            else:
                dmg, casts, maxmp, reg = magic(st, HB, HM, L)
                rows.append((tag, casts, math.sqrt(maxmp * reg), defense(st, HB, HH, L)))
        if not rows: continue
        best = [max(r[i] for r in rows) for i in range(1, len(rows[0]))]
        rows.sort(key=lambda r: -r[1])
        if TSV:
            for r in rows:
                print('\t'.join([KEY[role], grade, str(r[0][1])] + [f'{100 * r[i] / best[i - 1]:.0f}' for i in range(1, len(r))]) + '\t# ' + r[0][0])
        else:
            print(f'{role}: ' + '; '.join(f"{r[0][0]} " + '/'.join(f'{100 * r[i] / best[i - 1]:.0f}' for i in range(1, len(r))) for r in rows))
