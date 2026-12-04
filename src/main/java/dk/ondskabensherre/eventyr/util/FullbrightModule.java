package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Built-in fullbright (owner 2026-11-05): /fullbright or /fb toggles a hidden, endless Night Vision for that player.
 * The choice is saved on the player and re-applied every few seconds (milk, death and other effects clear it).
 */
public final class FullbrightModule implements Module, Listener {
    static final NamespacedKey ON = Keys.key("fullbright");
    private BukkitTask task;

    @Override public void enable() {
        for (String root : new String[]{"fullbright", "fb"}) {
            CommandHub.register(Commands.literal(root).executes(c -> toggle(c.getSource())),
                    "Toggle fullbright (see in the dark)");
        }
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.util.FullbrightModule").runTaskTimer(Eventyr.get(), () -> {
            for (Player p : Bukkit.getOnlinePlayers()) if (on(p)) apply(p);
        }, 40, 100);
    }

    @Override public void disable() {
        if (task != null) task.cancel();
        task = null;
    }

    private int toggle(CommandSourceStack src) {
        if (!(src.getSender() instanceof Player p)) { src.getSender().sendMessage(Component.text("Players only.")); return 0; }
        boolean now = !on(p);
        if (now) p.getPersistentDataContainer().set(ON, PersistentDataType.BYTE, (byte) 1);
        else p.getPersistentDataContainer().remove(ON);
        if (now) apply(p); else clear(p);
        p.sendActionBar(Component.text(now ? "Fullbright ON  (/fb to turn off)" : "Fullbright OFF",
                now ? NamedTextColor.YELLOW : NamedTextColor.GRAY));
        return 1;
    }

    static boolean on(Player p) { return p.getPersistentDataContainer().has(ON); }

    private static void apply(Player p) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (cur != null && cur.isInfinite()) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, true, false, false));
    }

    private static void clear(Player p) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.NIGHT_VISION);
        if (cur != null && cur.isInfinite()) p.removePotionEffect(PotionEffectType.NIGHT_VISION);
    }

    @EventHandler public void join(PlayerJoinEvent e) { if (on(e.getPlayer())) apply(e.getPlayer()); }
}
