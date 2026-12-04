package dk.ondskabensherre.eventyr.boss2;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.mob.Glow;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Travel;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Captain Saltgrave: a ghost duelist. His big thrust can be parried (sneak while facing him as it lands: no damage,
 * he staggers and takes 50 % more damage for 3 s). His crew comes back as ghosts. In the last phase his ghost ship
 * rises over the fort (14 block displays over a temporary barrier deck) and the fight moves onto its deck; fall off
 * and the slow-falling ghost rope hauls you back aboard.
 */
final class PirateFight extends Fight {

    private static final Color GHOST = Color.fromRGB(0x7FE8FF);
    private static final Set<String> ATTACKS = Set.of("b2_cutlass_flurry", "b2_flintlock", "b2_grand_thrust", "b2_cannonade", "b2_broadside");

    private long parriedUntil = -1, hintCast = -100;
    private int hints;
    private final Set<UUID> ghosted = new HashSet<>();
    private Location deck;
    private final Map<UUID, Long> overboard = new HashMap<>();
    /** Players who were on the ghost deck (only they are hauled back aboard). */
    private final Set<UUID> crew = new HashSet<>();

    PirateFight(Boss2Module mod, LivingEntity boss, double[] thresholds) {
        super(mod, "pirate_captain", boss, thresholds, TextColor.color(0x7FE8FF));
    }

    @Override
    String line(String key) {
        return switch (key) {
            case "intro" -> "Who pays the black doubloon? Draw your steel, then. Saltgrave never refuses a duel!";
            case "phase_2" -> "All hands! Man the guns, ye drowned dogs!";
            case "phase_3" -> "Enough of this sandy hole. Come aboard my ship, if ye dare!";
            case "death" -> "Well fought... the sea... keeps... its promises...";
            default -> null;
        };
    }

    // ------------------------------------------------------------------ ticking

    @Override
    void onTick() {
        if (age % 5 == 0) Fx.p(boss.getLocation().add(0, 0.2, 0), Particle.SOUL, 1, 0.3, 0.01);
        Rig r = rig();
        if (r != null && "windup_b2_grand_thrust".equals(r.current()) && age - hintCast > 40) {
            hintCast = age;
            Fx.p(boss.getLocation().add(0, boss.getHeight() * 0.7, 0), Particle.END_ROD, 6, 0.3, 0.02);
            if (hints < 3) {
                hints++;
                Component c = Component.text("He winds up a great thrust: SNEAK while facing him to parry!", TextColor.color(0xFFE08A));
                for (Player p : fighters(40)) p.sendActionBar(c);
            }
        }
        if (age < parriedUntil && age % 3 == 0) {
            Fx.p(boss.getLocation().add(0, boss.getHeight() + 0.2, 0), Particle.CRIT, 4, 0.3, 0.05);
        }
        if (age % 10 == 0) ghostCrew();
        if (deck != null) tickDeck();
    }

    /** Minions of this fight come back as ghosts: a cyan outline, soul fire and less health than their living selves. */
    private void ghostCrew() {
        for (Entity e : boss.getWorld().getNearbyEntities(boss.getLocation(), 40, 20, 40)) {
            if (!(e instanceof LivingEntity le) || !e.getPersistentDataContainer().has(BossModule.MINION)) continue;
            if (!ghosted.add(e.getUniqueId())) {
                if (age % 20 == 0) Fx.p(le.getLocation().add(0, 0.3, 0), Particle.SOUL_FIRE_FLAME, 2, 0.2, 0.01);
                continue;
            }
            Glow.apply(le, "#7FE8FF");
            AttributeInstance max = le.getAttribute(Attribute.MAX_HEALTH);
            if (max != null && max.getValue() > 40) {
                MobModule.base(le, Attribute.MAX_HEALTH, 40);
                le.setHealth(Math.min(le.getHealth(), 40));
            }
            AttributeInstance dmg = le.getAttribute(Attribute.ATTACK_DAMAGE);
            if (dmg != null) dmg.setBaseValue(Math.min(dmg.getBaseValue(), 9));
            Fx.p(le.getLocation().add(0, 1, 0), Particle.SOUL, 16, 0.4, 0.04);
        }
    }

    @Override
    void onBossDamaged(EntityDamageEvent e) {
        if (age < parriedUntil) e.setDamage(e.getDamage() * 1.5);
    }

    @Override
    void onPhase(int p) {
        if (p == 2) raiseShip();
    }

    // ------------------------------------------------------------------ attacks

    @Override
    boolean cast(String abilityId, AbilityContext ctx) {
        LivingEntity t = ctx.target() != null ? ctx.target() : target();
        switch (abilityId) {
            case "b2_cutlass_flurry" -> Moves.flurry(this, boss, t, ctx.num("damage", 8), ctx.num("range", 4.5));
            case "b2_flintlock" -> {
                if (t == null) return false;
                int shots = (int) ctx.num("shots", 1);
                for (int s = 0; s < shots; s++) later(s * 14, () -> pistol(target(), ctx.num("damage", 14), ctx.num("range", 28)));
            }
            case "b2_grand_thrust" -> {
                if (t == null) return false;
                thrust(t, ctx.num("damage", 18), ctx.num("range", 7));
            }
            case "b2_cannonade" -> cannonade((int) ctx.num("count", 6), ctx.num("damage", 12), ctx.num("radius", 3));
            case "b2_broadside" -> broadside((int) ctx.num("lanes", 3), ctx.num("damage", 14), t);
            default -> {
                return false;
            }
        }
        return true;
    }

    private Location muzzle(Vector dir) {
        Rig r = rig();
        Location base = r != null ? r.bone("fore_l") : boss.getLocation().add(0, boss.getHeight() * 0.65, 0);
        return base.add(dir.clone().multiply(0.8));
    }

    private void pistol(LivingEntity t, double damage, double range) {
        if (t == null || !t.isValid()) return;
        Location aim = t.getLocation().add(0, t.getHeight() * 0.6, 0);
        Vector dir = aim.toVector().subtract(boss.getEyeLocation().toVector()).normalize();
        Fx.sound(boss.getLocation(), Sound.BLOCK_LEVER_CLICK, 1.6f, 0.7f);
        every(0, 1, i -> {
            Location m = muzzle(dir);
            if (i < 7) {
                if (i % 2 == 0) Fx.line(m, m.clone().add(dir.clone().multiply(range)), Color.fromRGB(0xFF3030), 0.7f, 1.2);
                return true;
            }
            Fx.p(m, Particle.LARGE_SMOKE, 8, 0.15, 0.02);
            Fx.p(m, Particle.FLAME, 4, 0.05, 0.02);
            Fx.sound(m, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 2f, 0.5f);
            Fx.sound(m, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.9f);
            Location p = m.clone();
            for (double s = 0; s < range; s += 1.5) {
                Location next = p.clone().add(dir.clone().multiply(1.5));
                if (!next.getBlock().isPassable()) break;
                List<LivingEntity> hits = Arena.along(boss, p, next, 0.6);
                if (!hits.isEmpty()) {
                    LivingEntity v = hits.get(0);
                    hit(v, damage);
                    Damage.knock(v, boss.getLocation(), 0.5, 0.2);
                    Fx.p(Fx.center(v), Particle.CRIT, 12, 0.3, 0.2);
                    break;
                }
                p = next;
                p.getWorld().spawnParticle(Particle.CRIT, p, 1, 0, 0, 0, 0, null, true);
            }
            return false;
        }, null);
    }

    private void thrust(LivingEntity t, double damage, double range) {
        Vector dir = Fx.flat(boss.getLocation(), t.getLocation());
        Location gleam = boss.getLocation().add(0, boss.getHeight() * 0.65, 0).add(dir.clone().multiply(1));
        Fx.p(gleam, Particle.END_ROD, 14, 0.15, 0.06);
        Fx.sound(gleam, Sound.BLOCK_ANVIL_PLACE, 1.2f, 2f);
        int window = 8;
        every(0, 1, i -> {
            if (i < window) {
                if (i % 2 == 0) {
                    Location a = boss.getLocation().add(0, 0.2, 0);
                    Fx.lane(a, a.clone().add(dir.clone().multiply(range)), 1.0, Color.fromRGB(0xFFE08A), i >= window - 4);
                }
                return true;
            }
            Location from = boss.getLocation();
            boss.setVelocity(dir.clone().multiply(1.1).setY(0.05));
            Location end = from.clone().add(dir.clone().multiply(range));
            Fx.line(from.clone().add(0, 1.2, 0), end.clone().add(0, 1.2, 0), Particle.SWEEP_ATTACK, 1.5);
            Fx.sound(from, Sound.ENTITY_PLAYER_ATTACK_STRONG, 1.6f, 0.7f);
            for (LivingEntity v : Arena.along(boss, from.clone().add(0, 1, 0), end.clone().add(0, 1, 0), 1.2)) {
                if (v instanceof Player p && parries(p)) {
                    parried(p);
                    continue;
                }
                hit(v, damage);
                Damage.knock(v, from, 1.2, 0.35);
                Fx.p(Fx.center(v), Particle.CRIT, 16, 0.3, 0.3);
            }
            return false;
        }, null);
    }

    private boolean parries(Player p) {
        if (!p.isSneaking()) return false;
        Vector look = p.getLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1e-4) return false;
        return look.normalize().dot(Fx.flat(p.getLocation(), boss.getLocation())) > 0.5;
    }

    private void parried(Player p) {
        Location at = p.getLocation().add(0, 1.2, 0);
        Fx.p(at, Particle.CRIT, 30, 0.4, 0.4);
        Fx.p(at, Particle.END_ROD, 12, 0.3, 0.1);
        Fx.sound(at, Sound.ITEM_SHIELD_BLOCK, 2f, 0.8f);
        Fx.sound(at, Sound.BLOCK_ANVIL_LAND, 1.4f, 1.8f);
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text("PARRIED!", TextColor.color(0xFFE08A)),
                Component.text("He staggers: hit him now!", TextColor.color(0xCCCCCC))));
        if (age < parriedUntil) return;
        parriedUntil = age + 60;
        Rig r = rig();
        if (r != null) {
            r.stop();
            if (r.has("parried")) r.playOnce("parried");
        }
        Fx.effect(boss, PotionEffectType.SLOWNESS, 50, 4);
        AbilityModule am = AbilityModule.get();
        if (am != null) for (String id : ATTACKS) if (am.cooldownLeft(boss, "_:" + id) < 50) am.setCooldown(boss, "_:" + id, 50);
        later(15, () -> say("Hah! Well parried, landlubber!"));
    }

    private void cannonade(int count, double damage, double radius) {
        List<Player> fs = fighters(40);
        if (fs.isEmpty()) return;
        Location[] guns = new Location[3];
        double base = Fx.rnd().nextDouble() * Math.PI * 2;
        for (int g = 0; g < 3; g++) {
            double a = base + g * 2.1;
            guns[g] = home.clone().add(Math.cos(a) * 20, 8, Math.sin(a) * 20);
        }
        for (int k = 0; k < count; k++) {
            Player p = fs.get(k % fs.size());
            double spread = k < fs.size() ? 1.0 : 5;
            Location to = Fx.ground(p.getLocation().add((Fx.rnd().nextDouble() - 0.5) * 2 * spread, 2,
                    (Fx.rnd().nextDouble() - 0.5) * 2 * spread));
            Location from = guns[k % 3];
            later(k * 4, () -> Moves.cannonball(this, boss, from, to, 30, damage, radius));
        }
    }

    private void broadside(int lanes, double damage, LivingEntity t) {
        Location c = deck != null ? deck : boss.getLocation();
        Vector along = deck != null ? new Vector(1, 0, 0) : Fx.flat(boss.getLocation(), t != null ? t.getLocation() : c);
        Vector across = new Vector(-along.getZ(), 0, along.getX());
        double halfLen = deck != null ? 6 : 9;
        double[] offs = new double[lanes];
        for (int k = 0; k < lanes; k++) offs[k] = -halfLen + 1 + Fx.rnd().nextDouble() * (2 * halfLen - 2);
        if (t != null) offs[0] = t.getLocation().toVector().subtract(c.toVector()).dot(along);
        int warn = 22;
        Set<UUID> hit = new HashSet<>();
        every(0, 1, i -> {
            for (int k = 0; k < lanes; k++) {
                Location mid = c.clone().add(along.clone().multiply(offs[k]));
                Location a = mid.clone().add(across.clone().multiply(-7)), b = mid.clone().add(across.clone().multiply(7));
                if (i < warn) {
                    if (i % 2 == 0) Fx.lane(a.clone().add(0, 0.2, 0), b.clone().add(0, 0.2, 0), 1.3, Color.fromRGB(0xFF5533), i >= warn - 6);
                    continue;
                }
                Fx.p(a.clone().add(0, 1, 0), Particle.EXPLOSION, 1, 0.2, 0);
                Fx.line(a.clone().add(0, 1, 0), b.clone().add(0, 1, 0), Particle.LARGE_SMOKE, 0.8);
                Fx.line(a.clone().add(0, 1, 0), b.clone().add(0, 1, 0), Particle.FLAME, 1.4);
                Arena.once(hit, Arena.along(boss, a.clone().add(0, 1, 0), b.clone().add(0, 1, 0), 1.3), v -> {
                    hit(v, damage);
                    v.setVelocity(across.clone().multiply(Fx.rnd().nextBoolean() ? 0.7 : -0.7).setY(0.45));
                });
            }
            if (i == warn) {
                Fx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.6f);
                Fx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.8f);
            }
            return i < warn;
        }, null);
    }

    // ------------------------------------------------------------------ the ghost ship

    /** Finds 15x9x6 blocks of open air 7-18 blocks over the arena, builds the deck and brings everyone aboard. */
    private void raiseShip() {
        Location spot = null;
        search:
        for (int up = 7; up <= 18; up += 2) {
            for (int[] off : new int[][]{{0, 0}, {6, 0}, {-6, 0}, {0, 6}, {0, -6}}) {
                Location c = home.clone().add(off[0], up, off[1]);
                if (clear(c)) {
                    spot = c;
                    break search;
                }
            }
        }
        if (spot == null) {
            later(40, () -> say("Bah, no room for my ship here. Then we finish it on the sand!"));
            return;
        }
        Location d = new Location(spot.getWorld(), spot.getBlockX() + 0.5, spot.getBlockY(), spot.getBlockZ() + 0.5);
        buildShip(d);
        later(32, () -> {
            BlockData barrier = Material.BARRIER.createBlockData();
            for (int x = -6; x <= 6; x++) for (int z = -2; z <= 2; z++) tempBlock(d.getBlock().getRelative(x, -1, z), barrier);
            deck = d;
            int k = 0;
            for (Player p : fighters(48)) {
                Location to = d.clone().add(-3 + (k++ % 4) * 2, 0.1, (k % 2 == 0) ? 1.5 : -1.5);
                to.setYaw(-90);
                board(p);
                p.teleport(to);
                Fx.effect(p, PotionEffectType.SLOW_FALLING, 40, 0);
                Fx.p(to.clone().add(0, 1, 0), Particle.SOUL, 20, 0.4, 0.04);
            }
            Location b = d.clone().add(4, 0.1, 0);
            b.setYaw(90);
            boss.teleport(b);
            Fx.sound(d, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 2f, 0.6f);
        });
    }

    private static boolean clear(Location c) {
        for (int x = -7; x <= 7; x++) for (int z = -4; z <= 4; z++) for (int y = -1; y <= 4; y++) {
            Block b = c.getBlock().getRelative(x, y, z);
            if (!b.getType().isAir()) return false;
        }
        return true;
    }

    private void buildShip(Location d) {
        record Part(Material m, float x, float y, float z, float sx, float sy, float sz, float yaw, boolean glow) {}
        List<Part> parts = List.of(
                new Part(Material.DARK_OAK_PLANKS, -6.5f, -2.3f, -2.5f, 13f, 1.3f, 5f, 0, true),
                new Part(Material.DARK_OAK_PLANKS, -5.5f, -3.2f, -2f, 11f, 0.9f, 4f, 0, false),
                new Part(Material.SPRUCE_PLANKS, -6.5f, -1.0f, -2.5f, 13f, 1.0f, 5f, 0, false),
                new Part(Material.DARK_OAK_PLANKS, 6.0f, -2.3f, -1.8f, 2.6f, 2.0f, 2.6f, 45, true),
                new Part(Material.DARK_OAK_PLANKS, -9.0f, -2.3f, -2.5f, 2.5f, 4.3f, 5f, 0, true),
                new Part(Material.STRIPPED_DARK_OAK_LOG, 1.75f, 0f, -0.25f, 0.5f, 9.5f, 0.5f, 0, false),
                new Part(Material.STRIPPED_DARK_OAK_LOG, -3.25f, 0f, -0.25f, 0.5f, 8f, 0.5f, 0, false),
                new Part(Material.LIGHT_BLUE_STAINED_GLASS, 2.3f, 3.2f, -2.4f, 0.12f, 5.2f, 4.8f, 0, true),
                new Part(Material.LIGHT_BLUE_STAINED_GLASS, -2.7f, 2.8f, -2.2f, 0.12f, 4.4f, 4.4f, 0, true),
                new Part(Material.DARK_OAK_SLAB, -6.5f, 0f, 2.3f, 13f, 0.5f, 0.2f, 0, false),
                new Part(Material.DARK_OAK_SLAB, -6.5f, 0f, -2.5f, 13f, 0.5f, 0.2f, 0, false),
                new Part(Material.SOUL_LANTERN, 5.2f, 0f, 1.8f, 0.6f, 0.6f, 0.6f, 0, false),
                new Part(Material.SOUL_LANTERN, -5.8f, 0f, -2.4f, 0.6f, 0.6f, 0.6f, 0, false),
                new Part(Material.BLACK_WOOL, 2.0f, 8.6f, 0f, 0.06f, 1.0f, 1.8f, 0, false));
        for (Part pt : parts) {
            Location at = d.clone().add(pt.x(), pt.y() - 12, pt.z());
            BlockDisplay b = temp(d.getWorld().spawn(at, BlockDisplay.class, e -> {
                e.setPersistent(false);
                e.addScoreboardTag(TAG);
                e.setBlock(pt.m().createBlockData());
                e.setViewRange(3f);
                e.setTeleportDuration(30);
                e.setBrightness(new org.bukkit.entity.Display.Brightness(12, 12));
                AxisAngle4f rot = pt.yaw() == 0 ? new AxisAngle4f() : new AxisAngle4f((float) Math.toRadians(pt.yaw()), 0, 1, 0);
                e.setTransformation(new Transformation(new Vector3f(), rot, new Vector3f(pt.sx(), pt.sy(), pt.sz()), new AxisAngle4f()));
                if (pt.glow()) {
                    e.setGlowing(true);
                    e.setGlowColorOverride(GHOST);
                }
            }));
            later(2, () -> {
                if (b.isValid()) b.teleport(d.clone().add(pt.x(), pt.y(), pt.z()));
            });
        }
        Fx.sound(d, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 3f, 0.5f);
        Fx.sound(d, Sound.BLOCK_BELL_RESONATE, 3f, 0.5f);
        every(0, 3, i -> {
            Fx.p(d.clone().add(0, -3 - (10 - i * 0.9), 0), Particle.SOUL, 20, 5, 1, 2, 0.02);
            return i < 11;
        }, null);
    }

    private void tickDeck() {
        if (age % 4 == 0) Fx.p(deck.clone().add(Fx.rnd().nextDouble() * 12 - 6, 0.2, Fx.rnd().nextDouble() * 4 - 2), Particle.SOUL, 1, 0.1, 0.01);
        Location bl = boss.getLocation();
        if (Math.abs(bl.getX() - deck.getX()) > 8 || Math.abs(bl.getZ() - deck.getZ()) > 4 || bl.getY() < deck.getY() - 2) {
            Location back = deck.clone().add(3, 0.1, 0);
            back.setYaw(90);
            boss.teleport(back);
            Fx.p(back.clone().add(0, 1, 0), Particle.SOUL, 16, 0.4, 0.04);
        }
        for (Player p : fighters(64)) {
            UUID id = p.getUniqueId();
            Location pl = p.getLocation();
            // the rope only hauls back those who were aboard, and lets go of anyone who got well away from the ship
            if (!crew.contains(id) || Math.abs(pl.getX() - deck.getX()) > 20 || Math.abs(pl.getZ() - deck.getZ()) > 20) {
                overboard.remove(id);
                continue;
            }
            if (pl.getY() >= deck.getY() - 3) {
                overboard.remove(id);
                continue;
            }
            Long since = overboard.get(id);
            if (since == null) {
                overboard.put(id, age);
                Fx.effect(p, PotionEffectType.SLOW_FALLING, 80, 0);
                p.sendActionBar(Component.text("A ghostly rope catches you...", TextColor.color(0x7FE8FF)));
            } else if (age - since >= 40) {
                overboard.remove(id);
                Location to = deck.clone().add(-4 + Fx.rnd().nextDouble() * 4, 0.1, Fx.rnd().nextDouble() * 3 - 1.5);
                to.setYaw(-90);
                p.teleport(to);
                Fx.sound(to, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.5f, 0.6f);
                Fx.p(to.clone().add(0, 1, 0), Particle.SOUL, 16, 0.4, 0.04);
                if (p.getHealth() > 6) Damage.deal(boss, p, 3);
            }
        }
    }

    /** Marks a player as aboard (also in their data: logging out on the deck must not mean a fall on rejoin). */
    private void board(Player p) {
        crew.add(p.getUniqueId());
        p.getPersistentDataContainer().set(Boss2Module.DECK, PersistentDataType.BYTE, (byte) 1);
    }

    @Override
    void onEnd() {
        overboard.clear();
        for (UUID id : crew) {
            Player p = org.bukkit.Bukkit.getPlayer(id);
            if (p == null) continue;   // offline: Boss2Module.onJoin guards their fall
            p.getPersistentDataContainer().remove(Boss2Module.DECK);
            if (deck == null || p.getWorld() != deck.getWorld() || p.getLocation().distanceSquared(deck) > 24 * 24) continue;
            // a few ticks later: the client still reports "on ground" just after the barrier deck vanishes
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.boss2.PirateFight").runTaskLater(dk.ondskabensherre.eventyr.Eventyr.get(), () -> {
                if (p.isOnline() && !p.isOnGround() && !p.isDead()) Travel.guardFall(p);
            }, 4L);
        }
        crew.clear();
        if (deck == null) return;
        // the deck vanishes with the fight: nobody falls to their death after winning
        for (Player p : deck.getWorld().getNearbyPlayers(deck, 24)) Fx.effect(p, PotionEffectType.SLOW_FALLING, 240, 0);
        Fx.p(deck.clone().add(0, 0.5, 0), Particle.SOUL, 60, 5, 1, 2, 0.03);
    }
}
