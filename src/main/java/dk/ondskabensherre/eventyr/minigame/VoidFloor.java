package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Void Floor: two round glass-and-concrete floors over the void. Every tile you stand on cracks (orange, red, gone in
 * 0.6 s), so nobody can stand still. Shove Sticks knock friends back (sneak to brace and take less), snowballs shatter a
 * tile or nudge a player, and the Leap Feather is a double jump for two saves a round. After 40 s the floor collapses from
 * the rim inward. Last one standing scores 3, every knock-off scores 1 for whoever last shoved the victim. Three rounds.
 */
final class VoidFloor extends Match {
    static final int OX = 0, OZ = 0;
    static final int TOP = 112, LOW = 104, TOP_R = 12, LOW_R = 14, OUT_Y = 96, SPEC_Y = 126;
    private static final int ROUNDS = 3, GRACE = 60, COLLAPSE_AT = 800, ROUND_MAX = 2400;
    private static final Material[] TOP_TILES = {Material.LIGHT_BLUE_CONCRETE, Material.WHITE_CONCRETE};
    private static final Material[] LOW_TILES = {Material.PURPLE_CONCRETE, Material.MAGENTA_CONCRETE};
    private static final Material CRACK1 = Material.ORANGE_TERRACOTTA, CRACK2 = Material.RED_STAINED_GLASS;

    private enum Phase { COUNTDOWN, PLAY, BREAK }
    private Phase phase;
    private int phaseAge, round;
    private final Set<UUID> alive = new HashSet<>();
    private final Map<Long, Integer> cracking = new HashMap<>();
    private final Map<UUID, UUID> lastHit = new HashMap<>();
    private final Map<UUID, Long> lastHitAt = new HashMap<>();
    private final Map<UUID, Long> swing = new HashMap<>();
    private final Map<UUID, Long> leap = new HashMap<>();
    private final Map<UUID, Integer> kos = new HashMap<>();
    private int collapseRadius;

    VoidFloor(MinigameModule module, boolean ranked) {
        super(module, Game.VOID_FLOOR, ranked);
    }

    // ------------------------------------------------------------------ arena

    @Override
    void setup() {
        MiniWorld.hold(world, OX - 24, OZ - 24, OX + 24, OZ + 24);
        build();
    }

    private void build() {
        for (int x = -LOW_R - 2; x <= LOW_R + 2; x++) for (int z = -LOW_R - 2; z <= LOW_R + 2; z++) {
            double d = Math.sqrt(x * x + z * z);
            Material top = d <= TOP_R + 0.4 ? TOP_TILES[(Math.floorMod(x, 2) + Math.floorMod(z, 2)) % 2] : Material.AIR;
            Material low = d <= LOW_R + 0.4 ? LOW_TILES[(Math.floorMod(x + z, 3) == 0) ? 1 : 0] : Material.AIR;
            if (top != Material.AIR && d > TOP_R - 0.6) top = Material.CYAN_CONCRETE;          // rim reads as the edge
            if (low != Material.AIR && d > LOW_R - 0.6) low = Material.BLACK_CONCRETE;
            MiniWorld.set(world, OX + x, TOP, OZ + z, top);
            MiniWorld.set(world, OX + x, LOW, OZ + z, low);
            // lanterns far below the lower floor (under the out line, so they can never catch a falling player)
            MiniWorld.set(world, OX + x, OUT_Y - 10, OZ + z, (x % 7 == 0 && z % 7 == 0 && d <= LOW_R) ? Material.SEA_LANTERN : Material.AIR);
        }
        // spectator gallery: a glass disc high above with a barrier rail
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            double d = Math.sqrt(x * x + z * z);
            MiniWorld.set(world, OX + x, SPEC_Y, OZ + z, d <= 4.4 ? Material.TINTED_GLASS : Material.AIR);
            for (int y = 1; y <= 2; y++)
                MiniWorld.set(world, OX + x, SPEC_Y + y, OZ + z, d > 4.4 && d <= 5.4 ? Material.BARRIER : Material.AIR);
        }
        cracking.clear();
    }

    @Override
    void teardown() {
        MiniWorld.clear(world, OX - LOW_R - 2, OUT_Y - 10, OZ - LOW_R - 2, OX + LOW_R + 2, SPEC_Y + 3, OZ + LOW_R + 2);
    }

    @Override
    Location spawn(Player p, int index) {
        int n = Math.max(1, names.size());
        double a = Math.PI * 2 * index / Math.max(n, 2);
        double x = OX + 0.5 + Math.cos(a) * 7, z = OZ + 0.5 + Math.sin(a) * 7;
        Location l = new Location(world, x, TOP + 1, z);
        l.setDirection(new Vector(OX + 0.5 - x, 0, OZ + 0.5 - z));
        return l;
    }

    private Location spectate() {
        return new Location(world, OX + 0.5, SPEC_Y + 1, OZ + 0.5, 0, 70);
    }

    // ------------------------------------------------------------------ rounds

    @Override
    void started() {
        startRound();
    }

    private void startRound() {
        round++;
        build();
        alive.clear();
        lastHit.clear();
        lastHitAt.clear();
        leap.clear();
        collapseRadius = LOW_R + 1;
        int i = 0;
        for (Player p : players()) {
            alive.add(p.getUniqueId());
            Travel.teleport(p, spawn(p, i++));
            p.setFallDistance(0);
            p.setVelocity(new Vector());
            giveKit(p);
        }
        phase = Phase.COUNTDOWN;
        phaseAge = 0;
        board(new Location(world, OX + 0.5, TOP + 9, OZ + 0.5), "VOID FLOOR Â· ROUND " + round + "/" + ROUNDS);
    }

    private void giveKit(Player p) {
        p.getInventory().clear();
        p.getInventory().setItem(0, kit(Material.STICK, 1, "Shove Stick", TextColor.color(0xFFD27F),
                "Hit a player to knock them back.", "Sneak to brace against shoves."));
        p.getInventory().setItem(1, kit(Material.SNOWBALL, 8, "Frost Pellet", TextColor.color(0xBFEFFF),
                "Shatters a tile or nudges a player."));
        p.getInventory().setItem(2, kit(Material.FEATHER, 2, "Leap Feather", TextColor.color(0xFFFFFF),
                "Right-click: a double jump. Two per round."));
        p.getInventory().setHeldItemSlot(0);
    }

    @Override
    void tick() {
        phaseAge++;
        switch (phase) {
            case COUNTDOWN -> countdown();
            case PLAY -> play();
            case BREAK -> {
                if (phaseAge == 1) bar.name(Component.text("Next round in 5 s", game.color));
                bar.progress(Math.max(0f, 1f - phaseAge / 100f));
                if (phaseAge >= 100) {
                    if (round >= ROUNDS) finish(byScore());
                    else startRound();
                }
            }
        }
        if (age % 10 == 0 && phase != Phase.BREAK) {
            for (Player p : players()) {
                if (!alive.contains(p.getUniqueId())) continue;
                int k = kos.getOrDefault(p.getUniqueId(), 0);
                action(p, "Points " + score.getOrDefault(p.getUniqueId(), 0) + "  Â·  Knock-offs " + k + "  Â·  Alive " + alive.size(),
                        NamedTextColor.LIGHT_PURPLE);
            }
        }
    }

    private void countdown() {
        bar.color(BossBar.Color.PURPLE);
        bar.progress(Math.max(0f, 1f - phaseAge / (float) GRACE));
        bar.name(Component.text("Round " + round + "/" + ROUNDS + " Â· get ready", game.color));
        int idx = 0;
        for (Player p : players()) {
            if (alive.contains(p.getUniqueId()) && p.getY() < TOP - 2) Travel.teleport(p, spawn(p, idx));   // nobody falls before GO
            idx++;
        }
        if (phaseAge % 20 == 0 && phaseAge < GRACE) {
            int s = (GRACE - phaseAge) / 20;
            titleAll(String.valueOf(s), "Round " + round, NamedTextColor.WHITE);
            soundAll(Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.2f);
        }
        if (phaseAge >= GRACE) {
            phase = Phase.PLAY;
            phaseAge = 0;
            titleAll("GO!", "Don't stand still", game.color);
            soundAll(Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
            soundAll(Sound.ENTITY_ENDER_DRAGON_FLAP, 0.6f, 1.3f);
        }
    }

    private void play() {
        // tiles crack under feet
        for (Player p : players()) {
            if (!alive.contains(p.getUniqueId())) continue;
            Location l = p.getLocation();
            for (double dx : new double[]{-0.3, 0.3}) for (double dz : new double[]{-0.3, 0.3}) {
                Block b = world.getBlockAt(new Location(world, l.getX() + dx, l.getY() - 0.08, l.getZ() + dz));
                if (isTile(b)) crack(b, 12);
            }
            if (l.getY() < OUT_Y) out(p);
        }
        // collapsing rim
        if (phaseAge >= COLLAPSE_AT) {
            if (phaseAge == COLLAPSE_AT) {
                titleAll("", "The floor is collapsing!", NamedTextColor.RED);
                soundAll(Sound.ENTITY_WITHER_BREAK_BLOCK, 0.6f, 0.7f);
            }
            if ((phaseAge - COLLAPSE_AT) % 40 == 0 && collapseRadius > 2) {
                collapseRadius--;
                for (int x = -LOW_R - 1; x <= LOW_R + 1; x++) for (int z = -LOW_R - 1; z <= LOW_R + 1; z++) {
                    double d = Math.sqrt(x * x + z * z);
                    if (d < collapseRadius - 0.5) continue;
                    for (int y : new int[]{TOP, LOW}) {
                        Block b = world.getBlockAt(OX + x, y, OZ + z);
                        if (isTile(b)) crack(b, 20);
                    }
                }
                soundAll(Sound.BLOCK_DEEPSLATE_BREAK, 0.8f, 0.6f);
            }
        }
        advanceCracks();
        // boss bar
        if (phaseAge < COLLAPSE_AT) {
            bar.name(Component.text("Round " + round + "/" + ROUNDS + " Â· " + alive.size() + " standing Â· collapse in "
                    + (COLLAPSE_AT - phaseAge) / 20 + " s", game.color));
            bar.progress(1f - phaseAge / (float) COLLAPSE_AT);
        } else {
            bar.color(BossBar.Color.RED);
            bar.name(Component.text("Round " + round + "/" + ROUNDS + " Â· " + alive.size() + " standing Â· COLLAPSING", NamedTextColor.RED));
            bar.progress(Math.max(0f, collapseRadius / (float) (LOW_R + 1)));
        }
        int need = names.size() > 1 ? 1 : 0;
        if (alive.size() <= need || phaseAge >= ROUND_MAX) endRound();
    }

    private boolean isTile(Block b) {
        if (b.getY() != TOP && b.getY() != LOW) return false;
        if (Math.abs(b.getX() - OX) > LOW_R + 1 || Math.abs(b.getZ() - OZ) > LOW_R + 1) return false;
        Material m = b.getType();
        return m == TOP_TILES[0] || m == TOP_TILES[1] || m == LOW_TILES[0] || m == LOW_TILES[1]
                || m == Material.CYAN_CONCRETE || m == Material.BLACK_CONCRETE;
    }

    private static long key(Block b) {
        return ((long) b.getX() & 0xFFFFFL) << 40 | ((long) b.getY() & 0xFFFL) << 28 | ((long) b.getZ() & 0xFFFFFFFL);
    }

    private void crack(Block b, int ticks) {
        long k = key(b);
        if (cracking.containsKey(k)) return;
        cracking.put(k, ticks);
        b.setType(CRACK1, false);
        world.playSound(b.getLocation(), Sound.BLOCK_CALCITE_HIT, 0.35f, 1.6f);
    }

    private void advanceCracks() {
        Iterator<Map.Entry<Long, Integer>> it = cracking.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Integer> e = it.next();
            int left = e.getValue() - 1;
            long k = e.getKey();
            int x = (int) (k >> 40), y = (int) (k >> 28 & 0xFFF), z = (int) (k & 0xFFFFFFF);
            if (x >= 1 << 19) x -= 1 << 20;
            if (z >= 1 << 27) z -= 1 << 28;
            Block b = world.getBlockAt(x, y, z);
            if (left == 6) b.setType(CRACK2, false);
            if (left <= 0) {
                b.setType(Material.AIR, false);
                world.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.2, 0.3, 0,
                        Material.RED_STAINED_GLASS.createBlockData());
                if ((x + z) % 3 == 0) world.playSound(b.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.3f, 1.5f);
                it.remove();
            } else e.setValue(left);
        }
    }

    private void out(Player p) {
        UUID id = p.getUniqueId();
        if (!alive.remove(id)) return;
        Long at = lastHitAt.get(id);
        UUID by = lastHit.get(id);
        String how;
        if (by != null && at != null && System.currentTimeMillis() - at < 6000 && !by.equals(id)) {
            add(by, 1);
            kos.merge(by, 1, Integer::sum);
            how = name(id) + " was shoved into the void by " + name(by) + " (+1)";
            Player hitter = org.bukkit.Bukkit.getPlayer(by);
            if (hitter != null) hitter.playSound(hitter.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.4f);
        } else {
            how = name(id) + " fell into the void";
        }
        msg(how, NamedTextColor.GRAY);
        soundAll(Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, 0.6f);
        world.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation(), 60, 0.5, 1, 0.5, 0.1);
        p.getInventory().clear();
        p.setVelocity(new Vector());
        Travel.teleport(p, spectate());
        title(p, "OUT", "Watch from the gallery", NamedTextColor.RED);
        board(new Location(world, OX + 0.5, TOP + 9, OZ + 0.5), "VOID FLOOR Â· ROUND " + round + "/" + ROUNDS);
    }

    private void endRound() {
        if (names.size() > 1 && alive.size() == 1) {
            UUID w = alive.iterator().next();
            add(w, 3);
            msg(name(w) + " is the last one standing (+3)", game.color);
            titleAll(name(w), "takes round " + round, game.color);
        } else if (!alive.isEmpty()) {
            for (UUID id : alive) add(id, 1);
            msg("Time! Everyone still standing scores 1", NamedTextColor.YELLOW);
        }
        soundAll(Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        for (UUID id : alive) {
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p != null) {
                p.getInventory().clear();
                Travel.teleport(p, spectate());
            }
        }
        alive.clear();
        board(new Location(world, OX + 0.5, TOP + 9, OZ + 0.5), "VOID FLOOR Â· AFTER ROUND " + round);
        phase = Phase.BREAK;
        phaseAge = 0;
    }

    // ------------------------------------------------------------------ actions

    @Override
    void attack(Player a, Player v) {
        if (phase != Phase.PLAY || !alive.contains(a.getUniqueId()) || !alive.contains(v.getUniqueId())) return;
        if (!isKit(a.getInventory().getItemInMainHand(), Material.STICK)) return;
        long now = System.currentTimeMillis();
        if (now - swing.getOrDefault(a.getUniqueId(), 0L) < 450) return;
        swing.put(a.getUniqueId(), now);
        Vector dir = v.getLocation().toVector().subtract(a.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 1e-4) dir = a.getLocation().getDirection().setY(0);
        double power = v.isSneaking() ? 0.55 : 0.95;
        v.setVelocity(dir.normalize().multiply(power).setY(v.isSneaking() ? 0.28 : 0.42));
        lastHit.put(v.getUniqueId(), a.getUniqueId());
        lastHitAt.put(v.getUniqueId(), now);
        world.playSound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 1f);
        world.spawnParticle(Particle.SWEEP_ATTACK, v.getLocation().add(0, 1, 0), 1);
        world.spawnParticle(Particle.CLOUD, v.getLocation().add(0, 0.2, 0), 6, 0.2, 0.05, 0.2, 0.03);
    }

    @Override
    void interact(Player p, ItemStack item, PlayerInteractEvent e) {
        if (!isKit(item, Material.FEATHER)) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        if (phase != Phase.PLAY || !alive.contains(p.getUniqueId())) return;
        long now = System.currentTimeMillis();
        if (now - leap.getOrDefault(p.getUniqueId(), 0L) < 700) return;
        leap.put(p.getUniqueId(), now);
        Vector d = p.getLocation().getDirection().setY(0);
        if (d.lengthSquared() > 1e-4) d.normalize().multiply(0.55);
        p.setVelocity(d.setY(0.78));
        item.setAmount(item.getAmount() - 1);
        world.playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1f, 1.2f);
        world.spawnParticle(Particle.CLOUD, p.getLocation(), 14, 0.3, 0.05, 0.3, 0.05);
    }

    @Override
    void projectile(Player shooter, Projectile proj, Block block, Player victim) {
        if (phase != Phase.PLAY) return;
        if (block != null && isTile(block)) {
            crack(block, 7);
            world.spawnParticle(Particle.SNOWFLAKE, block.getLocation().add(0.5, 1, 0.5), 8, 0.3, 0.1, 0.3, 0.02);
        }
        if (victim != null && alive.contains(victim.getUniqueId()) && !victim.equals(shooter)) {
            Vector d = proj.getVelocity().setY(0);
            if (d.lengthSquared() > 1e-4) victim.setVelocity(victim.getVelocity().add(d.normalize().multiply(0.45).setY(0.22)));
            lastHit.put(victim.getUniqueId(), shooter.getUniqueId());
            lastHitAt.put(victim.getUniqueId(), System.currentTimeMillis());
            world.playSound(victim.getLocation(), Sound.BLOCK_POWDER_SNOW_BREAK, 1f, 1.3f);
        }
    }

    @Override
    void removed(Player p) {
        alive.remove(p.getUniqueId());
        super.removed(p);
    }
}
