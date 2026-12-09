#!/usr/bin/env python3
"""Weapon types each class trains, read from the weapon passives (masteries) in its skill trees, its earlier classes
included. Writes the table the bot weapon ladder reads. Run: cd dist/game && python3 ../../tools/gear_data/class_weapons.py data
> modules/living-population/data/class_weapons.tsv
Columns: classId, name, tier (0 start .. 3 third class), parentId (-1 none), weapon types (comma list, MAGIC for casters,
empty when the class trains none; from the second class on a line keeps only the bow or the dagger its own masteries
train), twoHanded (1 when a mastery asks for a two-handed weapon), shield (1 with Shield Mastery)."""
import glob, os, re, sys

D = sys.argv[1] if len(sys.argv) > 1 else 'data'
TIERS = ['StartingClass', '1stClass', '2ndClass', '3rdClass']
MYSTIC_ROOTS = {10, 25, 38, 49}  # human, elven, dark elven and orc mystic
NAMED = {'Blunt Mastery': {'BLUNT'}}  # masteries the datapack gives no weapon condition

passive = {}  # skill id -> (weapon types, two-handed, shield)
for f in glob.glob(D + '/stats/skills/*.xml'):
	for m in re.finditer(r'<skill id="(\d+)"[^>]*name="([^"]*)"[^>]*>(.*?)</skill>', open(f, encoding='utf-8').read(), re.S):
		body = m[3]
		if '<operateType>P</operateType>' not in body:
			continue
		kinds = set()
		for k in re.findall(r'<using kind="([A-Z_ ,]+)"', body):
			kinds |= {x.strip() for x in k.replace(',', ' ').split()}
		kinds |= NAMED.get(m[2], set())
		weapons = kinds - {'LIGHT', 'HEAVY', 'MAGIC', 'SHIELD', 'SIGIL'}
		shield = 'SHIELD' in kinds and 'Shield Mastery' in m[2]
		if weapons or shield:
			passive[int(m[1])] = (weapons, 'slot="lrhand"' in body, shield)

classes = {}
for f in glob.glob(D + '/stats/players/skillTrees/*/*.xml'):
	tier = TIERS.index(os.path.basename(os.path.dirname(f)))
	for m in re.finditer(r'<skillTree type="classSkillTree" classId="(\d+)"(?: parentClassId="(\d+)")?>(.*?)</skillTree>', open(f, encoding='utf-8').read(), re.S):
		classes[int(m[1])] = (os.path.basename(f)[:-4], tier, int(m[2]) if m[2] else -1, {int(x) for x in re.findall(r'skillId="(\d+)"', m[3])})

def chain(c):
	while c in classes:
		yield c
		c = classes[c][2]

print('# classId\tname\ttier\tparentId\tweapons\ttwoHanded\tshield')
for c in sorted(classes):
	name, tier, parent, _ = classes[c]
	ids = set().union(*(classes[x][3] for x in chain(c)))
	if any(x in MYSTIC_ROOTS for x in chain(c)):
		weapons, two, shield = {'MAGIC'}, False, False
	else:
		weapons, two, shield = set(), False, False
		for i in ids & passive.keys():
			weapons |= passive[i][0]
			two |= passive[i][1]
			shield |= passive[i][2]
		if tier >= 2 and {'BOW', 'DAGGER'} <= weapons:
			# the first class (Rogue, Elven Scout, Assassin) trains both; from the second class on the line is either an
			# archer or a dagger class, so keep only the one its own second and third class masteries train
			own = set().union(*(passive[i][0] for x in chain(c) if classes[x][1] >= 2 for i in classes[x][3] & passive.keys()))
			weapons -= {'BOW', 'DAGGER'} - own
	print(f"{c}\t{name}\t{tier}\t{parent}\t{','.join(sorted(weapons))}\t{int(two)}\t{int(shield)}")
