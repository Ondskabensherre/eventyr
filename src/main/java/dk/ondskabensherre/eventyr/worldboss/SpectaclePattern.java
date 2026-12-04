package dk.ondskabensherre.eventyr.worldboss;

/** Immutable horizontal geometry shared by Task87 warnings, impacts and offline collision fixtures. */
final class SpectaclePattern {
    private SpectaclePattern() {}
    record Shape(double x, double z, double inner, double outer, double dx, double dz, double length) {
        boolean lane() { return length > 0; }
        boolean contains(double px, double pz) {
            double ax = px - x, az = pz - z;
            if (lane()) {
                double along = ax * dx + az * dz;
                return along >= 0 && along <= length && Math.abs(ax * dz - az * dx) <= outer;
            }
            double d = ax * ax + az * az;
            return d >= inner * inner && d <= outer * outer;
        }
    }
    static Shape circle(double x, double z, double radius) { return ring(x, z, 0, radius); }
    static Shape ring(double x, double z, double inner, double outer) { return new Shape(x, z, inner, outer, 0, 0, 0); }
    static Shape lane(double x, double z, double dx, double dz, double length, double width) {
        double n = Math.hypot(dx, dz);
        return new Shape(x, z, 0, width, n < 1e-6 ? 0 : dx / n, n < 1e-6 ? 1 : dz / n, length);
    }
    static Shape wave(double x, double z, int age) {
        double radius=2+Math.clamp(age,0,56)*.38;
        return ring(x,z,Math.max(0,radius-.9),radius+.9);
    }
    static Shape eruption(double x,double z,int age) {
        return age>=1 && age<=36 ? circle(x,z,7) : ring(x,z,7,20);
    }
}
