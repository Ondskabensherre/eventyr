package dk.ondskabensherre.eventyr.eshop;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.artifact.ArtifactModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.forge.ArmorForge;
import dk.ondskabensherre.eventyr.reforge.ReforgeModule;
import dk.ondskabensherre.eventyr.minigame.MinigameModule;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import java.util.*;

/** Task 95 counter services: quoted inventory selection, explicit confirmation and durable receipt recovery. */
final class ShopServices implements Listener {
    private static final Set<String> IDS=Set.of("helicopter","speedboat","submarine","balloon","motorbike",
            "artifact_token","forge_token","reforge_token","colosseum20","colosseum40");
    private ShopJournal journal;
    private final Set<org.bukkit.scheduler.BukkitTask> jobs=new HashSet<>();
    private final EshopModule mod;
    ShopServices(EshopModule mod){this.mod=mod;}
    void enable(){journal=new ShopJournal();journal.load();Bukkit.getPluginManager().registerEvents(this,Eventyr.get());for(Player p:Bukkit.getOnlinePlayers())journal.recover(p);}
    void disable(){for(var job:jobs)job.cancel();jobs.clear();journal.countdowns.clear();for(Player p:Bukkit.getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu)p.closeInventory();HandlerList.unregisterAll(this);}
    private void later(Runnable action){
        org.bukkit.scheduler.BukkitTask[] ref=new org.bukkit.scheduler.BukkitTask[1];
        ref[0]=dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.eshop.ShopServices").runTask(Eventyr.get(),()->{jobs.remove(ref[0]);action.run();});jobs.add(ref[0]);
    }
    void recover(Player player){journal.recover(player);}
    static boolean managed(String ref){return ref!=null&&ref.startsWith("exclusive:")&&IDS.contains(ref.substring(10));}
    int left(UUID id,EshopModule.Offer offer){
        int left=offer.cap()>0?Math.max(0,offer.cap()-journal.bought(id,offer.key(),offer.lifetime())):Integer.MAX_VALUE;
        if(offer.entry().item.startsWith("exclusive:colosseum"))left=Math.min(left,Math.max(0,1-journal.ticketsToday(id)));
        return left;
    }
    EshopModule.Result buy(Player p,EshopModule.Offer offer){
        journal.recover(p);if(!journal.ready(p))return EshopModule.Result.STORAGE;
        if(MinigameModule.inventoryProtected(p)||ColosseumModule.inRun(p))return EshopModule.Result.OFFLINE;
        if(left(p.getUniqueId(),offer)<=0)return EshopModule.Result.CAP;
        ItemStack[] before=p.getInventory().getStorageContents();var cls=EshopModule.classify(before);
        if(EmeraldPayment.balance(cls)<offer.price())return EshopModule.Result.FUNDS;
        var plan=EmeraldPayment.plan(cls,offer.price());if(plan==null)return EshopModule.Result.CHANGE_ROOM;
        ItemStack[] after=EshopModule.applyPlan(before,cls,plan);List<ItemStack> goods=mod.build(offer.entry().item,offer.entry().amount);
        if(goods==null)return EshopModule.Result.GONE;
        if(offer.entry().category.equals("vehicles"))for(ItemStack key:goods)
            key.editPersistentDataContainer(pdc->pdc.set(dk.ondskabensherre.eventyr.Keys.key("machine95_owner"),org.bukkit.persistence.PersistentDataType.STRING,p.getUniqueId().toString()));
        // A journaled sale has exactly one player-save boundary. No external overflow queue can split it.
        if(!EshopModule.fit(after,goods).isEmpty())return EshopModule.Result.NO_ROOM;
        if(journal.edit(p,before,after,"purchase",offer.key(),0)==null)return EshopModule.Result.RECOVERY;
        p.playSound(p.getLocation(),Sound.ENTITY_VILLAGER_YES,.8f,1.15f);
        Eventyr.get().getLogger().info("ESHOP95 BUY "+p.getUniqueId()+" "+offer.key()+" emeralds="+offer.price());
        return EshopModule.Result.OK;
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void use(PlayerInteractEvent e){
        if(e.getHand()!=EquipmentSlot.HAND||!e.getAction().isRightClick())return;
        String id=Exclusives.idOf(e.getItem());if(id==null||!IDS.contains(id)||id.equals("helicopter")||id.equals("speedboat")||id.equals("submarine")||id.equals("balloon")||id.equals("motorbike"))return;
        e.setCancelled(true);Player p=e.getPlayer();if(dk.ondskabensherre.eventyr.util.Input.skip(p))return;dk.ondskabensherre.eventyr.util.Input.claim(p);
        journal.recover(p);if(!usable(p))return;
        new Menu(p,id).open();
    }
    private boolean usable(Player p){return p.isOnline()&&!p.isDead()&&p.getGameMode()!=GameMode.SPECTATOR&&journal.ready(p)&&!MinigameModule.inventoryProtected(p);}
    @EventHandler public void join(PlayerJoinEvent e){journal.recover(e.getPlayer());}
    @EventHandler(priority=EventPriority.LOWEST)
    public void click(InventoryClickEvent e){
        if(!(e.getView().getTopInventory().getHolder(false) instanceof Menu m))return;
        e.setCancelled(true);if(!m.player.getUniqueId().equals(e.getWhoClicked().getUniqueId())||!usable(m.player))return;
        if(e.getClick()!=ClickType.LEFT&&e.getClick()!=ClickType.RIGHT)return;
        if(e.getRawSlot()==15){later(()->m.player.closeInventory());return;}
        if(e.getClickedInventory()==m.player.getInventory()&&e.getSlot()>=0&&e.getSlot()<36&&!m.ticket){m.select(e.getSlot());return;}
        if(e.getRawSlot()==11&&m.armed){m.armed=false;m.confirm();}
    }
    @EventHandler(priority=EventPriority.LOWEST)public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder(false) instanceof Menu)e.setCancelled(true);}
    private static ItemStack icon(Material mat,String title,String... lines){ItemStack s=ItemStack.of(mat);s.editMeta(meta->{meta.displayName(Component.text(title,NamedTextColor.GOLD));meta.lore(Arrays.stream(lines).map(Component::text).toList());});return s;}
    private final class Menu implements InventoryHolder {
        final Player player;final String kind;final int tokenSlot;final ItemStack token;
        final boolean ticket;final Inventory inv;int targetSlot=-1;ItemStack quoted;boolean armed;
        Menu(Player p,String k){player=p;kind=k;tokenSlot=p.getInventory().getHeldItemSlot();token=p.getInventory().getItem(tokenSlot).clone();ticket=k.startsWith("colosseum");inv=Bukkit.createInventory(this,27,Component.text(ticket?"Confirm Colosseum admission":"Select an upgrade target"));}
        public Inventory getInventory(){return inv;}
        void open(){draw();player.openInventory(inv);}
        void draw(){
            inv.clear();inv.setItem(15,icon(Material.RED_CONCRETE,"Cancel","Nothing is consumed."));inv.setItem(4,token.clone());
            if(ticket){int wave=wave();inv.setItem(13,icon(Material.GOLDEN_HELMET,"Begin at wave "+wave,"Party: eligible players on the arena floor.","Skipped waves give no rewards.","Failure/interrupted countdown refunds "+price()+" emeralds.","Mid-run use is refused; ticket stays."));armed=true;}
            else if(quoted!=null){inv.setItem(13,quoted.clone());armed=true;}
            else {inv.setItem(13,icon(Material.BOOK,"Click an item in your inventory below",kind.equals("artifact_token")?"One artifact: +1 level, cap 5.":kind.equals("forge_token")?"One armor piece: +1 tier, cap T8; all gates apply.":"One mythic: random NEW prefix; gems remain.","Keep this token in its original slot."));armed=false;}
            inv.setItem(11,icon(armed?Material.LIME_CONCRETE:Material.GRAY_CONCRETE,armed?"Confirm: consume ONE "+(ticket?"ticket":"token"):"Select a target first",kind.equals("reforge_token")?"Random roll: can be better or worse. No preview rerolls.":"The selected item is checked again when you confirm."));
        }
        int wave(){return kind.equals("colosseum40")?40:20;}int price(){return wave()==40?600:300;}
        void select(int slot){
            ItemStack current=player.getInventory().getItem(slot);if(slot==tokenSlot||!eligible(current)){player.sendMessage(Component.text("That item cannot use this token (cap, type or progression gate).",NamedTextColor.RED));return;}
            targetSlot=slot;quoted=current.clone();draw();
        }
        boolean eligible(ItemStack s){if(s==null||s.isEmpty()||s.getAmount()!=1)return false;return switch(kind){case "artifact_token"->ArtifactModule.tokenLevelUp(s)!=null;case "forge_token"->ArmorForge.tokenUpgrade(player,s)!=null;case "reforge_token"->ReforgeModule.tokenEligible(s);default->false;};}
        void confirm(){
            if(!usable(player)||!token.equals(player.getInventory().getItem(tokenSlot))){close("Your token moved. Open it again.");return;}
            if(ColosseumModule.inRun(player)){close("Tickets and upgrades cannot be used during a run. Nothing was consumed.");return;}
            ItemStack[] before=player.getInventory().getStorageContents(),after=ShopJournal.copy(before);
            after[tokenSlot].setAmount(after[tokenSlot].getAmount()-1);
            if(ticket){
                var arena=Eventyr.get().module(ColosseumModule.class);
                String problem=arena==null?"Arena unavailable.":arena.ticketProblem(player);
                // Busy runs do not accept admission or consume a ticket, even from spectators.
                if(problem!=null&&problem.contains("run is already")){close(problem);return;}
                ShopJournal.Row receipt=journal.edit(player,before,after,"admission",null,price());if(receipt==null)return;
                journal.countdowns.add(receipt.id);
                boolean started=false;
                try{started=problem==null&&arena.startTicket(player,wave(),()->{
                    // If the buyer left before the countdown completed, no paid wave starts.
                    if(!player.isOnline())return false;
                    return journal.finish(receipt.id);
                },()->{journal.countdowns.remove(receipt.id);if(player.isOnline())journal.recover(player);});}catch(RuntimeException ex){Eventyr.get().getLogger().warning("Paid admission failed: "+ex);}
                if(!started){journal.countdowns.remove(receipt.id);journal.refund(player,receipt);close(problem==null?"Admission failed; your refund is journaled.":problem);}
                else {close("Countdown begins at wave "+wave()+". Fight to earn that pool's loot.");

                }
                return;
            }
            ItemStack current=player.getInventory().getItem(targetSlot);
            if(quoted==null||!quoted.equals(current)||!eligible(current)){close("The selected item changed or reached its cap. Nothing was consumed.");return;}
            ItemStack result=switch(kind){case "artifact_token"->ArtifactModule.tokenLevelUp(current);case "forge_token"->ArmorForge.tokenUpgrade(player,current);default->ReforgeModule.tokenReroll(current);};
            if(result==null){close("Upgrade unavailable. Nothing was consumed.");return;}
            after[targetSlot]=result;
            if(journal.edit(player,before,after,"upgrade",kind,0)!=null){player.playSound(player.getLocation(),Sound.BLOCK_ANVIL_USE,.8f,1.2f);close("Upgrade applied.");}
        }
        void close(String text){player.sendMessage(Component.text(text,NamedTextColor.GOLD));later(()->player.closeInventory());}
    }
}
