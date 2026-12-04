package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayList;
import java.util.List;

/** Portals charge while players sneak nearby; a capped trickle of invaders threatens slow seals. */
final class RiftEvent extends EventRun {
    private final List<Rift> rifts = new ArrayList<>();
    private final List<Mob> invaders = new ArrayList<>();
    private int spawned;
    private static final class Rift {
        final Location at;
        final List<Entity> scenery = new ArrayList<>();
        TextDisplay label;
        int charge;
        boolean closed;
        Rift(Location at) { this.at = at; }
    }
    RiftEvent(WorldEventsModule owner, World world) { super(owner, world, "rift_surge"); }
    @Override boolean start() {
        List<Player> players = owner.players(world);
        for (int i = 0; i < EventRules.rifts(players.size()); i++) {
            Location at = owner.site(players.get(i % players.size()), 20, 50);
            if (at == null || rifts.stream().anyMatch(r -> r.at.distanceSquared(at) < 100)) continue;
            Rift r = new Rift(at);
            r.scenery.add(block(at.clone().add(0, 2, 0), Material.CRYING_OBSIDIAN, 0.35f, 4, 0.35f, 0xAA55FF));
            r.scenery.add(block(at.clone().add(3, 2, 0), Material.CRYING_OBSIDIAN, 0.35f, 4, 0.35f, 0xAA55FF));
            r.scenery.add(block(at.clone().add(1.5, 4, 0), Material.CRYING_OBSIDIAN, 3.4f, 0.35f, 0.35f, 0xAA55FF));
            r.scenery.add(block(at.clone().add(1.5, 2, 0), Material.PURPLE_STAINED_GLASS, 2.8f, 3.7f, 0.15f, 0xC27AFF));
            r.label = label(at.clone().add(1.5, 5, 0), "Rift • sneak within 4 blocks to seal", 0xC27AFF); r.scenery.add(r.label);
            rifts.add(r); announce("Rift opens at " + WorldEventsModule.coords(at) + "!");
        }
        return !rifts.isEmpty();
    }
    @Override void second() {
        if (seconds >= owner.duration(id, 300)) { finish("The rifts overwhelmed the seals; the surge receded without rewards."); return; }
        invaders.removeIf(m -> !m.isValid() || m.isDead());
        for (Rift r : rifts) if (!r.closed) {
            if (!r.at.isChunkLoaded()) { finish("The Rift Surge faded as a portal unloaded."); return; }
            List<Player> sealing = owner.players(world).stream().filter(p -> p.isSneaking() && near(p, r.at.clone().add(1.5, 0, 0), 4)).toList();
            if (!sealing.isEmpty()) {
                r.charge += Math.min(2, sealing.size());
                sealing.forEach(this::credit);
            }
            r.label.text(Component.text("Rift • " + Math.min(100, r.charge * 100 / 24) + "% sealed • sneak nearby"));
            WorldEventFx.ring(r.at.clone().add(1.5, 0.2, 0), 3, 16, 0xAA55FF);
            world.spawnParticle(Particle.PORTAL, r.at.clone().add(1.5, 2, 0), 16, 1, 1.5, 0.1, 0.2);
            if (r.charge >= 24) {
                r.closed = true;
                WorldEventFx.collapse(r.scenery, r.at.clone().add(1.5, 2, 0));
                WorldEventFx.impact(r.at, 0xAA55FF); announce("A rift has been sealed!");
            } else if (seconds >= 20 && seconds % 15 == 5 && invaders.size() < EventRules.mobs(roster.size()) && spawned < 24) {
                Location spot = owner.surface(world, r.at.getBlockX() + 4, r.at.getBlockZ());
                if (spot != null) { Mob mob = hostile(spot, "Rift Invader", false); if (mob != null) { invaders.add(mob); spawned++; } }
            }
        }
        for (Mob mob : invaders) {
            Location nearest = rifts.stream().min(java.util.Comparator.comparingDouble(r -> r.at.distanceSquared(mob.getLocation()))).orElseThrow().at;
            aim(mob, nearest);
            if (mob.getLocation().distanceSquared(nearest) > 48 * 48) mob.remove();
        }
        if (rifts.stream().allMatch(r -> r.closed)) {
            for (var entry : contribution.entrySet()) if (EventRules.riftReward(entry.getValue())) owner.reward(token, entry.getKey(), id);
            finish("All rifts are sealed! Contributors earned Rift Surge Event Crates.");
        }
    }
    @Override void killed(Player p, LivingEntity mob) { if (invaders.contains(mob) && participant(p)) { for (int i = 0; i < 6; i++) credit(p); } }
}
