package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.MythicControl;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;

/** Short physical cleaves. These weapons never register mythic control or ultimate handlers. */
public final class Peak89 {
    private Peak89() {}
    public static void register(AbilityModule module) {
        module.registerSignature("peak89_emerald_crowncleaver",Peak89::cleave);
        module.registerSignature("peak89_arena_last_word",Peak89::cleave);
    }
    private static boolean cleave(AbilityContext c) {
        Player p=c.player();
        if(p==null || p.isDead() || MythicControl.disabled(p)) return false;
        var origin=p.getLocation();
        var direction=origin.getDirection().setY(0);
        if(direction.lengthSquared()<.001) return false;
        direction.normalize();
        String id=ItemModule.idOf(c.item());
        var dust=new Particle.DustOptions(Color.fromRGB(id.equals("arena_last_word")?0xFFD875:0x64FFB2),1f);
        for(int i=0;i<=24;i++) {
            double angle=-Math.PI/3+i*Math.PI/36;
            var point=origin.clone().add(direction.clone().rotateAroundY(angle).multiply(5)).add(0,.15,0);
            p.getWorld().spawnParticle(Particle.DUST,point,1,0,0,0,0,dust);
        }
        p.playSound(origin,Sound.BLOCK_ANVIL_PLACE,.5f,1.7f);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.sig.Peak89").runTaskLater(Eventyr.get(),()->{
            if(!p.isOnline() || p.isDead() || MythicControl.disabled(p) || !p.getWorld().equals(origin.getWorld())
                    || p.getLocation().distanceSquared(origin)>9 || !id.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))) return;
            int hits=0;
            for(var target:Targets.near(p,origin,5)) {
                var toward=target.getLocation().toVector().subtract(origin.toVector()).setY(0);
                if(toward.lengthSquared()>.01 && toward.normalize().dot(direction)<.5 || !p.hasLineOfSight(target)) continue;
                Damage.deal(p,target,Math.min(target instanceof Player?4:100,c.num("damage",28)),DamageType.PLAYER_ATTACK);
                if(++hits>=8) break;
            }
            p.getWorld().spawnParticle(Particle.SWEEP_ATTACK,origin.clone().add(direction.multiply(2)).add(0,1,0),5,.7,.3,.7,0);
            p.playSound(origin,Sound.ENTITY_PLAYER_ATTACK_SWEEP,1f,.7f);
        },16L);
        return true;
    }
}
