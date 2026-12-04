package dk.ondskabensherre.eventyr.vehicle;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Vehicles: the Hang Glider ({@link Glider}) and the Small Airship ({@link Airship}, {@link Airships}). Content:
 * tools/patches/85_vehicles_patch.py; art: tools/pack_vehicles.py. Airships persist in plugins/Eventyr/airships.json
 * and their models exist only while their chunk is loaded. Every task and entity is removed in {@link #disable()}.
 * Command: /airship (where are my airships), /airship remove (admin: nearest ship back to an item).
 */
public final class VehicleModule implements Module, Listener {
    private final StormFlights stormFlights = new StormFlights();
    private final RealVehicles machines = new RealVehicles();

    @Override
    public void enable() {
        Airships.enable();
        stormFlights.enable();
        machines.enable();
        CommandHub.register(Commands.literal("airship")
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) list(p);
                    return 1;
                })
                .then(Commands.literal("remove").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player p) {
                                p.sendMessage(Component.text(Airships.removeNearest(p), NamedTextColor.GOLD));
                            }
                            return 1;
                        })), "Where your airships are parked");
    }

    @Override
    public void disable() {
        machines.disable();
        stormFlights.disable();
        Airships.disable();      // riders off (slow fall in the air), models removed, positions saved
        VFx.shutdown();          // every timer ends and every remaining display goes
        Glider.shutdown();
    }

    private static void list(Player p) {
        var mine = Airships.ownedBy(p.getUniqueId());
        if (mine.isEmpty()) {
            p.sendMessage(Component.text("You have no airships out.", NamedTextColor.GRAY));
            return;
        }
        p.sendMessage(Component.text("Your airships:", NamedTextColor.GOLD));
        for (Airship a : mine) {
            World w = a.world();
            String where = (w == null ? "?" : w.getName()) + " " + (int) Math.floor(a.x) + " " + (int) Math.floor(a.y)
                    + " " + (int) Math.floor(a.z);
            p.sendMessage(Component.text(" - " + where + " · fuel " + Airships.pct(a.fuel)
                    + (a.riders().isEmpty() ? " · parked" : " · flying"), NamedTextColor.GRAY));
        }
    }

    // ------------------------------------------------------------------ glider

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom(), to = e.getTo();
        if (to.getY() == from.getY()) return;
        Glider.onMove(e.getPlayer(), from.getY(), to.getY());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && e.getEntity() instanceof Player p && Glider.consumeSafeLanding(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (!Glider.gliding(p)) return;
        Location from = e.getFrom(), to = e.getTo();
        if (!from.getWorld().equals(to.getWorld()) || from.distanceSquared(to) > 16) Glider.close(p, null, false);
    }

    // ------------------------------------------------------------------ items in hand

    /** Glider: right-click opens/folds in mid-air. Airship item: right-click a block to set it down. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (Input.skip(p)) return;
        ItemStack held = e.getItem();
        if (VFx.is(held, Glider.ITEM)) {
            if (Input.blockFirst(e)) return;
            if (Glider.click(p) || e.getHand() == EquipmentSlot.HAND) {
                Input.claim(p);
                e.setUseItemInHand(Event.Result.DENY);
            }
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || !VFx.is(held, Airship.ITEM)) return;
        // a protection (Colosseum, spawn) already refused this click
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.useInteractedBlock() == Event.Result.DENY) return;
        if (Input.blockFirst(e)) return;
        Input.claim(p);
        e.setUseItemInHand(Event.Result.DENY);
        e.setUseInteractedBlock(Event.Result.DENY);
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getClickedBlock() == null) {
            VFx.bar(p, "Right-click the ground to set the airship down", 0xC8C8C8);
            return;
        }
        Airships.place(p, e.getClickedBlock(), e.getBlockFace(), p.getInventory().getItemInMainHand());
    }

    // ------------------------------------------------------------------ airship hitboxes and seats

    @EventHandler(priority = EventPriority.LOW)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Entity clicked = e.getRightClicked();
        if (!VFx.ours(clicked)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (Input.skip(p)) return;
        if (Airships.click(p, clicked)) Input.claim(p);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        if (!VFx.ours(e.getAttacked())) return;
        e.setCancelled(true);
        Airships.punch(e.getPlayer(), e.getAttacked());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p) || !VFx.ours(e.getDismounted())) return;
        if (Airships.dismount(p, e.getDismounted(), e.isCancellable())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ leaving

    @EventHandler(priority = EventPriority.LOW)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Airships.quit(p);
        Glider.forget(p);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Glider.close(e.getEntity(), null, false);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Glider.close(e.getPlayer(), null, false);
    }
}
