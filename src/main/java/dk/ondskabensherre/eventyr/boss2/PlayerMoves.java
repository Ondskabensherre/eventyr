package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * The boss weapons' versions of the boss attacks (Junkthrone Maul, Saltgrave Cutlass, Dead Man's Flintlock, Inkwake
 * Harpoon, Krakenhide Chestplate, Inkshroud Charm, Tyrant's Plume, Hourhand Greatblade, Brassheart Chestplate). They
 * aim where the player looks and hit by the usual target rules; shorter warnings than the bosses get.
 */
final class PlayerMoves {
    private PlayerMoves() {}

    static boolean cast(Arena a, String id, AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        switch (id) {
            case "b2_bomb_toss" -> {
                Location aim = Fx.ground(Targets.aim(p, 22).add(0, 1, 0));
                int n = (int) ctx.num("count", 3);
                for (int k = 0; k < n; k++) {
                    Location to = Fx.ground(aim.clone().add((Fx.rnd().nextDouble() - 0.5) * 4, 1, (Fx.rnd().nextDouble() - 0.5) * 4));
                    a.later(k * 3, () -> Moves.bomb(a, p, p.getEyeLocation(), to, 14, ctx.num("damage", 9), ctx.num("radius", 3),
                            Color.fromRGB(0xFF7A2A), null));
                }
            }
            case "b2_coin_rain" -> Moves.coinRain(a, p, Fx.ground(Targets.aim(p, 22).add(0, 1, 0)), (int) ctx.num("coins", 10),
                    ctx.num("damage", 8), ctx.num("radius", 2.6), false);
            case "b2_cutlass_flurry" -> Moves.flurry(a, p, null, ctx.num("damage", 8), ctx.num("range", 4.5));
            case "b2_cannonade" -> {
                Location aim = Fx.ground(Targets.aim(p, 32).add(0, 1, 0));
                Vector back = look.clone().setY(0).normalize().multiply(-3);
                int n = (int) ctx.num("count", 3);
                for (int k = 0; k < n; k++) {
                    Location from = p.getLocation().add(back).add((k - 1) * 2, 6, 0);
                    Location to = Fx.ground(aim.clone().add((Fx.rnd().nextDouble() - 0.5) * 5, 1, (Fx.rnd().nextDouble() - 0.5) * 5));
                    a.later(k * 4, () -> Moves.cannonball(a, p, from, to, 20, ctx.num("damage", 10), ctx.num("radius", 2.8)));
                }
            }
            case "b2_tentacle_slam" -> Moves.slam(a, p, Fx.ground(Targets.aim(p, 20).add(0, 1, 0)), 14, ctx.num("damage", 16),
                    ctx.num("radius", 3), 9);
            case "b2_ink_cloud" -> Moves.ink(a, p, p.getLocation(), ctx.num("radius", 6), (int) ctx.num("duration", 80));
            case "b2_feather_barrage" -> Moves.featherFan(a, p, List.of(eye.clone().add(look.clone().multiply(0.8))), look,
                    (int) ctx.num("count", 7), ctx.num("spread", 40), ctx.num("damage", 7));
            case "b2_frozen_seconds" -> Moves.frozenSeconds(a, p, Fx.ground(Targets.aim(p, 20).add(0, 1, 0)), ctx.num("radius", 4),
                    20, (int) ctx.num("freeze", 40), ctx.num("damage", 16));
            case "b2_gear_saw" -> Moves.gearSaws(a, p, List.of(p.getLocation().add(0, 1.2, 0)), look, (int) ctx.num("count", 3), 30,
                    ctx.num("damage", 14), ctx.num("range", 20), 6);
            case "b2_steam_vents" -> Moves.steamVent(a, p, p.getLocation(), 0, ctx.num("damage", 8), ctx.num("radius", 3));
            case "talonfall_dive" -> talonfall(a, p, ctx.num("height", 1.4), ctx.num("damage", 16), ctx.num("radius", 4.5));
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Galebreaker Talons: leap high, no fall damage while airborne, crash down with a shockwave where you land. */
    private static void talonfall(Arena a, Player p, double height, double damage, double radius) {
        Vector fwd = p.getLocation().getDirection().setY(0);
        if (fwd.lengthSquared() > 1e-4) fwd.normalize().multiply(0.6);
        p.setVelocity(fwd.setY(height));
        Fx.p(p.getLocation().add(0, 0.3, 0), Particle.GUST, 1, 0.1, 0);
        Fx.sound(p.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 1.4f, 1.2f);
        a.every(2, 1, i -> {
            if (!p.isValid() || p.isDead()) return false;
            p.setFallDistance(0);
            Location land = Fx.ground(p.getLocation());
            if (i % 3 == 0) Fx.ring(land.clone().add(0, 0.15, 0), radius, Color.WHITE, 1.2f);
            if (i > 6 && p.getVelocity().getY() < 0) p.setVelocity(p.getVelocity().setY(Math.max(-1.6, p.getVelocity().getY() - 0.12)));
            if (!(p.isOnGround() && i > 3) && i < 60) return true;
            Location at = p.getLocation();
            Fx.p(at.clone().add(0, 0.4, 0), Particle.EXPLOSION, 2, radius * 0.3, 0);
            Fx.ring(at.clone().add(0, 0.3, 0), radius, Particle.CLOUD, 32);
            Fx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.8f);
            for (LivingEntity v : Arena.victims(p, at, radius)) {
                double d = v.getLocation().distance(at);
                Damage.deal(p, v, damage * (d < radius * 0.5 ? 1 : 0.6));
                Damage.knock(v, at, 0.9, 0.6);
            }
            return false;
        }, null);
    }
}
