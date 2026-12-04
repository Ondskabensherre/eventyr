package dk.ondskabensherre.eventyr.recipebook;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns content/items.json and materials.json into entries and crafting recipes. */
final class Items {
    private Items() {}

    private static final Map<String, Integer> RANKS = Map.ofEntries(
            Map.entry("trash", 0), Map.entry("common", 1), Map.entry("uncommon", 2), Map.entry("rare", 3),
            Map.entry("epic", 4), Map.entry("legendary", 5), Map.entry("mythical", 6), Map.entry("mythic", 7),
            Map.entry("exotic", 8), Map.entry("secret", 9), Map.entry("ascended", 10), Map.entry("immortal", 11));
    private static final List<String> ARMOR_ORDER = List.of("helmet", "chestplate", "leggings", "boots");

    static int rank(String rarity) {
        return RANKS.getOrDefault(rarity == null ? "" : rarity, 1);
    }

    static void add(Catalog cat, Content c) {
        for (ItemDef d : c.items.values()) {
            Entry e = new Entry("eventyr:" + d.id, d.name, Entry.Kind.ITEM);
            e.rarity = d.rarity;
            e.rarityRank = rank(d.rarity);
            e.tier = d.tier;
            e.type = d.type == null ? "" : d.type;
            e.cat = category(d);
            e.factory = () -> ItemModule.get().template(d.id, 1);
            SetDef set = d.set == null ? null : c.sets.get(d.set);
            if (set != null) {
                e.group = set.name;
                e.slot = Math.max(0, ARMOR_ORDER.indexOf(d.type));
            }
            StringBuilder text = new StringBuilder();
            text.append(d.name).append(' ').append(e.type).append(' ').append(d.rarity).append(' ')
                    .append(ItemModule.tierName(d.tier)).append(' ');
            if (d.element != null && !d.element.equals("none")) text.append(d.element).append(' ');
            if (set != null) text.append(set.name).append(' ');
            for (AbilityRef a : d.abilities) {
                if (a.isSignature()) {
                    SignatureDef s = c.signatures.get(a.signatureId());
                    if (s != null) text.append(s.name).append(' ');
                } else if (a.id != null) {
                    text.append(a.id.replace('_', ' ')).append(' ');
                }
            }
            e.search = text.toString().toLowerCase(Locale.ROOT);
            JsonObject secret = Json.obj(d.source, "secret");
            if (secret != null) {
                e.secretId = Json.str(secret, "id", d.id);
                e.secretHint = Json.str(secret, "hint", "");
                e.search = "secret";
            }
            cat.add(e);
            JsonObject craft = "craft".equals(d.sourceKind()) ? Json.obj(d.sourceValue()) : null;
            if (craft != null) cat.recipe(Recipe.parseShaped(Recipe.Station.CRAFTING, e.ref, 1, craft));
        }
        for (MaterialDef m : c.materials.values()) {
            Entry e = new Entry("eventyr:" + m.id, m.name, Entry.Kind.MATERIAL);
            e.cat = Entry.Cat.MATERIALS;
            e.rarity = m.rarity;
            e.rarityRank = rank(m.rarity);
            e.tier = m.tier;
            e.type = "material";
            e.factory = () -> ItemModule.get().create(m.id, 1);
            e.search = (m.name + " material " + m.rarity + " " + ItemModule.tierName(m.tier) + " "
                    + (m.description == null ? "" : m.description)).toLowerCase(Locale.ROOT);
            cat.add(e);
        }
    }

    private static Entry.Cat category(ItemDef d) {
        if (d.isMythic()) return Entry.Cat.MYTHICS;
        if (("secret".equals(d.rarity) || "immortal".equals(d.rarity))) return Entry.Cat.SECRET;
        if (d.isWeapon()) return Entry.Cat.WEAPONS;
        if (d.isTool()) return Entry.Cat.TOOLS;
        if (d.isArmor()) return Entry.Cat.ARMOR;
        return switch (d.type == null ? "" : d.type) {
            case "consumable", "summon" -> Entry.Cat.CONSUMABLES;
            case "gadget" -> Entry.Cat.TOOLS;
            default -> Entry.Cat.ACCESSORIES;
        };
    }

}
