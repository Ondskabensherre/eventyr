package dk.ondskabensherre.eventyr.structure;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.generator.BlockPopulator;
import org.bukkit.generator.LimitedRegion;
import org.bukkit.generator.WorldInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.logging.Level;

/**
 * Rolls content structures on freshly generated chunks (off the main thread). A structure is centered on the chunk
 * and drawn into the populator's {@link LimitedRegion}; chests, lecterns and altars are finished later by the module
 * once the chunks are loaded.
 */
final class StructurePopulator extends BlockPopulator {

    private final StructureModule module;
    private volatile boolean warned;

    StructurePopulator(StructureModule module) {
        this.module = module;
    }

    @Override
    public void populate(WorldInfo info, Random random, int chunkX, int chunkZ, LimitedRegion region) {
        try {
            run(info, random, chunkX, chunkZ, region);
        } catch (Throwable t) {
            if (warned) return;
            warned = true;
            Eventyr.get().getLogger().log(Level.WARNING, "Structure generation failed at chunk " + chunkX + "," + chunkZ, t);
        }
    }

    private void run(WorldInfo info, Random random, int chunkX, int chunkZ, LimitedRegion region) {
        String dim = StructureModule.dimension(info.getEnvironment());
        List<StructureDef> defs = module.defsFor(dim);
        if (defs.isEmpty()) return;
        long seed = info.getSeed() ^ (chunkX * 341873128712L + chunkZ * 132897987541L);
        List<StructureDef> hits = new ArrayList<>(2);
        for (StructureDef d : defs) {
            Random roll = new Random(seed ^ ((long) d.id.hashCode() << 20));
            if (roll.nextInt(Math.max(150, d.rarity)) == 0) hits.add(d);
        }
        if (hits.isEmpty()) return;
        Collections.shuffle(hits, random);
        Canvas canvas = Canvas.of(region, info.getMinHeight(), info.getMaxHeight());
        int reach = canvas.reach();
        int cx = (chunkX << 4) + 8, cz = (chunkZ << 4) + 8;
        double border = module.border(dim);
        if (Math.abs(cx) + reach > border - 8 || Math.abs(cz) + reach > border - 8) return;
        // a structure reaches into neighbour chunks: keep clear of the Colosseum (pure shape math, safe off-thread)
        org.bukkit.World bw = org.bukkit.Bukkit.getWorld(info.getName());
        if (bw != null) {
            for (int dx = -reach; dx <= reach; dx += reach) {
                for (int dz = -reach; dz <= reach; dz += reach) {
                    if (dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protects(new org.bukkit.Location(bw, cx + dx, Sites.SEA_LEVEL, cz + dz))) return;
                }
            }
        }
        for (StructureDef def : hits) {
            PlacementStore.Reservation res = module.store().reserve(def, info.getName(), cx, cz, reach);
            if (res == null) continue;
            Placement p = null;
            try {
                p = module.build(canvas, def, info.getName(), cx, cz, random, dim, null);
            } finally {
                if (p == null) module.store().release(res);
            }
            if (p != null) {
                module.store().add(p, res);
                return;
            }
        }
    }
}
