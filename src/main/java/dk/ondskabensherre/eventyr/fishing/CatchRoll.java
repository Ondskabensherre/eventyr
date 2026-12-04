package dk.ondskabensherre.eventyr.fishing;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Decides what bit the hook: a species (or sunken treasure), its weight, mutations and effective difficulty. */
final class CatchRoll {
    private CatchRoll() {}

    /** What is on the line. {@code species} is null for a treasure chest. */
    record Catch(FishingData.Species species, double kg, List<FishingData.Variant> variants, double difficulty,
                 String behaviour, Spot spot) {
        boolean treasure() {
            return species == null;
        }
    }

    /** Species that can bite at this spot (ignoring luck), for the compass and the "nothing lives here" hint. */
    static List<FishingData.Species> candidates(FishingData d, Spot spot) {
        List<FishingData.Species> out = new ArrayList<>();
        // Owner 2026-11-05: every fish is catchable from any water, at any time/weather/depth. Lava and void fish
        // keep their own media as well; rarity and rod tier still decide the odds.
        boolean water = "water".equals(spot.medium());
        for (FishingData.Species sp : d.species) {
            if (!sp.medium.equals(spot.medium()) && !water) continue;
            if (!water && !spot.in(d, sp.where)) continue;
            if (!water && (!spot.time(sp.time) || !spot.weather(sp.weather) || !spot.depth(sp.depth))) continue;
            out.add(sp);
        }
        return out;
    }

    static Catch roll(FishingData d, Spot spot, Angler.Stats st, Random r) {
        List<FishingData.Species> cands = candidates(d, spot);
        cands.removeIf(sp -> !eligible(sp, st));
        if (cands.isEmpty()) return null;
        FishingData.Treasure tr = d.treasure;
        double tChance = Math.min(tr.max_chance, tr.chance + Math.max(0, st.luck) * tr.luck_chance + st.treasureBonus);
        if ("water".equals(spot.medium()) && r.nextDouble() < tChance) {
            return new Catch(null, 0, List.of(), 3, "steady", spot);
        }
        cands.removeIf(sp -> sp.min_luck > 0 && st.luck < sp.min_luck);
        if (cands.isEmpty()) return null;
        double total = 0;
        double[] w = new double[cands.size()];
        for (int i = 0; i < w.length; i++) {
            FishingData.Species sp = cands.get(i);
            FishingData.Rarity rar = d.rarity(sp.rarity);
            double weight = rar.weight * sp.roll_mult * Math.max(0.05, 1 + st.luck / 100.0 * rar.luck_factor);
            if (st.bait != null && sp.tags.stream().anyMatch(st.bait.targets::contains)) weight *= st.bait.target_mult;
            if (sp.tags.contains("deep")) weight *= st.deepMult;
            if (sp.giant()) weight *= st.giantMult;
            if (st.has("rare_lure") && d.rank(sp.rarity) >= d.rank("rare")) weight *= 1.5;
            w[i] = weight;
            total += weight;
        }
        double pick = r.nextDouble() * total;
        FishingData.Species sp = cands.get(cands.size() - 1);
        for (int i = 0; i < w.length; i++) {
            pick -= w[i];
            if (pick <= 0) { sp = cands.get(i); break; }
        }
        List<FishingData.Variant> vs = variants(d, spot, st, r, sp);
        double kg = weight(sp, vs, st, r);
        return new Catch(sp, kg, vs, difficulty(d, sp, kg, vs), sp.behaviour, spot);
    }

    static List<FishingData.Variant> variants(FishingData d, Spot spot, Angler.Stats st, Random r, FishingData.Species sp) {
        List<FishingData.Variant> out = new ArrayList<>();
        if ("trash".equals(sp.rarity)) return out;
        double luckBoost = 1 + Math.max(0, st.luck) / 250.0;
        for (FishingData.Variant v : d.variants) {
            FishingData.Condition c = v.condition;
            if (c != null) {
                if (c.groups != null && !c.groups.isEmpty() && !spot.in(d, c.groups)) continue;
                if (!spot.time(c.time) || !spot.weather(c.weather)) continue;
            }
            double chance = v.chance * st.variantMult * luckBoost * (out.isEmpty() ? 1 : 0.12);
            if (r.nextDouble() < chance) {
                out.add(v);
                if (out.size() >= 2) break;
            }
        }
        return out;
    }

    static double weight(FishingData.Species sp, List<FishingData.Variant> vs, Angler.Stats st, Random r) {
        double skew = 1.7 - Math.min(0.6, Math.max(0, st.luck) / 200.0);
        double kg = sp.weight[0] + (sp.weight[1] - sp.weight[0]) * Math.pow(r.nextDouble(), skew);
        for (FishingData.Variant v : vs) kg *= v.weight_mult;
        kg *= st.weightMult;
        // A small-shark roll stays landable on Glimmer even with a heavy mutation.
        if (sp.min_rod_tier == 3 && st.rodTier == 3) kg = Math.min(110, kg);
        return Math.round(kg * 100) / 100.0;
    }

    static boolean eligible(FishingData.Species sp, Angler.Stats st) {
        return st.rodTier >= sp.min_rod_tier;
    }

    static int multiplicity(FishingData.Species species, Angler.Stats stats, double roll) {
        if(species.isWeapon()) return 1;
        return roll<stats.tripleCatch ? 3 : roll<stats.tripleCatch+stats.doubleCatch ? 2 : 1;
    }

    /**
     * Effective difficulty: species base x rarity factor x weight factor (heavier = harder) x mutation factors,
     * clamped to 1..14.
     */
    static double difficulty(FishingData d, FishingData.Species sp, double kg, List<FishingData.Variant> vs) {
        double t = Math.max(0, Math.min(1.6, FishItems.sizeFraction(sp, kg)));
        double diff = sp.difficulty * d.rarity(sp.rarity).difficulty * (0.85 + 0.35 * t);
        for (FishingData.Variant v : vs) diff *= v.difficulty;
        return Math.max(1, Math.min(14, diff));
    }
}
