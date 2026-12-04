package dk.ondskabensherre.eventyr.bounty;

import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Bell;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Bounty boards in the world: a spruce post with a glowing "BOUNTIES" sign and a floating label. One appears by itself
 * next to every village bell (found the way waystones are: when a chunk with a bell loads, so villages explored before
 * this existed get one too), and players craft and place their own. Natural boards cannot be broken; a crafted one
 * only by its owner (or an admin). Stored in plugins/Eventyr/bounty_boards.yml.
 */
final class Boards {

    static final String LABEL_TAG = "eventyr_bounty_board";
    static final Material POST = Material.SPRUCE_FENCE;
    static final Material SIGN = Material.SPRUCE_SIGN;
    private static final int VILLAGE_RADIUS = 48;

    /** One board; (x, y, z) is the post, the sign stands on top. */
    record Board(String id, String world, int x, int y, int z, boolean natural, String owner, String biome) {
        Location loc() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y, z + 0.5);
        }
    }

    private final Map<String, Board> boards = new LinkedHashMap<>();
    /** "world:x:y:z" of both blocks of every board. */
    private final Map<String, Board> byBlock = new HashMap<>();
    private final Set<String> scanned = new HashSet<>();
    private final File file;
    private int counter;

    Boards(File file) {
        this.file = file;
    }

    Map<String, Board> all() {
        return boards;
    }

    Board at(Block b) {
        return byBlock.get(key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    private static String key(String w, int x, int y, int z) {
        return w + ":" + x + ":" + y + ":" + z;
    }

    private void index(Board b) {
        byBlock.put(key(b.world(), b.x(), b.y(), b.z()), b);
        byBlock.put(key(b.world(), b.x(), b.y() + 1, b.z()), b);
    }

    // ------------------------------------------------------------------ storage

    void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        boards.clear();
        byBlock.clear();
        ConfigurationSection sec = y.getConfigurationSection("boards");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection s = sec.getConfigurationSection(id);
                if (s == null) continue;
                Board b = new Board(id, s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        s.getBoolean("natural"), s.getString("owner", ""), s.getString("biome", "minecraft:plains"));
                boards.put(id, b);
                index(b);
            }
        }
        scanned.clear();
        scanned.addAll(y.getStringList("scanned"));
        counter = y.getInt("counter", boards.size());
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Board b : boards.values()) {
            String k = "boards." + b.id();
            y.set(k + ".world", b.world());
            y.set(k + ".x", b.x());
            y.set(k + ".y", b.y());
            y.set(k + ".z", b.z());
            y.set(k + ".natural", b.natural());
            y.set(k + ".owner", b.owner());
            y.set(k + ".biome", b.biome());
        }
        y.set("scanned", new ArrayList<>(scanned));
        y.set("counter", counter);
        try {
            y.save(file);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save bounty_boards.yml", e);
        }
    }

    // ------------------------------------------------------------------ building

    /** Builds a board on {@code spot} (post there, sign above) with the sign facing {@code face}. */
    Board create(Location spot, BlockFace face, boolean natural, String owner) {
        Block post = spot.getBlock();
        post.setType(POST, false);
        Block top = post.getRelative(BlockFace.UP);
        top.setType(SIGN, false);
        if (top.getBlockData() instanceof Rotatable r) {
            r.setRotation(face);
            top.setBlockData(r, false);
        }
        if (top.getState(false) instanceof Sign sign) {
            for (Side side : Side.values()) {
                SignSide s = sign.getSide(side);
                s.line(0, Component.empty());
                s.line(1, Component.text("✦ BOUNTIES ✦"));
                s.line(2, Component.text("Right-click"));
                s.line(3, Component.text("for work"));
                s.setColor(DyeColor.YELLOW);
                s.setGlowingText(true);
            }
            sign.setWaxed(true);
            sign.update(true, false);
        }
        String biome = post.getBiome().getKey().toString();
        Board b = new Board("b" + (++counter), post.getWorld().getName(), post.getX(), post.getY(), post.getZ(),
                natural, owner == null ? "" : owner, biome);
        boards.put(b.id(), b);
        index(b);
        label(b);
        save();
        return b;
    }

    void label(Board b) {
        Location l = b.loc();
        if (l == null) return;
        Location at = l.clone().add(0, 2.35, 0);
        for (var e : l.getWorld().getNearbyEntities(at, 0.6, 0.6, 0.6, x -> x instanceof TextDisplay && x.getScoreboardTags().contains(LABEL_TAG))) e.remove();
        l.getWorld().spawn(at, TextDisplay.class, t -> {
            t.text(Component.text("✦ Bounty Board ✦", TextColor.color(0xFFC94A)));
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setPersistent(true);
            t.setViewRange(0.5f);
            t.addScoreboardTag(LABEL_TAG);
            t.setBackgroundColor(org.bukkit.Color.fromARGB(90, 0, 0, 0));
        });
    }

    /** Removes a board's blocks, label and record. */
    void remove(Board b) {
        boards.remove(b.id());
        byBlock.values().removeIf(x -> x.id().equals(b.id()));
        Location l = b.loc();
        if (l != null) {
            Block post = l.getBlock();
            Block top = post.getRelative(BlockFace.UP);
            if (top.getType() == SIGN) top.setType(Material.AIR, false);
            if (post.getType() == POST) post.setType(Material.AIR, false);
            for (var e : l.getWorld().getNearbyEntities(l.clone().add(0, 2.35, 0), 0.8, 0.8, 0.8, x -> x.getScoreboardTags().contains(LABEL_TAG))) e.remove();
        }
        save();
    }

    // ------------------------------------------------------------------ villages

    /** Called for every loaded chunk: a chunk with a bell and no board within 48 blocks gets one a few ticks later. */
    void scanChunk(Chunk c) {
        String key = c.getWorld().getName() + ":" + c.getX() + ":" + c.getZ();
        if (scanned.contains(key)) return;
        BlockState bell = null;
        for (BlockState s : c.getTileEntities()) if (s instanceof Bell) { bell = s; break; }
        if (bell == null) return;
        Location b = bell.getLocation();
        // a bell in a lived-in chunk or the Colosseum is most likely one a player placed: no permanent post there
        if (near(b) || c.getInhabitedTime() > 72_000L || dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protects(b)) {
            scanned.add(key);
            return;
        }
        // after the waystone module (next tick) has put its lodestone down, so the two never share a spot
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.bounty.Boards").runTaskLater(Eventyr.get(), () -> {
            if (!b.isChunkLoaded() || near(b) || scanned.contains(key)) return;
            Location spot = freeSpot(b, 5);
            if (spot == null) return;            // not marked: tried again the next time the chunk loads
            scanned.add(key);
            create(spot, facing(spot, b), true, "");
        }, 4L);
    }

    private boolean near(Location l) {
        for (Board x : boards.values()) {
            if (x.world().equals(l.getWorld().getName()) && Math.abs(x.x() - l.getBlockX()) < VILLAGE_RADIUS
                    && Math.abs(x.z() - l.getBlockZ()) < VILLAGE_RADIUS) return true;
        }
        return false;
    }

    /** The cardinal direction from {@code from} toward {@code to} (the sign's text faces it). */
    static BlockFace facing(Location from, Location to) {
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        if (Math.abs(dx) > Math.abs(dz)) return dx > 0 ? BlockFace.EAST : BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    /** Solid ground, two blocks of air, no waystone right next to it; only in loaded chunks. */
    static Location freeSpot(Location near, int dist) {
        World w = near.getWorld();
        for (int r = dist; r <= dist + 6; r++) {
            for (int[] d : new int[][]{{r, 0}, {-r, 0}, {0, r}, {0, -r}, {r, r}, {-r, -r}, {r, -r}, {-r, r}}) {
                int x = near.getBlockX() + d[0], z = near.getBlockZ() + d[1];
                if (!w.isChunkLoaded((x - 2) >> 4, (z - 2) >> 4) || !w.isChunkLoaded((x + 2) >> 4, (z + 2) >> 4)) continue;
                for (int y = near.getBlockY() + 4; y >= near.getBlockY() - 6; y--) {
                    Block b = w.getBlockAt(x, y, z);
                    Block below = b.getRelative(BlockFace.DOWN);
                    if (b.getType().isAir() && b.getRelative(BlockFace.UP).getType().isAir()
                            && below.getType().isSolid() && !below.isLiquid() && !oddGround(below.getType())
                            && !lodestoneNear(b)) {
                        return b.getLocation();
                    }
                }
            }
        }
        return null;
    }

    private static boolean lodestoneNear(Block b) {
        for (int dx = -2; dx <= 2; dx++) for (int dy = -1; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
            Material m = b.getRelative(dx, dy, dz).getType();
            if (m == Material.LODESTONE || m == Material.BELL) return true;
        }
        return false;
    }

    /** Ground a board should not stand on: leaves, fences, walls, signs, farmland. */
    private static boolean oddGround(Material m) {
        String n = m.name();
        return n.endsWith("_LEAVES") || n.endsWith("_FENCE") || n.endsWith("_WALL") || n.endsWith("_SIGN")
                || m == Material.FARMLAND || m == Material.BELL || m == Material.LODESTONE;
    }

    List<Board> list() {
        return new ArrayList<>(boards.values());
    }
}
