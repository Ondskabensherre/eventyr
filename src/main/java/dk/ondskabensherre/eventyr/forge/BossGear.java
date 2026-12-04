package dk.ondskabensherre.eventyr.forge;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.boss.BossDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.worldboss.WorldBossDef;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/** Optional boss-owned gear families. One successful crate roll awards one complete set OR one tool. */
public final class BossGear {
    private BossGear() {}
    public static final class Family {
        public String armor_set, tool;
        public int tier=6;
    }
    public static List<ItemStack> roll(Family family,int rolls,RandomGenerator random) {
        if(family==null||family.tier<1||family.tier>8)return List.of();
        boolean won=false;
        for(int i=0;i<rolls;i++)if(random.nextDouble()<.15)won=true;
        if(!won)return List.of();
        var content=Eventyr.get().content();
        var set=family.armor_set==null?null:content.sets.get(family.armor_set);
        boolean armor=set!=null && set.pieces.size()==4;
        boolean tool=family.tool!=null && content.items.containsKey(family.tool);
        if(armor && (!tool||random.nextBoolean())) {
            List<ItemStack> out=new ArrayList<>();
            for(String id:set.pieces) {
                var def=content.items.get(id);
                if(def==null||!def.isArmor()||def.tier>family.tier||def.isMythic()||def.isAscended()||"secret".equals(def.rarity)||"immortal".equals(def.rarity))return List.of();
                ItemStack item=ItemModule.get().create(id,1);
                while(ArmorStats.tier(item)<family.tier)ArmorStats.forge(item,ArmorStats.tier(item)+1);
                out.add(item);
            }
            return out;
        }
        if(tool) {
            var d=content.items.get(family.tool);
            if(d.isTool()&&d.tier==family.tier&&!d.isMythic()&&!d.isAscended()&&!"secret".equals(d.rarity)&&!"immortal".equals(d.rarity))return List.of(ItemModule.get().create(d.id,1));
        }
        return List.of();
    }
    /** Structure bosses share the existing themed crate pipeline and its durable full-inventory delivery. */
    public static WorldBossDef theme(BossDef def) {
        WorldBossDef theme=new WorldBossDef();theme.id=def.id;theme.name=def.displayName();theme.gear=def.gear;
        theme.loot_armor_tier=def.loot_armor_tier;theme.trophy=def.trophy;
        theme.color="#B96CFF";theme.tier=def.tier;
        List<WorldBossDef.Stack> materials=new ArrayList<>();List<String> gear=new ArrayList<>();
        for(var d:def.drops) {
            if(d.item==null||!dk.ondskabensherre.eventyr.loot.LootPolicy.allows(d.item))continue;
            String id=d.item.replace("eventyr:","");
            if(Eventyr.get().content().materials.containsKey(id)) {
                WorldBossDef.Stack s=new WorldBossDef.Stack();s.item=d.item;s.min=d.min;s.max=d.max;s.chance=d.chance>0?d.chance:1;materials.add(s);
            } else if(Eventyr.get().content().items.containsKey(id)) {
                var item=Eventyr.get().content().items.get(id);
                if(item.isMythic()||item.isAscended()||"secret".equals(item.rarity)||"immortal".equals(item.rarity))continue;
                if(d.item.equals(def.trophy)) {
                    WorldBossDef.Stack s=new WorldBossDef.Stack();s.item=d.item;s.min=1;s.max=1;materials.add(s);
                } else if(item.isArmor()) {
                    var armor=new ArrayList<>(theme.rewards.armor);armor.add(d.item);theme.rewards.armor=armor;
                } else {
                    gear.add(d.item);
                    if(item.isWeapon()&&theme.rewards.signature==null)theme.rewards.signature=d.item;
                }
            }
        }
        if(materials.isEmpty()) {WorldBossDef.Stack s=new WorldBossDef.Stack();s.item="minecraft:emerald";s.min=4;s.max=8;materials.add(s);}
        theme.rewards.materials=materials;theme.rewards.exclusives=gear;
        return theme;
    }
}
