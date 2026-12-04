package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Where the End mythics come from (2026-11-05).
 * <ul>
 * <li>The Ender Dragon's defeat. On this server the dragon only dies after the Void Hydra is beaten, so the roll is made
 *     before the Hydra death sequence ({@link #prepareHydra}) and, as a fallback for a dragon that
 *     dies without the Hydra (Hydra disabled, no safe shore), on the dragon's EntityDeathEvent. One roll per dragon (Hydra: 8% each, persisted personal delivery). Vanilla fallback:
 *     Wyrmspine Glaive {@code mythics.end_drops.wyrmspine_glaive_dragon} (default 4%), otherwise Orrery of the Hollow
 *     Star {@code mythics.end_drops.hollow_star_orrery_dragon} (1.5%).</li>
 * <li>The Orrery also drops from the Riftshell Sentinel (End shulker elite) through content/mobs.json (1%).</li>
 * </ul>
 * A claimed mythic turns into its consolation legendary, exactly like boss drops. The End overhaul can re-point the
 * dragon roll at its new bosses by calling {@link #roll(Player, Location, String, double, String)} from their deaths.
 */
public final class EndMythicDrops implements Listener {
    private static final NamespacedKey ROLLED = Keys.key("end_mythic_rolled");

    /** Task93: one cached roll, committed to the offline queue before the Hydra death sequence starts.
     * Both dragon-linked legacy prizes have an unconditional 8% chance, even with a large claimed mythic pool. */
    public static final class HydraPrize {
        private final java.util.UUID recipient;
        private final String mythic;
        private ItemStack stack;
        private HydraPrize(java.util.UUID recipient, String mythic) { this.recipient=recipient;this.mythic=mythic; }
        public boolean persist(String encounter, Entity dragon) {
            if (mythic != null && recipient != null) {
                if (stack == null) {
                    String id=MythicModule.isAvailable(mythic)?mythic:MythicModule.consolationFor(mythic);
                    if (id == null || ItemModule.get() == null) return false;
                    stack=ItemModule.get().create(id,1);
                    if (stack == null) return false;
                }
                if (!dk.ondskabensherre.eventyr.casino.CrateModule.queueItems(recipient,"hydra-mythic:"+encounter,java.util.List.of(stack))) return false;
            }
            // Suppress the dragon's EntityDeathEvent fallback only after the prize is durable.
            if (dragon != null) mark(dragon);
            return true;
        }
    }
    public static HydraPrize prepareHydra(java.util.UUID recipient) {
        return prepareHydra(recipient,ThreadLocalRandom.current().nextDouble());
    }
    static HydraPrize prepareHydra(java.util.UUID recipient, double roll) {
        if (!(roll>=0 && roll<1)) throw new IllegalArgumentException("Hydra roll must be in [0,1)");
        return new HydraPrize(recipient,roll<.08?Wyrmspine.ID:roll<.16?HollowStar.ID:null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dragon(EntityDeathEvent e) {
        if (!(e.getEntity() instanceof EnderDragon d) || d.getWorld().getEnvironment() != World.Environment.THE_END) return;
        if (ShadowArmy.noRewards(d) || d.getEntitySpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.COMMAND
                || !mark(d)) return;
        Player winner = d.getKiller();
        if (winner == null) winner = nearest(d.getLocation(), 160);
        if (winner != null) rollDragon(winner);
    }

    private static boolean mark(Entity dragon) {
        // The Hydra handoff and dragon death can straddle a gameplay-code reload.
        var data = dragon.getPersistentDataContainer();
        if (data.has(ROLLED)) return false;
        data.set(ROLLED, PersistentDataType.BYTE, (byte) 1);
        return true;
    }

    private static void rollDragon(Player winner) {
        var cfg = Eventyr.get().getConfig();
        if (roll(winner, winner.getLocation(), Wyrmspine.ID, cfg.getDouble("mythics.end_drops.wyrmspine_glaive_dragon", 0.04),
                "The dragon's spine splits; a glaive of bone falls at your feet.")) return;
        roll(winner, winner.getLocation(), HollowStar.ID, cfg.getDouble("mythics.end_drops.hollow_star_orrery_dragon", 0.015),
                "A shell drifts down from where the dragon died. Something bright is caught inside.");
    }

    private static Player nearest(Location at, double radius) {
        if (at == null || at.getWorld() == null) return null;
        Player best = null;
        double bestD = radius * radius;
        for (Player p : at.getWorld().getPlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) continue;
            double dd = p.getLocation().distanceSquared(at);
            if (dd < bestD) { bestD = dd; best = p; }
        }
        return best;
    }

    /**
     * One low-chance roll. On success the mythic (or, when it is already claimed, its consolation legendary) drops at
     * {@code at} owned by {@code winner}; the Bond pickup rules then claim and announce it. True if something dropped.
     */
    public static boolean roll(Player winner, Location at, String mythic, double chance, String flavour) {
        chance = dk.ondskabensherre.eventyr.loot.MythicDropRates.chance(mythic, chance);
        if (winner == null || !winner.isOnline() || winner.isDead()
                || winner.getGameMode() == GameMode.CREATIVE || winner.getGameMode() == GameMode.SPECTATOR
                || at == null || at.getWorld() == null || chance <= 0 || ThreadLocalRandom.current().nextDouble() >= chance) return false;
        ItemModule im = ItemModule.get();
        if (im == null) return false;
        boolean open = MythicModule.isAvailable(mythic);
        String id = open ? mythic : MythicModule.consolationFor(mythic);
        ItemStack stack = id == null ? null : im.create(id, 1);
        if (stack == null) return false;
        Item item = at.getWorld().dropItem(at.clone().add(0, 0.5, 0), stack);
        item.setOwner(winner.getUniqueId());
        item.setPickupDelay(10);
        item.setGlowing(true);
        at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0, 1, 0), 60, 0.6, 1, 0.6, 0.05);
        at.getWorld().playSound(at, Sound.BLOCK_END_PORTAL_SPAWN, SoundCategory.PLAYERS, 0.8f, 1.4f);
        winner.sendMessage(Component.text(open ? flavour : "A mythic stirred, but it already has a holder. It left a legendary behind.",
                TextColor.color(open ? 0xD8B4FF : 0xBFA8D8)));
        Eventyr.get().getLogger().info("[EndMythics] " + winner.getName() + " rolled " + id + " (" + mythic + ", chance " + chance + ")");
        return true;
    }

}
