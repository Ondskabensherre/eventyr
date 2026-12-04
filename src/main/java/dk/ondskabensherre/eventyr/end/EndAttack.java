package dk.ondskabensherre.eventyr.end;

import java.util.List;

/** Immutable locked telegraphs. Every pulse is warned for 40 ticks before its exact shape deals damage. */
public record EndAttack(String name, List<Pulse> pulses) {
    public record Pulse(HydraShape shape,int at,double multiplier) {}
    public static EndAttack plan(int species,int move,int phase,double x,double y,double z,double tx,double tz) {
        double dx=tx-x,dz=tz-z,length=Math.hypot(dx,dz);if(length<.001){dx=0;dz=1;}else{dx/=length;dz/=length;}
        HydraShape lane=new HydraShape(HydraShape.Kind.LANE,x,y,z,dx,dz,22);
        HydraShape target=new HydraShape(HydraShape.Kind.DISC,tx,y,tz,0,1,3.5);
        HydraShape ring=new HydraShape(HydraShape.Kind.RING,x,y,z,0,1,10);
        return switch(species) {
            case 0 -> new EndAttack("Prism Needle - leave the green rail",List.of(new Pulse(lane,40,1)));
            case 1 -> new EndAttack("Carapace Clamp - step out of the jaws",List.of(new Pulse(new HydraShape(HydraShape.Kind.CONE,x,y,z,dx,dz,7),40,1.2)));
            case 2 -> new EndAttack("Starfall - leave the amber circle",List.of(new Pulse(target,40,1)));
            case 3 -> new EndAttack("Toll of Silence - enter the hollow ring",List.of(new Pulse(ring,40,1)));
            case 4 -> move%3==0 ? new EndAttack("Keelbreaker - two locked rails",List.of(new Pulse(lane,40,1.3),new Pulse(new HydraShape(HydraShape.Kind.LANE,x+dz*5,y,z-dx*5,dx,dz,22),60,1.1)))
                    : move%3==1 ? new EndAttack("Falling Anchorage - circles detonate in order",List.of(new Pulse(target,40,1.25),new Pulse(new HydraShape(HydraShape.Kind.DISC,tx+6,y,tz,0,1,3.5),64,1.25),new Pulse(new HydraShape(HydraShape.Kind.DISC,tx-6,y,tz,0,1,3.5),88,1.25)))
                    : new EndAttack("Broken Orbit - inside, then outside",List.of(new Pulse(ring,40,1.4),new Pulse(new HydraShape(HydraShape.Kind.DISC,x,y,z,0,1,6),84,1.2)));
            default -> move%3==0 ? new EndAttack("The Unspoken - cross the silence",List.of(new Pulse(new HydraShape(HydraShape.Kind.LANE,x-12,y,z,1,0,24),40,1.4),new Pulse(new HydraShape(HydraShape.Kind.LANE,x,y,z-12,0,1,24),84,1.4)))
                    : move%3==1 ? new EndAttack("Choir of Absence - three hollow bells",List.of(new Pulse(ring,40,1.1),new Pulse(new HydraShape(HydraShape.Kind.RING,tx,y,tz,0,1,7),84,1.3),new Pulse(new HydraShape(HydraShape.Kind.RING,x,y,z,0,1,14),128,1.4)))
                    : new EndAttack("Final Vowel - leave the altar, shelter outside",List.of(new Pulse(new HydraShape(HydraShape.Kind.DISC,x,y,z,0,1,9+phase),50,1.65)));
        };
    }
}
