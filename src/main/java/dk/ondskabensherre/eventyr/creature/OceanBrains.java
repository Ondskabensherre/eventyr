package dk.ondskabensherre.eventyr.creature;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Boat;
import org.bukkit.entity.ChestBoat;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Brains of the six ocean creatures. */
final class OceanBrains {
    private OceanBrains() {}

    private static final Color INK = Color.fromRGB(0x141824);
    private static final Color BLOOD = Color.fromRGB(0xA0141C);
    private static final Color LURE = Color.fromRGB(0x9FF4FF);

    // ================================================================================================ Giant Squid
    /**
     * Hunts players in boats from below: a 1.5 s telegraph (bubbles rise, the boat rocks), then it rips the rider out,
     * holds and squeezes them while it drags the boat down (a plain boat breaks and floats back up as an item, a chest
     * boat is only dragged and let go). Then it fights: ink clouds, tentacle slams, re-grabs of swimmers nearby and the
     * library whirlpool (vortex). Below half health it moves faster, below a quarter it grabs twice as often.
     */
    static final class Squid extends Brain {
        private Player prey;
        private long nextMove = 60, nextGrab = 0, engagedAt = -1;
        private boolean busy;

        Squid(CreatureModule m, Mob mob) {
            super(m, mob, "giant_squid");
        }

        @Override
        String bar() {
            return engagedAt >= 0 && age - engagedAt < 20 * 45 ? "Giant Squid" : null;
        }

        @Override
        void tick() {
            if (age % 10 == 0) choose();
            if (prey == null || busy) return;
            double hf = CFx.healthFraction(mob);
            double speed = hf < 0.5 ? 1.7 : 1.35;
            if (Brain.inBoat(prey)) {
                Boat boat = (Boat) prey.getVehicle();
                Location under = boat.getLocation().add(0, -3.5, 0);
                if (age % 5 == 0) moveTo(under, speed);
                if (age >= nextGrab && flatDist(mob.getLocation(), boat.getLocation()) < 5 && mob.getLocation().getY() < boat.getLocation().getY()) {
                    boatGrab(prey, boat);
                }
                return;
            }
            target(prey);
            if (age >= nextMove) attack(hf);
        }

        private void choose() {
            if (prey != null && (!huntable(prey) || dist(prey) > 56 || !Brain.wet(prey))) prey = null;
            if (prey == null) {
                prey = nearest(40, Brain::inBoat);
                if (prey == null) prey = nearest(28, Brain::wet);
                if (prey != null) {
                    look(prey);
                    if (engagedAt < 0) {
                        engagedAt = age;
                        CFx.sound(mob.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 2.5f, 0.5f);
                    }
                }
            }
            if (prey != null) engagedAt = Math.max(engagedAt, age - 20 * 30);
        }

        private void boatGrab(Player p, Boat boat) {
            busy = true;
            nextGrab = age + (CFx.healthFraction(mob) < 0.25 ? 200 : 360);
            p.sendActionBar(Component.text("Something huge is under your boat!", TextColor.color(0xFF5A4A)));
            CFx.sound(boat.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.2f, 0.6f);
            clip("grab", 30, null);
            CFx.loop(0, 1, i -> {
                if (!valid() || !boat.isValid()) return false;
                if (i % 2 == 0) {
                    Location a = mob.getLocation().add(0, 1, 0), b = boat.getLocation();
                    for (double y = a.getY(); y < b.getY(); y += 0.8) b.getWorld().spawnParticle(Particle.BUBBLE_COLUMN_UP, b.getX(), y, b.getZ(), 2, 0.6, 0.1, 0.6, 0.05);
                }
                if (i % 6 == 0) boat.setVelocity(new Vector(CFx.rnd().nextDouble(-0.08, 0.08), 0.12, CFx.rnd().nextDouble(-0.08, 0.08)));
                if (i % 10 == 0) CFx.sound(boat.getLocation(), Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_AMBIENT, 1.2f, 0.6f);
                if (i < 30) return true;
                rip(p, boat);
                return false;
            }, () -> busy = false);
        }

        private void rip(Player p, Boat boat) {
            Location at = boat.getLocation();
            CFx.p(at, Particle.SPLASH, 60, 1.2, 0.3);
            CFx.p(at, Particle.SQUID_INK, 30, 1.0, 0.05);
            CFx.sound(at, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.4f, 0.6f);
            CFx.sound(at, Sound.BLOCK_WOOD_BREAK, 1.2f, 0.7f);
            boolean riding = boat.getPassengers().contains(p);
            boat.eject();
            if (riding && huntable(p)) {
                module.grab(p, mob, () -> bone("beak").add(0, -0.4, 0), 70, 3, 20, 30, null);
                CFx.effect(p, PotionEffectType.SLOWNESS, 70, 1);
            }
            boolean chest = boat instanceof ChestBoat;
            Material item = boat.getBoatMaterial();
            // drag the boat down with the squid for 2.5 s
            CFx.loop(0, 1, i -> {
                if (!boat.isValid()) return false;
                Location to = mob.isValid() ? mob.getLocation().add(0, 2.2, 0) : boat.getLocation().add(0, -0.15, 0);
                to.setYaw(boat.getLocation().getYaw() + 6);
                boat.teleport(to);
                boat.setVelocity(new Vector(0, -0.1, 0));
                if (i % 4 == 0) CFx.p(boat.getLocation(), Particle.BUBBLE, 8, 0.6, 0.05);
                return i < 50;
            }, () -> {
                if (!boat.isValid()) return;
                if (chest || item == null) {
                    boat.setVelocity(new Vector(0, 0.4, 0));
                    return;
                }
                Location l = boat.getLocation();
                CFx.blockDust(l, Material.OAK_PLANKS.createBlockData(), 30, 0.8);
                CFx.sound(l, Sound.BLOCK_WOOD_BREAK, 1.2f, 0.6f);
                boat.remove();
                l.getWorld().dropItem(l, new ItemStack(item)).setVelocity(new Vector(0, 0.6, 0));
            });
            // dive with the prey
            CFx.loop(0, 2, i -> {
                if (!valid()) return false;
                mob.setVelocity(mob.getVelocity().add(new Vector(0, -0.06, 0)));
                return i < 18;
            }, null);
            nextMove = age + 60;
        }

        private void attack(double hf) {
            nextMove = age + (hf < 0.5 ? 70 : 110) + CFx.rnd().nextInt(40);
            double d = dist(prey);
            int roll = CFx.rnd().nextInt(3);
            if (d < 6 && age >= nextGrab && !module.held(prey) && (roll == 0 || hf < 0.25)) {
                nextGrab = age + (hf < 0.25 ? 160 : 300);
                Player p = prey;
                face(CFx.center(p));
                clip("grab", 16, () -> {
                    if (huntable(p) && dist(p) < 7) module.grab(p, mob, () -> bone("beak").add(0, -0.4, 0), 50, 3, 20, 26, null);
                });
            } else if (roll == 1 || d >= 6) {
                ink();
            } else {
                slam();
            }
        }

        private void ink() {
            clip("ink", 10, () -> {
                Location at = CFx.center(mob);
                CFx.p(at, Particle.SQUID_INK, 120, 3.0, 0.08);
                CFx.p(at, Particle.GLOW_SQUID_INK, 20, 2.0, 0.05);
                CFx.sound(at, Sound.ENTITY_SQUID_SQUIRT, 2f, 0.5f);
                for (Player p : players(9)) {
                    CFx.effect(p, PotionEffectType.BLINDNESS, 70, 0);
                    CFx.effect(p, PotionEffectType.SLOWNESS, 60, 0);
                }
                mob.setVelocity(mob.getLocation().getDirection().multiply(-0.8));
            });
        }

        private void slam() {
            Player p = prey;
            face(CFx.center(p));
            CFx.sound(mob.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 1.6f, 0.7f);
            clip("slam", 20, () -> {
                Location at = front(3.5, 0.5);
                CFx.p(at, Particle.SPLASH, 50, 2.0, 0.2);
                CFx.p(at, Particle.EXPLOSION, 2, 1.0, 0);
                CFx.sound(at, Sound.ENTITY_GENERIC_SPLASH, 2f, 0.5f);
                for (Player t : players(9)) {
                    if (t.getLocation().distance(at) > 4.5) continue;
                    hit(t, 12);
                    knock(t, 1.6, 0.5);
                }
            });
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            if (attacker instanceof Player p && prey == null) prey = p;
            if (engagedAt < 0) engagedAt = age;
            engagedAt = Math.max(engagedAt, age - 20 * 30);
        }
    }

    // ================================================================================================ Orca
    /**
     * Pods of 2-3 share one target: they circle it at about 7 blocks, and every 2.5-3.5 s the next orca in turn
     * telegraphs (a deep click and a splash) and rams: a fast straight dash that hits hard, knocks far and throws a
     * rider out of the boat. Hurting one orca turns the whole pod on you.
     */
    static final class Orca extends Brain {
        private static final Map<UUID, Pod> PODS = new HashMap<>();

        /** Shared pod state. */
        private static final class Pod {
            Player target;
            long nextRam;
            int turn;
        }

        private boolean ramming;

        Orca(CreatureModule m, Mob mob) {
            super(m, mob, "orca");
        }

        private Pod pod() {
            return PODS.computeIfAbsent(module.groupOf(mob), k -> new Pod());
        }

        @Override
        void tick() {
            Pod pod = pod();
            List<Mob> members = module.group(module.groupOf(mob));
            int index = Math.max(0, members.indexOf(mob));
            boolean leader = index == 0;
            if (leader && age % 10 == 0) {
                if (pod.target != null && (!huntable(pod.target) || dist(pod.target) > 48)) pod.target = null;
                if (pod.target == null) pod.target = nearest(30, Brain::wet);
            }
            Player t = pod.target;
            if (t == null || ramming) return;
            look(t);
            if (age % 8 == 0) {
                double a = age * 0.045 + index * Math.PI * 2 / Math.max(1, members.size());
                Location c = t.getLocation();
                Location p = c.clone().add(Math.cos(a) * 7, -1.2, Math.sin(a) * 7);
                if (!p.getBlock().isLiquid()) p.setY(c.getY() - 0.5);
                moveTo(p, 1.5);
            }
            if (leader && age >= pod.nextRam) {
                pod.nextRam = age + 50 + CFx.rnd().nextInt(25);
                Mob ram = members.get(pod.turn++ % members.size());
                Brain b = module.brainOf(ram);
                if (b instanceof Orca o) o.ram(t);
            }
        }

        void ram(Player t) {
            if (!huntable(t) || dist(t) > 24) return;
            ramming = true;
            face(CFx.center(t));
            CFx.sound(mob.getLocation(), Sound.ENTITY_DOLPHIN_ATTACK, 1.6f, 0.5f);
            CFx.p(mob.getLocation(), Particle.SPLASH, 20, 0.6, 0.1);
            clip("ram", 10, null);
            boolean[] done = {false};
            CFx.loop(10, 1, i -> {
                if (!valid() || !huntable(t) || t.getWorld() != mob.getWorld() || done[0]) return false;
                Location to = CFx.center(t);
                push(to, 1.05);
                if (i % 2 == 0) CFx.p(mob.getLocation(), Particle.BUBBLE, 6, 0.4, 0.02);
                if (mob.getLocation().distance(t.getLocation()) < 2.4) {
                    done[0] = true;
                    hit(t, 8);
                    if (t.getVehicle() instanceof Boat boat) {
                        boat.eject();
                        boat.setVelocity(mob.getLocation().getDirection().multiply(1.2).setY(0.5));
                    }
                    Vector dir = t.getLocation().toVector().subtract(mob.getLocation().toVector()).setY(0);
                    if (dir.lengthSquared() > 1e-4) t.setVelocity(dir.normalize().multiply(1.5).setY(0.55));
                    CFx.p(t.getLocation(), Particle.SPLASH, 40, 0.8, 0.2);
                    CFx.sound(t.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 1.6f, 0.7f);
                    CFx.sound(t.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.2f, 0.6f);
                    return false;
                }
                return i < 16;
            }, () -> ramming = false);
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            if (attacker instanceof Player p && huntable(p)) pod().target = p;
        }

        @Override
        void cleanup() {
            UUID g = module.groupOf(mob);
            if (module.group(g).stream().noneMatch(m -> m != mob)) PODS.remove(g);
        }

        static void reset() {
            PODS.clear();
        }
    }

    // ================================================================================================ Great White
    /**
     * Smells blood: it picks the most hurt player in the water (bleeding players count double and are found from
     * 64 blocks instead of 40). A healthy target is circled for a while first; a hurt one is bitten at once. The bite
     * is a short lunge that wounds and makes the player bleed (1 damage a second); its normal melee hits also bleed.
     */
    static final class Shark extends Brain {
        private Player prey;
        private long stalkUntil, nextBite;
        private boolean lunging;

        Shark(CreatureModule m, Mob mob) {
            super(m, mob, "great_white");
        }

        @Override
        void tick() {
            if (age % 10 == 0) choose();
            if (prey == null || lunging) return;
            boolean hurt = module.bleeding(prey) || CFx.healthFraction(prey) < 0.6;
            var speed = mob.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null && age % 20 == 0) speed.setBaseValue(module.bleeding(prey) ? 1.65 : 1.4);
            if (!hurt && age < stalkUntil) {
                if (age % 8 == 0) {
                    double a = age * 0.05;
                    Location c = prey.getLocation();
                    moveTo(c.clone().add(Math.cos(a) * 8, -0.6, Math.sin(a) * 8), 1.2);
                }
                if (age % 30 == 0) CFx.p(mob.getLocation().add(0, 1.2, 0), Particle.SPLASH, 6, 0.3, 0.05);
                return;
            }
            target(prey);
            if (age >= nextBite && dist(prey) < 9) bite(prey);
        }

        private void choose() {
            if (prey != null && (!huntable(prey) || dist(prey) > 64 || !Brain.wet(prey))) prey = null;
            Player best = null;
            double bs = Double.MAX_VALUE;
            for (Player p : players(64)) {
                boolean blood = module.bleeding(p);
                double d = dist(p);
                if (!Brain.wet(p) || (!blood && d > 40)) continue;
                double s = d * (0.3 + CFx.healthFraction(p)) * (blood ? 0.5 : 1);
                if (s < bs) {
                    bs = s;
                    best = p;
                }
            }
            if (best != null && best != prey) {
                prey = best;
                look(prey);
                stalkUntil = age + 160;
                if (module.bleeding(prey)) prey.sendActionBar(Component.text("Something smells your blood...", TextColor.color(0xC8202A)));
            }
        }

        private void bite(Player p) {
            nextBite = age + 70;
            lunging = true;
            face(CFx.center(p));
            clip("bite", 8, null);
            boolean[] done = {false};
            CFx.loop(6, 1, i -> {
                if (!valid() || !huntable(p) || p.getWorld() != mob.getWorld() || done[0]) return false;
                push(CFx.center(p), 1.0);
                if (mob.getLocation().distance(p.getLocation()) < 2.3) {
                    done[0] = true;
                    hit(p, 10);
                    module.bleed(p, mob, 6);
                    CFx.dust(CFx.center(p), BLOOD, 2.0f, 16, 0.6);
                    CFx.sound(p.getLocation(), Sound.ENTITY_PHANTOM_BITE, 1.5f, 0.5f);
                    return false;
                }
                return i < 10;
            }, () -> lunging = false);
        }

        @Override
        void onDealt(EntityDamageByEntityEvent e, Player victim) {
            module.bleed(victim, mob, 4);
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            if (attacker instanceof Player p && huntable(p) && Brain.wet(p)) {
                prey = p;
                stalkUntil = 0;
            }
        }
    }

    // ================================================================================================ Deepsong Whale
    /**
     * Peaceful. Every 40-70 s it sings a slow song of deep horn calls that heals swimmers nearby and gives them
     * Dolphin's Grace; every 60-100 s it rises to the surface and blows a tall spout. It never hunts. Hurt, it flees
     * and slaps anyone right next to it with its tail. Hits on it are capped at 7 hearts and it heals when left alone.
     */
    static final class Whale extends Brain {
        private static final Sound[] HORNS = {Sound.ITEM_GOAT_HORN_SOUND_5, Sound.ITEM_GOAT_HORN_SOUND_6, Sound.ITEM_GOAT_HORN_SOUND_7};
        private long nextSong = 200 + CFx.rnd().nextInt(400), nextSurface = 600 + CFx.rnd().nextInt(800), nextSlap;
        private long lastHurt = -10000, fleeUntil;
        private int mode;   // 0 cruise, 1 rising, 2 spouting, 3 diving
        private int modeTicks;
        private Location fleeTo;

        Whale(CreatureModule m, Mob mob) {
            super(m, mob, "deepsong_whale");
        }

        @Override
        String bar() {
            return age - lastHurt < 20 * 30 ? "Deepsong Whale" : null;
        }

        @Override
        void tick() {
            if (mob.getTarget() != null) mob.setTarget(null);
            if (age < fleeUntil && fleeTo != null) {
                if (age % 10 == 0) moveTo(fleeTo, 1.5);
                return;
            }
            if (age - lastHurt > 300 && age % 20 == 0) CFx.heal(mob, 3);
            switch (mode) {
                case 1 -> rise();
                case 2 -> spout();
                case 3 -> dive();
                default -> {
                    if (age >= nextSurface) {
                        mode = 1;
                        modeTicks = 0;
                    } else if (age >= nextSong) sing();
                }
            }
        }

        private void rise() {
            modeTicks++;
            Location head = mob.getLocation().add(0, mob.getHeight(), 0);
            boolean surfaced = !head.getBlock().isLiquid();
            if (surfaced || modeTicks > 140) {
                mode = 2;
                modeTicks = 0;
                hold("spout", 100);
                CFx.sound(head, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 3f, 0.4f);
                CFx.sound(head, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_AMBIENT, 3f, 0.5f);
                return;
            }
            mob.setVelocity(mob.getLocation().getDirection().setY(0).multiply(0.08).setY(0.14));
        }

        private void spout() {
            modeTicks++;
            mob.setVelocity(mob.getVelocity().setY(Math.max(0, mob.getVelocity().getY())));
            if (modeTicks % 3 == 0) {
                Location hole = bone("blowhole");
                double h = 2 + Math.min(6, modeTicks / 6.0);
                for (double y = 0.5; y < h; y += 0.7) {
                    hole.getWorld().spawnParticle(Particle.SPLASH, hole.getX(), hole.getY() + y, hole.getZ(), 6, 0.25, 0.1, 0.25, 0.08);
                }
                hole.getWorld().spawnParticle(Particle.CLOUD, hole.getX(), hole.getY() + h, hole.getZ(), 3, 0.4, 0.2, 0.4, 0.02);
                hole.getWorld().spawnParticle(Particle.FALLING_WATER, hole.getX(), hole.getY() + h, hole.getZ(), 8, 1.2, 0.2, 1.2, 0);
            }
            if (modeTicks % 25 == 0) CFx.sound(mob.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 2.5f, 0.45f);
            if (modeTicks > 100) {
                mode = 3;
                modeTicks = 0;
            }
        }

        private void dive() {
            modeTicks++;
            mob.setVelocity(mob.getLocation().getDirection().setY(0).multiply(0.1).setY(-0.12));
            if (modeTicks > 40) {
                mode = 0;
                nextSurface = age + 1200 + CFx.rnd().nextInt(800);
            }
        }

        private void sing() {
            nextSong = age + 800 + CFx.rnd().nextInt(600);
            hold("sing", 130);
            // a slow phrase: low calls that rise, answer, and fall
            float[] pitch = {0.5f, 0.56f, 0.63f, 0.53f, 0.71f, 0.6f, 0.5f};
            int[] at = {0, 18, 34, 56, 76, 98, 118};
            for (int i = 0; i < pitch.length; i++) {
                final int n = i;
                CFx.later(at[i], () -> {
                    if (!valid()) return;
                    Location l = CFx.center(mob);
                    l.getWorld().playSound(l, HORNS[n % HORNS.length], 5f, pitch[n]);
                    if (n % 2 == 0) l.getWorld().playSound(l, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 2.5f, 0.5f + n * 0.03f);
                    l.getWorld().spawnParticle(Particle.NAUTILUS, l, 18, 2.5, 1.2, 2.5, 0.4);
                    l.getWorld().spawnParticle(Particle.NOTE, l.getX(), l.getY() + 2, l.getZ(), 3, 1.6, 0.6, 1.6, 0.6);
                });
            }
            CFx.later(60, () -> {
                if (!valid()) return;
                for (Player p : players(26)) {
                    CFx.effect(p, PotionEffectType.REGENERATION, 120, 0);
                    CFx.effect(p, PotionEffectType.DOLPHINS_GRACE, 240, 0);
                    p.sendActionBar(Component.text("The whale's song washes over you.", TextColor.color(0x8FD8FF)));
                }
            });
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            lastHurt = age;
            mode = 0;
            Vector away = mob.getLocation().toVector().subtract(attacker.getLocation().toVector()).setY(0);
            if (away.lengthSquared() < 1e-4) away = new Vector(1, 0, 0);
            fleeTo = mob.getLocation().add(away.normalize().multiply(24)).add(0, -3, 0);
            fleeUntil = age + 100;
            if (age >= nextSlap && attacker.getLocation().distance(mob.getLocation()) < 7) {
                nextSlap = age + 120;
                clip("tailslap", 12, () -> {
                    CFx.p(mob.getLocation(), Particle.SPLASH, 60, 2.5, 0.3);
                    CFx.sound(mob.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 3f, 0.4f);
                    for (Player p : players(8)) {
                        hit(p, 6);
                        knock(p, 2.0, 0.6);
                    }
                });
            }
        }
    }

    // ================================================================================================ Lanternjaw
    /**
     * Waits in the deep with its lure lit. A player who comes within 20 blocks is drawn in: for 3 s they drift toward
     * the light (nausea, glowing trail), then the jaws snap: heavy damage and Darkness. Hitting it hard during the lure
     * (8+ damage) breaks the spell.
     */
    static final class Lanternjaw extends Brain {
        private long nextLure = 60;
        private Player lured;
        private double lureBroken;

        Lanternjaw(CreatureModule m, Mob mob) {
            super(m, mob, "lanternjaw");
        }

        @Override
        void tick() {
            if (lured != null) {
                lureTick();
                return;
            }
            if (age % 20 == 0) {
                Location l = bone("lure_bulb");
                l.getWorld().spawnParticle(Particle.GLOW, l, 2, 0.15, 0.15, 0.15, 0);
            }
            if (age % 10 != 0) return;
            Player p = nearest(20, Brain::wet);
            if (p == null) return;
            look(p);
            if (age >= nextLure && mob.hasLineOfSight(p)) {
                lured = p;
                lureBroken = 0;
                hold("lure", 60);
                mob.setTarget(null);
                CFx.sound(mob.getLocation(), Sound.BLOCK_CONDUIT_AMBIENT_SHORT, 2f, 0.6f);
                p.sendActionBar(Component.text("A light in the dark... you can't look away.", TextColor.color(0x9FF4FF)));
                CFx.effect(p, PotionEffectType.NAUSEA, 120, 0);
            } else target(p);
        }

        private void lureTick() {
            Player p = lured;
            if (!huntable(p) || dist(p) > 26 || lureBroken >= 8) {
                lured = null;
                nextLure = age + 160;
                return;
            }
            mob.setVelocity(new Vector(0, 0, 0));
            Location lure = bone("lure_bulb");
            Vector pull = lure.toVector().subtract(p.getLocation().toVector());
            if (pull.lengthSquared() > 1e-4) p.setVelocity(p.getVelocity().multiply(0.6).add(pull.normalize().multiply(0.12)));
            if (age % 4 == 0) CFx.dustLine(lure, p.getEyeLocation(), LURE, 0.8f, 24);
            if (age % 20 == 0) CFx.sound(lure, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.5f, 0.5f);
            if (dist(p) < 3.2 || age >= nextLure + 60) {
                lured = null;
                nextLure = age + 220;
                face(CFx.center(p));
                clip("snap", 6, () -> {
                    Location at = front(1.5, 0.6);
                    CFx.sound(at, Sound.ENTITY_PHANTOM_BITE, 2f, 0.4f);
                    CFx.sound(at, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1.5f, 0.8f);
                    CFx.p(at, Particle.BUBBLE, 30, 1.0, 0.1);
                    for (Player t : players(6)) {
                        if (t.getLocation().distance(at) > 3.5) continue;
                        hit(t, 14);
                        CFx.effect(t, PotionEffectType.DARKNESS, 60, 0);
                    }
                });
            }
        }

        @Override
        void onHurt(EntityDamageByEntityEvent e, LivingEntity attacker) {
            if (lured != null) lureBroken += e.getFinalDamage();
            if (attacker instanceof Player p && lured == null) target(p);
        }
    }

    // ================================================================================================ Driftbell
    /**
     * Glowing jellyfish in swarms of 4-6. Touching one stings (damage, poison, slowness); when two jellies of the same
     * swarm are near each other a player between them gets zapped by an arc. They drift; they never chase.
     */
    static final class Driftbell extends Brain {
        private final Map<UUID, Long> stung = new HashMap<>();
        private long nextArc = 40 + CFx.rnd().nextInt(40);

        Driftbell(CreatureModule m, Mob mob) {
            super(m, mob, "driftbell");
        }

        @Override
        void tick() {
            if (age % 5 != 0) return;
            for (Player p : players(2.2)) {
                Long last = stung.get(p.getUniqueId());
                if (last != null && age - last < 25) continue;
                stung.put(p.getUniqueId(), age);
                hit(p, 3);
                CFx.effect(p, PotionEffectType.POISON, 60, 0);
                CFx.effect(p, PotionEffectType.SLOWNESS, 40, 0);
                CFx.p(CFx.center(p), Particle.ELECTRIC_SPARK, 14, 0.4, 0.2);
                CFx.sound(p.getLocation(), Sound.ENTITY_SLIME_ATTACK, 1f, 1.7f);
                clip("sting", 4, null);
            }
            Player near = nearest(6, Brain::wet);
            target(near);
            if (age >= nextArc && near != null) {
                nextArc = age + 60;
                for (Mob other : module.group(module.groupOf(mob))) {
                    if (other == mob || other.getLocation().distance(mob.getLocation()) > 6) continue;
                    Location a = CFx.center(mob), b = CFx.center(other);
                    for (Player p : players(8)) {
                        if (segDist(a, b, CFx.center(p)) > 1.8) continue;
                        CFx.line(a, b, Particle.ELECTRIC_SPARK, 16);
                        CFx.sound(p.getLocation(), Sound.BLOCK_BEEHIVE_SHEAR, 0.8f, 2f);
                        hit(p, 4);
                    }
                    break;
                }
            }
        }

        private static double segDist(Location a, Location b, Location p) {
            Vector ab = b.toVector().subtract(a.toVector()), ap = p.toVector().subtract(a.toVector());
            double t = Math.max(0, Math.min(1, ap.dot(ab) / Math.max(1e-6, ab.lengthSquared())));
            return a.toVector().add(ab.multiply(t)).distance(p.toVector());
        }
    }

    /** Forgets shared state (module disable). */
    static void reset() {
        Orca.reset();
    }
}
