package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import static org.bukkit.Material.*;

/** Four dedicated fighter courts with continuous foundations and peripheral architecture. */
final class ReserveCourts {
    private ReserveCourts() {}
    static void oak(Builder b, int x, int y, int z, int reach) { build(b,x,y,z,reach,0); }
    static void tribunal(Builder b, int x, int y, int z, int reach) { build(b,x,y,z,reach,1); }
    static void cloister(Builder b, int x, int y, int z, int reach) { build(b,x,y,z,reach,2); }
    static void belfry(Builder b, int x, int y, int z, int reach) { build(b,x,y,z,reach,3); }

    private static void build(Builder b, int x, int y, int z, int reach, int kind) {
        Plot p = new Plot(b,x,y,z,b.r.nextInt(4));
        int radius = Math.min(21, reach-1);
        Material stone = new Material[]{MOSSY_STONE_BRICKS,POLISHED_BLACKSTONE_BRICKS,END_STONE_BRICKS,DARK_PRISMARINE}[kind];
        Material trim = new Material[]{STRIPPED_DARK_OAK_LOG,CHISELED_POLISHED_BLACKSTONE,PURPUR_BLOCK,PRISMARINE_BRICKS}[kind];
        for (int u=-radius;u<=radius;u++) for (int v=-radius;v<=radius;v++) {
            double distance=Math.hypot(u,v);
            if(distance>radius) continue;
            p.set(u,-2,v,stone); p.set(u,-1,v,stone);
            p.set(u,0,v,Math.abs(distance-15)<.4?trim:stone);
            for(int h=1;h<=10;h++) p.air(u,h,v);
            if (kind==3) {
                p.set(u,11,v,trim);
                if(distance>radius-1) for(int h=1;h<=10;h++) p.set(u,h,v,h>2&&h<8?GLASS:trim);
            } else if(distance>radius-1&&Math.abs(u)>2&&Math.abs(v)>2) p.set(u,1,v,stone);
        }
        // All ornament remains beyond the inner 16-block fighting disk.
        for(int s:new int[]{-1,1}) {
            if(kind==0) {
                p.box(s*17,1,-10,s*17,9,-10,DARK_OAK_LOG);
                for(int k=0;k<6;k++) p.box(s*(17-k),9+k/2,-10,s*(17-k),10+k/2,-9,STRIPPED_DARK_OAK_LOG);
                p.box(s*17,10,-12,s*17,11,-8,MOSS_BLOCK);
            } else if(kind==1) {
                p.box(s*16,1,-12,s*16,10,-12,trim);
                p.box(s*16,10,-12,s*5,10,-12,trim);
                for(int k=0;k<5;k++) p.set(s*12,9-k,-12,IRON_CHAIN);
                p.box(s*10,3,-17,s*13,4,-15,GILDED_BLACKSTONE);
            } else if(kind==2) {
                p.box(s*16,1,-12,s*16,9,-12,PURPUR_PILLAR);
                for(int k=0;k<8;k++) p.box(s*(16-k),9+k/3,-12,s*(16-k),10+k/3,-12,trim);
                p.box(s*17,1,8,s*17,7,8,trim);
                p.set(s*17,8,8,END_ROD);
            } else {
                p.box(s*17,1,-8,s*17,9,-8,trim);
                p.box(s*17,9,-8,s*17,10,8,COPPER_BLOCK);
                for(int k=0;k<4;k++) p.set(s*17,8-k,-6,IRON_CHAIN);
                p.box(s*17-1,3,-7,s*17+1,4,-5,CUT_COPPER);
                p.set(s*17,0,0,SEA_LANTERN);
            }
        }
        if(kind==3) {
            // Sealed access shaft rises ABOVE the sea. Opening its hatch cannot admit ocean source blocks.
            int top=Math.max(12,Sites.SEA_LEVEL-y+3);
            for(int h=1;h<=top;h++) {
                p.air(0,h,18);p.set(0,h,19,trim);
                if(h>=11) for(int[] side:new int[][]{{-1,18},{1,18},{0,17}}) p.set(side[0],h,side[1],trim);
                Generators.ladder(b,p.x(0,18),y+h,p.z(0,18),p.f(BlockFace.NORTH));
            }
            for(int u=-1;u<=1;u++)for(int v=17;v<=19;v++)p.set(u,top+1,v,trim);
            p.trapdoor(0,top+1,18,OAK_TRAPDOOR,BlockFace.NORTH,true,false);
        }
        b.altar(x,y,z);
        p.chest(-8,1,16,BlockFace.NORTH); p.chest(8,1,16,BlockFace.NORTH);
    }
}
