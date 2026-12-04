package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Celebrate a rare rolled prize only after it actually reaches inventory. Storage transfers cannot replay it. */
public final class RareFinds implements Module, Listener {
    private static final org.bukkit.NamespacedKey FIND = Keys.key("rare_find");
    private final Map<UUID,Long> last = new HashMap<>();
    private final Set<UUID> pending = new HashSet<>();
    private BukkitTask task;

    public static boolean qualifies(String rarity, double chance) {
        return Double.isFinite(chance) && chance > 0 && chance <= 0.025
                && Set.of("epic","legendary","boss").contains(rarity == null ? "" : rarity);
    }

    /** With-replacement loot: at least one success, averaged over the uniformly selected roll count. */
    public static double chance(double weight,double total,int lo,int hi) {
        if(!Double.isFinite(weight) || !Double.isFinite(total) || weight<=0 || total<weight || lo<0 || hi<lo || hi-lo>1000)return 0;
        double miss=0;
        for(int n=lo;n<=hi;n++)miss+=Math.pow(1-weight/total,n)/(hi-lo+1);
        return Math.max(0,Math.min(1,1-miss));
    }

    public static void mark(ItemStack stack, double chance) {
        ItemDef d = ItemModule.defOf(stack);
        if (d == null || !qualifies(d.rarity, chance)) return;
        stack.editPersistentDataContainer(p -> p.set(FIND, PersistentDataType.BYTE, (byte)1));
    }

    @Override public void enable() {
        for(Player p:Bukkit.getOnlinePlayers()) pending.add(p.getUniqueId());
        task=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.loot.RareFinds").runTaskTimer(Eventyr.get(),this::tick,1,1);
    }
    @Override public void disable() { if(task!=null)task.cancel();pending.clear();last.clear(); }
    @EventHandler public void join(PlayerJoinEvent e) { pending.add(e.getPlayer().getUniqueId()); }
    @EventHandler public void quit(PlayerQuitEvent e) { pending.remove(e.getPlayer().getUniqueId());last.remove(e.getPlayer().getUniqueId()); }
    @EventHandler public void slot(PlayerInventorySlotChangeEvent e) {
        if(e.getNewItemStack().getPersistentDataContainer().has(FIND)) pending.add(e.getPlayer().getUniqueId());
    }
    private void tick() {
        if(pending.isEmpty())return;
        Set<UUID> scan=new HashSet<>(pending);pending.clear();
        for(UUID id:scan) {
            Player p=Bukkit.getPlayer(id);if(p==null || p.isDead())continue;
            ItemDef found=null;
            for(int slot=0;slot<p.getInventory().getSize();slot++) {
                ItemStack stack=p.getInventory().getItem(slot);
                if(stack==null || !stack.getPersistentDataContainer().has(FIND))continue;
                ItemDef d=ItemModule.defOf(stack);
                stack.editPersistentDataContainer(data->data.remove(FIND));
                p.getInventory().setItem(slot,stack);
                if(d!=null && qualifies(d.rarity,0.01)) found=d;
            }
            if(found==null || Bukkit.getCurrentTick()-last.getOrDefault(id,-1000L)<600)continue;
            last.put(id,(long)Bukkit.getCurrentTick());
            Component line=Component.text("✦ "+p.getName()+" found "+found.name+"!",TextColor.color(0xEBCB7A));
            for(Player viewer:p.getWorld().getPlayers()) if(viewer.getLocation().distanceSquared(p.getLocation())<=32*32) viewer.sendMessage(line);
            p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING,p.getLocation().add(0,1,0),24,0.4,0.6,0.4,0.08);
            p.getWorld().playSound(p.getLocation(),Sound.UI_TOAST_CHALLENGE_COMPLETE,0.6f,1.25f);
        }
    }
}
