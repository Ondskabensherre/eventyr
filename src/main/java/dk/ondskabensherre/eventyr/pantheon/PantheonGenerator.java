package dk.ondskabensherre.eventyr.pantheon;

import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.generator.*;
import java.util.*;

/** Only requested chunks are generated. Immutable plan has no world writes or pregeneration loop. */
public final class PantheonGenerator extends ChunkGenerator {
    private final Map<Long,List<PantheonPlan.Stroke>> chunks=new HashMap<>();
    public PantheonGenerator() {
        for(var s:PantheonPlan.build())for(int x=s.x()>>4;x<=s.xx()>>4;x++)for(int z=s.z()>>4;z<=s.zz()>>4;z++)
            chunks.computeIfAbsent(key(x,z),k->new ArrayList<>()).add(s);
    }
    static long key(int x,int z){return ((long)x<<32)^(z&0xffffffffL);}
    @Override public Location getFixedSpawnLocation(World world,Random random){return new Location(world,.5,98,12.5);}
    @Override public void generateNoise(WorldInfo w,Random random,int cx,int cz,ChunkData data) {
        for(var s:chunks.getOrDefault(key(cx,cz),List.of())) {
            int x=Math.max(0,s.x()-cx*16),z=Math.max(0,s.z()-cz*16);
            int xx=Math.min(16,s.xx()-cx*16+1),zz=Math.min(16,s.zz()-cz*16+1);
            data.setRegion(x,s.y(),z,xx,s.yy()+1,zz,Material.valueOf(s.material()));
        }
    }
    @Override public boolean shouldGenerateNoise(){return false;}
    @Override public boolean shouldGenerateSurface(){return false;}
    @Override public boolean shouldGenerateBedrock(){return false;}
    @Override public boolean shouldGenerateCaves(){return false;}
    @Override public boolean shouldGenerateDecorations(){return false;}
    @Override public boolean shouldGenerateMobs(){return false;}
    @Override public boolean shouldGenerateStructures(){return false;}
    @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo info) {
        Biome custom=Registry.BIOME.get(NamespacedKey.fromString("eventyr:pantheon_void"));
        Biome selected=custom==null?Biome.THE_VOID:custom;
        return new BiomeProvider() {
            @Override public Biome getBiome(WorldInfo w,int x,int y,int z){return selected;}
            @Override public List<Biome> getBiomes(WorldInfo w){return List.of(selected);}
        };
    }
}
