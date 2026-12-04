package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The caught fish leaps out of the water in an arc and is held above the angler's head for about two seconds,
 * slowly turning, then vanishes with a splash. One ItemDisplay per catch, removed on finish or disable.
 */
final class CatchShow {
    private static final int ARC = 12, HOLD = 44;
    private final Set<ItemDisplay> live = new HashSet<>();
    private final Set<org.bukkit.entity.ArmorStand> breaches = new HashSet<>();

    void breach(Player player, Location hook) {
        var module = dk.ondskabensherre.eventyr.rig.RigModule.get();
        if (module == null) return;
        var base = hook.getWorld().spawn(hook.clone().add(0, -1.5, 0), org.bukkit.entity.ArmorStand.class, e -> {
            e.setVisible(false); e.setMarker(true); e.setGravity(false);
            e.setInvulnerable(true); e.setPersistent(false); e.setSilent(true);
            e.addScoreboardTag("eventyr_shark_breach");
        });
        var rig = module.spawn("great_white", base, .7f);
        if (rig == null) { base.remove(); return; }
        breaches.add(base);
        rig.play("swim");
        new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.fishing.CatchShow") {
            int tick;
            public void runTimed() {
                if (!base.isValid() || !player.isOnline() || !player.getWorld().equals(hook.getWorld()) || tick >= 32) {
                    rig.remove(); base.remove(); breaches.remove(base); cancel(); return;
                }
                double u = tick++ / 31.0;
                Location at = hook.clone().add(Math.sin(u * Math.PI) * 1.2, -1.5 + Math.sin(u * Math.PI) * 4, 0);
                at.setYaw(player.getLocation().getYaw() + 90);
                at.setPitch((float) (-55 + u * 110));
                base.teleport(at);
                if (tick == 28) {
                    hook.getWorld().spawnParticle(Particle.SPLASH, hook, 35, 1.1, .2, 1.1, .1);
                    hook.getWorld().playSound(hook, Sound.ENTITY_GENERIC_SPLASH, 1.2f, .6f);
                }
            }
        }.runTaskTimer(Eventyr.get(), 1, 1);
    }

    void pop(Player p, Location from, ItemStack item, float scale) {
        Location start = from.clone();
        start.setYaw(p.getLocation().getYaw() + 90);
        start.setPitch(0);
        ItemDisplay d = start.getWorld().spawn(start, ItemDisplay.class, e -> {
            e.setItemStack(item);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setTeleportDuration(1);
            e.setInterpolationDuration(2);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setPersistent(false);
            e.setTransformation(transform(scale, 0));
        });
        live.add(d);
        start.getWorld().spawnParticle(Particle.SPLASH, start, 30, 0.3, 0.1, 0.3, 0.2);
        start.getWorld().spawnParticle(Particle.BUBBLE_POP, start, 8, 0.2, 0.1, 0.2, 0.05);
        start.getWorld().playSound(start, Sound.ENTITY_GENERIC_SPLASH, 0.8f, 1.3f);
        new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.fishing.CatchShow") {
            int t;

            @Override
            public void runTimed() {
                if (!d.isValid() || !p.isOnline() || !p.getWorld().equals(d.getWorld())) {
                    finish();
                    return;
                }
                Location head = p.getLocation().add(0, 2.55, 0);
                if (t <= ARC) {
                    double f = t / (double) ARC;
                    Location at = start.clone().add(head.clone().subtract(start).toVector().multiply(f));
                    at.add(0, Math.sin(Math.PI * f) * 2.2, 0);
                    at.setYaw(start.getYaw());
                    d.teleport(at);
                    if (t % 3 == 0) at.getWorld().spawnParticle(Particle.FALLING_WATER, at, 3, 0.15, 0.1, 0.15, 0);
                } else {
                    Location at = head.clone().add(0, Math.sin(t / 6.0) * 0.06, 0);
                    at.setYaw(p.getLocation().getYaw() + 90);
                    d.teleport(at);
                    if (t % 2 == 0) {
                        d.setInterpolationDelay(0);
                        d.setTransformation(transform(scale, (float) Math.toRadians((t - ARC) * 4)));
                    }
                }
                if (++t > ARC + HOLD) finish();
            }

            private void finish() {
                cancel();
                if (d.isValid()) {
                    d.getWorld().spawnParticle(Particle.CLOUD, d.getLocation(), 4, 0.15, 0.15, 0.15, 0.01);
                    d.remove();
                }
                live.remove(d);
            }
        }.runTaskTimer(Eventyr.get(), 1, 1);
    }

    private static Transformation transform(float scale, float spin) {
        return new Transformation(new Vector3f(), new AxisAngle4f(spin, 0, 1, 0), new Vector3f(scale, scale, scale), new AxisAngle4f());
    }

    // ------------------------------------------------------------------ TASK69: giant encounters

    /** A giant circling the hook while it is being fought: an invisible marker carrying the species' rig. */
    private static final class Giant {
        org.bukkit.entity.ArmorStand base;
        dk.ondskabensherre.eventyr.rig.Rig rig;
        BukkitRunnable task;
        Location hook;
        double angle;
        int surge, tick;
    }

    private final Map<UUID, Giant> giants = new HashMap<>();

    /** The fishing session ended by death, quit or travel: no lingering giant or new exit timer. */
    void giantCancel(Player p) {
        Giant g = giants.remove(p.getUniqueId());
        if (g == null) return;
        if (g.task != null) g.task.cancel();
        if (g.rig != null) g.rig.remove();
        if (g.base != null) g.base.remove();
    }

    /** The rig surfaces a few blocks from the hook and circles it, rolling near the surface, until the fight ends. */
    void giantStart(Player p, Location hook, FishingData.Species sp) {
        giantEnd(p, false);
        var module = dk.ondskabensherre.eventyr.rig.RigModule.get();
        if (module == null || sp.rig == null || !module.has(sp.rig)) return;
        Giant g = new Giant();
        g.hook = hook.clone();
        g.angle = Math.toRadians(p.getLocation().getYaw());
        g.base = hook.getWorld().spawn(at(g, 0), org.bukkit.entity.ArmorStand.class, e -> {
            e.setVisible(false); e.setMarker(true); e.setGravity(false);
            e.setInvulnerable(true); e.setPersistent(false); e.setSilent(true);
            e.addScoreboardTag("eventyr_fish_giant");
        });
        g.rig = module.spawn(sp.rig, g.base, (float) sp.rig_scale);
        if (g.rig == null) { g.base.remove(); return; }
        g.rig.play(g.rig.find("swim", "idle", "walk"));
        giants.put(p.getUniqueId(), g);
        hook.getWorld().spawnParticle(Particle.SPLASH, hook, 60, 2.5, .3, 2.5, .2);
        g.task = new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.fishing.CatchShow") {
            public void runTimed() {
                if (!g.base.isValid() || !p.isOnline() || !p.getWorld().equals(g.hook.getWorld()) || g.tick > 20 * 180) {
                    giantEnd(p, false);
                    return;
                }
                g.tick++;
                g.angle += g.surge > 0 ? 0.045 : 0.018;
                if (g.surge > 0) g.surge--;
                Location l = at(g, g.surge > 0 ? Math.sin(Math.PI * g.surge / 30.0) * 2.2 : Math.sin(g.tick / 18.0) * 0.35);
                g.base.teleport(l);
                if (g.tick % 6 == 0) g.hook.getWorld().spawnParticle(Particle.BUBBLE_POP, l.clone().add(0, 1.6, 0), 6, 1.2, .2, 1.2, .02);
                if (g.surge == 1) g.rig.play(g.rig.find("swim", "idle", "walk"));
            }
        };
        g.task.runTaskTimer(Eventyr.get(), 1, 1);
    }

    private static Location at(Giant g, double lift) {
        double r = 5.5;
        Location l = g.hook.clone().add(Math.cos(g.angle) * r, -2.2 + lift, Math.sin(g.angle) * r);
        l.setYaw((float) Math.toDegrees(g.angle) + 180);   // tangent of the circle
        l.setPitch(0);
        return l;
    }

    /** A checkpoint in the fight: the giant rolls up to the surface with its signature move and a wall of spray. */
    void giantSurge(Player p) {
        Giant g = giants.get(p.getUniqueId());
        if (g == null || !g.base.isValid()) return;
        g.surge = 30;
        g.rig.playOnce(g.rig.find("spout", "tailslap", "ink", "roar", "ram", "bite", "attack"));
        Location l = g.base.getLocation().add(0, 2.2, 0);
        l.getWorld().spawnParticle(Particle.SPLASH, l, 80, 2, .4, 2, .3);
        l.getWorld().spawnParticle(Particle.CLOUD, l, 12, 1.5, .5, 1.5, .02);
        l.getWorld().playSound(l, Sound.ENTITY_GENERIC_SPLASH, 1.6f, .5f);
        l.getWorld().playSound(l, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 1f, .6f);
    }

    /**
     * Ends the encounter. Landed: the giant breaches in a high arc over the hook and crashes back. Lost: it dives away.
     * Returns true if there was a giant to end.
     */
    boolean giantEnd(Player p, boolean landed) {
        Giant g = giants.remove(p.getUniqueId());
        if (g == null) return false;
        if (g.task != null) g.task.cancel();
        if (!g.base.isValid() || g.rig == null) { g.base.remove(); return true; }
        breaches.add(g.base);
        Location from = g.base.getLocation();
        if (landed) g.rig.playOnce(g.rig.find("tailslap", "spout", "phase_change", "roar", "attack", "bite"));
        else g.rig.play(g.rig.find("swim", "submerge", "idle"));
        new dk.ondskabensherre.eventyr.util.TimedRunnable("dk.ondskabensherre.eventyr.fishing.CatchShow") {
            int t;
            public void runTimed() {
                int len = landed ? 40 : 30;
                if (!g.base.isValid() || t >= len) {
                    if (g.rig != null) g.rig.remove();
                    g.base.remove();
                    breaches.remove(g.base);
                    cancel();
                    return;
                }
                double u = t++ / (double) (len - 1);
                Location l;
                if (landed) {
                    l = from.clone().add(g.hook.clone().subtract(from).toVector().multiply(u));
                    l.add(0, Math.sin(u * Math.PI) * 7, 0);
                    l.setYaw(from.getYaw());
                    l.setPitch((float) (-50 + u * 100));
                    if (t == len - 4) {
                        l.getWorld().spawnParticle(Particle.SPLASH, g.hook, 160, 3, .4, 3, .4);
                        l.getWorld().spawnParticle(Particle.CLOUD, g.hook, 30, 2.5, .6, 2.5, .05);
                        l.getWorld().playSound(g.hook, Sound.ENTITY_GENERIC_SPLASH, 2f, .4f);
                        l.getWorld().playSound(g.hook, Sound.ENTITY_GENERIC_EXPLODE, .6f, .5f);
                    }
                } else {
                    l = from.clone().add(0, -6 * u, 0);
                    l.setYaw(from.getYaw());
                    l.setPitch((float) (35 * u));
                }
                g.base.teleport(l);
            }
        }.runTaskTimer(Eventyr.get(), 1, 1);
        return true;
    }

    void clear() {
        for (Giant g : giants.values()) {
            if (g.task != null) g.task.cancel();
            if (g.rig != null) g.rig.remove();
            if (g.base != null) g.base.remove();
        }
        giants.clear();
        for (var base : breaches) {
            var module = dk.ondskabensherre.eventyr.rig.RigModule.get();
            if (module != null && module.of(base) != null) module.of(base).remove();
            base.remove();
        }
        breaches.clear();
        for (ItemDisplay d : live) if (d.isValid()) d.remove();
        live.clear();
    }
}
