package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Spellcasting signatures (tomes, wands, staves and the rimecleaver): misprinted_spell, refraction,
 * riftshell_bastion, silent_script, stormanchor, thunderhowl, threat_analysis, wailing_harvest,
 * shadow_turned_back and rime_wall.
 */
final class TwoMagic implements Listener {

    private static final Color ARCANE = Color.fromRGB(0xB04BFF);
    private static final Color PINK = Color.fromRGB(0xFF7FD8);
    private static final Color SHELL = Color.fromRGB(0xC9A0FF);
    private static final Color INK = Color.fromRGB(0x2A1838);
    private static final Color STORM = Color.fromRGB(0xBFE9FF);
    private static final Color CYAN = Color.fromRGB(0x3FE6FF);
    private static final Color SOULC = Color.fromRGB(0x5FF0E6);
    private static final Color FROST = Color.fromRGB(0xBFEFFF);

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoMagic(), Eventyr.get());
        TwoFx.onShutdown(() -> { LINES.clear(); VULN.clear(); SCAN_TYPE.clear(); SOULS.clear(); HISTORY.clear(); ATTACKS.clear(); });
        m.registerSignature("misprinted_spell", TwoMagic::misprinted);
        m.registerSignature("refraction", TwoMagic::refraction);
        m.registerSignature("riftshell_bastion", TwoMagic::riftshell);
        m.registerSignature("silent_script", TwoMagic::silentScript);
        m.registerSignature("stormanchor", TwoMagic::stormanchor);
        m.registerSignature("thunderhowl", TwoMagic::thunderhowl);
        m.registerSignature("threat_analysis", TwoMagic::threatAnalysis);
        m.registerSignature("wailing_harvest", TwoMagic::wailingHarvest);
        m.registerSignature("shadow_turned_back", TwoMagic::rewind);
        m.registerSignature("rime_wall", TwoMagic::rimeWall);
        m.onUse(TwoMagic::soulVolley);
        startRecorder();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        SOULS.remove(id);
        HISTORY.remove(id);
        ATTACKS.remove(id);
        SCAN_TYPE.remove(id);
        Deque<Script> l = LINES.remove(id);
        if (l != null) for (Script s : l) s.end();
    }

    /** A simple arcane bolt (used by the misprinted fan). */
    private static void bolt(LivingEntity c, Location from, Vector dir, double damage, Color color) {
        new TwoMissile(c, from, dir).speed(1.4).range(24).radius(0.4)
                .trail(l -> {
                    TwoFx.dust(l, color, 1.0f, 1, 0.03);
                    if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(l, Particle.WITCH, 1, 0.02, 0);
                })
                .impact((at, hit, face) -> {
                    TwoFx.p(at, Particle.ENCHANTED_HIT, 8, 0.2, 0.1);
                    if (hit != null) {
                        Damage.deal(c, hit, damage);
                        TwoFx.sound(at, Sound.ENTITY_EVOKER_CAST_SPELL, 0.5f, 1.6f);
                    }
                }).launch();
    }

    // ================================================================== misprinted_spell

    private static boolean misprinted(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int page = 1 + TwoFx.rnd().nextInt(412);
        Location eye = c.getEyeLocation();
        TwoFx.sound(eye, Sound.ITEM_BOOK_PAGE_TURN, 1.2f, 0.8f + TwoFx.rnd().nextFloat() * 0.5f);
        TwoFx.p(eye.clone().add(TwoFx.dir(ctx).multiply(0.7)), Particle.ENCHANT, 30, 0.4, 0.6);
        switch (TwoFx.rnd().nextInt(4)) {
            case 0 -> {
                int n = (int) Math.max(1, ctx.num("fan_bolts", 3));
                Vector d = TwoFx.dir(ctx);
                for (int i = 0; i < n; i++) {
                    double yaw = n == 1 ? 0 : -7.5 + 15.0 * i / (n - 1);
                    bolt(c, eye.clone().add(d.clone().multiply(0.6)), d.clone().rotateAroundY(Math.toRadians(yaw)), ctx.num("fan_damage", 4), ARCANE);
                }
                TwoFx.sound(eye, Sound.ENTITY_EVOKER_CAST_SPELL, 1f, 1.2f);
                TwoFx.bar(ctx.player(), "Page " + page + ": Arcane Fan", 0xC77DFF);
            }
            case 1 -> {
                Location dest = TwoFx.blinkTarget(c, TwoFx.dir(ctx), ctx.num("blink", 6));
                TwoFx.trail(TwoFx.center(c), dest.clone().add(0, 1, 0), ARCANE, 5);
                TwoFx.p(c.getLocation().add(0, 1, 0), Particle.PORTAL, 30, 0.3, 0.5);
                c.teleport(dest);
                c.setFallDistance(0);
                TwoFx.p(dest.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 20, 0.3, 0.05);
                TwoFx.sound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.3f);
                TwoFx.bar(ctx.player(), "Page " + page + ": Short Hop", 0xC77DFF);
            }
            case 2 -> {
                frostPuddle(c, TwoFx.ground(TwoFx.aim(ctx, 20)), ctx.num("slow_radius", 3), (int) ctx.num("slow_ticks", 80));
                TwoFx.bar(ctx.player(), "Page " + page + ": Frost Puddle", 0x9FE3FF);
            }
            default -> {
                TwoFx.effect(c, PotionEffectType.LEVITATION, 20, 0);
                TwoFx.p(c.getLocation().add(0, 1, 0), Particle.LARGE_SMOKE, 12, 0.3, 0.02);
                TwoFx.p(c.getLocation().add(0, 1, 0), Particle.WITCH, 12, 0.4, 0.05);
                TwoFx.sound(c.getLocation(), Sound.ENTITY_WITCH_CELEBRATE, 1f, 1.4f);
                TwoFx.sound(c.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.2f);
                String key = TwoFx.key(ctx);
                int half = ctx.ability().cooldown / 2;
                TwoFx.later(1, () -> TwoFx.setCooldown(c, key, Math.max(1, half)));
                TwoFx.bar(ctx.player(), "Page " + page + ": BACKFIRE! (smudged ink)", 0xFF7A7A);
            }
        }
        return true;
    }

    private static void frostPuddle(LivingEntity c, Location at, double radius, int ticks) {
        BlockDisplay ice = TwoFx.blockDisplay(at.clone().add(0, 0.03, 0), Material.PACKED_ICE.createBlockData(), new Vector3f(0.01f, 0.04f, 0.01f));
        TwoFx.morphCentered(ice, new Quaternionf().rotateY(0.4f), new Vector3f((float) radius * 1.6f, 0.04f, (float) radius * 1.6f), 6);
        TwoFx.sound(at, Sound.BLOCK_POWDER_SNOW_PLACE, 1.4f, 0.8f);
        TwoFx.sound(at, Sound.BLOCK_GLASS_PLACE, 0.8f, 1.6f);
        TwoFx.p(at.clone().add(0, 0.3, 0), Particle.SNOWFLAKE, 30, radius * 0.5, 0.05);
        TwoFx.loop(0, 4, t -> {
            if (t * 4 >= ticks || !at.isChunkLoaded() || !c.isValid()) return false;
            TwoFx.p(at.clone().add(0, 0.2, 0), Particle.SNOWFLAKE, 5, radius * 0.45, 0.05, radius * 0.45, 0.01);
            if (t % 5 == 0) {
                TwoFx.ringDust(at.clone().add(0, 0.1, 0), radius, FROST, 1f);
                for (LivingEntity v : TwoFx.near(c, at, radius)) {
                    TwoFx.effect(v, PotionEffectType.SLOWNESS, 25, 1);
                    TwoFx.p(v.getLocation().add(0, 0.2, 0), Particle.SNOWFLAKE, 3, 0.2, 0.02);
                }
            }
            return true;
        }, () -> {
            TwoFx.morphCentered(ice, new Quaternionf().rotateY(0.4f), new Vector3f(0.01f, 0.04f, 0.01f), 8);
            TwoFx.later(8, () -> TwoFx.kill(ice));
        });
    }

    // ================================================================== refraction

    private static boolean refraction(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 30);
        Location eye = c.getEyeLocation().add(0, -0.15, 0);
        Vector d = TwoFx.dir(ctx);
        World w = eye.getWorld();
        RayTraceResult br = w.rayTraceBlocks(eye, d, range, FluidCollisionMode.NEVER, true);
        double len = br == null ? range : br.getHitPosition().distance(eye.toVector());
        Location end = eye.clone().add(d.clone().multiply(len));
        Set<LivingEntity> hit = new HashSet<>();
        for (LivingEntity v : TwoFx.line(c, eye, d, len, 0.6)) {
            Damage.deal(c, v, ctx.num("damage", 10));
            hit.add(v);
            TwoFx.p(TwoFx.center(v), Particle.END_ROD, 6, 0.2, 0.08);
        }
        beam(eye, end, 0.45, PINK);
        TwoFx.flash(eye.clone().add(d.clone().multiply(0.8)), PINK);
        TwoFx.sound(eye, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f, 1.4f);
        TwoFx.sound(eye, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 1.8f);
        TwoFx.later(2, () -> TwoFx.line(eye, end, 1.0, l -> TwoFx.dust(l, Color.fromRGB(0xFFC2EC), 0.7f, 1, 0)));
        if (br == null || br.getHitBlockFace() == null) return true;
        Vector n = br.getHitBlockFace().getDirection();
        Vector refl = TwoFx.reflect(d, n);
        Location origin = end.clone().add(n.clone().multiply(0.15));
        int split = (int) Math.max(1, ctx.num("split", 3));
        double angle = ctx.num("split_angle", 30);
        double splitRange = ctx.num("split_range", 10);
        double splitDamage = ctx.num("split_damage", 6);
        Vector axis = Math.abs(n.getY()) > 0.5 ? n.clone() : new Vector(0, 1, 0);
        BlockDisplay prism = TwoFx.blockDisplay(origin, Material.AMETHYST_CLUSTER.createBlockData(), 0.01f);
        TwoFx.morphCentered(prism, new Quaternionf().rotateY(0.7f), new Vector3f(0.7f), 3);
        TwoFx.later(10, () -> {
            TwoFx.morphCentered(prism, new Quaternionf().rotateY(1.4f), new Vector3f(0.01f), 5);
            TwoFx.later(5, () -> TwoFx.kill(prism));
        });
        TwoFx.sound(origin, Sound.BLOCK_AMETHYST_CLUSTER_HIT, 1.4f, 1.2f);
        TwoFx.sound(origin, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.6f, 0.9f);
        TwoFx.p(origin, Particle.END_ROD, 14, 0.15, 0.12);
        for (int i = 0; i < split; i++) {
            double a = split == 1 ? 0 : -angle + 2 * angle * i / (split - 1);
            Vector v = refl.clone().rotateAroundAxis(axis, Math.toRadians(a)).normalize();
            if (v.dot(n) < 0.08) v.add(n.clone().multiply(0.25)).normalize();
            double sl = TwoFx.clear(origin, v, splitRange);
            Location se = origin.clone().add(v.clone().multiply(sl));
            beam(origin, se, 0.6, i % 2 == 0 ? ARCANE : PINK);
            for (LivingEntity t : TwoFx.line(c, origin, v, sl, 0.55)) {
                Damage.deal(c, t, splitDamage);
                TwoFx.p(TwoFx.center(t), Particle.END_ROD, 4, 0.15, 0.06);
            }
        }
        return true;
    }

    private static void beam(Location a, Location b, double step, Color color) {
        int[] k = {0};
        TwoFx.line(a, b, step, l -> {
            TwoFx.dust(l, color, 1.0f, 1, 0);
            if (k[0]++ % 3 == 0) TwoFx.p(l, Particle.END_ROD, 1, 0.01, 0);
        });
    }

    // ================================================================== riftshell_bastion

    private static boolean riftshell(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int turrets = (int) Math.max(1, Math.min(6, ctx.num("turrets", 3)));
        int duration = (int) ctx.num("duration", 200);
        int interval = (int) Math.max(5, ctx.num("interval", 30));
        double damage = ctx.num("damage", 4);
        double range = ctx.num("range", 12);
        Location base = c.getLocation();
        float yaw0 = base.getYaw();
        List<BlockDisplay> shells = new ArrayList<>();
        List<Location> spots = new ArrayList<>();
        for (int i = 0; i < turrets; i++) {
            double a = Math.toRadians(yaw0) + Math.PI * 2 * i / turrets;
            Location spot = TwoFx.ground(base.clone().add(Math.cos(a) * 2, 0.5, Math.sin(a) * 2));
            Location at = spot.clone().add(0, 0.42, 0);
            BlockDisplay s = TwoFx.blockDisplay(at, Material.PURPLE_SHULKER_BOX.createBlockData(), 0.01f);
            TwoFx.morphCentered(s, new Quaternionf().rotateY((float) -a), new Vector3f(0.8f), 6);
            shells.add(s);
            spots.add(at);
            TwoFx.p(spot.clone().add(0, 0.2, 0), Particle.REVERSE_PORTAL, 16, 0.3, 0.05);
        }
        TwoFx.sound(base, Sound.ENTITY_SHULKER_OPEN, 1.4f, 0.8f);
        TwoFx.sound(base, Sound.BLOCK_ENDER_CHEST_OPEN, 0.8f, 1.4f);
        TwoFx.loop(6, 1, t -> {
            if (t >= duration || !c.isValid() || c.isDead()) return false;
            for (int i = 0; i < shells.size(); i++) {
                BlockDisplay s = shells.get(i);
                if (!s.isValid()) continue;
                Location at = spots.get(i);
                if (t % 10 == 0) TwoFx.p(at.clone().add(0, 0.5, 0), Particle.END_ROD, 1, 0.1, 0.01);
                if ((t + i * interval / Math.max(1, shells.size())) % interval != 0) continue;
                LivingEntity target = null;
                for (LivingEntity v : TwoFx.near(c, at, range)) {
                    if (v.hasLineOfSight(s) || at.getWorld().rayTraceBlocks(at.clone().add(0, 0.5, 0),
                            TwoFx.center(v).toVector().subtract(at.toVector()).normalize(), at.distance(TwoFx.center(v)),
                            FluidCollisionMode.NEVER, true) == null) { target = v; break; }
                }
                if (target == null) continue;
                fireShell(c, s, at.clone().add(0, 0.6, 0), target, damage, range);
            }
            return true;
        }, () -> {
            for (BlockDisplay s : shells) {
                if (!s.isValid()) continue;
                TwoFx.morphCentered(s, new Quaternionf(), new Vector3f(0.01f), 8);
                TwoFx.later(8, () -> TwoFx.kill(s));
            }
            TwoFx.sound(base, Sound.ENTITY_SHULKER_CLOSE, 1.2f, 0.8f);
        });
        return true;
    }

    private static void fireShell(LivingEntity c, BlockDisplay shell, Location from, LivingEntity target, double damage, double range) {
        TwoFx.morphCentered(shell, new Quaternionf(), new Vector3f(0.8f, 1.0f, 0.8f), 2);
        TwoFx.later(4, () -> TwoFx.morphCentered(shell, new Quaternionf(), new Vector3f(0.8f), 4));
        TwoFx.sound(from, Sound.ENTITY_SHULKER_SHOOT, 1f, 1.1f);
        Vector d = TwoFx.center(target).toVector().subtract(from.toVector()).normalize().setY(0.5).normalize();
        new TwoMissile(c, from, d).speed(0.75).range(range + 8).radius(0.4).homing(target, 0.22)
                .trail(l -> {
                    TwoFx.dust(l, SHELL, 1.1f, 1, 0.02);
                    if (TwoFx.rnd().nextInt(2) == 0) TwoFx.p(l, Particle.END_ROD, 1, 0.02, 0);
                })
                .impact((at, hit, face) -> {
                    TwoFx.p(at, Particle.REVERSE_PORTAL, 10, 0.2, 0.05);
                    TwoFx.sound(at, Sound.ENTITY_SHULKER_BULLET_HIT, 1f, 1f);
                    if (hit != null) Damage.deal(c, hit, damage);
                }).launch();
    }

    // ================================================================== silent_script

    private static final String[] GLYPHS = {"ᚦ", "ᛉ", "ᛞ", "ᚹ", "ᛜ", "ᛟ"};

    private static final class Script {
        final List<TextDisplay> glyphs = new ArrayList<>();
        final Set<UUID> hit = new HashSet<>();
        boolean done;

        void end() {
            done = true;
            for (TextDisplay g : glyphs) TwoFx.kill(g);
        }
    }

    private static final Map<UUID, Deque<Script>> LINES = new HashMap<>();

    private static boolean silentScript(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double length = ctx.num("length", 3);
        int duration = (int) ctx.num("duration", 100);
        double damage = ctx.num("damage", 8);
        int blind = (int) ctx.num("blind_ticks", 40);
        int max = (int) Math.max(1, ctx.num("max_lines", 2));
        Vector f = TwoFx.flat(ctx);
        Vector side = TwoFx.yaw(f, 90);
        Location mid = c.getLocation().add(0, c.getHeight() * 0.65, 0).add(f.clone().multiply(2));
        Location a = mid.clone().subtract(side.clone().multiply(length / 2));
        Location b = mid.clone().add(side.clone().multiply(length / 2));
        Deque<Script> mine = LINES.computeIfAbsent(c.getUniqueId(), u -> new ArrayDeque<>());
        while (mine.size() >= max) mine.pollFirst().end();
        Script s = new Script();
        mine.addLast(s);
        TwoFx.sound(mid, Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.6f);
        TwoFx.sound(mid, Sound.BLOCK_SCULK_SENSOR_CLICKING, 0.8f, 1.4f);
        Vector unit = side.clone();
        TwoFx.loop(0, 1, t -> {
            if (s.done || t >= duration + 20 || !mid.isChunkLoaded()) return false;
            if (t < 20) {
                double prog = (t + 1) / 20.0;
                TwoFx.dust(a.clone().add(unit.clone().multiply(length * prog)), INK, 1.2f, 2, 0.03);
                TwoFx.p(a.clone().add(unit.clone().multiply(length * prog)), Particle.ENCHANT, 3, 0.05, 0.3);
                if (t % 7 == 0 && s.glyphs.size() < 3) {
                    int i = s.glyphs.size();
                    Location gl = a.clone().add(unit.clone().multiply(length * (i + 0.5) / 3));
                    TextDisplay g = TwoFx.textDisplay(gl, Component.text(GLYPHS[TwoFx.rnd().nextInt(GLYPHS.length)], TextColor.color(0x3A1A5A)), 0.01f);
                    g.setGlowing(false);
                    TwoFx.morph(g, new Vector3f(), new Quaternionf(), new Vector3f(1.6f), 4);
                    s.glyphs.add(g);
                    TwoFx.sound(gl, Sound.ENTITY_EVOKER_PREPARE_ATTACK, 0.35f, 1.8f);
                }
            } else if (t % 5 == 0) {
                TwoFx.line(a, b, 0.4, l -> TwoFx.dust(l, INK, 0.8f, 1, 0));
                TwoFx.p(mid, Particle.ENCHANT, 2, length * 0.3, 0.1);
            }
            double reach = t < 20 ? length * (t + 1) / 20.0 : length;
            for (LivingEntity v : TwoFx.near(c, mid, length / 2 + 2)) {
                if (s.hit.contains(v.getUniqueId())) continue;
                BoundingBox box = v.getBoundingBox().expand(0.15);
                if (box.rayTrace(a.toVector(), unit, reach) == null) continue;
                s.hit.add(v.getUniqueId());
                Damage.deal(c, v, damage);
                TwoFx.effect(v, PotionEffectType.BLINDNESS, blind, 0);
                Location at = TwoFx.center(v);
                TwoFx.p(at, Particle.SQUID_INK, 12, 0.3, 0.05);
                TwoFx.p(at, Particle.SWEEP_ATTACK, 1, 0, 0);
                TwoFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.5f, 1.6f);
                TwoFx.sound(at, Sound.ENTITY_EVOKER_CAST_SPELL, 0.4f, 0.6f);
            }
            return true;
        }, () -> {
            for (TextDisplay g : s.glyphs) {
                if (!g.isValid()) continue;
                TwoFx.morph(g, new Vector3f(0, 0.4f, 0), new Quaternionf(), new Vector3f(0.01f), 8);
                TwoFx.later(8, () -> TwoFx.kill(g));
            }
            s.done = true;
            Deque<Script> l = LINES.get(c.getUniqueId());
            if (l != null) l.remove(s);
        });
        return true;
    }

    // ================================================================== stormanchor

    private static boolean stormanchor(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location target = TwoFx.ground(TwoFx.aim(ctx, ctx.num("range", 16)));
        int duration = (int) ctx.num("duration", 160);
        int interval = (int) Math.max(4, ctx.num("interval", 20));
        double radius = ctx.num("radius", 6);
        double damage = ctx.num("damage", 6);
        World w = target.getWorld();
        Location rodAt = target.clone().add(0, 0.6, 0);
        BlockDisplay rod = TwoFx.blockDisplay(rodAt.clone().add(0, 8, 0), Material.LIGHTNING_ROD.createBlockData(), 1.2f);
        rod.setTeleportDuration(4);
        BlockDisplay base = TwoFx.blockDisplay(target.clone().add(0, 0.08, 0), Material.WAXED_CHISELED_COPPER.createBlockData(), new Vector3f(0.01f, 0.16f, 0.01f));
        TwoFx.later(1, () -> rod.teleport(rodAt));
        TwoFx.later(5, () -> {
            TwoFx.morphCentered(base, new Quaternionf().rotateY(0.785f), new Vector3f(0.8f, 0.16f, 0.8f), 4);
            TwoFx.sound(target, Sound.BLOCK_COPPER_PLACE, 1.4f, 0.7f);
            TwoFx.sound(target, Sound.ITEM_TRIDENT_THUNDER, 0.5f, 1.4f);
            TwoFx.p(target.clone().add(0, 0.2, 0), Particle.ELECTRIC_SPARK, 30, 0.6, 0.3);
            TwoFx.block(target.clone().add(0, 0.2, 0), TwoFx.groundData(target), 16, 0.4);
        });
        Location tip = rodAt.clone().add(0, 0.7, 0);
        TwoFx.loop(6, 2, t -> {
            if (t * 2 >= duration || !c.isValid() || !target.isChunkLoaded()) return false;
            if (t % 2 == 0) TwoFx.p(tip, Particle.ELECTRIC_SPARK, 2, 0.1, 0.05);
            if (t % 10 == 0) TwoFx.ringDust(target.clone().add(0, 0.15, 0), radius, STORM, 0.9f);
            if ((t * 2) % interval != 0) return true;
            List<LivingEntity> foes = TwoFx.near(c, target, radius);
            if (foes.isEmpty()) return true;
            LivingEntity v = foes.get(TwoFx.rnd().nextInt(foes.size()));
            w.strikeLightningEffect(v.getLocation());
            Damage.deal(c, v, damage);
            TwoFx.arc(tip, TwoFx.center(v), STORM, 1.0f);
            TwoFx.flash(tip, STORM);
            return true;
        }, () -> {
            TwoFx.morphCentered(rod, new Quaternionf(), new Vector3f(0.01f), 6);
            TwoFx.morphCentered(base, new Quaternionf(), new Vector3f(0.01f), 6);
            TwoFx.later(6, () -> { TwoFx.kill(rod); TwoFx.kill(base); });
            TwoFx.sound(target, Sound.BLOCK_COPPER_BREAK, 1f, 0.8f);
        });
        return true;
    }

    // ================================================================== thunderhowl

    private static boolean thunderhowl(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int windup = (int) Math.max(1, ctx.num("windup", 30));
        int strikes = (int) Math.max(1, ctx.num("strikes", 8));
        double ring = ctx.num("ring_radius", 6);
        double damage = ctx.num("damage", 8);
        double finalDamage = ctx.num("final_damage", 16);
        TwoFx.effect(c, PotionEffectType.SLOWNESS, windup, 3);
        // 26.x has no howl sample: a long whine pitched down over a deep growl reads as one
        TwoFx.sound(c.getLocation(), Sound.ENTITY_WOLF_BIG_WHINE, 1.8f, 0.5f);
        TwoFx.sound(c.getLocation(), Sound.ENTITY_WOLF_BIG_GROWL, 1.2f, 0.6f);
        TwoFx.later(10, () -> { if (c.isValid()) TwoFx.sound(c.getLocation(), Sound.ENTITY_WOLF_BIG_WHINE, 1.6f, 0.62f); });
        TwoFx.sound(c.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.4f, 0.5f);
        double yaw0 = Math.toRadians(c.getLocation().getYaw());
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || t >= windup) return false;
            Location at = c.getLocation();
            double a = t * 0.5;
            for (int k = 0; k < 3; k++) {
                double ang = a + k * Math.PI * 2 / 3;
                TwoFx.p(at.clone().add(Math.cos(ang) * 0.9, (t % 10) * 0.22, Math.sin(ang) * 0.9), Particle.ELECTRIC_SPARK, 1, 0, 0);
            }
            if (t % 3 == 0) {
                TwoFx.p(at.clone().add(0, 5, 0), Particle.CLOUD, 4, ring * 0.5, 0.2, ring * 0.5, 0);
                TwoFx.dust(at.clone().add(0, 5, 0), Color.fromRGB(0x3A4050), 2.4f, 5, ring * 0.4);
            }
            if (t % 5 == 0) {
                for (int i = 0; i < strikes; i++) {
                    double ang = yaw0 + Math.PI * 2 * i / strikes;
                    TwoFx.dust(TwoFx.ground(at.clone().add(Math.cos(ang) * ring, 0.5, Math.sin(ang) * ring)).add(0, 0.15, 0), Color.fromRGB(0xFFF07A), 1.6f, 2, 0.15);
                }
            }
            return true;
        }, () -> {
            if (!c.isValid() || c.isDead()) return;
            Location centre = c.getLocation();
            World w = centre.getWorld();
            for (int i = 0; i < strikes; i++) {
                double ang = yaw0 + Math.PI * 2 * i / strikes;
                TwoFx.later(i * 2L, () -> {
                    Location at = TwoFx.ground(centre.clone().add(Math.cos(ang) * ring, 0.5, Math.sin(ang) * ring));
                    w.strikeLightningEffect(at);
                    TwoFx.p(at.clone().add(0, 0.2, 0), Particle.ELECTRIC_SPARK, 12, 0.4, 0.2);
                    if (!c.isValid()) return;
                    for (LivingEntity v : TwoFx.near(c, at, 1.5)) Damage.deal(c, v, damage);
                });
            }
            Location finalAt = TwoFx.ground(TwoFx.aim(ctx, 32));
            TwoFx.loop(0, 2, t -> {
                if (t * 2 >= strikes * 2 + 6) return false;
                TwoFx.ringDust(finalAt.clone().add(0, 0.15, 0), 2, Color.fromRGB(0xFFF07A), 1.3f);
                return true;
            }, () -> {
                w.strikeLightningEffect(finalAt);
                w.strikeLightningEffect(finalAt.clone().add(0.3, 0, -0.3));
                TwoFx.p(finalAt, Particle.EXPLOSION, 2, 0.3, 0);
                TwoFx.flash(finalAt.clone().add(0, 1, 0), STORM);
                TwoFx.p(finalAt.clone().add(0, 0.3, 0), Particle.ELECTRIC_SPARK, 40, 0.8, 0.4);
                TwoFx.sound(finalAt, Sound.ENTITY_WOLF_GROWL, 1.2f, 0.5f);
                if (!c.isValid()) return;
                for (LivingEntity v : TwoFx.near(c, finalAt, 2)) {
                    Damage.deal(c, v, finalDamage);
                    Damage.knock(v, finalAt, 0.6, 0.4);
                }
            });
        });
        return true;
    }

    // ================================================================== threat_analysis

    /** victim uuid -> (caster uuid -> until tick) */
    private static final Map<UUID, Map<UUID, Long>> VULN = new HashMap<>();
    private static final Map<UUID, EntityType> SCAN_TYPE = new HashMap<>();

    private static boolean threatAnalysis(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double cone = ctx.num("cone", 30);
        double range = ctx.num("range", 24);
        int glow = (int) ctx.num("glow_ticks", 200);
        Location eye = c.getEyeLocation();
        Vector look = TwoFx.dir(ctx);
        Vector flat = TwoFx.flat(ctx);
        TwoFx.sound(eye, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.8f);
        TwoFx.loop(0, 1, t -> {
            if (t >= 8) return false;
            double r = range * (t + 1) / 8.0;
            for (int k = -5; k <= 5; k++) {
                Vector v = look.clone().rotateAroundY(Math.toRadians(cone / 2 * k / 5.0));
                Location p = eye.clone().add(v.multiply(r));
                if (k % 2 == 0) TwoFx.p(p, Particle.END_ROD, 1, 0, 0);
                TwoFx.dust(p, CYAN, 0.9f, 1, 0);
            }
            if (t % 2 == 0) TwoFx.sound(eye, Sound.BLOCK_NOTE_BLOCK_BIT, 0.6f, 1.0f + t * 0.12f);
            return true;
        }, null);
        List<LivingEntity> found = new ArrayList<>();
        for (LivingEntity v : TwoFx.near(c, eye, range)) {
            Vector to = TwoFx.center(v).toVector().subtract(eye.toVector());
            double len = to.length();
            if (len < 0.1) continue;
            double slack = Math.toDegrees(Math.atan2(v.getWidth() / 2, len));
            if (Math.toDegrees(to.normalize().angle(look)) <= cone / 2 + slack) found.add(v);
        }
        long until = TwoFx.now() + glow;
        Player p = ctx.player();
        for (int i = 0; i < found.size(); i++) {
            LivingEntity v = found.get(i);
            VULN.computeIfAbsent(v.getUniqueId(), u -> new HashMap<>()).put(c.getUniqueId(), until);
            int delay = (int) Math.min(8, v.getLocation().distance(eye) / range * 8);
            TwoFx.later(delay, () -> {
                if (!v.isValid()) return;
                if (p != null) TwoGlow.mark(List.of(p), v, glow, CYAN);
                TwoFx.p(TwoFx.center(v), Particle.END_ROD, 6, 0.3, 0.04);
                TwoFx.sound(v.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.5f, 2f);
            });
            if (p != null && i < 8) label(p, v, glow);
        }
        if (!found.isEmpty()) SCAN_TYPE.put(c.getUniqueId(), found.getFirst().getType());
        if (p != null) {
            String weak = found.isEmpty() ? "nothing" : name(found.getFirst());
            TwoFx.bar(p, "▣ Scanned " + found.size() + " · weakness logged: " + weak, 0x3FE6FF);
        }
        return true;
    }

    private static String name(LivingEntity e) {
        if (e instanceof Player pl) return pl.getName();
        return ItemModule.cap(e.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '));
    }

    /** A private readout above a scanned foe (only the scanner sees it). */
    private static void label(Player p, LivingEntity v, int ticks) {
        TextDisplay t = TwoFx.textDisplay(v.getLocation().add(0, v.getHeight() + 0.5, 0), Component.empty(), 0.6f);
        t.setVisibleByDefault(false);
        t.setTransformation(new org.bukkit.util.Transformation(new Vector3f(0, 0.6f, 0), new Quaternionf(), new Vector3f(0.6f), new Quaternionf()));
        v.addPassenger(t);
        p.showEntity(Eventyr.get(), t);
        TwoFx.loop(0, 10, i -> {
            if (i * 10 >= ticks || !v.isValid() || v.isDead() || !t.isValid() || t.getVehicle() == null || !p.isOnline()) return false;
            t.text(Component.text("▣ " + name(v) + "  ", TextColor.color(0x3FE6FF))
                    .append(Component.text(String.format(Locale.ROOT, "%.0f/%.0f", v.getHealth(), TwoFx.maxHealth(v)), TextColor.color(0xFF7A7A))));
            return true;
        }, () -> TwoFx.kill(t));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onScannedHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity v)) return;
        LivingEntity src = TwoFx.source(e.getDamager());
        if (src == null) return;
        Map<UUID, Long> by = VULN.get(v.getUniqueId());
        if (by != null) {
            Long until = by.get(src.getUniqueId());
            if (until != null && until >= TwoFx.now()) {
                e.setDamage(e.getDamage() * (1 + TwoFx.param("threat_analysis", "vulnerability", 0.2)));
            } else if (until != null) {
                by.remove(src.getUniqueId());
                if (by.isEmpty()) VULN.remove(v.getUniqueId());
            }
        }
        if (Damage.isAbilityDamage() && v.getType() == SCAN_TYPE.get(src.getUniqueId()) && TwoFx.wields(src, "threat_analysis")) {
            e.setDamage(e.getDamage() * (1 + TwoFx.param("threat_analysis", "type_bonus", 0.3)));
            TwoFx.p(TwoFx.center(v), Particle.END_ROD, 3, 0.2, 0.05);
        }
    }

    // ================================================================== wailing_harvest

    private static final Map<UUID, Deque<Long>> SOULS = new HashMap<>();
    private static final Set<UUID> ORBITING = new HashSet<>();

    private static boolean wailingHarvest(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        int max = (int) Math.max(1, ctx.num("max_souls", 5));
        long life = (long) ctx.num("soul_ticks", 600);
        Deque<Long> souls = SOULS.computeIfAbsent(p.getUniqueId(), u -> new ArrayDeque<>());
        while (souls.size() >= max) souls.pollFirst();
        souls.addLast(TwoFx.now() + life);
        if (ctx.target() != null) TwoFx.trail(TwoFx.center(ctx.target()), TwoFx.center(p), SOULC, 12);
        TwoFx.sound(p.getLocation(), Sound.ENTITY_GHAST_AMBIENT, 0.3f, 0.6f);
        TwoFx.sound(p.getLocation(), Sound.PARTICLE_SOUL_ESCAPE, 1.4f, 0.8f);
        TwoFx.bar(p, "Souls " + "●".repeat(souls.size()) + "○".repeat(Math.max(0, max - souls.size())), 0x5FF0E6);
        if (ORBITING.add(p.getUniqueId())) {
            TwoFx.loop(0, 3, t -> {
                Deque<Long> s = SOULS.get(p.getUniqueId());
                if (s == null || !p.isOnline() || p.isDead()) return false;
                long now = TwoFx.now();
                while (!s.isEmpty() && s.peekFirst() < now) s.pollFirst();
                if (s.isEmpty()) return false;
                Location c = p.getLocation().add(0, 1.1, 0);
                int n = s.size();
                double a = t * 0.35;
                for (int i = 0; i < n; i++) {
                    double ang = a + Math.PI * 2 * i / n;
                    TwoFx.p(c.clone().add(Math.cos(ang) * 0.9, Math.sin(ang * 2) * 0.15, Math.sin(ang) * 0.9), Particle.SOUL, 1, 0, 0);
                }
                return true;
            }, () -> ORBITING.remove(p.getUniqueId()));
        }
        return true;
    }

    /** The tome's next homing volley carries one extra soul missile per stored soul. */
    private static void soulVolley(AbilityContext ctx) {
        if (!"homing_missiles".equals(ctx.ability().id) || ctx.def() == null || !(ctx.caster() instanceof Player p)) return;
        if (!ctx.def().id.equals(TwoFx.itemOf("wailing_harvest"))) return;
        Deque<Long> souls = SOULS.get(p.getUniqueId());
        if (souls == null) return;
        long now = TwoFx.now();
        while (!souls.isEmpty() && souls.peekFirst() < now) souls.pollFirst();
        int n = souls.size();
        if (n == 0) return;
        souls.clear();
        double dmg = TwoFx.param("wailing_harvest", "extra_damage", 7);
        List<LivingEntity> foes = TwoFx.near(p, p.getLocation(), 28);
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        TwoFx.sound(eye, Sound.ENTITY_VEX_CHARGE, 1f, 0.6f);
        TwoFx.sound(eye, Sound.PARTICLE_SOUL_ESCAPE, 2f, 0.6f);
        for (int i = 0; i < n; i++) {
            LivingEntity target = foes.isEmpty() ? null : foes.get(i % foes.size());
            double ang = Math.PI * 2 * i / n;
            Vector up = new Vector(Math.cos(ang) * 0.4, 0.5 + Math.sin(ang) * 0.3, Math.sin(ang) * 0.4);
            Vector d = look.clone().add(up).normalize();
            int delay = i * 3;
            TwoFx.later(delay, () -> {
                if (!p.isOnline()) return;
                Location from = p.getEyeLocation().add(look.clone().multiply(0.5));
                TwoMissile m = new TwoMissile(p, from, d).speed(0.9).range(32).radius(0.45)
                        .trail(l -> {
                            TwoFx.p(l, Particle.SOUL_FIRE_FLAME, 1, 0.02, 0.01);
                            if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(l, Particle.SOUL, 1, 0.05, 0.01);
                        })
                        .impact((at, hit, face) -> {
                            TwoFx.p(at, Particle.SCULK_SOUL, 6, 0.2, 0.05);
                            if (hit != null) {
                                Damage.deal(p, hit, dmg);
                                TwoFx.sound(at, Sound.ENTITY_VEX_HURT, 0.7f, 0.6f);
                            }
                        });
                if (target != null && target.isValid()) m.homing(target, 0.18);
                m.launch();
            });
        }
        TwoFx.bar(p, "The souls wail: +" + n + " missiles", 0x5FF0E6);
    }

    // ================================================================== shadow_turned_back

    private record Snap(Location at, double health, long tick) {}

    private record Hit(LivingEntity attacker, Location at, double damage, long tick) {}

    private static final Map<UUID, Deque<Snap>> HISTORY = new HashMap<>();
    private static final Map<UUID, List<Hit>> ATTACKS = new HashMap<>();

    private static boolean carriesSundial(Player p) {
        String id = TwoFx.itemOf("shadow_turned_back");
        if (id.equals(ItemModule.idOf(p.getInventory().getItemInOffHand()))) return true;
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s != null && id.equals(ItemModule.idOf(s))) return true;
        }
        return false;
    }

    private static void startRecorder() {
        TwoFx.loop(20, 5, t -> {
            long now = TwoFx.now();
            long keep = (long) (TwoFx.param("shadow_turned_back", "seconds", 4) * 20) + 10;
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead() || !carriesSundial(p)) {
                    HISTORY.remove(p.getUniqueId());
                    ATTACKS.remove(p.getUniqueId());
                    continue;
                }
                Deque<Snap> h = HISTORY.computeIfAbsent(p.getUniqueId(), u -> new ArrayDeque<>());
                Snap last = h.peekLast();
                if (last != null && !last.at().getWorld().equals(p.getWorld())) h.clear();
                h.addLast(new Snap(p.getLocation().clone(), p.getHealth(), now));
                while (!h.isEmpty() && h.peekFirst().tick() < now - keep) h.pollFirst();
                List<Hit> a = ATTACKS.get(p.getUniqueId());
                if (a != null) a.removeIf(x -> x.tick() < now - keep);
            }
            return true;
        }, null);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRecordHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player p) || !HISTORY.containsKey(p.getUniqueId())) return;
        LivingEntity src = TwoFx.source(e.getDamager());
        if (src == null || src.equals(p) || e.getFinalDamage() <= 0) return;
        ATTACKS.computeIfAbsent(p.getUniqueId(), u -> new ArrayList<>())
                .add(new Hit(src, src.getLocation().clone(), e.getFinalDamage(), TwoFx.now()));
    }

    private static boolean rewind(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        Deque<Snap> h = HISTORY.get(p.getUniqueId());
        long window = (long) (ctx.num("seconds", 4) * 20);
        long now = TwoFx.now();
        if (h == null || h.size() < 2) {
            TwoFx.bar(p, "The sundial has no shadow to return to yet", 0xE0C080);
            return false;
        }
        List<Snap> path = new ArrayList<>();
        for (Snap s : h) if (s.tick() >= now - window - 3 && s.at().getWorld().equals(p.getWorld())) path.add(s);
        if (path.isEmpty()) return false;
        Snap target = path.getFirst();
        List<Hit> hits = new ArrayList<>(ATTACKS.getOrDefault(p.getUniqueId(), List.of()));
        hits.removeIf(x -> x.tick() < now - window);
        HISTORY.remove(p.getUniqueId());
        ATTACKS.remove(p.getUniqueId());
        double reflect = ctx.num("reflect_percent", 1.0);
        UUID id = p.getUniqueId();
        TwoFx.INVULN.add(id);
        int steps = Math.min(10, path.size());
        TwoFx.sound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1.6f);
        TwoFx.title(p, "", 0, "↺  the shadow turns back  ↺", 0xE0C080, 0, 14, 8);
        TwoFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead() || t >= steps) return false;
            int idx = path.size() - 1 - (int) Math.round((t + 1) * (path.size() - 1) / (double) steps);
            Snap s = path.get(Math.max(0, idx));
            Location to = s.at().clone();
            to.setYaw(p.getLocation().getYaw());
            to.setPitch(p.getLocation().getPitch());
            Location from = p.getLocation().add(0, 1, 0);
            TwoFx.p(from, Particle.REVERSE_PORTAL, 12, 0.3, 0.6, 0.3, 0.02);
            TwoFx.dust(from, Color.fromRGB(0xE0C080), 1.2f, 4, 0.3);
            p.teleport(to);
            p.setFallDistance(0);
            TwoFx.sound(to, Sound.BLOCK_COMPARATOR_CLICK, 1f, t % 2 == 0 ? 1.6f : 1.2f);
            return true;
        }, () -> {
            TwoFx.INVULN.remove(id);
            if (!p.isOnline() || p.isDead()) return;
            Location home = target.at().clone();
            home.setYaw(p.getLocation().getYaw());
            home.setPitch(p.getLocation().getPitch());
            p.teleport(home);
            p.setFallDistance(0);
            p.setHealth(Math.min(TwoFx.maxHealth(p), Math.max(p.getHealth(), target.health())));
            TwoFx.p(home.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 40, 0.3, 0.6, 0.3, 0.08);
            TwoFx.flash(home.clone().add(0, 1, 0), Color.fromRGB(0xE0C080));
            TwoFx.sound(home, Sound.BLOCK_BELL_RESONATE, 1f, 1.4f);
            Map<LivingEntity, Hit> first = new LinkedHashMap<>();
            Map<LivingEntity, Double> total = new HashMap<>();
            for (Hit x : hits) {
                first.putIfAbsent(x.attacker(), x);
                total.merge(x.attacker(), x.damage(), Double::sum);
            }
            for (Map.Entry<LivingEntity, Hit> en : first.entrySet()) {
                LivingEntity a = en.getKey();
                if (!a.isValid() || a.isDead() || TwoFx.isBoss(a) || !TwoFx.foe(p, a)) continue;
                Location back = en.getValue().at();
                if (!back.getWorld().equals(a.getWorld())) continue;
                Location now2 = a.getLocation();
                TwoFx.trail(TwoFx.center(a), back.clone().add(0, 1, 0), Color.fromRGB(0xE0C080), 6);
                TwoFx.p(now2.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 16, 0.3, 0.05);
                back.setYaw(now2.getYaw());
                back.setPitch(now2.getPitch());
                a.teleport(back);
                Damage.deal(p, a, total.getOrDefault(a, 0.0) * reflect);
                TwoFx.p(TwoFx.center(a), Particle.DAMAGE_INDICATOR, 4, 0.2, 0.05);
                TwoFx.sound(back, Sound.BLOCK_COMPARATOR_CLICK, 1f, 0.6f);
            }
        });
        return true;
    }

    // ================================================================== rime_wall

    private static boolean rimeWall(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int width = (int) Math.max(1, Math.min(9, ctx.num("width", 5)));
        int height = (int) Math.max(1, Math.min(5, ctx.num("height", 3)));
        double distance = ctx.num("distance", 3);
        int freeze = (int) ctx.num("freeze_ticks", 40);
        int duration = (int) ctx.num("duration", 100);
        Vector f = TwoFx.flat(ctx);
        Vector side = TwoFx.yaw(f, 90);
        Location centre = c.getLocation().add(f.clone().multiply(distance));
        List<Location> columns = new ArrayList<>();
        for (int i = 0; i < width; i++) {
            double off = i - (width - 1) / 2.0;
            columns.add(TwoFx.ground(centre.clone().add(side.clone().multiply(off)).add(0, 1, 0)));
        }
        List<Block> placed = new ArrayList<>();
        Set<LivingEntity> frozen = new HashSet<>();
        TwoFx.sound(centre, Sound.BLOCK_POWDER_SNOW_PLACE, 1.4f, 0.7f);
        TwoFx.loop(0, 2, row -> {
            if (row >= height) return false;
            for (Location col : columns) {
                Block b = col.getWorld().getBlockAt(col.getBlockX(), col.getBlockY() + row, col.getBlockZ());
                if (occupied(b)) continue;
                if (TwoBlocks.place(b, Material.PACKED_ICE.createBlockData())) {
                    placed.add(b);
                    TwoFx.p(b.getLocation().add(0.5, 0.5, 0.5), Particle.SNOWFLAKE, 3, 0.3, 0.02);
                }
            }
            TwoFx.sound(centre.clone().add(0, row, 0), Sound.BLOCK_GLASS_PLACE, 1.2f, 0.8f + row * 0.2f);
            return true;
        }, () -> {
            for (Block b : placed) {
                Location bc = b.getLocation().add(0.5, 0.5, 0.5);
                for (LivingEntity v : TwoFx.near(c, bc, 1.6)) {
                    if (!frozen.add(v)) continue;
                    TwoFx.effect(v, PotionEffectType.SLOWNESS, freeze, 254);
                    v.setFreezeTicks(Math.max(v.getFreezeTicks(), 140 + freeze));
                    if (!TwoFx.isBoss(v)) TwoHold.hold(v, freeze);
                    TwoFx.p(TwoFx.center(v), Particle.SNOWFLAKE, 20, 0.4, 0.05);
                    TwoFx.block(TwoFx.center(v), Material.ICE.createBlockData(), 12, 0.3);
                    TwoFx.sound(v.getLocation(), Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 0.8f);
                }
            }
            TwoFx.p(centre.clone().add(0, height / 2.0, 0), Particle.SNOWFLAKE, 40, width * 0.35, height * 0.3, width * 0.35, 0.05);
            TwoFx.later(duration, () -> {
                for (Block b : placed) {
                    if (!TwoBlocks.is(b)) continue;
                    TwoBlocks.restore(b);
                    b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 8, 0.3, 0.3, 0.3, 0, Material.PACKED_ICE.createBlockData());
                }
                TwoFx.sound(centre, Sound.BLOCK_GLASS_BREAK, 1f, 1.2f);
            });
        });
        return true;
    }

    /** True if a living entity's hitbox overlaps the block (ice never spawns inside anyone). */
    private static boolean occupied(Block b) {
        BoundingBox box = BoundingBox.of(b);
        for (var e : b.getWorld().getNearbyEntities(box)) if (e instanceof LivingEntity) return true;
        return false;
    }
}
