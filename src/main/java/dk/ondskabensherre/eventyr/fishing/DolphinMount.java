package dk.ondskabensherre.eventyr.fishing;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Dolphin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Tidecaller's Whistle mount: a tame dolphin the player rides. It swims where the player looks (W/S forward and
 * back, A/D strafe), Jump near the surface leaps out and glides on an energy bar, Sneak lets it go. One per player;
 * it vanishes on logout, death, world change or after too long out of water. Invulnerable, so abilities never hit it.
 */
final class DolphinMount {
    static final NamespacedKey TAG = Keys.key("fishing_mount");

    private static final class Ride {
        final Dolphin dolphin;
        final double max, regen;
        double energy;
        int dry, age;
        boolean flying;
        Vector vel = new Vector();

        Ride(Dolphin d, double max, double regen) {
            this.dolphin = d;
            this.max = max;
            this.regen = regen;
            this.energy = max;
        }
    }

    private final FishingModule module;
    private final Map<UUID, Ride> rides = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();

    DolphinMount(FishingModule module) {
        this.module = module;
    }

    boolean riding(Player p) {
        return rides.containsKey(p.getUniqueId());
    }

    boolean isMount(Entity e) {
        return e instanceof Dolphin && e.getPersistentDataContainer().has(TAG, PersistentDataType.STRING);
    }

    /** Right-click with the whistle. */
    void summon(Player p) {
        FishingData.Mount cfg = module.data().settings.mount;
        if (rides.containsKey(p.getUniqueId())) { dismiss(p, true); return; }
        long now = System.currentTimeMillis();
        Long until = cooldown.get(p.getUniqueId());
        if (until != null && until > now) {
            p.sendActionBar(Component.text("Your dolphin is resting (" + ((until - now) / 1000 + 1) + "s)", NamedTextColor.GRAY));
            return;
        }
        Location spot = water(p.getLocation());
        if (spot == null) {
            p.sendActionBar(Component.text("The whistle needs water nearby.", NamedTextColor.GRAY));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            return;
        }
        spot.setYaw(p.getLocation().getYaw());
        Dolphin d = p.getWorld().spawn(spot, Dolphin.class, e -> {
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.setInvulnerable(true);
            e.setAware(false);
            e.setSilent(false);
            e.customName(Component.text(p.getName() + "'s Dolphin", TextColor.color(0x9FE9D8)));
            e.setCustomNameVisible(false);
            e.getPersistentDataContainer().set(TAG, PersistentDataType.STRING, p.getUniqueId().toString());
        });
        d.addPassenger(p);
        double meal = 1 + Math.max(0, Angler.cookingBuff(p, "flight_energy"));
        rides.put(p.getUniqueId(), new Ride(d, cfg.energy_max * meal, cfg.energy_regen * meal));
        p.getWorld().playSound(spot, Sound.ENTITY_DOLPHIN_PLAY, 1f, 1.1f);
        p.getWorld().spawnParticle(Particle.SPLASH, spot, 40, 0.6, 0.2, 0.6, 0.2);
        p.getWorld().spawnParticle(Particle.BUBBLE_COLUMN_UP, spot, 20, 0.4, 0.3, 0.4, 0.05);
        AdvancementModule.event(p, "dolphin_ride");
    }

    private static Location water(Location at) {
        Block base = at.getBlock();
        for (int r = 0; r <= 3; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++)
                    for (int dy = -2; dy <= 1; dy++) {
                        Block b = base.getRelative(dx, dy, dz);
                        if (b.getType() == Material.WATER) return b.getLocation().add(0.5, 0.1, 0.5);
                    }
        return null;
    }

    void dismiss(Player p, boolean cool) {
        Ride r = rides.remove(p.getUniqueId());
        if (r == null) return;
        Dolphin d = r.dolphin;
        if (d.isValid()) {
            Location at = d.getLocation();
            d.eject();
            d.getWorld().spawnParticle(Particle.BUBBLE_POP, at, 30, 0.5, 0.4, 0.5, 0.05);
            d.getWorld().spawnParticle(Particle.SPLASH, at, 25, 0.5, 0.2, 0.5, 0.1);
            d.getWorld().playSound(at, Sound.ENTITY_DOLPHIN_SPLASH, 1f, 1.2f);
            d.remove();
        }
        p.setFallDistance(0);
        if (cool) cooldown.put(p.getUniqueId(), System.currentTimeMillis() + module.data().settings.mount.cooldown_seconds * 1000L);
    }

    void clear() {
        for (Ride r : rides.values()) if (r.dolphin.isValid()) { r.dolphin.eject(); r.dolphin.remove(); }
        rides.clear();
    }

    /** Called every tick by the module. */
    void tick() {
        if (rides.isEmpty()) return;
        FishingData.Mount cfg = module.data().settings.mount;
        List<Player> dried = new ArrayList<>();
        Iterator<Map.Entry<UUID, Ride>> it = rides.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Ride> en = it.next();
            Player p = module.plugin().getServer().getPlayer(en.getKey());
            Ride r = en.getValue();
            Dolphin d = r.dolphin;
            if (p == null || !d.isValid() || p.isDead() || !d.getPassengers().contains(p)) {
                if (d.isValid()) { d.eject(); d.remove(); }
                it.remove();
                if (p != null) p.setFallDistance(0);
                continue;
            }
            r.age++;
            step(p, r, cfg);
            if (r.dry > cfg.dry_ticks) dried.add(p);
        }
        for (Player p : dried) {
            p.sendActionBar(Component.text("Your dolphin slipped back to the sea.", NamedTextColor.GRAY));
            dismiss(p, true);
        }
    }

    private void step(Player p, Ride r, FishingData.Mount cfg) {
        Dolphin d = r.dolphin;
        Input in = p.getCurrentInput();
        boolean wet = d.isInWater();
        Location look = p.getLocation();
        Vector dir = look.getDirection();
        Vector flat = new Vector(dir.getX(), 0, dir.getZ());
        if (flat.lengthSquared() < 1e-4) flat = new Vector(0, 0, 1);
        flat.normalize();
        Vector side = new Vector(-flat.getZ(), 0, flat.getX());
        Vector want = new Vector();
        if (wet) {
            r.flying = false;
            r.dry = 0;
            r.energy = Math.min(r.max, r.energy + r.regen);
            if (in.isForward()) want.add(dir.clone().multiply(cfg.swim_speed));
            if (in.isBackward()) want.add(dir.clone().multiply(-cfg.back_speed));
            if (in.isLeft()) want.add(side.clone().multiply(-cfg.strafe));
            if (in.isRight()) want.add(side.clone().multiply(cfg.strafe));
            r.vel.multiply(1 - cfg.accel).add(want.multiply(cfg.accel));
            boolean surface = !d.getLocation().clone().add(0, 1.2, 0).getBlock().isLiquid();
            if (in.isJump() && surface && r.energy >= cfg.leap_cost) {
                r.energy -= cfg.leap_cost;
                r.flying = true;
                r.vel = flat.clone().multiply(cfg.leap_speed).setY(cfg.leap_speed);
                d.getWorld().playSound(d.getLocation(), Sound.ENTITY_DOLPHIN_JUMP, 1f, 1f);
                d.getWorld().spawnParticle(Particle.SPLASH, d.getLocation(), 40, 0.5, 0.2, 0.5, 0.3);
            } else if (in.isJump() && !surface) {
                r.vel.setY(Math.max(r.vel.getY(), 0.25));
            }
            if (want.lengthSquared() > 0.01 && r.age % 3 == 0)
                d.getWorld().spawnParticle(Particle.BUBBLE, d.getLocation().add(0, 0.3, 0), 2, 0.2, 0.1, 0.2, 0.02);
            if (r.age % 60 == 0 && want.lengthSquared() > 0.01) d.getWorld().playSound(d.getLocation(), Sound.ENTITY_DOLPHIN_SWIM, 0.5f, 1.1f);
        } else {
            r.dry++;
            boolean glide = r.flying && r.energy > 0 && (in.isJump() || in.isForward());
            if (glide) {
                r.energy = Math.max(0, r.energy - cfg.energy_flight_cost);
                Vector target = dir.clone().multiply(cfg.glide_speed);
                r.vel.multiply(0.88).add(target.multiply(0.12));
                r.vel.setY(r.vel.getY() - 0.012);
                if (r.age % 2 == 0) d.getWorld().spawnParticle(Particle.CLOUD, d.getLocation(), 1, 0.1, 0.05, 0.1, 0.0);
                if (r.age % 4 == 0) d.getWorld().spawnParticle(Particle.FALLING_WATER, d.getLocation(), 2, 0.3, 0.1, 0.3, 0);
            } else {
                r.vel.setX(r.vel.getX() * 0.96).setZ(r.vel.getZ() * 0.96).setY(r.vel.getY() - 0.07);
                if (d.isOnGround()) r.vel.setX(r.vel.getX() * 0.6).setZ(r.vel.getZ() * 0.6);
            }
            if (r.energy <= 0) r.flying = false;
        }
        if (r.vel.length() > 1.6) r.vel.normalize().multiply(1.6);
        d.setVelocity(r.vel);
        if (r.vel.lengthSquared() > 0.003) {
            float yaw = (float) Math.toDegrees(Math.atan2(-r.vel.getX(), r.vel.getZ()));
            float pitch = (float) -Math.toDegrees(Math.atan2(r.vel.getY(), Math.hypot(r.vel.getX(), r.vel.getZ())));
            d.setRotation(yaw, Math.max(-60, Math.min(60, pitch)));
        }
        if (r.age % 20 == 0) p.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, 60, 0, true, false, false));
        if (r.age % 2 == 0 && !module.playing(p)) {
            Component bar = Hud.energy(r.energy / r.max);
            if (!wet && r.dry > cfg.dry_ticks / 2) bar = Component.empty().append(bar).append(Component.text("  Find water!", NamedTextColor.RED));
            ActionBar.hud(p, bar);
        }
    }
}
