package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tome of the Eclipse: a shadow caster. Every cast gathers ink before it lands: homing Dusk Bolts, piercing
 * Crescents, a falling moon behind Lunar Script, Fade's ink burst, a second Blood Nova, and Total Eclipse, where the
 * dark falls on every enemy, a corona of light rings a black moon in the sky and the moon slams down, leaving a
 * dome of night in which crescents blink you to your prey.
 */
final class Eclipse implements Moveset {

    private static final int SHADOW = 0x8C6BFF;
    private static final int INK = 0x1E1030;
    private static final int BLOOD = 0x8A0F1E;
    private static final int CORONA = 0xFFF2D0;
    private static final Color GLOW = Color.fromRGB(SHADOW);
    private static final Map<UUID, Dome> DOMES = new HashMap<>();
    private static final Map<UUID, ItemDisplay> FLOATING = new HashMap<>();

    @Override public boolean melee() { return false; }
    @Override public int color() { return SHADOW; }
    @Override public String glyph() { return "☾"; }

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    private static double pw() {
        return Power.of("eclipse_tome");
    }

    /** Umbral: +20% in darkness or at night, -10% in full daylight, otherwise 1. */
    static double umbral(Player p) {
        Location l = p.getLocation();
        World w = l.getWorld();
        Block b = l.getBlock();
        if (b.getLightLevel() <= 7 || Moves.night(w)) return 1.2;
        if (w.getEnvironment() == World.Environment.NORMAL && b.getLightFromSky() >= 15 && !w.hasStorm()) return 0.9;
        return 1.0;
    }

    // ------------------------------------------------------------------ combo

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        if (step < 3) {
            Vector side = MFx.right(p.getEyeLocation()).multiply(step == 1 ? 0.5 : -0.5);
            LivingEntity seek = direct != null ? direct : Targets.looking(p, 36);
            Cine.windup(c, () -> p.getEyeLocation().add(side).add(p.getEyeLocation().getDirection().multiply(0.6)), 4, SHADOW, Particle.SQUID_INK,
                    Sound.ENTITY_ILLUSIONER_PREPARE_MIRROR, 1.2f, 1.9f, 1.2, null, false, () -> duskBolt(p, c, step, side, seek));
            return;
        }
        Cine.windup(c, () -> p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.9)), 8, INK, Particle.SQUID_INK,
                Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f, 1.6f, 2.2, Material.BLACK_STAINED_GLASS, false, () -> {
                    Location eye = p.getEyeLocation();
                    Vector dir = eye.getDirection().normalize();
                    boolean three = MythicModule.awakened("eclipse_tome");
                    for (int i = three ? -1 : 0; i <= (three ? 1 : 0); i++) crescent(p, s, c, eye, dir.clone().rotateAroundY(i * 0.21));
                    MFx.sound(eye, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1f, 0.7f);
                    MFx.sound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.5f);
                    MFx.sound(eye, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.4f, 1.9f);
                    p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.2)));
                });
    }

    /** Dusk Bolt: a homing ink orb that bursts in a small shadow flash. */
    private static void duskBolt(Player p, Cine.Cast c, int step, Vector side, LivingEntity seek) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location from = eye.clone().add(side).add(dir.clone().multiply(0.6));
        Display orb = Mythic77Fx.orb("eclipse", c, from, Material.BLACK_CONCRETE, 0.35f, SHADOW);
        Bolt b = new Bolt(p, from, dir.clone().multiply(step == 1 ? 1.5 : 1.9));
        b.range = 36;
        b.turn = 0.09;
        b.seek = seek;
        int[] n = {0};
        b.each = bolt -> {
            if (orb != null && orb.isValid()) {
                orb.teleport(MFx.flat0(bolt.pos));
                Cine.size(orb, 0.35f, n[0] * 0.6f, n[0] * 0.4f, 1);
            }
            n[0]++;
        };
        b.trail = l -> {
            MFx.dust(l, INK, 0.95f, 1, 0);
            MFx.dust(l.clone().add(0, 0.12, 0), SHADOW, 0.5f, 1, 0);
            MFx.fx(Particle.SQUID_INK, l, 1, 0.03, 0.01);
        };
        double dmg = pw() * (step == 1 ? 18 : 22);
        b.onHit = (e, l) -> {
            c.hit(e, dmg);
            Cine.knock(e, p.getLocation(), 0.45, 0.2);
            Mythic77Fx.impact("eclipse", c, l, 1.6, SHADOW, Particle.SQUID_INK, Material.OBSIDIAN, 3,
                    Sound.ENTITY_PHANTOM_BITE, 1.3f, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.8f, Sound.BLOCK_SCULK_CATALYST_BLOOM, 1.2f);
            Cine.linger(l, 0.8, 12, SHADOW, Particle.SMOKE, Sound.BLOCK_FIRE_EXTINGUISH, 1.8f);
        };
        b.onEnd = (l, any) -> {
            MFx.remove(orb);
            if (!any) {
                MFx.fx(Particle.SMOKE, l, 5, 0.1, 0.01);
                MFx.sound(l, Sound.BLOCK_FIRE_EXTINGUISH, 0.3f, 2f);
            }
        };
        b.fire();
        MFx.sound(eye, Sound.ENTITY_PHANTOM_FLAP, 0.8f, step == 1 ? 1.5f : 1.8f);
        MFx.sound(eye, Sound.ITEM_BOOK_PAGE_TURN, 0.9f, 1.2f);
    }

    /** Crescent: a piercing black blade (three spinning display bars) that cuts every enemy in its line. */
    private static void crescent(Player p, PState s, Cine.Cast c, Location eye, Vector dir) {
        Bolt b = new Bolt(p, eye.clone().add(dir.clone().multiply(0.8)), dir.clone().multiply(1.3));
        b.range = 30;
        b.radius = 1.0;
        b.pierce = true;
        Display[] bars = new Display[c.room(3) ? 3 : 0];
        for (int i = 0; i < bars.length; i++) bars[i] = Mythic77Fx.block("eclipse", b.pos, Material.WHITE_CONCRETE, 0.1f, 0.1f, 0.9f, GLOW);
        int[] spin = {0};
        b.each = bolt -> {
            spin[0]++;
            Vector d = bolt.vel.clone().normalize();
            Vector sideV = d.clone().crossProduct(new Vector(0, 1, 0));
            if (sideV.lengthSquared() < 1e-4) sideV = new Vector(1, 0, 0);
            sideV.normalize();
            Vector up = sideV.clone().crossProduct(d).normalize();
            double roll = spin[0] * 0.5;
            float thick = Math.min(0.09f, 0.03f + spin[0] * 0.015f);
            for (int i = 0; i < bars.length; i++) {
                double a0 = Math.toRadians(-60 + i * 40), a1 = Math.toRadians(-20 + i * 40);
                Location tip = point(bolt.pos, sideV, up, d, a1, roll);
                MFx.stretch(bars[i], point(bolt.pos, sideV, up, d, a0, roll), tip, thick, 1);
                MFx.dust(tip, SHADOW, 0.5f, 1, 0);
            }
        };
        b.trail = l -> {
            MFx.dust(l, SHADOW, 1.0f, 1, 0.12);
            if (Math.random() < 0.4) MFx.fx(Particle.SQUID_INK, l, 1, 0.05, 0);
        };
        b.onHit = (e, l) -> {
            c.hit(e, pw() * 30);
            Cine.knock(e, p.getLocation(), 0.7, 0.3);
            Mythic77Fx.impact("eclipse", c, l, 2.2, SHADOW, Particle.SQUID_INK, Material.CRYING_OBSIDIAN, 2,
                    Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.6f, Sound.ENTITY_PHANTOM_HURT, 0.6f, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.7f);
            MFx.fx(Particle.SWEEP_ATTACK, l, 2, 0.2, 0);
            Dome dome = DOMES.get(p.getUniqueId());
            long now = Bukkit.getCurrentTick();
            if (dome != null && now >= s.blinkReady && dome.inside(e.getLocation())) {
                s.blinkReady = now + 20;
                blinkBehind(p, e);
            }
        };
        b.onEnd = (l, any) -> {
            for (Display bar : bars) Cine.fadeOut(bar, 3);
            MFx.dust(l, any ? SHADOW : 0x4A4A55, any ? 1.6f : 0.9f, any ? 10 : 5, 0.25);
            Cine.linger(l, 1.2, 14, SHADOW, Particle.SMOKE, Sound.BLOCK_SCULK_SENSOR_CLICKING_STOP, 0.6f);
        };
        b.fire();
    }

    private static Location point(Location c, Vector side, Vector up, Vector d, double a, double roll) {
        // a crescent in the plane across the flight direction, bowed backwards
        double r = 0.85;
        Vector off = side.clone().multiply(Math.sin(a) * r).add(up.clone().multiply(Math.cos(a) * r * 0.35)).add(d.clone().multiply(-Math.cos(a) * 0.3));
        return c.clone().add(off.rotateAroundAxis(d, roll));
    }

    private static void blinkBehind(Player p, LivingEntity t) {
        Vector back = MFx.flat(t.getLocation().getDirection()).multiply(-1.3);
        Location to = t.getLocation().add(back);
        if (!to.getBlock().isPassable() || !to.clone().add(0, 1, 0).getBlock().isPassable()) return;
        Location from = p.getLocation();
        Vector face = t.getLocation().toVector().subtract(to.toVector());
        to.setDirection(face.lengthSquared() < 1e-4 ? p.getLocation().getDirection() : face);
        MFx.dust(from.clone().add(0, 1, 0), INK, 2f, 14, 0.4);
        MFx.fx(Particle.SQUID_INK, from.clone().add(0, 1, 0), 10, 0.3, 0.05);
        p.teleport(to);
        MFx.dust(to.clone().add(0, 1, 0), SHADOW, 1.6f, 10, 0.4);
        MFx.sound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 1.5f);
        MFx.sound(to, Sound.ENTITY_PHANTOM_SWOOP, 0.7f, 1.4f);
    }

    // ------------------------------------------------------------------ passives

    @Override
    public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        double m = umbral(p);
        long now = Bukkit.getCurrentTick();
        if (s.fadeCrit && now <= s.fadeUntil + 60) {
            s.fadeCrit = false;
            m *= 1.5;
            Location c = MFx.center(victim);
            MFx.fx(Particle.CRIT, c, 14, 0.3, 0.3);
            MFx.fx(Particle.ENCHANTED_HIT, c, 10, 0.3, 0.2);
            MFx.sound(c, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.8f);
        }
        if (m != 1) e.setDamage(e.getDamage() * m);
    }

    @Override
    public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.ECLIPSE, s.meter >= MythicModule.rules().ultimate_meter.max);
        if (now % 40 == 0 && umbral(p) > 1) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 60, 0, true, false, true));
            MFx.dust(MFx.hand(p).add(0, 0.3, 0), SHADOW, 0.7f, 2, 0.1);
        }
        if (MythicModule.awakened("eclipse_tome")) floatTome(p, now);
    }

    /** New Moon: the tome floats open beside the holder. */
    private static void floatTome(Player p, long now) {
        Location l = p.getLocation();
        Vector left = MFx.right(l).multiply(-0.75);
        Location at = l.clone().add(left).add(0, 1.45 + Math.sin(now * 0.1) * 0.08, 0);
        at.setYaw(l.getYaw());
        at.setPitch(0);
        ItemDisplay d = FLOATING.get(p.getUniqueId());
        if (d == null || !d.isValid()) {
            ItemStack tome = ItemModule.get().template("eclipse_tome", 1);
            if (tome == null) return;
            d = MFx.item(at, tome, 0.55f);
            d.setTeleportDuration(2);
            FLOATING.put(p.getUniqueId(), d);
        } else if (now % 2 == 0) {
            d.teleport(at);
        }
        if (now % 6 == 0) MFx.dust(at.clone().add(0, -0.2, 0), SHADOW, 0.6f, 1, 0.1);
    }

    @Override
    public void unheld(Player p, PState s) {
        MFx.remove(FLOATING.remove(p.getUniqueId()));
    }

    @Override
    public String hud(Player p, PState s, long now) {
        double u = umbral(p);
        String light = u > 1 ? "☾ +20%" : u < 1 ? "☀ -10%" : null;
        String fade = s.fadeCrit && now <= s.fadeUntil + 60 ? "Shadow crit ready" : null;
        if (light == null) return fade;
        return fade == null ? light : light + "  " + fade;
    }

    // ------------------------------------------------------------------ Fade (cinematic takeover)

    @Override
    public AbilityRef override(Player p, PState s, AbilityRef ref) {
        if (!"invisibility".equals(ref.id)) return null;
        ItemDef def = dk.ondskabensherre.eventyr.Eventyr.get().content().items.get("eclipse_tome");
        if (def == null) return null;
        return Cine.takeOver(p, def, ref, "Fade", () -> fade(p, s, (int) ref.num("duration", 120)));
    }

    /** Fade: the ink gathers around the caster, bursts outward (blinding and hurting enemies) and they are gone. */
    private static void fade(Player p, PState s, int duration) {
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.windup(c, () -> p.getLocation().add(0, 1, 0), 6, INK, Particle.SQUID_INK, Sound.ENTITY_ILLUSIONER_PREPARE_BLINDNESS, 0.8f, 1.6f,
                2.6, Material.BLACK_STAINED_GLASS, false, () -> {
                    Location at = p.getLocation().add(0, 1, 0);
                    List<LivingEntity> v = Targets.near(p, at, 6);
                    c.blast(v, at, pw() * 16, 1.4, 0.4);
                    for (LivingEntity e : v) {
                        e.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 50, 0, false, true, true));
                        if (e instanceof Mob mob && p.equals(mob.getTarget())) mob.setTarget(null);
                    }
                    Mythic77Fx.impact("eclipse", c, at, 4, INK, Particle.SQUID_INK, Material.BLACK_CONCRETE, 6,
                            Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.6f, Sound.ENTITY_PHANTOM_DEATH, 1.4f, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 1.6f);
                    MFx.fx(Particle.LARGE_SMOKE, at, 20, 0.6, 0.05);
                    Cine.linger(at, 2.5, 30, INK, Particle.SQUID_INK, Sound.BLOCK_FIRE_EXTINGUISH, 0.6f);
                    p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, duration, 0, false, false, true));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, duration, 1, false, false, true));
                    hideGear(p, s, duration);
                });
    }

    /** While invisible the caster's armor and hands are hidden from everyone near; the first hit out of it crits. */
    private static void hideGear(Player p, PState s, int duration) {
        long now = Bukkit.getCurrentTick();
        s.fadeUntil = now + duration;
        s.fadeCrit = true;
        Set<Player> hiddenFrom = new HashSet<>();
        List<EquipmentSlot> slots = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.HAND, EquipmentSlot.OFF_HAND);
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (!p.isOnline() || age >= duration || (age > 2 && !p.hasPotionEffect(PotionEffectType.INVISIBILITY))) return false;
                if (age % 20 == 0) {
                    Map<EquipmentSlot, ItemStack> bare = new EnumMap<>(EquipmentSlot.class);
                    for (EquipmentSlot slot : slots) bare.put(slot, ItemStack.empty());
                    for (Player o : p.getWorld().getPlayers()) {
                        if (o.equals(p) || o.getLocation().distanceSquared(p.getLocation()) > 64 * 64) continue;
                        o.sendEquipmentChange(p, bare);
                        hiddenFrom.add(o);
                    }
                }
                return true;
            }

            @Override
            public void end() {
                var eq = p.getEquipment();
                Map<EquipmentSlot, ItemStack> real = new EnumMap<>(EquipmentSlot.class);
                for (EquipmentSlot slot : slots) real.put(slot, eq.getItem(slot));
                for (Player o : hiddenFrom) if (o.isOnline() && p.isOnline()) o.sendEquipmentChange(p, real);
            }
        });
    }

    // ------------------------------------------------------------------ Lunar Script and Blood Nova echoes

    @Override
    public void used(Player p, PState s, AbilityContext ctx) {
        switch (ctx.ability().id) {
            case "sig:lunar_script" -> fallingMoon(p, Cine.skillCast(ctx));
            case "blood_nova" -> secondNova(p, Cine.skillCast(ctx), ctx.num("radius", 6), ctx.num("damage", 12), ctx.num("heal_percent", 0.3));
            default -> {}
        }
    }

    /** Lunar Script's echo: a small black moon forms over the aimed point and drops on it. */
    private static void fallingMoon(Player p, Cine.Cast c) {
        Location ground = Cine.groundUnder(Targets.aim(p, 30));
        Location sky = ground.clone().add(0, 7, 0);
        Cine.telegraph(ground, 4, 10, SHADOW, Particle.SQUID_INK);
        Display moon = Mythic77Fx.orb("eclipse", c, sky, Material.BLACK_CONCRETE, 0.1f, SHADOW);
        // A fine corona follows the small moon instead of a second overlapping cube.
        MythicVisuals.orbit(sky, 1.8, 0.9, 0, CORONA, 18);
        Cine.size(moon, 0.95f, 0, 0, 10);
        Cine.windup(c, sky, 10, SHADOW, Particle.REVERSE_PORTAL, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 1.7f, 3, null, false, () -> {
            if (moon != null) moon.setTeleportDuration(3);
            MFx.start(new MFx.Effect() {
            private Location projectilePos = sky.clone();
            @Override public boolean frozen() { return dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.paused(projectilePos, p.getUniqueId()); }
                @Override
                public boolean tick(int age) {
                    if (age < 3) {
                        Location l = sky.clone().add(0, -6.5 * (age + 1) / 3.0, 0);
                projectilePos = l;
                        if (moon != null && moon.isValid()) moon.teleport(MFx.flat0(l));
                        MythicVisuals.orbit(l, 1.5, 0.9, age * 0.1, CORONA, 18);
                        return true;
                    }
                    Location at = ground.clone().add(0, 0.6, 0);
                    c.blast(Targets.near(p, at, 4.5), at, pw() * 28, 1.3, 0.6);
                    Mythic77Fx.impact("eclipse", c, at, 4.5, SHADOW, Particle.SQUID_INK, Material.OBSIDIAN, 6,
                            Sound.ENTITY_GENERIC_EXPLODE, 1.4f, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8f, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.7f);
                    Cine.linger(at, 2.5, 26, SHADOW, Particle.SMOKE, Sound.BLOCK_BEACON_DEACTIVATE, 1.4f);
                    return false;
                }

                @Override
                public void end() {
                    Cine.fadeOut(moon, 3);
                }
            });
        });
    }

    /** Blood Nova's echo: the spilled blood is drawn back in for 8 ticks and ruptures a second, larger time. */
    private static void secondNova(Player p, Cine.Cast c, double radius, double damage, double heal) {
        double r = Math.max(8, radius * 1.5);
        Cine.windup(c, () -> p.getLocation().add(0, 1, 0), 8, BLOOD, Particle.DAMAGE_INDICATOR, Sound.ENTITY_WARDEN_HEARTBEAT, 0.7f, 1.6f,
                r * 0.6, Material.RED_STAINED_GLASS, false, () -> {
                    Location at = p.getLocation().add(0, 1, 0);
                    double total = 0;
                    for (LivingEntity e : Targets.near(p, at, r)) {
                        double before = e.getHealth();
                        c.hit(e, damage * 2);
                        Cine.knock(e, at, 1.2, 0.45);
                        total += Math.max(0, before - e.getHealth());
                        MFx.line(MFx.center(e), at, 0.6, l -> MFx.dust(l, BLOOD, 1.0f, 1, 0));
                    }
                    if (total > 0) p.setHealth(Math.min(Cine.maxHp(p), p.getHealth() + total * heal));
                    Mythic77Fx.impact("eclipse", c, at, r * 0.6, BLOOD, Particle.DAMAGE_INDICATOR, Material.REDSTONE_BLOCK, 6,
                            Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.8f, Sound.ENTITY_GENERIC_EXPLODE, 1.3f, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.7f);
                    Cine.linger(at, r * 0.4, 30, BLOOD, Particle.SMOKE, Sound.ENTITY_WARDEN_HEARTBEAT, 0.5f);
                });
    }

    // ------------------------------------------------------------------ Total Eclipse

    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        if (DOMES.containsKey(p.getUniqueId())) { s.ultimateFailure = "Eclipse already active"; return false; }
        double damage = 12, heal = 0.3;
        for (AbilityRef r : def.abilities) {
            if ("blood_nova".equals(r.id)) {
                damage = r.num("damage", 12);
                heal = r.num("heal_percent", 0.3);
            }
        }
        Location ground = Cine.groundUnder(Targets.aim(p, 22));
        Cine.Cast c = new Cine.Cast(p, true);
        s.ultUntil = Bukkit.getCurrentTick() + 12 + Moon.LIFE + Dome.LIFE;
        for (LivingEntity e : Targets.near(p, ground, 28)) e.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 90, 0, false, false, false));
        Cine.ultFlash(p, SHADOW, "☾");
        Cine.telegraph(ground, Moon.R, 12 + Moon.DROP, SHADOW, Particle.SQUID_INK);
        double dmg = damage, hl = heal;
        Cine.windup(c, ground.clone().add(0, Moon.H, 0), 12, INK, Particle.SQUID_INK, Sound.BLOCK_BEACON_DEACTIVATE, 0.5f, 1.2f, 7,
                Material.BLACK_STAINED_GLASS, true, () -> MFx.start(new Moon(p, c, ground, dmg, hl)));
        MFx.sound(p.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 1f, 0.5f);
        MFx.sound(p.getLocation(), Sound.AMBIENT_CAVE, 1.5f, 0.6f);
        return true;
    }

    /**
     * The eclipse itself: a corona of 16 light bars assembles around a black moon high over the target point, the sky
     * fills with falling ink, then the moon drops and slams. A dome of night follows.
     */
    private static final class Moon implements MFx.Effect {
        static final int LIFE = 46, DROP = 34, BARS = 10;
        static final double R = 12, H = 11;
        private final Player p;
        private final Cine.Cast c;
        private final Location ground, sky;
        private final double damage, heal;
        private final Display core, core2;
        private final List<Display> corona = new ArrayList<>();

        Moon(Player p, Cine.Cast c, Location ground, double damage, double heal) {
            this.p = p;
            this.c = c;
            this.ground = ground.clone();
            this.sky = ground.clone().add(0, H, 0);
            this.damage = damage;
            this.heal = heal;
            core = Mythic77Fx.orb("eclipse", c, sky, Material.BLACK_CONCRETE, 0.1f, SHADOW);
            core2 = Mythic77Fx.orb("eclipse", c, sky, Material.BLACK_CONCRETE, 0.1f, SHADOW);
            Cine.size(core, 3.4f, 0, 0, 10);
            Cine.size(core2, 3.4f, 0.78f, 0.62f, 10);
            for (int i = 0; i < BARS && c.room(1); i++) {
                Display d = Mythic77Fx.block("eclipse", MFx.flat0(sky), Material.WHITE_CONCRETE, 0.01f, 0.01f, 0.01f, Color.fromRGB(CORONA));
                d.setViewRange(4f);
                corona.add(d);
            }
            MFx.sound(sky, Sound.BLOCK_END_PORTAL_SPAWN, 2f, 0.5f);
            MFx.sound(sky, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.2f, 0.4f);
            MFx.sound(sky, Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.5f);
            Cine.shake(ground, 30, 2);
        }

        @Override
        public boolean frozen() { return dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.paused(projectilePos == null ? sky : projectilePos, p.getUniqueId()); }

        private Location projectilePos;

        @Override
        public boolean tick(int age) {
            if (!p.isOnline() || p.isDead() || !p.getWorld().equals(ground.getWorld())) return false;
            if (age >= LIFE) {
                slam();
                return false;
            }
            boolean falling = age >= DROP;
            if (age == DROP) Mythic77Fx.beat(c, "Total Eclipse - MOONFALL", CORONA);
            double fall = falling ? (age - DROP + 1) / (double) (LIFE - DROP) : 0;
            Location moon = sky.clone().add(0, -(H - 1.6) * fall * fall, 0);
            projectilePos = moon;
            if (age % 2 == 0) {
                double ringR = (falling ? 4.4 * (1 - fall * 0.5) : Math.min(4.4, 1 + age * 0.3));
                float thick = (float) Math.min(0.65, 0.15 + age * 0.025);
                for (int i = 0; i < corona.size(); i++) {
                    double a = age * 0.06 + Math.PI * 2 * i / corona.size();
                    double half = Math.PI / corona.size() * 0.85;
                    Location a0 = moon.clone().add(Math.cos(a - half) * ringR, Math.sin(a - half) * ringR * 0.9, Math.sin(a - half) * ringR * 0.44);
                    Location a1 = moon.clone().add(Math.cos(a + half) * ringR, Math.sin(a + half) * ringR * 0.9, Math.sin(a + half) * ringR * 0.44);
                    MFx.stretch(corona.get(i), a0, a1, thick, 2);
                }
                Cine.size(core, 3.4f + (float) Math.sin(age * 0.25) * 0.1f, age * 0.05f, 0, 2);
                Cine.size(core2, 3.4f, -age * 0.04f + 0.78f, 0.62f, 2);
                if (falling) {
                    if (core != null && core.isValid()) core.teleport(MFx.flat0(moon));
                    if (core2 != null && core2.isValid()) core2.teleport(MFx.flat0(moon));
                }
            }
            // the darkened sky: ink falling all over the area, a corona glow, enemies held in the dark
            World w = ground.getWorld();
            for (int i = 0; i < 6; i++) {
                double a = Math.random() * Math.PI * 2, r = Math.random() * R;
                MFx.particle(w, Particle.SQUID_INK, ground.clone().add(Math.cos(a) * r, H * 0.7, Math.sin(a) * r), 0, 0, -0.4, 0, 1, null, false);
            }
            if (age % 4 == 0) MythicVisuals.orbit(moon, 4.7, 1.1, age * 0.035, CORONA, 24);
            if (age % 4 == 0) MFx.ring(ground.clone().add(0, 0.2, 0), R, 30, l -> MFx.dust(l, INK, 1.6f, 1, 0));
            if (age % 10 == 0) {
                for (LivingEntity e : Targets.near(p, ground, R + 6)) {
                    e.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false, false));
                    e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 2, false, false, true));
                }
                MFx.sound(ground, Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.5f + age / (float) LIFE);
            }
            if (falling && age == DROP) {
                MFx.sound(moon, Sound.ENTITY_WARDEN_SONIC_CHARGE, 2f, 0.5f);
                MFx.sound(moon, Sound.ITEM_TRIDENT_THUNDER, 1.5f, 0.5f);
            }
            for (LivingEntity e : Targets.near(p, ground, R)) Cine.pull(e, ground, falling ? 0.18 : 0.06);
            p.setVelocity(new Vector(0, 0.02, 0));
            p.setFallDistance(0);
            return true;
        }

        private void slam() {
            Mythic77Fx.beat(c, "Total Eclipse - UMBRAL DOMAIN", SHADOW);
            Location at = ground.clone().add(0, 0.8, 0);
            c.blast(Targets.near(p, at, R), at, pw() * 240, 2.6, 1.0);
            World w = at.getWorld();
            MFx.fx(Particle.EXPLOSION, at, 1, 0.3, 0);
            MFx.fx(Particle.SQUID_INK, at, 12, 3, 0.04);
            Mythic77Fx.impact("eclipse", c, at, 9, SHADOW, Particle.REVERSE_PORTAL, Material.OBSIDIAN, 8,
                    Sound.ENTITY_GENERIC_EXPLODE, 0.5f, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f);
            MFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 2f, 0.5f);
            MFx.ring(at, R * 0.8, 40, l -> MFx.dust(l, CORONA, 2.4f, 1, 0.1));
            Cine.shake(at, 40, 4);
            Cine.ultFlash(p, 0xFFFFFF, "☾");
            Cine.linger(at, 7, 50, SHADOW, Particle.SQUID_INK, Sound.BLOCK_BEACON_DEACTIVATE, 0.5f);
            Dome d = new Dome(p, c, ground, damage, heal);
            DOMES.put(p.getUniqueId(), d);
            MFx.start(d);
        }

        @Override
        public void end() {
            Cine.fadeOut(core, 3);
            Cine.fadeOut(core2, 3);
            for (Display d : corona) Cine.fadeOut(d, 4);
        }
    }

    /** The dome of night: darkness for enemies, night vision for allies, a draining pulse every 2 seconds. */
    private static final class Dome implements MFx.Effect {
        static final int LIFE = 200;
        static final double R = 12;
        final Player p;
        final Cine.Cast cast;
        final Location c;
        final double damage, heal;
        final Set<Player> sight = new HashSet<>();

        Dome(Player p, Cine.Cast cast, Location c, double damage, double heal) {
            this.p = p;
            this.c = c.clone();
            this.cast = cast;
            this.damage = damage;
            this.heal = heal;
        }

        boolean inside(Location l) {
            return l.getWorld().equals(c.getWorld()) && l.distanceSquared(c) <= R * R;
        }

        @Override
        public boolean tick(int age) {
            if (age >= LIFE || !p.isOnline() || !p.getWorld().equals(c.getWorld())) return false;
            if (age < 10) {
                double r = R * (age + 1) / 10.0;
                for (int i = 0; i < 24; i++) MFx.dust(MFx.onSphere(c, r, true), INK, 2.0f, 1, 0);
            } else if (age % 2 == 0) {
                for (int i = 0; i < 14; i++) MFx.dust(MFx.onSphere(c, R, true), INK, 1.8f, 1, 0);
            }
            if (age % 20 == 0) {
                for (Player o : c.getWorld().getPlayers()) {
                    if (inside(o.getLocation()) && (o.equals(p) || Targets.teammates(p, o))) {
                        o.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 260, 0, true, false, true));
                        sight.add(o);
                    }
                }
                for (LivingEntity e : Targets.near(p, c, R)) e.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 50, 0, false, false, false));
            }
            if (age % 40 == 20) pulse();
            return true;
        }

        private void pulse() {
            double total = 0;
            for (LivingEntity e : Targets.near(p, c, R)) {
                double before = e.getHealth();
                cast.hit(e, damage * 1.5);
                total += Math.max(0, before - e.getHealth());
                MFx.line(MFx.center(e), p.getLocation().add(0, 1, 0), 0.6, l -> MFx.dust(l, BLOOD, 0.9f, 1, 0));
            }
            if (total > 0) p.setHealth(Math.min(Cine.maxHp(p), p.getHealth() + total * heal));
            int[] r = {0};
            MFx.start(a -> {
                MFx.ring(c.clone().add(0, 0.2, 0), 1 + a * 1.8, 12 + a * 6, l -> MFx.dust(l, BLOOD, 1.3f, 1, 0));
                return ++r[0] < 6;
            });
            MFx.sound(c, Sound.ENTITY_WARDEN_HEARTBEAT, 1.2f, 0.8f);
            MFx.sound(c, Sound.BLOCK_SCULK_CATALYST_BLOOM, 1f, 0.6f);
        }

        @Override
        public void end() {
            DOMES.remove(p.getUniqueId());
            for (Player o : sight) if (o.isOnline()) o.removePotionEffect(PotionEffectType.NIGHT_VISION);
            MFx.sound(c, Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1.4f);
            MFx.fx(Particle.LARGE_SMOKE, c.clone().add(0, 1, 0), 12, 3, 0.02);
        }
    }
}
