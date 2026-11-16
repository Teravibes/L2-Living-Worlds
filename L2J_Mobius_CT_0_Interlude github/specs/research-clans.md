# Research: clan rules (server source, 2026-10-19, Haiku trace; spot-check before porting)

## Level-up items (levels 3-5)
- 1419 Blood Mark: no quest; drops from Blood Queen 18001 (npcs/18000-18099.xml:73, chance 41.1821%); ClanMaster help 9000-03.htm:11. Also custom multisell 600024 (10,000,000 adena).
- 3874 Alliance Manifesto: Q00501 Proof of Clan Alliance (start Sir Kristof Rodemai 30756, leader only, clan level exactly 3; Kalis poison + herbs from 3 monsters, Blood of Eva, Athrea's chests 10,000 adena, Voucher of Faith; reward 120,000 exp + 3874, Q00501:276-344). Also multisell 600024 (20,000,000).
- 3870 Seal of Aspiration: Q00503 Pursuit of Clan Ambition (start Gustaf 30760, leader only, clan level exactly 4; eggs, Power Stones, Nebulite Crystals, 6 Imperial Keys, Scepter of Judgement; reward 250,000 exp + 3870). Also multisell 600024 (40,000,000).
- Note: multisell 600024 is under data/multisell/custom: check whether it is a stock or custom shop before letting bots buy from it.

## Reputation
- Gains: raid ranking reset (RaidBossPointsManager.java:106-173; ranks 1-10: 1250/900/700/600/450/350/300/200/150/100, 11-50: 25, 51-100: 12; Feature.ini:354-365; reset schedule not checked); Q00508 30-140 per boss, Q00509 130-465, Q00510 50 per Claw; clan-war (mutual) or same-siege PvP kill +2 (`ReputationScorePerKill`, Player.doDie; old L2J amount since Nov 16 2026); castle take 1500 (capped by former owner's rep) / defend 750 (Castle.java:991-1009); academy graduation 400..170 (Player.setPlayerClass; old L2J since Nov 16 2026); hero 1000 (Hero.java:920); Festival of Darkness 200 (SevenSignsFestival.java:1109,1132). Member level-up: none.
- Losses: war or siege death -2; losing a castle -3000; Royal Guard 5000, Knight Unit 10000 (Clan.java:1929,1933); clan skills (RequestAcquireSkill.java:127-148); clan levels 6-8 cost 10000/20000/40000 with 30/80/120 members (Feature.ini; C5 patch notes since Nov 16 2026).

## Members and joining
- Max main members (Clan.java:617-654): level 0 = 10, 1 = 15, 2 = 20, 3 = 30, 4+ = 40. Academy 20; Royal Guard / Knights 20 (30 at level 11).
- Levels 6/7/8 need 30/80/120 members (Feature.ini; C5 table since Nov 16 2026): 80 and 120 exceed the main pledge (40), so they need academy / royal guard / knight sub-units.
- Join: inviter needs INVITE_MEMBER; target not in a clan, no join penalty; academy only below 40 and before 2nd class; clan not full (Clan.java:2227-2294). Player.ini: DaysBeforeJoinAClan 1, DaysBeforeCreateAClan 10, DaysToPassToDissolveAClan 7, AltClanMembersForWar 15.

## Warehouse
- Deposit: any member, clan level 1+ (ClanWarehouse.java:65-76). Withdraw: only the leader unless AltMembersCanWithdrawFromClanWH (Player.ini:622, off).
- Loads with the clan without anyone online (Clan.java:138,169-170). Bulk save does nothing when the leader is offline (ClanWarehouse.getOwner, ItemContainer.updateDatabase 578-580); per-item saves do: trace Item.updateDatabase before writing to it from cold code.
- Clan adena pays castle/hall fees (Castle.java:189-201).
