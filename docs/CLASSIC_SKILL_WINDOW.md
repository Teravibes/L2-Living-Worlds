# Classic skill window (Alt+K Learn tab)

- The core only carries a hook: `P110LearnSkillPackets.setSkillWindowLearning(BiPredicate<Player, int[]>)`. It is off (null) unless a module registers it (Living Services 0.5.8+, feature "Skill Window Learning", off by default).
- With the hook off, every Classic and Interlude byte and behaviour is unchanged.
- With the hook on, Classic clients get: the 0x90 Learn tab list after every skill list send (learnable now plus next class skills), FE:FC class skill info for any offered class skill (with or without a trainer), and trainerless class learning (0x7C, type CLASS, no valid trainer) handed to the module as {skillId, level}. Fishing and pledge learning still need their trainer. Interlude clients never get 0x90.
- Deploy: GameServer.jar only.
- Live checks still needed on a Classic client: Alt+K Learn tab list, the info pane, learning a skill, and the trainer window's class skill info pane while the hook is on (it now answers with FE:FC instead of 0x91).
