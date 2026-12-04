package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Three falling display meteorites leave mineable ore inside temporary blackstone crater scenery. */
final class MeteorEvent extends EventRun {
    private final List<Crater> craters = new ArrayList<>();
    private int ticks;
    private static final class Crater {
        final Location at;
        final List<Entity> scenery = new ArrayList<>();
        BlockDisplay meteor, ore;
        Interaction hit;
        TextDisplay label;
        int impact, remaining = 3;
        Crater(Location at) { this.at = at; }
    }

    MeteorEvent(WorldEventsModule owner, World world) { super(owner, world, "meteor_shower"); }

    @Override boolean start() {
        List<Player> players = owner.players(world);
        for (int i = 0; i < 3; i++) {
            Location at = owner.site(players.get(i % players.size()), 24, 60);
            if (at == null || !at.clone().add(12, 48, 0).isChunkLoaded()
                    || craters.stream().anyMatch(c -> c.at.distanceSquared(at) < 144)) continue;
            Crater c = new Crater(at); c.impact = 100 + i * 100;
            c.meteor = block(at.clone().add(12, 48, 0), Material.MAGMA_BLOCK, 1.8f, 1.8f, 1.8f, 0xFF8433);
            craters.add(c);
            announce("Meteor incoming at " + WorldEventsModule.coords(at) + " — impact in " + c.impact / 20 + "s!");
        }
        return !craters.isEmpty();
    }

    @Override void tick() {
        ticks++;
        for (Crater c : craters) {
            if (ticks > c.impact || c.remaining == 0) continue;
            if (!c.at.isChunkLoaded()) { finish("Meteor Shower faded: an impact site unloaded."); return; }
            if (dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.frozen(c.meteor.getLocation(), null)) { c.impact++; continue; }
            int left = c.impact - ticks;
            if (left <= 40 && left > 0) {
                Location pos = c.at.clone().add(12 * left / 40.0, 48 * left / 40.0, 0);
                c.meteor.teleport(pos);
                world.spawnParticle(Particle.FLAME, pos, 5, 0.3, 0.3, 0.3, 0.02);
            }
            if (ticks % 10 == 0) WorldEventFx.ring(c.at, 3, 16, 0xFFAA55);
            if (left == 0) impact(c);
        }
    }

    private void impact(Crater c) {
        WorldEventFx.remove(c.meteor); displays--;
        WorldEventFx.impact(c.at, 0xFFAA55);
        for (int i = 0; i < 4; i++) {
            double angle = Math.PI * i / 2;
            Location landing = c.at.clone().add(Math.cos(angle) * 1.2, 0.1, Math.sin(angle) * 1.2);
            BlockDisplay fragment = block(landing, Material.BLACKSTONE, 1.4f, 0.5f, 1.4f, 0x5E4133);
            c.scenery.add(fragment);
            WorldEventFx.land(fragment, c.at, landing);
        }
        c.ore = block(c.at.clone().add(0, 0.5, 0), Material.DEEPSLATE_DIAMOND_ORE, 1, 1, 1, 0xAEEFFF);
        c.scenery.add(c.ore);
        c.hit = hitbox(c.at, 2, 1.6f); c.scenery.add(c.hit);
        c.label = label(c.at.clone().add(0, 2.2, 0), "Meteor ore • click to mine (3)", 0xAEEFFF); c.scenery.add(c.label);
        announce("Meteor crashed at " + WorldEventsModule.coords(c.at) + ". Race for its rare ore!");
    }

    @Override void second() {
        if (seconds >= owner.duration(id, 300)) { finish("The Meteor Shower is over; unclaimed starlight fades."); return; }
        for (Crater c : craters) if (ticks >= c.impact && c.remaining > 0 && c.at.isChunkLoaded()) {
            WorldEventFx.ring(c.at.clone().add(0, 0.2, 0), 2, 16, 0xAEEFFF);
            world.spawnParticle(Particle.END_ROD, c.at.clone().add(0, 1, 0), 5, 0.5, 0.5, 0.5, 0.01);
        }
        if (craters.stream().allMatch(c -> c.remaining == 0)) finish("Every meteor crater has been mined!");
    }

    @Override void use(Player p, Entity target) {
        if (done) return;
        for (Crater c : craters) if (c.scenery.contains(target) && c.remaining > 0 && near(p, c.at, 4)) {
            ItemStack ore = new ItemStack(c.remaining == 1 ? Material.EMERALD : Material.DIAMOND, c.remaining == 1 ? 3 : 2);
            if (p.getInventory().firstEmpty() < 0) { p.sendActionBar(Component.text("Free an inventory slot for the meteor ore first.")); return; }
            p.getInventory().addItem(ore);
            c.remaining--;
            credit(p); reward(p);
            p.playSound(c.at, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1, 0.8f + c.remaining * 0.2f);
            if (c.remaining == 0) { c.scenery.forEach(WorldEventFx::remove); displays -= 6; }
            else c.label.text(Component.text("Meteor ore • click to mine (" + c.remaining + ")"));
            return;
        }
    }
}
