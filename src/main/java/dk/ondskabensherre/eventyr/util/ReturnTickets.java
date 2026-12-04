package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.nio.file.*;
import java.util.*;
import java.util.logging.Level;

/** Server ledger makes each physical return ticket one-use, even if its stack is copied. */
public final class ReturnTickets implements Module {
    private static final NamespacedKey TOKEN = Keys.key("return_ticket");
    public record Ticket(String id, String mode, String world, double x, double y, double z, String name, String route) {
        public Location location() { World w = Bukkit.getWorld(world); return w == null ? null : new Location(w, x, y, z); }
    }
    private final Map<String, Ticket> live = new LinkedHashMap<>();
    private final Set<String> reserved = new HashSet<>();
    private Path file;
    public static ReturnTickets get() { return Eventyr.get().module(ReturnTickets.class); }
    public void enable() {
        file = Eventyr.get().getDataPath().resolve("return-tickets.yml");
        var yaml = new YamlConfiguration();
        try { if (Files.exists(file)) yaml.load(file.toFile()); }
        catch (Exception e) { throw new IllegalStateException("Return ticket ledger is unreadable; preserving the file", e); }
        for (String id : yaml.getKeys(false)) {
            var s = yaml.getConfigurationSection(id);
            if (s != null) live.put(id, new Ticket(id, s.getString("mode"), s.getString("world"),
                    s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), s.getString("name"), s.getString("route", "")));
        }
    }
    public void disable() { reserved.clear(); }
    private boolean save() {
        var yaml = new YamlConfiguration();
        for (Ticket t : live.values()) {
            String k = t.id() + ".";
            yaml.set(k + "mode", t.mode()); yaml.set(k + "world", t.world());
            yaml.set(k + "x", t.x()); yaml.set(k + "y", t.y()); yaml.set(k + "z", t.z());
            yaml.set(k + "name", t.name()); yaml.set(k + "route", t.route());
        }
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, yaml.saveToString());
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Cannot persist return tickets", e); return false;
        }
    }
    public boolean issue(Player p, String mode, Location origin, String name, String route) {
        Ticket t = new Ticket(UUID.randomUUID().toString(), mode, origin.getWorld().getName(),
                origin.getX(), origin.getY(), origin.getZ(), name, route);
        live.put(t.id(), t);
        if (!save()) { live.remove(t.id()); return false; }
        give(p, stack(t)); return true;
    }
    private static ItemStack stack(Ticket t) {
        ItemStack item = new ItemStack(Material.PAPER);
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", t.mode().equals("mole") ? "mole_return_ticket" : "train_return_ticket"));
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.ITEM_NAME, Component.text((t.mode().equals("mole") ? "Magma Mole " : "") + "Return Ticket: " + t.name(), NamedTextColor.GOLD));
        item.setData(DataComponentTypes.LORE, ItemLore.lore(List.of(Component.text("Right-click to return to " + t.name(), NamedTextColor.GRAY),
                Component.text("One use. " + (t.mode().equals("mole") ? "Nether" : "Overworld") + " only. Unusable in combat.", NamedTextColor.GRAY))));
        item.editPersistentDataContainer(pdc -> pdc.set(TOKEN, PersistentDataType.STRING, t.id()));
        return item;
    }
    public static String id(ItemStack item) {
        return item == null || item.isEmpty() ? null : item.getPersistentDataContainer().get(TOKEN, PersistentDataType.STRING);
    }
    public Ticket find(ItemStack item) { return live.get(id(item)); }
    public boolean reserve(Ticket t) { return live.containsKey(t.id()) && reserved.add(t.id()); }
    public void release(Ticket t) { if (t != null) reserved.remove(t.id()); }
    /** Persist the spend before editing the inventory: a crash can never redeem the same token twice. */
    public boolean consume(Player p, Ticket t) {
        if (t == null || !live.containsKey(t.id())) return false;
        live.remove(t.id());
        if (!save()) { live.put(t.id(), t); return false; }
        reserved.remove(t.id());
        var inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (t.id().equals(id(inv.getItem(i)))) inv.setItem(i, null);
        return true;
    }
    public static void give(Player p, ItemStack item) {
        p.getInventory().addItem(item).values().forEach(s -> p.getWorld().dropItemNaturally(p.getLocation(), s));
    }
}
