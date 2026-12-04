package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sky Rally: a hang-glider race (the real Eventyr hang glider, its real flight model) through 12 rings in the sky. Two
 * signal-fire pads float below the course; their updraft is the only way to gain height, so the race is about the line:
 * dive for speed, circle the updraft just long enough, glide into the next ring. Your next ring sparkles for you alone.
 * Fall below the course (or right-click the Return Feather) to restart at your last ring. Two heats; 6/4/3/2/1 points.
 */
final class SkyRally extends Match {
    static final int OX = 1000, OZ = 0, START_Y = 170, FLOOR = 100;
    private static final int HEATS = 2, HEAT_MAX = 20 * 150, AFTER_FIRST = 20 * 30, COUNT = 100;
    private static final int[] POINTS = {6, 4, 3, 2, 1};
    /** Ring centres relative to the origin; the last one is the finish. */
    static final int[][] RINGS = {
            {0, 164, 28}, {10, 160, 52}, {30, 156, 70}, {55, 151, 78},
            {100, 153, 78}, {122, 149, 62}, {130, 145, 38}, {124, 141, 14},
            {104, 137, -2}, {52, 138, -12}, {28, 133, -6}, {8, 128, 6}};
    /** Signal-fire updraft pads (centre, 7x7). */
    static final int[][] PADS = {{78, 132, 80}, {78, 116, -8}};
    static final double RADIUS = 4.5;

    private final Vector[] centre = new Vector[RINGS.length];
    private final Vector[] normal = new Vector[RINGS.length];
    private final Set<Block> placed = new HashSet<>();
    private final List<Location> startGate = new ArrayList<>();

    private enum Phase { COUNTDOWN, RACE, BREAK }
    private Phase phase;
    private int phaseAge, heat, firstFinish = -1;
    private final Map<UUID, Integer> next = new HashMap<>();
    private final Map<UUID, Vector> lastPos = new HashMap<>();
    private final Map<UUID, Integer> finishTick = new LinkedHashMap<>();
    private final Map<UUID, Long> feather = new HashMap<>();
    private final Map<UUID, Integer> respawning = new HashMap<>();

    SkyRally(MinigameModule module, boolean ranked) {
        super(module, Game.SKY_RALLY, ranked);
        Vector prev = new Vector(OX + 0.5, START_Y + 1, OZ + 0.5);
        for (int i = 0; i < RINGS.length; i++) {
            centre[i] = new Vector(OX + RINGS[i][0] + 0.5, RINGS[i][1] + 0.5, OZ + RINGS[i][2] + 0.5);
        }
        for (int i = 0; i < RINGS.length; i++) {
            Vector a = i == 0 ? prev : centre[i - 1];
            Vector b = i + 1 < RINGS.length ? centre[i + 1] : centre[i].clone().multiply(2).subtract(centre[i - 1]);
            normal[i] = b.clone().subtract(a).setY(0).normalize();
        }
    }

    // ------------------------------------------------------------------ arena

    @Override
    void setup() {
        MiniWorld.hold(world, OX - 16, OZ - 24, OX + 140, OZ + 96);
        build();
    }

    private void put(int x, int y, int z, Material m) {
        Block b = world.getBlockAt(x, y, z);
        b.setType(m, false);
        placed.add(b);
    }

    private void build() {
        // start platform: 11 x 7, glass walls and a barrier gate at the front that opens on GO
        for (int x = -5; x <= 5; x++) for (int z = -4; z <= 2; z++) {
            put(OX + x, START_Y, OZ + z, (x + z) % 2 == 0 ? Material.SMOOTH_QUARTZ : Material.CALCITE);
            boolean wall = Math.abs(x) == 5 || z == -4;
            for (int y = 1; y <= 2; y++) {
                if (wall) put(OX + x, START_Y + y, OZ + z, Material.LIGHT_BLUE_STAINED_GLASS);
                else if (z == 2) {
                    put(OX + x, START_Y + y, OZ + z, Material.BARRIER);
                    startGate.add(new Location(world, OX + x, START_Y + y, OZ + z));
                }
            }
        }
        for (int x = -5; x <= 5; x += 10) put(OX + x, START_Y + 3, OZ + 2, Material.SEA_LANTERN);
        // rings
        for (int i = 0; i < RINGS.length; i++) {
            boolean fin = i == RINGS.length - 1;
            Vector c = centre[i], n = normal[i];
            Vector u = new Vector(-n.getZ(), 0, n.getX());
            Set<Long> done = new HashSet<>();
            for (int s = 0; s < 72; s++) {
                double a = Math.PI * 2 * s / 72;
                double r = RADIUS + 0.6;
                int x = (int) Math.floor(c.getX() + u.getX() * Math.cos(a) * r);
                int y = (int) Math.floor(c.getY() + Math.sin(a) * r);
                int z = (int) Math.floor(c.getZ() + u.getZ() * Math.cos(a) * r);
                long k = ((long) x << 40) ^ ((long) y << 20) ^ z;
                if (!done.add(k)) continue;
                Material m = fin ? (done.size() % 3 == 0 ? Material.GLOWSTONE : Material.GOLD_BLOCK)
                        : (done.size() % 4 == 0 ? Material.SEA_LANTERN : (i % 2 == 0 ? Material.LIGHT_BLUE_STAINED_GLASS : Material.CYAN_STAINED_GLASS));
                put(x, y, z, m);
            }
            final int num = i + 1;
            spawnTracked(new Location(world, c.getX(), c.getY() + RADIUS + 1.6, c.getZ()), TextDisplay.class, d -> {
                d.text(Component.text(fin ? "FINISH" : String.valueOf(num), fin ? NamedTextColor.GOLD : NamedTextColor.AQUA));
                d.setBillboard(Display.Billboard.CENTER);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(),
                        new org.joml.Vector3f(3f, 3f, 3f), new org.joml.AxisAngle4f()));
            });
        }
        // updraft pads: 7x7 signal fires on hay, a dark rim
        for (int[] pad : PADS) {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
                int bx = OX + pad[0] + x, by = pad[1], bz = OZ + pad[2] + z;
                if (Math.abs(x) == 4 || Math.abs(z) == 4) {
                    put(bx, by, bz, Material.POLISHED_BLACKSTONE_BRICKS);
                    continue;
                }
                put(bx, by - 1, bz, Material.HAY_BLOCK);
                Block b = world.getBlockAt(bx, by, bz);
                Campfire cf = (Campfire) Material.CAMPFIRE.createBlockData();
                cf.setLit(true);
                cf.setSignalFire(true);
                b.setBlockData(cf, false);
                placed.add(b);
            }
            final int[] at = pad;
            spawnTracked(new Location(world, OX + at[0] + 0.5, at[1] + 4, OZ + at[2] + 0.5), TextDisplay.class, d -> {
                d.text(Component.text("UPDRAFT\ncircle above to climb", NamedTextColor.GOLD));
                d.setBillboard(Display.Billboard.CENTER);
                d.setBrightness(new Display.Brightness(15, 15));
            });
        }
    }

    @Override
    void teardown() {
        for (Block b : placed) b.setType(Material.AIR, false);
        placed.clear();
    }

    @Override
    Location spawn(Player p, int index) {
        return new Location(world, OX + 0.5 + (index - 2) * 2, START_Y + 1, OZ - 1.5, 0, 10);
    }

    private Location checkpoint(UUID id) {
        int n = next.getOrDefault(id, 0);
        if (n == 0) return new Location(world, OX + 0.5, START_Y + 1, OZ + 0.5, 0, 10);
        Vector c = centre[n - 1].clone().add(normal[n - 1].clone().multiply(4)).add(new Vector(0, 3, 0));
        Location l = c.toLocation(world);
        Vector to = centre[n].clone().subtract(c);
        l.setDirection(to);
        return l;
    }

    // ------------------------------------------------------------------ heats

    @Override
    void started() {
        startHeat();
    }

    private void startHeat() {
        heat++;
        next.clear();
        lastPos.clear();
        finishTick.clear();
        firstFinish = -1;
        for (Location g : startGate) {
            g.getBlock().setType(Material.BARRIER, false);
            placed.add(g.getBlock());
        }
        int i = 0;
        for (Player p : players()) {
            next.put(p.getUniqueId(), 0);
            Travel.teleport(p, spawn(p, i++));
            p.setVelocity(new Vector());
            p.getInventory().clear();
            ItemStack glider = ItemModule.get() == null ? null : ItemModule.get().create("hang_glider", 1);
            if (glider != null) {
                var meta = glider.getItemMeta();
                meta.getPersistentDataContainer().set(KIT, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
                glider.setItemMeta(meta);
                p.getInventory().setItem(0, glider);
            }
            p.getInventory().setItem(8, kit(Material.FEATHER, 1, "Return Feather", TextColor.color(0xBFEFFF),
                    "Right-click: back to your last ring."));
            p.getInventory().setHeldItemSlot(0);
        }
        phase = Phase.COUNTDOWN;
        phaseAge = 0;
        board(new Location(world, OX + 0.5, START_Y + 6, OZ + 6.5), "SKY RALLY · HEAT " + heat + "/" + HEATS);
    }

    @Override
    void tick() {
        phaseAge++;
        switch (phase) {
            case COUNTDOWN -> {
                bar.color(BossBar.Color.BLUE);
                bar.name(Component.text("Heat " + heat + "/" + HEATS + " · jump off the front and hold the glider", game.color));
                bar.progress(Math.max(0f, 1f - phaseAge / (float) COUNT));
                if (phaseAge % 20 == 0 && phaseAge < COUNT) {
                    titleAll(String.valueOf((COUNT - phaseAge) / 20), "Heat " + heat, NamedTextColor.WHITE);
                    soundAll(Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.2f);
                }
                if (phaseAge >= COUNT) {
                    for (Location g : startGate) g.getBlock().setType(Material.AIR, false);
                    titleAll("GO!", "Jump!", game.color);
                    soundAll(Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
                    soundAll(Sound.ENTITY_PHANTOM_FLAP, 1f, 0.8f);
                    phase = Phase.RACE;
                    phaseAge = 0;
                }
            }
            case RACE -> race();
            case BREAK -> {
                bar.progress(Math.max(0f, 1f - phaseAge / 100f));
                if (phaseAge >= 100) {
                    if (heat >= HEATS) finish(byScore());
                    else startHeat();
                }
            }
        }
    }

    private void race() {
        for (Player p : players()) {
            UUID id = p.getUniqueId();
            if (finishTick.containsKey(id)) continue;
            int n = next.getOrDefault(id, 0);
            Vector pos = p.getLocation().toVector().add(new Vector(0, 0.9, 0));
            Vector prev = lastPos.put(id, pos);
            if (prev != null && n < RINGS.length) {
                Vector c = centre[n], nn = normal[n];
                double s0 = prev.clone().subtract(c).dot(nn), s1 = pos.clone().subtract(c).dot(nn);
                if (s0 < 0 && s1 >= 0) {
                    double t = s0 / (s0 - s1);
                    Vector hit = prev.clone().add(pos.clone().subtract(prev).multiply(t));
                    if (hit.distance(c) <= RADIUS + 0.3) passed(p, n);
                }
            }
            if (p.getY() < FLOOR) respawn(p, "You dropped out of the sky");
            // personal guide: your next ring sparkles, only you see it
            n = next.getOrDefault(id, 0);
            if (n < RINGS.length && age % 4 == 0) {
                Vector c = centre[n], nn = normal[n], u = new Vector(-nn.getZ(), 0, nn.getX());
                for (int s = 0; s < 24; s++) {
                    double a = Math.PI * 2 * s / 24 + age * 0.05;
                    p.spawnParticle(Particle.END_ROD, c.getX() + u.getX() * Math.cos(a) * RADIUS, c.getY() + Math.sin(a) * RADIUS,
                            c.getZ() + u.getZ() * Math.cos(a) * RADIUS, 1, 0, 0, 0, 0);
                }
            }
            if (age % 5 == 0) {
                double dist = n < RINGS.length ? p.getLocation().toVector().distance(centre[n]) : 0;
                action(p, String.format(Locale.ROOT, "Ring %d/%d  ·  %s  ·  next %.0f m  ·  %s", Math.min(n + 1, RINGS.length),
                        RINGS.length, clock(phaseAge), dist, n < RINGS.length && centre[n].getY() > p.getY() + 2 ? "CLIMB" : "glide"),
                        TextColor.color(0x9FE3FF));
            }
        }
        // shared boss bar: the leader and the clock
        UUID lead = leader();
        bar.name(Component.text("Heat " + heat + "/" + HEATS + " · " + clock(phaseAge)
                + (lead == null ? "" : " · leader " + name(lead) + " (ring " + Math.min(next.getOrDefault(lead, 0) + 1, RINGS.length) + ")")
                + (firstFinish >= 0 ? " · " + Math.max(0, (AFTER_FIRST - (phaseAge - firstFinish)) / 20) + " s left" : ""), game.color));
        bar.progress(firstFinish >= 0 ? Math.max(0f, 1f - (phaseAge - firstFinish) / (float) AFTER_FIRST)
                : Math.max(0f, 1f - phaseAge / (float) HEAT_MAX));
        boolean allDone = players().stream().allMatch(p -> finishTick.containsKey(p.getUniqueId()));
        if (allDone || phaseAge >= HEAT_MAX || (firstFinish >= 0 && phaseAge - firstFinish >= AFTER_FIRST)) endHeat();
    }

    private UUID leader() {
        UUID best = null;
        int bn = -1;
        for (UUID id : next.keySet()) {
            if (!active.contains(id)) continue;
            int n = finishTick.containsKey(id) ? 100000 - finishTick.get(id) : next.get(id);   // finishers lead, earliest first
            if (n > bn) { bn = n; best = id; }
        }
        return best;
    }

    private void passed(Player p, int n) {
        UUID id = p.getUniqueId();
        next.put(id, n + 1);
        Location at = centre[n].toLocation(world);
        if (n == RINGS.length - 1) {
            finishTick.put(id, phaseAge);
            if (firstFinish < 0) firstFinish = phaseAge;
            int place = finishTick.size();
            msg(name(id) + " finished " + ordinal(place) + " in " + clock(phaseAge), game.color);
            title(p, ordinal(place) + "!", clock(phaseAge), NamedTextColor.GOLD);
            world.spawnParticle(Particle.FIREWORK, at, 60, 2, 2, 2, 0.15);
            soundAll(Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1f, 1f);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1.2f);
            p.getInventory().clear();
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.SkyRally").runTaskLater(Eventyr.get(), () -> {
                if (p.isOnline() && has(p)) Travel.teleport(p, new Location(world, OX + 0.5, START_Y + 1, OZ - 1.5, 0, 20));
            }, 10L);
        } else {
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f, 0.8f + n * 0.1f);
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.6f);
            world.spawnParticle(Particle.DUST, at, 40, 2.5, 2.5, 2.5, 0, new Particle.DustOptions(Color.fromRGB(0x6FD3FF), 1.6f));
            action(p, "Ring " + (n + 1) + " ✔", NamedTextColor.AQUA);
        }
    }

    private void respawn(Player p, String why) {
        Integer last = respawning.get(p.getUniqueId());
        if (last != null && age - last < 10) return;
        respawning.put(p.getUniqueId(), age);
        Location cp = checkpoint(p.getUniqueId());
        lastPos.remove(p.getUniqueId());
        p.getInventory().setHeldItemSlot(4);          // let go of the glider so its flight ends cleanly
        p.setVelocity(new Vector());
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.minigame.SkyRally").runTaskLater(Eventyr.get(), () -> {
            if (!p.isOnline() || !has(p)) return;
            p.setFallDistance(0);
            Travel.teleport(p, cp);
            p.setVelocity(new Vector());
            p.getInventory().setHeldItemSlot(0);
            p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.4f);
            if (why != null) action(p, why + " · back to your last ring", NamedTextColor.GRAY);
        }, 2L);
    }

    private void endHeat() {
        List<UUID> order = new ArrayList<>(finishTick.keySet());
        List<UUID> dnf = new ArrayList<>();
        for (UUID id : names.keySet()) if (active.contains(id) && !finishTick.containsKey(id)) dnf.add(id);
        dnf.sort((a, b) -> next.getOrDefault(b, 0) - next.getOrDefault(a, 0));
        StringBuilder sb = new StringBuilder("Heat " + heat + ": ");
        for (int i = 0; i < order.size(); i++) {
            int pts = i < POINTS.length ? POINTS[i] : 0;
            add(order.get(i), pts);
            sb.append(ordinal(i + 1)).append(' ').append(name(order.get(i))).append(" +").append(pts).append("  ");
        }
        for (UUID id : dnf) sb.append(name(id)).append(" DNF (ring ").append(next.getOrDefault(id, 0)).append(")  ");
        msg(sb.toString().trim(), NamedTextColor.WHITE);
        for (Player p : players()) {
            p.getInventory().clear();
            if (!finishTick.containsKey(p.getUniqueId())) Travel.teleport(p, new Location(world, OX + 0.5, START_Y + 1, OZ - 1.5, 0, 20));
        }
        board(new Location(world, OX + 0.5, START_Y + 6, OZ + 6.5), "SKY RALLY · AFTER HEAT " + heat);
        bar.name(Component.text(heat >= HEATS ? "Final results…" : "Heat " + (heat + 1) + " in 5 s", game.color));
        phase = Phase.BREAK;
        phaseAge = 0;
    }

    // ------------------------------------------------------------------ actions

    @Override
    void interact(Player p, ItemStack item, PlayerInteractEvent e) {
        if (!isKit(item, Material.FEATHER)) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        if (phase != Phase.RACE || finishTick.containsKey(p.getUniqueId())) return;
        long now = System.currentTimeMillis();
        if (now - feather.getOrDefault(p.getUniqueId(), 0L) < 3000) return;
        feather.put(p.getUniqueId(), now);
        respawn(p, null);
    }

    static String clock(int ticks) {
        int ms = ticks * 50;
        return String.format(Locale.ROOT, "%d:%04.1f", ms / 60000, (ms % 60000) / 1000.0);
    }

    static String ordinal(int n) {
        return n + (n == 1 ? "st" : n == 2 ? "nd" : n == 3 ? "rd" : "th");
    }
}
