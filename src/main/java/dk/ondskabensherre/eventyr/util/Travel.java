package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.train.TrainModule;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Shared guards for moving players and placing special blocks: cross-world teleports while wearing a title, the
 * persistent no-fall-damage guard (the sky rail's, survives a relog) and a build check for blocks we place by code.
 */
public final class Travel {
    private Travel() {}

    /** Scoreboard tag of the worn-title TextDisplay that rides each titled player (title/Overhead). */
    public static final String HEAD_TAG = "eventyr_title_head";
    private static final long HOLD_MS = 3000;
    private static final Map<UUID, Long> AWAY = new HashMap<>();

    /** True for a moment after {@link #prepare} dropped the title: it must not ride again before the teleport. */
    public static boolean travelling(Player p) {
        Long until = AWAY.get(p.getUniqueId());
        if (until == null) return false;
        if (until > System.currentTimeMillis()) return true;
        AWAY.remove(p.getUniqueId());
        return false;
    }

    /**
     * Call before teleporting {@code p} to {@code to}. Paper refuses (returns false, no event) to move a player who
     * carries a passenger to another world, and the worn title rides the player; it is dropped here and comes back
     * within half a second.
     */
    public static void prepare(Player p, Location to) {
        if (to == null || to.getWorld() == null || to.getWorld().equals(p.getWorld())) return;
        AWAY.put(p.getUniqueId(), System.currentTimeMillis() + HOLD_MS);   // async teleports: keep it off until they arrive
        for (Entity e : p.getPassengers()) {
            if (!e.getScoreboardTags().contains(HEAD_TAG)) continue;
            p.removePassenger(e);
            e.remove();
        }
    }

    /** {@link #prepare} + teleport; true if the player really moved. */
    public static boolean teleport(Player p, Location to) {
        prepare(p, to);
        // owner 2026-11-04 "why don't teleports work": a player carrying passengers cannot be teleported. Worn backpacks
        // and other cosmetic displays ride the player; drop them (they rebuild on the next tick) before every teleport.
        for (Entity e : p.getPassengers()) {
            if (e instanceof org.bukkit.entity.Display || e.getScoreboardTags().contains(HEAD_TAG)) { p.removePassenger(e); e.remove(); }
        }
        return p.teleport(to);
    }

    /** No fall damage until {@code p} next lands (kept in their data, so it survives a relog), with slow falling. */
    public static void guardFall(Player p) {
        TrainModule t = TrainModule.get();
        if (t != null) t.safeFall(p);
        else p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 600, 0, true, false, true));
    }

    /**
     * Whether {@code p} may put a block at {@code target} (clicked against {@code against}): refused inside the
     * Colosseum and whenever another listener (spawn, other plugins) cancels a synthetic BlockPlaceEvent.
     */
    public static boolean canBuild(Player p, Block target, Block against) {
        if (ColosseumModule.protects(target.getLocation())) return false;
        BlockPlaceEvent ev = new BlockPlaceEvent(target, target.getState(), against, p.getInventory().getItemInMainHand(), p, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(ev);
        return !ev.isCancelled() && ev.canBuild();
    }
}
