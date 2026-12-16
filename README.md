# 100 SMART PLAYERS

A NeoForge 26.4 mod that populates a single-player survival world with one hundred persistent NPC players, social groups, independent clans, survival needs and a shared auction economy.

Русская концепция проекта, архитектурные ограничения, известные проблемы и ТЗ для дальнейшей разработки: [CONCEPT_RU.txt](CONCEPT_RU.txt).

## Supported environment
- Minecraft Java Edition 26.4
- NeoForge 26.4.x (26.4.0.25-beta in the current development branch)
- Java 25
- Gradle Wrapper 9.2.1
- Required AI library: [SmartBrainLib 2.0.3 for NeoForge 26.4](https://modrinth.com/mod/smartbrainlib/version/p5EJGKsb). Install it alongside the mod in the `mods` folder.

## Build from source
Install JDK 25, clone the repository, then run:

Linux / macOS: ./gradlew --no-daemon clean build
Windows: gradlew.bat --no-daemon clean build

The mod JAR is written to build/libs/. GitHub Actions runs the same wrapper build on pushes and pull requests. Successful pushes to main update the rolling prerelease called nightly.

## Individual NPC autonomy

The 100 NPCs are not one team, army or centrally commanded faction. Each NPC makes
decisions from its own persistent profile: health, hunger, inventory, equipment,
home, wallet, location, exploration history and task outcomes. Professions are soft
preferences, not assigned team jobs. Individual temperament adds stable differences
in risk tolerance, exploration drive, resource reserves and crafting preferences.

Starter groups, relationships and clans are separate social systems. They do not
create one shared objective, shared inventory or automatic team-wide task assignment.
Cooperation and conflict are situational; an NPC remains independently responsible
for its own survival and progression.

## Current implemented systems

### NPC population and identity
- Creates 100 persistent NPC profiles with independently randomized X/Z coordinates inside the centered 2000×2000 Overworld play area.
- Forms small random starter groups, including solo NPCs. Starter groups are deliberately separate from clans.
- Assigns preferred play styles (lumberjack, miner, farmer, hunter, builder and trader); these influence priorities but do not lock NPCs out of other survival activities.
- Persists NPC identity, health, hunger, inventory, profession, home, wallet, social state and commands.

### Strategic planning and exploration
- NPCs with a completed, furnished home keep a persistent iron-armor objective across individual gathering, crafting and smelting tasks.
- The dependency chain checks what is already owned, then gathers the required logs/planks/sticks, equips or crafts a wooden mining pickaxe, mines cobblestone for a stone pickaxe, mines only the iron needed for missing armor slots, gathers coal, uses the home furnace and crafts the set from real ingots.
- The objective survives save/load and short-task completion; it is cleared when all armor slots have iron-or-better protection.
- Exploration ranks candidate areas by the NPC's current material needs and profession, food value, expected biome resources, route cost, nearby hostiles, hazardous biome/terrain and recent visits.
- Live scouting uses only already-loaded chunks and reachable safe destinations. Off-screen scouting uses the seed-derived uncached biome and finite regional resource pools without generating chunks.

### Survival and AI
- Live NPCs navigate, gather logs, forage crops and berries, replant harvested crops on existing farmland, hunt animals when food is low, fight hostiles and build basic wooden shelters. They craft and upgrade armor from real inventory materials; armor reduces damage and wears down in combat.
- Combat target selection evaluates multiple nearby threats instead of taking the first mob returned by the world query. It scores direct attackers, visibility, distance, remaining health, target type and whether an enemy is already occupied; a personal switch threshold prevents aimless target flickering.
- Initial combat acquisition is deliberately conservative: a visible close threat or an entity that has actually attacked the NPC can interrupt a personal task. Once a fight is active, target review considers a wider local set of hostiles every 20 ticks. Nearby creepers, wardens, ranged mobs and dangerous Nether enemies receive higher tactical threat ratings.
- The combat planner does not automatically steal enemies already fighting someone else. Cautious and bold NPCs use different target-switch margins derived from their own UUID-based temperament, not from clan or group membership.
- SmartBrainLib 2.0.3 supplies the live incoming-projectile sensor. Its memory is consumed by a per-NPC reflex that selects a reachable lateral dodge point in already-loaded terrain; the existing A* navigation remains the movement authority.
- Preferred play styles influence resource priorities; NPCs craft tools from real inventory materials, upgrade from wood to stone, iron, diamond and netherite, and tools wear out with use.
- Off-screen profiles continue a bounded simulation for needs, movement, clan combat and economy without force-generating unloaded chunks. Their virtual gathering uses the seed-derived biome at their current coordinates (for example, desert NPCs do not conjure oak logs). Portal transit and Nether expeditions stay attached to real NPC entities; when a required chunk is not naturally loaded, the expedition waits instead of force-loading terrain.
- NPCs can be ordered to follow, guard a position, stay or return to autonomous behavior. Tool and armor durability are saved and death drops preserve remaining durability.

### Nether and equipment progression
- The centered Overworld remains 2000×2000 blocks. NPC travel is limited to the Overworld and the vanilla Nether; End travel is rejected, End structure searches are not used, and physical boundary walls are Overworld-only.
- A prepared NPC with a furnished home, a diamond-or-better pickaxe, food and safe health can gather portal supplies, assemble a real obsidian frame, ignite it with real flint and steel, and physically enter the vanilla Nether portal. The expedition phase, dimension and coordinates are persisted so the NPC can return through a real portal.
- Nether travel waypoints are checked against loaded terrain, the ±120 NPC coordinate envelope, lava and fluids, magma/fire, safe floor/headroom, nearby hostile mobs and biome risk. Structure searches are bounded to the Nether travel envelope; they do not scan outside the map or request chunks beyond it.
- Fortresses and bastions are queried through vanilla structure data. NPCs search loaded structure sections and loot genuine structure chests using their vanilla loot tables. Piglin bartering uses a real gold-ingot item entity and the Piglin's vanilla pickup/barter behavior.
- Nether miners can descend safely toward ancient debris, process it through vanilla smelting, craft netherite ingots from scrap and gold using the vanilla recipe manager, and upgrade diamond equipment at a real smithing table using a real template and ingot. Live combat uses real hostile entities and vanilla bow/arrow projectiles.
- NPCs prepare an enchanting hall from real materials: they gather sugar cane and leather, craft paper and books at a real crafting station through the loaded vanilla recipe manager, turn their actual wood planks and books into all 15 bookshelves, and craft the enchanting table from the vanilla diamond/obsidian/book recipe. The hall builder consumes all 15 shelves and the crafted table (not an outdated eight-shelf budget). NPC enchanting then uses the real table, three lapis lazuli and three experience levels. Vanilla enchantment selection is retained; professions prioritize the equipment most useful to their role. Enchanted books are stored as real component-bearing ItemStacks and applied through the NPC smithy.
- Anvils support compatible enchanted books, equipment merging and material-backed repair. Enchantments, item components and durability are serialized with the actual ItemStack data and retained through save/load and death-drop handling.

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
- /ah opens a six-row server-authoritative inventory GUI with search by item/seller, categories, sorting, pages, purchase confirmation, own listings, cancel confirmation and mailbox delivery. Quick commands remain available: /ah sell <price>, /ah buy <id>, /ah cancel <id>, /ah search <text>, and /ah mailbox.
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
JUnit 5 tests cover inventory accounting, food/profession classification, independent group and clan membership, symmetric bounded relationships, hostile clan diplomacy, Unicode clan names, independent clan seeding, End exclusion, Nether expedition readiness, bounded structure-search radius and biome-risk routing. NeoForge GameTests cover the vanilla paper/book/bookshelf/enchanting-table recipe chain and full hall material consumption, enchanting, anvil repair for wooden and stone tools, Nether portal construction, structure bounds, Piglin barter, safe ancient-debris descent, combat and death/respawn recovery.
Run: ./gradlew test
Full CI: ./gradlew clean build && ./gradlew runGameTestServer

## Development status
This is an actively developed project. Stage 2 now has integrated Nether travel, vanilla structure/loot interactions, enchanting and equipment progression, but it remains a development build. Validate it in a backup world and run long-duration tests for portal recovery, deaths, chunk unload/reload and NPC population stability before treating it as release-ready.