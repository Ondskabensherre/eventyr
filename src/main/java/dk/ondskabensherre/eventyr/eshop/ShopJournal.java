package dk.ondskabensherre.eventyr.eshop;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.admin.PlayerCommit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Write-ahead economy ledger. Inventory and receipt marker share one verified, forced player save. */
final class ShopJournal {
    private static final NamespacedKey MARK = Keys.key("eshop95_receipt");
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file = Eventyr.get().getDataPath().resolve("eshop-economy-journal.json");
    private final Map<String, Row> rows = new LinkedHashMap<>();
    private final Set<UUID> blocked = new HashSet<>();
    final Set<String> countdowns = new HashSet<>();
    private boolean writable = true;
    static final class Row {
        String id, owner, purpose, offer, day, afterHash;
        boolean applied, done, cancelled;
        int refund;
    }
    void load() {
        try {
            if (!Files.exists(file)) return;
            JsonObject obj=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for(var e:obj.entrySet()) {
                Row r=JSON.fromJson(e.getValue(),Row.class);
                UUID.fromString(r.owner); UUID.fromString(r.id);
                if(!e.getKey().equals(r.id)||r.purpose==null||r.refund<0||r.refund>100000)throw new IllegalStateException("invalid receipt");
                if(r.afterHash==null||!r.afterHash.matches("[0-9a-f]{64}"))throw new IllegalStateException("invalid inventory digest");
                rows.put(r.id,r);
            }
        } catch(Exception e){writable=false;Eventyr.get().getLogger().severe("Emerald economy journal unavailable: "+e);}
    }
    private boolean save() {
        if(!writable)return false;
        try {
            Files.createDirectories(file.getParent());Path temp=file.resolveSibling(file.getFileName()+".tmp");
            byte[] data=JSON.toJson(rows).getBytes(StandardCharsets.UTF_8);
            try(var ch=FileChannel.open(temp,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE)){
                ByteBuffer bytes=ByteBuffer.wrap(data);while(bytes.hasRemaining())ch.write(bytes);ch.force(true);
            }
            try{Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
            return true;
        }catch(Exception e){writable=false;Eventyr.get().getLogger().severe("Emerald journal save failed: "+e);return false;}
    }
    static String day(){return LocalDate.now(ZoneId.of("Europe/Copenhagen")).toString();}
    boolean ready(Player p){return writable&&!blocked.contains(p.getUniqueId());}
    int bought(UUID player,String offer,boolean lifetime){
        return (int)rows.values().stream().filter(r->!r.cancelled&&r.purpose.equals("purchase")&&r.owner.equals(player.toString())
                &&Objects.equals(r.offer,offer)&&(lifetime||day().equals(r.day))).count();
    }
    int ticketsToday(UUID player){return (int)rows.values().stream().filter(r->!r.cancelled&&r.purpose.equals("purchase")&&r.owner.equals(player.toString())
            &&r.offer!=null&&r.offer.startsWith("utility.colosseum")&&day().equals(r.day)).count();}
    /** No world side effects occur before the durable debit; callers must revalidate their quoted item. */
    Row edit(Player p,ItemStack[] before,ItemStack[] after,String purpose,String offer,int refund){
        if(!ready(p)||!Arrays.equals(before,p.getInventory().getStorageContents()))return null;
        Row r=new Row();r.id=UUID.randomUUID().toString();r.owner=p.getUniqueId().toString();r.day=day();r.purpose=purpose;r.offer=offer;r.refund=refund;
        r.afterHash=digest(ItemStack.serializeItemsAsBytes(normalize(after)));
        rows.put(r.id,r);if(!save()){rows.remove(r.id);return null;}
        blocked.add(p.getUniqueId());
        p.getInventory().setStorageContents(after);p.getPersistentDataContainer().set(MARK,PersistentDataType.STRING,r.id);
        Map<NamespacedKey,Object> markers=new HashMap<>();markers.put(MARK,r.id);
        if(purpose.equals("purchase") && offer!=null && offer.startsWith("vehicles.")){
            String machine=offer.substring(9);
            if(Set.of("helicopter","speedboat","submarine","balloon","motorbike").contains(machine)){
                NamespacedKey owned=Keys.key("machine95_owned_"+machine);
                p.getPersistentDataContainer().set(owned,PersistentDataType.BYTE,(byte)1);markers.put(owned,(byte)1);
            }
        }
        try{
            PlayerCommit.save(p,markers);r.applied=true;r.done=!purpose.equals("admission");
            if(!save())throw new IllegalStateException("receipt acknowledgement failed");
            blocked.remove(p.getUniqueId());return r;
        }catch(Exception e){protect(p,e);return null;}
    }
    private static String digest(byte[] data){
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));}
        catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    static ItemStack[] copy(ItemStack[] input){ItemStack[] out=new ItemStack[input.length];for(int i=0;i<input.length;i++)out[i]=input[i]==null?null:input[i].clone();return out;}
    private static ItemStack[] normalize(ItemStack[] input){ItemStack[] out=copy(input);for(int i=0;i<out.length;i++)if(out[i]==null)out[i]=ItemStack.empty();return out;}
    boolean finish(String id){Row r=rows.get(id);if(r==null||!r.applied)return false;r.done=true;boolean ok=save();if(!ok)r.done=false;else countdowns.remove(id);return ok;}
    void recover(Player p){
        if(dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(p))return;
        if(!writable){protect(p,new IllegalStateException("journal unavailable"));return;}
        // Reconcile EVERY player save first, including a refund whose acknowledgement was interrupted.
        // A refund intent may appear after its original admission in insertion order.
        for(Row r:new ArrayList<>(rows.values())){
            if(!r.owner.equals(p.getUniqueId().toString())||r.cancelled||r.done||r.applied)continue;
            if(r.id.equals(p.getPersistentDataContainer().get(MARK,PersistentDataType.STRING))){
                try{PlayerCommit.save(p,Map.of(MARK,r.id));r.applied=true;r.done=!r.purpose.equals("admission");}
                catch(Exception e){protect(p,e);return;}
            }else r.cancelled=true;
            if(!save()){protect(p,new IllegalStateException("cannot reconcile receipt"));return;}
        }
        blocked.remove(p.getUniqueId());
        for(Row r:new ArrayList<>(rows.values())){
            if(r.owner.equals(p.getUniqueId().toString())&&r.applied&&!r.done&&!r.cancelled
                    &&r.purpose.equals("admission")&&!countdowns.contains(r.id)&&!refund(p,r))return;
        }
    }
    boolean refund(Player p,Row original){
        if(original.done)return true;
        String ref="refund:"+original.id;
        boolean paid=rows.values().stream().anyMatch(r->!r.cancelled&&r.applied&&Objects.equals(r.offer,ref));
        if(!paid){
            ItemStack[] before=p.getInventory().getStorageContents(),after=copy(before);
            List<ItemStack> change=new ArrayList<>();int blocks=original.refund/9,loose=original.refund%9;
            while(blocks>0){int n=Math.min(64,blocks);change.add(ItemStack.of(org.bukkit.Material.EMERALD_BLOCK,n));blocks-=n;}
            if(loose>0)change.add(ItemStack.of(org.bukkit.Material.EMERALD,loose));
            if(!EshopModule.fit(after,change).isEmpty()){
                p.sendMessage(net.kyori.adventure.text.Component.text("Free two inventory slots: your "+original.refund+" emerald ticket refund is waiting."));return false;
            }
            if(edit(p,before,after,"refund",ref,0)==null)return false;
        }
        if(!finish(original.id))return false;
        p.sendMessage(net.kyori.adventure.text.Component.text("Colosseum admission refunded: "+original.refund+" emeralds."));return true;
    }
    private void protect(Player p,Exception e){
        blocked.add(p.getUniqueId());Eventyr.get().getLogger().severe("Protected Emerald transaction for "+p.getUniqueId()+": "+e);
        p.kick(net.kyori.adventure.text.Component.text("Emerald transaction recovery pending. Rejoin to retry safely."));
    }
}
