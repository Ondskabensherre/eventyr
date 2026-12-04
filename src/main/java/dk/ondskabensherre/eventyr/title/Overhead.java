package dk.ondskabensherre.eventyr.title;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The worn title above the head: one small TextDisplay riding each titled player as a passenger, so the client moves
 * it with the player (no per-tick teleports). It sits just above the vanilla name tag, is hidden from its own wearer,
 * and is removed while the player is invisible, a spectator, dead or switched it off; a passenger lost to a teleport
 * is put back on the next check (every half second).
 */
final class Overhead {

    private static final String TAG = Travel.HEAD_TAG;
    /** Above the passenger anchor (top of the hitbox): clears the name tag. */
    private static final float LIFT = 0.78f;
    private static final float SCALE = 0.8f;

    private final TitleModule module;
    private final Map<UUID, TextDisplay> shown = new HashMap<>();
    private BukkitTask task;

    Overhead(TitleModule module) {
        this.module = module;
    }

    void start() {
        // strays from a crash (they are not persistent, but a code reload mid-tick could leave one)
        for (var w : Bukkit.getWorlds()) for (Entity e : w.getEntitiesByClass(TextDisplay.class)) if (e.getScoreboardTags().contains(TAG)) e.remove();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.title.Overhead").runTaskTimer(Eventyr.get(), this::tick, 10L, 10L);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        for (UUID id : Set.copyOf(shown.keySet())) drop(id);
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
        for (UUID id : Set.copyOf(shown.keySet())) if (Bukkit.getPlayer(id) == null) drop(id);
    }

    void refresh(Player p) {
        TitleDef d = hidden(p) ? null : module.shown(p);
        UUID id = p.getUniqueId();
        TextDisplay t = shown.get(id);
        if (d == null) {
            if (t != null) drop(id);
            return;
        }
        Component text = Component.text(d.name(), d.color());
        if (t != null && !(t.isValid() && p.equals(t.getVehicle()))) {
            drop(id);
            t = null;
        }
        if (t == null) {
            t = spawn(p, text);
            if (t != null) shown.put(id, t);
        } else if (!text.equals(t.text())) {
            t.text(text);
        }
    }

    private TextDisplay spawn(Player p, Component text) {
        TextDisplay t = p.getWorld().spawn(p.getLocation(), TextDisplay.class, e -> {
            e.setPersistent(false);
            e.addScoreboardTag(TAG);
            e.text(text);
            e.setBillboard(Display.Billboard.CENTER);
            e.setShadowed(true);
            e.setSeeThrough(false);
            e.setViewRange(0.4f);
            e.setBackgroundColor(org.bukkit.Color.fromARGB(64, 0, 0, 0));
            e.setTransformation(new Transformation(new Vector3f(0f, LIFT, 0f), new Quaternionf(),
                    new Vector3f(SCALE, SCALE, SCALE), new Quaternionf()));
        });
        if (!t.isValid() || !p.addPassenger(t)) {
            t.remove();
            return null;
        }
        p.hideEntity(Eventyr.get(), t);       // you never see your own title floating in front of the camera
        return t;
    }

    void drop(UUID id) {
        TextDisplay t = shown.remove(id);
        if (t != null && t.isValid()) t.remove();
    }

    private static boolean hidden(Player p) {
        if (p.isDead() || p.isInvisible() || p.getGameMode() == GameMode.SPECTATOR || Travel.travelling(p)) return true;
        return p.getPersistentDataContainer().getOrDefault(TitleModule.NO_HEAD, PersistentDataType.BYTE, (byte) 0) == 1;
    }
}
