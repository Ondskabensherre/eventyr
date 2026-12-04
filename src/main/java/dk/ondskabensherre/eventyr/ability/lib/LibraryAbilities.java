package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Registers every library ability of SPEC.md §4 with the {@link AbilityModule}, wires the listeners of the stateful
 * abilities and cleans all of their timers, entities, blocks and attribute changes up on disable. Also uses up one
 * consumable item when one of its right-click abilities runs (once per use, even with several abilities).
 */
public final class LibraryAbilities implements Module {

    /** Shadow callbacks inherit their caster so dismissal can stop their timers and temporary entities. */
    public static boolean runScoped(dk.ondskabensherre.eventyr.ability.AbilityHandler handler, AbilityContext context) {
        var before = Fx.shadowCaster;
        Fx.shadowCaster = dk.ondskabensherre.eventyr.mythic.ShadowArmy.isShadow(context.caster()) ? context.caster() : null;
        try { return handler.run(context); } finally { Fx.shadowCaster = before; }
    }

    public static void cancelShadow(org.bukkit.entity.LivingEntity caster) { Fx.cancelShadow(caster); }

    private final List<Listener> listeners = new ArrayList<>();
    private final Map<UUID, Long> consumedAt = new HashMap<>();
    private volatile boolean live;

    @Override
    public void enable() {
        AbilityModule m = AbilityModule.get();
        if (m == null) {
            Eventyr.get().getLogger().warning("LibraryAbilities: the ability module is missing, no abilities registered");
            return;
        }
        ProjectileAbilities.register(m);
        AreaAbilities.register(m);
        MovementAbilities.register(m);
        Grapple.register(m);
        MagnetAbilities.register(m);
        Passives.register(m);
        OnHitAbilities.register(m);
        SupportAbilities.register(m);
        ToolAbilities.register(m);
        MobAbilities.register(m);
        for (Listener l : List.of(new Freeze(), new Passives(), new Grapple(), new ProjectileAbilities(),
                new SupportAbilities(), new ToolAbilities(), new MobAbilities())) {
            Bukkit.getPluginManager().registerEvents(l, Eventyr.get());
            listeners.add(l);
        }
        live = true;
        m.onUse(this::consume);
    }

    @Override
    public void disable() {
        live = false;
        for (Listener l : listeners) HandlerList.unregisterAll(l);
        listeners.clear();
        consumedAt.clear();
        Grapple.shutdown();
        Fx.shutdown(); // runs every effect's end step: shields, veils, timestop, burrows, webs
        SupportAbilities.shutdown();
        MobAbilities.shutdown();
        ToolAbilities.shutdown();
        Passives.shutdown();
        Freeze.shutdown();
    }

    @Override
    public void reload() {
        ToolAbilities.reload();
    }

    private void consume(AbilityContext ctx) {
        if (!live) return;
        Player p = ctx.player();
        ItemDef def = ctx.def();
        if (p == null || def == null || !"consumable".equals(def.type) || p.getGameMode() == GameMode.CREATIVE) return;
        if (!"right_click".equals(ctx.trigger()) && !"sneak_right_click".equals(ctx.trigger())) return;
        long tick = Bukkit.getCurrentTick();
        Long last = consumedAt.put(p.getUniqueId(), tick);
        if (last != null && last == tick) return;
        if (consumedAt.size() > 64) consumedAt.values().removeIf(t -> t < tick - 20);
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!def.id.equals(ItemModule.idOf(hand))) return;
        hand.setAmount(hand.getAmount() - 1);
        p.getInventory().setItemInMainHand(hand.getAmount() > 0 ? hand : null);
        p.swingMainHand();
        p.getWorld().playSound(p.getLocation(), useSound(def), SoundCategory.PLAYERS, 0.8f, 1f + (float) Fx.rnd().nextGaussian() * 0.05f);
    }

    /** What using up a consumable sounds like, from what it is called. */
    private static Sound useSound(ItemDef def) {
        String n = (def.id + " " + (def.name == null ? "" : def.name)).toLowerCase(Locale.ROOT);
        if (n.matches(".*(brew|flask|draught|tonic|phial|potion|elixir).*")) return Sound.ENTITY_GENERIC_DRINK;
        if (n.matches(".*(bread|cake|ration|jerky|food|berry).*")) return Sound.ENTITY_GENERIC_EAT;
        if (n.matches(".*(injector|syringe).*")) return Sound.BLOCK_PISTON_EXTEND;
        if (n.matches(".*(bandage|salve|poultice).*")) return Sound.ITEM_ARMOR_EQUIP_LEATHER;
        if (n.matches(".*(bomb|pouch|pearl|incense).*")) return Sound.ENTITY_SPLASH_POTION_THROW;
        return Sound.ENTITY_ITEM_PICKUP;
    }
}
