package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Admin testing aid. /cd resets your ability cooldowns (or a player's: /cd reset <player>); /cd off keeps them at zero
 * while you test, /cd on brings them back. Not persistent: a restart turns cooldowns back on for everyone.
 */
public final class CooldownCommand implements Module {

    private final Set<UUID> free = new HashSet<>();
    private BukkitTask task;

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("cd")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> reset(ctx.getSource().getSender(), self(ctx.getSource().getSender())))
                .then(Commands.literal("reset")
                        .executes(ctx -> reset(ctx.getSource().getSender(), self(ctx.getSource().getSender())))
                        .then(Commands.argument("player", ArgumentTypes.player()).executes(ctx -> reset(ctx.getSource().getSender(),
                                ctx.getArgument("player", PlayerSelectorArgumentResolver.class).resolve(ctx.getSource())))))
                .then(Commands.literal("off").executes(ctx -> toggle(ctx.getSource().getSender(), true)))
                .then(Commands.literal("on").executes(ctx -> toggle(ctx.getSource().getSender(), false))),
                "Reset or switch off ability cooldowns while testing (admin)");
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.admin.CooldownCommand").runTaskTimer(Eventyr.get(), () -> {
            AbilityModule am = AbilityModule.get();
            if (am == null || free.isEmpty()) return;
            for (UUID id : free) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) am.resetCooldowns(p);
            }
        }, 1L, 1L);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        free.clear();
    }

    private static List<Player> self(CommandSender s) {
        return s instanceof Player p ? List.of(p) : List.of();
    }

    private static int reset(CommandSender s, List<Player> players) {
        AbilityModule am = AbilityModule.get();
        if (am == null || players.isEmpty()) {
            s.sendMessage(Component.text("Usage: /cd reset <player>", NamedTextColor.RED));
            return 0;
        }
        for (Player p : players) am.resetCooldowns(p);
        s.sendMessage(Component.text("Cooldowns reset for " + players.size() + " player(s).", NamedTextColor.GREEN));
        return 1;
    }

    private int toggle(CommandSender s, boolean off) {
        if (!(s instanceof Player p)) return 0;
        if (off) free.add(p.getUniqueId());
        else free.remove(p.getUniqueId());
        s.sendMessage(Component.text(off ? "Cooldowns OFF for you (testing). /cd on turns them back on." : "Cooldowns back on.",
                off ? NamedTextColor.GOLD : NamedTextColor.GREEN));
        return 1;
    }
}
