package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import java.util.Iterator;
import java.util.Map;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Craftable machines and gadgets: drills with engine heat, bores, vents and the Starcore Lance; chainsaws that grind,
 * fell trees and rip; seven gadgets (ripcord launcher, sonar, snapjaw traps, flare mortar, clockwork sentry, rocket
 * treads, homeward anchor) and one hidden form. Content: tools/patches/40_gadgets_patch.py; art:
 * tools/pack_gadgets.py. Abilities are signatures registered with the {@link AbilityModule}; the extra controls
 * (vent, lance, rip, the hidden form) are read here. Every effect lives on its own timer and is cleaned up in
 * {@link #disable()}.
 */
public final class GadgetModule implements Module, Listener {

    @Override
    public void enable() {
        AbilityModule m = AbilityModule.get();
        if (m == null) {
            Eventyr.get().getLogger().warning("GadgetModule: the ability module is missing, gadgets disabled");
            return;
        }
        for (String sig : Kit.DRILLS.values()) m.registerSignature(sig, Drills::bore);
        for (String sig : Kit.SAWS.values()) m.registerSignature(sig, Saws::grind);
        m.registerSignature("ripcord", Gadgets::ripcord);
        m.registerSignature("rocket_hop", Gadgets::rocketHop);
        m.registerSignature("homeward", Gadgets::homeward);
        m.registerSignature("starshell", Gadgets::starshell);
        m.registerSignature("sentry_deploy", Deployables::sentry);
        m.registerSignature("snapjaw", Deployables::snapjaw);
        m.registerSignature("deep_ping", Sonar::ping);
    }

    @Override
    public void disable() {
        GFx.shutdown();          // ends every effect (their end steps run) and removes every display
        Sawbound.shutdown();
        Saws.shutdown();
        Drills.shutdown();
        HeldBore.shutdown();
        Engine.shutdown();
        Gadgets.shutdown();
        Deployables.shutdown();
    }

    // ------------------------------------------------------------------ extra controls

    /** Right-click with a drill vents (sneak: Starcore Lance); sneak + right-click with a ripping chainsaw rips. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (Input.skip(p)) return;
        ItemDef def = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (def == null) return;
        if ("drill".equals(def.type)) {
            // Task 66: hold right-click = bore (the item stays "in use" while held); sneak + right-click = vent,
            // or the Starcore Lance on the Starcore Excavator once its core is hot enough.
            if (Input.blockFirst(e)) return;
            Input.claim(p);
            String drillSig = Kit.DRILLS.getOrDefault(def.id, "");
            if (p.isSneaking()) {
                e.setUseItemInHand(Event.Result.DENY);
                if (Kit.LANCE_DRILL.equals(def.id)
                        && Engine.get(p, def.id) >= GFx.param(drillSig, "lance_min_heat", 50)) Drills.lance(p, def, drillSig);
                else Drills.vent(p, def, drillSig);
                return;
            }
            HeldBore.start(p, def);
            return;
        }
        if (!Kit.CHAINSAWS.contains(def.id)) return;
        double formTier = Sawbound.tier(p);
        if (p.isSneaking()) {
            boolean used = false;
            if (formTier >= 0) used = Saws.rip(p, def.id, 9, 6 + 2 * formTier, 50, false);
            else if (Kit.RIP_SAW.equals(def.id)) {
                String sig = Kit.SAWS.get(def.id);
                used = Saws.rip(p, def.id, GFx.param(sig, "rip_distance", 10), GFx.param(sig, "rip_damage", 20),
                        (int) GFx.param(sig, "rip_cooldown", 120), true);
            }
            if (used) {
                Input.claim(p);
                e.setUseItemInHand(Event.Result.DENY);
                return;
            }
        }
        if (formTier >= 0 && !Kit.SAWS.containsKey(def.id)) {   // the foundry Chainsaw grinds too while the form is awake
            Input.claim(p);
            e.setUseItemInHand(Event.Result.DENY);
            Saws.press(p, def.id, "deepcut_grind");
        }
    }

    /** Holding right-click on a mob sends entity clicks: they keep the grind going too. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        String id = ItemModule.idOf(p.getInventory().getItemInMainHand());
        if (id == null) return;
        String sig = Kit.SAWS.get(id);
        if (sig == null && Kit.CHAINSAWS.contains(id) && Sawbound.active(p)) sig = "deepcut_grind";
        if (sig != null) Saws.press(p, id, sig);
    }

    /** A held drill bore: what it cuts goes straight into the inventory (whatever does not fit stays on the ground). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        if (!HeldBore.active(p) || !p.getWorld().equals(e.getBlock().getWorld())
                || e.getBlock().getLocation().distanceSquared(p.getLocation()) > 10 * 10) return;
        for (Iterator<Item> it = e.getItems().iterator(); it.hasNext(); ) {
            Item drop = it.next();
            Map<Integer, ItemStack> left = p.getInventory().addItem(drop.getItemStack());
            if (left.isEmpty()) it.remove();
            else drop.setItemStack(left.values().iterator().next());
        }
    }

    /** Our chainsaws fell whole trees. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        ItemDef def = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (def != null && Kit.SAWS.containsKey(def.id)) Saws.fell(p, def, e);
    }

    /** Sneak + F with a chainsaw in hand while carrying three. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (!p.isSneaking()) return;
        String id = ItemModule.idOf(p.getInventory().getItemInMainHand());
        if (id == null || !Kit.CHAINSAWS.contains(id)) return;
        if (Sawbound.trigger(p)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ damage, deaths, leaving

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
            if (Gadgets.consumeNoFall(p)) e.setCancelled(true);
            return;
        }
        Gadgets.hurt(p);
    }

    /** Melee hits land harder while the hidden form is awake. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMelee(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK && e.getCause() != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        double mul = Sawbound.meleeMultiplier(p);
        if (mul <= 1) return;
        e.setDamage(e.getDamage() * mul);
        if (e.getEntity() instanceof LivingEntity v) {
            v.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, v.getLocation().add(0, v.getHeight() / 2, 0), 8, 0.25, 0.3, 0.25, 0.3);
        }
    }

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        Player k = e.getEntity().getKiller();
        if (k != null && Sawbound.active(k)) Sawbound.fed(k);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Sawbound.stop(e.getEntity());
        Saws.forget(e.getEntity());
        HeldBore.forget(e.getEntity());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Sawbound.stop(e.getPlayer());
        HeldBore.forget(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Sawbound.stop(p);
        Saws.forget(p);
        HeldBore.forget(p);
        Gadgets.forget(p);
        Deployables.forget(p.getUniqueId());
        Engine.forget(p.getUniqueId());
    }
}
