package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Every Eventyr weapon swing draws a trail in the weapon's element colour, shaped by weapon type
 * (whips have their own 3D lash, see {@link WhipLash}). Particles only, sent to everyone nearby:
 * swords and axes slash in arcs that alternate direction on combos, greatswords and scythes sweep wider, spears thrust,
 * hammers and maces smash overhead into a ground burst, daggers cross-slash, gauntlets punch, staffs and wands spiral.
 * Budget: at most ~60 particles per swing, one trail per player per 5 ticks.
 */
public final class WeaponTrails implements Module, Listener {

    private static final int GAP = 5;
    private final Map<UUID, Integer> last = new HashMap<>();
    private final Map<UUID, Integer> combo = new HashMap<>();
    private final Map<UUID, Integer> lastUse = new HashMap<>();
    public static int drawn;

    @Override
    public void enable() {
        dk.ondskabensherre.eventyr.CommandHub.register(io.papermc.paper.command.brigadier.Commands.literal("trailtest")
                .requires(src -> src.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> {
                    org.bukkit.World w = Bukkit.getWorlds().get(0);
                    Location at = new Location(w, 2300.5, 230, 2310.5);
                    w.getChunkAt(at).load(true);
                    org.bukkit.entity.Zombie z = w.spawn(at, org.bukkit.entity.Zombie.class, zz -> {
                        zz.setAI(false); zz.setGravity(false); zz.setSilent(true); zz.setPersistent(false);
                    });
                    java.util.Set<String> done = new java.util.TreeSet<>();
                    int ok = 0, bad = 0;
                    for (ItemDef d : dk.ondskabensherre.eventyr.Eventyr.get().content().items.values()) {
                        if (d.type == null || done.contains(d.type)) continue;
                        try {
                            if (trail(z, d, done.size())) { done.add(d.type); ok++; }
                        } catch (Throwable t) {
                            bad++;
                            dk.ondskabensherre.eventyr.Eventyr.get().getLogger().warning("EVENTYR-TRAILTEST " + d.id + " threw " + t);
                        }
                    }
                    Fx.later(10, z::remove);
                    String line = "EVENTYR-TRAILTEST summary: " + ok + " weapon types drew, " + bad + " threw " + done;
                    dk.ondskabensherre.eventyr.Eventyr.get().getLogger().info(line);
                    ctx.getSource().getSender().sendMessage(net.kyori.adventure.text.Component.text(line));
                    return 1;
                }), "Draw every weapon type's swing trail once on a dummy (admin)");
    }

    static Color color(String element, String rarity) {
        if (element != null) switch (element) {
            case "fire": return Color.fromRGB(255, 132, 40);
            case "frost": return Color.fromRGB(170, 226, 255);
            case "storm": return Color.fromRGB(120, 220, 255);
            case "void": return Color.fromRGB(168, 84, 255);
            case "shadow": return Color.fromRGB(86, 70, 120);
            case "holy": return Color.fromRGB(255, 226, 120);
            case "earth": return Color.fromRGB(176, 136, 88);
            case "water": return Color.fromRGB(70, 150, 255);
            case "arcane": return Color.fromRGB(236, 110, 255);
            case "nature": return Color.fromRGB(120, 222, 90);
            case "blood": return Color.fromRGB(200, 24, 40);
            default: break;
        }
        return switch (rarity == null ? "" : rarity) {
            case "uncommon" -> Color.fromRGB(150, 236, 140);
            case "rare" -> Color.fromRGB(110, 170, 255);
            case "epic" -> Color.fromRGB(196, 120, 255);
            case "legendary" -> Color.fromRGB(255, 196, 70);
            case "mythic", "secret" -> Color.fromRGB(255, 96, 96);
            default -> Color.fromRGB(226, 230, 238);
        };
    }

    static Particle accent(String element) {
        if (element == null) return null;
        return switch (element) {
            case "fire" -> Particle.FLAME;
            case "frost" -> Particle.SNOWFLAKE;
            case "storm" -> Particle.ELECTRIC_SPARK;
            case "void" -> Particle.REVERSE_PORTAL;
            case "shadow" -> Particle.SMOKE;
            case "holy" -> Particle.END_ROD;
            case "water" -> Particle.SPLASH;
            case "arcane" -> Particle.WITCH;
            case "nature" -> Particle.HAPPY_VILLAGER;
            case "blood" -> Particle.DAMAGE_INDICATOR;
            default -> null;
        };
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)
            lastUse.put(e.getPlayer().getUniqueId(), Bukkit.getCurrentTick());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        last.remove(id);
        combo.remove(id);
        lastUse.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        Player p = e.getPlayer();
        int now = Bukkit.getCurrentTick();
        Integer used = lastUse.get(p.getUniqueId());
        if (used != null && now - used <= 1) return;
        Integer prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < GAP) return;
        ItemDef def = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (def == null || def.type == null) return;
        int c = prev != null && now - prev < 30 ? combo.getOrDefault(p.getUniqueId(), 0) + 1 : 0;
        if (trail(p, def, c)) {
            last.put(p.getUniqueId(), now);
            combo.put(p.getUniqueId(), c);
        }
    }

    /** Arrows and bolts from Eventyr bows and crossbows leave a short element-coloured streak while they fly. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(ProjectileLaunchEvent e) {
        Projectile pr = e.getEntity();
        if (!(pr instanceof AbstractArrow) || !(pr.getShooter() instanceof Player p)) return;
        ItemDef def = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (def == null) def = ItemModule.defOf(p.getInventory().getItemInOffHand());
        if (def == null || !("bow".equals(def.type) || "crossbow".equals(def.type))) return;
        Color col = color(def.element, def.rarity);
        Particle acc = accent(def.element);
        float size = "common".equals(def.rarity) ? 0.8f : 1.0f;
        Fx.loop(1, 1, t -> {
            if (!pr.isValid() || ((AbstractArrow) pr).isInBlock() || t > 60) return false;
            Location at = pr.getLocation();
            Vector back = pr.getVelocity().clone().multiply(-0.5);
            dust(pr.getWorld(), at, col, size);
            dust(pr.getWorld(), at.clone().add(back), col, size * 0.7f);
            if (acc != null && t % 3 == 0) pr.getWorld().spawnParticle(acc, at, 1, 0.02, 0.02, 0.02, 0.0);
            return true;
        }, () -> {});
    }

    /** Draws the trail for one swing. Returns false for weapon types without a trail. */
    public boolean trail(org.bukkit.entity.LivingEntity p, ItemDef def, int comboStep) {
        Location eye = p.getEyeLocation();
        Vector fwd = eye.getDirection().normalize();
        Vector right = fwd.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        right.normalize();
        Vector up = right.clone().crossProduct(fwd).normalize();
        Location center = eye.clone().subtract(0, 0.35, 0);
        Color col = color(def.element, def.rarity);
        Particle acc = accent(def.element);
        boolean flip = comboStep % 2 == 1;
        float size = "legendary".equals(def.rarity) || "mythic".equals(def.rarity) || "secret".equals(def.rarity) ? 1.35f : 1.1f;
        switch (def.type) {
            case "sword", "axe", "woodaxe" -> arc(center, fwd, right, up, 2.0, 110, flip ? -0.35 : 0.35, flip, col, acc, size, 3);
            case "greatsword" -> arc(center, fwd, right, up, 2.6, 140, flip ? -0.5 : 0.5, flip, col, acc, size * 1.2f, 4);
            case "scythe" -> arc(center, fwd, right, up, 2.8, 210, 0.15, flip, col, acc, size * 1.15f, 4);
            case "dagger" -> {
                Vector r2 = right;
                float s2 = size * 0.9f;
                arc(center, fwd, r2, up, 1.4, 70, 0.6, false, col, acc, s2, 2);
                Fx.later(2, () -> arc(center, fwd, r2, up, 1.4, 70, -0.6, true, col, acc, s2, 2));
            }
            case "spear" -> thrust(center, fwd, col, acc, size);
            case "hammer", "mace", "anchor" -> smash(p, center, fwd, up, col, acc, size * 1.2f);
            case "gauntlet" -> punch(center.clone().add(fwd.clone().multiply(1.4)), right, up, col, acc, size);
            case "staff", "wand" -> spiral(center.clone().add(right.clone().multiply(0.3)), fwd, right, up, col, acc, size);
            default -> { return false; }
        }
        drawn++;
        return true;
    }

    private static void dust(World w, Location at, Color col, float size) {
        w.spawnParticle(Particle.DUST, at, 1, 0, 0, 0, 0, new Particle.DustOptions(col, size), true);
    }

    /** Sweeping arc of {@code deg} degrees at {@code r}, tilted by {@code tilt}, drawn over {@code ticks} ticks. */
    private static void arc(Location c, Vector fwd, Vector right, Vector up, double r, double deg, double tilt, boolean flip,
                            Color col, Particle acc, float size, int ticks) {
        World w = c.getWorld();
        int pts = (int) Math.min(48, Math.max(14, deg / 5));
        Color hot = Color.fromRGB(Math.min(255, col.getRed() + 70), Math.min(255, col.getGreen() + 70), Math.min(255, col.getBlue() + 70));
        Fx.loop(0, 1, t -> {
            int from = pts * t / ticks, to = pts * (t + 1) / ticks;
            for (int i = from; i < to; i++) {
                double u = i / (double) (pts - 1);
                double a = Math.toRadians((flip ? 1 - u : u) * deg - deg / 2);
                double rr = r * (0.92 + 0.08 * Math.sin(Math.PI * u));
                Location at = c.clone().add(fwd.clone().multiply(Math.cos(a) * rr))
                        .add(right.clone().multiply(Math.sin(a) * rr)).add(up.clone().multiply(Math.sin(a) * tilt));
                dust(w, at, i == to - 1 ? hot : col, size);
                if (i % 3 == 0) dust(w, at.clone().subtract(fwd.clone().multiply(0.25)), col, size * 0.7f);
                if (acc != null && i % 8 == 4) w.spawnParticle(acc, at, 1, 0.03, 0.03, 0.03, 0.01);
            }
            return t + 1 < ticks;
        }, () -> {});
    }

    private static void thrust(Location c, Vector fwd, Color col, Particle acc, float size) {
        World w = c.getWorld();
        Fx.loop(0, 1, t -> {
            for (int i = 0; i < 9; i++) {
                double d = 0.8 + (t * 9 + i) * 0.17;
                Location at = c.clone().add(fwd.clone().multiply(d));
                dust(w, at, col, size * (float) (1.2 - d * 0.12));
            }
            if (t == 1) {
                Location tip = c.clone().add(fwd.clone().multiply(3.8));
                w.spawnParticle(Particle.CRIT, tip, 5, 0.05, 0.05, 0.05, 0.25);
                if (acc != null) w.spawnParticle(acc, tip, 2, 0.08, 0.08, 0.08, 0.02);
            }
            return t < 1;
        }, () -> {});
    }

    private static void smash(org.bukkit.entity.LivingEntity p, Location c, Vector fwd, Vector up, Color col, Particle acc, float size) {
        World w = c.getWorld();
        Vector flat = fwd.clone().setY(0);
        if (flat.lengthSquared() < 1e-4) flat = new Vector(0, 0, 1);
        flat.normalize();
        Vector f = flat;
        Fx.loop(0, 1, t -> {
            for (int i = 0; i < 8; i++) {
                double u = (t * 8 + i) / 23.0;
                double a = Math.toRadians(100 - u * 150);           // over the head and down in front
                Location at = c.clone().add(f.clone().multiply(Math.cos(a) * 2.1)).add(0, Math.sin(a) * 2.1, 0);
                dust(w, at, col, size);
            }
            if (t == 2) {
                Location hit = c.clone().add(f.clone().multiply(2.0));
                Block ground = null;
                for (int dy = 0; dy < 4 && ground == null; dy++) {
                    Block b = hit.clone().subtract(0, dy, 0).getBlock();
                    if (b.getType().isSolid()) ground = b;
                }
                if (ground != null) {
                    Location g = ground.getLocation().add(0.5, 1.05, 0.5);
                    w.spawnParticle(Particle.BLOCK, g, 14, 0.5, 0.05, 0.5, 0.1, ground.getBlockData());
                    for (int k = 0; k < 12; k++) {
                        double a = Math.PI * 2 * k / 12;
                        dust(w, g.clone().add(Math.cos(a) * 0.9, 0, Math.sin(a) * 0.9), col, size);
                    }
                    w.playSound(g, Sound.BLOCK_BASALT_BREAK, 0.45f, 0.7f);
                }
                if (acc != null) w.spawnParticle(acc, hit, 3, 0.2, 0.1, 0.2, 0.02);
            }
            return t < 2;
        }, () -> {});
    }

    private static void punch(Location at, Vector right, Vector up, Color col, Particle acc, float size) {
        World w = at.getWorld();
        for (int k = 0; k < 10; k++) {
            double a = Math.PI * 2 * k / 10;
            dust(w, at.clone().add(right.clone().multiply(Math.cos(a) * 0.45)).add(up.clone().multiply(Math.sin(a) * 0.45)), col, size);
        }
        w.spawnParticle(Particle.CRIT, at, 6, 0.1, 0.1, 0.1, 0.2);
        if (acc != null) w.spawnParticle(acc, at, 2, 0.1, 0.1, 0.1, 0.02);
    }

    private static void spiral(Location c, Vector fwd, Vector right, Vector up, Color col, Particle acc, float size) {
        World w = c.getWorld();
        Fx.loop(0, 1, t -> {
            for (int i = 0; i < 8; i++) {
                double u = (t * 8 + i) / 16.0;
                double a = u * Math.PI * 4;
                Location at = c.clone().add(fwd.clone().multiply(0.7 + u * 2.2))
                        .add(right.clone().multiply(Math.cos(a) * 0.22)).add(up.clone().multiply(Math.sin(a) * 0.22));
                dust(w, at, col, size * 0.9f);
            }
            if (t == 1 && acc != null) w.spawnParticle(acc, c.clone().add(fwd.clone().multiply(2.9)), 2, 0.05, 0.05, 0.05, 0.01);
            return t < 1;
        }, () -> {});
    }
}
