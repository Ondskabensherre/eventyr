package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import java.util.Collection;
import java.util.random.RandomGenerator;

/** Public loot policy only; uniqueness and issuance remain in Bond. Historical ownership survives release. */
public final class MythicDropRates {
    private MythicDropRates() {}
    public static double factor(boolean mythic, boolean everOwned) { return mythic && !everOwned ? .5 : 1; }
    public static double factor(String ref) {
        if (ref == null) return 1;
        String id = ref.startsWith("eventyr:") ? ref.substring(8) : ref;
        var def = Eventyr.get().content().items.get(id);
        return def == null || !def.isMythic() ? 1 : factor(true, MythicModule.everOwned(id));
    }
    public static double chance(String ref, double chance) { return chance * factor(ref); }
    public static double poolFactor(Collection<String> ids) {
        return ids.stream().mapToDouble(MythicDropRates::factor).average().orElse(1);
    }
    public static String pick(Collection<String> ids, RandomGenerator random) {
        double total = ids.stream().mapToDouble(MythicDropRates::factor).sum();
        double pick = random.nextDouble() * total;
        for (String id : ids) if ((pick -= factor(id)) < 0) return id;
        throw new IllegalArgumentException("Empty mythic pool");
    }
}
