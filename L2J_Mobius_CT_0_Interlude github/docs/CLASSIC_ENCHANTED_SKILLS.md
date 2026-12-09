# Classic P110 enchanted skills

Native Interlude enchanted levels (route 1 = 101-130, route 2 = 141-170, route 3 = 201-230) are shown to the Classic client as (base level, sub level = route * 1000 + enchant), the Zaken convention (`SkillData`: `subLevelCategory * 1000 + n`).
The route arithmetic is `P110SkillEnchantPackets.nativeLevel/subLevel`; `P110EnchantedSkillPackets.level(id, nativeLevel)` and `.sub(nativeLevel)` apply it to every outgoing skill-level field.

| Direction | Packet | Level field | Sub level field |
|---|---|---|---|
| out | SkillList 0x5F | base level | sub |
| out | AbnormalStatusUpdate 0x85 and party buff rows (`buffRow`) | base level of the display level | sub |
| out | ShortBuffStatusUpdate 0xFA | base level | sub |
| out | ShortcutInit 0x45 / ShortcutRegister 0x44 (skill) | base level | sub |
| out | GMViewSkillInfo 0x97 | base level | sub |
| out | SkillCoolTime 0xC7 | base level | none (Zaken has no sub field) |
| out | MagicSkillUse 0x48 | base level | none (the Zaken packet has no sub field) |
| in | RequestShortcutReg 0x3D (skill) | native level restored from the sub level | invalid sub levels are rejected |

- Base level = `SkillData.getMaxLevel(id)`, the top non-enchanted level (equals `baseLevel` in `EnchantSkillTreeData.xml`). Below native level 101 nothing changes.
- A native level outside every route (131-140, 171-200, 231+) is sent as the base level with sub 0; no stock or module data has one.
- Not mapped: the "can enchant" flag of SkillList (stays 0).
- The Classic client needs a skillgrp/skillname row per (skill, base level, sub) it should display; stock Skillgrp has them for 245 of the 258 enchantable stock skills, new module skills need their own rows.
- Test: `bash tests/run_protocol.sh P110EnchantedSkillTest`.
