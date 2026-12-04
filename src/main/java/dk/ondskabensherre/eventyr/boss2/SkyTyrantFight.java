package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.WeatherType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Vyrmgale, the Sky Tyrant: a hidden phantom (no AI, flown by this director) under the sky_tyrant rig. It circles the
 * islands, hovers low while it winds up an attack (so melee can reach it), and after a dive bomb it is stuck on the
 * ground for a moment. Wind walls push players off the islands, but nobody falls to death: below the island they get
 * slow falling and an updraft carries them back. The last phase brings a storm (personal weather) and lightning.
 */
final class SkyTyrantFight extends Fight {

    private enum Mode { CIRCLE, HOVER, SCRIPTED }

    private static final Color WIND = Color.fromRGB(0xDCE6F0);
    private Mode mode = Mode.CIRCLE;
    private double angle;
    private long hoverSince;
    private final Map<UUID, Long> falling = new HashMap<>();
    private final Set<UUID> aboard = new HashSet<>();
    private final Set<UUID> stormed = new HashSet<>();

    SkyTyrantFight(Boss2Module mod, LivingEntity boss, double[] thresholds) {
        super(mod, "sky_tyrant", boss, thresholds, TextColor.color(0xDCE6F0));
    }

    @Override
    String line(String key) {
        return switch (key) {
            case "intro" -> "(A scream splits the sky. Something huge wants its egg back.)";
            case "phase_2" -> "(Vyrmgale spreads its wings wide. The wind answers it.)";
            case "phase_3" -> "(The sky turns black. The tyrant has called the storm.)";
            case "death" -> "(The tyrant falls silent. The wind finally rests.)";
            default -> null;
        };
    }

    @Override
    void onStart() {
        boss.setAI(false);
        boss.setGravity(false);
        angle = Fx.rnd().nextDouble() * Math.PI * 2;
    }

    private double groundY() {
        return home.getY() - 1;
    }

    // ------------------------------------------------------------------ flight

    @Override
    void onTick() {
        Rig r = rig();
        String clip = r == null ? null : r.current();
        boolean winding = clip != null && clip.startsWith("windup_");
        if (mode == Mode.CIRCLE && winding) {
            mode = Mode.HOVER;
            hoverSince = age;
        } else if (mode == Mode.HOVER && !winding && age - hoverSince > 45) {
            mode = Mode.CIRCLE;
        }
        LivingEntity t = target();
        Location cur = boss.getLocation();
        if (mode == Mode.CIRCLE) {
            double radius = 11;
            angle += 0.32 / radius;
            Location want = home.clone().add(Math.cos(angle) * radius, 7 + Math.sin(age / 40.0), Math.sin(angle) * radius);
            Vector travel = new Vector(-Math.sin(angle), 0, Math.cos(angle));
            glide(want, 0.5, Fx.yaw(travel), 0);
        } else if (mode == Mode.HOVER) {
            Location want = cur.clone();
            want.setY(Math.max(groundY() + 2.8, Fx.ground(cur.clone()).getY() + 2.8));
            float yaw = t != null ? Fx.yaw(Fx.flat(cur, t.getLocation())) : cur.getYaw();
            glide(want, 0.25, yaw, 0);
        }
        if (age % 6 == 0 && mode != Mode.SCRIPTED) Fx.p(cur.clone().add(0, -0.5, 0), Particle.CLOUD, 2, 1.2, 0.02);
        if (age % 30 == 0) Fx.sound(cur, Sound.ENTITY_ENDER_DRAGON_FLAP, 1.2f, 1.3f);
        cushion();
        if (phase >= 2) storm();
    }

    private void glide(Location want, double max, float yaw, float pitch) {
        Location cur = boss.getLocation();
        Vector step = want.toVector().subtract(cur.toVector());
        if (step.length() > max) step.normalize().multiply(max);
        Location next = cur.clone().add(step);
        float y0 = cur.getYaw();
        float dy = ((yaw - y0) % 360 + 540) % 360 - 180;
        next.setYaw(y0 + Math.max(-12, Math.min(12, dy)));
        next.setPitch(pitch);
        boss.teleport(next);
    }

    /** Players thrown off the island float down and an updraft brings them back. */
    private void cushion() {
        if (age % 5 != 0) return;
        for (Player p : home.getWorld().getNearbyPlayers(home, 64, 120, 64)) {
            if (p.isDead() || !(p.getGameMode() == org.bukkit.GameMode.SURVIVAL || p.getGameMode() == org.bukkit.GameMode.ADVENTURE)) continue;
            UUID id = p.getUniqueId();
            double below = groundY() - p.getLocation().getY();
            // only those who stood on the island are caught, and only while they stay near it (others below never joined)
            double hx = p.getLocation().getX() - home.getX(), hz = p.getLocation().getZ() - home.getZ();
            if (below < 3 && hx * hx + hz * hz < 30 * 30) aboard.add(id);
            if (!aboard.contains(id) || hx * hx + hz * hz > 40 * 40) {
                falling.remove(id);
                continue;
            }
            if (below < 7) {
                if (below < 3) falling.remove(id);
                continue;
            }
            Long since = falling.get(id);
            if (since == null) {
                falling.put(id, age);
                Fx.effect(p, PotionEffectType.SLOW_FALLING, 120, 0);
                p.sendActionBar(Component.text("The wind catches you...", TextColor.color(0xDCE6F0)));
            } else if (age - since >= 50) {
                falling.remove(id);
                double a = Fx.rnd().nextDouble() * Math.PI * 2;
                Location to = Fx.ground(home.clone().add(Math.cos(a) * 3, 4, Math.sin(a) * 3));
                to.setYaw(p.getLocation().getYaw());
                Fx.p(p.getLocation().add(0, 1, 0), Particle.CLOUD, 30, 0.6, 0.1);
                p.teleport(to);
                Fx.p(to.clone().add(0, 1, 0), Particle.CLOUD, 40, 0.8, 0.15);
                Fx.sound(to, Sound.ENTITY_BREEZE_WIND_BURST, 1.6f, 0.8f);
                p.sendActionBar(Component.text("An updraft carries you back up!", TextColor.color(0xDCE6F0)));
                if (p.getHealth() > 6) Damage.deal(boss, p, 3);
            }
        }
    }

    private void storm() {
        if (age % 20 == 0) {
            for (Player p : fighters(80)) {
                if (stormed.add(p.getUniqueId())) p.setPlayerWeather(WeatherType.DOWNFALL);
            }
        }
        if (age % 90 == 0) {
            double a = Fx.rnd().nextDouble() * Math.PI * 2;
            Location l = home.clone().add(Math.cos(a) * 26, 0, Math.sin(a) * 26);
            l.getWorld().strikeLightningEffect(l);
        }
        if (age % 4 == 0) Fx.p(boss.getLocation(), Particle.ELECTRIC_SPARK, 3, 1.5, 0.05);
    }

    @Override
    void onPhase(int p) {
        if (p == 2) {
            Fx.sound(home, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 3f, 0.7f);
            storm();
        }
    }

    @Override
    void onEnd() {
        for (UUID id : stormed) {
            Player p = boss.getServer().getPlayer(id);
            if (p != null) p.resetPlayerWeather();
        }
        stormed.clear();
        for (UUID id : falling.keySet()) {   // mid-fall when the updraft stops: no lethal landing
            Player p = boss.getServer().getPlayer(id);
            if (p != null) dk.ondskabensherre.eventyr.util.Travel.guardFall(p);
        }
        falling.clear();
        aboard.clear();
    }

    // ------------------------------------------------------------------ attacks

    @Override
    boolean cast(String abilityId, AbilityContext ctx) {
        LivingEntity t = ctx.target() != null ? ctx.target() : target();
        switch (abilityId) {
            case "b2_dive_bomb" -> {
                if (t == null) return false;
                dive(t.getLocation(), ctx.num("damage", 16), ctx.num("radius", 5), ctx.num("lightning", 0) > 0);
            }
            case "b2_feather_barrage" -> {
                if (t == null) return false;
                Rig r = rig();
                List<Location> from = new ArrayList<>();
                if (r != null) {
                    from.add(r.bone("wing2_l"));
                    from.add(r.bone("wing2_r"));
                } else from.add(boss.getLocation().add(0, 1, 0));
                Vector dir = Fx.center(t).toVector().subtract(from.get(0).toVector()).normalize();
                Moves.featherFan(this, boss, from, dir, (int) ctx.num("count", 9), ctx.num("spread", 50), ctx.num("damage", 7));
            }
            case "b2_wind_wall" -> {
                int walls = (int) ctx.num("walls", 1);
                Vector dir = t != null ? Fx.flat(home, t.getLocation()) : new Vector(1, 0, 0);
                wall(dir, ctx.num("width", 18), ctx.num("push", 1.4));
                if (walls > 1) later(28, () -> wall(dir.clone().rotateAroundY(Math.PI / 2), ctx.num("width", 18), ctx.num("push", 1.4)));
            }
            case "b2_gust_roar" -> roar(ctx.num("range", 14), ctx.num("damage", 6), ctx.num("push", 1.8));
            case "b2_storm_call" -> storms((int) ctx.num("count", 6), ctx.num("damage", 12), ctx.num("radius", 2.5));
            default -> {
                return false;
            }
        }
        return true;
    }

    private void dive(Location target, double damage, double radius, boolean lightning) {
        Location land = Fx.ground(target.clone().add(0, 2, 0));
        Location start = boss.getLocation();
        int fall = 18, grounded = 30, climb = 20;
        mode = Mode.SCRIPTED;
        Fx.sound(start, Sound.ENTITY_PHANTOM_SWOOP, 3f, 0.5f);
        every(0, 1, i -> {
            if (i < fall) {
                if (i % 2 == 0) Fx.warn(land.clone().add(0, 0.15, 0), radius, Color.fromRGB(0xFFFFFF), fall - i, fall);
                double u = (i + 1) / (double) fall;
                Location p = start.clone().add(land.toVector().subtract(start.toVector()).multiply(u * u));
                Vector d = land.toVector().subtract(start.toVector());
                p.setYaw(Fx.yaw(d.clone().setY(0)));
                p.setPitch((float) Math.min(70, Math.toDegrees(Math.atan2(-d.getY(), Math.hypot(d.getX(), d.getZ())))));
                boss.teleport(p);
                Fx.p(p, Particle.CLOUD, 4, 0.8, 0.02);
                if (lightning && i % 6 == 3) p.getWorld().strikeLightningEffect(Fx.ground(p.clone()));
                return true;
            }
            if (i == fall) {
                Location l = land.clone();
                l.setYaw(boss.getLocation().getYaw());
                boss.teleport(l);
                Fx.p(land.clone().add(0, 0.5, 0), Particle.EXPLOSION, 3, radius * 0.3, 0);
                Fx.ring(land.clone().add(0, 0.3, 0), radius, Particle.CLOUD, 40);
                org.bukkit.block.Block under = land.clone().add(0, -0.5, 0).getBlock();
                Fx.p(land.clone().add(0, 0.2, 0), Particle.BLOCK, 60, radius * 0.4, 0.1,
                        under.getType().isSolid() ? under.getBlockData() : org.bukkit.Material.STONE.createBlockData());
                Fx.sound(land, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.6f);
                Fx.sound(land, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.5f, 1.4f);
                for (LivingEntity v : Arena.victims(boss, land, radius)) {
                    double dd = v.getLocation().distance(land);
                    hit(v, damage * (dd < radius * 0.5 ? 1 : 0.6));
                    Damage.knock(v, land, 1.1, 0.8);
                }
                if (lightning) {
                    land.getWorld().strikeLightningEffect(land);
                    for (LivingEntity v : Arena.victims(boss, land, radius + 2)) hit(v, 6);
                }
                return true;
            }
            if (i < fall + grounded) {
                if (i % 5 == 0) Fx.p(boss.getLocation().add(0, 1, 0), Particle.CRIT, 6, 1, 0.05);
                return true;
            }
            int c = i - fall - grounded;
            Location up = boss.getLocation().add(0, 0.35, 0);
            up.setPitch(-20);
            boss.teleport(up);
            return c < climb;
        }, () -> mode = Mode.CIRCLE);
    }

    private void wall(Vector dir, double width, double push) {
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        Location start = home.clone().subtract(dir.clone().multiply(15));
        start.setY(groundY() + 0.5);
        double gap = (Fx.rnd().nextDouble() - 0.5) * (width - 6);
        int warn = 18, run = 48;
        Set<UUID> pushed = new HashSet<>();
        Fx.sound(start, Sound.ENTITY_BREEZE_INHALE, 2.5f, 0.5f);
        every(0, 2, i -> {
            int t = i * 2;
            double travel = t < warn ? 0 : (t - warn) * 0.65;
            Location c = start.clone().add(dir.clone().multiply(travel));
            for (double s = -width / 2; s <= width / 2; s += 1.2) {
                if (Math.abs(s - gap) < 2.2) continue;
                Location col = c.clone().add(side.clone().multiply(s));
                if (t < warn) {
                    Fx.dust(col, WIND, 1.6f, 1, 0);
                    if (t % 6 == 0) Fx.dust(col.clone().add(dir.clone().multiply(1.2)).add(0, 0.6, 0), WIND, 1.2f, 1, 0);
                } else {
                    for (int y = 0; y < 4; y += 1) col.getWorld().spawnParticle(Particle.CLOUD, col.clone().add(0, y, 0), 1, 0.1, 0.2, 0.1, 0.01, null, true);
                }
            }
            if (t < warn) return true;
            if (t % 10 == 0) Fx.sound(c, Sound.ENTITY_BREEZE_WIND_BURST, 1.5f, 0.6f);
            for (Player p : fighters(48)) {
                if (pushed.contains(p.getUniqueId())) continue;
                Vector rel = p.getLocation().toVector().subtract(c.toVector());
                double along = rel.dot(dir), across = rel.dot(side);
                if (Math.abs(along) > 1.6 || Math.abs(across) > width / 2 || Math.abs(across - gap) < 2.2) continue;
                if (p.getLocation().getY() > c.getY() + 4.5) continue;
                pushed.add(p.getUniqueId());
                p.setVelocity(dir.clone().multiply(push).setY(0.35));
                Fx.p(p.getLocation().add(0, 1, 0), Particle.GUST, 1, 0.1, 0);
            }
            return t < warn + run;
        }, null);
    }

    private void roar(double range, double damage, double push) {
        Location c = boss.getLocation();
        Vector dir = boss.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        dir.normalize();
        Vector fdir = dir;
        int warn = 8;
        every(0, 1, i -> {
            if (i < warn) {
                if (i % 2 == 0) for (int s : new int[]{-1, 1}) {
                    Vector edge = fdir.clone().rotateAroundY(Math.toRadians(35 * s)).multiply(range);
                    Fx.line(c.clone().add(0, 0.3, 0), c.clone().add(edge).add(0, 0.3, 0), WIND, 1.4f, 0.9);
                }
                return true;
            }
            Fx.sound(c, Sound.ENTITY_ENDER_DRAGON_GROWL, 2.5f, 1.3f);
            Fx.sound(c, Sound.ENTITY_BREEZE_WIND_BURST, 2.5f, 0.5f);
            for (int k = 1; k <= 5; k++) Fx.p(c.clone().add(fdir.clone().multiply(range * k / 5)).add(0, 1, 0), Particle.GUST, 1, 0.5, 0);
            for (LivingEntity v : Arena.victims(boss, c, range)) {
                Vector to = Fx.flat(c, v.getLocation());
                if (to.dot(fdir) < Math.cos(Math.toRadians(35))) continue;
                hit(v, damage);
                v.setVelocity(to.multiply(push).setY(0.4));
                Fx.effect(v, PotionEffectType.SLOWNESS, 40, 1);
            }
            return false;
        }, null);
    }

    private void storms(int count, double damage, double radius) {
        List<Location> spots = new ArrayList<>();
        for (Player p : fighters(48)) spots.add(p.getLocation());
        while (spots.size() < count) {
            double a = Fx.rnd().nextDouble() * Math.PI * 2, r = 3 + Fx.rnd().nextDouble() * 10;
            spots.add(Fx.ground(home.clone().add(Math.cos(a) * r, 3, Math.sin(a) * r)));
        }
        int warn = 26;
        Fx.sound(home, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2f, 1.4f);
        for (int k = 0; k < Math.min(count, spots.size()); k++) {
            Location s = spots.get(k).clone();
            later(k * 3, () -> every(0, 2, i -> {
                int t = i * 2;
                if (t < warn) {
                    Fx.warn(s.clone().add(0, 0.15, 0), radius, Color.fromRGB(0xFFF07A), warn - t, warn);
                    if (t % 6 == 0) Fx.p(s.clone().add(0, 6, 0), Particle.ELECTRIC_SPARK, 6, 0.5, 0.05);
                    return true;
                }
                s.getWorld().strikeLightningEffect(s);
                for (LivingEntity v : Arena.victims(boss, s, radius)) {
                    hit(v, damage);
                    Fx.effect(v, PotionEffectType.SLOWNESS, 30, 1);
                }
                return false;
            }, null));
        }
    }
}
