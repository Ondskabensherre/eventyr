package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * On-kill signatures of the "insane blades" drop: eye_of_the_tempest, hollow_step, red_tithe, glacial_wake,
 * daybreak_edict, totality, kindling_bite, hexmark and overgrowth. Shares timers, temp entities and cleanup with TwoFx.
 */
public final class ThreeBlades implements Listener {

    private static final Color STORM = Color.fromRGB(0x8FD8FF);
    private static final Color VOIDP = Color.fromRGB(0x7A3BD1);
    private static final Color BLOOD = Color.fromRGB(0x9E0F1E);
    private static final Color RIME = Color.fromRGB(0xBFEFFF);
    private static final Color DAWN = Color.fromRGB(0xFFE8A0);
    private static final Color UMBRA = Color.fromRGB(0x2A1240);
    private static final Color EMBER = Color.fromRGB(0xFF7A1A);
    private static final Color HEX = Color.fromRGB(0xC77DFF);
    private static final Color BRIAR = Color.fromRGB(0x4E9A2E);

    /** Tempest charges: uuid -> {charges, params radius*100, damage*100, expiry tick}. */
    private static final Map<UUID, long[]> CHARGES = new HashMap<>();
    /** Totality: uuid -> {expiry tick, bonus percent * 1000}. */
    private static final Map<UUID, long[]> SHROUD = new HashMap<>();
    /** Active overgrowth patches per wielder (each a list of displays), oldest first. */
    private static final Map<UUID, Deque<List<BlockDisplay>>> BRIARS = new HashMap<>();

    public static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new ThreeBlades(), Eventyr.get());
        TwoFx.onShutdown(() -> { CHARGES.clear(); SHROUD.clear(); BRIARS.clear(); });
        m.registerSignature("eye_of_the_tempest", ThreeBlades::eyeOfTheTempest);
        m.registerSignature("hollow_step", ThreeBlades::hollowStep);
        m.registerSignature("red_tithe", ThreeBlades::redTithe);
        m.registerSignature("glacial_wake", ThreeBlades::glacialWake);
        m.registerSignature("daybreak_edict", ThreeBlades::daybreakEdict);
        m.registerSignature("totality", ThreeBlades::totality);
        m.registerSignature("kindling_bite", ThreeBlades::kindlingBite);
        m.registerSignature("hexmark", ThreeBlades::hexmark);
        m.registerSignature("overgrowth", ThreeBlades::overgrowth);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        CHARGES.remove(id);
        SHROUD.remove(id);
    }

    /** Next melee hit after a kill: discharges the tempest and lands the eclipse strike. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity t)) return;
        if (e.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && e.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        if (!TwoFx.foe(p, t)) return;
        String held = ItemModule.idOf(p.getInventory().getItemInMainHand());
        if (held == null) return;
        long now = TwoFx.now();
        UUID id = p.getUniqueId();
        if (held.equals("tempestrend")) {
            long[] c = CHARGES.get(id);
            if (c == null || c[0] < 3 || c[3] < now) return;
            CHARGES.remove(id);
            double radius = c[1] / 100.0, dmg = c[2] / 100.0;
            Location at = t.getLocation();
            TwoFx.later(1, () -> {
                if (!p.isValid() || !at.getWorld().equals(p.getWorld())) return;
                at.getWorld().strikeLightningEffect(at);
                TwoFx.ringDust(at.clone().add(0, 0.2, 0), radius, STORM, 1.4f);
                TwoFx.p(at.clone().add(0, 1, 0), Particle.ELECTRIC_SPARK, 30, 0.6, 0.3);
                TwoFx.flash(at.clone().add(0, 1, 0), STORM);
                TwoFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 1.3f);
                for (LivingEntity v : TwoFx.near(p, at, radius)) Damage.deal(p, v, dmg);
            });
            TwoFx.bar(p, "Eye of the Tempest · discharged", 0x8FD8FF);
        } else if (held.equals("eclipse_khopesh")) {
            long[] s = SHROUD.remove(id);
            if (s == null || s[0] < now) return;
            e.setDamage(e.getDamage() * (1 + s[1] / 1000.0));
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            TwoFx.effect(t, PotionEffectType.DARKNESS, 60, 0);
            Location at = TwoFx.center(t);
            TwoFx.ringDust(at, 1.4, UMBRA, 1.6f);
            TwoFx.ringDust(at.clone().add(0, 0.3, 0), 1.0, EMBER, 1.2f);
            TwoFx.p(at, Particle.SQUID_INK, 14, 0.3, 0.05);
            TwoFx.p(at, Particle.FLAME, 10, 0.3, 0.04);
            TwoFx.sound(at, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.9f, 1.2f);
        }
    }

    private static Location corpse(AbilityContext ctx) {
        return ctx.target() == null ? null : TwoFx.center(ctx.target());
    }

    // ================================================================== eye_of_the_tempest

    private static boolean eyeOfTheTempest(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = corpse(ctx);
        if (at == null) return false;
        long now = TwoFx.now();
        long[] ch = CHARGES.get(c.getUniqueId());
        int n = ch == null || ch[3] < now ? 0 : (int) ch[0];
        n = Math.min(3, n + 1);
        CHARGES.put(c.getUniqueId(), new long[]{n, Math.round(ctx.num("radius", 3) * 100), Math.round(ctx.num("damage", 8) * 100),
                now + (long) ctx.num("charge_ticks", 200)});
        TwoFx.arc(at, TwoFx.center(c), STORM, 1.1f);
        TwoFx.p(c.getLocation().add(0, 1, 0), Particle.ELECTRIC_SPARK, 6 * n, 0.4, 0.15);
        TwoFx.sound(c.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 1.2f + n * 0.25f);
        TwoFx.bar(ctx.player(), "Storm " + TwoFx.meter(n / 3.0, 3, '⚡', '·') + (n == 3 ? "  next hit calls the storm" : ""), 0x8FD8FF);
        return true;
    }

    // ================================================================== hollow_step

    private static boolean hollowStep(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity dead = ctx.target();
        double range = ctx.num("range", 10);
        List<LivingEntity> near = TwoFx.near(c, c.getLocation(), range);
        near.removeIf(e -> e.equals(dead) || e.isDead());
        if (near.isEmpty()) return false;
        near.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(c.getLocation())));
        LivingEntity t = near.getFirst();
        Vector face = t.getLocation().getDirection().setY(0);
        if (face.lengthSquared() < 1e-4) face = t.getLocation().toVector().subtract(c.getLocation().toVector()).setY(0);
        if (face.lengthSquared() < 1e-4) return false;
        face.normalize();
        Location dest = null;
        for (double ang : new double[]{180, 150, -150}) {
            Location cand = t.getLocation().add(TwoFx.yaw(face, ang).multiply(t.getWidth() / 2 + 0.9));
            if (TwoFx.passable(cand)) { dest = cand; break; }
        }
        if (dest == null) return false;
        dest.setDirection(TwoFx.center(t).toVector().subtract(dest.clone().add(0, c.getEyeHeight(), 0).toVector()));
        Location from = c.getLocation().add(0, 1, 0);
        TwoFx.p(from, Particle.REVERSE_PORTAL, 24, 0.3, 0.06);
        TwoFx.dust(from, VOIDP, 1.6f, 8, 0.3);
        TwoFx.trail(from, dest.clone().add(0, 1, 0), VOIDP, 5);
        c.teleport(dest);
        TwoFx.noFall(c, 30);
        Location to = dest.clone().add(0, 1, 0);
        TwoFx.p(to, Particle.REVERSE_PORTAL, 24, 0.3, 0.06);
        TwoFx.p(to, Particle.PORTAL, 16, 0.4, 0.4);
        TwoFx.sound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.4f);
        return true;
    }

    // ================================================================== red_tithe

    private static boolean redTithe(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = corpse(ctx);
        if (at == null) return false;
        double heal = Math.min(ctx.num("heal_cap", 8), TwoFx.maxHealth(ctx.target()) * ctx.num("heal_percent", 0.2));
        TwoFx.heal(c, heal);
        TwoFx.effect(c, PotionEffectType.SPEED, (int) ctx.num("speed_ticks", 60), 0);
        Location me = TwoFx.center(c);
        for (int i = 0; i < 5; i++) {
            Location s = at.clone().add(TwoFx.rnd().nextGaussian() * 0.4, TwoFx.rnd().nextGaussian() * 0.3, TwoFx.rnd().nextGaussian() * 0.4);
            TwoFx.trail(s, me, BLOOD, 8 + i * 2);
        }
        TwoFx.p(at, Particle.DAMAGE_INDICATOR, 8, 0.3, 0.1);
        TwoFx.dust(at, BLOOD, 1.8f, 12, 0.4);
        TwoFx.sound(at, Sound.ENTITY_PLAYER_HURT_SWEET_BERRY_BUSH, 1f, 0.6f);
        TwoFx.sound(c.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.8f, 1.4f);
        return true;
    }

    // ================================================================== glacial_wake

    private static boolean glacialWake(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = corpse(ctx);
        if (at == null) return false;
        double radius = ctx.num("radius", 4);
        double dmg = ctx.num("damage", 4);
        int freeze = (int) ctx.num("freeze", 40);
        BlockData ice = Material.PACKED_ICE.createBlockData();
        for (int i = 0; i < 4; i++) {
            BlockDisplay d = TwoFx.blockDisplay(at, ice, 0.35f);
            Vector out = TwoFx.yaw(new Vector(1, 0, 0), i * 90 + TwoFx.rnd().nextDouble() * 40).multiply(1.4).setY(0.4);
            Quaternionf spin = new Quaternionf().rotationXYZ(0.8f * (i + 1), 0.6f * i, 0.4f);
            TwoFx.later(1, () -> TwoFx.morph(d, new Vector3f((float) out.getX(), (float) out.getY(), (float) out.getZ()), spin, new Vector3f(0.12f), 12));
            TwoFx.later(14, () -> TwoFx.kill(d));
        }
        TwoFx.ringDust(at.clone().subtract(0, 0.6, 0), radius, RIME, 1.3f);
        TwoFx.p(at, Particle.SNOWFLAKE, 40, radius / 3, 0.05);
        TwoFx.block(at, ice, 20, 0.5);
        TwoFx.sound(at, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.7f);
        TwoFx.sound(at, Sound.BLOCK_POWDER_SNOW_BREAK, 1f, 0.6f);
        for (LivingEntity e : TwoFx.near(c, at, radius)) {
            if (e.equals(ctx.target())) continue;
            Damage.deal(c, e, dmg);
            TwoFx.effect(e, PotionEffectType.SLOWNESS, freeze, 3);
            e.setFreezeTicks(Math.max(e.getFreezeTicks(), Math.min(e.getMaxFreezeTicks() - 1, freeze + 60)));
            TwoFx.p(TwoFx.center(e), Particle.SNOWFLAKE, 8, 0.3, 0.02);
        }
        return true;
    }

    // ================================================================== daybreak_edict

    private static boolean daybreakEdict(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = corpse(ctx);
        if (at == null) return false;
        double radius = ctx.num("radius", 6);
        double amount = ctx.num("amount", 3);
        double undead = ctx.num("undead_damage", 6);
        TwoFx.heal(c, amount);
        if (c instanceof Player p) {
            for (Player o : p.getWorld().getPlayers()) {
                if (o.equals(p) || !Targets.teammates(p, o) || o.getLocation().distanceSquared(p.getLocation()) > radius * radius) continue;
                TwoFx.heal(o, amount);
                TwoFx.trail(TwoFx.center(p), TwoFx.center(o), DAWN, 8);
                TwoFx.p(TwoFx.center(o), Particle.HEART, 2, 0.3, 0);
            }
        }
        for (LivingEntity e : TwoFx.near(c, c.getLocation(), radius)) {
            if (e.equals(ctx.target()) || !Tag.ENTITY_TYPES_UNDEAD.isTagged(e.getType())) continue;
            Damage.deal(c, e, undead);
            e.setFireTicks(Math.max(e.getFireTicks(), 40));
            TwoFx.p(TwoFx.center(e), Particle.END_ROD, 6, 0.3, 0.05);
        }
        Location base = at.clone().subtract(0, 0.8, 0);
        for (int i = 0; i < 10; i++) TwoFx.p(base.clone().add(0, i * 0.5, 0), Particle.END_ROD, 2, 0.08, 0.01);
        TwoFx.ringDust(c.getLocation().add(0, 0.2, 0), radius, DAWN, 1.2f);
        TwoFx.flash(at, DAWN);
        TwoFx.sound(at, Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.6f);
        return true;
    }

    // ================================================================== totality

    private static boolean totality(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location at = corpse(ctx);
        if (at == null) return false;
        int ticks = (int) ctx.num("shroud_ticks", 60);
        SHROUD.put(c.getUniqueId(), new long[]{TwoFx.now() + ticks, Math.round(ctx.num("bonus_percent", 0.4) * 1000)});
        TwoFx.effect(c, PotionEffectType.INVISIBILITY, ticks, 0);
        Location me = c.getLocation().add(0, 1, 0);
        TwoFx.ringDust(me, 1.3, UMBRA, 1.6f);
        TwoFx.ringDust(me.clone().add(0, 0.4, 0), 1.1, EMBER, 1.1f);
        TwoFx.p(me, Particle.SQUID_INK, 16, 0.4, 0.04);
        TwoFx.p(at, Particle.FLAME, 12, 0.3, 0.03);
        TwoFx.sound(me, Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 0.8f);
        TwoFx.bar(ctx.player(), "Totality · your next strike falls in darkness", 0xC77DFF);
        UUID id = c.getUniqueId();
        TwoFx.later(ticks + 1, () -> {
            long[] s = SHROUD.get(id);
            if (s != null && s[0] <= TwoFx.now()) SHROUD.remove(id);
        });
        return true;
    }

    // ================================================================== kindling_bite

    private static boolean kindlingBite(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity dead = ctx.target();
        if (dead == null || dead.getFireTicks() <= 0) return false;
        Location at = TwoFx.center(dead);
        double radius = ctx.num("radius", 4);
        int fire = (int) (ctx.num("seconds", 4) * 20);
        double dmg = ctx.num("damage", 3);
        TwoFx.p(at, Particle.LAVA, 12, 0.4, 0.1);
        TwoFx.p(at, Particle.FLAME, 28, radius / 3, 0.08);
        TwoFx.ringDust(at.clone().subtract(0, 0.6, 0), radius, EMBER, 1.4f);
        TwoFx.sound(at, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.8f);
        TwoFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.4f, 1.6f);
        for (LivingEntity e : TwoFx.near(c, at, radius)) {
            if (e.equals(dead)) continue;
            e.setFireTicks(Math.max(e.getFireTicks(), fire));
            Damage.deal(c, e, dmg);
            TwoFx.trail(at, TwoFx.center(e), EMBER, 5);
        }
        return true;
    }

    // ================================================================== hexmark

    private static boolean hexmark(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity dead = ctx.target();
        if (dead == null || c.getUniqueId().equals(TwoFx.ownerOf(dead))) return false;
        String item = ctx.def() != null ? ctx.def().id : "hexglass_dirk";
        TwoFx.setCooldown(c, item + ":blink", 1);
        TwoFx.effect(c, PotionEffectType.SPEED, (int) ctx.num("speed_ticks", 40), 1);
        Location me = c.getLocation().add(0, 1, 0);
        TwoFx.p(me, Particle.ENCHANT, 40, 0.6, 0.6);
        TwoFx.ringDust(me, 0.9, HEX, 1.2f);
        TwoFx.trail(TwoFx.center(dead), me, HEX, 6);
        TwoFx.sound(me, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 1.5f);
        TwoFx.bar(ctx.player(), "Hexmark · blink ready", 0xC77DFF);
        return true;
    }

    // ================================================================== overgrowth

    private static boolean overgrowth(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        if (ctx.target() == null) return false;
        Location at = TwoFx.ground(ctx.target().getLocation());
        double radius = ctx.num("radius", 3);
        int duration = (int) ctx.num("duration", 80);
        Deque<List<BlockDisplay>> mine = BRIARS.computeIfAbsent(c.getUniqueId(), u -> new ArrayDeque<>());
        mine.removeIf(l -> l.stream().noneMatch(BlockDisplay::isValid));
        while (mine.size() >= 2) mine.pollFirst().forEach(TwoFx::kill);
        Ageable bush = (Ageable) Material.SWEET_BERRY_BUSH.createBlockData();
        bush.setAge(bush.getMaximumAge());
        List<BlockDisplay> patch = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            double a = Math.PI * 2 * i / 6 + TwoFx.rnd().nextDouble() * 0.5;
            double r = radius * (0.35 + TwoFx.rnd().nextDouble() * 0.5);
            Location l = at.clone().add(Math.cos(a) * r, 0.05, Math.sin(a) * r);
            BlockDisplay d = TwoFx.blockDisplay(l, bush, 0.05f);
            d.setTransformation(new org.bukkit.util.Transformation(new Vector3f(-0.025f, 0, -0.025f), new Quaternionf(), new Vector3f(0.05f), new Quaternionf()));
            TwoFx.later(1, () -> TwoFx.morph(d, new Vector3f(-0.45f, 0, -0.45f), new Quaternionf(), new Vector3f(0.9f), 6));
            patch.add(d);
        }
        mine.addLast(patch);
        TwoFx.block(at.clone().add(0, 0.2, 0), Material.MOSS_BLOCK.createBlockData(), 24, radius / 2);
        TwoFx.ringDust(at.clone().add(0, 0.2, 0), radius, BRIAR, 1.4f);
        TwoFx.sound(at, Sound.BLOCK_SWEET_BERRY_BUSH_PLACE, 1.2f, 0.7f);
        TwoFx.sound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 1f, 0.6f);
        TwoFx.loop(2, 10, t -> {
            if (!c.isValid() || t * 10 >= duration || patch.stream().noneMatch(BlockDisplay::isValid)) return false;
            TwoFx.p(at.clone().add(0, 0.6, 0), Particle.SPORE_BLOSSOM_AIR, 6, radius / 2, 0);
            for (LivingEntity e : TwoFx.near(c, at, radius)) {
                TwoFx.effect(e, PotionEffectType.SLOWNESS, 20, 2);
                TwoFx.effect(e, PotionEffectType.POISON, 30, 0);
            }
            return true;
        }, () -> {
            for (BlockDisplay d : patch) {
                if (d.isValid()) TwoFx.block(d.getLocation().add(0, 0.3, 0), bush, 4, 0.2);
                TwoFx.kill(d);
            }
            mine.remove(patch);
        });
        return true;
    }
}
