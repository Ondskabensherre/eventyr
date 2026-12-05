# Eventyr: server owner's guide

Everything you need to run Eventyr on your own server: install, first start, the config, and every admin command.

## Requirements

| What | Version |
|---|---|
| Server software | **Paper 26.3** (Spigot and Bukkit are not supported: Eventyr is a Paper plugin) |
| Java | 25 |
| RAM | at least 6 GB for a small group; more for big worlds and pre-generation |
| World | **a new world**. Structures, boss arenas and the Colosseum only generate in new chunks. |

## Install (10 minutes)

1. Put `Eventyr.jar` in `plugins/`.
2. The resource pack needs no setup: Eventyr sends it to every player when they join, straight from the GitHub
   release. To host it yourself instead, set `resource_pack.url: ""` in `plugins/Eventyr/config.yml` and use your
   host's resource pack option or `resource-pack` / `resource-pack-sha1` in `server.properties`.
3. Start the server once. The console should say `Eventyr enabled with 94 modules` and show no errors.
4. Stop the server, open `plugins/Eventyr/config.yml` and set yourself as owner (see below). Start it again.
5. **Do not skip this one.** In the console, run `structure ensure` (in game as an operator: `/structure ensure`).
   It builds every boss arena that does not exist yet, so all bosses can be reached from day one. It answers with
   `Boss arenas: X already there, Y built, 0 failed`. Without it, arenas only appear in chunks players explore, and
   some bosses can take a very long time to find. Running it again is safe: it only builds what is missing.
6. Optional but recommended: run `pregen start`. It generates every chunk inside the world border so structures and
   ores are placed before anyone explores. It slows down when the server is busy, shows progress to admins, and
   continues after a restart. `pregen status` shows progress, `pregen stop` pauses. You can play while it runs.

## Who is admin

Eventyr gives admin commands to:

- **Operators** (`/op <name>`): every `eventyr.admin` command.
- **Names or UUIDs in `access.admins`:** every Eventyr admin command, even before `ops.json` is set up.
- **The owner in `access.owner`, the console and RCON:** the owner-only tools (nuke recovery, Pantheon review,
  Ascend Forge placement, shadow army scaling).

A fresh install has **no owner and no admins**: only operators and the console can use admin commands until you
add yourself.

```yaml
access:
  owner: "your-uuid-here"   # your Minecraft UUID (look it up on namemc.com)
  admins: [YourName]                              # names or UUIDs
  limited_gamemode: []                            # op only for the F3+F4 game mode switcher, nothing else
```

## Config you will want to look at

All in `plugins/Eventyr/config.yml`. After editing, run `/eventyr reload all` (or restart).

| Setting | Default | What it does |
|---|---|---|
| `border.overworld_radius` | 5000 | World border, set automatically (Nether 625, End 5000) |
| `mythics.inactive_days` | 14 | A mythic weapon returns to its boss if its holder is offline this long |
| `corpses.ghost_after_minutes` | 20 | When a death corpse becomes lootable by others |
| `bosses.altar_emeralds` | 10 | Emeralds a player pays at a boss altar instead of the summon item (right-click twice). 0 = free. Not in the default file; add it under `bosses:` to change it |
| `waystones.free` | true | Waystone travel costs nothing |
| `waystones.share_groups` | `[]` | Groups of players who share waystones, e.g. `[[Alex, Sam]]`. Empty: scoreboard teams are the groups |
| `world_events.enabled` | true | Night events (Blood Moon, Starfall, Duelist) |
| `resource_pack.url` | the official pack | Which resource pack Eventyr sends on join. Empty = use server.properties instead. |
| `stats.url` / `stats.key` | empty | Optional: post leaderboard numbers to your own website |
| `fishing.favored`, `mythics.chest_favored`, `owner_perks.*` | empty | Optional per-player luck tuning. Off unless you list players. |

## Admin commands

### Core: `/eventyr`

| Command | What it does |
|---|---|
| `/eventyr give <player> <id> [amount]` | Give any item or material |
| `/eventyr list [type] [page]` | Browse every item (click to give) |
| `/eventyr info <id>` | Stats, abilities and where an item comes from |
| `/eventyr reload content\|pack\|code\|all` | Apply config and content changes live |
| `/eventyr status` | Modules, abilities, resource pack, events |
| `/eventyr perf [page]\|reset` | Which modules use server time |
| `/eventyr event blood_moon\|starfall\|duelist\|stop` | Start or stop a night event |
| `/eventyr secret <player> <id>` | Unlock a secret weapon for a player |
| `/eventyr selftest` | Build every item and fire every ability; prints a report |
| `/eventyr stress abilities\|bosses\|all\|stop` | Load test |

### Quick tools: `/ev`

`/ev who`, `inspect`, `heal`, `giveset`, `refund`, `lag`, `announce`, `goto`.

### World and structures

| Command | What it does |
|---|---|
| `/structure place\|list\|locate\|ensure\|seed` | Place structures, find the nearest one, build missing boss arenas |
| `/pregen start\|status\|stop` | Pre-generate the world inside the border |
| `/ores` | Custom ore tools |
| `/train test <x> <z>`, `/train stations list\|remove` | Sky rail trains |
| `/showcase` | Preview island with every model, item and material |

### Bosses and encounters

| Command | What it does |
|---|---|
| `/boss`, `/boss2` | Spawn and manage bosses and round-2 boss shrines |
| `/worldboss` | World boss countdown, status and controls |
| `/gang` | Gang encounters |
| `/mage spawn\|spawnat\|clear\|test` | The Wandering Mage |

### Players and items

| Command | What it does |
|---|---|
| `/invsee <player>` | Open a player's inventory |
| `/stash` | Put an Eventyr item into a chest |
| `/crate`, `/crates` | Give loot crates |
| `/backpack`, `/pet`, `/meal` | Admin give/kill/learn options for backpacks, pets and meals |
| `/reforge anvil\|gems\|open\|test` | Reforge anvil and gems |
| `/cd` | Reset or switch off ability cooldowns while testing |
| `/gmonly <player>` | Give a player only the game mode switcher |
| `/gmlimit <player>` | Allow or block creative for a limited player |

### Owner only (owner, console, RCON)

| Command | What it does |
|---|---|
| `/nuke` | Undo the terrain damage of a tactical nuke (`/nuke undo <id>`) |
| `/ascendforge` | Place or remove the Ascend Forge |
| `/ss` | Scale a shadow vault from 10 to 150 percent |

### Testing helpers

`/trailtest`, `/whiptest` and `/dummy` draw every swing trail, lash every whip, or place a training dummy that shows
damage.

## Player commands worth telling your players about

`/wiki` (the in-game journal), `/recipes`, `/track`, `/waystones`, `/wp`, `/colosseum`, `/bounty`, `/weekly`,
`/fish`, `/minigame`, `/titles`, `/setbonus`, `/stats`, `/hud`, `/teamfreeze`.

## Troubleshooting

| Problem | Fix |
|---|---|
| Items look like vanilla items, no custom models | The player declined the pack, or `resource_pack.url` was emptied without another pack set. `/eventyr status` shows which pack is active. |
| No boss arenas anywhere | Old world, or `structure ensure` was not run. Run it from the console. |
| Lag during the first hours | Pre-generation is running. `pregen status`; `pregen stop` to pause. |
| "Unknown or incomplete command" for an admin | Not op and not in `access.admins`. |
| Owner tools refuse you | `access.owner` is not your UUID. Use the console, or set it and `/eventyr reload all`. |
