package dk.ondskabensherre.eventyr.worldboss;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import dk.ondskabensherre.eventyr.util.Damage;
import org.joml.Matrix4f;

/** Wreck-sea and furnace attacks. Fixed marks never follow a dodging player; all props belong to the fight. */
final class SpectacleCast extends Attacks.Cast {
    static final Set<String> IDS = Set.of("tide_wave", "tide_whirlpool", "tide_breach", "tide_crosscurrent",
            "ashen_pillars", "ashen_split", "ashen_eruption", "ashen_hammer");
    private final List<SpectaclePattern.Shape> shapes = new ArrayList<>();
    private final List<BlockDisplay> pillars = new ArrayList<>();
    private final Set<UUID> struck = new HashSet<>();
    private final Location center, origin;
    private final boolean tide, wave, eruption;
    private boolean cancelled;

    SpectacleCast(WorldBossFight f, WorldBossDef.AttackDef a) {
        super(f, a);
        tide = a.id.startsWith("tide_"); wave = a.id.equals("tide_wave"); eruption = a.id.equals("ashen_eruption");
        center = f.ground.center(); origin = bossFloor();
        LivingEntity victim = f.nearestTarget();
        Location aim = victim == null ? center.clone().add(0, 0, 5) : snap(victim.getLocation());
        switch (a.id) {
            case "tide_wave" -> shapes.add(SpectaclePattern.wave(center.getX(), center.getZ(), 0));
            case "tide_whirlpool", "ashen_pillars" -> {
                for (LivingEntity v : f.targets()) {
                    if (shapes.size() == 3) break;
                    Location at = snap(v.getLocation());
                    shapes.add(SpectaclePattern.circle(at.getX(), at.getZ(), a.num("radius", 3)));
                }
                if (shapes.isEmpty()) shapes.add(SpectaclePattern.circle(aim.getX(), aim.getZ(), 3));
            }
            case "tide_breach", "ashen_hammer" -> shapes.add(SpectaclePattern.circle(aim.getX(), aim.getZ(), a.num("radius", 6)));
            case "tide_crosscurrent", "ashen_split" -> {
                Vector dir = flat(aim.toVector().subtract(origin.toVector()));
                for (int i = -1; i <= 1; i++) {
                    double side = i * 7;
                    shapes.add(SpectaclePattern.lane(center.getX() - dir.getX()*19 - dir.getZ()*side,
                            center.getZ() - dir.getZ()*19 + dir.getX()*side, dir.getX(), dir.getZ(), 38, 1.5));
                }
            }
            case "ashen_eruption" -> shapes.add(SpectaclePattern.ring(center.getX(), center.getZ(), 7, 20));
            default -> throw new IllegalArgumentException(a.id);
        }
        f.root(tele + (wave ? 60 : eruption ? 94 : 55));
        f.hint(a.id, switch (a.id) {
            case "tide_wave" -> "A tide expands from the centre. Jump its bright crest, or move behind it.";
            case "tide_whirlpool" -> "Three whirlpools mark your old positions. Leave their circles before they pull.";
            case "tide_breach" -> "The Leviathan breaches onto the fixed white circle. Leave its landing zone.";
            case "tide_crosscurrent" -> "Three crosscurrents cut the wrecks. Stand between the blue rails.";
            case "ashen_pillars" -> "Magma pillars fall onto three fixed circles. Clear the circles.";
            case "ashen_split" -> "Three glowing faults split the court. Move between their rails.";
            case "ashen_eruption" -> "Eruption: centre, then outside, then centre. Each next zone warns for 36 ticks.";
            default -> "The forge hammer lands on the fixed orange circle. Clear its rim.";
        });
    }
    private Location at(double x, double z) {
        Location p = center.clone(); p.setX(x); p.setZ(z); p.setY(f.floorAt(p)+.18); return p;
    }
    private void draw(List<SpectaclePattern.Shape> marks, Particle.DustOptions dust) {
        for (var s : marks) {
            if (!s.lane()) {
                WFx.ring(w, at(s.x(),s.z()), s.outer(), dust, 28);
                if (s.inner()>0) WFx.ring(w, at(s.x(),s.z()),s.inner(),dust,18);
            } else for (int side : new int[]{-1,1}) for (int i=0;i<=17;i++) {
                double d=i*s.length()/17;
                w.spawnParticle(Particle.DUST,at(s.x()+s.dx()*d-s.dz()*s.outer()*side,
                        s.z()+s.dz()*d+s.dx()*s.outer()*side),1,dust);
            }
        }
    }
    @Override void telegraph(double progress) {
        if (t%4==0) draw(shapes,edge(progress));
        if (def.id.equals("ashen_pillars") && t==tele-12) for (var s:shapes) {
            BlockDisplay d=WProps.block(f,at(s.x(),s.z()).add(0,10,0),Material.MAGMA_BLOCK,1);
            if(d!=null) {d.setTransformationMatrix(new Matrix4f().translate(-.8f,0,-.8f).scale(1.6f,6,1.6f));pillars.add(d);}
        }
        if (!pillars.isEmpty()) for(int i=0;i<pillars.size();i++) {
            var s=shapes.get(i);pillars.get(i).teleport(at(s.x(),s.z()).add(0,Math.max(0,(tele-t)*.83),0));
        }
    }
    @Override boolean resolve() {
        WFx.sound(center,tide?Sound.ENTITY_GENERIC_SPLASH:Sound.ENTITY_GENERIC_EXPLODE,2f,.65f);
        if(def.id.equals("tide_breach")) {
            Location start=f.boss().getLocation();var s=shapes.getFirst();Location end=at(s.x(),s.z());
            // The leap happens during recovery: its fixed landing mark remains visible until the impact at age 20.
            long began=f.now();f.move(now->{double u=Math.clamp((now-began)/20d,0,1);
                return u>=1?null:start.clone().add(end.toVector().subtract(start.toVector()).multiply(u)).add(0,Math.sin(u*Math.PI)*7,0);});
            return false;
        }
        if(!wave) impact();
        return false;
    }
    private void impact() {
        for(LivingEntity v:f.targets()) {
            Location p=v.getLocation();
            if(Math.abs(p.getY()-f.floorAt(p))>4 || shapes.stream().noneMatch(s->s.contains(p.getX(),p.getZ()))
                    || struck.contains(v.getUniqueId()) || !f.boss().hasLineOfSight(v))continue;
            if(wave && p.getY()-f.floorAt(p)>1.05)continue;
            struck.add(v.getUniqueId());f.hit(v,num("damage",26));
            Damage.knock(v,center,tide?.5:.35,tide?.28:.18);
        }
        if(!wave) {
            draw(shapes,hot);
            for(var s:shapes) {
                // An annulus must never paint an impact plume in its safe eye.
                if(s.inner()>0)for(int j=0;j<3;j++) {
                    double angle=j*Math.PI*2/3, radius=(s.inner()+s.outer())/2;
                    w.spawnParticle(tide?Particle.SPLASH:Particle.FLAME,at(s.x()+Math.cos(angle)*radius,s.z()+Math.sin(angle)*radius).add(0,.5,0),4,.4,.7,.4,.02);
                } else w.spawnParticle(tide?Particle.SPLASH:Particle.FLAME,at(s.x(),s.z()).add(0,.5,0),12,1,.6,1,.02);
            }
        }
    }
    @Override boolean after(int age) {
        if(cancelled)return true;
        if(wave) {
            shapes.set(0,SpectaclePattern.wave(center.getX(),center.getZ(),age));
            if(age%3==0)draw(shapes,hot);impact();return age>=56;
        }
        if(def.id.equals("tide_breach")) {
            if(age<20 && age%4==0)draw(shapes,edge);
            if(age==20){var s=shapes.getFirst();f.boss().teleport(at(s.x(),s.z()));f.move(null);impact();}
        }
        if(def.id.equals("tide_whirlpool") && age<48) {
            if(age%4==0) {
                draw(shapes,hot);
                for(var s:shapes)for(int j=0;j<10;j++) {
                    double angle=age*.18+j*.7, radius=s.outer()*j/10;
                    w.spawnParticle(Particle.DUST,at(s.x()+Math.cos(angle)*radius,s.z()+Math.sin(angle)*radius),1,fill);
                }
            }
            for(LivingEntity v:f.targets()) for(var s:shapes) if(s.contains(v.getX(),v.getZ()) && Math.abs(v.getY()-f.floorAt(v.getLocation()))<3) {
                Vector pull=at(s.x(),s.z()).toVector().subtract(v.getLocation().toVector()).setY(0);
                if(pull.lengthSquared()>.1)v.setVelocity(v.getVelocity().multiply(.7).add(pull.normalize().multiply(.12)));
                break;
            }
        }
        if(eruption) {
            if(age==1 || age==37) {
                shapes.clear();shapes.add(SpectaclePattern.eruption(center.getX(),center.getZ(),age));
            }
            if(age<73 && age%4==0)draw(shapes,edge);
            if(age==36 || age==72){struck.clear();impact();}
            return age>=94;
        }
        if(age==12)clearProps();
        return age>=54;
    }
    private void clearProps(){for(var d:pillars)f.untrack(d);pillars.clear();}
    @Override void cancel(){cancelled=true;clearProps();if(def.id.equals("tide_breach"))f.move(null);}
}
