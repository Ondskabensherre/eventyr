package dk.ondskabensherre.eventyr.ability.sig;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Temporary real blocks (Rime Wall ice, the mini sun's light). Only air or replaceable blocks are changed; the
 * original is snapshotted and restored on expiry, when broken (one hit, no drops), on chunk unload and on disable.
 * Pistons, explosions and endermen cannot move or keep them.
 */
final class TwoBlocks implements Listener {

    private record Change(BlockData original, Material placed) {}

    private static final Map<Block, Change> CHANGED = new LinkedHashMap<>();

    /** Places {@code data} if the block is air/replaceable and not already temporary. */
    static boolean place(Block b, BlockData data) {
        if (CHANGED.containsKey(b)) return false;
        if (!b.getType().isAir() && !b.isReplaceable()) return false;
        if (b.getY() <= b.getWorld().getMinHeight() || b.getY() >= b.getWorld().getMaxHeight() - 1) return false;
        CHANGED.put(b, new Change(b.getBlockData(), data.getMaterial()));
        b.setBlockData(data, false);
        return true;
    }

    static boolean is(Block b) {
        return CHANGED.containsKey(b);
    }

    /** Restores the original block (only if our block is still there). */
    static void restore(Block b) {
        Change c = CHANGED.remove(b);
        if (c != null && b.getType() == c.placed()) b.setBlockData(c.original(), false);
    }

    static void restoreAll() {
        for (Block b : new ArrayList<>(CHANGED.keySet())) restore(b);
        CHANGED.clear();
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDamage(BlockDamageEvent e) {
        if (is(e.getBlock()) && e.getBlock().getType() != Material.LIGHT) e.setInstaBreak(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!is(b)) return;
        e.setCancelled(true);
        Material m = b.getType();
        restore(b);
        b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 18, 0.3, 0.3, 0.3, 0, m.createBlockData());
        b.getWorld().playSound(b.getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_GLASS_BREAK, 0.8f, 1.3f);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onExplode(EntityExplodeEvent e) {
        strip(e.blockList());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onBlockExplode(BlockExplodeEvent e) {
        strip(e.blockList());
    }

    private static void strip(List<Block> list) {
        Iterator<Block> it = list.iterator();
        while (it.hasNext()) {
            Block b = it.next();
            if (is(b)) { it.remove(); restore(b); }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (is(b)) { e.setCancelled(true); return; }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (is(b)) { e.setCancelled(true); return; }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (is(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onFlow(BlockFromToEvent e) {
        if (is(e.getToBlock())) e.setCancelled(true);
    }

    @EventHandler
    public void onUnload(ChunkUnloadEvent e) {
        if (CHANGED.isEmpty()) return;
        Chunk c = e.getChunk();
        for (Block b : new ArrayList<>(CHANGED.keySet())) {
            if (b.getWorld().equals(c.getWorld()) && b.getX() >> 4 == c.getX() && b.getZ() >> 4 == c.getZ()) restore(b);
        }
    }
}
