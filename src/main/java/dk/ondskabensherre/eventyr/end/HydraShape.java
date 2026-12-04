package dk.ondskabensherre.eventyr.end;

/** The warning and impact consume this same locked shape; no tracking after a cast begins. */
public record HydraShape(Kind kind, double x, double y, double z, double dx, double dz, double radius) {
    public enum Kind { CONE, DISC, LANE, RING }
    public boolean contains(double px, double py, double pz) {
        if (Math.abs(py - y) > 3.5) return false;
        double a = px-x, b = pz-z, along = a*dx+b*dz, across = Math.abs(a*dz-b*dx), r = Math.hypot(a,b);
        return switch(kind) {
            case CONE -> along >= 0 && along <= radius && across <= 1 + along * .48;
            case DISC -> r <= radius;
            case LANE -> along >= 0 && along <= radius && across <= 1.8;
            case RING -> r >= radius - 2.5 && r <= radius;
        };
    }
    /** Outline samples also go through contains(), so the rendered boundary cannot drift from collision. */
    public double[] point(double t, int side) {
        double a, b;
        if (kind == Kind.DISC || kind == Kind.RING) {
            double r = side == 0 && kind == Kind.RING ? radius - 2.5 : radius;
            return new double[]{x + Math.cos(t*Math.PI*2)*r, y+.15, z + Math.sin(t*Math.PI*2)*r};
        }
        a = radius*t; b = (kind == Kind.LANE ? 1.8 : 1+a*.48) * (side == 0 ? -1 : 1);
        return new double[]{x + dx*a + dz*b, y+.15, z + dz*a-dx*b};
    }
}
