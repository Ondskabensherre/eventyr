package dk.ondskabensherre.eventyr.fishing;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Fired after a player lands a catch through the fishing minigame (vanilla CAUGHT_FISH is always cancelled, so other
 * modules listen to this instead). {@code species} is null for sunken treasure.
 */
public final class FishCaughtEvent extends PlayerEvent {
    private static final HandlerList HANDLERS = new HandlerList();

    private final String species, rarity;
    private final double kg;
    private final List<String> variants;
    private final Location hook;
    private final List<ItemStack> items;

    public FishCaughtEvent(Player who, String species, String rarity, double kg, List<String> variants, Location hook,
                           List<ItemStack> items) {
        super(who);
        this.species = species;
        this.rarity = rarity;
        this.kg = kg;
        this.variants = variants;
        this.hook = hook;
        this.items = items;
    }

    public String species() {
        return species;
    }

    public String rarity() {
        return rarity;
    }

    public double kg() {
        return kg;
    }

    public List<String> variants() {
        return variants;
    }

    /** Where the hook was (biome, weather checks). */
    public Location hook() {
        return hook;
    }

    /** What the player received (copies). */
    public List<ItemStack> items() {
        return items;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
