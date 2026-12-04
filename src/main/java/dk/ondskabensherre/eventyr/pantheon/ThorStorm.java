package dk.ondskabensherre.eventyr.pantheon;

/** A roof-vortex strike is locked when warned, independent of Thor's four ordinary moves. */
record ThorStorm(double x,double z,int warnedAt) {
    static final int WARNING=52, PERIOD=200;
    boolean contains(double px,double py,double pz){return py>=99&&py<116&&Math.hypot(px-x,pz-z)<=4;}
    boolean ready(int age){return age-warnedAt>=WARNING;}
}
