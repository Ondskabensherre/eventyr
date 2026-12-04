package dk.ondskabensherre.eventyr;

import dk.ondskabensherre.eventyr.content.Content;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.Recipe;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * The host: the only plugin class the server knows. The gameplay code (every module, listed in {@code Modules})
 * runs in an {@link EngineLoader} so {@code /eventyr reload code} can swap it for the Eventyr.jar now in plugins/
 * without a restart.
 */
public final class Eventyr extends JavaPlugin {

    private static Eventyr instance;

    private volatile Content content;
    private final Map<Class<?>, Module> modules = new LinkedHashMap<>();
    /** The class loader of the gameplay code; replaced by {@link #reloadCode}. */
    private volatile EngineLoader engine;
    private int engineGen;
    private String hostHash;
    /** Recipe keys that existed before the modules ran (vanilla + datapack); everything else is re-added by modules. */
    private final Set<NamespacedKey> baseRecipes = new HashSet<>();

    public static Eventyr get() {
        return instance;
    }

    /** The current content snapshot. Do not cache it across ticks; it changes on reload. */
    public Content content() {
        return content;
    }

    @SuppressWarnings("unchecked")
    public <T extends Module> T module(Class<T> type) {
        return (T) modules.get(type);
    }

    public Path contentDir() {
        return getDataPath().resolve("content");
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        Perf.reset();
        long startup = System.nanoTime();
        try {
            long stage = System.nanoTime();
            engine = openEngine();
            startupTiming("engine copy/open", stage);
            // Rig parsing is pure JSON/math. Start it while the required host content loads;
            // RigModule joins before any later module can spawn a rig.
            stage = System.nanoTime();
            try {
                Class.forName("dk.ondskabensherre.eventyr.rig.RigModule", true, engine)
                        .getMethod("prepare", Path.class).invoke(null, getDataPath().resolve("rigs"));
            } catch (ReflectiveOperationException e) {
                getLogger().log(Level.WARNING, "Rig preload unavailable; loading during enable", e);
            }
            startupTiming("start rig preload", stage);
            stage = System.nanoTime();
            hostHash = EngineLoader.hostHash(getFile().toPath());
            startupTiming("host hash", stage);
            stage = System.nanoTime();
            installContent(false);
            startupTiming("install content", stage);
            stage = System.nanoTime();
            content = Content.load(contentDir());
            startupTiming("parse content", stage);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Eventyr content failed to load; the plugin is disabled", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLogger().info("Loaded content " + content.version + ": " + content.items.size() + " items, "
                + content.materials.size() + " materials, " + content.signatures.size() + " signatures");
        long recipesStarted = System.nanoTime();
        for (Iterator<Recipe> it = getServer().recipeIterator(); it.hasNext(); ) {
            if (it.next() instanceof Keyed k) baseRecipes.add(k.getKey());
        }
        startupTiming("base recipe snapshot", recipesStarted);
        enableModules();
        CommandHub.install(this);
        getLogger().info("Eventyr enabled with " + modules.size() + " modules");
        startupTiming("onEnable total", startup);
    }

    @Override
    public void onDisable() {
        disableModules();
        instance = null;
    }

    private void enableModules() {
        List<String> names = engineList("NAMES");
        Perf.modules(names);
        for (String className : names) {
            long started = System.nanoTime();
            Module m;
            try {
                m = (Module) Class.forName(className, true, engine).getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                getLogger().info("Module not built yet, skipping: " + className);
                startupTiming(className + " (missing)", started);
                continue;
            } catch (Throwable t) { // incl. errors in a module's static initializer: never take the whole plugin down
                getLogger().log(Level.SEVERE, "Could not create module " + className, t);
                startupTiming(className + " (constructor failed)", started);
                continue;
            }
            try {
                m.enable();
                if (m instanceof Listener l) getServer().getPluginManager().registerEvents(l, this);
                modules.put(m.getClass(), m);
            } catch (Throwable t) {
                getLogger().log(Level.SEVERE, "Module " + className + " failed to enable", t);
            } finally {
                startupTiming(className, started);
            }
        }
    }

    private void startupTiming(String name, long started) {
        long elapsed = System.nanoTime() - started;
        Perf.counter("startup/" + name).add(elapsed);
        if (debug()) getLogger().info(String.format(java.util.Locale.ROOT,
                "[perf82 startup] %s %.3f ms", name, elapsed / 1e6));
    }

    private void disableModules() {
        List<Module> list = new ArrayList<>(modules.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            try { list.get(i).disable(); } catch (Throwable t) { getLogger().log(Level.WARNING, "Module disable failed", t); }
        }
        modules.clear();
    }

    @SuppressWarnings("unchecked")
    private List<String> engineList(String field) {
        try {
            return (List<String>) Class.forName("dk.ondskabensherre.eventyr.Modules", true, engine).getField(field).get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("engine has no Modules." + field, e);
        }
    }

    private EngineLoader openEngine() throws IOException {
        Path dir = getDataPath().resolve("engine");
        if (engineGen == 0 && Files.isDirectory(dir)) { // copies from an earlier server run
            try (var old = Files.list(dir)) {
                old.forEach(f -> { try { Files.deleteIfExists(f); } catch (IOException ignored) { } });
            }
        }
        return new EngineLoader(EngineLoader.copy(getFile().toPath(), dir, engineGen++), getClassLoader());
    }

    /** Resources come from the running engine's jar copy, so a code reload also brings new defaults and rigs. */
    @Override
    public InputStream getResource(String filename) {
        EngineLoader e = engine;
        if (e != null) {
            InputStream in = e.getResourceAsStream(filename);
            if (in != null) return in;
        }
        return super.getResource(filename);
    }

    /**
     * Swaps in the gameplay code of the Eventyr.jar currently in plugins/ without a restart: every module is
     * disabled, its listeners, tasks, recipes and open menus are dropped, the new code is loaded in a fresh class
     * loader and every module is enabled again. Players, items, corpses and world data are untouched.
     * Runs on the next tick, outside the command that asked for it.
     */
    public void reloadCode(CommandSender sender) {
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.Eventyr").runTask(this, () -> doReloadCode(sender));
    }

    private void doReloadCode(CommandSender sender) {
        long t0 = System.nanoTime();
        String newHost;
        try {
            newHost = EngineLoader.hostHash(getFile().toPath());
        } catch (IOException e) {
            sender.sendMessage("§cCannot read plugins/" + getFile().getName() + ": " + e.getMessage());
            return;
        }
        if (!newHost.equals(hostHash)) {
            sender.sendMessage("§eThis Eventyr.jar changes the plugin core (loader, command hub or content format):"
                    + " restart the server once to use it. Nothing was changed.");
            return;
        }
        Content fresh;
        EngineLoader next;
        try {
            next = openEngine();
            engineInstallMissing(next);
            fresh = Content.load(contentDir());
        } catch (IOException e) {
            sender.sendMessage("§cCode reload failed before anything changed: " + e.getMessage());
            return;
        }
        EngineLoader old = engine;
        for (Player p : getServer().getOnlinePlayers()) { // menus of the old code would stop guarding their items
            InventoryHolder h = p.getOpenInventory().getTopInventory().getHolder(false);
            if (h != null && h.getClass().getClassLoader() == old) p.closeInventory();
        }
        disableModules();
        HandlerList.unregisterAll(this);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.Eventyr").cancelTasks(this);
        List<NamespacedKey> ours = new ArrayList<>();
        for (Iterator<Recipe> it = getServer().recipeIterator(); it.hasNext(); ) {
            if (it.next() instanceof Keyed k && !baseRecipes.contains(k.getKey())) ours.add(k.getKey());
        }
        for (NamespacedKey k : ours) getServer().removeRecipe(k, false);
        CommandHub.clear();
        engine = next; // the old loader is left to the garbage collector: stray callbacks may still need its classes
        content = fresh;
        try {
            installContent(false);
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Installing new content files failed", e);
        }
        enableModules();
        if (CommandHub.hasNewRoots()) getServer().reloadData(); // re-runs command registration for new root names
        getServer().updateRecipes();
        for (Player p : getServer().getOnlinePlayers()) p.updateCommands();
        sender.sendMessage("§aEventyr code reloaded: " + modules.size() + " modules in "
                + (System.nanoTime() - t0) / 1_000_000 + " ms (engine " + (engineGen - 1) + ").");
        getLogger().info("EVENTYR-CODERELOAD " + sender.getName() + ": " + modules.size() + " modules, engine " + (engineGen - 1));
    }

    /**
     * Reloads content/*.json from the data folder. A broken file is reported and the old content stays live.
     * @return true if the new content is now active
     */
    public boolean reloadContent(CommandSender sender) {
        Content fresh;
        try {
            installContent(false); // a deleted file comes back with its default instead of blocking the reload
            fresh = Content.load(contentDir());
        } catch (IOException e) {
            sender.sendMessage("§cContent reload failed, keeping the old content: " + e.getMessage());
            return false;
        }
        content = fresh;
        for (Module m : modules.values()) {
            try { m.reload(); } catch (Throwable t) { getLogger().log(Level.WARNING, "Module reload failed: " + m.getClass().getSimpleName(), t); }
        }
        sender.sendMessage("§aEventyr content " + fresh.version + " is live (" + fresh.items.size() + " items).");
        return true;
    }

    /** Restores missing content files from the incoming engine's jar before a code reload reads them. */
    private void engineInstallMissing(EngineLoader next) throws IOException {
        EngineLoader cur = engine;
        engine = next;
        try {
            installContent(false);
        } finally {
            engine = cur;
        }
    }

    /** Copies the content files shipped in the jar to the data folder (only missing ones unless {@code overwrite}). */
    public void installContent(boolean overwrite) throws IOException {
        Files.createDirectories(contentDir());
        for (String name : Content.FILES) {
            Path target = contentDir().resolve(name + ".json");
            if (!overwrite && Files.exists(target)) continue;
            try (InputStream in = getResource("content/" + name + ".json")) {
                if (in == null) throw new IOException("content/" + name + ".json missing from the jar");
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        // the files feature modules read on their own: present from the very first start, so a fresh server
        // (and the journal's lookup, built before those modules run) has fishing, the mage, gangs and the rest
        for (String name : engineList("EXTRA_CONTENT")) {
            Path target = contentDir().resolve(name + ".json");
            if (!overwrite && Files.exists(target)) continue;
            try (InputStream in = getResource("content/" + name + ".json")) {
                if (in != null) Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    public boolean debug() {
        return getConfig().getBoolean("debug");
    }
}
