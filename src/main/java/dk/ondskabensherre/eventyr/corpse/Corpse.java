package dk.ondskabensherre.eventyr.corpse;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * One corpse: who died, where, which items were in which slot and how much xp they had.
 * Slots 0–40 are player inventory slots (0–8 hotbar, 9–35 main, 36–39 boots..helmet, 40 off-hand);
 * slots from {@link #OVERFLOW} upward hold items that had no inventory slot (cursor, crafting grid, open
 * workstation inputs, extra death drops). There is no upper limit on overflow keys.
 */
final class Corpse {

    static final int OVERFLOW = 100;
    private static final int FORMAT = 2;

    final UUID id;
    final UUID owner;
    final String ownerName;
    final UUID killer;
    final long created;
    final String world;
    final double x, y, z;
    final float yaw;
    final Map<Integer, ItemStack> items;
    int xp;
    UUID body;
    UUID hitbox;
    /** 0 = the ghost has not defended yet, 1 = it defended while the owner was offline, 2 = owner credited. */
    int ghostState;
    /** True once the ghost was defeated; it does not come back. */
    boolean ghostLaid;

    Corpse(UUID id, UUID owner, String ownerName, UUID killer, long created, Location at, Map<Integer, ItemStack> items, int xp) {
        this(id, owner, ownerName, killer, created, at.getWorld().getName(), at.getX(), at.getY(), at.getZ(), at.getYaw(), items, xp);
    }

    private Corpse(UUID id, UUID owner, String ownerName, UUID killer, long created, String world, double x, double y,
                   double z, float yaw, Map<Integer, ItemStack> items, int xp) {
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.killer = killer;
        this.created = created;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.items = items;
        this.xp = xp;
    }

    Location location() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x, y, z, yaw, 0);
    }

    boolean isEmpty() {
        return items.isEmpty() && xp <= 0;
    }

    int itemCount() {
        int n = 0;
        for (ItemStack s : items.values()) n += s.getAmount();
        return n;
    }

    // ------------------------------------------------------------------ binary format

    byte[] toBytes() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        write(new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    static Corpse fromBytes(byte[] data) throws IOException {
        return read(new DataInputStream(new ByteArrayInputStream(data)));
    }

    /** Serialized form; item bytes come from {@link ItemStack#serializeAsBytes()} so it must be called on the main thread. */
    void write(DataOutputStream out) throws IOException {
        out.writeInt(FORMAT);
        uuid(out, id);
        uuid(out, owner);
        out.writeUTF(ownerName);
        out.writeBoolean(killer != null);
        if (killer != null) uuid(out, killer);
        out.writeLong(created);
        out.writeUTF(world);
        out.writeDouble(x);
        out.writeDouble(y);
        out.writeDouble(z);
        out.writeFloat(yaw);
        out.writeInt(xp);
        out.writeInt(ghostState);
        out.writeBoolean(body != null);
        if (body != null) uuid(out, body);
        out.writeBoolean(hitbox != null);
        if (hitbox != null) uuid(out, hitbox);
        out.writeInt(items.size());
        for (Map.Entry<Integer, ItemStack> e : items.entrySet()) {
            byte[] raw = e.getValue().serializeAsBytes();
            out.writeInt(e.getKey());
            out.writeInt(raw.length);
            out.write(raw);
        }
        out.writeBoolean(ghostLaid);
    }

    static Corpse read(DataInputStream in) throws IOException {
        int format = in.readInt();
        if (format < 1 || format > FORMAT) throw new IOException("unknown corpse format " + format);
        UUID id = uuid(in);
        UUID owner = uuid(in);
        String name = in.readUTF();
        UUID killer = in.readBoolean() ? uuid(in) : null;
        long created = in.readLong();
        String world = in.readUTF();
        double x = in.readDouble(), y = in.readDouble(), z = in.readDouble();
        float yaw = in.readFloat();
        int xp = in.readInt();
        int ghost = in.readInt();
        UUID body = in.readBoolean() ? uuid(in) : null;
        UUID hitbox = in.readBoolean() ? uuid(in) : null;
        int n = in.readInt();
        Map<Integer, ItemStack> items = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            int slot = in.readInt();
            byte[] raw = new byte[in.readInt()];
            in.readFully(raw);
            items.put(slot, ItemStack.deserializeBytes(raw));
        }
        Corpse c = new Corpse(id, owner, name, killer, created, world, x, y, z, yaw, items, xp);
        c.ghostState = ghost;
        c.body = body;
        c.hitbox = hitbox;
        c.ghostLaid = format >= 2 && in.readBoolean();
        return c;
    }

    private static void uuid(DataOutputStream out, UUID u) throws IOException {
        out.writeLong(u.getMostSignificantBits());
        out.writeLong(u.getLeastSignificantBits());
    }

    private static UUID uuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
}
