package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.persistence.PersistentDataType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Ordinary placeable, breakable, lootable containers; delivery receipts serialize their full block-state payload. */
final class RewardBoxes {
    private RewardBoxes() {}
    static List<ItemStack> pack(List<ItemStack> goods, UUID owner, String name, int wave, ColosseumDef.Rewards rewards) {
        List<ItemStack> out=new ArrayList<>();
        var pool=Pot.bracket(rewards,wave);
        Material color=Material.matchMaterial((pool==null ? "WHITE" : pool.color)+"_SHULKER_BOX");
        if(color==null) color=Material.PURPLE_SHULKER_BOX;
        int count=Math.max(1,(goods.size()+26)/27);
        for(int page=0;page<count;page++) {
            ItemStack item=new ItemStack(color);
            BlockStateMeta meta=(BlockStateMeta)item.getItemMeta();
            ShulkerBox box=(ShulkerBox)meta.getBlockState();
            Component title=Component.text(name+"'s Colosseum Spoils · Pool "+(RewardMath.pool(wave)+1)+" · "+(page+1)+"/"+count,NamedTextColor.GOLD);
            box.customName(title);
            for(int slot=0;slot<27 && page*27+slot<goods.size();slot++) box.getInventory().setItem(slot,goods.get(page*27+slot).clone());
            meta.setBlockState(box);
            meta.displayName(title);
            meta.setEnchantmentGlintOverride(true);
            meta.lore(List.of(Component.text("Wave "+wave+" · "+(pool==null?"Spoils":pool.name),NamedTextColor.YELLOW),
                    Component.text("Your share: 75% even + 25% damage",NamedTextColor.GRAY),
                    Component.text("Place, open and loot your rewards.",NamedTextColor.AQUA)));
            meta.getPersistentDataContainer().set(Keys.key("colosseum_reward_owner"),PersistentDataType.STRING,owner.toString());
            meta.getPersistentDataContainer().set(Keys.key("colosseum_reward_pool"),PersistentDataType.INTEGER,RewardMath.pool(wave)+1);
            item.setItemMeta(meta); out.add(item);
        }
        return out;
    }
}
