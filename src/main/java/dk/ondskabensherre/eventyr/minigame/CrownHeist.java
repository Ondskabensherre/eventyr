package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Crown Heist: one crown sits on the dais of a walled sky courtyard. Wear it and every second scores; anyone who hits
 * the wearer steals it (2 s of steal-immunity after each theft). The wearer glows and leaves a gold trail, so there is no
 * hiding for long: run around pillars, take the corner jump pads, shove chasers away. First to 30 crown-seconds wins the
 * round (or the most after 2 minutes); first to 2 rounds wins the match.
 */
final class CrownHeist extends Match {
    static final int OX = -1000, OZ = 0, FLOOR = 120, R = 16, OUT_Y = 112;
    private static final int TARGET = 30, ROUND_MAX = 20 * 120, COUNT = 60, WIN_ROUNDS = 2, MAX_ROUNDS = 3;
    static final int[][] PILLARS = {{-8, -8}, {8, -8}, {-8, 8}, {8, 8}, {0, -11}, {0, 11}, {-11, 0}, {11, 0}};
    static final int[][] PADS = {{-13, -13}, {13, -13}, {-13, 13}, {13, 13}};

    private enum Phase { COUNTDOWN, PLAY, BREAK }
    private Phase phase;
    private int phaseAge, round;
    private final Set<Block> placed = new HashSet<>();
    private final Map<UUID, Integer> secs = new HashMap<>();
    private final Map<UUID, Integer> total = new HashMap<>();
    private final Map<UUID, Long> dash = new HashMap<>(), swing = new HashMap<>(), pad = new HashMap<>();
    private UUID holder;
    private long immuneUntil;
    private int heldTicks;
    private ItemDisplay crown;

    CrownHeist(MinigameModule module, boolean ranked) {
        super(module, Game.CROWN_HEIST, ranked);
    }

    // ------------------------------------------------------------------ arena

    @Override
    void setup() {
        MiniWorld.hold(world, OX - R - 4, OZ - R - 4, OX + R + 4, OZ + R + 4);
        build();
    }

    private void put(int x, int y, int z, Material m) {
        Block b = world.getBlockAt(OX + x, y, OZ + z);
        if (b.getType() != m) b.setType(m, false);
        placed.add(b);
    }

    private void build() {
        for (int x = -R - 1; x <= R + 1; x++) for (int z = -R - 1; z <= R + 1; z++) {
            int edge = Math.max(Math.abs(x), Math.abs(z));
            Material floor;
            if (edge == R + 1) floor = Material.POLISHED_BLACKSTONE_BRICKS;
            else if (edge <= 2) floor = edge == 0 ? Material.GOLD_BLOCK : Material.CHISELED_STONE_BRICKS;
            else if (x == 0 || z == 0 || Math.abs(x) == Math.abs(z)) floor = Material.POLISHED_ANDESITE;
            else floor = (Math.floorMod(x * 7 + z * 13, 5) == 0) ? Material.CRACKED_STONE_BRICKS : Material.STONE_BRICKS;
            put(x, FLOOR, z, floor);
            put(x, FLOOR - 1, z, Material.DEEPSLATE_TILES);
            if (edge == R + 1) {
                for (int y = 1; y <= 3; y++) put(x, FLOOR + y, z, y == 3 ? Material.STONE_BRICK_WALL : Material.MOSSY_STONE_BRICKS);
                for (int y = 4; y <= 9; y++) put(x, FLOOR + y, z, Material.BARRIER);
                if ((x + z) % 6 == 0) put(x, FLOOR + 4, z, Material.LANTERN);
            }
        }
        // the dais
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            if (Math.max(Math.abs(x), Math.abs(z)) == 2) put(x, FLOOR + 1, z, Material.STONE_BRICK_SLAB);
        // pillars for cover
        for (int[] pl : PILLARS) for (int dx = 0; dx <= 1; dx++) for (int dz = 0; dz <= 1; dz++) {
            for (int y = 1; y <= 4; y++) put(pl[0] + dx, FLOOR + y, pl[1] + dz, y == 4 ? Material.SEA_LANTERN : Material.POLISHED_DEEPSLATE);
        }
        // jump pads in the corners
        for (int[] p : PADS) put(p[0], FLOOR, p[1], Material.SLIME_BLOCK);
    }

    @Override
    void teardown() {
        for (Block b : placed) b.setType(Material.AIR, false);
        placed.clear();
    }

    @Override
    Location spawn(Player p, int index) {
        double a = Math.PI * 2 * index / Math.max(2, Math.max(names.size(), index + 1)) + Math.PI / 4;
        double x = OX + 0.5 + Math.cos(a) * 13, z = OZ + 0.5 + Math.sin(a) * 13;
        Location l = new Location(world, x, FLOOR + 1, z);
        l.setDirection(new Vector(OX + 0.5 - x, 0, OZ + 0.5 - z));
        return l;
    }

    private Location dais() {
        return new Location(world, OX + 0.5, FLOOR + 1.6, OZ + 0.5);
    }

    // ------------------------------------------------------------------ rounds

    @Override
    void started() {
        startRound();
    }

    private void startRound() {
        round++;
        secs.clear();
        holder = null;
        heldTicks = 0;
        int i = 0;
        for (Player p : players()) {
            secs.put(p.getUniqueId(), 0);
            Travel.teleport(p, spawn(p, i++));
            p.setVelocity(new Vector());
            p.setGlowing(false);
            p.getInventory().clear();
            p.getInventory().setItem(0, kit(Material.STICK, 1, "Shove Stick", TextColor.color(0xFFD27F),
                    "Hit the crown wearer to steal the crown.", "The wearer's shoves push harder."));
            p.getInventory().setItem(1, kit(Material.FEATHER, 1, "Dash Feather", TextColor.color(0xFFFFFF),
                    "Right-click: dash forward (5 s, wearer 9 s)."));
            p.getInventory().setHeldItemSlot(0);
        }
        placeCrownOnDais(false);
        phase = Phase.COUNTDOWN;
        phaseAge = 0;
        refreshBoard();
    }

    private void placeCrownOnDais(boolean announce) {
        if (crown == null || !crown.isValid()) {
            crown = spawnTracked(dais(), ItemDisplay.class, d -> {
                d.setItemStack(new ItemStack(Material.GOLDEN_HELMET));
                d.setBillboard(Display.Billboard.FIXED);
                d.setGlowing(true);
                d.setGlowColorOverride(Color.fromRGB(0xFFC94A));
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.4f, 1.4f, 1.4f), new AxisAngle4f()));
            });
        } else {
            crown.teleport(dais());
        }
        if (announce) {
            msg("The crown returns to the dais!", NamedTextColor.YELLOW);
            world.playSound(dais(), Sound.BLOCK_BELL_USE, 1f, 1.2f);
        }
    }

    private void refreshBoard() {
        // score = round wins (the ranking); the board shows this round's crown seconds as well
        if (board == null || !board.isValid()) board(new Location(world, OX + 0.5, FLOOR + 8, OZ + 0.5), "CROWN HEIST");
        Component text = Component.text("CROWN HEIST · ROUND " + round + "\n", game.color, TextDecoration.BOLD);
        for (UUID id : ranking()) {
            text = text.append(Component.text((id.equals(holder) ? "♛ " : "   ") + name(id) + "  ", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(secs.getOrDefault(id, 0) + "/" + TARGET, NamedTextColor.YELLOW).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("  rounds " + score.getOrDefault(id, 0) + "\n", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false));
        }
        board.text(text);
    }

    /** Round wins, then crown seconds over the whole match. */
    private List<UUID> ranking() {
        List<UUID> r = new ArrayList<>(names.keySet());
        r.removeIf(id -> !active.contains(id));
        r.sort(Comparator.comparingInt((UUID id) -> score.getOrDefault(id, 0) * 10000 + total.getOrDefault(id, 0) + secs.getOrDefault(id, 0)).reversed());
        return r;
    }

    @Override
    void tick() {
        phaseAge++;
        switch (phase) {
            case COUNTDOWN -> {
                bar.color(BossBar.Color.YELLOW);
                bar.name(Component.text("Round " + round + " · the crown appears in " + Math.max(0, (COUNT - phaseAge) / 20 + 1) + " s", game.color));
                bar.progress(Math.max(0f, 1f - phaseAge / (float) COUNT));
                if (phaseAge % 20 == 0 && phaseAge < COUNT) soundAll(Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.2f);
                if (phaseAge >= COUNT) {
                    phase = Phase.PLAY;
                    phaseAge = 0;
                    titleAll("GRAB THE CROWN", "Hit the wearer to steal it", game.color);
                    soundAll(Sound.BLOCK_BELL_USE, 1f, 1f);
                }
                spinCrown();
            }
            case PLAY -> play();
            case BREAK -> {
                bar.progress(Math.max(0f, 1f - phaseAge / 100f));
                if (phaseAge >= 100) {
                    UUID best = ranking().isEmpty() ? null : ranking().get(0);
                    if (round >= MAX_ROUNDS || (best != null && score.getOrDefault(best, 0) >= WIN_ROUNDS)) finish(ranking());
                    else startRound();
                }
            }
        }
    }

    private void spinCrown() {
        if (crown == null || !crown.isValid() || holder != null) return;
        Location l = dais().add(0, Math.sin(age * 0.12) * 0.15, 0);
        l.setYaw((age * 6) % 360);
        crown.teleport(l);
        if (age % 3 == 0) {
            world.spawnParticle(Particle.WAX_ON, l, 3, 0.3, 0.3, 0.3, 0.5);
            ring(world, dais().add(0, -0.55, 0), 1.6, new Particle.DustOptions(Color.fromRGB(0xFFC94A), 1.1f), 18);
        }
    }

    private void play() {
        spinCrown();
        Player h = holder == null ? null : Bukkit.getPlayer(holder);
        if (holder != null && (h == null || !has(h))) {
            holder = null;
            placeCrownOnDais(true);
            h = null;
        }
        for (Player p : players()) {
            Location l = p.getLocation();
            if (l.getY() < OUT_Y) {
                if (p.getUniqueId().equals(holder)) drop(p, "fell off");
                Travel.teleport(p, spawn(p, (int) (Math.random() * 4)));
                continue;
            }
            // pick the crown up from the dais
            if (holder == null && crown != null && crown.isValid() && l.distanceSquared(dais()) < 2.6) take(p, null);
            // jump pads
            Block under = l.clone().add(0, -0.2, 0).getBlock();
            long now = System.currentTimeMillis();
            if (under.getType() == Material.SLIME_BLOCK && now - pad.getOrDefault(p.getUniqueId(), 0L) > 800) {
                pad.put(p.getUniqueId(), now);
                Vector toCentre = new Vector(OX + 0.5 - l.getX(), 0, OZ + 0.5 - l.getZ()).normalize().multiply(0.9);
                p.setVelocity(toCentre.setY(1.15));
                world.playSound(l, Sound.BLOCK_SLIME_BLOCK_FALL, 1f, 0.8f);
                world.playSound(l, Sound.ENTITY_BREEZE_JUMP, 0.8f, 1f);
                world.spawnParticle(Particle.ITEM_SLIME, l, 12, 0.3, 0.1, 0.3, 0.1);
            }
        }
        // Pickups and falls above may have changed the wearer during this tick.
        h = holder == null ? null : Bukkit.getPlayer(holder);
        // the wearer scores and sparkles
        if (h != null) {
            heldTicks++;
            Location at = h.getLocation();
            if (age % 2 == 0) world.spawnParticle(Particle.WAX_ON, at.clone().add(0, 0.2, 0), 2, 0.25, 0.1, 0.25, 0.2);
            if (age % 4 == 0) ring(world, at.clone().add(0, 2.35, 0), 0.45, new Particle.DustOptions(Color.fromRGB(0xFFC94A), 0.9f), 10);
            if (System.currentTimeMillis() < immuneUntil && age % 3 == 0)
                world.spawnParticle(Particle.END_ROD, at.clone().add(0, 1, 0), 2, 0.4, 0.6, 0.4, 0.01);
            if (heldTicks % 20 == 0) {
                int s = secs.merge(holder, 1, Integer::sum);
                h.playSound(at, Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f, 0.6f + s / (float) TARGET);
                if (s >= TARGET) {
                    endRound(holder);
                    return;
                }
                if (s == TARGET - 5) msg(name(holder) + " is 5 seconds from the round!", NamedTextColor.GOLD);
            }
        }
        if (age % 10 == 0) refreshBoard();
        // bars
        String who = h == null ? "Crown on the dais" : name(holder) + " wears the crown (" + secs.getOrDefault(holder, 0) + "/" + TARGET + ")";
        bar.color(BossBar.Color.YELLOW);
        bar.name(Component.text("Round " + round + " · " + who + " · " + (ROUND_MAX - phaseAge) / 20 + " s", game.color));
        int best = secs.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        bar.progress(Math.min(1f, best / (float) TARGET));
        if (age % 10 == 0) for (Player p : players()) {
            boolean me = p.getUniqueId().equals(holder);
            action(p, me ? "You have the crown! Run!  " + secs.getOrDefault(holder, 0) + "/" + TARGET
                    : "Crown: " + secs.getOrDefault(p.getUniqueId(), 0) + "/" + TARGET + "  ·  hit the glowing wearer to steal it",
                    me ? NamedTextColor.GOLD : NamedTextColor.YELLOW);
        }
        if (phaseAge >= ROUND_MAX) {
            UUID best2 = null;
            int bs = -1;
            for (Map.Entry<UUID, Integer> e : secs.entrySet()) if (active.contains(e.getKey()) && e.getValue() > bs) { bs = e.getValue(); best2 = e.getKey(); }
            endRound(bs > 0 ? best2 : null);
        }
    }

    private void take(Player p, Player from) {
        holder = p.getUniqueId();
        heldTicks = 0;
        immuneUntil = System.currentTimeMillis() + 2000;
        if (crown != null && crown.isValid()) crown.teleport(dais().add(0, -40, 0));   // hidden while worn
        p.getInventory().setHelmet(kit(Material.GOLDEN_HELMET, 1, "The Crown", game.color, "Every second you wear it scores."));
        p.setGlowing(true);
        Location at = p.getLocation();
        world.playSound(at, Sound.ITEM_ARMOR_EQUIP_GOLD, 1f, 1f);
        world.playSound(at, Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
        world.spawnParticle(Particle.TOTEM_OF_UNDYING, at.clone().add(0, 1.2, 0), 20, 0.3, 0.5, 0.3, 0.3);
        if (from != null) {
            from.getInventory().setHelmet(null);
            from.setGlowing(false);
            Vector kb = from.getLocation().toVector().subtract(at.toVector()).setY(0);
            if (kb.lengthSquared() > 1e-4) from.setVelocity(kb.normalize().multiply(0.6).setY(0.35));
            msg(p.getName() + " stole the crown from " + from.getName() + "!", NamedTextColor.GOLD);
            title(from, "", "Crown stolen!", NamedTextColor.RED);
        } else {
            msg(p.getName() + " grabbed the crown!", NamedTextColor.GOLD);
        }
        title(p, "", "You have the crown!", game.color);
        refreshBoard();
    }

    private void drop(Player p, String why) {
        if (!p.getUniqueId().equals(holder)) return;
        p.getInventory().setHelmet(null);
        p.setGlowing(false);
        holder = null;
        msg(p.getName() + " " + why + "; the crown returns to the dais", NamedTextColor.YELLOW);
        placeCrownOnDais(false);
    }

    private void endRound(UUID winner) {
        for (Player p : players()) {
            p.getInventory().clear();
            p.setGlowing(false);
        }
        holder = null;
        for (Map.Entry<UUID, Integer> e : secs.entrySet()) total.merge(e.getKey(), e.getValue(), Integer::sum);
        secs.replaceAll((k, v) -> 0);
        if (winner != null) {
            add(winner, 1);
            msg(name(winner) + " takes round " + round + "!", game.color);
            titleAll(name(winner), "takes round " + round, game.color);
        } else {
            msg("Nobody held the crown; no round winner.", NamedTextColor.GRAY);
        }
        soundAll(Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        if (crown != null && crown.isValid()) crown.teleport(dais());
        refreshBoard();
        bar.name(Component.text("Next round in 5 s", game.color));
        phase = Phase.BREAK;
        phaseAge = 0;
    }

    // ------------------------------------------------------------------ actions

    @Override
    void attack(Player a, Player v) {
        if (phase != Phase.PLAY) return;
        long now = System.currentTimeMillis();
        if (now - swing.getOrDefault(a.getUniqueId(), 0L) < 400) return;
        swing.put(a.getUniqueId(), now);
        boolean aWears = a.getUniqueId().equals(holder), vWears = v.getUniqueId().equals(holder);
        if (vWears && now >= immuneUntil) {
            take(a, v);
            return;
        }
        Vector d = v.getLocation().toVector().subtract(a.getLocation().toVector()).setY(0);
        if (d.lengthSquared() < 1e-4) return;
        v.setVelocity(d.normalize().multiply(aWears ? 0.95 : 0.5).setY(aWears ? 0.4 : 0.25));
        world.playSound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.9f, aWears ? 0.8f : 1.2f);
        world.spawnParticle(Particle.SWEEP_ATTACK, v.getLocation().add(0, 1, 0), 1);
        if (vWears) action(a, "The crown is protected for a moment", NamedTextColor.GRAY);
    }

    @Override
    void interact(Player p, ItemStack item, PlayerInteractEvent e) {
        if (!isKit(item, Material.FEATHER)) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        if (phase != Phase.PLAY) return;
        long now = System.currentTimeMillis();
        long cd = p.getUniqueId().equals(holder) ? 9000 : 5000;
        long since = now - dash.getOrDefault(p.getUniqueId(), 0L);
        if (since < cd) {
            action(p, "Dash ready in " + (cd - since + 999) / 1000 + " s", NamedTextColor.GRAY);
            return;
        }
        dash.put(p.getUniqueId(), now);
        p.setCooldown(Material.FEATHER, (int) (cd / 50));
        Vector d = p.getLocation().getDirection().setY(0);
        if (d.lengthSquared() < 1e-4) return;
        p.setVelocity(d.normalize().multiply(1.25).setY(0.25));
        world.playSound(p.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.9f, 1.3f);
        world.spawnParticle(Particle.CLOUD, p.getLocation().add(0, 0.3, 0), 12, 0.3, 0.1, 0.3, 0.05);
    }

    @Override
    void removed(Player p) {
        if (p.getUniqueId().equals(holder)) {
            holder = null;
            if (phase == Phase.PLAY) placeCrownOnDais(true);
        }
        super.removed(p);
    }

    @Override
    List<UUID> byScore() {
        return ranking();
    }
}
