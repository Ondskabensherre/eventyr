package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.boss.EndCombat;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.entity.LivingEntity;

import java.util.List;
import java.util.Map;

/** Seven non-mythic signatures. Owner-scoped effects inherit disconnect/control/dimension cleanup and PvP caps. */
public final class ReserveArsenal {
    private ReserveArsenal() {}
    private static final Map<String, String> MOVES = Map.of(
            "alderkain", "thorns_return", "ferravoss", "furnace_echo", "caelith", "broken_reflection",
            "brannoc", "hollow_reversal", "mordrath", "execution_bell", "orivane", "iris_closure", "nereth", "last_toll");

    public static void register() {
        MOVES.forEach((boss, move) -> AbilityModule.get().registerSignature("reserve_" + boss, ctx -> {
            var player = ctx.player();
            if (player == null || MythicControl.disabled(player)) return false;
            MobAbility ability = new MobAbility();
            ability.id = "reserve_" + move;
            ability.params = new com.google.gson.JsonObject();
            ability.params.addProperty("damage", Math.min(14, Math.max(0, ctx.num("damage", 12))));
            ability.params.addProperty("scale", .5);
            var from = player.getLocation();
            var aim = from.clone().add(from.getDirection().setY(0).normalize().multiply(5));
            var cast = new Cine.Cast(player, false);
            var hits = new java.util.HashMap<java.util.UUID, Integer>();
            EndCombat combat = new EndCombat(player, boss, ability, aim,
                    () -> Targets.near(player, from, 12), (LivingEntity target, Double damage) -> {
                        // Two distinct targets for the whole sequence; each warned beat may strike them once.
                        if (!hits.containsKey(target.getUniqueId()) && hits.size() >= 2) return;
                        hits.merge(target.getUniqueId(), 1, Integer::sum);
                        cast.hit(target, damage);
                    });
            MFx.start(player, new MFx.Effect() {
                @Override public boolean tick(int age) {
                    if (!combat.valid() || !player.isOnline() || player.isDead()) return false;
                    if (age < 20) { if (age % 3 == 0) combat.warning(); return true; }
                    if (age == 20) combat.release();
                    return combat.tick();
                }
            });
            return true;
        }));
    }
}
