package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * An offline player's inventory or ender chest, read from their saved player file into a chest window and written
 * back when the window closes (owner 2026-11-03: "make invsee work with offline players"). The file is backed up
 * first. Each accepted edit is saved before the next edit; both sides roll back if saving fails. Login is locked
 * while the window is open, so an online inventory can never overwrite a successful theft or deposit.
 * Layout of the inventory window: rows 1-3 the main inventory, row 4 the hotbar, row 5 a divider, row 6 helmet,
 * chestplate, leggings, boots and offhand.
 */
final class OfflineInv implements InventoryHolder {

    // ------------------------------------------------------------------ NBT (just enough to read and write player files)

    /** One NBT tag: its type id and value (Map for compounds, Lst for lists, primitives and arrays as-is). */
    record Tag(int type, Object value) {}

    record Lst(int elemType, List<Tag> items) {}

    static Tag read(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(raw);
        int type = in.readUnsignedByte();
        if (type != 10) throw new IOException("not an NBT compound");
        in.readUTF();
        return payload(in, 10, 0);
    }

    private static int length(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 1_048_576) throw new IOException("invalid NBT length " + n);
        return n;
    }

    private static Tag payload(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 64) throw new IOException("NBT nesting is too deep");
        return switch (type) {
            case 1 -> new Tag(1, in.readByte());
            case 2 -> new Tag(2, in.readShort());
            case 3 -> new Tag(3, in.readInt());
            case 4 -> new Tag(4, in.readLong());
            case 5 -> new Tag(5, in.readFloat());
            case 6 -> new Tag(6, in.readDouble());
            case 7 -> {
                byte[] b = new byte[length(in)];
                in.readFully(b);
                yield new Tag(7, b);
            }
            case 8 -> new Tag(8, in.readUTF());
            case 9 -> {
                int et = in.readUnsignedByte();
                int n = length(in);
                if (n > 0 && (et < 1 || et > 12)) throw new IOException("invalid NBT list type " + et);
                List<Tag> items = new ArrayList<>(Math.max(0, n));
                for (int i = 0; i < n; i++) items.add(payload(in, et, depth + 1));
                yield new Tag(9, new Lst(et, items));
            }
            case 10 -> {
                Map<String, Tag> m = new LinkedHashMap<>();
                for (int t; (t = in.readUnsignedByte()) != 0; ) {
                    String name = in.readUTF();
                    m.put(name, payload(in, t, depth + 1));
                }
                yield new Tag(10, m);
            }
            case 11 -> {
                int[] a = new int[length(in)];
                for (int i = 0; i < a.length; i++) a[i] = in.readInt();
                yield new Tag(11, a);
            }
            case 12 -> {
                long[] a = new long[length(in)];
                for (int i = 0; i < a.length; i++) a[i] = in.readLong();
                yield new Tag(12, a);
            }
            default -> throw new IOException("bad NBT tag type " + type);
        };
    }

    static void write(OutputStream raw, Tag root) throws IOException {
        DataOutputStream out = new DataOutputStream(raw);
        out.writeByte(10);
        out.writeUTF("");
        writePayload(out, root);
        out.flush();
    }

    @SuppressWarnings("unchecked")
    private static void writePayload(DataOutputStream out, Tag t) throws IOException {
        switch (t.type) {
            case 1 -> out.writeByte((Byte) t.value);
            case 2 -> out.writeShort((Short) t.value);
            case 3 -> out.writeInt((Integer) t.value);
            case 4 -> out.writeLong((Long) t.value);
            case 5 -> out.writeFloat((Float) t.value);
            case 6 -> out.writeDouble((Double) t.value);
            case 7 -> {
                byte[] b = (byte[]) t.value;
                out.writeInt(b.length);
                out.write(b);
            }
            case 8 -> out.writeUTF((String) t.value);
            case 9 -> {
                Lst l = (Lst) t.value;
                out.writeByte(l.items.isEmpty() ? (l.elemType == 0 ? 0 : l.elemType) : l.elemType);
                out.writeInt(l.items.size());
                for (Tag x : l.items) writePayload(out, x);
            }
            case 10 -> {
                for (Map.Entry<String, Tag> e : ((Map<String, Tag>) t.value).entrySet()) {
                    out.writeByte(e.getValue().type);
                    out.writeUTF(e.getKey());
                    writePayload(out, e.getValue());
                }
                out.writeByte(0);
            }
            case 11 -> {
                int[] a = (int[]) t.value;
                out.writeInt(a.length);
                for (int v : a) out.writeInt(v);
            }
            case 12 -> {
                long[] a = (long[]) t.value;
                out.writeInt(a.length);
                for (long v : a) out.writeLong(v);
            }
            default -> throw new IOException("bad NBT tag type " + t.type);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Tag> map(Tag t) {
        return (Map<String, Tag>) t.value;
    }

    // ------------------------------------------------------------------ item <-> NBT (through Paper's own item codec)

    /** An item compound from the player file (without Slot) as an ItemStack, or null if it does not decode. */
    private static ItemStack toItem(Map<String, Tag> item, int dataVersion) {
        Map<String, Tag> c = new LinkedHashMap<>(item);
        c.remove("Slot");
        c.put("DataVersion", new Tag(3, dataVersion));
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (GZIPOutputStream gz = new GZIPOutputStream(bo)) {
                write(gz, new Tag(10, c));
            }
            return ItemStack.deserializeBytes(bo.toByteArray());
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.WARNING, "invsee: an item in an offline player file did not decode", e);
            return null;
        }
    }

    /** An ItemStack as a player-file item compound (no Slot, no DataVersion). */
    private static Map<String, Tag> toNbt(ItemStack s) throws IOException {
        Tag t;
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(s.serializeAsBytes()))) {
            t = read(gz);
        }
        Map<String, Tag> m = new LinkedHashMap<>(map(t));
        m.remove("DataVersion");
        return m;
    }

    // ------------------------------------------------------------------ the window

    private static final int[] EQUIP_SLOTS = {45, 46, 47, 48, 50};               // head, chest, legs, feet, offhand
    private static final String[] EQUIP_KEYS = {"head", "chest", "legs", "feet", "offhand"};
    private static final int[] LEGACY_EQUIP = {103, 102, 101, 100, -106};
    /** Targets whose file is open in a window right now (one window per file). */
    private static final Set<UUID> OPEN = new HashSet<>();

    final UUID target;
    final String targetName;
    final boolean ender;
    final File file;
    private Tag root;
    private final int dataVersion;
    private final Set<Integer> undecodable = new HashSet<>();
    private long openedMtime;
    private final Set<Integer> blocked = new HashSet<>();
    private ItemStack[] beforeWindow, beforePlayer;
    private ItemStack beforeCursor;
    private boolean closed;
    final Inventory inv;

    private OfflineInv(UUID target, String name, boolean ender, File file, Tag root) {
        this.target = target;
        this.targetName = name;
        this.ender = ender;
        this.file = file;
        this.root = root;
        this.openedMtime = file.lastModified();
        Tag dv = map(root).get("DataVersion");
        this.dataVersion = dv != null && dv.value instanceof Integer i ? i : Bukkit.getUnsafe().getDataVersion();
        this.inv = Bukkit.createInventory(this, ender ? 27 : 54,
                Component.text(name + (ender ? "'s ender chest (offline)" : "'s inventory (offline)")));
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    /**
     * 2026-11-06: on Minecraft 26.x the overworld folder is world/dimensions/minecraft/overworld, but player saves live in
     * the LEVEL root: world/players/data/<uuid>.dat. Looking only under the overworld folder made every Emerald Shop
     * transaction fail ("NoSuchFileException ... overworld\playerdata") and kick the buyer. Check the level root first.
     */
    static File fileOf(UUID id) {
        File dim = Bukkit.getWorlds().get(0).getWorldFolder();
        File root = new File(Bukkit.getWorldContainer(), Bukkit.getWorlds().get(0).getName());
        for (File base : new File[]{root, dim}) {
            for (String rel : new String[]{"players/data/", "playerdata/"}) {
                File f = new File(base, rel + id + ".dat");
                if (f.exists()) return f;
            }
        }
        return new File(root, "players/data/" + id + ".dat");
    }

    /** Opens the window on the viewer, or returns why it cannot. */
    static String open(Player viewer, UUID target, String name, boolean ender) {
        if (Bukkit.getPlayer(target) != null) return name + " is online; use their live inventory.";
        File f = fileOf(target);
        if (!f.exists()) return name + " has never played here (no player file).";
        if (OPEN.contains(target)) return name + "'s saved inventory is already open in another window.";
        Tag root;
        try (GZIPInputStream gz = new GZIPInputStream(Files.newInputStream(f.toPath()))) {
            root = read(gz);
        } catch (IOException e) {
            return "Could not read " + name + "'s player file: " + e.getMessage();
        }
        OfflineInv w = new OfflineInv(target, name, ender, f, root);
        w.fill();
        OPEN.add(target);
        viewer.openInventory(w.inv);
        return null;
    }

    static boolean isOpen(UUID target) { return OPEN.contains(target); }

    private void fill() {
        Map<String, Tag> r = map(root);
        if (!ender) {
            for (int i = 36; i < 54; i++) if (!isEquip(i)) inv.setItem(i, filler());
        }
        Tag list = r.get(ender ? "EnderItems" : "Inventory");
        if (list != null && list.value instanceof Lst l) {
            for (Tag t : l.items) {
                Map<String, Tag> item = map(t);
                Tag slotTag = item.get("Slot");
                if (slotTag == null) continue;
                int slot = ((Number) slotTag.value).intValue();
                if (slot == 150) slot = -106; // some writers expose the unsigned offhand byte
                int gui = ender ? slot : guiSlot(slot);
                if (gui < 0 || gui >= inv.getSize()) continue;
                ItemStack s = toItem(item, dataVersion);
                if (s == null) { undecodable.add(slot); blocked.add(gui); inv.setItem(gui, filler()); }
                else inv.setItem(gui, s);
            }
        }
        if (ender) return;
        Tag eq = r.get("equipment");
        for (int k = 0; k < EQUIP_SLOTS.length; k++) {
            if (eq != null && map(eq).get(EQUIP_KEYS[k]) instanceof Tag t && t.type == 10) {
                ItemStack s = toItem(map(t), dataVersion);
                if (s != null) inv.setItem(EQUIP_SLOTS[k], s);
                else { blocked.add(EQUIP_SLOTS[k]); inv.setItem(EQUIP_SLOTS[k], filler()); }
            }
        }
    }

    /** Player-file inventory slot -> window slot: 9-35 to rows 1-3, hotbar 0-8 to row 4, old armor/offhand slots to row 6. */
    private static int guiSlot(int slot) {
        if (slot >= 9 && slot <= 35) return slot - 9;
        if (slot >= 0 && slot <= 8) return 27 + slot;
        for (int k = 0; k < LEGACY_EQUIP.length; k++) if (LEGACY_EQUIP[k] == slot) return EQUIP_SLOTS[k];
        return -1;
    }

    static boolean isEquip(int gui) {
        for (int s : EQUIP_SLOTS) if (s == gui) return true;
        return false;
    }

    /** Window slots that hold nothing real (divider and spare row-6 slots): clicks there are refused. */
    boolean isFiller(int raw) {
        return blocked.contains(raw) || !ender && raw >= 36 && raw < 54 && !isEquip(raw);
    }

    boolean pending() { return beforeWindow != null; }

    /** Capture before vanilla applies an accepted edit; save next tick, or roll both sides back on failure. */
    void edited(Player viewer) {
        if (pending() || closed) return;
        beforeWindow = copy(inv.getContents());
        beforePlayer = copy(viewer.getInventory().getContents());
        beforeCursor = viewer.getItemOnCursor().clone();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.admin.OfflineInv").runTask(Eventyr.get(), () -> { if (!closed) flush(viewer); });
    }

    private static ItemStack[] copy(ItemStack[] contents) {
        ItemStack[] out = contents.clone();
        for (int i = 0; i < out.length; i++) if (out[i] != null) out[i] = out[i].clone();
        return out;
    }

    private boolean flush(Player viewer) {
        if (!pending()) return true;
        boolean ok = save(viewer);
        if (!ok) {
            inv.setContents(beforeWindow);
            viewer.getInventory().setContents(beforePlayer);
            viewer.setItemOnCursor(beforeCursor);
        }
        beforeWindow = beforePlayer = null;
        beforeCursor = null;
        if (ok) { dk.ondskabensherre.eventyr.mythic.MythicModule.checkInventory(viewer); viewer.saveData(); }
        if (!ok && !closed) viewer.closeInventory();
        return ok;
    }

    void close(Player viewer) {
        if (closed) return;
        closed = true;
        flush(viewer);
        OPEN.remove(target);
    }

    private static ItemStack filler() {
        ItemStack s = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        s.editMeta(m -> m.customName(Component.text(" ")));
        return s;
    }

    /** Writes an accepted edit into the player file; caller rolls both sides back on failure. */
    private boolean save(Player viewer) {
        if (Bukkit.getPlayer(target) != null) {
            viewer.sendMessage(Component.text(targetName + " came online while the window was open, so nothing was saved (their live inventory wins). Use /invsee again.", NamedTextColor.RED));
            return false;
        }
        if (file.lastModified() != openedMtime) {
            viewer.sendMessage(Component.text(targetName + "'s player file changed while the window was open (they joined or left), so nothing was saved. Use /invsee again.", NamedTextColor.RED));
            return false;
        }
        try {
            Map<String, Tag> r = new LinkedHashMap<>(map(root));
            List<Tag> items = new ArrayList<>();
            // keep entries this window could not show, so nothing is lost
            Tag oldList = r.get(ender ? "EnderItems" : "Inventory");
            if (oldList != null && oldList.value instanceof Lst l) {
                for (Tag t : l.items) {
                    Tag slotTag = map(t).get("Slot");
                    int slot = slotTag == null ? -999 : ((Number) slotTag.value).intValue();
                    if (slot == 150) slot = -106;
                    boolean shown = ender ? slot >= 0 && slot < 27 : guiSlot(slot) >= 0;
                    if (!shown || undecodable.contains(slot)) items.add(t);
                }
            }
            int count = ender ? 27 : 36;
            for (int slot = 0; slot < count; slot++) {
                if (undecodable.contains(slot)) continue;
                ItemStack s = inv.getItem(ender ? slot : guiSlot(slot));
                if (s == null || s.isEmpty()) continue;
                Map<String, Tag> m = toNbt(s);
                m.put("Slot", new Tag(1, (byte) slot));
                items.add(new Tag(10, m));
            }
            r.put(ender ? "EnderItems" : "Inventory", new Tag(9, new Lst(10, items)));
            if (!ender && (r.containsKey("equipment") || dataVersion >= Bukkit.getUnsafe().getDataVersion())) {
                Map<String, Tag> eq = r.get("equipment") != null ? new LinkedHashMap<>(map(r.get("equipment"))) : new LinkedHashMap<>();
                for (int k = 0; k < EQUIP_SLOTS.length; k++) {
                    if (blocked.contains(EQUIP_SLOTS[k])) continue;
                    ItemStack s = inv.getItem(EQUIP_SLOTS[k]);
                    if (s == null || s.isEmpty()) eq.remove(EQUIP_KEYS[k]);
                    else eq.put(EQUIP_KEYS[k], new Tag(10, toNbt(s)));
                }
                r.put("equipment", new Tag(10, eq));
            } else if (!ender) {
                // Old player files must keep their old armor/offhand slots for the server's data fixer.
                for (int k = 0; k < EQUIP_SLOTS.length; k++) {
                    if (blocked.contains(EQUIP_SLOTS[k])) continue;
                    ItemStack stack = inv.getItem(EQUIP_SLOTS[k]);
                    if (stack == null || stack.isEmpty()) continue;
                    Map<String, Tag> item = toNbt(stack);
                    item.put("Slot", new Tag(1, (byte) LEGACY_EQUIP[k]));
                    items.add(new Tag(10, item));
                }
            }
            File bak = new File(file.getParentFile(), file.getName() + ".invsee-bak");
            Files.copy(file.toPath(), bak.toPath(), StandardCopyOption.REPLACE_EXISTING);
            File tmp = new File(file.getParentFile(), file.getName() + ".invsee-tmp");
            try (GZIPOutputStream gz = new GZIPOutputStream(Files.newOutputStream(tmp.toPath()))) {
                write(gz, new Tag(10, r));
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            root = new Tag(10, r);
            openedMtime = file.lastModified();
            viewer.sendActionBar(Component.text("Saved " + targetName + "'s " + (ender ? "ender chest." : "inventory."), NamedTextColor.GREEN));
            return true;
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.WARNING, "invsee: saving " + targetName + "'s file failed", e);
            viewer.sendMessage(Component.text("Saving " + targetName + "'s inventory failed; the file was not changed.", NamedTextColor.RED));
            return false;
        }
    }
}
