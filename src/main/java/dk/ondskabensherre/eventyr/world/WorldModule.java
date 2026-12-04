package dk.ondskabensherre.eventyr.world;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Level;

/**
 * The world border of the overworld, Nether and End (config border.*, centered on 0, 0, re-applied every minute if
 * something changed it), distance/border advancements, the journal on first join and the first-visit region titles.
 */
public final class WorldModule implements Module, Listener {

    private static final NamespacedKey REGIONS_SEEN = Keys.key("regions_seen");
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor PALE = TextColor.color(0xD8D0B8);

    private Regions regions;
    private BukkitTask borderTask;
    private BukkitTask playerTask;

    @Override
    public void enable() {
        regions = new Regions(Eventyr.get().content());
        applyBorders();
        borderTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.world.WorldModule").runTaskTimer(Eventyr.get(), this::applyBorders, 1200L, 1200L);
        playerTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.world.WorldModule").runTaskTimer(Eventyr.get(), this::checkPlayers, 100L, 100L);
    }

    @Override
    public void disable() {
        if (borderTask != null) borderTask.cancel();
        if (playerTask != null) playerTask.cancel();
    }

    @Override
    public void reload() {
        regions = new Regions(Eventyr.get().content());
        applyBorders();
    }

    // ------------------------------------------------------------------ border

    /** The main overworld (the first world the server loaded). */
    public static World overworld() {
        return Bukkit.getWorlds().getFirst();
    }

    private static World first(World.Environment env) {
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == env) return w;
        return null;
    }

    /** Border radius of a dimension from config, or 0 if it has none. */
    public static double radius(World w) {
        FileConfiguration cfg = Eventyr.get().getConfig();
        if (w.equals(overworld())) return cfg.getDouble("border.overworld_radius", 5000);
        if (w.equals(first(World.Environment.NETHER))) return cfg.getDouble("border.nether_radius", 625);
        if (w.equals(first(World.Environment.THE_END))) return cfg.getDouble("border.end_radius", 5000);
        return 0;
    }

    private void applyBorders() {
        int warning = Eventyr.get().getConfig().getInt("border.warning_distance", 64);
        for (World w : new World[]{overworld(), first(World.Environment.NETHER), first(World.Environment.THE_END)}) {
            if (w == null) continue;
            double r = radius(w);
            if (r <= 0) continue;
            WorldBorder b = w.getWorldBorder();
            if (Math.abs(b.getSize() - 2 * r) > 0.5) b.setSize(2 * r);
            if (b.getCenter().getX() != 0 || b.getCenter().getZ() != 0) b.setCenter(0, 0);
            if (b.getWarningDistance() != warning) b.setWarningDistance(warning);
        }
    }

    // ------------------------------------------------------------------ players

    private void checkPlayers() {
        World over = overworld();
        double r = radius(over);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead()) continue;
            Location l = p.getLocation();
            if (l.getWorld().equals(over)) {
                double edge = r - Math.max(Math.abs(l.getX()), Math.abs(l.getZ()));
                if (r > 0 && edge < 100) AdvancementModule.event(p, "reach_border");
                double dist = Math.hypot(l.getX(), l.getZ());
                if (dist >= 1000) AdvancementModule.event(p, "distance_1000");
                if (dist >= 2600) AdvancementModule.event(p, "distance_2600");
            }
            region(p, l);
        }
    }

    private void region(Player p, Location l) {
        String biome = l.getBlock().getBiome().getKey().getKey();
        Regions.Region region = regions.of(biome);
        if (region == null) return;
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        String raw = pdc.getOrDefault(REGIONS_SEEN, PersistentDataType.STRING, "");
        Set<String> seen = new HashSet<>(raw.isEmpty() ? Set.of() : Arrays.asList(raw.split("\\|")));
        if (!seen.add(region.name())) return;
        pdc.set(REGIONS_SEEN, PersistentDataType.STRING, String.join("|", seen));
        p.showTitle(Title.title(                                   // subtitle only: the big title line was too large
                Component.empty(),
                Component.text(region.name(), GOLD).append(Component.text(" · " + ItemModule.stage(region.tier()), PALE)),
                Title.Times.times(Duration.ofMillis(600), Duration.ofMillis(2800), Duration.ofMillis(1000))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_IN, 0.9f, 0.8f);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 0.6f);
    }

    // ------------------------------------------------------------------ first join

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (p.hasPlayedBefore()) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.world.WorldModule").runTaskLater(Eventyr.get(), () -> {   // first join: point at /wiki instead of forcing a book
            if (p.isOnline()) {
                giveJournal(p);
                p.sendMessage(Component.text("Welcome to Eventyr! Two gravel craft one flint. Start with a Flint Pickaxe and Flintblade; /wiki shows your next goal.", GOLD));
                p.discoverRecipe(Keys.key("knap_flint"));
            }
        }, 40L);
    }

    /** JournalModule.giveJournal(Player) on the journal module instance, if it is built. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void giveJournal(Player p) {
        try {
            Class cls = Class.forName("dk.ondskabensherre.eventyr.journal.JournalModule");
            Object journal = Eventyr.get().module(cls);
            if (journal == null) return;
            Method m = cls.getMethod("giveJournal", Player.class);
            m.invoke(journal, p);
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            // journal module not built yet
        } catch (ReflectiveOperationException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "JournalModule.giveJournal failed", e);
        }
    }
}
