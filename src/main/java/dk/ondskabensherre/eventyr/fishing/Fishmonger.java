package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.generator.structure.GeneratedStructure;
import org.bukkit.generator.structure.Structure;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Fishmongers: fisherman villagers that buy fish. One spawns on the shore of every village near water the first time a
 * player comes close (placements persist in fishing.yml); admins can add more with /fish monger. They never trade
 * vanilla goods, never change job and cannot be hurt.
 */
final class Fishmonger {
    static final NamespacedKey TAG = Keys.key("fishmonger");
    private static final Set<Structure> VILLAGES = Set.of(Structure.VILLAGE_PLAINS, Structure.VILLAGE_DESERT,
            Structure.VILLAGE_SAVANNA, Structure.VILLAGE_SNOWY, Structure.VILLAGE_TAIGA);

    private final FishingModule module;
    private boolean dirty;

    Fishmonger(FishingModule module) {
        this.module = module;
    }

    static boolean is(Entity e) {
        return e instanceof Villager && e.getPersistentDataContainer().has(TAG, PersistentDataType.STRING);
    }

    /** Remembers villages in a freshly loaded chunk (cheap: structure references only). */
    void scanChunk(Chunk c) {
        if (c.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        for (GeneratedStructure gs : c.getStructures()) {
            if (!VILLAGES.contains(gs.getStructure())) continue;
            BoundingBox b = gs.getBoundingBox();
            int x = (int) Math.round(b.getCenterX()), z = (int) Math.round(b.getCenterZ());
            String id = c.getWorld().getName() + "_" + (x >> 4) + "_" + (z >> 4);
            if (module.store().villages.containsKey(id)) continue;
            module.store().villages.put(id, new Store.Village(id, c.getWorld().getName(), x, z));
            dirty = true;
        }
    }

    /** Every few seconds: place mongers for pending villages that a player is near. */
    void tick() {
        FishingData.Monger cfg = module.data().settings.monger;
        double r2 = (double) cfg.player_radius * cfg.player_radius;
        for (Store.Village v : module.store().villages.values()) {
            if (!"pending".equals(v.status)) continue;
            World w = module.plugin().getServer().getWorld(v.world);
            if (w == null) continue;
            boolean near = false;
            for (Player p : w.getPlayers()) {
                double dx = p.getLocation().getX() - v.x, dz = p.getLocation().getZ() - v.z;
                if (dx * dx + dz * dz <= r2) { near = true; break; }
            }
            if (near) place(w, v, cfg);
        }
        if (dirty) {
            dirty = false;
            module.store().save();
        }
    }

    private void place(World w, Store.Village v, FishingData.Monger cfg) {
        int loadedMisses = 0;
        for (int r = 8; r <= cfg.search_radius; r += 4) {
            int steps = Math.max(8, r);
            for (int i = 0; i < steps; i++) {
                double a = Math.PI * 2 * i / steps;
                int x = v.x + (int) Math.round(Math.cos(a) * r), z = v.z + (int) Math.round(Math.sin(a) * r);
                if (!w.isChunkLoaded(x >> 4, z >> 4)) { loadedMisses++; continue; }
                Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (top.getType() != Material.WATER) continue;
                Location shore = shore(w, top);
                if (shore == null) continue;
                Villager m = spawn(shore, cfg);
                v.status = "spawned";
                v.monger = m.getUniqueId();
                dirty = true;
                return;
            }
        }
        if (loadedMisses == 0) {
            v.status = "none";
            dirty = true;
        }
    }

    /** Dry, walkable ground next to a surface water block, or null. */
    private static Location shore(World w, Block water) {
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                int x = water.getX() + dx, z = water.getZ() + dz;
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                Block g = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (g.isLiquid() || !g.getType().isSolid() || Math.abs(g.getY() - water.getY()) > 2) continue;
                Block feet = g.getRelative(0, 1, 0), head = g.getRelative(0, 2, 0);
                if (!feet.isPassable() || !head.isPassable() || feet.isLiquid()) continue;
                Location at = feet.getLocation().add(0.5, 0, 0.5);
                at.setYaw((float) Math.toDegrees(Math.atan2(-(water.getX() - x), water.getZ() - z)));
                return at;
            }
        return null;
    }

    Villager spawn(Location at, FishingData.Monger cfg) {
        List<String> names = cfg.names;
        String name = names.isEmpty() ? "Fishmonger" : names.get(ThreadLocalRandom.current().nextInt(names.size()));
        Villager v = at.getWorld().spawn(at, Villager.class, e -> {
            e.setProfession(Villager.Profession.FISHERMAN);
            e.setVillagerLevel(5);
            e.setVillagerType(type(at));
            e.customName(Component.text("⚓ " + name, TextColor.color(0xFFC94A))
                    .append(Component.text(" · Fishmonger", TextColor.color(0x9FE9D8))));
            e.setCustomNameVisible(true);
            e.setInvulnerable(true);
            e.setPersistent(true);
            e.setRemoveWhenFarAway(false);
            e.setRecipes(List.of());
            AttributeInstance speed = e.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null) speed.setBaseValue(0);
            e.getPersistentDataContainer().set(TAG, PersistentDataType.STRING, name);
        });
        at.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 1.2, 0), 12, 0.4, 0.5, 0.4, 0);
        at.getWorld().playSound(at, Sound.ENTITY_VILLAGER_CELEBRATE, 0.8f, 1f);
        return v;
    }

    private static Villager.Type type(Location at) {
        String b = at.getBlock().getBiome().getKey().getKey();
        if (b.contains("desert")) return Villager.Type.DESERT;
        if (b.contains("savanna")) return Villager.Type.SAVANNA;
        if (b.contains("snow") || b.contains("frozen") || b.contains("ice")) return Villager.Type.SNOW;
        if (b.contains("taiga")) return Villager.Type.TAIGA;
        if (b.contains("jungle")) return Villager.Type.JUNGLE;
        if (b.contains("swamp")) return Villager.Type.SWAMP;
        return Villager.Type.PLAINS;
    }

    /** A monger died (e.g. /kill): its village gets a new one next time a player is near. */
    void died(Villager v) {
        UUID id = v.getUniqueId();
        for (Store.Village vil : module.store().villages.values()) {
            if (id.equals(vil.monger)) {
                vil.status = "pending";
                vil.monger = null;
                dirty = true;
            }
        }
    }
}
