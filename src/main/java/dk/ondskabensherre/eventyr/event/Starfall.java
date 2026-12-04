package dk.ondskabensherre.eventyr.event;

import com.destroystokyo.paper.ParticleBuilder;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Starfall Night: shooting stars streak across the sky for players outdoors (each streak is sent only to the player
 * who sees it), and a few stars land as glowing craters holding star fragments and astral dust.
 * Ticked by {@link WorldEventModule} once per tick while the night lasts; work is per active streak only.
 */
final class Starfall {

    /** Entity PDC on crater loot: picking it up discovers "starfall_night". */
    static final NamespacedKey LOOT = Keys.key("starfall_loot");
    private static final Color STAR = Color.fromRGB(0xCFE6FF);
    private static final Color EMBER = Color.fromRGB(0xFFB45A);

    private final World world;
    private final List<Streak> streaks = new ArrayList<>();
    private int ticks;
    private int craters;

    private static final class Streak {
        final Location pos;
        final Vector step;
        final List<Player> viewers;
        int left;
        final boolean lands;

        Streak(Location pos, Vector step, int life, List<Player> viewers, boolean lands) {
            this.pos = pos;
            this.step = step;
            this.left = life;
            this.viewers = viewers;
            this.lands = lands;
        }
    }

    Starfall(World world) {
        this.world = world;
    }

    void tick() {
        ticks++;
        if (ticks % 10 == 0) {
            for (Player p : world.getPlayers()) {
                if (outdoors(p) && ThreadLocalRandom.current().nextDouble() < 0.2) skyStreak(p);
            }
        }
        if (ticks % 400 == 200 && craters < Math.min(6, 2 * Math.max(1, world.getPlayers().size()))
                && ThreadLocalRandom.current().nextDouble() < 0.6) {
            List<Player> out = new ArrayList<>();
            for (Player p : world.getPlayers()) if (outdoors(p) && p.getGameMode() != GameMode.SPECTATOR) out.add(p);
            if (!out.isEmpty()) landingStar(out.get(ThreadLocalRandom.current().nextInt(out.size())));
        }
        for (Iterator<Streak> it = streaks.iterator(); it.hasNext(); ) {
            Streak s = it.next();
            draw(s);
            if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(s.pos, null)) continue;
            s.pos.add(s.step);
            if (--s.left <= 0) {
                it.remove();
                if (s.lands) impact(s.pos);
            }
        }
    }

    void clear() {
        streaks.clear();
    }

    private static boolean outdoors(Player p) {
        return p.getLocation().getBlock().getLightFromSky() >= 14;
    }

    private void skyStreak(Player p) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble(Math.PI * 2), d = r.nextDouble(40, 90);
        Location start = p.getLocation().add(Math.cos(a) * d, r.nextDouble(55, 85), Math.sin(a) * d);
        double b = r.nextDouble(Math.PI * 2);
        Vector step = new Vector(Math.cos(b), -r.nextDouble(0.25, 0.6), Math.sin(b)).normalize().multiply(2.2);
        streaks.add(new Streak(start, step, 14, List.of(p), false));
    }

    /** A star that comes down 16–36 blocks from the player and leaves a crater. */
    private void landingStar(Player p) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < 4; attempt++) {
            double a = r.nextDouble(Math.PI * 2), d = r.nextDouble(16, 36);
            int x = (int) Math.floor(p.getX() + Math.cos(a) * d), z = (int) Math.floor(p.getZ() + Math.sin(a) * d);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (!natural(top.getType()) || top.isLiquid() || !clearForCrater(top)) continue;
            Location target = top.getLocation().add(0.5, 1, 0.5);
            Location start = target.clone().add(r.nextDouble(-30, 30), 80, r.nextDouble(-30, 30));
            int life = 30;
            Vector step = target.toVector().subtract(start.toVector()).multiply(1.0 / life);
            List<Player> viewers = new ArrayList<>(world.getNearbyPlayers(target, 160));
            streaks.add(new Streak(start, step, life, viewers, true));
            craters++;
            world.playSound(target, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 3f, 0.5f);
            return;
        }
    }

    private void draw(Streak s) {
        new ParticleBuilder(Particle.END_ROD).location(s.pos).count(s.lands ? 4 : 2).offset(0.15, 0.15, 0.15).extra(0.01)
                .receivers(s.viewers).force(true).spawn();
        new ParticleBuilder(Particle.DUST).location(s.pos.clone().subtract(s.step.clone().multiply(0.5))).count(s.lands ? 6 : 3)
                .offset(0.25, 0.25, 0.25).data(new Particle.DustOptions(s.lands ? EMBER : STAR, s.lands ? 2.5f : 1.6f))
                .receivers(s.viewers).force(true).spawn();
    }

    private void impact(Location at) {
        Block center = at.getBlock().getRelative(0, -1, 0);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, at, 1);
        world.spawnParticle(Particle.END_ROD, at, 60, 1.5, 1.2, 1.5, 0.15);
        world.spawnParticle(Particle.LAVA, at, 12, 1.2, 0.4, 1.2, 0);
        world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.6f);
        world.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 3f, 0.5f);
        carve(center);
        drop(at.clone().add(0, -1, 0), "star_fragment", 1 + ThreadLocalRandom.current().nextInt(2));
        drop(at.clone().add(0, -1, 0), "astral_dust", 2 + ThreadLocalRandom.current().nextInt(3));
    }

    /** Bowl of radius 3 dug into natural ground, lined with blackstone, magma and crying obsidian. */
    private void carve(Block surface) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d > 3.2) continue;
                int depth = (int) Math.round(2.2 * (1 - d / 3.4));
                Block col = surface.getRelative(dx, 0, dz);
                for (int up = 1; up <= 2; up++) {
                    Block above = col.getRelative(0, up, 0);
                    if (Tag.REPLACEABLE.isTagged(above.getType()) && !above.isLiquid()) above.setType(Material.AIR, false);
                }
                for (int i = 0; i < depth; i++) {
                    Block b = col.getRelative(0, -i, 0);
                    if (natural(b.getType())) b.setType(Material.AIR, false);
                }
                Block floor = col.getRelative(0, -depth, 0);
                if (!natural(floor.getType())) continue;
                double roll = r.nextDouble();
                Material m = d < 1 ? Material.CRYING_OBSIDIAN
                        : roll < 0.45 ? Material.BLACKSTONE : roll < 0.75 ? Material.MAGMA_BLOCK : roll < 0.9 ? Material.OBSIDIAN : Material.CRYING_OBSIDIAN;
                floor.setType(m, false);
            }
        }
    }

    /** Only natural terrain may be carved; anything built (or a container) nearby cancels the crater. */
    private static boolean clearForCrater(Block surface) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    Material m = surface.getRelative(dx, dy, dz).getType();
                    if (!m.isAir() && !natural(m) && m != Material.WATER) return false;
                }
            }
        }
        return true;
    }

    private static boolean natural(Material m) {
        return Tag.DIRT.isTagged(m) || Tag.SAND.isTagged(m) || Tag.BASE_STONE_OVERWORLD.isTagged(m) || Tag.TERRACOTTA.isTagged(m)
                || Tag.REPLACEABLE.isTagged(m) || m == Material.GRAVEL || m == Material.SNOW_BLOCK || m == Material.CLAY
                || m == Material.SANDSTONE || m == Material.RED_SANDSTONE || m == Material.GRASS_BLOCK || m == Material.PODZOL
                || m == Material.MYCELIUM;
    }

    private void drop(Location at, String id, int amount) {
        ItemModule items = ItemModule.get();
        ItemStack stack = items == null ? null : items.create(id, amount);
        if (stack == null) return;
        Item item = world.dropItem(at, stack);
        item.setGlowing(true);
        item.setVelocity(new Vector(0, 0.25, 0));
        item.getPersistentDataContainer().set(LOOT, PersistentDataType.BYTE, (byte) 1);
    }
}
