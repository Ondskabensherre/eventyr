package dk.gabby.eventyr.ability.sig;

import dk.gabby.eventyr.Eventyr;
import dk.gabby.eventyr.Module;
import dk.gabby.eventyr.ability.AbilityModule;

import java.lang.reflect.Method;
import java.util.List;
import java.util.logging.Level;

/**
 * Registers the signature ability handlers. They are split over several classes (SigPartOne, SigPartTwo, ...),
 * each with {@code public static void register(AbilityModule m)}. Missing parts are skipped.
 */
public final class SignatureAbilities implements Module {
    public static void practiceCharge(org.bukkit.entity.Player p, boolean fill) { OneHeliarch.practiceCharge(p,fill); }


    /** Virtual boss directors report committed health loss instead of the proxy's tiny hurt event. */
    public static void acceptedDamage(org.bukkit.entity.Player p,org.bukkit.entity.LivingEntity target,double amount) {
        Apocalypse.virtualHit(p,amount);
    }

    private static final List<String> PARTS = List.of(
            "dk.gabby.eventyr.ability.sig.SigPartOne",
            "dk.gabby.eventyr.ability.sig.SigPartTwo",
            "dk.gabby.eventyr.ability.sig.ThreeBlades",
            "dk.gabby.eventyr.ability.sig.FiveHarvest",
            "dk.gabby.eventyr.ability.sig.SixQuake",
            "dk.gabby.eventyr.ability.sig.Peak89",
            "dk.gabby.eventyr.mythic.HydraFang");

    @Override
    public void enable() {
        AbilityModule m = AbilityModule.get();
        for (String part : PARTS) {
            try {
                Method reg = Class.forName(part).getMethod("register", AbilityModule.class);
                reg.invoke(null, m);
            } catch (ClassNotFoundException e) {
                Eventyr.get().getLogger().info("Signature part not built yet: " + part);
            } catch (ReflectiveOperationException e) {
                Eventyr.get().getLogger().log(Level.SEVERE, "Signature part failed: " + part, e);
            }
        }
        int total = Eventyr.get().content().signatures.size();
        long missing = Eventyr.get().content().signatures.keySet().stream().filter(id -> !m.registeredSignatures().contains(id)).count();
        Eventyr.get().getLogger().info("Signatures: " + (total - missing) + "/" + total + " implemented");
    }
}
