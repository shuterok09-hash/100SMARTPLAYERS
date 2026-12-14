# 100 SMART PLAYERS

A NeoForge 26.4 mod that populates a single-player survival world with one hundred persistent NPC players, social groups, independent clans, survival needs and a shared auction economy.

Русская концепция проекта, архитектурные ограничения, известные проблемы и ТЗ для дальнейшей разработки: [CONCEPT_RU.txt](CONCEPT_RU.txt).

## Supported environment
- Minecraft Java Edition 26.4
- NeoForge 26.4.x (26.4.0.25-beta in the current development branch)
- Java 25
- Gradle Wrapper 9.2.1

## Build from source
Install JDK 25, clone the repository, then run:

Linux / macOS: ./gradlew --no-daemon clean build
Windows: gradlew.bat --no-daemon clean build

The mod JAR is written to build/libs/. GitHub Actions runs the same wrapper build on pushes and pull requests. Successful pushes to main update the rolling prerelease called nightly.

## Current implemented systems

### NPC population and identity
- Creates 100 persistent NPC profiles with independently randomized X/Z coordinates in a 1000×1000 world area.
- Forms small random starter groups, including solo NPCs. Starter groups are deliberately separate from clans.
- Assigns preferred play styles (lumberjack, miner, farmer, hunter, builder and trader); these influence priorities but do not lock NPCs out of other survival activities.
- Persists NPC identity, health, hunger, inventory, profession, home, wallet, social state and commands.

### Survival and AI
- Live NPCs navigate, gather logs, forage crops and berries, replant harvested crops on existing farmland, hunt animals when food is low, fight hostiles and build basic wooden shelters. They craft and upgrade armor from real inventory materials; armor reduces damage and wears down in combat.
- Preferred play styles influence resource priorities; NPCs craft tools from real inventory materials, upgrade from wood to stone, iron, diamond and netherite, and tools wear out with use.
- Off-screen profiles continue a bounded simulation for needs, movement, clan combat and economy without force-generating unloaded chunks. Their virtual gathering uses the seed-derived biome at their current coordinates (for example, desert NPCs do not conjure oak logs).
- NPCs can be ordered to follow, guard a position, stay or return to autonomous behavior. Tool and armor durability are saved and death drops preserve remaining durability.

### Groups, relations and clans
- NPC-to-NPC and NPC-to-player relationship scores.
- Independent NPC-founded clans and player-founded clans, each with membership, leader and a map home marker.
- Clan diplomacy is intentionally simple: alliance, war and peace relations influence hostility.
- Clans only group NPCs and players under one name; they do not claim or protect land and do not collect taxes.
- Player clan commands support creation, invitations/acceptance, leadership transfer, member removal, NPC recruitment/removal, leaving, disbanding and setting a map home marker.
- NPC death removes the NPC from its roster and elects a successor when the leader dies; offline starvation and faction combat use the same death lifecycle.
- Random starter groups are not used as clan IDs or clan membership.

### Economy and auction
- Persistent player wallets and NPC wallets.
- Rewards for mining natural ores, logs and common stone blocks, plus combat; blocks placed by entities do not pay out again when mined.
- Player commands: /money, /ah, /ah sell <price>, /ah buy <id>, and /ah cancel <id>.
- NPCs list only surplus resources after reserving food, shelter materials and crafting ingredients. They can buy logs, food, tool-upgrade materials and armor materials from other NPCs or players; partial purchases preserve the remainder of an auction listing.

### Map integration
- /sp map sync sends clan home markers and currently loaded NPC positions to the client; unloaded NPCs are not shown as if physically present.
- Xaero waypoint support is optional and isolated behind a client-side compatibility bridge. A compatible Xaero's Minimap installation is required; the server does not depend on Xaero.

## Useful commands
  /sp status
  /sp npc list
  /sp npc info <name>
  /sp npc loot <name>
  /sp npc gift <name>
  /sp npc follow <name>
  /sp npc guard <name>
  /sp npc stay <name>
  /sp npc release <name>
  /sp group list
  /sp group info <id>  # use -1 for solo NPCs
  /sp clan list
  /sp clan create "<name>"
  /sp clan members
  /sp clan invite <npc>
  /sp clan inviteplayer <player>
  /sp clan accept
  /sp clan decline
  /sp clan promote <player>
  /sp clan kickplayer <player>
  /sp clan kick <npc>
  /sp clan sethome
  /sp clan ally "<clan>"
  /sp clan war "<clan>"
  /sp clan peace "<clan>"
  /sp clan leave
  /sp clan disband
  /sp relation <npc>
  /sp map sync

## Tests
JUnit 5 tests cover inventory accounting, food/profession classification, independent group and clan membership, symmetric bounded relationships, hostile clan diplomacy, Unicode clan names and independent clan seeding.
Run: ./gradlew test

## Development status
This is an actively developed project. The current branch contains a working foundation and several integrated game systems, but it should not be described as a fully feature-complete simulation until remaining gameplay depth and in-game integration have been validated. Always test new releases in a backup world.