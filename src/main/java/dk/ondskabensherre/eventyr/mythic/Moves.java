package dk.ondskabensherre.eventyr.mythic;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Boss;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Small helpers shared by the movesets: own cooldowns, arc hits, boss checks. */
final class Moves {
    private Moves() {}

    private static Set<String> bossIds = Set.of();
    private static String bossVersion = "";

    /** True if the move is off cooldown; otherwise shows the remaining time on the action bar. */
    static boolean ready(Player p, String key, String name) {
        AbilityModule am = AbilityModule.get();
        if (am == null) return true;
        long left = am.cooldownLeft(p, "mythic:" + key);
        if (left <= 0) return true;
        p.sendActionBar(Component.text(name + " · " + String.format(Locale.ROOT, "%.1f", left / 20.0) + "s", TextColor.color(0xFF7A7A)));
        MythicModule.pauseHud(p, 20);
        return false;
    }

    static void cooldown(Player p, String key, int ticks) {
        AbilityModule am = AbilityModule.get();
        if (am != null) am.setCooldown(p, "mythic:" + key, Math.max(1, ticks));
    }

    static boolean isBoss(LivingEntity e) {
        if (e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY)
                || e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS)) return true;
        if (e instanceof Boss || e.getScoreboardTags().contains("eventyr_boss")) return true;
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return false;
        Content c = Eventyr.get().content();
        if (!c.version.equals(bossVersion)) {
            Set<String> ids = new HashSet<>();
            JsonElement raw = c.raw("bosses");
            if (raw != null && raw.isJsonArray()) {
                for (JsonElement b : raw.getAsJsonArray()) {
                    if (b.isJsonObject() && b.getAsJsonObject().has("id")) ids.add(b.getAsJsonObject().get("id").getAsString());
                }
            }
            bossIds = ids;
            bossVersion = c.version;
        }
        return bossIds.contains(id);
    }

    /** Valid targets in a frontal arc, plus the directly struck entity. */
    static List<LivingEntity> arc(Player p, double range, double degrees, LivingEntity direct) {
        List<LivingEntity> out = new ArrayList<>(Targets.cone(p, range, degrees));
        if (direct != null && !out.contains(direct) && Targets.canHit(p, direct)) out.add(0, direct);
        return out;
    }

    /** Deals {@code amount} to every victim except {@code direct} (which already takes the vanilla hit). */
    static void hitOthers(Player p, List<LivingEntity> victims, LivingEntity direct, double amount) {
        for (LivingEntity v : victims) if (v != direct) Damage.deal(p, v, amount);
    }

    static double weapon(ItemDef def, double fallback) {
        return def == null ? fallback : def.stat("damage", fallback);
    }

    /** Result of an instant shot: the struck entity (or null) and where the shot ended. */
    record Shot(LivingEntity entity, Location end) {}

    /** An instant shot along the look direction, stopped by the first valid target or block. */
    static Shot hitscan(Player p, double range, double width) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        RayTraceResult r = p.getWorld().rayTrace(eye, dir, range, FluidCollisionMode.NEVER, true, width, e -> Targets.canHit(p, e));
        if (r == null) return new Shot(null, eye.clone().add(dir.multiply(range)));
        Location end = r.getHitPosition().toLocation(p.getWorld());
        return new Shot(r.getHitEntity() instanceof LivingEntity le ? le : null, end);
    }

    /**
     * A blade arc drawn over 3 ticks. A connect is dense, bright and carries {@code accent}; a whiff is a thin pale
     * swoosh with a soft puff at its end, so the two never look alike.
     */
    static void slash(Player p, double radius, double from, double to, double tilt, boolean connect, int rgb, Particle accent) {
        int points = connect ? 18 : 11;
        int[] n = {0};
        MFx.arc(p, radius, from, to, tilt, points, 3, l -> {
            if (connect) {
                MFx.dust(l.clone().add(0, -0.035, 0), 0x19131F, 1.05f, 1, 0);
                MFx.dust(l, rgb, 0.65f, 1, 0);
                if (accent != null && n[0] % 2 == 0) MFx.fx(accent, l, 1, 0.02, 0.01);
            } else {
                MFx.dust(l, rgb, 0.4f, 1, 0);
                if (n[0] == points - 1) MFx.fx(Particle.SMALL_GUST, l, 1, 0, 0);
            }
            n[0]++;
        });
    }

    /** Swing sounds: a heavy crunch for a connect, a thin whistle for a whiff. */
    static void swingSound(Player p, boolean connect, float pitch) {
        Location l = p.getLocation();
        if (connect) {
            MFx.sound(l, Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.9f, pitch);
            MFx.sound(l, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, pitch + 0.2f);
        } else {
            MFx.sound(l, Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.7f, pitch + 0.3f);
            MFx.sound(l, Sound.ENTITY_PHANTOM_FLAP, 0.25f, 1.8f);
        }
    }

    /** Pushes a non-boss target; bosses only flinch. */
    static void push(LivingEntity t, Vector v) {
        t.setVelocity(t.getVelocity().add(isBoss(t) ? v.clone().multiply(0.15) : v));
    }

    static boolean night(World w) {
        long t = w.getTime() % 24000;
        return w.getEnvironment() == World.Environment.NORMAL && t >= 13000 && t <= 23000;
    }

    /** The player and their online teammates within {@code radius}. */
    static List<Player> allies(Player p, double radius) {
        List<Player> out = new ArrayList<>();
        for (Player o : p.getWorld().getPlayers()) {
            if (o.getLocation().distanceSquared(p.getLocation()) <= radius * radius && Targets.teammates(p, o)) out.add(o);
        }
        return out;
    }
}
