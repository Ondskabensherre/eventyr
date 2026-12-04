package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Registry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.Map;

/**
 * Custom enchantments. The enchantments themselves are datapack registry entries (eventyr:&lt;id&gt;, written by
 * tools/gen_enchants.py; changes need a server restart). Effects the vanilla enchantment components can express
 * (Frostbite's slowness, Springheel's attributes) live in the JSON; everything else is driven from here by reading
 * the item's enchantment level in event listeners. Listeners only read live state, so a content reload changes nothing.
 *
 * Other modules can read a level with {@link #level(ItemStack, String)}, e.g. the fishing system with
 * {@code "anglers_fortune"}.
 */
public final class EnchantModule implements Module, Listener {

    private static final TextColor VIOLET = TextColor.color(0xB9A7FF);
    private static final TextColor GOLD = TextColor.color(0xF2C66D);

    private final Map<Ench, Enchantment> enchants = new EnumMap<>(Ench.class);
    private final Later later = new Later();
    private final CombatEnchants combat = new CombatEnchants(this, later);
    private final GatherEnchants gather = new GatherEnchants(this, later);
    private final SecondWind secondWind = new SecondWind(this, later);

    @Override
    public void enable() {
        org.bukkit.Bukkit.getPluginManager().registerEvents(new EventyrEnchanting(), Eventyr.get());
        Registry<Enchantment> reg = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT);
        for (Ench e : Ench.ALL) {
            Enchantment en = reg.get(Key.key(Keys.NS, e.id));
            if (en != null) enchants.put(e, en);
        }
        if (enchants.size() < Ench.ALL.size()) {
            Eventyr.get().getLogger().warning("Only " + enchants.size() + "/" + Ench.ALL.size()
                    + " Eventyr enchantments are registered (is the bundled datapack enabled? restart after changes)");
        }
        later.start();
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) abilities.onUse(ctx -> {
            if (Eventyr.get().module(EnchantModule.class) == this) combat.afterAbility(ctx); // stale after a code reload
        });
        CommandHub.register(Commands.literal("enchants").executes(ctx -> {
            ctx.getSource().getSender().sendMessage(list());
            return 1;
        }), "Lists the Eventyr enchantments and what they do");
    }

    @Override
    public void disable() {
        later.stop();
        combat.clear();
    }

    // ------------------------------------------------------------------ levels

    /** Level of Eventyr enchantment {@code id} (e.g. "anglers_fortune") on {@code stack}; 0 if absent. */
    public static int level(ItemStack stack, String id) {
        EnchantModule m = Eventyr.get().module(EnchantModule.class);
        if (m == null) return 0;
        for (Ench e : Ench.ALL) if (e.id.equals(id)) return m.level(stack, e);
        return 0;
    }

    int level(ItemStack stack, Ench e) {
        if (stack == null || stack.isEmpty() || !stack.hasItemMeta()) return 0;
        Enchantment en = enchants.get(e);
        return en == null ? 0 : stack.getEnchantmentLevel(en);
    }

    /** Level on the entity's main-hand item. */
    int held(LivingEntity le, Ench e) {
        return le.getEquipment() == null ? 0 : level(le.getEquipment().getItemInMainHand(), e);
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGH)
    public void onDamageEarly(EntityDamageByEntityEvent e) {
        combat.filterRicochet(e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageByEntityEvent e) {
        combat.onDamage(e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onLethal(EntityDamageEvent e) {
        secondWind.onDamage(e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onShoot(EntityShootBowEvent e) {
        combat.onShoot(e);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        combat.onKill(e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        gather.onBreak(e);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onDrops(BlockDropItemEvent e) {
        gather.onDrops(e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        if (e.isSneaking()) gather.onSneak(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        combat.forget(e.getPlayer().getUniqueId());
        gather.forget(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ /enchants

    private Component list() {
        Component out = Component.text("Eventyr enchantments", VIOLET);
        for (Ench e : Ench.ALL) {
            boolean treasure = e == Ench.STORMCALLER || e == Ench.SECOND_WIND;
            out = out.appendNewline()
                    .append(Component.text(" " + e.title + " " + roman(e.max), treasure ? GOLD : VIOLET))
                    .append(Component.text(" - " + e.summary, NamedTextColor.GRAY));
        }
        return out;
    }

    static String roman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> String.valueOf(n);
        };
    }
}
