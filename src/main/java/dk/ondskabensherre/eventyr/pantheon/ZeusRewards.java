package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import java.util.*;

/** Staged private boss loot. Practice never calls this path. Armor materials are guaranteed first. */
public final class ZeusRewards {
    public static final String SPEAR="fallen_skybolt";
    private ZeusRewards(){}
    public static ItemDef definition(String id) {
        if(!SPEAR.equals(id))return null;
        ItemDef d=new ItemDef();d.id=id;d.name="Fallen Skybolt";d.type="spear";d.tier=9;d.rarity="boss";d.element="storm";
        d.stats=Map.of("damage",30d,"attack_speed",1.1,"durability",4800d);
        d.lore="F: lock a three-block sky mark six blocks ahead. After 1.8s, 22 armor-aware damage to at most two targets. 20s rest.";return d;
    }
    static Map<String,Integer> roll(Random random){Map<String,Integer> out=new LinkedHashMap<>();out.put(ThorRewards.METAL,8+random.nextInt(5));if(random.nextDouble()<.08)out.put(SPEAR,1);return out;}
    static void award(Map<UUID,Double> contributions) {
        if(!PantheonModule.enabled())return;
        contributions.forEach((id,amount)->{var p=Bukkit.getPlayer(id);if(p==null||amount<=0)return;
            roll(new Random()).forEach((item,count)->dk.ondskabensherre.eventyr.util.ReturnTickets.give(p,ItemModule.get().create(item,count)));
        });
    }
}
