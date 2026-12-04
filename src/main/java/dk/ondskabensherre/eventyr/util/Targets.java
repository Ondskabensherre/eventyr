package dk.ondskabensherre.eventyr.util;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Who an ability may hit. Abilities hit hostile mobs, bosses and non-teammate players (only where PvP is on).
 * They never hit the caster, teammates, pets owned by the caster or a teammate, villagers, armor stands,
 * mannequins (corpses) or display entities.
 */
public final class Targets {
    private Targets() {}

    /** Scoreboard team of a player on the main scoreboard, or null. */
    public static Team team(Player p) {
        return p.getServer().getScoreboardManager().getMainScoreboard().getEntryTeam(p.getName());
    }

    private static final java.util.List<java.util.function.BiPredicate<Player, Player>> ALLIES = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Extra temporary alliances (e.g. players fighting in the same Colosseum run). Remove it again in disable(). */
    public static void addAllies(java.util.function.BiPredicate<Player, Player> rule) { ALLIES.add(rule); }
    public static void removeAllies(java.util.function.BiPredicate<Player, Player> rule) { ALLIES.remove(rule); }

    /** Same scoreboard team (Holdene), or allied right now through a registered rule. */
    public static boolean teammates(Player a, Player b) {
        if (a.equals(b)) return true;
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.ffa(a,b)) return false;
        Team t = team(a);
        if (t != null && t.equals(team(b))) return true;
        for (var rule : ALLIES) if (rule.test(a, b)) return true;
        return false;
    }

    /** True if {@code e} is an entity the caster's abilities may damage. */
    public static boolean canHit(LivingEntity caster, Entity e) {
        if (e == null) return false;
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(caster) || dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e)) {
            if (!dk.ondskabensherre.eventyr.testing.PracticeRules.inside(caster) || !dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e)) return false;
            if (caster instanceof Player a && e instanceof Player b && !dk.ondskabensherre.eventyr.testing.PracticeRules.ffa(a,b)) return false;
            int from=dk.ondskabensherre.eventyr.testing.PracticeRules.pit(caster.getLocation()), to=dk.ondskabensherre.eventyr.testing.PracticeRules.pit(e.getLocation());
            if (from!=to && (from>=0 || to>=0)) return false;
        }
        if (dk.ondskabensherre.eventyr.mythic.MythicModule.duelSpectator(caster)) return false;
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(caster)) {
            Player p = dk.ondskabensherre.eventyr.mythic.ShadowArmy.owner(caster);
            return p != null && canHit(p, e);
        }
        if (caster instanceof Player p && dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(e)) {
            Player own = dk.ondskabensherre.eventyr.mythic.ShadowArmy.owner(e);
            if (own != null && (own.equals(p) || teammates(p, own) && !DuelOverrides.allowed(p, own) || !p.getWorld().getPVP())) return false;
        }
        if (!(e instanceof LivingEntity le) || e.equals(caster) || le.isDead() || !le.isValid()) return false;
        if (e instanceof ArmorStand || (e instanceof Mannequin && !dk.ondskabensherre.eventyr.dummy.DummyModule.isDummy(e) && !e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.Keys.key("practice_dummy_tier")))
                || e instanceof AbstractVillager || e instanceof Display) return false;
        if (le.isInvulnerable()) return false;
        if (caster instanceof Player cp) {
            Boolean duel = dk.ondskabensherre.eventyr.mythic.MythicModule.duelArmyTarget(cp, e);
            if (duel != null) return duel && (!(e instanceof Player tp)
                    || tp.getGameMode() == GameMode.SURVIVAL || tp.getGameMode() == GameMode.ADVENTURE);
            if (e instanceof Player tp) {
                if (tp.getGameMode() == GameMode.CREATIVE || tp.getGameMode() == GameMode.SPECTATOR) return false;
                if (!tp.getWorld().getPVP()) return false;
                if (teammates(cp, tp)) return DuelOverrides.allowed(cp, tp) || TeamFreeze.on(cp);   // /teamfreeze: teammates count as targets
            }
            if (e instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null) {
                UUID owner = t.getOwnerUniqueId();
                if (owner.equals(cp.getUniqueId())) return false;
                Player op = cp.getServer().getPlayer(owner);
                if (op != null && teammates(cp, op)) return false;
            }
        } else if (e instanceof Player tp && (tp.getGameMode() == GameMode.CREATIVE || tp.getGameMode() == GameMode.SPECTATOR)) {
            return false;
        }
        return true;
    }

    /** Valid targets within {@code radius} of {@code center}, nearest first. */
    public static List<LivingEntity> near(LivingEntity caster, Location center, double radius) {
        Location probe = new Location(center.getWorld(), 0, 0, 0);
        Collection<Entity> found = center.getWorld().getNearbyEntities(center, radius, radius, radius,
                e -> canHit(caster, e) && e.getLocation(probe).distanceSquared(center) <= radius * radius);
        List<LivingEntity> out = new ArrayList<>(found.size());
        for (Entity e : found) out.add((LivingEntity) e);
        out.sort(Comparator.comparingDouble(e -> e.getLocation(probe).distanceSquared(center)));
        return out;
    }

    /** Valid targets inside a cone in front of the caster. */
    public static List<LivingEntity> cone(LivingEntity caster, double range, double degrees) {
        Location eye = caster.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        double cos = Math.cos(Math.toRadians(degrees / 2));
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : near(caster, eye, range)) {
            Vector to = e.getLocation().add(0, e.getHeight() / 2, 0).toVector().subtract(eye.toVector());
            if (to.lengthSquared() < 1e-6 || to.normalize().dot(dir) >= cos) out.add(e);
        }
        return out;
    }

    /** Valid targets along a line from the caster's eyes, within {@code width} blocks of it. */
    public static List<LivingEntity> line(LivingEntity caster, double range, double width) {
        Location eye = caster.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : near(caster, eye.clone().add(dir.clone().multiply(range / 2)), range / 2 + width + 1)) {
            Vector to = e.getLocation().add(0, e.getHeight() / 2, 0).toVector().subtract(eye.toVector());
            double along = to.dot(dir);
            if (along < 0 || along > range) continue;
            double off = to.clone().subtract(dir.clone().multiply(along)).length();
            if (off <= width + e.getWidth() / 2) out.add(e);
        }
        Location probe = new Location(eye.getWorld(), 0, 0, 0);
        out.sort(Comparator.comparingDouble(e -> e.getLocation(probe).distanceSquared(eye)));
        return out;
    }

    /** The valid entity the caster is looking at within {@code range}, or null. */
    public static LivingEntity looking(LivingEntity caster, double range) {
        RayTraceResult r = caster.getWorld().rayTrace(caster.getEyeLocation(), caster.getEyeLocation().getDirection(), range,
                org.bukkit.FluidCollisionMode.NEVER, true, 0.6, e -> canHit(caster, e));
        return r != null && r.getHitEntity() instanceof LivingEntity le ? le : null;
    }

    /** The block position the caster is looking at (or the point at max range). */
    public static Location aim(LivingEntity caster, double range) {
        Location eye = caster.getEyeLocation();
        RayTraceResult r = caster.getWorld().rayTraceBlocks(eye, eye.getDirection(), range, org.bukkit.FluidCollisionMode.NEVER, true);
        if (r != null) return r.getHitPosition().toLocation(caster.getWorld());
        return eye.clone().add(eye.getDirection().multiply(range));
    }
}
