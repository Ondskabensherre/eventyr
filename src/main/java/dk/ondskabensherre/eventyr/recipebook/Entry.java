package dk.ondskabensherre.eventyr.recipebook;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Everything the browser knows about one item: how it is made, where it drops, what it is used in. */
final class Entry {

    /** Browser categories; several of them share one tab. */
    enum Cat {
        WEAPONS("Weapons"), TOOLS("Tools"), ARMOR("Armor"), ACCESSORIES("Accessories & Totems"),
        CONSUMABLES("Consumables & Summons"), MATERIALS("Materials"), MEALS("Meals"), FISHING("Fishing Gear"),
        FISH("Fish"), BACKPACKS("Backpacks"), ENCHANTS("Enchantments"), MYTHICS("Mythics"), SECRET("Secret Weapons"),
        OTHER("Other");

        final String label;

        Cat(String label) { this.label = label; }
    }

    enum Kind { ITEM, MATERIAL, BACKPACK, UPGRADE, ROD, BAIT, GEAR, FISH, MEAL, ENCHANT, VANILLA, TAG }

    /** Canonical reference: "eventyr:x", "minecraft:x", "#minecraft:x", "fishing:x", "backpack:x", "upgrade:x", "meal:x", "enchant:x". */
    final String ref;
    final String name;
    final Kind kind;
    Cat cat = Cat.OTHER;
    String rarity = "common";
    int rarityRank;
    int tier;
    /** Weapon/armor type, used by the type filter ("sword", "helmet", ...). */
    String type = "";
    /** Armor set name and slot order, for grouping sets together. */
    String group = "";
    int slot;
    /** Lower-case text the search matches against. */
    String search = "";
    /** Secret weapons: the secret id; the entry stays hidden until the player found it. */
    String secretId;
    String secretHint = "";
    /** Tags: the item materials the tag contains. */
    List<Material> members = List.of();
    Supplier<ItemStack> factory;

    final List<Recipe> recipes = new ArrayList<>();
    final List<Recipe> usedIn = new ArrayList<>();
    final List<Source> found = new ArrayList<>();
    final List<Source> uses = new ArrayList<>();

    /** Built once, sanitized display copy (see Icons). */
    ItemStack icon;

    Entry(String ref, String name, Kind kind) {
        this.ref = ref;
        this.name = name;
        this.kind = kind;
    }

    /** The id part: "flintblade" for "eventyr:flintblade". */
    String id() {
        int colon = ref.indexOf(':');
        return colon < 0 ? ref : ref.substring(colon + 1);
    }

    boolean browsable() {
        return kind != Kind.VANILLA && kind != Kind.TAG;
    }
}
