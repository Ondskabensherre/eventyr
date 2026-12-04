package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;

import java.util.List;

/**
 * /repair: fully repairs the item in your main hand (owner 2026-11-03: "command for repairing held item for
 * gabbycph"). Only the names in access.repair may use it; everyone else does not even see the command.
 */
public final class RepairModule implements Module {

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("repair")
                .requires(s -> allowed(s.getSender()))
                .executes(c -> {
                    if (!(c.getSource().getSender() instanceof Player p)) return 0;
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.isEmpty() || !(hand.getItemMeta() instanceof Damageable d) || !d.hasDamage()) {
                        p.sendActionBar(Component.text("Nothing to repair in your hand.", NamedTextColor.GRAY));
                        return 0;
                    }
                    d.setDamage(0);
                    hand.setItemMeta(d);
                    p.sendActionBar(Component.text("Repaired.", NamedTextColor.GREEN));
                    p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_USE, SoundCategory.PLAYERS, 0.6f, 1.4f);
                    return 1;
                }), "Repair the item in your hand");
    }

    private static boolean allowed(CommandSender s) {
        if (!(s instanceof Player p)) return false;
        return OwnerControl.member(p, "access.repair", List.of("gabbycph2018"));
    }
}
