package dk.ondskabensherre.eventyr.mythic;

/** Fixed attack geometry, independent of Bukkit for boundary tests. All lengths are in blocks. */
final class NetherLane {
    private NetherLane() {}

    static boolean contains(double along, double sideways, double range, double width, double targetWidth) {
        return along >= 0 && along <= range && sideways <= width + targetWidth / 2;
    }
}
