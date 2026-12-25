# Classic P110 skill enchanting (level 76+)

Opening the skill enchant window at a trainer used to disconnect a Classic player (no codec for
ExEnchantSkillList / ExEnchantSkillInfo) and the Classic enchant requests were not mapped. They now work on top
of the unchanged native Interlude enchant system. Deploy GameServer.jar only.

## Level encoding

Native enchant levels are route 1 = 101..130, route 2 = 141..170, route 3 = 201..230. Classic carries them as
(base level, sub level = route * 1000 + enchant 1..30). Any other value is rejected.

## How a Classic player enchants (P110-INT-059)

The Classic client opens skill enchanting from its own skill window (Alt+K), not from the trainer's list, like Mobius
Classic 2.5 Zaken, which never sends ExEnchantSkillList. The enchant button shows only on skills that SkillList marks
CanEnchant. The P110 SkillList codec sets that flag for every skill with a native enchant step the player can take now
(3rd class, level 76, next step in the enchant tree). The info, detail and enchant requests still need the player next
to their class trainer after talking to them, like Interlude. On Classic the trainer's "Enchant skill" link answers with
a short note pointing to Alt+K and sends the skill list again, instead of the Interlude list the client ignores.

## Converted

- ExEnchantSkillList (FE:29): native next-step rows become Classic rows (id, base level, current sub level), one per skill.
- ExEnchantSkillInfo (FE:2A): native single-step info becomes the Classic info for the current state and route.
- D0:0E RequestExEnchantSkillInfo: answered with FE:2A listing the routes the native tree still offers.
- D0:43 RequestExEnchantSkillInfoDetail: answered with FE:5F (SP, success chance, spellbook 6622 when the native
  config needs it for a route's first step). Native rates, SP and book rules are read as is.
- D0:0F RequestExEnchantSkill (type 0, normal): runs the native request. After it, FE:A8 ExEnchantSkillResult and a
  refreshed FE:2A are sent. Native already refreshes the skill list, user info, shortcuts, messages and ExEnchantSkillList.

## Not supported (answered with ActionFailed, no disconnect)

- Enchant types other than normal (safe/blessed, untrain, change route): Interlude has no such system.
- Experience cost: Classic packets have no field for it. It is still charged natively, but not shown.
- Malformed widths or out-of-range sub levels disconnect, like other P110 requests.

## Needs a live Classic check

- The enchant type numbering: only type 0 is treated as normal; confirm the Classic client sends 0 for normal.
- ExEnchantSkillResult is only sent when the native outcome is visible (level changed, or SP spent with
  EnchantSkillKeepLevelOnFail). A failed first-step enchant that costs nothing sends no result packet.
