package dk.ondskabensherre.eventyr.admin;

import java.io.IOException;
import java.io.DataInputStream;
import java.io.InputStream;
import java.io.BufferedInputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.HashMap;
import java.util.zip.GZIPInputStream;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;

/** Confirms transaction markers in the saved player record, using the offline-inventory file lookup.
 * saveData() is void and storage failures may be logged internally instead of thrown to the caller. */
public final class PlayerCommit {
    private PlayerCommit() {}

    public static void save(Player player, Map<NamespacedKey, ?> expected) throws IOException {
        long start = System.nanoTime();
        try { player.saveData(); }
        finally { dk.ondskabensherre.eventyr.Perf.counter("io/PlayerCommit/saveData").add(System.nanoTime() - start); }
        var path = OfflineInv.fileOf(player.getUniqueId()).toPath();
        start = System.nanoTime();
        try (var stream = new GZIPInputStream(Files.newInputStream(path))) { verify(stream, expected); }
        finally { dk.ondskabensherre.eventyr.Perf.counter("io/PlayerCommit/verify").add(System.nanoTime() - start); }
        // Force the verified player record before its inventory delivery receipt can be acknowledged.
        start = System.nanoTime();
        try (var channel = FileChannel.open(path, StandardOpenOption.WRITE)) { channel.force(true); }
        finally { dk.ondskabensherre.eventyr.Perf.counter("io/PlayerCommit/force").add(System.nanoTime() - start); }
    }

    /** Streaming read-back: validate the whole NBT/gzip, retaining only the expected transaction markers.
     * Inventory, ender chest and mod payloads are skipped without constructing their object graphs. */
    static void verify(InputStream raw, Map<NamespacedKey, ?> expected) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 16 * 1024));
        if (in.readUnsignedByte() != 10) throw new IOException("not an NBT compound");
        in.readUTF();
        Map<String, Object> wanted = new HashMap<>();
        expected.forEach((key, value) -> wanted.put(key.toString(), value));
        Map<String, Object> saved = new HashMap<>();
        boolean found = false;
        for (int type; (type = in.readUnsignedByte()) != 0;) {
            String name = in.readUTF();
            if (name.equals("BukkitValues") && type == 10) {
                found = true;
                saved.clear();
                for (int t; (t = in.readUnsignedByte()) != 0;) {
                    String key = in.readUTF();
                    if (wanted.containsKey(key) && (t >= 1 && t <= 6 || t == 8)) {
                        Object value = switch (t) {
                            case 1 -> in.readByte(); case 2 -> in.readShort(); case 3 -> in.readInt();
                            case 4 -> in.readLong(); case 5 -> in.readFloat(); case 6 -> in.readDouble();
                            default -> in.readUTF();
                        };
                        saved.put(key, value);
                    } else { saved.remove(key); skip(in, t, 2); }
                }
            } else {
                if (name.equals("BukkitValues")) { found = false; saved.clear(); }
                skip(in, type, 1);
            }
        }
        // Consume the gzip trailer too: a truncated/corrupt compressed file must fail closed.
        byte[] tail = new byte[1024];
        while (in.read(tail) != -1) { }
        if (!found) throw new IOException("Player transaction markers absent on disk");
        for (var e : wanted.entrySet()) if (!e.getValue().equals(saved.get(e.getKey())))
            throw new IOException("Player transaction marker not saved: " + e.getKey());
    }

    private static int length(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > 1_048_576) throw new IOException("invalid NBT length " + n);
        return n;
    }

    private static void skip(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 64) throw new IOException("NBT nesting is too deep");
        switch (type) {
            case 1 -> in.skipNBytes(1); case 2 -> in.skipNBytes(2);
            case 3, 5 -> in.skipNBytes(4); case 4, 6 -> in.skipNBytes(8);
            case 7 -> in.skipNBytes(length(in));
            case 8 -> in.skipNBytes(in.readUnsignedShort());
            case 9 -> {
                int t = in.readUnsignedByte(), n = length(in);
                if (n > 0 && (t < 1 || t > 12)) throw new IOException("invalid NBT list type " + t);
                for (int i = 0; i < n; i++) skip(in, t, depth + 1);
            }
            case 10 -> {
                for (int t; (t = in.readUnsignedByte()) != 0;) {
                    in.skipNBytes(in.readUnsignedShort());
                    skip(in, t, depth + 1);
                }
            }
            case 11 -> in.skipNBytes(4L * length(in));
            case 12 -> in.skipNBytes(8L * length(in));
            default -> throw new IOException("bad NBT tag type " + type);
        }
    }
}
