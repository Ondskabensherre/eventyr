package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Three earned End signatures, using the existing owner-scoped timeline and shared PvP allowance. */
public final class EndArsenal {
    private EndArsenal() {}

    public static void register() {
        for (String id : java.util.List.of("horizon_return", "starless_orbit", "choral_echo"))
            AbilityModule.get().registerSignature(id, EndArsenal::cast);
    }

    private static boolean cast(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || MythicControl.disabled(p)) return false;
        String id = ctx.ability().signatureId();
        Location from = p.getLocation().add(0, .8, 0);
        Vector forward = p.getLocation().getDirection().setY(0);
        if (forward.lengthSquared() < .001) forward.setZ(1);
        forward.normalize();
        Location centre = "choral_echo".equals(id) ? from.clone().add(forward.clone().multiply(6)) : from;
        double damage = Math.max(0, Math.min(20, ctx.num("damage", 12)));
        Cine.Cast cast = new Cine.Cast(p, false);
        int end = "horizon_return".equals(id) ? 30 : "choral_echo".equals(id) ? 36 : 12;
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!p.isOnline() || p.isDead() || !p.isValid() || p.getWorld() != from.getWorld() || MythicControl.disabled(p)) return false;
                if (age == 0 || age == 16 && end > 12) MFx.sound(centre, Sound.BLOCK_BELL_RESONATE, .7f, 1.4f);
                if (age % 3 == 0) {
                    int rgb = "choral_echo".equals(id) ? 0xEC9FDC : "starless_orbit".equals(id) ? 0x75CFFF : 0xB68AFF;
                    if ("horizon_return".equals(id)) {
                        for (int k = 0; k < 16; k++) MFx.dust(from.clone().add(forward.clone().multiply(k * .5)).subtract(0,.65,0),rgb,1,1,0);
                    } else {
                        for (int k = 0; k < 32; k++) {
                            double a = k * Math.PI / 16;
                            MFx.dust(centre.clone().add(Math.cos(a)*6,-.65,Math.sin(a)*6),rgb,1,1,0);
                            if ("starless_orbit".equals(id)) MFx.dust(centre.clone().add(Math.cos(a)*2,-.65,Math.sin(a)*2),rgb,.8f,1,0);
                        }
                    }
                }
                if (age == 12 || age == end && end > 12) {
                    int hits = 0;
                    for (LivingEntity target : Targets.near(p, centre, 10)) {
                        Vector off = target.getLocation().toVector().subtract(centre.toVector());
                        if (Math.abs(off.getY()) > 2.5) continue;
                        off.setY(0);
                        double d = off.length();
                        boolean inside;
                        if ("horizon_return".equals(id)) {
                            double along = off.dot(forward);
                            inside = along >= 0 && along <= 8 && off.clone().subtract(forward.clone().multiply(along)).length() <= .8 + target.getWidth()/2;
                        } else inside = d <= 6 && (!"starless_orbit".equals(id) || d >= 2);
                        if (!inside || !p.hasLineOfSight(target)) continue;
                        Vector sight = target.getEyeLocation().toVector().subtract(from.toVector());
                        if (sight.lengthSquared() > .01 && from.getWorld().rayTraceBlocks(from, sight.clone().normalize(), sight.length(), FluidCollisionMode.NEVER, true) != null) continue;
                        cast.hit(target, damage * (age > 12 ? .7 : 1));
                        if (++hits >= 2) break;
                    }
                    MFx.sound(centre, Sound.BLOCK_AMETHYST_BLOCK_BREAK, .9f, age > 12 ? .8f : 1.3f);
                }
                return age < end + 5;
            }
        });
        return true;
    }
}
