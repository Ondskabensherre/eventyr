package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.enchant.EnchantModule;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.lang.reflect.RecordComponent;
import java.util.HashSet;
import java.util.Set;

/**
 * A player's fishing stats for one cast: rod, enchantments, bait, charms (inventory + tackle bag), the Fathomkeeper set,
 * fishing level and outside bonuses (Luck attribute, Angler's Fortune, cooking buffs). Computed once per cast.
 */
final class Angler {
    private Angler() {}

    static final class Stats {
        int rodTier = -1;
        double lure, luck, control, resilience, line, maxWeight, variantMult = 1, weightMult = 1, doubleCatch, tripleCatch, giantMult = 1, trophyBonus, deepMult = 1, xpMult = 1, treasureBonus;
        final Set<String> perks = new HashSet<>();
        FishingData.Bait bait;
        boolean fullSet;

        boolean has(String perk) {
            return perks.contains(perk);
        }

        boolean autoShake() {
            return has("auto_shake") || has("crown");
        }
    }

    /**
     * Line strength of a rod (TASK69): 0 for a bare vanilla rod, ~0.18 for Glimmer, ~0.35 for Deepline, 0.6 for Brinecrown.
     * Tension rises (1 - line) times as fast, and the redline grace before a snap grows with it.
     */
    static double lineOf(double resilience, int tier) {
        return Math.max(0, Math.min(0.65, 0.9 * resilience + 0.03 * Math.max(0, tier)));
    }

    private static boolean favored(Player p) {
        return dk.ondskabensherre.eventyr.admin.OwnerControl.member(p, "fishing.favored", java.util.List.of("gabbycph2018"));
    }

    static Stats compute(FishingData d, Player p, ItemStack rodItem, boolean night) {
        Stats s = new Stats();
        FishingData.Rod rod = null;
        String id = FishItems.id(rodItem);
        if (id != null && id.startsWith("rod_")) rod = d.rod(id.substring(4));
        if (rod != null) {
            s.rodTier = rod.tier;
            s.lure = rod.lure;
            s.luck = rod.luck;
            s.control = rod.control;
            s.resilience = rod.resilience;
            s.maxWeight = rod.max_weight;
            s.line = rod.line >= 0 ? rod.line : lineOf(rod.resilience, rod.tier);
            if (rod.perk != null) s.perks.add(rod.perk);
            s.doubleCatch += rod.double_catch;
            s.tripleCatch += rod.triple_catch;
            s.giantMult *= rod.giant_mult;
            if (rod.shop_only) s.perks.add("auto_shake");
        } else {
            FishingData.RodStats b = d.settings.basic_rod;
            s.lure = b.lure;
            s.luck = b.luck;
            s.control = b.control;
            s.resilience = b.resilience;
            s.maxWeight = b.max_weight;
        }
        if (s.has("crown")) s.doubleCatch += 0.15;
        if (s.has("shoal")) s.doubleCatch += .08;
        if (s.has("void_rare")) { s.perks.add("void"); s.perks.add("rare_lure"); }
        s.lure += 4 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(rodItem, "efficiency")
                + 5 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(rodItem, "lure");
        s.xpMult *= 1 + .1 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(rodItem, "experience");
        s.treasureBonus = .005 * dk.ondskabensherre.eventyr.reforge.ToolUpgrades.level(rodItem, "treasure") + (s.has("salvage") ? .02 : 0);
        if (s.has("glimmer")) s.variantMult *= 1.6;
        if (s.has("fortune")) { s.variantMult *= 2.5; s.weightMult *= 1.2; }
        if (s.has("deep")) s.deepMult *= 2;
        if (s.has("star") && night) { s.luck += 25; s.xpMult *= 2; }
        FishingData.Settings set = d.settings;
        if (rodItem != null && rodItem.getType() == Material.FISHING_ROD) {
            s.lure += rodItem.getEnchantmentLevel(Enchantment.LURE) * set.lure_enchant_per_level;
            s.luck += rodItem.getEnchantmentLevel(Enchantment.LUCK_OF_THE_SEA) * set.luck_enchant_per_level;
            s.luck += EnchantModule.level(rodItem, "anglers_fortune") * set.anglers_fortune_luck;
        }
        AttributeInstance luckAttr = p.getAttribute(Attribute.LUCK);
        if (luckAttr != null) s.luck += Math.max(-5, luckAttr.getValue()) * set.luck_attribute_mult;
        int level = Progress.level(p);
        s.control += Math.min(set.level_zone_cap, level * set.level_zone_per_level);
        s.luck += Math.min(set.level_luck_cap, level * set.level_luck_per_level);

        // charms, bait and the tackle bag
        PlayerInventory inv = p.getInventory();
        Set<String> charms = new HashSet<>();
        ItemStack off = inv.getItem(EquipmentSlot.OFF_HAND);
        String offId = FishItems.id(off);
        if (offId != null && offId.startsWith("bait_")) s.bait = d.bait(offId.substring(5));
        for (ItemStack it : inv.getContents()) {
            String gid = FishItems.id(it);
            if (gid == null) continue;
            if (gid.equals("tackle_bag")) {
                for (ItemStack in : TackleBag.contents(it)) {
                    String iid = FishItems.id(in);
                    if (iid == null) continue;
                    if (s.bait == null && iid.startsWith("bait_")) s.bait = d.bait(iid.substring(5));
                    else charms.add(iid);
                }
            } else {
                charms.add(gid);
            }
        }
        for (String cid : charms) {
            FishingData.Gear g = d.gear(cid);
            if (g == null || !(g.type.equals("charm") || g.type.equals("tool"))) continue;
            s.luck += g.stat("luck", 0);
            s.lure += g.stat("lure", 0);
            s.control += g.stat("control", 0);
            s.resilience += g.stat("resilience", 0);
            s.line += g.stat("line", 0) + 0.5 * g.stat("resilience", 0);
            s.variantMult *= g.stat("variant_mult", 1);
            s.weightMult *= g.stat("weight_mult", 1);
            s.deepMult *= g.stat("deep_mult", 1);
            if (night) {
                s.lure += g.stat("night_lure", 0);
                s.luck += g.stat("night_luck", 0);
            }
        }
        if (s.bait != null) {
            s.lure += s.bait.lure;
            s.luck += s.bait.luck;
            s.variantMult *= s.bait.variant_mult;
        }
        // armor set
        for (FishingData.SetDef sd : d.sets) {
            int worn = 0;
            for (ItemStack a : inv.getArmorContents()) {
                String aid = FishItems.id(a);
                if (aid != null && sd.pieces.contains(aid)) worn++;
            }
            if (worn >= sd.pieces.size()) {
                s.fullSet = true;
                s.luck += sd.bonus.luck;
                s.control += sd.bonus.control;
                s.doubleCatch += sd.bonus.double_catch;
            }
        }
        cookingBonus(p, s);
        // Worn fishing artifacts are separate from inventory charms. Each bonus has a hard gameplay cap below.
        s.luck += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_luck_flat");
        s.lure += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_lure");
        s.control += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_control");
        s.line += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_line");
        s.resilience += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_resilience");
        s.maxWeight += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_max_weight");
        s.doubleCatch += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_double");
        s.tripleCatch += dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_triple");
        s.xpMult *= 1 + Math.min(1.5, dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_xp"));
        s.trophyBonus = Math.min(.5, dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_trophy"));
        s.giantMult *= Math.max(1, dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_giant_mult"));
        s.giantMult = Math.min(12, s.giantMult);
        double fl = dk.ondskabensherre.eventyr.artifact.ArtifactModule.value(p, "fish_luck");   // Four-Leaf Charm, Angler's Lucky Lure
        if (fl > 0) {
            s.luck += fl;
            s.control += 0.1 * fl;
            s.doubleCatch += 0.15 * fl;
        }
        // Owner 2026-11-06: "make everyones fishing luck 50% worse" - global multiplier (config fishing.luck_mult, 0.5).
        s.luck *= dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getDouble("fishing.luck_mult", 0.5);
        if (favored(p)) s.luck = Math.max(s.luck * 2 * dk.ondskabensherre.eventyr.admin.OwnerControl.number("fishbase"), s.luck + 20 * dk.ondskabensherre.eventyr.admin.OwnerControl.number("fishfloor")) * dk.ondskabensherre.eventyr.admin.OwnerControl.number("fish");   // owner's quiet perk (2026-11-03); total luck is never shown
        s.control = Math.min(0.6, s.control);
        s.resilience = Math.max(0, Math.min(0.8, s.resilience));
        s.line = Math.max(0, Math.min(0.7, s.line));
        s.doubleCatch = Math.min(set.double_catch_cap, s.doubleCatch);
        s.tripleCatch = Math.max(0, Math.min(.25, s.tripleCatch));
        return s;
    }

    /**
     * Meal buff from the cooking module (CookingModule.fishingBonus(Player) returns a record with luck, zone, lure,
     * doubleCatch). Called reflectively so fishing works without that module.
     */
    private static void cookingBonus(Player p, Stats s) {
        try {
            Class<?> c = Class.forName("dk.ondskabensherre.eventyr.cooking.CookingModule");
            Object r = c.getMethod("fishingBonus", Player.class).invoke(null, p);
            if (r == null || !r.getClass().isRecord()) return;
            for (RecordComponent rc : r.getClass().getRecordComponents()) {
                if (!(rc.getAccessor().invoke(r) instanceof Number n)) continue;
                double v = n.doubleValue();
                switch (rc.getName()) {
                    case "luck" -> s.luck += v;
                    case "lure" -> s.lure += v;
                    case "zone", "control" -> s.control += v;
                    case "doubleCatch" -> s.doubleCatch += v;
                    case "resilience" -> s.resilience += v;
                    default -> { }
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // cooking module not built: no bonus
        }
    }

    /** CookingModule.bonus(Player, type) if the cooking module exists, else 0 (e.g. "flight_energy" for the mount). */
    static double cookingBuff(Player p, String type) {
        try {
            Class<?> c = Class.forName("dk.ondskabensherre.eventyr.cooking.CookingModule");
            Object r = c.getMethod("bonus", Player.class, String.class).invoke(null, p, type);
            return r instanceof Number n ? n.doubleValue() : 0;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return 0;
        }
    }
}
