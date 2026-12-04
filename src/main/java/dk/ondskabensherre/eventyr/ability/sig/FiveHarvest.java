package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Signatures of the "insane axes and hoes" wave: returning_storm (thrown storm axe), rime_fissure (line of ice spikes),
 * endless_sentence (kills reset the axe's skills), season_of_plenty and last_sheaf (area till, ripe-crop harvest with
 * replant, bonemeal pulse) and heartwood_covenant (felled logs to the pack or kiln, natural canopy cleared, sapling
 * replanted). Farming only touches dirt/grass, fully grown crops and decaying leaves inside the radius.
 * Shares timers, temp entities and cleanup with TwoFx.
 */
public final class FiveHarvest implements Listener {

    private static final Color STORM = Color.fromRGB(0x8FD8FF);
    private static final Color VOLT = Color.fromRGB(0xE8F6FF);
    private static final Color RIME = Color.fromRGB(0xBFEFFF);
    private static final Color GLACIER = Color.fromRGB(0x5FA8E8);
    private static final Color VOIDP = Color.fromRGB(0x5A1E8C);
    private static final Color BLOOD = Color.fromRGB(0x9E0F1E);
    private static final Color LEAF = Color.fromRGB(0x6FCF4A);
    private static final Color WHEAT = Color.fromRGB(0xE8C860);
    private static final Color MOON = Color.fromRGB(0xD8D0FF);
    private static final Color BARK = Color.fromRGB(0x8A5A2E);

    private static final NamespacedKey KILN = Keys.key("heartwood_kiln");
    private static final String FELLER = "heartwood_feller";

    /** Players with a storm axe in the air. */
    private static final Set<UUID> THROWN = new HashSet<>();
    /** Bonemeal pulse: uuid -> tick the next pulse is allowed. */
    private static final Map<UUID, Long> PULSE = new HashMap<>();
    /** Heartwood: uuid -> catch window {stump x, y, z, expiry tick}; felled drops go to the pack while it lasts. */
    private static final Map<UUID, long[]> CATCH = new HashMap<>();

    private static final Map<Material, Material> SEED = Map.of(
            Material.WHEAT, Material.WHEAT_SEEDS, Material.CARROTS, Material.CARROT, Material.POTATOES, Material.POTATO,
            Material.BEETROOTS, Material.BEETROOT_SEEDS, Material.NETHER_WART, Material.NETHER_WART, Material.COCOA, Material.COCOA_BEANS);
    private static final List<Material> SOWABLE = List.of(Material.WHEAT_SEEDS, Material.CARROT, Material.POTATO, Material.BEETROOT_SEEDS);
    private static final Map<Material, Material> PLANT_OF = Map.of(
            Material.WHEAT_SEEDS, Material.WHEAT, Material.CARROT, Material.CARROTS, Material.POTATO, Material.POTATOES,
            Material.BEETROOT_SEEDS, Material.BEETROOTS);
    private static final Set<Material> GROWABLE = Set.of(Material.WHEAT, Material.CARROTS, Material.POTATOES, Material.BEETROOTS,
            Material.MELON_STEM, Material.PUMPKIN_STEM, Material.SWEET_BERRY_BUSH, Material.COCOA, Material.TORCHFLOWER_CROP,
            Material.PITCHER_CROP);

    public static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new FiveHarvest(), Eventyr.get());
        TwoFx.onShutdown(() -> { THROWN.clear(); PULSE.clear(); CATCH.clear(); });
        m.registerSignature("returning_storm", FiveHarvest::returningStorm);
        m.registerSignature("rime_fissure", FiveHarvest::rimeFissure);
        m.registerSignature("endless_sentence", FiveHarvest::endlessSentence);
        m.registerSignature("season_of_plenty", ctx -> harvest(ctx, false));
        m.registerSignature("last_sheaf", ctx -> harvest(ctx, true));
        m.registerSignature("heartwood_covenant", FiveHarvest::heartwood);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        PULSE.remove(id);
        CATCH.remove(id);
    }

    // ================================================================== returning_storm

    /** The axe leaves the hand spinning flat, cuts everything on the way out, calls lightning at the apex and comes home. */
    private static boolean returningStorm(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        UUID id = c.getUniqueId();
        if (THROWN.contains(id)) return false;
        double range = ctx.num("range", 18), dmg = ctx.num("damage", 10);
        double apexDmg = ctx.num("apex_damage", 12), apexR = ctx.num("apex_radius", 3.5), speed = ctx.num("speed", 1.3);
        String itemId = ctx.def() != null ? ctx.def().id : "thundercleft";
        Vector dir = TwoFx.dir(ctx);
        THROWN.add(id);
        TwoFx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 0.8f, 1.5f);
        TwoFx.sound(c.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.5f, 1.9f);
        // windup: sparks gather in the hand
        TwoFx.loop(0, 1, i -> {
            if (!c.isValid()) return false;
            Location hand = c.getEyeLocation().add(dir.clone().multiply(0.7)).subtract(0, 0.4, 0);
            TwoFx.ring(hand, 0.9 - i * 0.2, 6, l -> TwoFx.dust(l, i % 2 == 0 ? STORM : VOLT, 0.9f, 1, 0));
            TwoFx.p(hand, Particle.ELECTRIC_SPARK, 4, 0.15, 0.05);
            return i < 3;
        }, () -> throwAxe(c, itemId, dir, range, dmg, apexDmg, apexR, speed));
        return true;
    }

    private static void throwAxe(LivingEntity c, String itemId, Vector dir, double range, double dmg, double apexDmg, double apexR, double speed) {
        if (!c.isValid()) { THROWN.remove(c.getUniqueId()); return; }
        Location pos = c.getEyeLocation().add(dir.clone().multiply(0.8)).subtract(0, 0.3, 0);
        pos.setYaw(0);
        pos.setPitch(0);
        ItemDisplay d = TwoFx.itemDisplay(pos, TwoFx.itemModel(itemId), 1.7f);
        Vector3f scale = new Vector3f(1.7f);
        Quaternionf flat = new Quaternionf().rotationX((float) Math.PI / 2);
        Set<UUID> hitOut = new HashSet<>(), hitBack = new HashSet<>();
        double[] travelled = {0};
        int[] phase = {0}, hover = {0};
        TwoFx.sound(pos, Sound.ITEM_TRIDENT_THROW, 1f, 0.7f);
        TwoFx.sound(pos, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.4f, 1.8f);
        TwoFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, i -> {
            if (!c.isValid() || !d.isValid() || !c.getWorld().equals(pos.getWorld()) || i > 120) return false;
            if (phase[0] == 0) {
                double step = Math.min(speed, TwoFx.clear(pos, dir, speed + 0.3) - 0.3);
                if (step > 0.05) pos.add(dir.clone().multiply(step));
                travelled[0] += Math.max(step, 0);
                if (step < speed * 0.5 || travelled[0] >= range) { phase[0] = 1; apex(c, pos, apexDmg, apexR); }
            } else if (phase[0] == 1) {
                if (++hover[0] >= 4) phase[0] = 2;
            } else {
                Vector home = TwoFx.center(c).toVector().subtract(pos.toVector());
                double dist = home.length();
                if (dist < 1.4) {
                    TwoFx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RETURN, 1f, 1.2f);
                    TwoFx.sound(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.6f);
                    TwoFx.p(TwoFx.center(c), Particle.ELECTRIC_SPARK, 18, 0.4, 0.15);
                    TwoFx.flash(TwoFx.center(c), STORM);
                    return false;
                }
                pos.add(home.multiply(Math.min(dist, speed * 1.2) / dist));
            }
            d.teleport(pos);
            TwoFx.morph(d, new Vector3f(), new Quaternionf().rotationY(-i * 0.9f).mul(flat), scale, 1);
            TwoFx.dust(pos, i % 3 == 0 ? VOLT : STORM, 1.3f, 2, 0.15);
            if (i % 2 == 0) TwoFx.p(pos, Particle.ELECTRIC_SPARK, 3, 0.25, 0.05);
            if (i % 4 == 0) TwoFx.sound(pos, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.7f);
            Set<UUID> hit = phase[0] == 2 ? hitBack : hitOut;
            for (LivingEntity e : TwoFx.near(c, pos, 1.7)) {
                if (!hit.add(e.getUniqueId())) continue;
                Damage.deal(c, e, dmg);
                TwoFx.push(e, dir.clone().multiply(phase[0] == 2 ? -0.35 : 0.35).setY(0.25));
                TwoFx.p(TwoFx.center(e), Particle.ELECTRIC_SPARK, 10, 0.3, 0.1);
                TwoFx.arc(pos, TwoFx.center(e), VOLT, 0.8f);
                TwoFx.sound(pos, Sound.ITEM_TRIDENT_HIT, 0.9f, 1.3f);
            }
            return true;
        }), () -> {
            TwoFx.kill(d);
            THROWN.remove(c.getUniqueId());
        });
    }

    private static void apex(LivingEntity c, Location at, double dmg, double radius) {
        Location l = at.clone();
        l.getWorld().strikeLightningEffect(TwoFx.ground(l));
        TwoFx.ringDust(TwoFx.ground(l).add(0, 0.2, 0), radius, STORM, 1.5f);
        TwoFx.ringDust(TwoFx.ground(l).add(0, 0.25, 0), radius * 0.6, VOLT, 1.2f);
        TwoFx.p(l, Particle.ELECTRIC_SPARK, 40, 0.8, 0.3);
        TwoFx.flash(l, STORM);
        TwoFx.sound(l, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.7f, 1.4f);
        TwoFx.sound(l, Sound.ENTITY_GENERIC_EXPLODE, 0.4f, 1.6f);
        for (LivingEntity e : TwoFx.near(c, l, radius)) {
            Damage.deal(c, e, dmg);
            TwoFx.arc(l, TwoFx.center(e), STORM, 1f);
        }
    }

    // ================================================================== rime_fissure

    /** Raise, slam: a fissure runs forward and ice spikes burst from it one after another, then shatter. */
    private static boolean rimeFissure(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double length = ctx.num("length", 14), dmg = ctx.num("damage", 12);
        int freeze = (int) ctx.num("freeze", 60);
        int spikes = Math.max(4, Math.min(11, (int) ctx.num("spikes", 10)));
        Vector f = TwoFx.flat(ctx);
        TwoFx.sound(c.getLocation(), Sound.BLOCK_POWDER_SNOW_STEP, 1f, 0.6f);
        TwoFx.loop(0, 1, i -> {
            if (!c.isValid()) return false;
            Location base = c.getLocation().add(0, 0.1 + i * 0.28, 0);
            TwoFx.ring(base, 1.7 - i * 0.18, 10, l -> TwoFx.p(l, Particle.SNOWFLAKE, 1, 0, 0));
            TwoFx.dust(c.getEyeLocation().add(f.clone().multiply(0.6)).add(0, 0.4, 0), RIME, 1.4f, 2, 0.15);
            if (i % 2 == 0) TwoFx.sound(c.getLocation(), Sound.BLOCK_GLASS_HIT, 0.7f, 0.7f + i * 0.12f);
            return i < 7;
        }, () -> {
            if (c.isValid()) fissure(c, c.getLocation(), f, length, dmg, freeze, spikes);
        });
        return true;
    }

    private static void fissure(LivingEntity c, Location start, Vector f, double length, double dmg, int freeze, int spikes) {
        Location g0 = TwoFx.ground(start.clone().add(f.clone().multiply(1.2)));
        TwoFx.sound(g0, Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 0.7f);
        TwoFx.sound(g0, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.5f);
        TwoFx.sound(g0, Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 0.6f);
        TwoFx.block(g0.clone().add(0, 0.2, 0), TwoFx.groundData(g0), 30, 0.6);
        TwoFx.ringDust(g0.clone().add(0, 0.15, 0), 1.6, GLACIER, 1.6f);
        BlockData blue = Material.BLUE_ICE.createBlockData(), packed = Material.PACKED_ICE.createBlockData();
        List<Display> ice = new ArrayList<>();
        Set<UUID> hit = new HashSet<>();
        double step = length / spikes;
        double[] lastY = {g0.getY()};
        boolean[] blocked = {false};
        TwoFx.loop(2, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(), age -> age < spikes ? TwoFx.ground(start.clone().add(f.clone().multiply(1.5 + age * step))) : null, k -> {
            if (k >= spikes + 32 || !c.isValid()) return false;
            if (k >= spikes) return true; // spikes stand, then shatter in the end step
            Location g = TwoFx.ground(start.clone().add(f.clone().multiply(1.5 + k * step)));
            if (blocked[0] || Math.abs(g.getY() - lastY[0]) > 2.5) { blocked[0] = true; return true; }
            lastY[0] = g.getY();
            float h = (float) (1.6 + TwoFx.rnd().nextDouble() * 1.0 + k * 0.06);
            Quaternionf tilt = new Quaternionf().rotationXYZ((float) (TwoFx.rnd().nextGaussian() * 0.12), (float) (TwoFx.rnd().nextDouble() * 1.5), (float) (TwoFx.rnd().nextGaussian() * 0.12));
            BlockDisplay big = TwoFx.blockDisplay(g, blue, new Vector3f(0.7f, 0.05f, 0.7f));
            ice.add(big);
            TwoFx.later(1, () -> TwoFx.morph(big, new Vector3f(-0.35f, -0.4f, -0.35f), tilt, new Vector3f(0.7f, h, 0.7f), 3));
            Vector side = TwoFx.yaw(f, k % 2 == 0 ? 90 : -90).multiply(0.55);
            BlockDisplay shard = TwoFx.blockDisplay(g.clone().add(side), packed, new Vector3f(0.4f, 0.05f, 0.4f));
            ice.add(shard);
            Quaternionf lean = new Quaternionf().rotationAxis(k % 2 == 0 ? 0.35f : -0.35f, new Vector3f((float) f.getX(), 0, (float) f.getZ()));
            TwoFx.later(2, () -> TwoFx.morph(shard, new Vector3f(-0.2f, -0.3f, -0.2f), lean, new Vector3f(0.4f, h * 0.55f, 0.4f), 3));
            Location mid = g.clone().add(0, 1, 0);
            TwoFx.p(mid, Particle.SNOWFLAKE, 10, 0.4, 0.08);
            TwoFx.block(g.clone().add(0, 0.3, 0), packed, 8, 0.4);
            TwoFx.dust(mid, RIME, 1.6f, 4, 0.4);
            TwoFx.sound(g, k % 2 == 0 ? Sound.BLOCK_GLASS_BREAK : Sound.BLOCK_POWDER_SNOW_BREAK, 0.8f, 0.8f + k * 0.07f);
            for (LivingEntity e : TwoFx.near(c, mid, 1.8)) {
                if (!hit.add(e.getUniqueId())) continue;
                Damage.deal(c, e, dmg);
                TwoFx.effect(e, PotionEffectType.SLOWNESS, freeze, 2);
                e.setFreezeTicks(Math.max(e.getFreezeTicks(), Math.min(e.getMaxFreezeTicks() - 1, freeze + 80)));
                TwoFx.push(e, f.clone().multiply(0.25).setY(0.6));
                TwoFx.p(TwoFx.center(e), Particle.SNOWFLAKE, 12, 0.3, 0.05);
                TwoFx.sound(mid, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.8f, 1.2f);
            }
            return true;
        }), () -> {
            for (Display d : ice) {
                if (d.isValid()) TwoFx.block(d.getLocation().add(0, 0.8, 0), blue, 6, 0.3);
                TwoFx.kill(d);
            }
            if (!ice.isEmpty()) TwoFx.sound(ice.getFirst().getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 1.3f);
        });
    }

    // ================================================================== endless_sentence

    /** A kill brings a spectral headsman's axe down on the corpse; every active skill of the axe comes off cooldown. */
    private static boolean endlessSentence(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity dead = ctx.target();
        if (dead == null || ctx.def() == null) return false;
        String itemId = ctx.def().id;
        int reset = 0;
        for (AbilityRef a : ctx.def().abilities) {
            if (a.isSignature() || !AbilityModule.isActive(a.trigger)) continue;
            if (AbilityModule.get().cooldownLeft(c, itemId + ":" + a.id) > 0) reset++;
            TwoFx.setCooldown(c, itemId + ":" + a.id, 1);
        }
        double radius = ctx.num("radius", 3), dmg = ctx.num("damage", 6);
        TwoFx.heal(c, ctx.num("heal", 2));
        Location at = dead.getLocation();
        Location top = at.clone().add(0, 3.4, 0);
        ItemDisplay axe = TwoFx.itemDisplay(top, TwoFx.itemModel(itemId), 2.8f);
        Vector to = c.getLocation().toVector().subtract(at.toVector()).setY(0);
        if (to.lengthSquared() > 1e-4) axe.setRotation((float) Math.toDegrees(Math.atan2(-to.getX(), to.getZ())) + 90f, 0);
        Quaternionf down = new Quaternionf().rotationZ((float) (-Math.PI * 0.75));
        Vector3f s = new Vector3f(2.8f);
        TwoFx.morph(axe, new Vector3f(0, 0.6f, 0), down, s, 1);
        TwoFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.9f, 0.6f);
        TwoFx.sound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 0.8f);
        int fresh = reset;
        TwoFx.loop(1, 1, i -> {
            if (!axe.isValid()) return false;
            if (i < 4) {
                TwoFx.ring(at.clone().add(0, 0.1, 0), 1.6 - i * 0.3, 12, l -> TwoFx.dust(l, i % 2 == 0 ? VOIDP : BLOOD, 1.2f, 1, 0));
                TwoFx.p(top, Particle.REVERSE_PORTAL, 6, 0.4, 0.02);
            }
            if (i == 4) TwoFx.morph(axe, new Vector3f(0, -2.6f, 0), down, s, 3);
            if (i == 7) {
                TwoFx.sound(at, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1f, 0.7f);
                TwoFx.sound(at, Sound.BLOCK_ANVIL_LAND, 0.6f, 0.5f);
                TwoFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8f, 0.8f);
                TwoFx.ringDust(at.clone().add(0, 0.15, 0), radius, BLOOD, 1.8f);
                TwoFx.ringDust(at.clone().add(0, 0.2, 0), radius * 0.55, VOIDP, 1.5f);
                TwoFx.p(at.clone().add(0, 0.5, 0), Particle.REVERSE_PORTAL, 30, 0.5, 0.15);
                TwoFx.p(at.clone().add(0, 0.5, 0), Particle.DAMAGE_INDICATOR, 6, 0.4, 0.1);
                TwoFx.block(at.clone().add(0, 0.2, 0), TwoFx.groundData(at), 20, 0.6);
                TwoFx.flash(at.clone().add(0, 0.6, 0), BLOOD);
                for (LivingEntity e : TwoFx.near(c, at, radius)) {
                    if (e.equals(dead)) continue;
                    Damage.deal(c, e, dmg);
                    TwoFx.push(e, e.getLocation().toVector().subtract(at.toVector()).setY(0).normalize().multiply(0.5).setY(0.3));
                }
                for (int k = 0; k < 4; k++) {
                    Location from = at.clone().add(TwoFx.rnd().nextGaussian() * 0.5, 0.6 + k * 0.2, TwoFx.rnd().nextGaussian() * 0.5);
                    TwoFx.trail(from, TwoFx.center(c), k % 2 == 0 ? BLOOD : VOIDP, 8 + k * 2);
                }
                TwoFx.sound(c.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 0.6f);
                TwoFx.bar(c instanceof Player p ? p : null, "Endless Sentence · " + (fresh > 0 ? fresh + " skills renewed" : "skills ready"), 0xC23B5A);
            }
            if (i == 12) TwoFx.morph(axe, new Vector3f(0, -2.6f, 0), down, new Vector3f(0.01f), 6);
            return i < 18;
        }, () -> TwoFx.kill(axe));
        return true;
    }

    // ================================================================== season_of_plenty / last_sheaf

    /**
     * Right-click: a growth wave rolls out from the aimed block. Dirt and grass with air above become farmland
     * (everbloom also sows seeds from the off-hand or pack), fully grown crops are reaped into the pack and replanted,
     * and every pulse_ticks the wave also bonemeals young crops. The reaper style swings a crescent that cuts enemies.
     */
    private static boolean harvest(AbilityContext ctx, boolean reaper) {
        Player p = ctx.player();
        if (p == null) return false;
        int tillR = Math.max(1, Math.min(4, (int) ctx.num("till_radius", 2)));
        int reapR = Math.max(1, Math.min(7, (int) ctx.num("harvest_radius", 4)));
        int cap = (int) ctx.num("max_crops", 80);
        int pulseMax = (int) ctx.num("pulse_crops", 16);
        long pulseCd = (long) ctx.num("pulse_ticks", 100);
        boolean sow = ctx.num("sow", 0) > 0;
        double dmg = ctx.num("damage", 0), cut = ctx.num("sweep_radius", 4);
        Block aimed = p.getTargetBlockExact(6);
        Block center = aimed != null ? aimed : p.getLocation().getBlock().getRelative(BlockFace.DOWN);
        if (!center.getWorld().equals(p.getWorld())) return false;
        String itemId = ctx.def() != null ? ctx.def().id : "";

        List<Block> till = new ArrayList<>(), ripe = new ArrayList<>(), young = new ArrayList<>();
        int r = Math.max(tillR, reapR);
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int dy = -2; dy <= 2; dy++) {
            Block b = center.getRelative(dx, dy, dz);
            boolean inTill = Math.abs(dx) <= tillR && Math.abs(dz) <= tillR && Math.abs(dy) <= 1;
            boolean inReap = dx * dx + dz * dz <= reapR * reapR + 1;
            Material m = b.getType();
            if (inTill && (m == Material.GRASS_BLOCK || m == Material.DIRT) && b.getRelative(BlockFace.UP).getType().isAir()) till.add(b);
            else if (inTill && sow && m == Material.FARMLAND && b.getRelative(BlockFace.UP).getType().isAir()) till.add(b);
            else if (inReap && ripe(b)) { if (ripe.size() < cap) ripe.add(b); }
            else if (inReap && GROWABLE.contains(m) && b.getBlockData() instanceof Ageable a && a.getAge() < a.getMaximumAge()) young.add(b);
        }
        long now = TwoFx.now();
        boolean pulse = PULSE.getOrDefault(p.getUniqueId(), 0L) <= now && (!young.isEmpty() || !ripe.isEmpty());
        boolean fight = reaper && dmg > 0 && !TwoFx.near(p, p.getLocation(), cut).isEmpty();
        if (till.isEmpty() && ripe.isEmpty() && !pulse && !fight) {
            TwoFx.bar(p, reaper ? "The Last Sheaf · nothing to reap here" : "Season of Plenty · nothing to tend here", 0xA0A0A0);
            return false;
        }
        if (pulse) PULSE.put(p.getUniqueId(), now + pulseCd);
        Location mid = center.getLocation().add(0.5, 1.05, 0.5);
        Comparator<Block> byDist = Comparator.comparingDouble(b -> b.getLocation().add(0.5, 0, 0.5).distanceSquared(mid));
        till.sort(byDist);
        ripe.sort(byDist);
        young.sort(byDist);
        Color tone = reaper ? MOON : LEAF;

        // windup: the hoe is raised, motes spiral in, a rising chord
        TwoFx.sound(p.getLocation(), Sound.ITEM_HOE_TILL, 1f, 0.6f);
        TwoFx.sound(p.getLocation(), reaper ? Sound.ENTITY_PHANTOM_FLAP : Sound.BLOCK_AZALEA_LEAVES_PLACE, 0.8f, 0.8f);
        ItemDisplay ghost = TwoFx.itemDisplay(TwoFx.center(p), TwoFx.itemModel(itemId.isEmpty() ? "everbloom" : itemId), 2.2f);
        Vector3f gs = new Vector3f(2.2f);
        List<Display> fx = new ArrayList<>();
        fx.add(ghost);
        int waves = 6;
        double maxR = r + 0.5;
        int[] ti = {0}, ri = {0}, yi = {0}, reaped = {0}, tilled = {0}, grown = {0};
        Set<UUID> cutDone = new HashSet<>();
        ItemStack tool = p.getInventory().getItemInMainHand();
        TwoFx.loop(0, 1, i -> {
            if (!p.isOnline() || !p.getWorld().equals(center.getWorld())) return false;
            Location me = TwoFx.center(p);
            if (i < 5) {
                double a = i * 1.3;
                TwoFx.ring(me.clone().add(0, -0.8 + i * 0.35, 0), 1.4 - i * 0.2, 8, l -> TwoFx.dust(l, i % 2 == 0 ? tone : WHEAT, 1.0f, 1, 0));
                TwoFx.p(me.clone().add(Math.cos(a), 0.4, Math.sin(a)), reaper ? Particle.SOUL : Particle.HAPPY_VILLAGER, 2, 0.1, 0.01);
                TwoFx.sound(me, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.4f, 0.8f + i * 0.15f);
            }
            // the hoe sweeps a full circle around the wielder over the wave
            double ang = Math.toRadians(p.getLocation().getYaw() + 90) + i * (Math.PI * 2 / (waves + 6));
            Location sweep = me.clone().add(Math.cos(ang) * 1.8, -0.2, Math.sin(ang) * 1.8);
            sweep.setYaw(0);
            sweep.setPitch(0);
            ghost.teleport(sweep);
            TwoFx.morph(ghost, new Vector3f(), new Quaternionf().rotationY((float) -ang + (float) Math.PI / 2).mul(new Quaternionf().rotationZ((float) (-Math.PI / 4))), gs, 1);
            if (reaper && i >= 5) TwoFx.p(sweep, Particle.SWEEP_ATTACK, 1, 0.1, 0);
            if (i < 5) return true;
            int w = i - 4;
            double wave = maxR * w / waves;
            TwoFx.ringDust(mid.clone().add(0, -0.85, 0), Math.max(0.6, wave), tone, 1.3f);
            if (w == 1) {
                TwoFx.sound(mid, reaper ? Sound.ENTITY_PLAYER_ATTACK_SWEEP : Sound.ITEM_BONE_MEAL_USE, 1f, reaper ? 0.6f : 0.8f);
                TwoFx.sound(mid, Sound.BLOCK_ROOTED_DIRT_PLACE, 1f, 0.7f);
                if (fight) {
                    for (LivingEntity e : TwoFx.near(p, p.getLocation(), cut)) {
                        if (!cutDone.add(e.getUniqueId())) continue;
                        Damage.deal(p, e, dmg);
                        TwoFx.push(e, e.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0).normalize().multiply(0.6).setY(0.25));
                        TwoFx.p(TwoFx.center(e), Particle.SWEEP_ATTACK, 2, 0.3, 0);
                        TwoFx.dust(TwoFx.center(e), MOON, 1.4f, 6, 0.3);
                    }
                    TwoFx.ring(me.clone().add(0, -0.3, 0), cut * 0.8, 14, l -> TwoFx.p(l, Particle.SWEEP_ATTACK, 1, 0, 0));
                    TwoFx.sound(me, Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.9f, 0.7f);
                }
            }
            double lim = (wave + 0.6) * (wave + 0.6);
            int particles = 0;
            while (ti[0] < till.size() && till.get(ti[0]).getLocation().add(0.5, 0, 0.5).distanceSquared(mid) <= lim + 4) {
                Block b = till.get(ti[0]++);
                if (!b.getRelative(BlockFace.UP).getType().isAir()) continue;
                Material m = b.getType();
                if (m == Material.GRASS_BLOCK || m == Material.DIRT) {
                    b.setType(Material.FARMLAND);
                    tilled[0]++;
                } else if (m != Material.FARMLAND) continue;
                if (sow) sowOn(p, b);
                if (particles < 60) { TwoFx.block(b.getLocation().add(0.5, 1.0, 0.5), Material.DIRT.createBlockData(), 3, 0.25); particles += 3; }
            }
            while (ri[0] < ripe.size() && ripe.get(ri[0]).getLocation().add(0.5, 0, 0.5).distanceSquared(mid) <= lim + 4) {
                Block b = ripe.get(ri[0]++);
                if (!ripe(b)) continue;
                BlockData was = b.getBlockData();
                if (!reap(p, b, tool)) continue;
                reaped[0]++;
                Location c = b.getLocation().add(0.5, 0.4, 0.5);
                if (particles < 90) {
                    TwoFx.p(c, Particle.HAPPY_VILLAGER, 3, 0.25, 0);
                    TwoFx.dust(c, WHEAT, 1.1f, 2, 0.2);
                    particles += 5;
                }
                if (fx.size() < 16) {
                    BlockDisplay sheaf = TwoFx.blockDisplay(c, was, 0.9f);
                    fx.add(sheaf);
                    TwoFx.later(1, () -> TwoFx.morph(sheaf, new Vector3f(-0.1f, 0.9f, -0.1f), new Quaternionf().rotationY(1.6f), new Vector3f(0.2f), 8));
                    TwoFx.later(10, () -> TwoFx.kill(sheaf));
                }
            }
            while (pulse && yi[0] < young.size() && grown[0] < pulseMax
                    && young.get(yi[0]).getLocation().add(0.5, 0, 0.5).distanceSquared(mid) <= lim + 4) {
                Block b = young.get(yi[0]++);
                if (!GROWABLE.contains(b.getType())) continue;
                if (b.applyBoneMeal(BlockFace.UP)) {
                    grown[0]++;
                    if (particles < 120) { TwoFx.p(b.getLocation().add(0.5, 0.5, 0.5), Particle.COMPOSTER, 3, 0.3, 0); particles += 3; }
                }
            }
            if (w % 2 == 0) TwoFx.sound(mid, Sound.BLOCK_CROP_BREAK, 0.6f, 0.7f + w * 0.1f);
            return w < waves;
        }, () -> {
            for (Display d : fx) TwoFx.kill(d);
            if (!p.isOnline()) return;
            if (pulse && grown[0] > 0) {
                TwoFx.sound(mid, Sound.ITEM_BONE_MEAL_USE, 1f, 1.2f);
                TwoFx.sound(mid, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.6f, 1.6f);
                TwoFx.ringDust(mid.clone().add(0, -0.6, 0), maxR, WHEAT, 1.6f);
            }
            TwoFx.p(mid, Particle.HAPPY_VILLAGER, 12, maxR / 3, 0.02);
            TwoFx.flash(mid, tone);
            TwoFx.sound(mid, Sound.ENTITY_PLAYER_LEVELUP, 0.3f, reaper ? 0.8f : 1.6f);
            TwoFx.bar(p, (reaper ? "The Last Sheaf" : "Season of Plenty") + " · reaped " + reaped[0] + " · tilled " + tilled[0]
                    + (pulse ? " · grew " + grown[0] : ""), reaper ? 0xD8D0FF : 0x8FE36A);
        });
        return true;
    }

    /** Only fully grown crops: wheat/carrots/potatoes/beetroot/nether wart/cocoa at max age, berry bushes with berries. */
    private static boolean ripe(Block b) {
        Material m = b.getType();
        if (!(b.getBlockData() instanceof Ageable a)) return false;
        if (m == Material.SWEET_BERRY_BUSH) return a.getAge() >= 2;
        return SEED.containsKey(m) && a.getAge() >= a.getMaximumAge();
    }

    /** Reaps one ripe crop as the player (protection respected), drops into the pack, crop replanted in place. */
    private static boolean reap(Player p, Block b, ItemStack tool) {
        BlockBreakEvent ev = new BlockBreakEvent(b, p);
        ev.setExpToDrop(0);
        Bukkit.getPluginManager().callEvent(ev);
        if (ev.isCancelled()) return false;
        Material m = b.getType();
        List<ItemStack> drops = new ArrayList<>(b.getDrops(tool, p));
        Ageable a = (Ageable) b.getBlockData();
        if (m == Material.SWEET_BERRY_BUSH) {
            a.setAge(1);
        } else {
            Material seed = SEED.get(m);
            for (ItemStack d : drops) {
                if (d.getType() == seed && d.getAmount() > 0) { d.setAmount(d.getAmount() - 1); break; }
            }
            a.setAge(0);
        }
        b.setBlockData(a, false);
        for (ItemStack d : drops) if (d.getAmount() > 0) give(p, d);
        return true;
    }

    /** Plants a seed on empty farmland, from the off-hand if it holds seeds, else from the pack. */
    private static void sowOn(Player p, Block soil) {
        Block up = soil.getRelative(BlockFace.UP);
        if (soil.getType() != Material.FARMLAND || !up.getType().isAir()) return;
        ItemStack use = null;
        ItemStack off = p.getInventory().getItemInOffHand();
        if (SOWABLE.contains(off.getType()) && !ItemModule.isCustom(off)) use = off;
        else {
            for (Material s : SOWABLE) {
                int slot = p.getInventory().first(s);
                if (slot < 0) continue;
                ItemStack st = p.getInventory().getItem(slot);
                if (st != null && !ItemModule.isCustom(st)) { use = st; break; }
            }
        }
        if (use == null) return;
        up.setType(PLANT_OF.get(use.getType()));
        use.setAmount(use.getAmount() - 1);
    }

    private static void give(Player p, ItemStack s) {
        for (ItemStack left : p.getInventory().addItem(s).values()) p.getWorld().dropItem(p.getLocation(), left);
    }

    // ================================================================== heartwood_covenant

    /**
     * After treecap fells a tree with this woodaxe: every felled log goes straight into the pack (or into the kiln as
     * charcoal; Sneak + right-click air toggles), the tree's now-decaying canopy is cleared into the pack, and a
     * matching sapling (2x2 for dark/pale oak) is planted on the stump with a little growth flourish.
     */
    private static boolean heartwood(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !(ctx.event() instanceof BlockBreakEvent e) || e.isCancelled()) return false;
        Block origin = e.getBlock();
        Material log = origin.getType();
        if (!Tag.LOGS.isTagged(log)) return false;
        Material sapling = saplingOf(log);
        boolean tree = !p.isSneaking() && naturalLeavesAbove(origin);
        long window = (long) ctx.num("window", 40);
        CATCH.put(p.getUniqueId(), new long[]{origin.getX(), origin.getY(), origin.getZ(), TwoFx.now() + window});
        if (!tree) return true;
        Location stump = origin.getLocation().add(0.5, 0.1, 0.5);
        TwoFx.sound(stump, Sound.ITEM_AXE_STRIP, 0.8f, 0.6f);
        TwoFx.ringDust(stump.clone().add(0, 0.1, 0), 1.2, BARK, 1.4f);
        int canopyR = (int) ctx.num("canopy_radius", 5), canopyCap = (int) ctx.num("canopy_max", 320);
        TwoFx.later(Math.max(10, window / 2), () -> {
            if (!p.isOnline() || !p.getWorld().equals(origin.getWorld())) return;
            int leaves = clearCanopy(p, origin, canopyR, canopyCap);
            if (sapling != null) replant(p, origin, sapling);
            if (leaves > 0) TwoFx.sound(stump, Sound.BLOCK_AZALEA_LEAVES_BREAK, 1f, 0.8f);
        });
        return true;
    }

    private static Material saplingOf(Material log) {
        String n = log.name();
        if (n.startsWith("MANGROVE")) return Material.MANGROVE_PROPAGULE;
        if (n.startsWith("CRIMSON")) return Material.CRIMSON_FUNGUS;
        if (n.startsWith("WARPED")) return Material.WARPED_FUNGUS;
        n = n.replace("STRIPPED_", "").replace("_LOG", "").replace("_WOOD", "");
        Material m = Material.matchMaterial(n + "_SAPLING");
        return m != null && Tag.SAPLINGS.isTagged(m) ? m : null;
    }

    private static boolean naturalLeavesAbove(Block origin) {
        for (int dy = 1; dy <= 14; dy++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            Block b = origin.getRelative(dx, dy, dz);
            if (b.getBlockData() instanceof Leaves l && !l.isPersistent()) return true;
            Material m = b.getType();
            if (m == Material.NETHER_WART_BLOCK || m == Material.WARPED_WART_BLOCK) return true;
        }
        return false;
    }

    /** Natural leaves that have lost their logs (distance 7, so they would decay anyway) near the felled tree. */
    private static int clearCanopy(Player p, Block origin, int r, int cap) {
        Deque<Block> queue = new ArrayDeque<>();
        Set<Block> seen = new HashSet<>();
        for (int dy = 0; dy <= 30 && queue.size() < 64; dy++) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Block b = origin.getRelative(dx, dy, dz);
            if (decaying(b) && seen.add(b)) queue.add(b);
        }
        for (int dy = 1; dy <= 30 && queue.isEmpty(); dy++) {
            Block b = origin.getRelative(0, dy, 0);
            for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP}) {
                Block n = b.getRelative(f);
                if (decaying(n) && seen.add(n)) queue.add(n);
            }
        }
        ItemStack tool = p.getInventory().getItemInMainHand();
        int n = 0, particles = 0;
        while (!queue.isEmpty() && n < cap) {
            Block b = queue.poll();
            if (!decaying(b)) continue;
            for (ItemStack d : b.getDrops(tool, p)) give(p, d);
            if (particles < 100 && n % 3 == 0) { TwoFx.block(b.getLocation().add(0.5, 0.5, 0.5), b.getBlockData(), 2, 0.3); particles += 2; }
            b.setType(Material.AIR, false);
            n++;
            for (BlockFace f : new BlockFace[]{BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                Block nb = b.getRelative(f);
                if (Math.abs(nb.getX() - origin.getX()) > r || Math.abs(nb.getZ() - origin.getZ()) > r || nb.getY() < origin.getY()) continue;
                if (seen.add(nb) && decaying(nb)) queue.add(nb);
            }
        }
        return n;
    }

    private static boolean decaying(Block b) {
        return b.getBlockData() instanceof Leaves l && !l.isPersistent() && l.getDistance() >= 7;
    }

    private static void replant(Player p, Block origin, Material sapling) {
        if (!origin.getType().isAir()) return;
        BlockData data = sapling.createBlockData();
        if (!data.isSupported(origin)) return;
        List<Block> spots = new ArrayList<>(List.of(origin));
        if (sapling == Material.DARK_OAK_SAPLING || sapling == Material.PALE_OAK_SAPLING) {
            int[][] quads = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
            for (int[] q : quads) {
                List<Block> four = List.of(origin.getRelative(q[0], 0, 0), origin.getRelative(0, 0, q[1]), origin.getRelative(q[0], 0, q[1]));
                if (four.stream().allMatch(b -> b.getType().isAir() && data.isSupported(b))) { spots.addAll(four); break; }
            }
        }
        for (Block b : spots) {
            int slot = p.getInventory().first(sapling);
            if (slot >= 0) {
                ItemStack st = p.getInventory().getItem(slot);
                if (st != null && !ItemModule.isCustom(st)) st.setAmount(st.getAmount() - 1);
            }
            Location c = b.getLocation().add(0.5, 0.5, 0.5);
            BlockDisplay sprout = TwoFx.blockDisplay(c.clone().add(0, -0.4, 0), data, 0.1f);
            TwoFx.later(1, () -> TwoFx.morphCentered(sprout, new Quaternionf().rotationY(3.1f), new Vector3f(1f), 8));
            TwoFx.later(10, () -> {
                TwoFx.kill(sprout);
                if (b.getType().isAir() && data.isSupported(b)) b.setBlockData(data);
                TwoFx.p(c, Particle.HAPPY_VILLAGER, 8, 0.3, 0.02);
                TwoFx.p(c, Particle.COMPOSTER, 4, 0.3, 0);
            });
        }
        Location c = origin.getLocation().add(0.5, 0.3, 0.5);
        TwoFx.ringDust(c, 1.5, LEAF, 1.3f);
        TwoFx.sound(c, Sound.BLOCK_GRASS_PLACE, 1f, 0.8f);
        TwoFx.sound(c, Sound.ITEM_BONE_MEAL_USE, 0.8f, 1.1f);
        TwoFx.sound(c, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.4f);
        TwoFx.bar(p, "Heartwood Covenant · the forest is repaid", 0x9BD36A);
    }

    /** Felled logs of a heartwood tree go straight to the pack (or into the kiln) before the stump pile gets them. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        long[] w = CATCH.get(p.getUniqueId());
        if (w == null) return;
        if (w[3] < TwoFx.now()) { CATCH.remove(p.getUniqueId()); return; }
        if (!FELLER.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))) return;
        Block b = e.getBlock();
        if (Math.abs(b.getX() - w[0]) > 12 || Math.abs(b.getZ() - w[2]) > 12 || b.getY() < w[1] - 1 || b.getY() > w[1] + 48) return;
        if (!Tag.LOGS.isTagged(e.getBlockState().getType())) return;
        boolean kiln = p.getPersistentDataContainer().getOrDefault(KILN, PersistentDataType.BYTE, (byte) 0) == 1;
        int logs = 0;
        for (var it = e.getItems().iterator(); it.hasNext(); ) {
            Item item = it.next();
            ItemStack s = item.getItemStack();
            if (ItemModule.isCustom(s)) continue;
            if (kiln && Tag.LOGS.isTagged(s.getType())) s = new ItemStack(Material.CHARCOAL, s.getAmount());
            logs += s.getAmount();
            Map<Integer, ItemStack> left = p.getInventory().addItem(s);
            if (left.isEmpty()) it.remove();
            else item.setItemStack(left.values().iterator().next());
        }
        if (logs == 0) return;
        Location c = b.getLocation().add(0.5, 0.5, 0.5);
        if (kiln) {
            TwoFx.p(c, Particle.FLAME, 4, 0.25, 0.02);
            TwoFx.p(c, Particle.SMOKE, 2, 0.2, 0.01);
        }
        if (TwoFx.rnd().nextInt(3) == 0) TwoFx.trail(c, TwoFx.center(p), kiln ? Color.fromRGB(0xFF8A3A) : BARK, 6);
        if (TwoFx.rnd().nextInt(4) == 0) TwoFx.sound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.4f, 0.8f + TwoFx.rnd().nextFloat() * 0.6f);
    }

    /** Sneak + right-click air with the Heartwood Feller toggles the kiln (felled logs come out as charcoal). */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onToggle(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() != Action.RIGHT_CLICK_AIR || !e.getPlayer().isSneaking()) return;
        Player p = e.getPlayer();
        if (!FELLER.equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))) return;
        var pdc = p.getPersistentDataContainer();
        boolean kiln = pdc.getOrDefault(KILN, PersistentDataType.BYTE, (byte) 0) != 1;
        pdc.set(KILN, PersistentDataType.BYTE, (byte) (kiln ? 1 : 0));
        Location at = TwoFx.center(p);
        if (kiln) {
            TwoFx.p(at, Particle.FLAME, 12, 0.4, 0.03);
            TwoFx.sound(at, Sound.ITEM_FIRECHARGE_USE, 0.7f, 1.2f);
        } else {
            TwoFx.p(at, Particle.HAPPY_VILLAGER, 8, 0.4, 0);
            TwoFx.sound(at, Sound.BLOCK_WOOD_PLACE, 0.8f, 1.2f);
        }
        p.sendActionBar(Component.text(kiln ? "Heartwood kiln lit · logs become charcoal" : "Heartwood kiln out · logs stay logs",
                TextColor.color(kiln ? 0xFF9A3A : 0x9BD36A)));
    }
}
