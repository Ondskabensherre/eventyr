package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.mob.MobModule;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Regional enemy specials with fixed ground warnings, a single hit and a full recovery. */
public final class FieldArts {
    private FieldArts() {}

    public static boolean lance(AbilityContext ctx) { return strike(ctx, true); }
    public static boolean sweep(AbilityContext ctx) { return strike(ctx, false); }

    static boolean contains(boolean line, double along, double sideways, double reach, double width, double victimWidth) {
        return line ? along >= 0 && along <= reach && Math.abs(sideways) <= width + victimWidth * 0.4
                : along * along + sideways * sideways <= reach * reach;
    }

    private static boolean strike(AbilityContext ctx, boolean line) {
        LivingEntity source = ctx.caster();
        Location at = source.getLocation();
        Vector facing = at.getDirection().setY(0);
        if (facing.lengthSquared() < 1e-6) facing.setZ(1);
        facing.normalize();
        int warning = (int) Math.clamp(ctx.num("warn", 18), 12, 40);
        double reach = Math.clamp(ctx.num("range", 6), 2, 12);
        double width = Math.clamp(ctx.num("width", 0.7), 0.4, 1.4);
        double damage = Math.clamp(ctx.num("damage", 5), 1, 20);
        int rgb = (int) ctx.num("color", 0xB4E7FF);
        CombatFx.Cue cue = new CombatFx.Cue(at, rgb, 2);
        MFx.start(source instanceof Player p ? p : null, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!source.isValid() || source.isDead() || source.getWorld() != at.getWorld()
                        || !at.isChunkLoaded() || !source.getLocation().isChunkLoaded() || MythicControl.disabled(source)
                        || source.getLocation().distanceSquared(at) > 9) return false;
                if (age < warning) {
                    if (age % 2 == 0) {
                        cue.draw(at, facing, reach, line ? width : reach, age / (double) warning, line);
                        if (line) {
                            for (double d = 1; d <= reach; d += 0.65) MFx.dust(at.clone().add(facing.clone().multiply(d)).add(0, 0.15, 0), rgb, 1, 1, 0);
                        } else MFx.ring(at.clone().add(0, 0.15, 0), reach, 20, p -> MFx.dust(p, rgb, 1, 1, 0));
                    }
                    return true;
                }
                if (age == warning) {
                    cue.impact(at);
                    Player controller = source instanceof Player p ? p : ShadowArmy.owner(source);
                    for (LivingEntity victim : Targets.near(controller == null ? source : controller, at, reach + 1)) {
                        if (controller == null && !MobModule.huntable(victim)) continue;
                        if (Math.abs(victim.getY() - at.getY()) > 2 || !source.hasLineOfSight(victim)) continue;
                        Vector offset = victim.getLocation().toVector().subtract(at.toVector()).setY(0);
                        double along = offset.dot(facing);
                        double sideways = offset.clone().subtract(facing.clone().multiply(along)).length();
                        boolean inside = contains(line, along, sideways, reach, width, victim.getWidth());
                        if (inside) Damage.deal(source, victim, damage);
                    }
                }
                return age < warning + 16;
            }
            @Override public void end() { cue.close(); }
        });
        return true;
    }
}
