package dk.ondskabensherre.eventyr.structure;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import static org.bukkit.Material.*;

/** Small authored expeditions. Static, escapable snares; no controllers, permanent display rigs or ticking tasks. */
final class ExpeditionSites {
    private ExpeditionSites() {}

    private static Plot base(Builder b, int x, int y, int z, int reach, int radius, Material floor, int height) {
        Plot p = new Plot(b, x, y, z, b.r.nextInt(4));
        int r = Math.min(radius, reach - 1);
        for (int u=-r;u<=r;u++) for (int v=-r;v<=r;v++) {
            p.footing(u,v,floor,b.p.foundation);
            p.clearColumn(u,v,1,height);
            if ((Math.abs(u)==r || Math.abs(v)==r) && Math.abs(u)>2 && Math.abs(v)>2) p.set(u,1,v,b.p.wall);
        }
        return p;
    }

    private static void arch(Plot p, int v, int width, int h, Material stone, Material light) {
        for(int side:new int[]{-1,1}) p.box(side*width,1,v,side*width,h-1,v,stone);
        p.box(-width+1,h,v,width-1,h,v,stone);
        for(int side:new int[]{-1,1}) p.set(side*(width-1),h-1,v,light);
    }

    /** The visible shortcut is webbed; broad side aisles remain safe in both directions. Never a sealed puzzle. */
    private static void snare(Plot p, int v, Material trim) {
        p.box(-1,-1,v,1,-1,v+1,trim);
        p.box(-1,0,v,1,0,v+1,COBWEB);
        for(int side:new int[]{-1,1}) {
            p.set(side*2,0,v,trim);
            p.lantern(side*2,1,v-1,LANTERN,false);
            for(int z=v-2;z<=v+3;z++) p.set(side*4,0,z,trim);
        }
    }

    private static void treasury(Plot p, int v, Material stone, Material stair) {
        p.box(-4,1,v,4,1,v+3,stone);
        for(int u=-3;u<=3;u++) p.stairs(u,1,v-1,stair,BlockFace.SOUTH,false);
        p.chest(-3,2,v+1,BlockFace.NORTH);
        p.chest(3,2,v+1,BlockFace.NORTH);
        // Always last: StructureModule reserves this slot for the site's themed guardian.
        p.spawn(0,2,v+1);
    }

    static void chapel(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,12,MOSSY_STONE_BRICKS,12);
        for(int v=-8;v<=6;v+=4) {
            arch(p,v,7,v==4?7:8,STONE_BRICKS,MOSS_BLOCK);
            for(int side:new int[]{-1,1}) {
                p.box(side*10,1,v,side*10,3,v+2,MOSSY_STONE_BRICKS);
                p.leaves(side*10,4,v,OAK_LEAVES);
                p.set(side*5,1,v,OAK_SLAB);
            }
        }
        p.box(-4,1,-10,-2,2,-9,WAXED_OXIDIZED_COPPER);
        p.bell(-3,3,-10,BlockFace.NORTH);
        snare(p,-1,MOSS_BLOCK);
        p.spawn(-8,1,0);
        treasury(p,8,ROOTED_DIRT,MOSSY_STONE_BRICK_STAIRS);
        p.lectern(0,2,11,BlockFace.NORTH);
    }

    static void crypt(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,12,SMOOTH_SANDSTONE,9);
        for(int side:new int[]{-1,1}) for(int v=-7;v<=5;v+=4) {
            p.box(side*7-1,1,v,side*7+1,2,v+2,CUT_SANDSTONE);
            p.set(side*7,3,v+1,CHISELED_SANDSTONE);
            p.candles(side*7,4,v+1,YELLOW_CANDLE,2);
        }
        for(int v=-10;v<=10;v+=5) arch(p,v,10,6,CUT_SANDSTONE,SHROOMLIGHT);
        snare(p,-2,ORANGE_TERRACOTTA);
        p.spawn(-4,1,2);
        treasury(p,8,CHISELED_SANDSTONE,SMOOTH_SANDSTONE_STAIRS);
        p.lectern(0,2,11,BlockFace.NORTH);
        exit(b,p);
    }

    static void shrine(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,12,PACKED_MUD,12);
        // Contained reed basins beside a dry raised boardwalk; no submerged compulsory route.
        for(int side:new int[]{-1,1}) {
            p.box(side<0?-10:6,0,-5,side<0?-6:10,0,6,WATER);
            for(int v=-4;v<=5;v+=3) p.set(side*8,1,v,MANGROVE_ROOTS);
            p.box(side*11,1,-7,side*11,5,8,MANGROVE_LOG);
        }
        for(int v=-10;v<=10;v++) for(int u=-4;u<=4;u++) p.set(u,0,v,MANGROVE_PLANKS);
        arch(p,7,6,9,MUD_BRICKS,OCHRE_FROGLIGHT);
        p.box(-3,8,7,3,9,7,ORANGE_STAINED_GLASS);
        snare(p,-1,MOSSY_STONE_BRICKS);
        p.spawn(-3,1,3);
        treasury(p,8,MUD_BRICKS,MUD_BRICK_STAIRS);
        p.lectern(0,2,11,BlockFace.NORTH);
    }

    static void tower(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,12,QUARTZ_BRICKS,18);
        for(int v=-8;v<=8;v+=4) {
            arch(p,v,9,8,QUARTZ_PILLAR,AMETHYST_BLOCK);
            for(int side:new int[]{-1,1}) p.box(side*6,1,v,side*6,3,v+2,BOOKSHELF);
        }
        snare(p,-2,PURPLE_TERRACOTTA);
        // A broad stair reaches the terrace; the center and both reading aisles stay open.
        for(int h=1;h<=5;h++) for(int u=-2;u<=2;u++) p.stairs(u,h,-11+h,QUARTZ_STAIRS,BlockFace.SOUTH,false);
        p.box(-3,5,-5,3,5,-2,SMOOTH_QUARTZ);
        p.box(-2,6,-4,2,6,-4,CHISELED_QUARTZ_BLOCK);
        for(int u=-5;u<=5;u++) {
            int h=12-Math.abs(u)/2;
            p.set(u,h,0,AMETHYST_BLOCK);
            p.set(u,10+Math.abs(u)/2,0,LIGHT_BLUE_STAINED_GLASS);
        }
        p.spawn(-4,1,4);
        treasury(p,8,SMOOTH_QUARTZ,QUARTZ_STAIRS);
        p.lectern(0,2,11,BlockFace.NORTH);
        // Retain the tower silhouette: a climbable corner observatory over the reading courts.
        for(int u=-11;u<=-7;u++) for(int v=-9;v<=-5;v++) for(int h=1;h<=16;h++) {
            boolean edge=u==-11||u==-7||v==-9||v==-5;
            boolean slit=(u==-9||v==-7) && h%4>=2 && h<=14 && !(u==-11&&v==-7);
            if(edge && !slit) p.set(u,h,v,h%4==0?CHISELED_QUARTZ_BLOCK:QUARTZ_BRICKS);
        }
        p.clear(-10,1,-8,-8,17,-6);
        p.clear(-9,1,-5,-9,3,-5);
        for(int h=4;h<=16;h+=4) p.box(-9,h,-8,-8,h,-6,SMOOTH_QUARTZ);
        for(int h=1;h<=16;h++) p.ladder(-10,h,-7,BlockFace.EAST);
        for(int u:new int[]{-11,-7}) for(int v:new int[]{-9,-5}) p.set(u,17,v,AMETHYST_BLOCK);
        p.banner(-8,11,-4,BLUE_WALL_BANNER,BlockFace.SOUTH);
    }

    static void archive(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,12,SMOOTH_QUARTZ,10);
        for(int u:new int[]{-8,0,8}) {
            for(int v=-7;v<=5;v+=4) {
                p.box(u-1,1,v,u+1,4,v+1,CHISELED_QUARTZ_BLOCK);
                p.set(u,3,v-1,COPPER_BULB);
            }
        }
        p.box(-1,1,0,1,3,1,LIGHT_BLUE_STAINED_GLASS);
        p.set(0,4,0,SEA_LANTERN);
        for(int v=-8;v<=7;v++) for(int side:new int[]{-1,1}) p.set(side*4,0,v,CYAN_TERRACOTTA);
        snare(p,-3,CYAN_TERRACOTTA);
        p.spawn(-4,1,3);
        treasury(p,8,SMOOTH_QUARTZ,QUARTZ_STAIRS);
        p.lectern(0,2,11,BlockFace.NORTH);
        exit(b,p);
    }

    /** A dry ladder shaft with the existing surface marker, outside the encounter lanes. */
    private static void exit(Builder b,Plot p) {
        Generators.shaft(b,p.x(-10,-8),p.y+1,p.z(-10,-8));
    }

    static void rest(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,9,COBBLESTONE,10);
        arch(p,-6,5,5,STRIPPED_OAK_LOG,SHROOMLIGHT);
        for(int side:new int[]{-1,1}) {
            p.box(side*7,1,-3,side*7,4,6,OAK_PLANKS);
            p.box(side*6,4,-3,side*6,4,6,OAK_SLAB);
            p.set(side*5,1,1,CRAFTING_TABLE);
        }
        p.box(-3,1,7,3,3,7,MOSSY_COBBLESTONE);
        p.chest(0,1,6,BlockFace.NORTH);p.spawn(0,1,4);
        p.lantern(0,4,7,LANTERN,false);
    }

    static void observatory(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,16,SMOOTH_QUARTZ,19);
        for(int h=1;h<=4;h++) for(int u=-3;u<=3;u++) {
            p.box(u,1,-11+h,u,h,-11+h,QUARTZ_BRICKS);
            p.stairs(u,h,-11+h,QUARTZ_STAIRS,BlockFace.SOUTH,false);
        }
        p.box(-10,4,-6,10,4,11,QUARTZ_BRICKS);
        for(int side:new int[]{-1,1}) {
            p.box(side*11,1,-6,side*11,7,11,QUARTZ_PILLAR);
            for(int v=-5;v<=10;v+=5) p.lantern(side*10,5,v,SOUL_LANTERN,false);
        }
        for(int u=-6;u<=6;u++) {
            int curve=(int)Math.round(6*Math.sqrt(1-u*u/36.0));
            p.set(u,12+curve,3,AMETHYST_BLOCK);
            p.set(u,12-curve,3,LIGHT_BLUE_STAINED_GLASS);
        }
        p.set(0,5,3,QUARTZ_PILLAR);
        p.box(-3,5,8,3,6,11,SMOOTH_QUARTZ);
        for(int u=-3;u<=3;u++) p.stairs(u,5,7,QUARTZ_STAIRS,BlockFace.SOUTH,false);
        p.chest(-2,7,10,BlockFace.NORTH);p.chest(2,7,10,BlockFace.NORTH);
        p.spawn(0,7,10);
    }

    static void waystation(Builder b,int x,int y,int z,int reach) {
        Plot p=base(b,x,y,z,reach,14,END_STONE_BRICKS,16);
        for(int side:new int[]{-1,1}) {
            p.box(side*11,1,-9,side*11,5,10,PURPUR_PILLAR);
            p.box(side<0?-12:8,5,-9,side<0?-8:12,5,10,PURPUR_SLAB);
            for(int v=-8;v<=8;v+=4) { p.set(side*9,1,v,CHORUS_FLOWER);p.set(side*11,6,v,END_ROD); }
        }
        for(int v=-9;v<=9;v+=9) arch(p,v,7,10,PURPUR_BLOCK,END_ROD);
        snare(p,-1,PURPUR_BLOCK);
        p.spawn(-4,1,4);
        treasury(p,10,PURPUR_BLOCK,PURPUR_STAIRS);
    }
}
