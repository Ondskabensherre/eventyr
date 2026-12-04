package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Whips, flails and the scythe: relay_overload, rift_tether, silken_cocoon, shackle_sweep and vein_harvest.
 */
final class TwoWhip implements Listener {

    private static final Color VOLT = Color.fromRGB(0xFFF07A);
    private static final Color RIFT = Color.fromRGB(0x8E3BFF);
    private static final Color SILK = Color.fromRGB(0xF2F2F2);
    private static final Color IRON = Color.fromRGB(0x6B6F75);
    private static final Color BLOOD = Color.fromRGB(0xB0101C);

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoWhip(), Eventyr.get());
        TwoFx.onShutdown(() -> { RELAY.clear(); TETHERS.clear(); BLEED_DMG.clear(); BLEED_UNTIL.clear(); });
        m.registerSignature("relay_overload", TwoWhip::relay);
        m.registerSignature("rift_tether", TwoWhip::riftTether);
        m.registerSignature("silken_cocoon", TwoWhip::cocoon);
        m.registerSignature("shackle_sweep", TwoWhip::shackle);
        m.registerSignature("vein_harvest", TwoWhip::veinHarvest);
        m.onUse(ctx -> {
            if (!"bleed".equals(ctx.ability().id) || ctx.target() == null) return;
            UUID id = ctx.target().getUniqueId();
            BLEED_DMG.put(id, ctx.num("damage", 1));
            BLEED_UNTIL.merge(id, TwoFx.now() + (long) (Math.max(1, ctx.num("seconds", 5)) * 20), Math::max);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        RELAY.remove(e.getPlayer().getUniqueId());
    }

    // ================================================================== relay_overload

    private static final Map<UUID, LinkedHashMap<LivingEntity, Long>> RELAY = new HashMap<>();

    private static boolean relay(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = ctx.target();
        if (t == null || !TwoFx.foe(c, t)) return false;
        long now = TwoFx.now();
        int window = (int) ctx.num("window", 80);
        double radius = ctx.num("radius", 12);
        LinkedHashMap<LivingEntity, Long> list = RELAY.computeIfAbsent(c.getUniqueId(), u -> new LinkedHashMap<>());
        list.entrySet().removeIf(en -> en.getValue() < now || !en.getKey().isValid() || en.getKey().isDead()
                || !en.getKey().getWorld().equals(c.getWorld()));
        list.remove(t);
        list.put(t, now + window);
        Location at = TwoFx.center(t);
        TwoFx.p(at, Particle.ELECTRIC_SPARK, 10, 0.3, 0.15);
        TwoFx.ringDust(t.getLocation().add(0, t.getHeight() + 0.25, 0), 0.4, VOLT, 0.8f);
        TwoFx.sound(at, Sound.BLOCK_COPPER_BULB_TURN_ON, 0.9f, 0.8f + list.size() * 0.25f);
        List<LivingEntity> charged = new ArrayList<>(list.keySet());
        if (charged.size() < 3) {
            TwoFx.bar(ctx.player(), "RELAY " + "●".repeat(charged.size()) + "○".repeat(3 - charged.size()), 0xFFF07A);
            return false;
        }
        List<LivingEntity> tri = charged.subList(charged.size() - 3, charged.size());
        for (int i = 0; i < 3; i++) {
            for (int j = i + 1; j < 3; j++) {
                if (tri.get(i).getLocation().distance(tri.get(j).getLocation()) > radius) {
                    TwoFx.bar(ctx.player(), "RELAY ●●● · too far apart", 0xB8A040);
                    return false;
                }
            }
        }
        list.clear();
        overload(c, new ArrayList<>(tri), ctx.num("damage", 10));
        TwoFx.bar(ctx.player(), "⚡ OVERLOAD ⚡", 0xFFF07A);
        return true;
    }

    private static void overload(LivingEntity c, List<LivingEntity> tri, double damage) {
        Set<LivingEntity> hit = new HashSet<>(tri);
        for (LivingEntity v : tri) {
            Damage.deal(c, v, damage);
            TwoFx.flash(TwoFx.center(v), VOLT);
        }
        for (int i = 0; i < 3; i++) {
            Location a = TwoFx.center(tri.get(i)), b = TwoFx.center(tri.get((i + 1) % 3));
            Vector d = b.toVector().subtract(a.toVector());
            double len = d.length();
            if (len < 0.1) continue;
            for (LivingEntity v : TwoFx.line(c, a, d, len, 0.8)) if (hit.add(v)) Damage.deal(c, v, damage);
        }
        TwoFx.sound(TwoFx.center(tri.getFirst()), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.4f, 1.2f);
        TwoFx.sound(TwoFx.center(tri.getFirst()), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.4f, 1.8f);
        TwoFx.loop(0, 2, t -> {
            if (t > 3) return false;
            for (int i = 0; i < 3; i++) {
                LivingEntity a = tri.get(i), b = tri.get((i + 1) % 3);
                if (!a.isValid() || !b.isValid() || !a.getWorld().equals(b.getWorld())) continue;
                TwoFx.arc(TwoFx.center(a), TwoFx.center(b), t % 2 == 0 ? VOLT : Color.WHITE, 1.0f);
            }
            return true;
        }, null);
    }

    // ================================================================== rift_tether

    private static final class Tether {
        final LivingEntity caster, a, b;
        final double share;
        long lastSnap;
        boolean done;

        Tether(LivingEntity caster, LivingEntity a, LivingEntity b, double share) { this.caster = caster; this.a = a; this.b = b; this.share = share; }

        LivingEntity other(LivingEntity e) { return e.equals(a) ? b : e.equals(b) ? a : null; }
    }

    private static final List<Tether> TETHERS = new ArrayList<>();
    private static boolean sharing;

    private static boolean riftTether(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 16);
        Location eye = c.getEyeLocation();
        Vector look = TwoFx.dir(ctx);
        List<LivingEntity> picks = new ArrayList<>();
        for (LivingEntity e : TwoFx.near(c, eye, range)) {
            Vector to = TwoFx.center(e).toVector().subtract(eye.toVector());
            double len = to.length();
            if (len < 0.1) continue;
            double ang = Math.toDegrees(to.normalize().angle(look));
            double slack = Math.toDegrees(Math.atan2(e.getWidth() / 2 + 0.5, len));
            if (ang <= 10 + slack && c.hasLineOfSight(e)) picks.add(e);
            if (picks.size() == 2) break;
        }
        if (picks.size() < 2) {
            TwoFx.bar(ctx.player(), "The lash needs two foes in line", 0x8E3BFF);
            return false;
        }
        Tether t = new Tether(c, picks.get(0), picks.get(1), ctx.num("share", 0.5));
        TETHERS.add(t);
        int duration = (int) ctx.num("duration", 100);
        double maxDist = ctx.num("max_distance", 8);
        double snap = ctx.num("snap_damage", 6);
        TwoFx.line(eye, TwoFx.center(t.a), 0.5, l -> TwoFx.dust(l, RIFT, 0.9f, 1, 0));
        TwoFx.sound(eye, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.8f, 1.6f);
        TwoFx.sound(t.a.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
        TwoFx.sound(t.b.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1f, 0.6f);
        for (LivingEntity e : picks) TwoFx.p(TwoFx.center(e), Particle.REVERSE_PORTAL, 20, 0.3, 0.05);
        TwoFx.loop(1, 2, i -> {
            if (t.done || i * 2 >= duration) return false;
            if (!t.a.isValid() || t.a.isDead() || !t.b.isValid() || t.b.isDead() || !t.a.getWorld().equals(t.b.getWorld())) return false;
            Location pa = TwoFx.center(t.a), pb = TwoFx.center(t.b);
            double dist = pa.distance(pb);
            TwoFx.line(pa, pb, Math.max(0.5, dist / 30), l -> TwoFx.dust(l, i % 4 < 2 ? RIFT : Color.fromRGB(0x4A1A8A), 0.8f, 1, 0));
            Location mid = pa.clone().add(pb).multiply(0.5);
            if (i % 3 == 0) TwoFx.p(mid, Particle.REVERSE_PORTAL, 3, 0.1, 0.02);
            if (dist > maxDist && TwoFx.now() - t.lastSnap >= 20) {
                t.lastSnap = TwoFx.now();
                for (LivingEntity e : List.of(t.a, t.b)) {
                    Vector to = mid.toVector().subtract(TwoFx.center(e).toVector()).normalize().multiply(1.1).setY(0.25);
                    TwoFx.push(e, to);
                    if (t.caster.isValid()) Damage.deal(t.caster, e, snap);
                    TwoFx.p(TwoFx.center(e), Particle.REVERSE_PORTAL, 15, 0.3, 0.1);
                }
                TwoFx.sound(mid, Sound.ITEM_TRIDENT_RETURN, 1.4f, 0.6f);
                TwoFx.sound(mid, Sound.BLOCK_CHAIN_BREAK, 1.2f, 0.5f);
            }
            return true;
        }, () -> {
            t.done = true;
            TETHERS.remove(t);
            if (t.a.isValid() && t.b.isValid() && t.a.getWorld().equals(t.b.getWorld())) {
                TwoFx.p(TwoFx.center(t.a).add(TwoFx.center(t.b)).multiply(0.5), Particle.PORTAL, 20, 0.5, 0.3);
            }
        });
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTetherHurt(EntityDamageEvent e) {
        if (sharing || TETHERS.isEmpty() || !(e.getEntity() instanceof LivingEntity v)) return;
        double dmg = e.getFinalDamage();
        if (dmg <= 0) return;
        for (Tether t : new ArrayList<>(TETHERS)) {
            if (t.done) continue;
            LivingEntity o = t.other(v);
            if (o == null || !o.isValid() || o.isDead() || !t.caster.isValid()) continue;
            sharing = true;
            try {
                Damage.deal(t.caster, o, dmg * t.share);
            } finally {
                sharing = false;
            }
            TwoFx.trail(TwoFx.center(v), TwoFx.center(o), RIFT, 6);
            TwoFx.p(TwoFx.center(o), Particle.REVERSE_PORTAL, 6, 0.2, 0.05);
        }
    }

    // ================================================================== silken_cocoon

    private static boolean cocoon(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = TwoFx.focus(ctx, ctx.num("range", 12));
        if (t == null) {
            TwoFx.bar(ctx.player(), "No prey in reach", 0xDDDDDD);
            return false;
        }
        double damage = ctx.num("damage", 6);
        int poison = (int) ctx.num("poison_ticks", 60);
        Location eye = c.getEyeLocation();
        TwoFx.line(eye, TwoFx.center(t), 0.4, l -> {
            TwoFx.dust(l, SILK, 0.7f, 1, 0);
            if (TwoFx.rnd().nextInt(4) == 0) TwoFx.p(l, Particle.ITEM_COBWEB, 1, 0.02, 0);
        });
        TwoFx.sound(eye, Sound.ENTITY_SPIDER_AMBIENT, 1f, 0.6f);
        TwoFx.sound(t.getLocation(), Sound.BLOCK_COBWEB_PLACE, 1.4f, 0.8f);
        if (TwoFx.isBoss(t)) {
            burst(c, t, damage, poison, List.of());
            return true;
        }
        int ticks = (int) (t instanceof Player ? ctx.num("player_root_ticks", 30) : ctx.num("root_ticks", 40));
        TwoHold.hold(t, ticks);
        float w = (float) t.getWidth() + 0.35f, h = (float) t.getHeight() + 0.25f;
        Location mid = t.getLocation().add(0, h / 2 - 0.1, 0);
        BlockDisplay web1 = TwoFx.blockDisplay(mid, Material.COBWEB.createBlockData(), 0.01f);
        BlockDisplay web2 = TwoFx.blockDisplay(mid, Material.COBWEB.createBlockData(), 0.01f);
        BlockDisplay shell = TwoFx.blockDisplay(mid, Material.WHITE_STAINED_GLASS.createBlockData(), 0.01f);
        TwoFx.morphCentered(web1, new Quaternionf(), new Vector3f(w, h, w), 5);
        TwoFx.morphCentered(web2, new Quaternionf().rotateY((float) Math.PI / 4), new Vector3f(w * 0.95f, h * 1.02f, w * 0.95f), 6);
        TwoFx.morphCentered(shell, new Quaternionf(), new Vector3f(w - 0.05f, h - 0.05f, w - 0.05f), 7);
        List<BlockDisplay> parts = List.of(web1, web2, shell);
        if (t instanceof Player vp) TwoFx.bar(vp, "You are cocooned in silk!", 0xDDDDDD);
        TwoFx.loop(4, 4, i -> {
            if (!t.isValid() || t.isDead() || i * 4 >= ticks) return false;
            TwoFx.p(mid, Particle.ITEM_COBWEB, 2, w * 0.4, 0.02);
            return true;
        }, () -> burst(c, t, damage, poison, parts));
        return true;
    }

    private static void burst(LivingEntity c, LivingEntity t, double damage, int poison, List<BlockDisplay> parts) {
        for (BlockDisplay d : parts) {
            if (!d.isValid()) continue;
            TwoFx.morphCentered(d, new Quaternionf().rotateY(1.2f), new Vector3f(0.01f), 4);
            TwoFx.later(4, () -> TwoFx.kill(d));
        }
        if (!t.isValid() || t.isDead()) return;
        TwoHold.release(t);
        Location at = TwoFx.center(t);
        TwoFx.p(at, Particle.ITEM_COBWEB, 30, 0.5, 0.1);
        TwoFx.dust(at, Color.fromRGB(0x6BCB3A), 1.4f, 14, 0.5);
        TwoFx.sound(at, Sound.BLOCK_COBWEB_BREAK, 1.6f, 0.7f);
        TwoFx.sound(at, Sound.ENTITY_SPIDER_DEATH, 0.5f, 1.4f);
        if (c.isValid()) Damage.deal(c, t, damage);
        TwoFx.effect(t, PotionEffectType.POISON, poison, 1);
    }

    // ================================================================== shackle_sweep

    private static final class Chain {
        final LivingEntity v;
        final long until;
        long lastYank;

        Chain(LivingEntity v, long until) { this.v = v; this.until = until; }
    }

    private static boolean shackle(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 4);
        int spin = (int) Math.max(5, ctx.num("spin_ticks", 20));
        int chainTicks = (int) ctx.num("chain_ticks", 60);
        double leash = ctx.num("leash", 5);
        double yank = ctx.num("yank_damage", 2);
        double damage = (ctx.def() != null ? ctx.def().stat("damage", 8) : 8) * 0.5;
        String model = ctx.def() != null ? ctx.def().id : "dungeoneers_flail";
        ItemDisplay flail = TwoFx.itemDisplay(c.getLocation().add(0, 1, 0), TwoFx.itemModel(model), 1.1f);
        Map<UUID, Chain> chains = new LinkedHashMap<>();
        TwoFx.sound(c.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.2f, 0.6f);
        TwoFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> flail.getLocation(), t -> {
            if (!c.isValid() || c.isDead() || t >= spin) return false;
            double a = t * (Math.PI * 2 / 10);
            Location hub = c.getLocation().add(0, 1.0, 0);
            Location head = hub.clone().add(Math.cos(a) * (radius - 1), 0.2 * Math.sin(a * 2), Math.sin(a) * (radius - 1));
            head.setYaw((float) Math.toDegrees(a));
            flail.teleport(head);
            TwoFx.line(hub, head, 0.5, l -> TwoFx.dust(l, IRON, 0.7f, 1, 0));
            if (t % 2 == 0) TwoFx.p(head, Particle.SWEEP_ATTACK, 1, 0, 0);
            if (t % 4 == 0) {
                TwoFx.sound(head, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 0.7f);
                TwoFx.sound(head, Sound.BLOCK_CHAIN_STEP, 1f, 0.8f);
            }
            if (t % 5 == 0) {
                for (LivingEntity v : TwoFx.near(c, c.getLocation(), radius)) {
                    if (chains.containsKey(v.getUniqueId())) continue;
                    Damage.deal(c, v, damage);
                    chains.put(v.getUniqueId(), new Chain(v, TwoFx.now() + chainTicks));
                    TwoFx.p(TwoFx.center(v), Particle.CRIT, 10, 0.3, 0.2);
                    TwoFx.sound(v.getLocation(), Sound.BLOCK_CHAIN_HIT, 1.2f, 0.8f);
                }
            }
            return true;
        }), () -> {
            TwoFx.kill(flail);
            if (chains.isEmpty()) return;
            chained(c, chains, leash, yank);
        });
        return true;
    }

    private static void chained(LivingEntity c, Map<UUID, Chain> chains, double leash, double yank) {
        TwoFx.loop(0, 2, t -> {
            long now = TwoFx.now();
            boolean broken = !c.isValid() || c.isDead() || (c instanceof Player p && !TwoFx.wields(p, "shackle_sweep"));
            if (broken) {
                for (Chain ch : chains.values()) if (ch.v.isValid()) TwoFx.sound(ch.v.getLocation(), Sound.BLOCK_CHAIN_BREAK, 1f, 0.9f);
                return false;
            }
            chains.values().removeIf(ch -> ch.until < now || !ch.v.isValid() || ch.v.isDead() || !ch.v.getWorld().equals(c.getWorld()));
            if (chains.isEmpty()) return false;
            Location hub = TwoFx.center(c);
            for (Chain ch : chains.values()) {
                Location to = TwoFx.center(ch.v);
                double dist = hub.distance(to);
                TwoFx.line(hub, to, Math.max(0.6, dist / 20), l -> TwoFx.p(l, Particle.CRIT, 1, 0, 0));
                if (dist > leash && now - ch.lastYank >= 20) {
                    ch.lastYank = now;
                    Vector pull = hub.toVector().subtract(to.toVector()).normalize().multiply(0.8).setY(0.2);
                    TwoFx.push(ch.v, pull);
                    Damage.deal(c, ch.v, yank);
                    TwoFx.sound(to, Sound.BLOCK_CHAIN_PLACE, 1.2f, 0.6f);
                    TwoFx.sound(hub, Sound.ITEM_LEAD_TIED, 0.9f, 0.6f);
                }
            }
            return true;
        }, null);
    }

    // ================================================================== vein_harvest

    private static final Map<UUID, Double> BLEED_DMG = new HashMap<>();
    private static final Map<UUID, Long> BLEED_UNTIL = new HashMap<>();
    private static Field bleedField;
    private static boolean bleedLookup;

    /** The library bleed state (uuid -> {seconds left}); read reflectively since the library keeps it private. */
    @SuppressWarnings("unchecked")
    private static Map<UUID, int[]> libraryBleeds() {
        if (!bleedLookup) {
            bleedLookup = true;
            try {
                bleedField = Class.forName("dk.ondskabensherre.eventyr.ability.lib.OnHitAbilities").getDeclaredField("BLEEDING");
                bleedField.setAccessible(true);
            } catch (ReflectiveOperationException | RuntimeException e) {
                bleedField = null;
            }
        }
        if (bleedField == null) return null;
        try {
            return (Map<UUID, int[]>) bleedField.get(null);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Remaining bleed damage on {@code e}, consuming the bleed when {@code consume}. */
    private static double bleedLeft(LivingEntity e, boolean consume) {
        UUID id = e.getUniqueId();
        double perTick = BLEED_DMG.getOrDefault(id, 1.0);
        Map<UUID, int[]> lib = libraryBleeds();
        if (lib != null) {
            int[] state = lib.get(id);
            if (state == null || state[0] <= 0) return 0;
            double left = state[0] * perTick;
            if (consume) state[0] = 0;
            return left;
        }
        Long until = BLEED_UNTIL.get(id);
        if (until == null || until <= TwoFx.now()) return 0;
        double left = Math.ceil((until - TwoFx.now()) / 20.0) * perTick;
        if (consume) BLEED_UNTIL.remove(id);
        return left;
    }

    private static boolean veinHarvest(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location from = ctx.target() != null ? ctx.target().getLocation() : c.getLocation();
        double total = 0;
        List<LivingEntity> reaped = new ArrayList<>();
        for (LivingEntity v : TwoFx.near(c, c.getLocation(), ctx.num("radius", 10))) {
            if (v.equals(ctx.target())) continue;
            double left = bleedLeft(v, false);
            if (left <= 0) continue;
            bleedLeft(v, true);
            BLEED_UNTIL.remove(v.getUniqueId());
            Damage.deal(c, v, left);
            total += left;
            reaped.add(v);
        }
        if (reaped.isEmpty()) return false;
        double heal = Math.min(20, total * ctx.num("heal_percent", 0.5));
        TwoFx.heal(c, heal);
        for (LivingEntity v : reaped) {
            Location at = TwoFx.center(v);
            for (int i = 0; i < 4; i++) TwoFx.trail(at.clone().add(TwoFx.rnd().nextGaussian() * 0.2, 0, TwoFx.rnd().nextGaussian() * 0.2), TwoFx.center(c), BLOOD, 10 + i * 3);
            TwoFx.dust(at, BLOOD, 1.6f, 10, 0.35);
            TwoFx.p(at, Particle.DAMAGE_INDICATOR, 3, 0.2, 0.05);
        }
        TwoFx.later(12, () -> {
            if (!c.isValid()) return;
            TwoFx.dust(TwoFx.center(c), BLOOD, 1.4f, 14, 0.45);
            TwoFx.p(c.getLocation().add(0, 1.8, 0), Particle.HEART, Math.max(1, (int) (heal / 4)), 0.3, 0);
        });
        TwoFx.sound(from, Sound.BLOCK_SCULK_CATALYST_BLOOM, 1.2f, 0.6f);
        TwoFx.sound(c.getLocation(), Sound.ENTITY_WITCH_DRINK, 1f, 0.6f);
        TwoFx.bar(ctx.player(), "Vein Harvest · " + reaped.size() + " reaped · +" + String.format(java.util.Locale.ROOT, "%.1f", heal / 2) + "❤", 0xD11F1F);
        return true;
    }
}
