package dk.ondskabensherre.eventyr.vehicle;

import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.*;

/** Jet-only bounded effects and swept cosmetic firework missiles. Never creates explosions or vanilla rockets. */
final class JetSystems {
    private record Missile(ItemDisplay display, Location at, Vector velocity, int age) {}
    private final List<Missile> missiles = new ArrayList<>();
    private final Set<Player> listeners = new HashSet<>();
    private final Map<UUID,Integer> nextGrain = new HashMap<>();
    private int nextMissile, nextBoom;
    private boolean running, wasBoost;
    private String band;
    private static final String[] BANDS = {"idle", "cruise", "high", "burner"};

    static boolean allowed(Location at) {
        World w = at.getWorld();
        return w != null && !w.getName().equals("eventyr_duels")
                && !dk.ondskabensherre.eventyr.testing.PracticeRules.owns(at)
                && !dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protects(at)
                && at.getY() >= (w.getName().equals("eventyr_pantheon") ? 52 : w.getMinHeight() + 12)
                && at.getY() < w.getMaxHeight() - 7 && w.getWorldBorder().isInside(at);
    }

    /** Conservative swept airframe envelope, including wing tips, canopy, gear and tail. Loaded blocks only. */
    static boolean clear(Location at, float yaw, float pitch, float roll) {
        return new Clearance().clear(at,yaw,pitch,roll);
    }
    private record Cell(int x,int y,int z) {}
    /** One flight tick shares its block probes across all orientation and swept-position samples. */
    static final class Clearance {
        private final Map<Cell,Boolean> blocks=new HashMap<>();
        boolean clear(Location at,float yaw,float pitch,float roll) {
        World w = at.getWorld();
        if (!allowed(at)) return false;
        Quaternionf q = new Quaternionf().rotationYXZ((float)Math.toRadians(-yaw),
                (float)Math.toRadians(pitch), (float)Math.toRadians(roll));
        for (double z = -4.8; z <= 5.81; z += .5) {
            double width = z < -2.8 ? 2.35 : z < 1.6 ? 4.35 : z < 3.4 ? 1.4 : .7;
            for (double x = -width; x <= width + .01; x += width / Math.ceil(width / .5))
                for (double y : new double[]{.10, .55, 1.05, 1.55, 2.05, 2.65}) {
                    Vector3f offset = q.transform(new Vector3f((float)x,(float)y,(float)z));
                    Location sample = at.clone().add(offset.x,offset.y,offset.z);
                    if (!allowed(sample)) return false;
                    Cell cell=new Cell(sample.getBlockX(),sample.getBlockY(),sample.getBlockZ());
                    Boolean pass=blocks.get(cell);
                    if(pass==null) {
                        if(!w.isChunkLoaded(cell.x >> 4,cell.z >> 4))return false;
                        var b=w.getBlockAt(cell.x,cell.y,cell.z);pass=b.isPassable()&&!b.isLiquid();blocks.put(cell,pass);
                    }
                    if(!pass)return false;
                }
        }
        return true;
        }
    }

    static boolean ground(Location at) {
        Location below = at.clone().add(0,-.18,0);
        World w = below.getWorld();
        return w.isChunkLoaded(below.getBlockX() >> 4,below.getBlockZ() >> 4) && below.getBlock().isSolid();
    }

    void fire(Player pilot, Location at, JetPhysics f) {
        if (f.age < nextMissile || missiles.size() >= 2 || !allowed(at)) return;
        nextMissile = f.age + 40;
        Vector direction = new Location(at.getWorld(),0,0,0,f.yaw,f.pitch).getDirection();
        Location muzzle = local(at,f,-1.8, .8,2.1);
        if (!loaded(muzzle)) return;
        ItemDisplay d = VFx.itemDisplay(muzzle,"rig_emerald_fighter_missile_body","jet-missile:"+pilot.getUniqueId());
        d.addScoreboardTag("eventyr_storm_flight"); d.setTeleportDuration(1);
        d.setBrightness(new Display.Brightness(15,15));
        d.setTransformation(new Transformation(new Vector3f(),new Quaternionf(),new Vector3f(.7f),VFx.flip()));
        missiles.add(new Missile(d,muzzle,direction.multiply(2.8 + f.speed * .3),0));
        pilot.getWorld().playSound(muzzle,Sound.ENTITY_FIREWORK_ROCKET_LAUNCH,SoundCategory.PLAYERS,.7f,.65f);
    }

    private static boolean loaded(Location at) {
        return allowed(at) && at.getWorld().isChunkLoaded(at.getBlockX() >> 4,at.getBlockZ() >> 4);
    }

    void tick(Player pilot, Location at, JetPhysics f, Vector velocity, boolean piloted) {
        for (Iterator<Missile> it = missiles.iterator(); it.hasNext();) {
            Missile m = it.next();
            if (!piloted || !m.display.isValid() || m.age >= 35 || !loaded(m.at)) { VFx.kill(m.display); it.remove(); continue; }
            Location end = m.at.clone().add(m.velocity);
            boolean safe = true;
            for (int step=1;step<=8;step++) if (!loaded(m.at.clone().add(m.velocity.clone().multiply(step/8d)))) {safe=false;break;}
            if (!safe) {VFx.kill(m.display);it.remove();continue;}
            double distance = m.velocity.length(); Vector dir = m.velocity.clone().normalize();
            var hit = at.getWorld().rayTrace(m.at,dir,distance,FluidCollisionMode.ALWAYS,true,.35,
                    e -> Targets.canHit(pilot,e));
            if (hit != null) {
                Location impact = hit.getHitPosition().toLocation(at.getWorld());
                at.getWorld().spawnParticle(Particle.FIREWORK,impact,18,.35,.35,.35,.05);
                at.getWorld().playSound(impact,Sound.ENTITY_FIREWORK_ROCKET_BLAST,SoundCategory.PLAYERS,.65f,.8f);
                // Direct hit only: no splash through walls, no terrain mutation or native firework damage.
                if (hit.getHitEntity() instanceof LivingEntity target && Targets.canHit(pilot,target))
                    Damage.deal(pilot,target,target instanceof Player ? 4 : 18,org.bukkit.damage.DamageType.ARROW);
                VFx.kill(m.display);it.remove();continue;
            }
            end.setDirection(dir);m.display.teleport(end);
            at.getWorld().spawnParticle(Particle.FIREWORK,end,2,.035,.035,.035,0);
            at.getWorld().spawnParticle(Particle.SMOKE,end,1,.06,.06,.06,0);
            it.remove(); // replacement added after traversal below
            pending.add(new Missile(m.display,end,m.velocity,m.age+1));
        }
        missiles.addAll(pending);pending.clear();
        if (f.age % 3 == 0 && f.rpm > .12) for (double side : new double[]{-.62,.62}) {
            Location nozzle = local(at,f,side,1.05,-4.55);
            at.getWorld().spawnParticle(Particle.SMOKE,nozzle,2,.10,.10,.12,.008);
            if (f.rpm > .5) {
                at.getWorld().spawnParticle(f.boost ? Particle.SOUL_FIRE_FLAME : Particle.FLAME,nozzle,f.boost?5:2,.08,.08,.22,.018);
                Vector exhaust=new Location(at.getWorld(),0,0,0,f.yaw,f.pitch).getDirection().multiply(-1);
                at.getWorld().spawnParticle(Particle.FLAME,nozzle,0,exhaust.getX(),exhaust.getY(),exhaust.getZ(),f.boost?.8:.25);
                // Small translucent moving motes suggest hot-air shimmer; vanilla packs cannot refract the world.
                at.getWorld().spawnParticle(Particle.DUST,nozzle,2,.18,.18,.32,0,
                        new Particle.DustOptions(Color.fromRGB(0x96B9C1),.45f));
            }
        }
        if (f.boost && f.speed > JetPhysics.CRUISE * 1.12 && f.age >= nextBoom && !wasBoost) {
            nextBoom = f.age + 120;
            for (int i=0;i<40;i++) {
                double a=i*Math.PI/20;
                at.getWorld().spawnParticle(Particle.CLOUD,local(at,f,Math.cos(a)*4,1+Math.sin(a)*4,-1),1,0,0,0,0);
            }
            at.getWorld().playSound(at,"eventyr:jet.sonic",SoundCategory.PLAYERS,1.4f,.9f);
            wasBoost = true;
        }
        if (!f.boost) wasBoost=false;
        sound(pilot,at,f,velocity,piloted);
    }
    private final List<Missile> pending = new ArrayList<>();

    static Location local(Location at, JetPhysics f, double x, double y, double z) {
        Vector3f v = new Quaternionf().rotationYXZ((float)Math.toRadians(-f.yaw),
                (float)Math.toRadians(f.pitch),(float)Math.toRadians(f.roll())).transform(new Vector3f((float)x,(float)y,(float)z));
        return at.clone().add(v.x,v.y,v.z);
    }

    private void sound(Player pilot, Location at, JetPhysics f, Vector velocity, boolean piloted) {
        boolean on = piloted && f.rpm > .08;
        if (running != on) {
            stopLoops();
            for (Player p:at.getWorld().getPlayers()) if (p.getLocation().distanceSquared(at)<96*96)
                p.playSound(p.equals(pilot)&&piloted?p.getLocation():at,"eventyr:jet."+(on?"startup":"shutdown"),SoundCategory.PLAYERS,p.equals(pilot)?.35f:.9f,1);
            running=on;
        }
        if (!on) return;
        String wanted=f.boost?"burner":f.rpm>.8?"high":f.rpm>.4?"cruise":"idle";
        if (!wanted.equals(band)) { stopLoops();band=wanted; }
        // Overlap the window skirts using each listener's actual pitched clip duration.
        Set<Player> nearby = new HashSet<>();
        for (Player p:at.getWorld().getPlayers()) {
            double distance=p.getLocation().distanceSquared(at);
            if(distance>96*96)continue;
            nearby.add(p);boolean cockpit=p.equals(pilot)&&piloted;
            Vector to=p.getEyeLocation().toVector().subtract(at.toVector());
            double radial=to.lengthSquared()<1 ? 0 : velocity.clone().subtract(p.getVelocity()).dot(to.normalize());
            float pitch=(float)(.72+f.rpm*.45+f.speed*.025)*(cockpit?1:JetPhysics.doppler(radial));
            if(f.age<nextGrain.getOrDefault(p.getUniqueId(),0))continue;
            p.playSound(cockpit?p.getLocation():at,"eventyr:jet."+band+(cockpit?".cockpit":".outside"),SoundCategory.PLAYERS,cockpit?.42f:2.4f,pitch);
            nextGrain.put(p.getUniqueId(),f.age+Math.max(1,(int)Math.floor(32/pitch)-1));
        }
        for(Player p:listeners)if(!nearby.contains(p)){stop(p);nextGrain.remove(p.getUniqueId());}
        listeners.clear();listeners.addAll(nearby);
    }
    private static void stop(Player p) { for(String b:BANDS)for(String mix:List.of("cockpit","outside"))p.stopSound("eventyr:jet."+b+"."+mix,SoundCategory.PLAYERS); }
    private void stopLoops() { for(Player p:listeners)stop(p);nextGrain.clear(); }
    void close(Location at) {
        stopLoops();
        if(running)for(Player p:listeners)if(p.isOnline()&&p.getWorld().equals(at.getWorld()))
            p.playSound(at,"eventyr:jet.shutdown",SoundCategory.PLAYERS,.6f,1);
        listeners.clear();running=false;
        for(Missile m:missiles)VFx.kill(m.display);
        // A world callback may throw between advancing two missiles; those already advanced still belong to us.
        for(Missile m:pending)VFx.kill(m.display);
        missiles.clear();pending.clear();
    }
}
