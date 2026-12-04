package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Mob;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** An interpolated display wagon travels a checked natural route, defended through three small ambushes. */
final class CaravanEvent extends EventRun {
    private final List<Location> route = new ArrayList<>();
    private final List<BlockDisplay> wagon = new ArrayList<>();
    private final List<Vector> offsets = new ArrayList<>();
    private final List<IronGolem> guards = new ArrayList<>();
    private final List<Mob> raiders = new ArrayList<>();
    private final Set<UUID> fighters = new HashSet<>();
    private TextDisplay label;
    private int progress, wave, integrity = 100, stalled;

    CaravanEvent(WorldEventsModule owner, World world) { super(owner, world, "merchant_caravan"); }
    @Override boolean start() {
        for (Player p : owner.players(world)) {
            for (int attempt = 0; attempt < 12 && route.size() < 64; attempt++) {
                Location from = owner.site(p, 20, 48); if (from == null) continue;
                List<Location> candidate = new ArrayList<>();
                double angle = attempt * Math.PI / 6;
                Location last = from;
                for (int step = 0; step <= 96; step++) {
                    Location at = owner.surface(world, (int) Math.floor(from.getX() + Math.cos(angle) * step), (int) Math.floor(from.getZ() + Math.sin(angle) * step));
                    if (at == null || Math.abs(at.getY() - last.getY()) > 1) break;
                    candidate.add(at); last = at;
                }
                if (candidate.size() >= 64) { route.clear(); route.addAll(candidate); }
            }
            if (route.size() >= 64) break;
        }
        if (route.size() < 64) return false;
        Location at = route.getFirst();
        part(at, new Vector(0, 0.8, 0), Material.SPRUCE_PLANKS, 2, 0.5f, 3);
        part(at, new Vector(0, 2, 0), Material.RED_WOOL, 2.5f, 0.4f, 3.3f);
        part(at, new Vector(0, 1.2, -0.7), Material.BARREL, 0.8f, 0.8f, 0.8f);
        for (int x : new int[]{-1, 1}) for (int z : new int[]{-1, 1}) {
            part(at, new Vector(x, 0.45, z), Material.DARK_OAK_LOG, 0.35f, 0.9f, 0.9f);
            part(at, new Vector(x, 1.5, z), Material.OAK_FENCE, 0.16f, 1.2f, 0.16f);
        }
        label = label(at.clone().add(0, 3.3, 0), "Merchant Caravan • 100%", 0xFFD57A);
        for (int side : new int[]{-1, 1}) {
            IronGolem guard = track(world.spawn(at.clone().add(side * 2, 0, 0), IronGolem.class, g -> {
                g.setPlayerCreated(true); g.setInvulnerable(true); g.setCollidable(false); g.setPersistent(false);
                g.customName(Component.text("Caravan Guard")); g.setCustomNameVisible(true); g.setRemoveWhenFarAway(false);
            })); guards.add(guard);
        }
        announce("Caravan departs " + WorldEventsModule.coords(at) + " → " + WorldEventsModule.coords(route.getLast()) + ". Follow its gold trail.");
        return true;
    }
    private void part(Location at, Vector offset, Material m, float x, float y, float z) {
        wagon.add(block(at.clone().add(offset), m, x, y, z, 0xC99A50)); offsets.add(offset);
    }
    @Override void second() {
        if (seconds >= owner.duration(id, 600)) { finish("The caravan turned back before reaching its destination."); return; }
        Location at = route.get(progress);
        if (!at.isChunkLoaded()) { finish("The caravan turned back as its route unloaded."); return; }
        for (Player p : owner.players(world)) if (near(p, at, 18)) credit(p);
        raiders.removeIf(m -> !m.isValid() || m.isDead());
        for (Mob raider : raiders) {
            aim(raider, at);
            if (raider.getLocation().distanceSquared(at) > 48 * 48) raider.remove();
        }
        for (IronGolem guard : guards) if (guard.isValid()) {
            guard.setTarget(raiders.isEmpty() ? null : raiders.getFirst());
            if (guard.getLocation().distanceSquared(at) > 36) guard.teleport(at.clone().add(guards.indexOf(guard) == 0 ? -2 : 2, 0, 0));
        }
        boolean escorted = owner.players(world).stream().anyMatch(p -> near(p, at, 20));
        if (!escorted) { if (++stalled >= 90) finish("The abandoned caravan retreated."); return; }
        stalled = 0;
        if (!raiders.isEmpty()) {
            if (seconds % 4 == 0 && raiders.stream().anyMatch(r -> r.getLocation().distanceSquared(at) < 25)) integrity -= 4;
        } else {
            if (wave < 3 && progress >= (wave + 1) * (route.size() - 1) / 4) ambush(at);
            else if (seconds % 2 == 0 && progress < route.size() - 1) {
                Location dest = route.get(progress + 1);
                Location safe = owner.surface(world, dest.getBlockX(), dest.getBlockZ());
                if (safe == null || Math.abs(safe.getY() - dest.getY()) > 0.1) { finish("The caravan's route became obstructed; it retreated safely."); return; }
                progress++; move(dest);
            }
        }
        label.text(Component.text("Caravan • " + integrity + "% • " + progress * 100 / (route.size() - 1) + "% travelled • wave " + wave + "/3"));
        WorldEventFx.ring(at.clone().add(0, 0.1, 0), 3, 12, 0xFFD57A);
        if (integrity <= 0) finish("Raiders forced the caravan to retreat.");
        else if (progress == route.size() - 1 && wave == 3 && raiders.isEmpty()) {
            for (var entry : contribution.entrySet()) if (EventRules.caravanReward(entry.getValue(), fighters.contains(entry.getKey()))) owner.reward(token, entry.getKey(), id);
            finish("The caravan arrived! Its escorts earned Merchant Caravan Event Crates.");
        }
    }
    private void move(Location at) {
        for (int i = 0; i < wagon.size(); i++) { wagon.get(i).setTeleportDuration(20); wagon.get(i).teleport(at.clone().add(offsets.get(i))); }
        label.teleport(at.clone().add(0, 3.3, 0));
    }
    private void ambush(Location at) {
        wave++;
        announce("Caravan ambush " + wave + "/3 at " + WorldEventsModule.coords(at) + "!");
        for (int i = 0; i < EventRules.mobs(roster.size()); i++) {
            Location spot = null;
            // Spawn only at safe ground close to the wagon, never at a distant player's home.
            for (int tries = 0; tries < 12; tries++) {
                double a = Math.PI * 2 * (i + tries * 0.3) / EventRules.mobs(roster.size());
                spot = owner.surface(world, at.getBlockX() + (int) (Math.cos(a) * 9), at.getBlockZ() + (int) (Math.sin(a) * 9));
                if (spot != null) break;
            }
            if (spot != null) { Mob mob = hostile(spot, "Caravan Raider", true); if (mob != null) raiders.add(mob); }
        }
    }
    @Override void killed(Player p, LivingEntity mob) { if (raiders.contains(mob) && participant(p)) fighters.add(p.getUniqueId()); }
}
