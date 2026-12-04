package dk.ondskabensherre.eventyr.colosseum;

/** Pure reward arithmetic, shared by pool selection, UI, allocation and regression checks. */
final class RewardMath {
    private RewardMath() {}
    static int pool(int wave) { return Math.max(0, wave / 10); }
    static int poolStart(int wave) { return pool(wave)==0 ? 1 : pool(wave)*10; }
    static double depthScale(int wave, double growth) { return 1 + Math.max(0, pool(wave)-10)*growth; }
    static double jackpot(int wave, double base, double growth, double cap) {
        return Math.min(cap, base + Math.max(0,wave-1)*growth);
    }
    static boolean contributed(double damage,double total,int wave,double minimum,double flat) {
        return damage>0 && (damage>=minimum*total || damage>=flat*wave);
    }
    static double[] shares(double[] damage, double damageShare) {
        double total=0;
        for (double d:damage) total+=Math.max(0,d);
        double[] out=new double[damage.length];
        for (int i=0;i<out.length;i++) out[i]=(1-Math.clamp(damageShare,0,1))/out.length
                + Math.clamp(damageShare,0,1)*(total>0 ? Math.max(0,damage[i])/total : 1d/out.length);
        return out;
    }
    /** Largest remainder conserves every item. Rotation breaks equal-share ties fairly between waves. */
    static int[] allocate(int amount, double[] shares, int rotation) {
        int[] out=new int[shares.length];
        if (out.length==0 || amount<=0) return out;
        double[] remainder=new double[out.length];
        long used=0;
        for (int i=0;i<out.length;i++) {
            double exact=amount*shares[i];
            out[i]=(int)Math.floor(exact); used+=out[i]; remainder[i]=exact-out[i];
        }
        for (long left=amount-used;left>0;left--) {
            int best=Math.floorMod(rotation,out.length);
            for (int j=1;j<out.length;j++) {
                int i=Math.floorMod(rotation+j,out.length);
                if (remainder[i]>remainder[best]) best=i;
            }
            out[best]++; remainder[best]=-1;
        }
        return out;
    }
}
