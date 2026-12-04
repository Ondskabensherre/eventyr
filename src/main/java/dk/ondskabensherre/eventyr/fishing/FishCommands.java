package dk.ondskabensherre.eventyr.fishing;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * /fish — level, bestiary summary and server records; /fish bestiary [page]; /fish records.
 * Admin (eventyr.admin): /fish give &lt;species&gt; [mutation] [kg], /fish item &lt;id&gt; [amount], /fish monger.
 */
final class FishCommands {
    private FishCommands() {}

    private static final int PAGE = 12;

    static void register(FishingModule m) {
        SuggestionProvider<CommandSourceStack> species = (ctx, b) -> {
            m.data().species.forEach(s -> { if (s.id.startsWith(b.getRemainingLowerCase())) b.suggest(s.id); });
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> variants = (ctx, b) -> {
            b.suggest("none");
            m.data().variants.forEach(v -> { if (v.id.startsWith(b.getRemainingLowerCase())) b.suggest(v.id); });
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> items = (ctx, b) -> {
            for (String id : itemIds(m.data())) if (id.startsWith(b.getRemainingLowerCase())) b.suggest(id);
            return b.buildFuture();
        };
        CommandHub.register(Commands.literal("fish")
                .executes(ctx -> summary(m, ctx.getSource().getSender()))
                .then(Commands.literal("bestiary")
                        .executes(ctx -> bestiary(m, ctx.getSource().getSender(), 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> bestiary(m, ctx.getSource().getSender(), IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("records").executes(ctx -> records(m, ctx.getSource().getSender(), 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1)).executes(ctx -> records(m, ctx.getSource().getSender(), IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("give").requires(FishCommands::admin)
                        .then(Commands.argument("species", StringArgumentType.word()).suggests(species)
                                .executes(ctx -> give(m, ctx, null, null))
                                .then(Commands.argument("mutation", StringArgumentType.word()).suggests(variants)
                                        .executes(ctx -> give(m, ctx, StringArgumentType.getString(ctx, "mutation"), null))
                                        .then(Commands.argument("kg", DoubleArgumentType.doubleArg(0.01))
                                                .executes(ctx -> give(m, ctx, StringArgumentType.getString(ctx, "mutation"),
                                                        DoubleArgumentType.getDouble(ctx, "kg")))))))
                .then(Commands.literal("item").requires(FishCommands::admin)
                        .then(Commands.argument("id", StringArgumentType.word()).suggests(items)
                                .executes(ctx -> item(m, ctx, 1))
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 64))
                                        .executes(ctx -> item(m, ctx, IntegerArgumentType.getInteger(ctx, "amount"))))))
                .then(Commands.literal("monger").requires(FishCommands::admin).executes(ctx -> monger(m, ctx.getSource().getSender()))),
                "Fishing: level, bestiary and records");
    }

    private static boolean admin(CommandSourceStack src) {
        return src.getSender().hasPermission("eventyr.admin");
    }

    private static List<String> itemIds(FishingData d) {
        List<String> out = new ArrayList<>();
        d.rods.forEach(r -> out.add("rod_" + r.id));
        d.baits.forEach(b -> out.add("bait_" + b.id));
        d.gear.forEach(g -> { if (!g.type.equals("internal")) out.add(g.id); });
        d.species.forEach(sp -> { if (sp.isWeapon()) out.add("weapon_" + sp.id); });
        return out;
    }

    private static Component t(String s, TextColor c) {
        return Component.text(s, c);
    }

    private static int summary(FishingModule m, CommandSender sender) {
        FishingData d = m.data();
        sender.sendMessage(t("🎣 Fishing", TextColor.color(0x9FE9D8)).decorate(TextDecoration.BOLD));
        if (sender instanceof Player p) {
            int level = Progress.level(p), xp = Progress.xp(p), need = Progress.needed(d.settings, level);
            Set<String> caught = Progress.set(p, Progress.CAUGHT);
            sender.sendMessage(t("Level " + level, NamedTextColor.WHITE).append(t("  (" + xp + "/" + need + " xp)", NamedTextColor.GRAY)));
            sender.sendMessage(t("Species caught: " + caught.size() + "/" + d.species.size()
                    + "   Mutations found: " + Progress.set(p, Progress.VARIANTS).size(), NamedTextColor.GRAY));
            Component line = t("  ", NamedTextColor.GRAY);
            for (FishingData.Rarity r : d.rarities) {
                long have = d.species.stream().filter(s -> s.rarity.equals(r.id) && caught.contains(s.id)).count();
                long all = d.species.stream().filter(s -> s.rarity.equals(r.id)).count();
                line = line.append(t(r.name + " " + have + "/" + all + "  ", FishItems.color(r.color)));
            }
            sender.sendMessage(line);
            int sale = Progress.biggestSale(p);
            if (sale > 0) sender.sendMessage(t("Biggest sale: " + sale + " emeralds", TextColor.color(0x55D86B)));
        }
        sender.sendMessage(t("/fish bestiary · /fish records", NamedTextColor.DARK_GRAY));
        return 1;
    }

    private static int bestiary(FishingModule m, CommandSender sender, int page) {
        if (!(sender instanceof Player p)) return 0;
        FishingData d = m.data();
        Set<String> caught = Progress.set(p, Progress.CAUGHT);
        Map<String, Double> counts = Progress.map(p, Progress.COUNTS), best = Progress.map(p, Progress.BEST);
        List<FishingData.Species> list = new ArrayList<>(d.species);
        list.sort((a, b) -> d.rank(a.rarity) != d.rank(b.rarity) ? d.rank(a.rarity) - d.rank(b.rarity) : a.name.compareTo(b.name));
        int pages = (list.size() + PAGE - 1) / PAGE;
        page = Math.min(page, pages);
        sender.sendMessage(t("Bestiary · page " + page + "/" + pages, TextColor.color(0x9FE9D8)).decorate(TextDecoration.BOLD));
        for (int i = (page - 1) * PAGE; i < Math.min(list.size(), page * PAGE); i++) {
            FishingData.Species s = list.get(i);
            TextColor c = FishItems.color(d.rarity(s.rarity).color);
            if (caught.contains(s.id)) {
                Component hover = t(s.description, NamedTextColor.GRAY);
                sender.sendMessage(t("✔ ", TextColor.color(0x55D86B)).append(t(s.name, c).hoverEvent(hover))
                        .append(t("  ×" + counts.getOrDefault(s.id, 0.0).intValue() + "  best " + FishItems.kg(best.getOrDefault(s.id, 0.0)) + "kg", NamedTextColor.GRAY)));
            } else {
                String where = String.join("/", s.where).replace('_', ' ') + (s.medium.equals("water") ? "" : " · " + s.medium)
                        + (s.time.equals("any") ? "" : " · " + s.time) + (s.weather.equals("any") ? "" : " · " + s.weather);
                sender.sendMessage(t("✘ ??? ", NamedTextColor.DARK_GRAY).append(t("(" + d.rarity(s.rarity).name + ")", c))
                        .append(t("  " + where, NamedTextColor.DARK_GRAY)));
            }
        }
        if (page < pages) sender.sendMessage(t("[Next page]", NamedTextColor.AQUA)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/fish bestiary " + (page + 1))));
        return 1;
    }

    private static int records(FishingModule m, CommandSender sender, int page) {
        FishingData d = m.data();
        sender.sendMessage(t("🏆 Server records", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD));
        List<FishingData.Species> list = new ArrayList<>(d.species);
        list.removeIf(s -> !m.store().records.containsKey(s.id));
        list.sort((a, b) -> d.rank(b.rarity) - d.rank(a.rarity));
        int pages = Math.max(1, (list.size() + PAGE - 1) / PAGE);
        page = Math.min(page, pages);
        sender.sendMessage(t("Page " + page + "/" + pages, NamedTextColor.GRAY));
        list = list.subList((page - 1) * PAGE, Math.min(list.size(), page * PAGE));
        int shown = 0;
        for (FishingData.Species s : list) {
            Store.Record r = m.store().records.get(s.id);
            if (r == null) continue;
            String date = Instant.ofEpochMilli(r.time()).atZone(ZoneId.systemDefault()).toLocalDate().toString();
            sender.sendMessage(t(s.name, FishItems.color(d.rarity(s.rarity).color))
                    .append(t("  " + FishItems.kg(r.kg()) + "kg · " + r.player() + " · " + date, NamedTextColor.GRAY)));
            shown++;
        }
        if (shown == 0) sender.sendMessage(t("No records yet. Go fishing!", NamedTextColor.GRAY));
        if (page < pages) sender.sendMessage(t("[Next records page]", NamedTextColor.AQUA)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/fish records " + (page + 1))));
        return 1;
    }

    private static int give(FishingModule m, CommandContext<CommandSourceStack> ctx, String variant, Double kg) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player p)) return 0;
        FishingData d = m.data();
        FishingData.Species sp = d.species(StringArgumentType.getString(ctx, "species"));
        if (sp == null) { sender.sendMessage(t("Unknown species.", NamedTextColor.RED)); return 0; }
        List<FishingData.Variant> vs = new ArrayList<>();
        if (variant != null && !variant.equals("none")) {
            FishingData.Variant v = d.variant(variant);
            if (v == null) { sender.sendMessage(t("Unknown mutation.", NamedTextColor.RED)); return 0; }
            vs.add(v);
        }
        ItemStack fish = m.adminFish(p, sp, vs, kg);
        p.getInventory().addItem(fish).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        sender.sendMessage(t("Gave ", NamedTextColor.GRAY).append(FishItems.fishName(d, sp, FishItems.weight(fish), vs)));
        return 1;
    }

    private static int item(FishingModule m, CommandContext<CommandSourceStack> ctx, int amount) {
        CommandSender sender = ctx.getSource().getSender();
        if (!(sender instanceof Player p)) return 0;
        String id = StringArgumentType.getString(ctx, "id");
        ItemStack s = FishItems.resolve(m.data(), FishItems.PREFIX + id, amount);
        if (s == null) { sender.sendMessage(t("Unknown fishing item: " + id, NamedTextColor.RED)); return 0; }
        p.getInventory().addItem(s).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
        sender.sendMessage(t("Gave " + id, NamedTextColor.GRAY));
        return 1;
    }

    private static int monger(FishingModule m, CommandSender sender) {
        if (!(sender instanceof Player p)) return 0;
        m.spawnMonger(p.getLocation());
        sender.sendMessage(t("A fishmonger sets up shop here.", TextColor.color(0x9FE9D8)));
        return 1;
    }
}
