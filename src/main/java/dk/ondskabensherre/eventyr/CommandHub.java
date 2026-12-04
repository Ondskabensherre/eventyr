package dk.ondskabensherre.eventyr;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Every Eventyr command goes through here, so command code can be reloaded live.
 *
 * Modules call {@link #register(LiteralArgumentBuilder, String)} in {@code enable()} with a normal Brigadier tree.
 * The server only ever sees a thin proxy per root name ("/wiki <args...>") that forwards to the private dispatcher,
 * which is rebuilt whenever modules are re-enabled. A code reload that adds a new root name triggers a data reload,
 * which re-runs the command registration so the new name appears without a restart.
 */
public final class CommandHub {
    private CommandHub() {}

    private static CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
    private static final Map<String, String> ROOTS = new LinkedHashMap<>();
    private static boolean installed;
    /** Root names the server has actually been given (the lifecycle handler last ran with these). */
    private static final java.util.Set<String> LIVE = new java.util.HashSet<>();

    /** True if a module registered a root name the server does not know yet (needs a data reload to appear). */
    static boolean hasNewRoots() {
        return !LIVE.containsAll(ROOTS.keySet());
    }

    /** Registers a command tree (root literal + children). Call from Module.enable(). */
    public static void register(LiteralArgumentBuilder<CommandSourceStack> tree, String description) {
        dispatcher.register(tree);
        ROOTS.putIfAbsent(tree.getLiteral(), description);
    }

    /** Drops every registered tree (before modules are re-enabled during a code reload). */
    public static void clear() {
        dispatcher = new CommandDispatcher<>();
    }

    /** Installs the server-side proxies once; called by the plugin on enable. */
    static void install(Eventyr plugin) {
        if (installed) return;
        installed = true;
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            for (Map.Entry<String, String> root : ROOTS.entrySet()) {
                String name = root.getKey();
                LIVE.add(name);
                event.registrar().register(Commands.literal(name)
                        .executes(ctx -> run(name, "", ctx))
                        .then(Commands.argument("args", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> suggest(name, builder, ctx))
                                .executes(ctx -> run(name, StringArgumentType.getString(ctx, "args"), ctx)))
                        .build(), root.getValue());
            }
        });
    }

    private static int run(String root, String args, CommandContext<CommandSourceStack> ctx) {
        String line = args.isEmpty() ? root : root + " " + args;
        try {
            return dispatcher.execute(line, ctx.getSource());
        } catch (CommandSyntaxException e) {
            ctx.getSource().getSender().sendMessage(Component.text(e.getMessage(), NamedTextColor.RED));
            return 0;
        }
    }

    private static CompletableFuture<Suggestions> suggest(String root, SuggestionsBuilder builder,
                                                          CommandContext<CommandSourceStack> ctx) {
        String typed = builder.getInput().substring(builder.getStart());
        String line = root + " " + typed;
        ParseResults<CommandSourceStack> parse = dispatcher.parse(line, ctx.getSource());
        return dispatcher.getCompletionSuggestions(parse).thenApply(s -> {
            SuggestionsBuilder shifted = builder.createOffset(builder.getStart() + Math.max(0, s.getRange().getStart() - root.length() - 1));
            s.getList().forEach(x -> shifted.suggest(x.getText(), x.getTooltip()));
            return shifted.build();
        });
    }
}
