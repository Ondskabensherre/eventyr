package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** One reusable damage number per attacker; at most 24 across all combat. No per-hit display/effect fanout. */
public final class CombatFeedback implements Module, Listener {
    private static final int LIMIT=24;
    private static CombatFeedback instance;
    private static final class Hit {
        final Player owner;
        final LivingEntity target;
        final TextDisplay text;
        double total;
        int until, nextSound, numberAt;
        Hit(Player p,LivingEntity target,TextDisplay text) { owner=p;this.target=target;this.text=text; }
    }
    private final Map<UUID,Hit> hits=new HashMap<>();
    private final Map<UUID,Integer> spawned=new HashMap<>();
    private BukkitTask task;
    @Override public void enable() { instance=this;task=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.CombatFeedback").runTaskTimer(Eventyr.get(),this::tick,1,2); }
    @Override public void disable() { if(instance==this)instance=null;if(task!=null)task.cancel();hits.values().forEach(h->MFx.remove(h.text));hits.clear();spawned.clear(); }
    @EventHandler public void quit(PlayerQuitEvent e) { Hit h=hits.remove(e.getPlayer().getUniqueId());if(h!=null)MFx.remove(h.text);spawned.remove(e.getPlayer().getUniqueId()); }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageEvent e) {
        if(!(e.getEntity() instanceof LivingEntity target) || !(e.getDamageSource().getCausingEntity() instanceof Player p))return;
        // Boss directors report the damage removed from their virtual pool, never the proxy's 0.001 hurt tick.
        if(WatcherModule.isProxy(target)
                || target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS)
                || target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY))return;
        record(p,target,e.getFinalDamage());
    }

    public static void show(Player owner,LivingEntity target,double amount) {
        // This director entry point receives committed virtual HP loss even when damage numbers are disabled.
        dk.ondskabensherre.eventyr.ability.sig.SignatureAbilities.acceptedDamage(owner,target,amount);
        if(instance!=null)instance.record(owner,target,amount);
    }

    private void record(Player p,LivingEntity target,double amount) {
        if(!Double.isFinite(amount) || amount<=0 || !p.isOnline() || p.isDead()
                || target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.mob.MobModule.DUMMY)) return;
        int now=Bukkit.getCurrentTick();
        Hit h=hits.get(p.getUniqueId());
        // An area hit keeps its first victim's number; visiting a crowd cannot spawn/remove one per victim.
        if(h!=null && !h.target.equals(target) && now-spawned.getOrDefault(p.getUniqueId(),-1000)<6)return;
        if(h!=null && (!h.target.equals(target) || !h.text.isValid())) { MFx.remove(h.text);hits.remove(p.getUniqueId());h=null; }
        if(h==null) {
            if(hits.size()>=LIMIT || now-spawned.getOrDefault(p.getUniqueId(),-1000)<6 || !target.getLocation().isChunkLoaded())return;
            Cine.Cast cast=new Cine.Cast(p,false);
            if(!cast.room(1))return;
            h=new Hit(p,target,MFx.own(p,Gavel.label(target.getLocation().add(0,target.getHeight()+0.4,0),"",0xFFE0A6)));
            hits.put(p.getUniqueId(),h);
            spawned.put(p.getUniqueId(),now);
        }
        if(now-h.numberAt>=6) { h.total=0;h.numberAt=now; }
        h.total+=amount;h.until=now+16;
        h.text.text(Component.text(String.format(Locale.ROOT,"−%.1f HP",h.total),TextColor.color(0xFFE0A6)));
        if(now>=h.nextSound) {
            p.playSound(p.getLocation(),Sound.ENTITY_ARROW_HIT_PLAYER,0.2f,1.5f);
            h.nextSound=now+6;
        }
    }
    private void tick() {
        int now=Bukkit.getCurrentTick();
        hits.values().removeIf(h->{
            if(now>=h.until || !h.owner.isOnline() || h.owner.isDead() || !h.target.isValid() || h.target.isDead()
                    || !h.text.isValid() || !h.owner.getWorld().equals(h.target.getWorld()) || !h.target.getLocation().isChunkLoaded()) {
                MFx.remove(h.text);return true;
            }
            h.text.teleport(h.target.getLocation().add(0,h.target.getHeight()+0.4+(16-(h.until-now))*0.02,0));
            return false;
        });
    }
}
