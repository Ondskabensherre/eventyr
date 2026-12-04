package dk.ondskabensherre.eventyr.cooking;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Lightable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cooking Pot blocks: a vanilla campfire carrying a PDC marker, with an ItemDisplay of the hanging pot on top. The
 * marker lives in the block entity, so pots survive restarts; the displays are not persistent and are rebuilt for
 * loaded chunks (chunk load, a 1 s check of the known pots) and removed on unload and shutdown.
 */
final class Pots {

    static final NamespacedKey MARK = Keys.key("cooking_pot");
    private static final NamespacedKey DISPLAY_TAG = Keys.key("pot_display");

    private record Spot(UUID world, int x, int y, int z) {
        static Spot of(Block b) {
            return new Spot(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        }

        Block block() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : w.getBlockAt(x, y, z);
        }
    }

    private final CookingModule module;
    private final Map<Spot, UUID> pots = new HashMap<>();
    private final Set<UUID> temporary = new HashSet<>();

    Pots(CookingModule module) {
        this.module = module;
    }

    // ------------------------------------------------------------------ queries

    boolean isPot(Block b) {
        return b != null && b.getType() == Material.CAMPFIRE
                && b.getState(false) instanceof TileState ts && ts.getPersistentDataContainer().has(MARK, PersistentDataType.BYTE);
    }

    boolean lit(Block b) {
        return b.getBlockData() instanceof Lightable l && l.isLit();
    }

    // ------------------------------------------------------------------ lifecycle

    /** Marks a freshly placed campfire as a pot and puts its display up. */
    void place(Block b) {
        BlockState st = b.getState();
        if (!(st instanceof TileState ts)) return;
        ts.getPersistentDataContainer().set(MARK, PersistentDataType.BYTE, (byte) 1);
        ts.update(true, false);
        add(b);
        Location c = b.getLocation().add(0.5, 0.6, 0.5);
        b.getWorld().playSound(c, Sound.BLOCK_ANVIL_PLACE, 0.4f, 1.6f);
        b.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, c, 0, 0, 0.05, 0, 1);
    }

    /** A pot block was destroyed: take its display down. */
    void remove(Block b) {
        UUID id = pots.remove(Spot.of(b));
        discard(id);
    }

    private void add(Block b) {
        Spot s = Spot.of(b);
        pots.put(s, spawn(b).getUniqueId());
    }

    void scanLoaded() {
        for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) scan(c);
    }

    /** Registers the pots of a chunk that just loaded. */
    void scan(Chunk chunk) {
        for (BlockState st : chunk.getTileEntities(b -> b.getType() == Material.CAMPFIRE, false)) {
            if (st instanceof TileState ts && ts.getPersistentDataContainer().has(MARK, PersistentDataType.BYTE)) {
                Spot s = Spot.of(st.getBlock());
                if (!pots.containsKey(s)) add(st.getBlock());
            }
        }
    }

    /** Forgets the displays of a chunk that unloads (they are not persistent and go with it). */
    void unload(Chunk chunk) {
        Iterator<Map.Entry<Spot, UUID>> it = pots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Spot, UUID> e = it.next();
            Spot s = e.getKey();
            if (!s.world().equals(chunk.getWorld().getUID()) || (s.x() >> 4) != chunk.getX() || (s.z() >> 4) != chunk.getZ()) continue;
            discard(e.getValue());
            it.remove();
        }
    }

    /** Once a second: drop pots whose block is gone, bring back missing displays. */
    void maintain() {
        Iterator<Map.Entry<Spot, UUID>> it = pots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Spot, UUID> e = it.next();
            Spot s = e.getKey();
            World w = Bukkit.getWorld(s.world());
            if (w == null || !w.isChunkLoaded(s.x() >> 4, s.z() >> 4)) continue;
            Block b = s.block();
            if (!isPot(b)) {
                discard(e.getValue());
                it.remove();
                continue;
            }
            Entity d = e.getValue() == null ? null : Bukkit.getEntity(e.getValue());
            if (d == null || !d.isValid()) e.setValue(spawn(b).getUniqueId());
        }
    }

    void shutdown() {
        for (UUID id : pots.values()) discard(id);
        pots.clear();
        for (UUID id : new ArrayList<>(temporary)) discard(id);
        temporary.clear();
    }

    private void discard(UUID id) {
        if (id == null) return;
        Entity e = Bukkit.getEntity(id);
        if (e != null) e.remove();
    }

    // ------------------------------------------------------------------ display

    private ItemDisplay spawn(Block b) {
        Location at = b.getLocation().add(0.5, 0.9375, 0.5);
        return b.getWorld().spawn(at, ItemDisplay.class, d -> {
            ItemStack item = ItemStack.of(Material.PAPER);
            item.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "meal_cooking_pot"));
            d.setItemStack(item);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setPersistent(false);
            d.setInvulnerable(true);
            d.setViewRange(0.6f);
            d.getPersistentDataContainer().set(DISPLAY_TAG, PersistentDataType.BYTE, (byte) 1);
        });
    }

    private ItemDisplay display(Block b) {
        UUID id = pots.get(Spot.of(b));
        Entity e = id == null ? null : Bukkit.getEntity(id);
        return e instanceof ItemDisplay d ? d : null;
    }

    /** A short bounce of the pot while it cooks. */
    void pulse(Block b) {
        ItemDisplay d = display(b);
        if (d == null) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(4);
        d.setTransformation(scale(1.08f, 0));
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.Pots").runTaskLater(module.plugin(), () -> {
            if (d.isValid()) {
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(4);
                d.setTransformation(scale(1f, 0));
            }
        }, 4L);
    }

    /** The finished dish rises out of the pot for a moment. */
    void reveal(Block b, ItemStack dish) {
        Location at = b.getLocation().add(0.5, 1.0, 0.5);
        ItemDisplay d = b.getWorld().spawn(at, ItemDisplay.class, e -> {
            e.setItemStack(dish);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            e.setPersistent(false);
            e.setInvulnerable(true);
            e.setTransformation(scale(0.6f, 0));
            e.setViewRange(0.6f);
        });
        temporary.add(d.getUniqueId());
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.Pots").runTaskLater(module.plugin(), () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(24);
            d.setTransformation(scale(1.5f, 0.7f));
        }, 1L);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.Pots").runTaskLater(module.plugin(), () -> {
            temporary.remove(d.getUniqueId());
            if (d.isValid()) {
                d.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, d.getLocation().add(0, 0.7, 0), 6, 0.2, 0.2, 0.2, 0);
                d.remove();
            }
        }, 34L);
    }

    private static Transformation scale(float s, float lift) {
        return new Transformation(new Vector3f(0, lift, 0), new Quaternionf(), new Vector3f(s, s, s), new Quaternionf());
    }

    // ------------------------------------------------------------------ drops

    /** What a broken pot gives back, for survival players. */
    void drop(Block b, Player breaker) {
        if (breaker != null && breaker.getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.6, 0.5), module.meals().buildPot());
    }

    /** All pot blocks of a list (explosion or piston block lists). */
    List<Block> filterPots(List<Block> blocks) {
        List<Block> out = new ArrayList<>();
        for (Block b : blocks) if (isPot(b)) out.add(b);
        return out;
    }
}
