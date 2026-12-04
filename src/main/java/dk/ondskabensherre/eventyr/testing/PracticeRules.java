package dk.ondskabensherre.eventyr.testing;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** Shared boundary used before rewards, damage and capture, including during module reload. */
public final class PracticeRules {
    private PracticeRules() {}
    public static final String WORLD = "eventyr_testing";
    public static final int FLOOR = 96;
    public static final int[][] PITS = {{128, 0}, {128, 256}};
    public static boolean owns(World w) { return w != null && WORLD.equals(w.getName()); }
    public static boolean owns(Location l) { return l != null && owns(l.getWorld()); }
    public static boolean inside(Entity e) { return e != null && owns(e.getWorld()); }
    public static boolean circle(double x, double z, double cx, double cz, double r) {
        return (x-cx)*(x-cx)+(z-cz)*(z-cz) <= r*r;
    }
    public static int pit(Location l) {
        if (!owns(l) || l.getY()<FLOOR-8 || l.getY()>FLOOR+60) return -1;
        for(int i=0;i<PITS.length;i++) if(circle(l.getX(),l.getZ(),PITS[i][0]+.5,PITS[i][1]+.5,48)) return i;
        return -1;
    }
    public static boolean ring(Location l) {
        return owns(l) && l.getY()>=FLOOR && l.getY()<=FLOOR+24 && circle(l.getX(),l.getZ(),.5,128.5,27);
    }
    public static boolean ffa(Player a, Player b) { return !a.equals(b) && ring(a.getLocation()) && ring(b.getLocation()); }
    public static int combatPit(Entity entity) {
        if(entity==null)return -1;
        return entity.getPersistentDataContainer().getOrDefault(dk.ondskabensherre.eventyr.Keys.key("practice_pit"),org.bukkit.persistence.PersistentDataType.INTEGER,pit(entity.getLocation()));
    }
    public static boolean samePit(Location a, Location b) { return pit(a)>=0 && pit(a)==pit(b); }
    public static boolean beaten(String raw, String id) {
        return java.util.Arrays.asList(raw.split(",")).contains(id);
    }
}
