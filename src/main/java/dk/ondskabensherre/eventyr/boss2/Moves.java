package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Boat;
import org.bukkit.entity.ChestBoat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Squid;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Attacks shared by a boss and the weapons made from it. Every method works for a boss caster (victims = fighting
 * players and their pets) and a player caster (victims by the usual {@link dk.ondskabensherre.eventyr.util.Targets} rules),
 * draws its own warning, and keeps its state in the {@link Arena} that owns it.
 */
final class Moves {
    private Moves() {}

    static final NamespacedKey FROZEN = dk.ondskabensherre.eventyr.Keys.key("boss2_frozen");

    static void strike(Arena a, LivingEntity caster, LivingEntity v, double amount) {
        if (a instanceof Fight f && f.boss == caster) f.hit(v, amount);
        else Damage.deal(caster, v, amount);
    }

    // ------------------------------------------------------------------ bombs (goblin king, junkthrone maul, coin rain)

    /**
     * Lobs a bomb from {@code from} to {@code to} over {@code flight} ticks with a warning ring at the landing spot;
     * it bursts there for {@code damage} within {@code radius} (half damage at the edge). {@code landed} may be null.
     */
    static void bomb(Arena a, LivingEntity caster, Location from, Location to, int flight, double damage, double radius,
                     Color color, Consumer<Location> landed) {
        ItemDisplay d = a.displayCount() < 5 && Arena.displayRoom(from) ? a.item(from, new ItemStack(Material.TNT), 0.55f, false) : null;
        Location projectilePos = from.clone();
        Fx.sound(from, Sound.ENTITY_TNT_PRIMED, 1.0f, 1.3f);
        a.every(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> projectilePos, i -> {
            double t = Math.min(1.0, (i + 1) / (double) flight);
            Location p = Fx.arc(from, to, t, 3.5);
            projectilePos.set(p.getX(), p.getY(), p.getZ());
            if (d != null && d.isValid()) {
                d.teleport(p);
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(i * 0.5f, 1, 0, 0.3f),
                        new Vector3f(0.55f, 0.55f, 0.55f), new AxisAngle4f()));
            }
            p.getWorld().spawnParticle(Particle.SMOKE, p.clone().add(0, 0.4, 0), 2, 0.05, 0.05, 0.05, 0.01, null, true);
            if (i % 2 == 0) Fx.warn(to.clone().add(0, 0.15, 0), radius, color, flight - i, flight);
            if (i + 1 < flight) return true;
            a.kill(d);
            burst(a, caster, to, damage, radius);
            if (landed != null) landed.accept(to);
            return false;
        }), () -> a.kill(d));
    }

    static void burst(Arena a, LivingEntity caster, Location at, double damage, double radius) {
        Fx.p(at.clone().add(0, 0.5, 0), Particle.EXPLOSION, 2, 0.6, 0);
        Fx.p(at.clone().add(0, 0.4, 0), Particle.LARGE_SMOKE, 24, radius * 0.4, 0.04);
        Fx.p(at.clone().add(0, 0.3, 0), Particle.FLAME, 18, radius * 0.35, 0.05);
        Fx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 1.25f);
        for (LivingEntity v : Arena.victims(caster, at, radius + 0.5)) {
            double d = v.getLocation().distance(at);
            strike(a, caster, v, damage * (d <= radius * 0.5 ? 1.0 : 0.6));
            Damage.knock(v, at, 0.8, 0.45);
        }
    }

    /** Coins rain onto an area; after a moment every coin still lying there is bombed. Boss coins are real gold. */
    static void coinRain(Arena a, LivingEntity caster, Location center, int coins, double damage, double radius, boolean real) {
        List<Entity> drops = new ArrayList<>();
        List<Location> spots = new ArrayList<>();
        for (int i = 0; i < coins; i++) {
            double ang = Fx.rnd().nextDouble() * Math.PI * 2, r = 1 + Fx.rnd().nextDouble() * 7;
            Location g = Fx.ground(center.clone().add(Math.cos(ang) * r, 3, Math.sin(ang) * r));
            spots.add(g);
            Location sky = g.clone().add(0, 8 + Fx.rnd().nextDouble() * 3, 0);
            if (real) {
                drops.add(a.temp(sky.getWorld().dropItem(sky, new ItemStack(Material.GOLD_NUGGET, 1 + Fx.rnd().nextInt(2)), it -> {
                    it.setPickupDelay(12);
                    it.setVelocity(new Vector(0, -0.2, 0));
                    it.setCanMobPickup(false);
                    it.setGlowing(true);
                })));
            }
        }
        Fx.sound(center, Sound.ENTITY_ITEM_PICKUP, 2f, 0.6f);
        Fx.sound(center, Sound.BLOCK_CHAIN_BREAK, 1.5f, 1.6f);
        Set<UUID> hit = new HashSet<>();
        a.every(0, 2, i -> {
            int t = i * 2;
            if (!real && t < 20) for (Location s : spots) Fx.p(s.clone().add(0, 8 - t * 0.4, 0), Particle.WAX_ON, 2, 0.1, 0);
            if (t >= 22 && t < 50) {
                List<Location> where = live(drops, spots, real);
                for (Location s : where) {
                    Fx.warn(s.clone().add(0, 0.12, 0), radius, Color.fromRGB(0xFFC83A), 50 - t, 28);
                    if (t % 6 == 0) Fx.p(s.clone().add(0, 0.3, 0), Particle.WAX_ON, 3, 0.2, 0);
                }
                if (t % 8 == 0 && !where.isEmpty()) Fx.sound(where.get(0), Sound.ENTITY_TNT_PRIMED, 1.0f, 1.8f);
            }
            if (t < 50) return true;
            for (Location s : live(drops, spots, real)) {
                Fx.p(s.clone().add(0, 0.5, 0), Particle.EXPLOSION, 1, 0.3, 0);
                Fx.p(s.clone().add(0, 0.4, 0), Particle.LARGE_SMOKE, 8, 0.6, 0.03);
                Arena.once(hit, Arena.victims(caster, s, radius), v -> {
                    strike(a, caster, v, damage);
                    Damage.knock(v, s, 0.7, 0.45);
                });
            }
            Fx.sound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.8f, 1.4f);
            for (Entity e : drops) a.kill(e);
            return false;
        }, () -> drops.forEach(a::kill));
    }

    private static List<Location> live(List<Entity> drops, List<Location> spots, boolean real) {
        if (!real) return spots;
        List<Location> out = new ArrayList<>();
        for (Entity e : drops) if (e.isValid()) out.add(e.getLocation());
        return out;
    }

    // ------------------------------------------------------------------ cutlass (pirate captain, saltgrave cutlass)

    /** Three quick slashes in a cone in front of the caster (each one a small step forward). */
    static void flurry(Arena a, LivingEntity caster, LivingEntity target, double damage, double range) {
        for (int k = 0; k < 3; k++) {
            int slash = k;
            a.later(2 + k * 6, () -> {
                if (!caster.isValid() || caster.isDead()) return;
                Vector dir = target != null && target.isValid() ? Fx.flat(caster.getLocation(), target.getLocation())
                        : caster.getLocation().getDirection().setY(0).normalize();
                if (!(caster instanceof Player)) caster.setVelocity(caster.getVelocity().add(dir.clone().multiply(0.45)));
                Location eye = caster.getLocation().add(0, caster.getHeight() * 0.6, 0);
                for (int s = -3; s <= 3; s++) {
                    double ang = Math.toRadians(s * 18 + (slash == 1 ? 10 : -10));
                    Vector d = dir.clone().rotateAroundY(ang).multiply(range * 0.7);
                    Fx.p(eye.clone().add(d), Particle.SWEEP_ATTACK, 1, 0, 0);
                }
                Fx.sound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.4f, 0.8f + slash * 0.15f);
                for (LivingEntity v : Arena.victims(caster, caster.getLocation(), range + 0.5)) {
                    Vector to = Fx.flat(caster.getLocation(), v.getLocation());
                    if (to.dot(dir) < Math.cos(Math.toRadians(60))) continue;
                    strike(a, caster, v, damage);
                    Damage.knock(v, caster.getLocation(), 0.35, 0.15);
                    Fx.p(Fx.center(v), Particle.CRIT, 8, 0.3, 0.2);
                }
            });
        }
    }

    // ------------------------------------------------------------------ cannonballs (pirate captain, flintlock)

    /** A cannonball from {@code from} lands on {@code to} after {@code flight} ticks (warning ring meanwhile). */
    static void cannonball(Arena a, LivingEntity caster, Location from, Location to, int flight, double damage, double radius) {
        Fx.p(from, Particle.EXPLOSION, 1, 0.2, 0);
        Fx.p(from, Particle.LARGE_SMOKE, 16, 0.5, 0.05);
        Fx.sound(from, Sound.ENTITY_GENERIC_EXPLODE, 2.5f, 0.7f);
        ItemDisplay ball = a.displayCount() < 8 && Arena.displayRoom(from) ? a.item(from, new ItemStack(Material.COAL_BLOCK), 0.5f, false) : null;
        Location projectilePos = from.clone();
        a.every(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> projectilePos, i -> {
            double t = Math.min(1.0, (i + 1) / (double) flight);
            Location p = Fx.arc(from, to, t, 7);
            projectilePos.set(p.getX(), p.getY(), p.getZ());
            if (ball != null && ball.isValid()) ball.teleport(p);
            p.getWorld().spawnParticle(Particle.SMOKE, p, 2, 0.05, 0.05, 0.05, 0.01, null, true);
            if (i % 2 == 0) Fx.warn(to.clone().add(0, 0.15, 0), radius, Color.fromRGB(0xFF5533), flight - i, flight);
            if (i + 1 < flight) return true;
            a.kill(ball);
            burst(a, caster, to, damage, radius);
            return false;
        }), () -> a.kill(ball));
    }

    // ------------------------------------------------------------------ kraken tentacles (kraken, inkwake harpoon)

    /** Spawns a hidden squid carrying the kraken_tentacle rig at {@code at}, facing {@code dir}. */
    static Squid tentacle(Arena a, Location at, Vector dir, double health, boolean invulnerable) {
        Location l = at.clone();
        l.setYaw(Fx.yaw(dir));
        l.setPitch(0);
        Squid s = a.temp(at.getWorld().spawn(l, Squid.class, q -> {
            q.setPersistent(false);
            q.addScoreboardTag(Arena.TAG);
            q.setAI(false);
            q.setGravity(false);
            q.setSilent(true);
            q.setInvisible(true);
            q.setInvulnerable(invulnerable);
            q.setRemoveWhenFarAway(false);
            AttributeInstance max = q.getAttribute(Attribute.MAX_HEALTH);
            if (max != null) max.setBaseValue(Math.max(1, health));
            q.setHealth(Math.max(1, health));
            AttributeInstance kb = q.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kb != null) kb.setBaseValue(1);
        }));
        RigModule rm = RigModule.get();
        if (rm != null) {
            Rig r = rm.spawn("kraken_tentacle", s);
            if (r != null && r.has("rise")) r.playOnce("rise");
        }
        Fx.p(at.clone().add(0, 0.3, 0), Particle.SPLASH, 50, 1.0, 0.1);
        Fx.p(at.clone().add(0, 0.3, 0), Particle.BUBBLE, 20, 0.8, 0.1);
        Fx.sound(at, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.6f, 0.5f);
        return s;
    }

    static Rig rigOf(Entity e) {
        RigModule rm = RigModule.get();
        return rm == null ? null : rm.of(e);
    }

    /** Sinks a tentacle (death clip) and removes it a moment later. */
    static void retract(Arena a, LivingEntity part) {
        if (part == null || !part.isValid()) return;
        Rig r = rigOf(part);
        if (r != null && r.has("death")) r.playOnce("death");
        Fx.p(part.getLocation().add(0, 0.3, 0), Particle.SPLASH, 30, 0.8, 0.1);
        a.later(30, () -> a.kill(part));
    }

    /**
     * A tentacle rises next to {@code point} and slams onto it after {@code delay} ticks (rings meanwhile).
     * {@code maxTentacles}: displays budget; with no room the slam is a plain water column.
     */
    static void slam(Arena a, LivingEntity caster, Location point, int delay, double damage, double radius, int maxDisplays) {
        Location from = caster.getLocation();
        Vector dir = Fx.flat(from, point);
        Squid t = a.displayCount() + 3 <= maxDisplays
                ? tentacle(a, point.clone().subtract(dir.clone().multiply(4.2)), dir, 1, true) : null;
        a.every(0, 1, i -> {
            if (i % 2 == 0) Fx.warn(point.clone().add(0, 0.2, 0), radius, Color.fromRGB(0x8A4DFF), delay - i, delay);
            if (i == delay - 4 && t != null) {
                Rig r = rigOf(t);
                if (r != null) r.playOnce("slam", 4, null);
            }
            if (t == null && i % 3 == 0) Fx.p(point.clone().add(0, 0.5, 0), Particle.BUBBLE_POP, 6, radius * 0.4, 0.02);
            if (i < delay) return true;
            Fx.p(point.clone().add(0, 0.6, 0), Particle.SPLASH, 90, radius * 0.5, 0.2);
            Fx.p(point.clone().add(0, 0.4, 0), Particle.CLOUD, 14, radius * 0.4, 0.05);
            if (t == null) for (int k = 0; k < 6; k++) Fx.p(point.clone().add(0, k * 0.8, 0), Particle.FALLING_WATER, 10, 0.4, 0);
            Fx.sound(point, Sound.ENTITY_GENERIC_SPLASH, 2f, 0.5f);
            Fx.sound(point, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.5f, 0.5f);
            for (LivingEntity v : Arena.victims(caster, point, radius + 0.4)) {
                strike(a, caster, v, damage);
                Damage.knock(v, point, 0.6, 0.55);
                if (v.getVehicle() instanceof Boat b) wreck(a, b);
            }
            if (t != null) a.later(20, () -> retract(a, t));
            return false;
        }, null);
    }

    /** Breaks a boat: riders are thrown off; a plain boat drops as an item, a chest boat survives. */
    static void wreck(Arena a, Boat boat) {
        Location at = boat.getLocation();
        boat.eject();
        Fx.p(at, Particle.SPLASH, 50, 1.0, 0.1);
        Fx.sound(at, Sound.BLOCK_WOOD_BREAK, 1.4f, 0.7f);
        if (boat instanceof ChestBoat) {
            boat.setVelocity(new Vector(0, 0.4, 0));
            return;
        }
        Material item = boat.getBoatMaterial();
        boat.remove();
        if (item != null) at.getWorld().dropItem(at.add(0, 0.5, 0), new ItemStack(item));
    }

    /** An ink cloud: blinds and slows victims inside for {@code duration} ticks. */
    static void ink(Arena a, LivingEntity caster, Location c, double radius, int duration) {
        Fx.sound(c, Sound.ENTITY_SQUID_SQUIRT, 2f, 0.5f);
        Fx.sound(c, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.8f, 1.6f);
        a.every(0, 4, i -> {
            int t = i * 4;
            double r = Math.min(radius, 1.5 + t * 0.5);
            Fx.p(c.clone().add(0, 1, 0), Particle.SQUID_INK, 40, r * 0.55, 0.9, r * 0.55, 0.01);
            Fx.p(c.clone().add(0, 1.2, 0), Particle.LARGE_SMOKE, 12, r * 0.5, 0.8, r * 0.5, 0.005);
            Fx.dust(c.clone().add(0, 0.6, 0), Color.fromRGB(0x0A0612), 2.4f, 18, r * 0.5);
            if (t % 12 == 0) {
                for (LivingEntity v : Arena.victims(caster, c, r)) {
                    Fx.effect(v, PotionEffectType.BLINDNESS, 50, 0);
                    Fx.effect(v, PotionEffectType.SLOWNESS, 40, caster instanceof Player ? 1 : 0);
                    if (caster instanceof Player) Fx.effect(v, PotionEffectType.WEAKNESS, 60, 0);
                }
            }
            return t < duration;
        }, null);
    }

    // ------------------------------------------------------------------ feathers (sky tyrant, tyrant's plume)

    /** One razor feather flying from {@code from} along {@code dir}; hits the first victim on its way. */
    static void feather(Arena a, LivingEntity caster, Location from, Vector dir, double damage, double speed, double range) {
        Vector step = dir.clone().normalize().multiply(speed);
        Location p = from.clone();
        ItemStack look = new ItemStack(Material.FEATHER);
        a.every(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> p, i -> {
            Location next = p.clone().add(step);
            for (LivingEntity v : Arena.along(caster, p, next, 0.7)) {
                strike(a, caster, v, damage);
                Damage.knock(v, p, 0.25, 0.1);
                Fx.p(Fx.center(v), Particle.CRIT, 6, 0.25, 0.1);
                Fx.sound(v.getLocation(), Sound.ENTITY_ARROW_HIT, 1f, 1.4f);
                return false;
            }
            p.add(step);
            if (!p.getBlock().isPassable()) {
                Fx.p(p, Particle.CLOUD, 3, 0.1, 0.01);
                return false;
            }
            p.getWorld().spawnParticle(Particle.ITEM, p, 1, 0, 0, 0, 0, look, true);
            p.getWorld().spawnParticle(Particle.DUST, p, 1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(0xE8EEF6), 1.0f), true);
            return (i + 1) * speed < range;
        }), null);
    }

    /** A fan of {@code count} feathers toward {@code dir} spread over {@code spread} degrees, released a tick apart. */
    static void featherFan(Arena a, LivingEntity caster, List<Location> origins, Vector dir, int count, double spread, double damage) {
        Fx.sound(origins.get(0), Sound.ENTITY_PHANTOM_FLAP, 2f, 0.6f);
        for (int k = 0; k < count; k++) {
            double ang = count == 1 ? 0 : -spread / 2 + spread * k / (count - 1);
            Vector d = dir.clone().rotateAroundY(Math.toRadians(ang));
            Location from = origins.get(k % origins.size());
            a.later(k / 2, () -> {
                feather(a, caster, from, d, damage, 1.3, 30);
                Fx.sound(from, Sound.ENTITY_ARROW_SHOOT, 0.8f, 1.7f);
            });
        }
    }

    // ------------------------------------------------------------------ clockwork (old tock, hourhand, brassheart)

    /**
     * A clock ring at {@code c}: its hand sweeps once around in {@code sweep} ticks; whoever still stands inside when
     * it reaches the top is frozen for {@code freeze} ticks and then struck for {@code damage}.
     */
    static void frozenSeconds(Arena a, LivingEntity caster, Location c, double radius, int sweep, int freeze, double damage) {
        Color ring = Color.fromRGB(0x7FD8FF), hand = Color.fromRGB(0xFFD86A);
        a.every(0, 1, i -> {
            if (i % 2 == 0) {
                Fx.ring(c.clone().add(0, 0.15, 0), radius, i >= sweep - 6 ? Fx.WHITE : ring, 1.5f);
                for (int h = 0; h < 12; h++) {
                    double ang = Math.PI * 2 * h / 12;
                    Fx.dust(c.clone().add(Math.sin(ang) * (radius - 0.4), 0.2, -Math.cos(ang) * (radius - 0.4)), hand, 1.2f, 1, 0);
                }
                double ang = Math.PI * 2 * Math.min(1.0, (double) i / sweep);
                Fx.line(c.clone().add(0, 0.25, 0), c.clone().add(Math.sin(ang) * radius, 0.25, -Math.cos(ang) * radius), hand, 1.3f, 0.35);
            }
            if (i % 5 == 0 && i < sweep) Fx.sound(c, Sound.BLOCK_NOTE_BLOCK_HAT, 1.2f, 0.9f + i / (float) sweep);
            if (i < sweep) return true;
            Fx.sound(c, Sound.BLOCK_BELL_USE, 2f, 1.4f);
            Fx.p(c.clone().add(0, 1, 0), Particle.END_ROD, 30, radius * 0.5, 0.02);
            List<LivingEntity> caught = Arena.victims(caster, c, radius);
            for (LivingEntity v : caught) freeze(a, v, freeze);
            a.later(Math.min(freeze - 4, 14), () -> {
                for (LivingEntity v : caught) {
                    if (!v.isValid() || v.isDead()) continue;
                    Location at = v.getLocation();
                    for (int y = 0; y < 8; y++) Fx.p(at.clone().add(0, y, 0), Particle.END_ROD, 2, 0.1, 0);
                    Fx.sound(at, Sound.BLOCK_ANVIL_LAND, 1.2f, 1.6f);
                    strike(a, caster, v, damage);
                }
            });
            return false;
        }, null);
    }

    /** Freezes a living entity in place for {@code ticks} (cannot walk or jump; the modifier is transient). */
    static void freeze(Arena a, LivingEntity v, int ticks) {
        mod(v, Attribute.MOVEMENT_SPEED, true);
        mod(v, Attribute.JUMP_STRENGTH, true);
        if (v instanceof Player p) p.sendActionBar(net.kyori.adventure.text.Component.text("Frozen in time!",
                net.kyori.adventure.text.format.TextColor.color(0x7FD8FF)));
        a.every(0, 2, i -> {
            if (!v.isValid()) return false;
            Fx.dust(v.getLocation().add(0, v.getHeight() * 0.6, 0), Color.fromRGB(0x9FE4FF), 1.4f, 6, 0.4);
            Fx.p(v.getLocation().add(0, 1, 0), Particle.SNOWFLAKE, 2, 0.3, 0);
            v.setVelocity(new Vector(0, Math.min(0, v.getVelocity().getY()), 0));
            return i * 2 < ticks;
        }, () -> unfreeze(v));
    }

    static void unfreeze(LivingEntity v) {
        mod(v, Attribute.MOVEMENT_SPEED, false);
        mod(v, Attribute.JUMP_STRENGTH, false);
    }

    private static void mod(LivingEntity v, Attribute attr, boolean on) {
        AttributeInstance ai = v.getAttribute(attr);
        if (ai == null) return;
        ai.removeModifier(FROZEN);
        if (on) ai.addTransientModifier(new AttributeModifier(FROZEN, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    /** Gear saws: thrown from {@code origins} to the ground, then they roll along their lanes. */
    static void gearSaws(Arena a, LivingEntity caster, List<Location> origins, Vector dir, int count, double spread,
                         double damage, double range, int maxDisplays) {
        ItemStack gear = ItemModule.get() != null ? ItemModule.get().create("chronogear", 1) : null;
        if (gear == null) gear = new ItemStack(Material.CLOCK);
        Fx.sound(origins.get(0), Sound.BLOCK_GRINDSTONE_USE, 2f, 0.6f);
        for (int k = 0; k < count; k++) {
            double ang = count == 1 ? 0 : -spread / 2 + spread * k / (count - 1);
            Vector d = dir.clone().setY(0).normalize().rotateAroundY(Math.toRadians(ang));
            Location from = origins.get(k % origins.size()).clone();
            Location land = Fx.ground(caster.getLocation().add(d.clone().multiply(3 + k % 2)).add(0, 2, 0));
            Location end = land.clone().add(d.clone().multiply(range));
            ItemDisplay saw = a.displayCount() < maxDisplays ? a.item(from, gear, 1.7f, true) : null;
        Location projectilePos = from.clone();
            Set<UUID> hit = new HashSet<>();
            float yaw = Fx.yaw(d);
            a.every(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> projectilePos, i -> {
                Location p;
                if (i < 10) {
                    p = Fx.arc(from, land, (i + 1) / 10.0, 2.5);
                    if (i % 2 == 0) Fx.lane(land, end, 0.9, Color.fromRGB(0xE0A040), false);
                } else {
                    double s = (i - 10) * 0.9;
                    if (s > range) return false;
                    p = Fx.ground(land.clone().add(d.clone().multiply(s)).add(0, 1.5, 0));
                    if (i % 4 == 0) Fx.sound(p, Sound.BLOCK_GRINDSTONE_USE, 0.8f, 1.6f);
                    Fx.p(p.clone().add(0, 0.2, 0), Particle.CRIT, 3, 0.2, 0.15);
                    Arena.once(hit, Arena.victims(caster, p.clone().add(0, 0.8, 0), 1.3), v -> {
                        strike(a, caster, v, damage);
                        Damage.knock(v, p, 0.6, 0.3);
                        Fx.p(Fx.center(v), Particle.ENCHANTED_HIT, 10, 0.3, 0.2);
                    });
                }
                projectilePos.set(p.getX(), p.getY(), p.getZ());
                if (saw != null && saw.isValid()) {
                    Location at = p.clone().add(0, 0.85, 0);
                    at.setYaw(yaw + 90);
                    saw.teleport(at);
                    saw.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(i * 0.7f, 0, 0, 1),
                            new Vector3f(1.7f, 1.7f, 1.7f), new AxisAngle4f()));
                }
                return true;
            }), () -> a.kill(saw));
        }
    }

    /** Steam vents: warning rings, then scalding columns that throw victims up. {@code delay} 0 = at once. */
    static void steamVent(Arena a, LivingEntity caster, Location c, int delay, double damage, double radius) {
        a.every(0, 1, i -> {
            if (i < delay) {
                if (i % 2 == 0) Fx.warn(c.clone().add(0, 0.15, 0), radius, Color.fromRGB(0xD0D8E0), delay - i, delay);
                if (i % 3 == 0) Fx.p(c.clone().add(0, 0.3, 0), Particle.CLOUD, 2, 0.3, 0.02);
                return true;
            }
            int t = i - delay;
            if (t == 0) {
                for (int y = 0; y < 6; y++) Fx.p(c.clone().add(0, y * 0.9, 0), Particle.CLOUD, 12, radius * 0.3, 0.06);
                Fx.p(c.clone().add(0, 1, 0), Particle.WHITE_SMOKE, 30, radius * 0.4, 0.08);
                Fx.sound(c, Sound.BLOCK_FIRE_EXTINGUISH, 2f, 0.5f);
                Fx.sound(c, Sound.ENTITY_BLAZE_SHOOT, 1.4f, 0.5f);
                for (LivingEntity v : Arena.victims(caster, c, radius + 0.3)) {
                    strike(a, caster, v, damage);
                    v.setVelocity(v.getVelocity().add(new Vector(0, 0.95, 0)));
                }
                return true;
            }
            if (t % 4 == 0) Fx.p(c.clone().add(0, 1.2, 0), Particle.CLOUD, 6, radius * 0.25, 0.04);
            if (t % 10 == 0) for (LivingEntity v : Arena.victims(caster, c, radius * 0.8)) strike(a, caster, v, damage * 0.12);
            return t < 20;
        }, null);
    }

    static BlockData data(Material m) {
        return m.createBlockData();
    }
}
