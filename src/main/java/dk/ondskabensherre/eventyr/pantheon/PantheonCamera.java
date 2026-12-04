package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.persistence.PersistentDataType;

/** Short spectator camera in the private world; durable mode receipt precedes any camera/mode mutation. */
final class PantheonCamera {
    static final NamespacedKey RECEIPT=Keys.key("pantheon_camera_return");
    final Player player;final Location anchor;final GameMode mode;final boolean flight,flying;final Entity previous;
    ArmorStand camera;boolean closed;
    PantheonCamera(Player p,Location home,boolean death) {
        player=p;anchor=p.getLocation().clone();mode=p.getGameMode();flight=p.getAllowFlight();flying=p.isFlying();
        previous=mode==GameMode.SPECTATOR?p.getSpectatorTarget():null;
        p.getPersistentDataContainer().set(RECEIPT,PersistentDataType.STRING,mode.name()+","+flight+","+flying);p.saveData();
        try {
            camera=home.getWorld().spawn(home.clone().add(0,10,23),ArmorStand.class,CreatureSpawnEvent.SpawnReason.CUSTOM,e->{
                e.setVisible(false);e.setMarker(true);e.setGravity(false);e.setInvulnerable(true);e.setSilent(true);e.setPersistent(false);
                e.addScoreboardTag(PantheonModule.PROP);
            });
            p.setGameMode(GameMode.SPECTATOR);p.setSpectatorTarget(camera);tick(home,0,death);
        }catch(RuntimeException ex){close();throw ex;}
    }
    void tick(Location home,double progress,boolean death) {
        tick(home,progress,death,0);
    }
    void tick(Location home,double progress,boolean death,double focusLift) {
        if(closed||camera==null||!camera.isValid())return;
        // Arrival looks north through the shattered roof axis, then descends below the hanging trusses.
        // Both paths stay in the open inner hall; walls, dais and roof beams are outside this envelope.
        double a=Math.toRadians((death?18:-26)+progress*(death?-35:52));
        double radius=death?22-progress*5:27-progress*7;
        Location at=home.clone().add(Math.sin(a)*radius,death?8+progress*4:12-progress*6,Math.cos(a)*radius);
        Location focus=home.clone().add(0,(death?4:6.5)+focusLift,0);at.setDirection(focus.toVector().subtract(at.toVector()));camera.teleport(at);
    }
    void close() {
        if(closed)return;closed=true;
        // Restore mode even if travel is cancelled. The ordinary return receipt remains until travel succeeds.
        boolean restored=false;
        try {
            if(player.getGameMode()==GameMode.SPECTATOR)player.setSpectatorTarget(null);
            player.setGameMode(mode);player.setAllowFlight(flight);player.setFlying(flight&&flying);
            if(player.isOnline()&&!player.isDead()&&player.getWorld()==anchor.getWorld()) {
                player.setFallDistance(0);player.teleport(anchor);
                if(mode==GameMode.SPECTATOR&&previous!=null&&previous.isValid()&&previous.getWorld()==anchor.getWorld())player.setSpectatorTarget(previous);
            }
            player.getPersistentDataContainer().remove(RECEIPT);player.saveData();restored=true;
        }finally {
            if(camera!=null)camera.remove();
            if(!restored)closed=false; // keep a recoverable receipt and permit shutdown to retry
        }
    }
    static void recover(Player p) {
        String receipt=p.getPersistentDataContainer().get(RECEIPT,PersistentDataType.STRING);if(receipt==null)return;
        String[] bits=receipt.split(",");if(bits.length!=3)throw new IllegalStateException("Invalid Pantheon camera return receipt");
        GameMode mode=GameMode.valueOf(bits[0]);boolean flight=Boolean.parseBoolean(bits[1]),flying=Boolean.parseBoolean(bits[2]);
        if(p.getGameMode()==GameMode.SPECTATOR)p.setSpectatorTarget(null);
        p.setGameMode(mode);p.setAllowFlight(flight);p.setFlying(flight&&flying);
        p.getPersistentDataContainer().remove(RECEIPT);p.saveData();
    }
}
