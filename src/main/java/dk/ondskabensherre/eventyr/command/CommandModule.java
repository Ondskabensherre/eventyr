package dk.ondskabensherre.eventyr.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.corpse.CorpseModule;
import dk.ondskabensherre.eventyr.event.WorldEventModule;
import dk.ondskabensherre.eventyr.event.WorldEventsModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.pack.ResourcePackModule;
import dk.ondskabensherre.eventyr.secret.SecretModule;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * /eventyr (permission eventyr.admin, default op): give, list, info, reload content|pack|code|all, status, event,
 * secret, perf, selftest and stress. selftest and stress work from the console and RCON and log grep-able lines.
 */
public final class CommandModule implements Module, Listener {

    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final int PAGE = 15;

    private SelfTest selfTest;
    private StressTest stress;

    @Override
    public void enable() {
        CommandHub.register(tree(), "Eventyr admin commands");
    }

    @Override
    public void disable() {
        if (selfTest != null) selfTest.cancel();
        if (stress != null) stress.cancel();
        selfTest = null;
        stress = null;
    }

    /** Test dummies never drop anything (so drops never count as leaks). */
    @EventHandler
    public void onDummyDeath(EntityDeathEvent e) {
        if (!TestAbilities.isDummy(e.getEntity())) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    private LiteralArgumentBuilder<CommandSourceStack> reserveCommands() {
        var root = admin("boss");
        for (String action : List.of("test", "enable", "disable")) {
            root.then(Commands.literal(action).then(Commands.argument("id", StringArgumentType.word())
                    .suggests((ctx, b) -> {
                        var bosses = dk.ondskabensherre.eventyr.boss.BossModule.get();
                        var worlds = dk.ondskabensherre.eventyr.worldboss.WorldBossModule.get();
                        if (bosses != null) bosses.ids().stream().filter(id -> id.startsWith(b.getRemainingLowerCase())).forEach(b::suggest);
                        if (worlds != null) worlds.ids().stream().filter(id -> id.startsWith(b.getRemainingLowerCase())).forEach(b::suggest);
                        return b.buildFuture();
                    }).executes(ctx -> {
                        String id = StringArgumentType.getString(ctx, "id");
                        var bosses = dk.ondskabensherre.eventyr.boss.BossModule.get();
                        var worlds = dk.ondskabensherre.eventyr.worldboss.WorldBossModule.get();
                        boolean world = worlds != null && worlds.ids().contains(id);
                        if (!world && (bosses == null || !bosses.ids().contains(id))) {
                            ctx.getSource().getSender().sendMessage(Component.text("Unknown boss: " + id, NamedTextColor.RED));
                            return 0;
                        }
                        if (!"test".equals(action)) {
                            dk.ondskabensherre.eventyr.boss.BossReserve.set(id, "enable".equals(action), world);
                            ctx.getSource().getSender().sendMessage(Component.text(id + ("enable".equals(action) ? " enabled." : " held in reserve."), GOLD));
                            return 1;
                        }
                        if (!(ctx.getSource().getExecutor() instanceof Player player)) {
                            ctx.getSource().getSender().sendMessage(Component.text("Run this in-game at an empty practice area.", NamedTextColor.RED));
                            return 0;
                        }
                        var at = player.getLocation();
                        if (!at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()
                                || !at.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) {
                            player.sendMessage(Component.text("Stand on a solid floor with clear space above it.", NamedTextColor.RED));
                            return 0;
                        }
                        boolean ok = world ? worlds.practice(id, at) : bosses.practice(id, at);
                        player.sendMessage(Component.text(ok ? "Practice started: " + id + ". No loot, XP, progression or capture. Use /boss kill or /worldboss stop to end it." : "Boss spawn failed.", ok ? NamedTextColor.YELLOW : NamedTextColor.RED));
                        return ok ? 1 : 0;
                    })));
        }
        return root;
    }

    // ------------------------------------------------------------------ tree

    private LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("eventyr")
                .executes(ctx -> help(ctx.getSource().getSender()))
                .then(admin("help").executes(ctx -> help(ctx.getSource().getSender())))
                .then(admin("give")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(players())
                                .then(Commands.argument("id", StringArgumentType.word()).suggests(ids())
                                        .executes(ctx -> give(ctx, 1))
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 2304))
                                                .executes(ctx -> give(ctx, IntegerArgumentType.getInteger(ctx, "amount")))))))
                .then(admin("list")
                        .executes(ctx -> list(ctx.getSource().getSender(), "all", 1))
                        .then(Commands.argument("type", StringArgumentType.word()).suggests(types())
                                .executes(ctx -> list(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "type"), 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> list(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "type"),
                                                IntegerArgumentType.getInteger(ctx, "page"))))))
                .then(admin("info")
                        .then(Commands.argument("id", StringArgumentType.word()).suggests(ids())
                                .executes(ctx -> info(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "id")))))
                .then(admin("reload")
                        .then(Commands.literal("content").executes(ctx -> reloadContent(ctx.getSource().getSender())))
                        .then(Commands.literal("pack").executes(ctx -> reloadPack(ctx.getSource().getSender())))
                        .then(Commands.literal("code").executes(ctx -> {
                            ctx.getSource().getSender().sendMessage(Component.text(
                                    "Reloading Eventyr code from plugins/Eventyr.jar...", NamedTextColor.GRAY));
                            Eventyr.get().reloadCode(ctx.getSource().getSender());
                            return 1;
                        }))
                        .then(Commands.literal("all").executes(ctx -> {
                            CommandSender s = ctx.getSource().getSender();
                            reloadContent(s);
                            reloadPack(s);
                            return 1;
                        })))
                .then(reserveCommands())
                .then(admin("status").executes(ctx -> status(ctx.getSource().getSender())))
                .then(admin("perf").executes(ctx -> dk.ondskabensherre.eventyr.Perf.show(ctx.getSource().getSender(), 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> dk.ondskabensherre.eventyr.Perf.show(ctx.getSource().getSender(), IntegerArgumentType.getInteger(ctx, "page"))))
                        .then(Commands.literal("reset").executes(ctx -> {
                            dk.ondskabensherre.eventyr.Perf.reset();
                            ctx.getSource().getSender().sendMessage("Eventyr perf sample reset.");
                            return 1;
                        })))
                .then(admin("event")
                        .then(Commands.argument("what", StringArgumentType.word())
                                .suggests((c, b) -> { for (String s : List.of("meteor_shower", "blood_moon", "merchant_caravan", "rift_surge", "treasure_hunt", "starfall", "duelist", "stop")) b.suggest(s); return b.buildFuture(); })
                                .executes(ctx -> event(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "what")))))
                .then(admin("secret")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(players())
                                .then(Commands.argument("secret", StringArgumentType.word())
                                        .suggests((c, b) -> {
                                            SecretModule sm = SecretModule.get();
                                            if (sm != null) sm.ids().forEach(b::suggest);
                                            return b.buildFuture();
                                        })
                                        .executes(this::secret))))
                .then(admin("selftest").executes(ctx -> selftest(ctx.getSource().getSender())))
                .then(admin("stress")
                        .then(Commands.argument("what", StringArgumentType.word())
                                .suggests((c, b) -> { for (String s : List.of("abilities", "bosses", "all", "stop")) b.suggest(s); return b.buildFuture(); })
                                .executes(ctx -> stress(ctx.getSource().getSender(), StringArgumentType.getString(ctx, "what")))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> admin(String name) {
        return Commands.literal(name).requires(s -> s.getSender().hasPermission("eventyr.admin"));
    }

    private static SuggestionProvider<CommandSourceStack> players() {
        return (c, b) -> {
            for (Player p : Bukkit.getOnlinePlayers()) if (p.getName().toLowerCase(Locale.ROOT).startsWith(b.getRemainingLowerCase())) b.suggest(p.getName());
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> ids() {
        return (c, b) -> {
            Content content = Eventyr.get().content();
            String typed = b.getRemainingLowerCase();
            int n = 0;
            for (String id : new TreeSet<>(allIds(content))) {
                if (id.startsWith(typed) && n++ < 200) b.suggest(id);
            }
            return b.buildFuture();
        };
    }

    private static SuggestionProvider<CommandSourceStack> types() {
        return (c, b) -> {
            TreeSet<String> t = new TreeSet<>(List.of("all", "materials", "mythic", "secret"));
            for (ItemDef d : Eventyr.get().content().items.values()) t.add(d.type);
            t.forEach(b::suggest);
            return b.buildFuture();
        };
    }

    private static List<String> allIds(Content c) {
        List<String> out = new ArrayList<>(c.items.keySet());
        out.addAll(c.materials.keySet());
        return out;
    }

    // ------------------------------------------------------------------ give / list / info

    private int give(CommandContext<CommandSourceStack> ctx, int amount) {
        CommandSender s = ctx.getSource().getSender();
        Player p = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
        String id = StringArgumentType.getString(ctx, "id");
        ItemModule im = ItemModule.get();
        if (p == null) return fail(s, "That player is not online.");
        if (im == null) return fail(s, "The item module is not running.");
        ItemStack probe = im.template(id, 1);
        if (probe == null) return fail(s, "Unknown item or material: " + id);
        if (Eventyr.get().content().mythics.containsKey(id)) {
            if (amount != 1) return fail(s, "Only one copy of a mythic may exist; request exactly one.");
            if (!dk.ondskabensherre.eventyr.mythic.MythicModule.isAvailable(id)) return fail(s, "That mythic already exists in the world.");
        }
        int left = amount;
        while (left > 0) {
            ItemStack stack = im.create(id, left);
            if (stack == null) break;
            left -= stack.getAmount();
            for (ItemStack rest : p.getInventory().addItem(stack).values()) p.getWorld().dropItem(p.getLocation(), rest);
        }
        if (left == amount) return fail(s, "The item could not be issued; no items were given.");
        dk.ondskabensherre.eventyr.mythic.MythicModule.checkInventory(p);
        s.sendMessage(Component.text("Gave " + (amount - left) + " × ", NamedTextColor.GREEN).append(probe.effectiveName())
                .append(Component.text(" to " + p.getName(), NamedTextColor.GREEN)));
        return 1;
    }

    private int list(CommandSender s, String type, int page) {
        Content c = Eventyr.get().content();
        List<String> ids = new ArrayList<>();
        String t = type.toLowerCase(Locale.ROOT);
        if (t.equals("materials") || t.equals("all")) ids.addAll(new TreeSet<>(c.materials.keySet()));
        if (!t.equals("materials")) {
            for (ItemDef d : new TreeSet<>(c.items.keySet()).stream().map(c.items::get).toList()) {
                if (t.equals("all") || t.equals(d.type) || t.equals(d.rarity)) ids.add(d.id);
            }
        }
        if (t.equals("all")) ids.sort(null);
        if (ids.isEmpty()) return fail(s, "Nothing of type " + type + ".");
        int pages = (ids.size() + PAGE - 1) / PAGE;
        int p = Math.min(page, pages);
        s.sendMessage(Component.text("Eventyr " + t + " (" + ids.size() + ") · page " + p + "/" + pages, GOLD));
        String self = s instanceof Player pl ? pl.getName() : null;
        Map<String, String> holders = dk.ondskabensherre.eventyr.mythic.MythicModule.holders();
        for (String id : ids.subList((p - 1) * PAGE, Math.min(ids.size(), p * PAGE))) {
            ItemDef d = c.items.get(id);
            MaterialDef m = c.materials.get(id);
            String name = d != null ? d.name : m != null ? m.name : id;
            String rarity = d != null ? d.rarity : m != null ? m.rarity : "common";
            TextColor color = ItemModule.RARITY_COLORS.getOrDefault(rarity, NamedTextColor.WHITE);
            Component line = Component.text(" " + name, color)
                    .append(Component.text("  " + id + (d != null ? " · " + d.type + " · T" + d.tier : " · material"), NamedTextColor.DARK_GRAY));
            if (d != null && d.isMythic()) {
                String holder = holders.get(id);
                line = line.append(Component.text(holder == null || holder.isEmpty() ? " · Unclaimed" : " · Held by " + holder, NamedTextColor.GRAY));
            }
            if (self != null) {
                line = line.clickEvent(ClickEvent.runCommand("/eventyr give " + self + " " + id))
                        .hoverEvent(HoverEvent.showText(Component.text("Click: give yourself one", NamedTextColor.GRAY)));
            }
            s.sendMessage(line);
        }
        if (p < pages) {
            Component next = Component.text(" » next page", NamedTextColor.YELLOW);
            if (self != null) next = next.clickEvent(ClickEvent.runCommand("/eventyr list " + t + " " + (p + 1)));
            s.sendMessage(next);
        }
        return 1;
    }

    private int info(CommandSender s, String id) {
        Content c = Eventyr.get().content();
        ItemDef d = c.items.get(id);
        MaterialDef m = c.materials.get(id);
        if (d == null && m == null) return fail(s, "Unknown item or material: " + id);
        if (m != null) {
            s.sendMessage(Component.text(m.name + " (" + m.id + ")", ItemModule.RARITY_COLORS.getOrDefault(m.rarity, NamedTextColor.WHITE)));
            s.sendMessage(Component.text(" material · tier " + m.tier + " · " + m.rarity + " · base " + m.base, NamedTextColor.GRAY));
            if (m.source != null) s.sendMessage(Component.text(" source: " + m.source, NamedTextColor.GRAY));
            if (m.description != null) s.sendMessage(Component.text(" " + m.description, NamedTextColor.DARK_GRAY));
            return 1;
        }
        s.sendMessage(Component.text(d.name + " (" + d.id + ")", ItemModule.RARITY_COLORS.getOrDefault(d.rarity, NamedTextColor.WHITE)));
        s.sendMessage(Component.text(" " + d.type + " · tier " + d.tier + " · " + d.rarity + " · element " + d.element
                + (d.set != null ? " · set " + d.set : "") + (d.credit != null ? " · idea by " + d.credit : ""), NamedTextColor.GRAY));
        if (d.stats != null && !d.stats.isEmpty()) s.sendMessage(Component.text(" stats: " + d.stats, NamedTextColor.GRAY));
        AbilityModule am = AbilityModule.get();
        for (AbilityRef a : d.abilities) {
            boolean ok = am != null && am.hasHandler(a);
            s.sendMessage(Component.text(" " + ItemModule.control(a.trigger) + " " + a.id + " · cd " + a.cooldown
                    + (a.params != null && !a.params.isEmpty() ? " · " + a.params : ""), ok ? NamedTextColor.GRAY : NamedTextColor.RED)
                    .append(Component.text(ok ? "" : "  (no handler)", NamedTextColor.RED)));
        }
        if (d.source != null) s.sendMessage(Component.text(" source: " + d.source, NamedTextColor.GRAY));
        if (d.lore != null) s.sendMessage(Component.text(" " + d.lore, NamedTextColor.DARK_GRAY));
        return 1;
    }

    // ------------------------------------------------------------------ reload / status

    private static int reloadContent(CommandSender s) {
        Eventyr.get().reloadContent(s);
        return 1;
    }

    private static int reloadPack(CommandSender s) {
        ResourcePackModule pack = ResourcePackModule.get();
        if (pack == null) return fail(s, "The resource pack module is not running.");
        pack.reload(s);
        return 1;
    }

    private int status(CommandSender s) {
        Eventyr plugin = Eventyr.get();
        Content c = plugin.content();
        s.sendMessage(Component.text("Eventyr " + plugin.getPluginMeta().getVersion() + " · content " + c.version, GOLD));
        List<String> on = new ArrayList<>(), off = new ArrayList<>();
        for (String name : moduleNames()) {
            String simple = name.substring(name.lastIndexOf('.') + 1);
            boolean running;
            try {
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object m = plugin.module((Class) Class.forName(name));
                running = m != null;
            } catch (ClassNotFoundException e) {
                running = false;
            }
            (running ? on : off).add(simple);
        }
        s.sendMessage(Component.text(" modules on (" + on.size() + "): " + String.join(", ", on), NamedTextColor.GREEN));
        if (!off.isEmpty()) s.sendMessage(Component.text(" modules missing/failed (" + off.size() + "): " + String.join(", ", off), NamedTextColor.RED));
        AbilityModule am = AbilityModule.get();
        if (am != null) {
            int sigs = 0;
            for (String id : c.signatures.keySet()) if (am.registeredSignatures().contains(id)) sigs++;
            List<String> missing = TestAbilities.missing();
            s.sendMessage(Component.text(" signatures implemented " + sigs + "/" + c.signatures.size() + " · library abilities "
                    + am.registeredLibrary().size() + " · missing handlers " + missing.size(), NamedTextColor.GRAY));
            if (!missing.isEmpty()) {
                s.sendMessage(Component.text("   " + String.join(", ", missing.subList(0, Math.min(30, missing.size())))
                        + (missing.size() > 30 ? " …" : ""), NamedTextColor.DARK_GRAY));
            }
        }
        ResourcePackModule pack = ResourcePackModule.get();
        s.sendMessage(Component.text(" resource pack: " + (pack == null ? "module not running" : pack.describe()), NamedTextColor.GRAY));
        WorldEventModule events = plugin.module(WorldEventModule.class);
        s.sendMessage(Component.text(" night event: " + (events == null ? "module not running" : events.current())
                + " · corpses: " + CorpseModule.count(), NamedTextColor.GRAY));
        return 1;
    }

    @SuppressWarnings("unchecked")
    private static List<String> moduleNames() {
        try {
            Field f = Eventyr.class.getDeclaredField("MODULES");
            f.setAccessible(true);
            return (List<String>) f.get(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return List.of();
        }
    }

    // ------------------------------------------------------------------ events / secrets

    private static int event(CommandSender s, String what) {
        WorldEventModule events = Eventyr.get().module(WorldEventModule.class);
        if (events == null) return fail(s, "The world event module is not running.");
        WorldEventsModule scheduled = Eventyr.get().module(WorldEventsModule.class);
        if (what.equals("stop")) {
            if (scheduled != null) scheduled.stop(true);
            events.end();
            s.sendMessage(Component.text("World events stopped.", NamedTextColor.GREEN)); return 1;
        }
        if (!what.equals("duelist")) {
            if (scheduled == null || !scheduled.request(what)) return fail(s, "Event unavailable: use a known event ID, enough survival players and safe overworld sites. Blood Moon needs dusk (13000-16000).");
            s.sendMessage(Component.text(scheduled.status(), NamedTextColor.GREEN)); return 1;
        }
        long time = Bukkit.getWorlds().getFirst().getTime();
        if (time < 13000 || time >= 23000) {
            return fail(s, "Night events only run at night in the overworld (/time set 13000 first).");
        }
        if (scheduled != null) scheduled.stop(true);
        events.summonDuelist();
        s.sendMessage(Component.text("Night event now: " + events.current() + " (it ends at dawn).", NamedTextColor.GREEN));
        return 1;
    }

    private int secret(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        Player p = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
        SecretModule sm = SecretModule.get();
        if (p == null) return fail(s, "That player is not online.");
        if (sm == null) return fail(s, "The secret module is not running.");
        String id = StringArgumentType.getString(ctx, "secret");
        if (!sm.unlock(p, id)) return fail(s, "Unknown secret, or " + p.getName() + " already found it.");
        s.sendMessage(Component.text("Unlocked " + id + " for " + p.getName(), NamedTextColor.GREEN));
        return 1;
    }

    // ------------------------------------------------------------------ tests

    private int selftest(CommandSender s) {
        if (selfTest != null || stress != null) return fail(s, "A test is already running.");
        selfTest = new SelfTest(s, () -> selfTest = null);
        selfTest.start();
        return 1;
    }

    private int stress(CommandSender s, String what) {
        if (what.equals("stop")) {
            if (stress == null) return fail(s, "No stress test is running.");
            stress.cancel();
            stress = null;
            s.sendMessage(Component.text("Stress test stopped and cleaned up.", NamedTextColor.YELLOW));
            return 1;
        }
        if (!List.of("abilities", "bosses", "all").contains(what)) return fail(s, "Use abilities, bosses, all or stop.");
        if (selfTest != null || stress != null) return fail(s, "A test is already running.");
        stress = new StressTest(s, what, () -> stress = null);
        stress.start();
        return 1;
    }

    // ------------------------------------------------------------------ misc

    private static int help(CommandSender s) {
        if (!s.hasPermission("eventyr.admin")) return fail(s, "You do not have permission.");
        s.sendMessage(Component.text("Eventyr admin", GOLD));
        String[][] lines = {
                {"give <player> <id> [amount]", "give any item or material"},
                {"list [type] [page]", "browse items (click to give)"},
                {"info <id>", "stats, abilities and source"},
                {"reload content|pack|code|all", "apply changes live"},
                {"status", "modules, abilities, pack, events"},
                {"perf [page]|reset", "scheduled module timing and durable IO wall time"},
                {"event blood_moon|starfall|duelist|stop", "start or stop a night event"},
                {"secret <player> <id>", "unlock a secret weapon"},
                {"selftest", "build every item, fire every ability (EVENTYR-SELFTEST)"},
                {"stress abilities|bosses|all|stop", "load test (EVENTYR-STRESS, stress-report.txt)"}};
        for (String[] l : lines) {
            s.sendMessage(Component.text(" /eventyr " + l[0], NamedTextColor.YELLOW)
                    .append(Component.text(" · " + l[1], NamedTextColor.GRAY)));
        }
        return 1;
    }

    private static int fail(CommandSender s, String msg) {
        s.sendMessage(Component.text(msg, NamedTextColor.RED));
        return 0;
    }
}
