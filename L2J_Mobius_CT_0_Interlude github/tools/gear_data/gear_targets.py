"""Write the D grade armor and jewelry targets bots buy straight to (gear_targets.tsv), from the datapack.
args: dist/game/data [tsv]
rows: kind type slot itemId  # name
  VALUE   chest and legs of the value set per armor type (Sateriok's calls, by name below)
  LUXURY  the top D chest and legs, bought only when the wealthy test passes
  TOP     the best P.Def D head, gloves, feet (and the best shield defense D shield) an NPC shop sells, of the sets of that armor type
  ALT     a piece that counts as an upgrade though its P.Def is below the top one (a mage's Gloves of Knowledge)
  JEWEL   the top D shop jewelry: Elven Necklace, Elven Earring, Elven Ring (type NONE)
Every VALUE, TOP and JEWEL piece is checked to be sold by an NPC shop (a buylist with merchants); LUXURY and ALT may come second-hand only."""
import glob, os, re, sys, xml.etree.ElementTree as ET
D = sys.argv[1]
shop = set()  # item ids a merchant sells
for f in glob.glob(os.path.join(D, 'buylists/*.xml')):
    text = open(f, encoding='utf8').read()
    if '<npc>' in text:
        shop |= {int(i) for i in re.findall(r'<item id="(\d+)"', text)}
items = {}
for f in glob.glob(os.path.join(D, 'stats/items/*.xml')):
    for it in ET.parse(f).getroot().iter('item'):
        g = {s.get('name'): s.get('val') for s in it.findall('set')}
        st = {s.get('type'): float(s.text) for s in it.iter('stat') if s.text and s.text.strip()}
        items[int(it.get('id'))] = dict(name=it.get('name'), part=g.get('bodypart') or '', atype=g.get('armor_type', 'NONE'),
            grade=g.get('crystal_type', 'NONE'), pdef=st.get('pDef', 0), mdef=st.get('mDef', 0), shld=st.get('rShld', 0))
byname = {i['name']: k for k, i in items.items() if i['grade'] == 'D'}
VALUE = {'HEAVY': ('Mithril Breastplate', 'Mithril Gaiters'), 'LIGHT': ('Mithril Banded Mail', 'Mithril Banded Gaiters'), 'MAGIC': ('Tunic of Knowledge', 'Stockings of Knowledge')}
LUXURY = {'HEAVY': ('Brigandine Tunic', 'Brigandine Gaiters'), 'LIGHT': ('Manticore Skin Shirt', 'Manticore Skin Gaiters'), 'MAGIC': ('Elven Mithril Tunic', 'Elven Mithril Stockings')}
rows = []
for kind, table in (('VALUE', VALUE), ('LUXURY', LUXURY)):
    for t, (chest, legs) in table.items():
        rows += [(kind, t, 'chest', byname[chest]), (kind, t, 'legs', byname[legs])]
def plain(i): return not i['name'].startswith('Shadow Item:') and not i['name'].startswith('Clan Oath')
# the armor types of the sets a head, gloves or boots piece belongs to (none: it fits any set, as GearCatalog.setTypes reads them)
types = {}
for f in glob.glob(os.path.join(D, 'stats/armorsets/*.xml')):
    for s in ET.parse(f).getroot().iter('set'):
        ch = s.find('chest')
        if ch is None or int(ch.get('id')) not in items: continue
        for slot in ('legs', 'head', 'gloves', 'feet'):
            p = s.find(slot)
            if p is not None: types.setdefault(int(p.get('id')), set()).add(items[int(ch.get('id'))]['atype'])
for t in VALUE:
    for slot in ('head', 'gloves', 'feet'):
        c = [k for k, i in items.items() if i['grade'] == 'D' and i['part'] == slot and plain(i) and k in shop and (k not in types or t in types[k])]
        if c: rows.append(('TOP', t, slot, max(c, key=lambda k: (items[k]['pdef'], -k))))
    c = [k for k, i in items.items() if i['grade'] == 'D' and i['part'] == 'lhand' and i['shld'] > 0 and plain(i) and k in shop]
    if c: rows.append(('TOP', t, 'shield', max(c, key=lambda k: (items[k]['shld'], -k))))
rows.append(('ALT', 'MAGIC', 'gloves', byname['Gloves of Knowledge']))
for name, slot in (('Elven Necklace', 'neck'), ('Elven Earring', 'ear'), ('Elven Ring', 'ring')):
    rows.append(('JEWEL', 'NONE', slot, byname[name]))
for kind, t, s, i in rows:
    if kind in ('VALUE', 'TOP', 'JEWEL') and i not in shop:
        sys.exit(f'{kind} {t} {s} {items[i]["name"]} ({i}) is sold by no NPC shop')
out = ['# kind type slot itemId (D grade targets; written by tools/gear_data/gear_targets.py, do not edit by hand)']
out += [f'{k}\t{t}\t{s}\t{i}\t# {items[i]["name"]}' for k, t, s, i in rows]
open(sys.argv[2] if len(sys.argv) > 2 else 'gear_targets.tsv', 'w').write('\n'.join(out) + '\n')
