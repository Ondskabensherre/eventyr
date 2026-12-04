package dk.ondskabensherre.eventyr.pantheon;

/** White-and-gold broken mountain on district one's original reservation. All geometry is generator-owned. */
final class OlympusPlan {
    private OlympusPlan(){}
    static void build(PantheonPlan.Builder b) {
        int cx=342,cz=-111;
        // A split marble mountain, with four floating outcrops and exposed dark fault lines.
        for(int y=97;y<=129;y++) {
            int radius=70-(y-97)*4/3;
            for(int dx=-radius;dx<=radius;dx++) {
                int dz=(int)Math.sqrt(Math.max(0,radius*radius-dx*dx)),fringe=Math.floorMod(dx*19+y*23,5);
                if(dz>fringe)b.box(cx+dx,y,cz-dz+fringe,cx+dx,y,cz+dz-fringe,y%7==0?"CALCITE":"QUARTZ_BRICKS");
            }
        }
        // Jagged open clefts expose the void below; temple foundations float across these breaks.
        for(int j=0;j<26;j++) {
            int x=297+j/2,z=-171+j*3;
            b.box(x,74,z,x+3,122-j%5,z+3,"AIR");
            int xx=374+j/3,zz=-172+j*4;
            if(Math.hypot(xx-352,zz+112)>37)b.box(xx,78,zz,xx+4,126,zz+2,"AIR");
        }
        for(int k=0;k<10;k++) {
            int x=310+k*5,z=-143+k%3*4;
            b.box(x,100,z,x+1,118+k%5,z+1,"POLISHED_BLACKSTONE");
        }
        // Southern/northern temple islands hang above the original mountain flank.
        temple(b,337,-168,114,14,17,0);
        temple(b,333,-55,112,15,17,1);
        temple(b,401,-109,119,12,16,2);
        // A wide processional route connects the god-road, each temple, and the main terrace.
        b.box(273,97,-113,283,97,-86,"QUARTZ_BRICKS");
        for(int x=281;x<=316;x++) {
            int y=97+x-281;
            b.box(x,y-2,-116,x,y,-108,"QUARTZ_BRICKS");
            for(int z:new int[]{-116,-108})b.point(x,y,z,"GOLD_BLOCK");
        }
        for(int side:new int[]{-1,1})for(int t=0;t<=25;t++) {
            int z=-112+side*(29+t),y=132-t*18/25;
            b.box(329,y-2,z,335,y,z,"QUARTZ_BRICKS");
            b.point(329,y,z,"GOLD_BLOCK");b.point(335,y,z,"GOLD_BLOCK");
        }
        b.box(387,119,-112,401,119,-106,"QUARTZ_BRICKS");
        // Clear, solid central fighting floor. Falling outer plates are runtime, non-colliding props.
        b.disk(PantheonPlan.ZEUS_X,PantheonPlan.ZEUS_Z,35,130,"CALCITE");
        b.disk(PantheonPlan.ZEUS_X,PantheonPlan.ZEUS_Z,35,131,"QUARTZ_BRICKS");
        b.disk(PantheonPlan.ZEUS_X,PantheonPlan.ZEUS_Z,35,132,"SMOOTH_QUARTZ");
        for(int r:new int[]{12,26,34,35})b.ring(352,-112,r,132,r==12?"SEA_LANTERN":"GOLD_BLOCK");
        // Broken open colonnade; the safety disk and camera envelope contain no pillars or rubble.
        for(int k=0;k<12;k++) {
            double a=k*Math.PI/6;int x=352+(int)Math.round(Math.cos(a)*41),z=-112+(int)Math.round(Math.sin(a)*41);
            if(k==6||k==5||k==7)continue; // processional entry and temple walks
            int h=k%4==0?14:30;
            b.box(x-2,129,z-2,x+2,133,z+2,"CHISELED_QUARTZ_BLOCK");
            b.box(x-1,134,z-1,x+1,133+h,z+1,"QUARTZ_PILLAR");
            b.box(x-3,133+h,z-3,x+3,135+h,z+3,"GOLD_BLOCK");
            if(h==30)for(int t=0;t<9;t++)b.box(x-2+t,164,z-2,x+t,165,z+2,"QUARTZ_BRICKS");
        }
        // Zeus's throne on a cloud-top east apse; ascending steps stay outside the combat disk.
        for(int j=0;j<5;j++)b.box(390+j,132,-119,390+j,133+j,-105,"QUARTZ_BRICKS");
        b.box(395,132,-120,404,138,-104,"CHISELED_QUARTZ_BLOCK");
        b.box(400,139,-119,403,155,-105,"QUARTZ_BRICKS");
        b.box(399,156,-120,404,157,-104,"GOLD_BLOCK");
        for(int z:new int[]{-119,-105})b.box(395,139,z,400,144,z,"GOLD_BLOCK");
        for(int y=144;y<155;y++)b.point(399,y,-112+(y%3-1),"SEA_LANTERN");
        statue(b,298,-142);statue(b,302,-74);
        for(int[] tree:new int[][]{{290,-113},{302,-155},{314,-55},{375,-58},{387,-155},{405,-78}})olive(b,tree[0],tree[1]);
        // Cut the processional stair out of the mountain after every decorative stroke.
        b.box(273,98,-116,283,146,-86,"AIR");
        for(int x=281;x<=316;x++) {
            int y=97+x-281;
            b.box(x,y+1,-116,x,160,-108,"AIR");
            b.box(x,y-2,-116,x,y,-108,"QUARTZ_BRICKS");
            for(int z:new int[]{-116,-108})b.point(x,y,z,"GOLD_BLOCK");
        }
        // The east temple sits eleven blocks below the terrace: a real stair, not a sheer drop.
        // It leaves outside the permanent fighting disk and passes south of the throne and columns.
        for(int x=385;x<=399;x++) {
            int y=132-Math.min(11,x-385);
            b.box(x,y+1,-103,x,145,-100,"AIR");
            b.box(x,y-2,-103,x,y,-100,"QUARTZ_BRICKS");
            b.point(x,y,-103,"GOLD_BLOCK");b.point(x,y,-100,"GOLD_BLOCK");
        }
    }
    static void temple(PantheonPlan.Builder b,int x,int z,int y,int w,int d,int ruin) {
        for(int k=0;k<5;k++)b.box(x-w+k,y-9+k,z-d+k,x+w-k,y-8+k,z+d-k,"CALCITE");
        for(int k=0;k<3;k++)b.box(x-w+k,y+k,z-d+k,x+w-k,y+k,z+d-k,"QUARTZ_BRICKS");
        for(int s:new int[]{-1,1})for(int j=-1;j<=1;j++) {
            int xx=x+s*(w-3),zz=z+j*(d-3),h=ruin==1&&s==1?8:20;
            b.box(xx-2,y+3,zz-2,xx+2,y+4,zz+2,"CHISELED_QUARTZ_BLOCK");
            b.box(xx-1,y+5,zz-1,xx+1,y+h,zz+1,"QUARTZ_PILLAR");
            b.box(xx-2,y+h+1,zz-2,xx+2,y+h+2,zz+2,"GOLD_BLOCK");
        }
        for(int j=0;j<9;j++) {
            if(ruin==2&&j>4)continue;
            int ww=w-j;
            b.box(x-ww,y+23+j,z-d,x-ww,y+23+j,z+(ruin==1?0:d),"SMOOTH_QUARTZ");
            b.box(x+ww,y+23+j,z-d,x+ww,y+23+j,z+d,"QUARTZ_BRICKS");
            for(int end:new int[]{-d,d})b.box(x-ww,y+23+j,z+end,x+ww,y+23+j,z+end,"GOLD_BLOCK");
        }
        b.box(x-4,y+3,z-8,x+4,y+6,z-3,"CHISELED_QUARTZ_BLOCK");
        b.box(x-2,y+7,z-6,x+2,y+7,z-4,"SEA_LANTERN");
        for(int j=0;j<5;j++)b.box(x+w-4-j,y+3,z+5+j,x+w-2-j,y+3+j%3,z+7+j,"CRACKED_STONE_BRICKS");
    }
    static void olive(PantheonPlan.Builder b,int x,int z) {
        // Dead twisting trunks and grey flattened foliage, no vanilla oak copies.
        int ground=97+(int)Math.max(0,(67-Math.hypot(x-342,z+111))*.7);
        for(int j=0;j<9;j++)b.box(x+j/3,ground+j,z,x+j/3+1,ground+1+j,z+1,"STRIPPED_ACACIA_LOG");
        for(int s:new int[]{-1,1})for(int j=0;j<5;j++)b.box(x+3+s*j,ground+6+j/2,z+j/2,x+3+s*j,ground+7+j/2,z+j/2,"STRIPPED_ACACIA_LOG");
        for(int k=0;k<3;k++)b.box(x-4+k*3,ground+10+k%2,z-3+k,x+1+k*3,ground+11+k%2,z+2+k,"DEAD_BRAIN_CORAL_BLOCK");
    }
    static void statue(PantheonPlan.Builder b,int x,int z) {
        // A broken processional plinth lifts the sculpture clear of the mountain's sloping silhouette.
        for(int k=0;k<5;k++)b.box(x-12+k,114+k*2,z-13+k,x+12-k,115+k*2,z+27-k,k%2==0?"CALCITE":"QUARTZ_BRICKS");
        b.box(x-10,123,z-11,x+10,123,z+25,"CHISELED_QUARTZ_BLOCK");
        // Receding shoulder/chest masses and a narrower broken waist, lying on their backs.
        b.box(x-4,124,z-3,x+4,128,z+12,"QUARTZ_BRICKS");
        b.box(x-5,125,z-3,x+5,130,z+3,"SMOOTH_QUARTZ");
        b.box(x-3,129,z-1,x+3,131,z+7,"CALCITE");
        b.box(x-3,124,z+9,x+3,127,z+12,"CHISELED_QUARTZ_BLOCK");
        for(int s:new int[]{-1,1}) {
            b.box(x+s*3-1,124,z+13,x+s*3+1,127,z+19,"CALCITE");
            b.box(x+s*7-1,124,z,x+s*7+1,127,z+7,"SMOOTH_QUARTZ");
            b.box(x+s*8-1,124,z+8,x+s*8+1,126,z+11,"QUARTZ_BRICKS");
        }
        b.box(x+3,124,z+20,x+6,126,z+24,"QUARTZ_BRICKS");
        b.box(x-7,124,z+22,x-4,125,z+25,"CALCITE"); // detached left foot
        b.box(x-4,124,z-9,x+4,129,z-3,"SMOOTH_QUARTZ");
        b.box(x-3,130,z-8,x+3,130,z-4,"CALCITE");b.box(x-1,131,z-8,x+1,132,z-4,"CALCITE");
        for(int s:new int[]{-1,1})b.box(x+s*2,131,z-7,x+s*2,131,z-5,"POLISHED_BLACKSTONE");
        b.box(x-2,131,z-3,x+2,131,z-3,"POLISHED_BLACKSTONE");
        b.box(x-5,124,z-10,x+5,125,z-9,"GOLD_BLOCK");
        for(int j=0;j<4;j++)b.box(x+10+j,124,z+5,x+10+j,125,z+10+j%2,"QUARTZ_BRICKS");
        for(int j=0;j<6;j++)b.point(x-3+j,131,z+2+j,"POLISHED_BLACKSTONE"); // chest fracture
    }
}
