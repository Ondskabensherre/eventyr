package dk.ondskabensherre.eventyr.vehicle;

/** Pure geometry shared by admission, impact and crater planning. */
final class NukeRules {
    static final int KILL=45, OUTER=90, CRATER=35;
    static boolean circle(double x,double z,double cx,double cz,double radius,double margin) {
        return Math.hypot(x-cx,z-cz)<=radius+margin;
    }
    static int floor(double distance) {
        return -(int)Math.round(22*Math.max(0,1-distance*distance/(CRATER*CRATER)));
    }
    static double bossDamage(double maximum,double health) {
        return Math.max(0,Math.min(Math.min(maximum*.25,5000),health-1));
    }
    private NukeRules() {}
}
