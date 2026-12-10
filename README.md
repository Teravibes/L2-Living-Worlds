<p align="center">
  <img src="docs/images/banner.jpg" alt="Living Worlds, Lineage II" width="100%">
</p>

# Interlude: Living World

An offline, single-player Lineage 2 Interlude server where the world plays itself.

Log in alone and the towns are still full. Hundreds of living bots start at level 1 and play the game
around you: they hunt, quest, craft, keep stalls in town, found clans and take castles. The world keeps
moving while you are away, and everything is saved across restarts.

Built on **L2J Mobius CT_0 Interlude**. Free, non-commercial, and in active development.

**[Download](https://livingworlds.pages.dev/download.html)** · **[Wiki](https://livingworlds.pages.dev/wiki.html)** · **[Modules](https://livingworlds.pages.dev/modules.html)** · **[Discord](https://discord.gg/6KTyDG55PA)**

> Lineage 2 and all related assets are trademarks of NCSOFT. This is a non-commercial fan project and is
> not affiliated with or endorsed by NCSOFT. The game client is not included.

---

## What is in the world

**Living Population.** 500 bots by default, or any number you set. Each is born at level 1 in its race's
starting village, hunts zones that fit its level, buys potions, shots and gear, saves up for upgrades,
does its class changes and travels to its next spot. Strong bots team up and take on raid bosses.

**Living clans.** Bots found clans, recruit, raise the clan level, learn clan skills and run academies.
They bid for clan halls, hold castles, set taxes and fight sieges, each with its own crest.

**A real market.** Bots keep offline stalls with the loot they hunted and the gear they crafted, and post
buy orders for what they need. The Market tab on the Community Board lists every stall with search and
filters. Open your own store or buy order and the bots come to trade with you.

**Crafters on order.** Dwarf crafters work at their own level and learn the recipes they find. Whisper a
crafter to craft an item, order materials and shots, or ask one to open shop in your town.

**Quests and class changes.** Bots do the real quests, class change quests included, and hunt the quest
monsters for them.

**Trade chat that means it.** Bots post WTS and WTB ads for goods they really own or need, and answer
yours.

**Parties when you want one.** Shout LFM or LFP and a level-matched phantom party walks over and joins
you. Lead it from party chat: assist, hold, pull, raid orders, buffs on request and more. Type `.alt`
and the name of one of your own characters to bring it into your party, played by the party AI.

**The solo endgame.** Grand Olympiad with a roster of nobles every evening, Seven Signs on your own
schedule, raid bosses raced by bot clans, PvP and duels where phantoms fight back with their class
playstyle.

**The chat brain (optional).** An LLM gives the bots their voices in whisper, trade and shout, and they
remember the players they meet. Run it locally with Ollama or KoboldCPP, or online with DeepSeek,
OpenAI, Groq, OpenRouter or Mistral. The server plays fully without it.

Everything else is stock Interlude (Chronicle 6) gameplay from the L2J Mobius core.

---

## Quick start (Windows)

You do not need to install Java or a database. Both come inside the pack.

1. Download the **full pack** from the [download page](https://livingworlds.pages.dev/download.html).
   A patch on its own is not a complete installation.
2. Extract the whole ZIP to a folder you can write to, for example `C:\Games\LivingWorld`.
3. Open `LivingWorld.exe` and press **Play**. The first start takes longer while the database is set
   up. Wait for the Ready message.
4. Point your game client at `127.0.0.1` (see below) and log in.

Accounts are created on first login. Any username gives a normal player account. The username `admin`
gives a GM account: its characters get master access in game, so `//admin` works with no database
editing.

Use **Stop** in the launcher when you finish, so the server shuts down cleanly. Updates come through
**Check for updates** in the launcher and keep your world and your changed settings.

### The game client

You need your own **Lineage 2 Interlude** client. Either use the
[pre-configured L2.exe](https://www.mediafire.com/file/4rom0v9yuc7za4y/L2.exe/file) (rename your
client's `system/L2.exe` to `L2.bin` first, then put the new `L2.exe` in its place), or set the login
server in `system/l2.ini` to `127.0.0.1` with an Interlude config editor.

A compatible **Classic** client also works and plays the same Interlude world. Ask on the
[Discord](https://discord.gg/6KTyDG55PA) for it. Server side details are in
[docs/CLASSIC_P110.md](docs/CLASSIC_P110.md).

---

## Make it yours

**Launcher.** One window starts the database, login server, game server and the optional chat brain,
with a status light for each. It also backs up and restores your world, and updates the server.

**Config editor.** Over two thousand settings without opening a file: rates and drops, the bot
population, phantom playstyles, bot clans and crests. A save changes only the values you touched.
Every setting also lives in plain `.ini` files under `dist/game/config/` if you prefer.

**Modules.** Optional features packaged as a folder in `game/modules/`: buffers, shops, quest and
recipe books, events, taming and more, written by players. Enable, disable or remove them from the
launcher's Modules window. Reviewed modules are listed in the
[module catalog](https://livingworlds.pages.dev/modules.html). Modules run as code on your server, so
only install ones you trust. To write your own, see
[docs/MODULE_AUTHORING_GUIDE.md](docs/MODULE_AUTHORING_GUIDE.md).

---

## Optional: the chat brain

In the launcher, open **Settings** and choose **Set up / configure brain...**, or run
`brain\setup_brain.bat` inside the pack. The setup installs Python if needed and lets you pick a local
model (Ollama, KoboldCPP) or an online provider with an API key. Then turn on
**Start the FPC brain with the server** in Settings.

From source on Linux or macOS:

```bash
cd "L2J_Mobius_CT_0_Interlude github"
./setup_brain.sh
```

---

## Building from source

For developers who want to change the server. You need a full **JDK 25** (the server compiles
datapack scripts at runtime) and **Apache Ant**.

```bash
cd "L2J_Mobius_CT_0_Interlude github"
ant
```

To build the full Windows pack locally, run `dist/launcher/build-pack.bat`. See
[dist/launcher/README.md](L2J_Mobius_CT_0_Interlude%20github/dist/launcher/README.md) for launcher
options and running against your own MySQL or MariaDB.

### Repository layout

```
L2J_Mobius_CT_0_Interlude github/   the server project (the folder name has a space)
  java/                             game and login server source
  dist/game/                        config, data, datapack scripts and modules
  dist/launcher/                    pack builder and updater
  dist/launcher-app/                LivingWorld.exe launcher source (.NET 8)
  fpc_brain.py, brain_service/      the optional chat brain
  tools/l2admin/                    the config editor
  tests/                            Java, Python and JavaScript tests
docs/                               Classic client notes, module framework and guides
fpc data/                           geodata and world map assets for the editor
```

---

## Community and support

Questions, bug reports and suggestions go to the [Discord](https://discord.gg/6KTyDG55PA). Guides for
in-game commands and features are in the [wiki](https://livingworlds.pages.dev/wiki.html).

This repository is a copy of the project's main branch. New releases and patch notes are posted on the
[website](https://livingworlds.pages.dev) and the Discord.

If you enjoy it and want to help with hosting costs, you can
[buy me a coffee](https://buymeacoffee.com/industrialeve). Always optional.

---

## Credits and license

A fork of **[L2J Mobius](https://l2jmobius.org/)** (CT_0 Interlude), which provides the server core.
Thanks to the L2J Mobius team, the wider L2J community, and the testers and module authors of Living
World.

Licensed under the **GNU General Public License v3.0**, the same as L2J Mobius. See [LICENSE](LICENSE).
If you distribute it, you must make your source available under the same license.
