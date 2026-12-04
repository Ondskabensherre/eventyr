package dk.ondskabensherre.eventyr.gang;

import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pet charms (the item that summons and dismisses a pet) and the keepsakes left when a pet dies or is released.
 * A charm carries its pet kind, the owner it is soulbound to and a bond id; the owner's own data says which bond is
 * their current pet, so a stale copy of a charm can never bring a dead or released pet back.
 */
final class PetItems {
    private PetItems() {}

    static final NamespacedKey KIND = Keys.key("pet_kind");
    static final NamespacedKey OWNER = Keys.key("pet_owner");
    static final NamespacedKey OWNER_NAME = Keys.key("pet_owner_name");
    static final NamespacedKey BOND = Keys.key("pet_bond");
    /** On keepsakes: the pet kind. */
    static final NamespacedKey REMAINS = Keys.key("pet_remains");

    private static final TextColor MUTED = TextColor.color(0x9A9A9A);
    private static final TextColor PERK = TextColor.color(0x7FD8A0);
    private static final TextColor BOUND = TextColor.color(0xE0B050);

    /** A charm for pet {@code def}, soulbound to {@code owner}, with a fresh bond id. */
    static ItemStack charm(GangConfig.PetDef def, UUID owner, String ownerName) {
        return charm(def, owner, ownerName, UUID.randomUUID().toString());
    }

    static ItemStack charm(GangConfig.PetDef def, UUID owner, String ownerName, String bond) {
        ItemStack s = new ItemStack(Material.PAPER);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", "pet_" + def.id));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(ownerName + "'s " + def.name, def.textColor()));
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
        List<Component> lore = new ArrayList<>();
        lore.add(plain("Pet charm", def.textColor()));
        if (def.description != null) for (String l : wrap(def.description)) lore.add(plain(l, MUTED));
        lore.add(Component.empty());
        if (def.perk_text != null) {
            List<String> perk = wrap("Perk: " + def.perk_text);
            for (String l : perk) lore.add(plain(l, PERK));
        }
        lore.add(plain("Right-click: summon or dismiss", NamedTextColor.WHITE));
        lore.add(plain("Soulbound to " + ownerName + " - kept on death,", BOUND));
        lore.add(plain("cannot be dropped or stored.", BOUND));
        lore.add(plain("/pet: dismiss. /pet sit or follow", MUTED));
        if (def.companion) {
            lore.add(plain("One active pet. This companion is safe.", MUTED));
            lore.add(plain("Utility sleeps during PvP and sitting.", MUTED));
        } else {
            lore.add(plain("A summoned pet can be hurt; if it dies", MUTED));
            lore.add(plain("it is gone for good.", MUTED));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> {
            pdc.set(KIND, PersistentDataType.STRING, def.id);
            pdc.set(OWNER, PersistentDataType.STRING, owner.toString());
            pdc.set(OWNER_NAME, PersistentDataType.STRING, ownerName);
            pdc.set(BOND, PersistentDataType.STRING, bond);
        });
        return s;
    }

    /** What is left of a pet: a keepsake with no use. {@code died} = remains, else a released pet's keepsake. */
    static ItemStack keepsake(GangConfig.PetDef def, String kind, String ownerName, boolean died) {
        String name = def != null ? def.name : kind;
        TextColor color = def != null ? def.textColor() : MUTED;
        ItemStack s = new ItemStack(Material.PAPER);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", "pet_remains"));
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(died ? name + "'s Remains" : name + "'s Keepsake", color));
        List<Component> lore = new ArrayList<>();
        lore.add(plain(died ? "A keepsake of " + ownerName + "'s " + name + "," : "A keepsake of " + name + ",", MUTED));
        lore.add(plain(died ? "who fell in battle. It has no use." : "released to the wild. It has no use.", MUTED));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.editPersistentDataContainer(pdc -> pdc.set(REMAINS, PersistentDataType.STRING, kind));
        return s;
    }

    static boolean isCharm(ItemStack s) {
        return s != null && !s.isEmpty() && s.getPersistentDataContainer().has(BOND);
    }

    static String kind(ItemStack s) {
        return get(s, KIND);
    }

    static String bond(ItemStack s) {
        return get(s, BOND);
    }

    static UUID owner(ItemStack s) {
        String o = get(s, OWNER);
        try {
            return o == null ? null : UUID.fromString(o);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String ownerName(ItemStack s) {
        String n = get(s, OWNER_NAME);
        return n == null ? "Someone" : n;
    }

    private static String get(ItemStack s, NamespacedKey k) {
        if (s == null || s.isEmpty()) return null;
        PersistentDataContainerView pdc = s.getPersistentDataContainer();
        return pdc.get(k, PersistentDataType.STRING);
    }

    private static Component plain(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static List<String> wrap(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : text.split(" ")) {
            if (line.length() > 0 && line.length() + w.length() > 38) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(w);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }
}
