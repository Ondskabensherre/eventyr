package dk.ondskabensherre.eventyr.end;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;

/** The tuning garden is a short memory puzzle with a readable score and durable per-player rewards. */
public final class EndPuzzle implements dk.ondskabensherre.eventyr.Module,Listener {
    @Override public void disable(){for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof Score)p.closeInventory();}
    private static final class Score implements InventoryHolder {
        Inventory inv;final Location at;final int[] notes;int progress;
        Score(Location at){this.at=at;int seed=Math.floorMod(at.getBlockX()*31+at.getBlockZ(),4);notes=new int[]{seed,(seed+2)%4,(seed+1)%4,(seed+3)%4};}
        public Inventory getInventory(){return inv;}
    }
    static Inventory open(Player p,Location at){
        Score s=new Score(at);s.inv=Bukkit.createInventory(s,9,Component.text("Tuning Garden | remember the score"));
        Material[] colors={Material.LIME_STAINED_GLASS_PANE,Material.CYAN_STAINED_GLASS_PANE,Material.YELLOW_STAINED_GLASS_PANE,Material.PURPLE_STAINED_GLASS_PANE};
        for(int i=0;i<4;i++){var item=new ItemStack(colors[i]);int note=i;item.editMeta(m->m.displayName(Component.text("Note "+(note+1))));s.inv.setItem(i+2,item);}
        p.sendMessage(Component.text("Score: "+Arrays.toString(Arrays.stream(s.notes).map(n->n+1).toArray())+". Play the four notes in order."));return s.inv;
    }
    @EventHandler public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder() instanceof Score s))return;e.setCancelled(true);
        if(!(e.getWhoClicked() instanceof Player p)||e.getRawSlot()<2||e.getRawSlot()>5||p.getWorld()!=s.at.getWorld()||p.getLocation().distanceSquared(s.at)>64)return;
        int note=e.getRawSlot()-2;p.playSound(p.getLocation(),Sound.BLOCK_NOTE_BLOCK_CHIME,1,(float)Math.pow(2,note/6d));
        if(note!=s.notes[s.progress]){s.progress=0;p.sendMessage(Component.text("Dissonance. Begin again."));return;}
        if(++s.progress<4)return;
        String receipt="garden63:"+s.at.getWorld().getUID()+":"+s.at.getBlockX()+":"+s.at.getBlockZ()+":"+p.getUniqueId();
        if(CrateModule.awardEnd(p.getUniqueId(),receipt,EndLoot.rewards("tuning_garden"))){p.closeInventory();EndOverhaul.discover(p,"tuning_garden");p.sendMessage(Component.text("The reef remembers your song. Its prism cache is yours."));}else{s.progress=0;p.sendMessage(Component.text("Your cache is waiting for storage. Play the score again shortly."));}
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof Score)e.setCancelled(true);}
}
