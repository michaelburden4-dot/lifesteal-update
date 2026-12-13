# Lifesteal Story Mode (Fabric, Minecraft 1.21.11)

## Story Mode menu
Load into a world whose name is exactly `Lifesteal` and a menu opens automatically (also via `/lifesteal menu`).
- **Chapters**: pick a chapter to play (1: We Are Lifesteal, 2: The First Wars, 3: The Bounty Hunters). **Stop Chapter** removes all the chapter bots.
- **Join Team**: lists the allowed players with their skin face; `+` adds them to your team (max 3), `-` removes them.
  Teams are saved with the world. Skin faces are downloaded from minotar.net, so the client needs internet (grey box if not).
- **Skill Level**: every roster player's skill, 1 (rookie) to 10 (best). Change it with `-` / `+`; it is saved with the world.
  Skill decides which bots end up on the same team and how fast a bot mines/smelts.
- The roster lives in `TeamRoster.java`, default skill levels in `SkillLevels.java`.

## Chapter 1: We Are Lifesteal
Needs **Fabric Carpet** (same as the PvP bots). Start it from Chapters, or `/lifesteal chapter start 1` (op). Stop with `/lifesteal chapter stop`.
1. You pick your team under Join Team (up to 3 players). You and your teammates are placed in the circle too.
2. Every other player on the roster loads in **naked** (empty inventory), in a circle on the **nearest landmass** to you
   (it searches outwards for dry land the whole circle fits on), all facing the middle. One player stands in the middle.
3. About 20 seconds after everyone has arrived, the player in the middle says `We are lifesteal`.
4. Everyone else answers within a few seconds with their own spelling/case/exclamation marks (`We Are Lifesteal!!!`,
   `we r lifesteal!!`, `WE ARE LIFESTEAL!!!!!`, `we are lifestael!`...), turns around and **sprints far away from the spawn
   circle** (about `chapterRunDist` = 250 blocks, each team along its own direction) before it starts playing.
5. They then play Minecraft: chop wood, make wooden tools, mine stone, make stone tools + a furnace, mine and smelt iron,
   make iron tools and armour, go down for diamonds, make diamond tools and armour. **Bots never dig down.** Ores
   (coal, iron, lapis, redstone, gold, diamond, emerald) are only taken where they are exposed in a cave, ravine or
   hillside that the bot can walk to, so to get any it has to find a cave entrance and walk down it. If there is no cave
   in range it walks the surface looking for one (and only tunnels sideways if it is completely walled in).
6. Teams: yours is you + your picked teammates. Everybody else is put into random teams of up to 4, **sorted by skill level**
   (similar skill together, with some randomness). Bots stay between about 10 and 50 blocks of their team
   (`chapterTeamMinDist` / `chapterTeamMaxDist`); if one strays too far it walks back. Your teammates do **not** follow you
   back to spawn any more (set `chapterTeamFollowsYou` to `true` to get the old behaviour).

Notes on how it behaves:
- The player in the middle is `chapterLeader` in `config/lifesteal.json` (default `Mapicc`, who created the server). If he
  is on your team, the best-skilled bot is used instead; if he never shows up, another bot takes his place.
- Crafting and smelting are **simulated in the bot's inventory** (no crafting table / furnace blocks are placed).
  Chapter 1 bots get hungry for real (chapters 2 and 3 still keep them fed): they eat what they carry, and when they run low they
  sprint after and kill nearby cows, pigs, sheep and chickens (raw meat counts as cooked once they own a furnace), or harvest
  ripe wheat / carrots / potatoes / beetroot and replant it (3 wheat = 1 bread, simulated). They fight nearby hostile mobs.
  Bots walk straight towards their goal in any direction (diagonals included), turn smoothly instead of snapping, sprint over
  longer distances and bunny-hop while sprinting on flat open ground. Mining uses the real tool/hardness rules, so stone needs a pickaxe,
  iron and lapis need a stone pickaxe, diamonds, gold, redstone and emeralds need an iron pickaxe. Coal is used as
  furnace fuel. Cave walking (`CaveFinder.java`) only uses 1-block steps up and drops of up to 3 blocks, and avoids
  lava, water and anything that hurts; ore next to lava or water is left alone.
- It spawns the whole roster (about 65 fake players), so it is heavy. Lower `chapterMaxBots` if the server struggles.
  Bots are added a few per tick (`chapterSpawnPerTick`). Chapter 1 only works in the Overworld.
- Config (`config/lifesteal.json`): `chapterMaxBots`, `chapterSpawnPerTick`, `chapterSpeechDelayTicks` (400 = 20 s),
  `chapterLeader`, `chapterTeamMinDist`, `chapterTeamMaxDist`, `chapterRunDist` (blocks to run from spawn, 0 = off),
  `chapterRunTimeoutTicks` (give up running after this long), `chapterTeamFollowsYou`.

### Default skill levels
From the Lifesteal wiki "Community Tierlists" (current-season Lifesteal-kit list; the all-members and Lifesteal World lists
for players missing from it). Tier to level: S+ 10, S 9, A+ 8, A 7, B 6, C 5, D 4, E 3, F 2.

| Level | Players |
| --- | --- |
| 10 (S+) | Flowtives, FlameFrags, ManePear |
| 9 (S) | MinuteTech, Only_A_Squid, leekleek, LuigiToan, Epaxialfx, ClownPierce, Peentar, TheobaldTheBird, FerreMC, Mugm_ |
| 8 (A+) | SpokeIsHere |
| 7 (A) | Jaden_MAN, yungyx, Infume, PrinceZam, Mapicc, Leow0ok, Wemmbu, ItzSubz, Twirps |
| 6 (B) | rekrap2, Reddoons, fruitberries, WoogieX, jojosolos, ParrotX2, LettuceK, PlanetLord, Wifies |
| 5 (C) | loppezz, SB737, JumperWho, Hannahxxrose, Jepexx, roshambogames, ECorridor, Spongs, ChiefXD, MatterMelon |
| 4 (D) | baconnwaffles0, Dtowncat, Derapchu, Ashswagg, Spepticle, Pangi, 4CVIT, Vitalasy, Vort3xDragon, WithMayX, saparata, Sword4000 |
| 3 (E) | CookieBunsquat, Poafa, TheRealSquiddo, BranzyCraft, TheTerrain, KatieGoBrr |
| 5 (C), no data | MrCube6, Yeah_Jaron, Lomedy, NotSkrilley, WyLL_, SuperGamerSings |

Estimated or mixed data: SpokeIsHere, PlanetLord, Wifies (old/inconsistent lists), Mugm_/TheobaldTheBird/FerreMC (Lifesteal World lists).
Players with no tier-list entry anywhere default to 5. Change any of them in-game under Skill Level.


## Chapter 2: The First Wars
Needs **Fabric Carpet**. Pick it any time (Chapters menu, or `/lifesteal chapter start 2`, op). You don't need to play Chapter 1 first.
Stop with Stop Chapter or `/lifesteal chapter stop`. `/lifesteal chapter status` (op) shows running wars, the rival, and who has the most hearts.

What happens:
1. Every team already has a **base** somewhere around you (`chapter2MinRadius`..`chapter2MaxRadius` blocks away). Your picked
   teammates spawn next to you. Everybody is kitted out by skill level (diamond for the best, stone sword and chainmail for the weakest).
2. **Wars.** About a minute in, teams start declaring war on each other (the least-friendly pairs first). About 60% of the attacking
   team marches on the enemy base, the rest hold their own. Bots fight any player they are hostile to: enemy teams at war, anyone they
   have a grudge against, anyone whose friendliness meter is at -40 or lower. Hurt bots sometimes run for home.
3. **Hearts.** Chapter 2 bots have hearts too. Killing a bot steals a heart from it (and a bot killer gains one). A bot that dies
   respawns at its team's base after `chapter2RespawnTicks`; at 0 hearts it is eliminated for good.
4. **Alliances.** Friendly teams slowly drift into alliances. Allies never fight each other and get dragged into each other's wars.
   Kill an ally and the alliance breaks.
5. **The rival.** The team whose base is nearest to you slowly gets annoyed at you: first a grumble, then a warning (their meter toward
   you drops), then a war on your team (every `chapter2RivalStageTicks`). Make peace, give them gifts or ally with them and they calm down.

### Talking to bots
**Crouch + right-click** any bot (works in both chapters). The talk screen shows the **friendliness meter** between you and them
(-100 sworn enemy .. +100 best friend, saved with the world) and what they last said. A bot may answer, ignore you, or attack you,
depending on the meter. Hitting a bot lowers it and they usually hit back.
- **Chat**: friends answer warmly, strangers may ignore you, enemies threaten you or attack.
- **Give held item**: your whole held stack. Better gifts raise the meter more (a Heart item gives them a heart). Bots wear or wield
  better armour and swords.
- **Insult** / **Make peace**: lower or raise the meter (peace fails if they hate you too much).
- **Ask for alliance** (meter 55+), **Ask to join their team** (65+, their team has room), **Invite to my team** (60+, you have room). Chapter 2 only.
- **Come fight with me** / **Stay at the base** for your own teammates. Also `/base come` and `/base stay` for the whole team.

### /base
Stand where you want your base and type `/base`. That spot becomes your respawn point (yours, and your teammates' in Chapter 2),
and 4 armour stands with full diamond armour plus 3 villagers (armorer, weaponsmith, cleric) are set up next to it. Teammates that respawn
at your base take a diamond set from that stock. Running `/base` again moves the base. Once you have a base your teammates will
sometimes decide to stay back there, especially when you are far away, and you have to call them (talk menu or `/base come`).

Config (`config/lifesteal.json`): `chapter2MaxBots` (40), `chapter2MinRadius`, `chapter2MaxRadius`, `chapter2FirstWarTicks`,
`chapter2WarIntervalTicks`, `chapter2WarDurationTicks`, `chapter2MaxWars`, `chapter2RivalStageTicks`, `chapter2RespawnTicks`, `chapter2AggroRange`.
Bases are spread out, so far more chunks are loaded than in Chapter 1: lower the server's simulation distance and `chapter2MaxBots` if it lags.

## Chapter 3: The Bounty Hunters
Needs **Fabric Carpet**. Pick it any time (Chapters menu, or `/lifesteal chapter start 3`, op). Stop with Stop Chapter or `/lifesteal chapter stop`.
`/lifesteal chapter status` (op) shows your bounty, the hunter after you, who has the most hearts and how many bounties were claimed.
Free-for-all: there are no teams in this chapter (Join Team is ignored).

What happens:
1. Up to `chapter3MaxBots` (24) roster players spread out around you, `chapter3MinRadius`..`chapter3MaxRadius` blocks away, kitted out by skill level.
2. **Everyone has a bounty target**, you included. Yours is shown **at the bottom of your screen** (action bar, above the hotbar):
   `BOUNTY  Name  142 blocks ↗   +2 hearts` - the arrow tells you which way to go.
3. **Kill your bounty target and you get 2 hearts instead of 1, and you take over their bounty target.** Killing anybody else
   is the normal 1 heart. This is true for bots too.
4. **Bots hunt each other.** Every bot picks a target among the bots nearest to it, walks over and fights. Whoever is hunted
   fights back when the hunter catches up. When somebody dies the target of everybody who was after them is re-rolled.
   Bots have hearts like in Chapter 2: a death costs one, a bot at 0 hearts is out for good, otherwise it respawns around you after `chapter3RespawnTicks`.
5. **Chat reacts.** Besides the normal death message and a `[BOUNTY]` line, 1-4 other bots answer in chat a moment later:
   `lol`, `LMAO`, `rip`, `ggs`, `f`, `:O`, `rip <name>`, `bro got cooked` and a few more, each typed a bit differently.
   Turn it off with `chapter3ChatReactions: false`.
6. **Somebody is hunting you.** About 30 s after everyone arrived (`chapter3FirstHunterTicks`) one bot gets *you* as its target. It walks up to you
   (you get a warning when it is close, without a name) and then, depending on its skill and how many hearts you have compared to it:
   - **ambushes you straight away** (about half the time),
   - **asks for a duel** (about a quarter): it stands still and says so. Walk up to it or hit it to accept; if you run off or ignore it for 15 s it attacks anyway,
   - **gives up** (more often for weak bots, or when you have far more hearts than it) and goes back to hunting somebody else.
   When it dies, gives up or kills you, the next hunter shows up after `chapter3NewHunterTicks` (90 s).

Config (`config/lifesteal.json`): `chapter3MaxBots`, `chapter3MinRadius`, `chapter3MaxRadius`, `chapter3RespawnTicks`, `chapter3FirstHunterTicks`,
`chapter3NewHunterTicks`, `chapter3ChatReactions`. Like Chapter 2 it spawns real fake players, so lower `chapter3MaxBots` if the server struggles.

## PvP bots (needs Fabric Carpet)
Any name on the roster can be spawned as a bot with `/lifesteal bot spawn <name>` (op). Bots are Carpet fake players
(real skins), get a sword + armor kit (`botKit`), chase and attack the nearest player within `botAggroRange`, and never
attack the spawner's team (see Join Team). `/lifesteal bot kill <name>`, `killall`, `list`.
Killing a bot steals a heart like killing a player (`botKillsGiveHearts`, on by default); bots themselves never lose or gain hearts.
Bots are tough: netherite sword + armor with Sharpness V / Protection IV and an offhand Totem (`botKit`, `botEnchanted`), they strafe, jump-crit and chase you down.
Install Fabric Carpet for 1.21.11 on the server/world alongside this mod.

## How it works
- Everyone starts with 10 hearts (config: `startingHearts`).
- Kill a player: you steal a heart, they lose one. If you're at max hearts you get a Heart item instead.
- Die to anything else (lava, mobs, fall): you still lose a heart (toggle `loseHeartOnNonPvpDeath`).
- 0 hearts = eliminated (spectator mode by default, or banned if `eliminationAction` is `"BAN"`).
- Heart item: right-click for +1 heart. Craft: diamond blocks in corners, netherite ingots on edges, totem in the middle.
- Revive Beacon: craft with 4 Hearts (corners), 4 netherite ingots (edges), nether star (centre). Rename it in an anvil
  to the eliminated player's exact name, then right-click. They return with `reviveHearts` hearts.

## Commands
- `/lifesteal hearts` - see your hearts
- `/lifesteal withdraw <n>` - turn hearts into Heart items
- `/lifesteal admin get|set|add <player> [n]` (op)
- `/lifesteal admin revive <name>` (op)
- `/lifesteal admin reload` (op, reloads `config/lifesteal.json`)
- `/base`, `/base come`, `/base stay` - see Chapter 2

## Build
Needs JDK 21. The Gradle wrapper is included (it downloads Gradle 9.8.2 on first run), or open the folder in IntelliJ IDEA:

    ./gradlew build

The jar ends up in `build/libs/lifesteal-story-mode-1.3.1.jar`. Drop it in `mods/` with Fabric API 0.141.2+1.21.11 (or newer for 1.21.11) and Fabric Loader 0.18.1+.
Install it on the server; clients joining need it too since it adds items.

## Getting the jar without installing anything (GitHub)
Create a GitHub repository, upload this folder's contents, and open the **Actions** tab. The "Build mod jar" workflow builds it
(or run it by hand with "Run workflow"). Download the `lifesteal-story-mode-jar` artifact, unzip it, and you have the jar.
In the Modrinth App use **Add content / Add from file** on your 1.21.11 Fabric instance and pick that jar. It also needs
Fabric API and Fabric Carpet in the same instance.

## If the build complains
- Yarn mappings: `gradle.properties` uses `yarn_mappings=1.21.11+build.6`. If Gradle can't find it, check https://fabricmc.net/develop for the latest 1.21.11 build number.
- Loom: `build.gradle` uses `fabric-loom` 1.14-SNAPSHOT. If it complains, bump it to the version fabricmc.net/develop lists.
- This was ported from a 1.21.1 version. Chapter 3 and the 1.21.9+ world-getter fix (`Compat.world`, now `getEntityWorld`) were written without access to the Minecraft/Yarn jars, so
  the first `./gradlew build` on a machine with internet is the real test. Send the first compile error if there is one. Anything that calls a Minecraft method whose name changed between versions goes through `Compat.java` where possible.


## Chapter 1 progression (v1.3.3)
Bots work through: wood -> stone -> iron (furnace + smelting) -> diamond pickaxe/sword -> **lapis -> enchanting**.
Once a bot holds a diamond pickaxe and sword it needs 2 diamonds for a (simulated) enchanting table, then goes cave-mining for
lapis and spends 3 lapis per item: sword (Sharpness + Unbreaking), pickaxe (Efficiency + Unbreaking), then each diamond armour
piece as it gets crafted (Protection + Unbreaking). Skill 8+ gets level IV instead of III. No XP, book or obsidian is needed.

## Chapter 1 chat, leaving and teams (v1.4.0)
- **Chat** (`chapterBotChat`): every 30-90 s a bot says something about what it is doing (wood, stone, iron, diamonds, lapis,
  enchanting, small talk). Other bots, mostly its teammates, usually answer, and a third sometimes joins in. Bots also answer
  you when you write in chat (a bot named in your message always answers).
- **Leaving / joining back** (`chapterBotChurn`): every couple of minutes a bot says goodbye ("brb", "gtg"...), leaves the game
  and returns 0.5-3 min later next to its teammates. It keeps its inventory, tools and enchants. At most 1 in 8 bots is away.
- **Teams stay together**: `chapterTeamFollowsYou` is now on by default, so your teammates stay within
  `chapterTeamMinDist`..`chapterTeamMaxDist` of you as well as of each other. (Existing `config/lifesteal.json` files keep
  the old value: set it to true by hand.) Bots that rejoin come back beside their team.
