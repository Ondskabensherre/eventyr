package dk.ondskabensherre.eventyr.backpack;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** /backpack: open the worn backpack (else the one you hold or the first in your inventory), wear / unequip; admins can give. */
final class PackCommand {
    private PackCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> tree(BackpackModule module) {
        return Commands.literal("backpack")
                .executes(ctx -> open(ctx, module, false))
                .then(Commands.literal("open").executes(ctx -> open(ctx, module, false)))
                .then(Commands.literal("settings").executes(ctx -> open(ctx, module, true)))
                .then(Commands.literal("wear").executes(ctx -> wear(ctx, module)))
                .then(Commands.literal("unequip").executes(ctx -> unequip(ctx, module)))
                .then(Commands.literal("off").executes(ctx -> unequip(ctx, module)))
                .then(Commands.literal("remove").executes(ctx -> unequip(ctx, module)))
                .then(Commands.literal("takeoff").executes(ctx -> unequip(ctx, module)))
                .then(Commands.literal("crafttest").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> { ctx.getSource().getSender().sendMessage(module.craftTest()); return 1; }))
                .then(Commands.literal("give")
                        .requires(s -> s.getSender().isOp() || s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("what", StringArgumentType.word())
                                .suggests((ctx, b) -> {
                                    for (String id : module.giveable()) b.suggest(id);
                                    return b.buildFuture();
                                })
                                .executes(ctx -> give(ctx, module, null, 1))
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .suggests((ctx, b) -> {
                                            for (Player p : Bukkit.getOnlinePlayers()) b.suggest(p.getName());
                                            return b.buildFuture();
                                        })
                                        .executes(ctx -> give(ctx, module, StringArgumentType.getString(ctx, "player"), 1))
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 16))
                                                .executes(ctx -> give(ctx, module, StringArgumentType.getString(ctx, "player"),
                                                        IntegerArgumentType.getInteger(ctx, "amount")))))));
    }

    private static int open(CommandContext<CommandSourceStack> ctx, BackpackModule module, boolean settings) {
        if (!(ctx.getSource().getSender() instanceof Player p)) {
            say(ctx.getSource().getSender(), "Only players have a backpack.", NamedTextColor.RED);
            return 0;
        }
        int slot = Backpacks.back(p) != null ? PackView.BACK : BackpackModule.heldOrFirst(p);
        if (slot < PackView.BACK) {
            say(p, "You are not carrying a backpack.", NamedTextColor.RED);
            return 0;
        }
        module.open(p, slot, settings);
        return 1;
    }

    private static int wear(CommandContext<CommandSourceStack> ctx, BackpackModule module) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        int slot = BackpackModule.heldOrFirst(p);
        if (slot < 0) {
            say(p, "You are not carrying a backpack.", NamedTextColor.RED);
            return 0;
        }
        return module.equipFromSlot(p, slot) ? 1 : 0;
    }

    private static int unequip(CommandContext<CommandSourceStack> ctx, BackpackModule module) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        if (Backpacks.back(p) == null) {
            say(p, "Your back slot is empty.", NamedTextColor.RED);
            return 0;
        }
        p.closeInventory(); // an open backpack window would block taking it off
        boolean ok = module.unequip(p);
        if (ok) say(p, "Backpack taken off and put in your inventory.", NamedTextColor.GREEN);
        return ok ? 1 : 0;
    }

    private static int give(CommandContext<CommandSourceStack> ctx, BackpackModule module, String playerName, int amount) {
        CommandSender sender = ctx.getSource().getSender();
        Player target = playerName == null ? (sender instanceof Player p ? p : null) : Bukkit.getPlayerExact(playerName);
        if (target == null) {
            say(sender, "Name an online player.", NamedTextColor.RED);
            return 0;
        }
        String what = StringArgumentType.getString(ctx, "what");
        for (int i = 0; i < amount; i++) {
            ItemStack item = module.create(what);
            if (item == null) {
                say(sender, "Unknown backpack or upgrade: " + what + " (" + String.join(", ", module.giveable()) + ")", NamedTextColor.RED);
                return 0;
            }
            for (ItemStack left : target.getInventory().addItem(item).values()) target.getWorld().dropItemNaturally(target.getLocation(), left);
        }
        say(sender, "Gave " + amount + " x " + what + " to " + target.getName() + ".", NamedTextColor.GREEN);
        return 1;
    }

    private static void say(CommandSender to, String text, NamedTextColor color) {
        to.sendMessage(Component.text(text, color));
    }
}
