<p align="center"><img src="gallery/icon.png" alt="Siegeheart" width="160"></p>

# Eventyr: Gods & Monsters

<p align="center"><img src="gallery/02-bosses.png" alt="Bosses" width="100%"></p>

**A full RPG overhaul for Paper servers: hundreds of custom weapons, bosses with real models, a pantheon of gods to
challenge, and a world that generates its own dungeons.**

**No mod loader. No mods. No modpack.** Players join with plain vanilla Minecraft, and the resource pack downloads
by itself when they connect.

## Mod-level content, without the mods

Content this size usually means a modpack: Forge or Fabric, the right loader version, a launcher profile, and every
player installing the same files. Eventyr does it with one server plugin and a resource pack.

| | Typical RPG modpack | Eventyr |
|---|---|---|
| What players install | A mod loader, the mods, often a launcher | Nothing. Vanilla Minecraft. |
| Joining a server | Same pack, same versions on every client | Click Join. The pack downloads automatically. |
| Updates | Every player updates their files | The server updates once. Players get it on their next join. |
| Friends who "just want to play" | Need help installing the pack first | Anyone with Java Edition can join right away |
| Custom models, animations, sounds | Yes | Yes: real 3D models, keyframe animations and custom sounds through the resource pack |

## What's in it

| | |
|---|---|
| **847 items, 141 materials** | Weapons, armor, tools, artifacts and backpacks, each with its own model and texture |
| **227 signature abilities** | Every special weapon has its own move: beams, summons, dashes, storms, black holes |
| **30 bosses, 4 world bosses** | Custom models and animations, phases, telegraphed attacks and their own arenas. Wake a boss with its crafted summon item, or pay 10 emeralds at its altar |
| **The Pantheon** | Six gods (Zeus, Thor, Poseidon, Anubis, Hel, Ra) fought weakest first in their own realm |
| **57 structures** | Dungeons, ruins and boss lairs generated into new chunks |
| **92 custom mobs** | Including gangs with their own camps and pets |
| **35 armor sets** | With set bonuses (`/setbonus`) |
| **Mythic weapons** | One of each in the world. Hold it, or lose it when you go inactive. |
| **The Colosseum** | Endless wave arena with affixes, voting, a shop and leaderboards |
| **Fishing** | 135 fish, a bestiary, levels and records |
| **And more** | Waystones, waypoints, vehicles (airships, jets, submarines), pets, meals, reforging, weekly challenges, bounties, five minigames, night events, an in-game journal with every item and recipe |

<p>
<img src="gallery/01-pantheon.png" width="49%"> <img src="gallery/03-structures.png" width="49%">
<img src="gallery/06-vehicles.png" width="49%"> <img src="gallery/04-pets.png" width="49%">
</p>

## Install

1. Paper **26.3**, Java 25, a **new world**.
2. Put `Eventyr.jar` in `plugins/`. That's it for files: the resource pack is sent to players automatically.
3. Start the server.
4. **Run `structure ensure` once.** Type it in the server console (or `/structure ensure` in game as an operator). It builds every missing boss arena, so all bosses can be found from day one, and answers with `Boss arenas: X already there, Y built, 0 failed`; 0 failed means it worked. Skip it and arenas only appear as players explore new land.

Full setup, config and every admin command: **[SERVER_GUIDE.md](SERVER_GUIDE.md)**.

## Downloads

Modrinth and CurseForge, or the [Releases](../../releases) page here.

## Building from source

Needs JDK 25 and the Paper 26.3 API jars.

```powershell
$env:EVENTYR_JDK = "C:\path\to\jdk25\bin"
$env:EVENTYR_LIBS = "C:\path\to\paper\libraries"
powershell -File tools/build.ps1
```

## License

All rights reserved. You may run Eventyr on your own server, public or private. You may not redistribute it, sell
it, or reuse its code, models, textures or sounds in other projects without permission. See [LICENSE](LICENSE).
