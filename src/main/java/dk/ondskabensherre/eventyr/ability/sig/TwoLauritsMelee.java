package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Laurits' secret melee weapons: Absolute Zero (shatterpoint), Soul Piercer (reapers_mark), Apocalypse
 * (reckoning), Solstice (the_sun_god), Tempest (skewer_rush) and Gungnir (unerring_throw).
 */
final class TwoLauritsMelee implements Listener {

    private static final Color ICE = Color.fromRGB(0xA8E8FF);
    private static final Color SOUL = Color.fromRGB(0x5FF0E6);
    private static final Color BLOOD = Color.fromRGB(0x9E0B0B);
    private static final Color SUN = Color.fromRGB(0xFFC83A);
    private static final Color GOLD = Color.fromRGB(0xFFD86B);
    private static final NamespacedKey STACKS = Keys.key("apocalypse_stacks");
    private static final NamespacedKey SPEED_MOD = Keys.key("apocalypse_speed");
    private static final NamespacedKey ENERGY = Keys.key("solstice_energy");
    private static final NamespacedKey ABSORB_MOD = Keys.key("soul_absorb");

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoLauritsMelee(), Eventyr.get());
        TwoFx.onShutdown(TwoLauritsMelee::shutdown);
        m.registerSignature("shatterpoint", TwoLauritsMelee::shatter);
        m.registerSignature("reapers_mark", TwoLauritsMelee::reapersMark);
        Apocalypse.register(m);
        m.registerSignature("the_sun_god", TwoLauritsMelee::sunGod);
        m.registerSignature("skewer_rush", TwoLauritsMelee::skewerRush);
        m.registerSignature("unerring_throw", TwoLauritsMelee::unerringThrow);
    }

    // ------------------------------------------------------------------ shared hit listener

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Player p = TwoFx.melee(e);
        if (p == null || !(e.getEntity() instanceof LivingEntity v) || !TwoFx.foe(p, v)) return;
        if (TwoFx.wields(p, "shatterpoint")) frostHit(p, v);
        else if (TwoFx.wields(p, "reapers_mark")) soulHit(p, v, e);
        else if (TwoFx.wields(p, "reckoning")) {
            Apocalypse.hit(p,v,e);
        } else if (TwoFx.wields(p, "the_sun_god")) solarHit(p);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onReckoningHeal(EntityDamageByEntityEvent e) { Apocalypse.lifesteal(e); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Dash d = DASH.remove(id);
        if (d != null) d.carried.clear();
        Apocalypse.quit(e.getPlayer());
    }

    private static void shutdown() {
        for (Frost f : new ArrayList<>(FROST.values())) endFrost(f, false);
        FROST.clear();
        for (Steal s : new ArrayList<>(STEALS)) s.undo();
        STEALS.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Apocalypse.quit(p);
            AttributeInstance a = p.getAttribute(Attribute.MAX_ABSORPTION);
            if (a != null) a.removeModifier(ABSORB_MOD);
        }
        MARKS.clear();
        SUNS.clear();
        DASH.clear();
    }

    // ================================================================== Absolute Zero (shatterpoint)

    private static final class Frost {
        final LivingEntity victim;
        UUID attacker;
        double meter;
        long lastHit;
        TextDisplay bar;
        boolean statue;
        long statueUntil;
        final List<BlockDisplay> ice = new ArrayList<>();

        Frost(LivingEntity victim) { this.victim = victim; }
    }

    private static final Map<UUID, Frost> FROST = new HashMap<>();
    private static boolean frostTicking;

    private static void frostHit(Player p, LivingEntity v) {
        Frost f = FROST.computeIfAbsent(v.getUniqueId(), u -> new Frost(v));
        if (f.statue) return;
        f.attacker = p.getUniqueId();
        f.lastHit = TwoFx.now();
        f.meter = Math.min(100, f.meter + TwoFx.param("shatterpoint", "meter_per_hit", 25));
        Location at = TwoFx.center(v);
        TwoFx.p(at, Particle.SNOWFLAKE, 6, 0.3, 0.02);
        TwoFx.sound(at, Sound.BLOCK_POWDER_SNOW_STEP, 0.9f, 0.7f + (float) f.meter / 140f);
        if (f.bar == null || !f.bar.isValid()) {
            f.bar = TwoFx.textDisplay(v.getLocation().add(0, v.getHeight() + 0.5, 0), Component.empty(), 0.8f);
            f.bar.setVisibleByDefault(false);
            f.bar.setTransformation(new org.bukkit.util.Transformation(new Vector3f(0, 0.45f, 0), new Quaternionf(), new Vector3f(0.8f), new Quaternionf()));
            v.addPassenger(f.bar);
        }
        p.showEntity(Eventyr.get(), f.bar);
        f.bar.text(frostBar(f.meter));
        if (f.meter >= 100) encase(f);
        startFrostTicker();
    }

    private static Component frostBar(double meter) {
        int cells = 10, n = (int) Math.round(meter / 10);
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        for (int i = 0; i < cells; i++) (i < n ? a : b).append(i < n ? '█' : '░');
        return Component.text("❄ ", TextColor.color(0xDFF6FF))
                .append(Component.text(a.toString(), TextColor.color(0x7FD8FF)))
                .append(Component.text(b.toString(), TextColor.color(0x3A4A58)))
                .append(Component.text(" " + (int) meter + "%", TextColor.color(0xBFEFFF)));
    }

    private static void encase(Frost f) {
        LivingEntity v = f.victim;
        int ticks = (int) TwoFx.param("shatterpoint", "statue_ticks", 80);
        boolean boss = TwoFx.isBoss(v);
        f.statue = true;
        f.statueUntil = TwoFx.now() + (boss ? ticks / 2 : ticks);
        if (boss) TwoHold.root(v, ticks / 2);
        else TwoHold.hold(v, ticks);
        if (f.bar != null && f.bar.isValid()) f.bar.text(Component.text("❄ FROZEN ❄", TextColor.color(0xDFF6FF)));
        float w = (float) v.getWidth() + 0.5f, h = (float) v.getHeight() + 0.35f;
        Location c = v.getLocation().add(0, h / 2 - 0.1, 0);
        BlockDisplay box = TwoFx.blockDisplay(c, Material.ICE.createBlockData(), new Vector3f(0.01f));
        TwoFx.morphCentered(box, new Quaternionf(), new Vector3f(w, h, w), 4);
        f.ice.add(box);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i + TwoFx.rnd().nextDouble() * 0.6;
            Location at = v.getLocation().add(Math.cos(a) * w * 0.55, 0.35, Math.sin(a) * w * 0.55);
            BlockDisplay shard = TwoFx.blockDisplay(at, (i % 2 == 0 ? Material.PACKED_ICE : Material.BLUE_ICE).createBlockData(), new Vector3f(0.01f));
            Quaternionf q = new Quaternionf().rotateY((float) -a).rotateX((float) Math.toRadians(25 + TwoFx.rnd().nextInt(25))).rotateZ((float) Math.toRadians(TwoFx.rnd().nextInt(30) - 15));
            TwoFx.morphCentered(shard, q, new Vector3f(0.32f, 0.9f + TwoFx.rnd().nextFloat() * 0.5f, 0.32f), 5);
            f.ice.add(shard);
        }
        TwoFx.p(c, Particle.SNOWFLAKE, 40, w * 0.5, 0.1);
        TwoFx.block(c, Material.ICE.createBlockData(), 24, w * 0.4);
        TwoFx.sound(c, Sound.BLOCK_GLASS_PLACE, 1.2f, 0.6f);
        TwoFx.sound(c, Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 0.8f);
        TwoFx.sound(c, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.6f);
        if (v instanceof Player vp) TwoFx.bar(vp, "You are frozen solid!", 0x7FD8FF);
        Player att = Bukkit.getPlayer(f.attacker);
        if (att != null) TwoFx.bar(att, "❄ Frozen! Right-click the statue to shatter it", 0x7FD8FF);
    }

    private static void startFrostTicker() {
        if (frostTicking) return;
        frostTicking = true;
        TwoFx.loop(1, 1, t -> {
            long now = TwoFx.now();
            for (Frost f : new ArrayList<>(FROST.values())) {
                LivingEntity v = f.victim;
                if (!v.isValid() || v.isDead()) { endFrost(f, false); continue; }
                if (f.bar != null && f.bar.isValid() && f.bar.getVehicle() == null) { TwoFx.kill(f.bar); f.bar = null; }
                if (f.statue) {
                    v.setFreezeTicks(Math.max(v.getFreezeTicks(), 150));
                    if (t % 6 == 0) TwoFx.p(TwoFx.center(v), Particle.SNOWFLAKE, 2, v.getWidth() * 0.5, 0.01);
                    if (now >= f.statueUntil) endFrost(f, true);
                } else if (t % 5 == 0 && now - f.lastHit > 100) {
                    f.meter -= 5;
                    if (f.meter <= 0) endFrost(f, false);
                    else if (f.bar != null && f.bar.isValid()) f.bar.text(frostBar(f.meter));
                }
            }
            return !FROST.isEmpty();
        }, () -> frostTicking = false);
    }

    /** Ends the frost state; {@code melt} lets the ice melt away visibly. */
    private static void endFrost(Frost f, boolean melt) {
        FROST.remove(f.victim.getUniqueId(), f);
        if (f.statue && f.victim.isValid()) TwoHold.release(f.victim);
        if (f.bar != null) TwoFx.kill(f.bar);
        for (BlockDisplay d : f.ice) {
            if (melt && d.isValid()) {
                TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(0.01f), 8);
                TwoFx.later(8, () -> TwoFx.kill(d));
            } else TwoFx.kill(d);
        }
        if (melt && f.victim.isValid()) {
            TwoFx.sound(f.victim.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.6f, 1.5f);
            TwoFx.p(TwoFx.center(f.victim), Particle.DRIPPING_WATER, 10, 0.4, 0);
        }
        f.ice.clear();
    }

    private static boolean shatter(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Frost pick = null;
        double best = Math.cos(Math.toRadians(20));
        Location eye = c.getEyeLocation();
        Vector look = TwoFx.dir(ctx);
        for (Frost f : FROST.values()) {
            if (!f.statue || !f.victim.getWorld().equals(c.getWorld()) || !TwoFx.foe(c, f.victim)) continue;
            Vector to = TwoFx.center(f.victim).toVector().subtract(eye.toVector());
            if (to.length() > 6 + f.victim.getWidth()) continue;
            double dot = to.normalize().dot(look);
            if (dot > best) { best = dot; pick = f; }
        }
        if (pick == null) {
            TwoFx.bar(ctx.player(), "Look at a frozen statue to shatter it", 0x7FD8FF);
            return false;
        }
        LivingEntity v = pick.victim;
        Location at = TwoFx.center(v);
        List<BlockDisplay> ice = new ArrayList<>(pick.ice);
        pick.ice.clear();
        endFrost(pick, false);
        for (BlockDisplay d : ice) {
            if (!d.isValid()) continue;
            Vector out = d.getLocation().toVector().subtract(at.toVector());
            if (out.lengthSquared() < 1e-3) out = new Vector(0, 1, 0);
            out.normalize().multiply(1.6);
            TwoFx.morph(d, new Vector3f((float) out.getX(), (float) out.getY() + 0.6f, (float) out.getZ()),
                    new Quaternionf().rotateXYZ(TwoFx.rnd().nextFloat() * 3, TwoFx.rnd().nextFloat() * 3, 0), new Vector3f(0.05f), 6);
            TwoFx.later(6, () -> TwoFx.kill(d));
        }
        Damage.deal(c, v, ctx.num("shatter_damage", 20));
        TwoFx.block(at, Material.ICE.createBlockData(), 50, 0.6);
        TwoFx.p(at, Particle.SNOWFLAKE, 50, 0.5, 0.25);
        TwoFx.flash(at, ICE);
        TwoFx.sound(at, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.6f);
        TwoFx.sound(at, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1.4f, 0.8f);
        TwoFx.sound(at, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.2f, 0.6f);
        int shards = (int) Math.max(1, ctx.num("shard_count", 10));
        double shardDamage = ctx.num("shard_damage", 5);
        List<LivingEntity> foes = TwoFx.near(c, at, 8);
        foes.remove(v);
        for (int i = 0; i < shards; i++) {
            LivingEntity aim = foes.isEmpty() ? null : foes.get(i % foes.size());
            Vector d;
            if (aim != null) d = TwoFx.center(aim).toVector().subtract(at.toVector()).normalize();
            else d = new Vector(Math.cos(Math.PI * 2 * i / shards), 0.15, Math.sin(Math.PI * 2 * i / shards)).normalize();
            d.add(new Vector(TwoFx.rnd().nextGaussian() * 0.15, TwoFx.rnd().nextDouble() * 0.2, TwoFx.rnd().nextGaussian() * 0.15)).normalize();
            Location from = at.clone().add(d.clone().multiply(0.6));
            BlockDisplay shard = TwoFx.blockDisplay(from, Material.BLUE_ICE.createBlockData(), new Vector3f(0.14f, 0.14f, 0.6f));
            TwoMissile mis = new TwoMissile(c, from, d).speed(1.1).range(11).radius(0.35)
                    .visual(shard, true).ignore(Set.of(v))
                    .trail(l -> { if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(l, Particle.SNOWFLAKE, 1, 0, 0); })
                    .impact((l, hit, face) -> {
                        TwoFx.kill(shard);
                        TwoFx.block(l, Material.ICE.createBlockData(), 6, 0.15);
                        if (hit != null) {
                            Damage.deal(c, hit, shardDamage);
                            TwoFx.effect(hit, PotionEffectType.SLOWNESS, 40, 1);
                            TwoFx.sound(l, Sound.BLOCK_GLASS_HIT, 0.8f, 1.6f);
                        }
                    });
            if (aim != null) mis.homing(aim, 0.3);
            mis.launch();
        }
        return true;
    }

    // ================================================================== Soul Piercer (reapers_mark)

    private record Mark(UUID caster, LivingEntity target, ItemDisplay skull, long until) {}

    private static final Map<UUID, Mark> MARKS = new HashMap<>(); // caster -> mark

    private static final class Steal {
        final LivingEntity victim;
        final NamespacedKey key;
        final Player attacker;
        final double amount;
        boolean done;

        Steal(LivingEntity victim, NamespacedKey key, Player attacker, double amount) {
            this.victim = victim; this.key = key; this.attacker = attacker; this.amount = amount;
        }

        void undo() {
            if (done) return;
            done = true;
            AttributeInstance a = victim.getAttribute(Attribute.MAX_HEALTH);
            if (a != null) a.removeModifier(key);
            ABSORB_POOL.merge(attacker.getUniqueId(), -amount, Double::sum);
            refreshAbsorb(attacker);
        }
    }

    private static final List<Steal> STEALS = new ArrayList<>();
    private static final Map<UUID, Double> ABSORB_POOL = new HashMap<>();
    private static int stealSeq;

    private static void soulHit(Player p, LivingEntity v, EntityDamageByEntityEvent e) {
        Mark m = MARKS.get(p.getUniqueId());
        if (m != null && m.target().equals(v) && m.until() >= TwoFx.now()) {
            double max = TwoFx.maxHealth(v);
            if (v.getHealth() <= max * TwoFx.param("reapers_mark", "threshold", 0.25)) {
                if (TwoFx.isBoss(v)) {
                    e.setDamage(e.getDamage() * TwoFx.param("reapers_mark", "boss_mult", 2.0));
                    TwoFx.p(TwoFx.center(v), Particle.SCULK_SOUL, 8, 0.4, 0.05);
                    TwoFx.sound(v.getLocation(), Sound.ENTITY_WITHER_SKELETON_HURT, 1f, 0.5f);
                } else {
                    e.setDamage(v.getHealth() + v.getAbsorptionAmount() + 1000);
                    execute(p, v, m);
                    return;
                }
            }
        }
        int stacks = 0;
        for (Steal s : STEALS) if (!s.done && s.victim.equals(v)) stacks++;
        if (stacks >= 10) return;
        AttributeInstance a = v.getAttribute(Attribute.MAX_HEALTH);
        if (a == null) return;
        double amount = a.getBaseValue() * TwoFx.param("reapers_mark", "steal_percent", 0.05);
        if (amount <= 0) return;
        NamespacedKey key = Keys.key("soul_steal_" + (++stealSeq));
        a.addTransientModifier(new AttributeModifier(key, -amount, AttributeModifier.Operation.ADD_NUMBER));
        if (v.getHealth() > a.getValue()) v.setHealth(Math.max(0.5, a.getValue()));
        Steal s = new Steal(v, key, p, amount);
        STEALS.add(s);
        ABSORB_POOL.merge(p.getUniqueId(), amount, Double::sum);
        refreshAbsorb(p);
        p.setAbsorptionAmount(Math.min(capAbsorb(p), p.getAbsorptionAmount() + amount));
        TwoFx.trail(TwoFx.center(v), TwoFx.center(p), SOUL, 10);
        TwoFx.trail(TwoFx.center(v).add(0, 0.3, 0), p.getEyeLocation(), Color.fromRGB(0x2FA8A0), 12);
        TwoFx.p(TwoFx.center(v), Particle.SOUL, 2, 0.2, 0.02);
        TwoFx.later((long) (TwoFx.param("reapers_mark", "steal_seconds", 20) * 20), () -> {
            s.undo();
            STEALS.remove(s);
        });
    }

    private static double capAbsorb(Player p) {
        return Math.min(20, Math.max(0, ABSORB_POOL.getOrDefault(p.getUniqueId(), 0.0)));
    }

    private static void refreshAbsorb(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_ABSORPTION);
        if (a == null) return;
        a.removeModifier(ABSORB_MOD);
        double cap = capAbsorb(p);
        if (cap > 0) a.addTransientModifier(new AttributeModifier(ABSORB_MOD, cap, AttributeModifier.Operation.ADD_NUMBER));
        if (p.getAbsorptionAmount() > a.getValue()) p.setAbsorptionAmount(a.getValue());
    }

    private static void execute(Player p, LivingEntity v, Mark m) {
        clearMark(p.getUniqueId());
        Location at = TwoFx.center(v);
        TwoFx.p(at, Particle.SCULK_SOUL, 30, 0.4, 0.08);
        TwoFx.p(at, Particle.SOUL, 20, 0.5, 0.05);
        TwoFx.flash(at, SOUL);
        for (int i = 0; i < 6; i++) TwoFx.trail(at, p.getEyeLocation(), SOUL, 8 + i * 2);
        TwoFx.sound(at, Sound.ENTITY_WITHER_SKELETON_DEATH, 1.2f, 0.5f);
        TwoFx.sound(at, Sound.PARTICLE_SOUL_ESCAPE, 2f, 0.6f);
        TwoFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 0.4f, 1.8f);
        TextDisplay t = TwoFx.textDisplay(at.clone().add(0, v.getHeight() / 2 + 0.6, 0),
                Component.text("☠ EXECUTED ☠", TextColor.color(0x5FF0E6)), 0.1f);
        TwoFx.morph(t, new Vector3f(0, 0.4f, 0), new Quaternionf(), new Vector3f(1.6f), 6);
        TwoFx.later(30, () -> TwoFx.kill(t));
    }

    private static void clearMark(UUID caster) {
        Mark old = MARKS.remove(caster);
        if (old != null) TwoFx.kill(old.skull());
    }

    private static boolean reapersMark(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = TwoFx.focus(ctx, 20);
        if (t == null) {
            TwoFx.bar(ctx.player(), "No soul to mark", 0x5FF0E6);
            return false;
        }
        clearMark(c.getUniqueId());
        ItemDisplay skull = TwoFx.itemDisplay(t.getLocation().add(0, t.getHeight() + 0.5, 0), new ItemStack(Material.WITHER_SKELETON_SKULL), 0.55f);
        skull.setTransformation(new org.bukkit.util.Transformation(new Vector3f(0, 0.55f, 0), new Quaternionf(), new Vector3f(0.55f), new Quaternionf()));
        t.addPassenger(skull);
        long until = TwoFx.now() + 300;
        Mark m = new Mark(c.getUniqueId(), t, skull, until);
        MARKS.put(c.getUniqueId(), m);
        TwoFx.trail(TwoFx.center(c), TwoFx.center(t), SOUL, 8);
        TwoFx.p(TwoFx.center(t), Particle.SCULK_SOUL, 12, 0.3, 0.04);
        TwoFx.sound(t.getLocation(), Sound.ENTITY_WITHER_SKELETON_AMBIENT, 1f, 0.5f);
        TwoFx.sound(t.getLocation(), Sound.PARTICLE_SOUL_ESCAPE, 2f, 0.8f);
        if (ctx.player() != null) TwoFx.bar(ctx.player(), "☠ Marked for reaping", 0x5FF0E6);
        double threshold = ctx.num("threshold", 0.25);
        TwoFx.loop(5, 5, i -> {
            if (MARKS.get(c.getUniqueId()) != m) return false;
            if (!t.isValid() || t.isDead() || TwoFx.now() > until || !skull.isValid() || skull.getVehicle() == null) {
                clearMark(c.getUniqueId());
                return false;
            }
            boolean low = t.getHealth() <= TwoFx.maxHealth(t) * threshold;
            skull.setGlowing(low);
            if (low) skull.setGlowColorOverride(Color.fromRGB(0xFF2A2A));
            TwoFx.p(t.getLocation().add(0, t.getHeight() + 0.9, 0), Particle.SOUL, 1, 0.12, 0.01);
            if (low && i % 4 == 0) TwoFx.p(TwoFx.center(t), Particle.SCULK_SOUL, 2, 0.3, 0.02);
            return true;
        }, null);
        return true;
    }

    // ================================================================== Apocalypse (reckoning)

    @EventHandler public void onKill(EntityDeathEvent e) { Apocalypse.kill(e); }
    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Apocalypse.death(e.getPlayer());
        if (!dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e.getPlayer())) ENERGY_MAP.remove(e.getPlayer().getUniqueId());
    }

    // ================================================================== Solstice (the_sun_god)

    private static final Map<UUID, Integer> ENERGY_MAP = new HashMap<>();
    private static final Set<UUID> SUNS = new java.util.HashSet<>();

    private static int energy(Player p) {
        Integer e = ENERGY_MAP.get(p.getUniqueId());
        if (e == null) {
            e = p.getPersistentDataContainer().getOrDefault(ENERGY, PersistentDataType.INTEGER, 0);
            ENERGY_MAP.put(p.getUniqueId(), e);
        }
        return e;
    }

    private static void setEnergy(Player p, int e) {
        ENERGY_MAP.put(p.getUniqueId(), e);
        p.getPersistentDataContainer().set(ENERGY, PersistentDataType.INTEGER, e);
    }

    private static void solarHit(Player p) {
        if (SUNS.contains(p.getUniqueId())) return;
        int before = energy(p);
        int e = Math.min(100, before + (int) TwoFx.param("the_sun_god", "energy_per_hit", 10));
        setEnergy(p, e);
        sunBar(p, e);
        TwoFx.p(p.getLocation().add(0, 1.2, 0), Particle.WAX_ON, 3, 0.3, 0.05);
        if (e >= 100 && before < 100) {
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.6f);
            TwoFx.p(p.getLocation().add(0, 1, 0), Particle.FLAME, 20, 0.4, 0.05);
        }
    }

    private static void sunBar(Player p, int e) {
        if (e >= 100) {
            TwoFx.bar(p, "☀ SOLAR ENERGY FULL ☀  right-click to summon the sun", 0xFFE14A);
            return;
        }
        TwoFx.bar(p, "☀ " + TwoFx.meter(e / 100.0, 20, '▮', '▯') + " " + e + "%", 0xFFB020);
    }

    private static boolean sunGod(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || SUNS.contains(p.getUniqueId())) return false;
        int e = energy(p);
        if (e < 100) {
            sunBar(p, e);
            return false;
        }
        setEnergy(p, 0);
        SUNS.add(p.getUniqueId());
        int duration = (int) ctx.num("duration", 100);
        double radius = ctx.num("radius", 8);
        double tick = ctx.num("tick_damage", 3);
        double boom = ctx.num("explosion_damage", 20);
        Location at = sunSpot(p);
        BlockDisplay core = TwoFx.blockDisplay(at, Material.SHROOMLIGHT.createBlockData(), 0.01f);
        core.setGlowing(true);
        core.setGlowColorOverride(Color.fromRGB(0xFFB020));
        BlockDisplay corona = TwoFx.blockDisplay(at, Material.ORANGE_STAINED_GLASS.createBlockData(), 0.01f);
        BlockDisplay flare = TwoFx.blockDisplay(at, Material.YELLOW_STAINED_GLASS.createBlockData(), 0.01f);
        for (BlockDisplay d : List.of(core, corona, flare)) d.setTeleportDuration(2);
        TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(1.3f), 8);
        TwoFx.morphCentered(corona, new Quaternionf(), new Vector3f(1.9f), 10);
        TwoFx.morphCentered(flare, new Quaternionf(), new Vector3f(2.5f), 12);
        boolean[] alive = {true};
        float[] grow = {1};
        TwoFx.later(12, () -> {
            TwoFx.spin(core, new Vector3f(0.2f, 1, 0.3f), 0.08f, new Vector3f(1.3f), new Quaternionf(), true, i -> alive[0] && grow[0] == 1);
            TwoFx.spin(corona, new Vector3f(1, 0.4f, 0), -0.06f, new Vector3f(1.9f), new Quaternionf(), true, i -> alive[0] && grow[0] == 1);
            TwoFx.spin(flare, new Vector3f(0, 1, 1), 0.04f, new Vector3f(2.5f), new Quaternionf(), true, i -> alive[0] && grow[0] == 1);
        });
        TwoFx.sound(at, Sound.BLOCK_BEACON_ACTIVATE, 1.6f, 0.7f);
        TwoFx.sound(at, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.5f);
        TwoFx.title(p, "", 0, "☀ Solstice ☀", 0xFFC83A, 0, 25, 10);
        org.bukkit.block.Block[] light = {null};
        Location[] last = {at};
        TwoFx.loop(1, 1, t -> {
            if (!p.isOnline() || p.isDead() || !p.getWorld().equals(last[0].getWorld()) || t >= duration) return false;
            Location s = sunSpot(p);
            last[0] = s;
            for (BlockDisplay d : List.of(core, corona, flare)) if (d.isValid()) d.teleport(s);
            org.bukkit.block.Block b = s.getBlock();
            if (!b.equals(light[0])) {
                if (light[0] != null) TwoBlocks.restore(light[0]);
                light[0] = null;
                BlockData ld = Material.LIGHT.createBlockData();
                if (ld instanceof Levelled lv) lv.setLevel(15);
                if (b.getType().isAir() && TwoBlocks.place(b, ld)) light[0] = b;
            }
            for (int k = 0; k < 5; k++) {
                Vector v = new Vector(TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian(), TwoFx.rnd().nextGaussian());
                if (v.lengthSquared() < 1e-4) continue;
                TwoFx.move(s.clone().add(v.normalize().multiply(1.3)), Particle.FLAME, v.multiply(0.6), 0.08);
            }
            if (t % 3 == 0) TwoFx.p(s, Particle.LAVA, 1, 0.5, 0);
            if (t % 2 == 0) TwoFx.p(s, Particle.WAX_ON, 2, 1.0, 0);
            double a = t * 0.15;
            for (int k = 0; k < 10; k++) {
                double ang = a + Math.PI * 2 * k / 10;
                TwoFx.dust(s.clone().add(Math.cos(ang) * 2.1, Math.sin(ang * 2) * 0.3, Math.sin(ang) * 2.1), SUN, 1.1f, 1, 0);
            }
            if (t % 10 == 0) {
                TwoFx.sound(s, Sound.BLOCK_FIRE_AMBIENT, 1.4f, 0.6f);
                Location base = p.getLocation();
                for (LivingEntity v : TwoFx.near(p, base, radius)) {
                    v.setFireTicks(Math.max(v.getFireTicks(), 80));
                    Damage.deal(p, v, tick);
                    TwoFx.trail(s, TwoFx.center(v), Color.fromRGB(0xFFE14A), 6);
                    TwoFx.line(s, TwoFx.center(v), 0.8, l -> TwoFx.dust(l, SUN, 0.8f, 1, 0));
                    TwoFx.p(TwoFx.center(v), Particle.FLAME, 6, 0.3, 0.03);
                }
            }
            if (t == duration - 20) {
                grow[0] = 1.5f;
                TwoFx.morphCentered(core, new Quaternionf(), new Vector3f(2.4f), 18);
                TwoFx.morphCentered(corona, new Quaternionf(), new Vector3f(3.2f), 18);
                TwoFx.morphCentered(flare, new Quaternionf(), new Vector3f(3.9f), 18);
                TwoFx.sound(s, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.6f, 0.6f);
                TwoFx.sound(s, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f, 0.5f);
            }
            if (t > duration - 20 && t % 4 == 0) TwoFx.flash(s, Color.fromRGB(0xFFE14A));
            return true;
        }, () -> {
            alive[0] = false;
            if (light[0] != null) TwoBlocks.restore(light[0]);
            for (BlockDisplay d : List.of(core, corona, flare)) TwoFx.kill(d);
            SUNS.remove(p.getUniqueId());
            supernova(p, last[0], radius, boom);
        });
        return true;
    }

    private static Location sunSpot(Player p) {
        Location l = p.getLocation().add(0, p.getHeight() + 2.3, 0);
        double up = TwoFx.clear(p.getEyeLocation(), new Vector(0, 1, 0), 3.5);
        if (up < 3.5) l.setY(p.getEyeLocation().getY() + Math.max(0.6, up - 1.1));
        l.setYaw(0);
        l.setPitch(0);
        return l;
    }

    private static void supernova(Player p, Location sun, double radius, double damage) {
        World w = sun.getWorld();
        TwoFx.flash(sun, Color.WHITE);
        TwoFx.later(2, () -> TwoFx.flash(sun, Color.fromRGB(0xFF8A1A)));
        TwoFx.p(sun, Particle.EXPLOSION_EMITTER, 2, 0.5, 0);
        TwoFx.p(sun, Particle.FLAME, 120, 0.4, 0.45);
        TwoFx.p(sun, Particle.LAVA, 25, 1.0, 0);
        TwoFx.sound(sun, Sound.ENTITY_GENERIC_EXPLODE, 2.2f, 0.7f);
        TwoFx.sound(sun, Sound.ITEM_FIRECHARGE_USE, 1.6f, 0.5f);
        TwoFx.sound(sun, Sound.ENTITY_BLAZE_DEATH, 1.2f, 0.5f);
        Location ground = TwoFx.ground(p.isOnline() && p.getWorld().equals(w) ? p.getLocation() : sun);
        for (int k = 0; k < 3; k++) {
            int step = k;
            TwoFx.later(k * 2L, () -> TwoFx.ringDust(ground.clone().add(0, 0.4, 0), radius * (0.4 + 0.3 * step), Color.fromRGB(step == 0 ? 0xFFF2B0 : 0xFF8A1A), 2.2f));
        }
        LivingEntity caster = p;
        for (LivingEntity e : TwoFx.near(caster, ground, radius + 1)) {
            Damage.deal(caster, e, damage);
            e.setFireTicks(Math.max(e.getFireTicks(), 100));
            Vector out = e.getLocation().toVector().subtract(ground.toVector()).setY(0);
            if (out.lengthSquared() < 1e-3) out = new Vector(TwoFx.rnd().nextGaussian(), 0, TwoFx.rnd().nextGaussian());
            TwoFx.push(e, out.normalize().multiply(1.8).setY(0.85));
        }
        crater(caster, ground);
    }

    private static void crater(LivingEntity caster, Location ground) {
        List<Display> parts = new ArrayList<>();
        double r = 4;
        for (int i = 0; i < 12; i++) {
            double a = TwoFx.rnd().nextDouble() * Math.PI * 2, d = Math.sqrt(TwoFx.rnd().nextDouble()) * r;
            Location at = TwoFx.ground(ground.clone().add(Math.cos(a) * d, 0.5, Math.sin(a) * d)).add(0, 0.03, 0);
            BlockDisplay tile = TwoFx.blockDisplay(at, Material.MAGMA_BLOCK.createBlockData(), new Vector3f(0.01f, 0.08f, 0.01f));
            TwoFx.morphCentered(tile, new Quaternionf().rotateY((float) (TwoFx.rnd().nextDouble() * Math.PI)), new Vector3f(1.1f, 0.08f, 1.1f), 6);
            parts.add(tile);
            if (i % 2 == 0) {
                BlockDisplay fire = TwoFx.blockDisplay(at.clone().add(0, 0.5, 0), Material.FIRE.createBlockData(), new Vector3f(0.9f));
                parts.add(fire);
            }
        }
        TwoFx.loop(5, 10, t -> {
            if (t >= 20 || !ground.isChunkLoaded()) return false;
            TwoFx.p(ground.clone().add(0, 0.4, 0), Particle.LAVA, 2, r * 0.5, 0);
            TwoFx.p(ground.clone().add(0, 0.6, 0), Particle.SMOKE, 6, r * 0.5, 0.02);
            TwoFx.p(ground.clone().add(0, 0.3, 0), Particle.FLAME, 6, r * 0.5, 0.01);
            if (t % 4 == 0) TwoFx.sound(ground, Sound.BLOCK_FIRE_AMBIENT, 1f, 0.8f);
            if (caster.isValid()) {
                for (LivingEntity e : TwoFx.near(caster, ground, r)) e.setFireTicks(Math.max(e.getFireTicks(), 60));
            }
            return true;
        }, () -> {
            for (Display d : parts) {
                if (!d.isValid()) continue;
                TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(0.01f), 10);
                TwoFx.later(10, () -> TwoFx.kill(d));
            }
        });
    }

    // ================================================================== Tempest (skewer_rush)

    private static final class Dash {
        final Set<LivingEntity> carried = new LinkedHashSet<>();
        long throwUntil;
    }

    private static final Map<UUID, Dash> DASH = new HashMap<>();

    private static boolean skewerRush(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Vector d = TwoFx.dir(ctx);
        double distance = ctx.num("distance", 12);
        double damage = ctx.num("damage", 10);
        double speed = 1.2;
        int ticks = (int) Math.ceil(distance / speed);
        Dash dash = new Dash();
        DASH.put(c.getUniqueId(), dash);
        dash.throwUntil = TwoFx.now() + ticks + 6;
        Location start = c.getLocation();
        TwoFx.p(start.clone().add(0, 1, 0), Particle.GUST, 1, 0, 0);
        TwoFx.sound(start, Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, 1.1f);
        TwoFx.sound(start, Sound.ITEM_TRIDENT_RIPTIDE_2, 1f, 1.2f);
        c.setFallDistance(0);
        TwoFx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || DASH.get(c.getUniqueId()) != dash || t >= ticks) return false;
            Location from = TwoFx.center(c);
            if (TwoFx.clear(from, d, speed + 0.6) < speed + 0.5 && TwoFx.clear(c.getEyeLocation(), d, speed + 0.6) < speed + 0.5) return false;
            c.setVelocity(d.clone().multiply(speed));
            c.setFallDistance(0);
            for (LivingEntity e : TwoFx.line(c, from, d, speed + 1.2, 1.5)) {
                if (dash.carried.contains(e)) continue;
                Damage.deal(c, e, damage);
                TwoFx.p(TwoFx.center(e), Particle.SWEEP_ATTACK, 2, 0.2, 0);
                TwoFx.p(TwoFx.center(e), Particle.CRIT, 12, 0.3, 0.3);
                TwoFx.sound(e.getLocation(), Sound.ITEM_TRIDENT_HIT, 1f, 1.1f);
                if (!TwoFx.isBoss(e)) dash.carried.add(e);
            }
            carry(c, dash, d);
            Location back = from.clone().subtract(d.clone().multiply(0.8));
            TwoFx.p(back, Particle.CLOUD, 3, 0.2, 0.02);
            if (t % 2 == 0) TwoFx.p(back, Particle.SWEEP_ATTACK, 1, 0.1, 0);
            TwoFx.dust(back, Color.fromRGB(0xDDEEFF), 1.2f, 2, 0.25);
            if (t % 3 == 0) TwoFx.p(back, Particle.SMALL_GUST, 1, 0, 0);
            return true;
        }, () -> {
            TwoFx.noFall(c, 80);
            // impaled foes stay on the spear a moment longer so the throw window is fair
            TwoFx.loop(0, 1, t -> {
                if (DASH.get(c.getUniqueId()) != dash || !c.isValid() || t >= 6) return false;
                carry(c, dash, flatOrLook(c, d));
                return true;
            }, () -> {
                if (DASH.get(c.getUniqueId()) != dash) return;
                DASH.remove(c.getUniqueId());
                for (LivingEntity e : dash.carried) if (e.isValid()) e.setVelocity(d.clone().multiply(0.5).setY(0.2));
            });
        });
        return true;
    }

    private static Vector flatOrLook(LivingEntity c, Vector fallback) {
        Vector v = c.getEyeLocation().getDirection();
        return v.lengthSquared() < 1e-4 ? fallback : v.normalize();
    }

    private static void carry(LivingEntity c, Dash dash, Vector d) {
        int i = 0;
        for (LivingEntity e : new ArrayList<>(dash.carried)) {
            if (!e.isValid() || e.isDead() || !e.getWorld().equals(c.getWorld())) { dash.carried.remove(e); continue; }
            Location tip = TwoFx.center(c).add(d.clone().multiply(1.9 + i * 0.6)).subtract(0, e.getHeight() / 2, 0);
            if (e instanceof Player) {
                e.setVelocity(tip.toVector().subtract(e.getLocation().toVector()).multiply(0.7).add(c.getVelocity()));
            } else {
                tip.setYaw(e.getLocation().getYaw());
                tip.setPitch(e.getLocation().getPitch());
                if (TwoFx.passable(tip)) e.teleport(tip);
                e.setVelocity(c.getVelocity());
            }
            e.setFallDistance(0);
            i++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerArmSwingEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Dash dash = DASH.get(p.getUniqueId());
        if (dash == null || dash.carried.isEmpty() || TwoFx.now() > dash.throwUntil || Input.skip(p)) return;
        double power = TwoFx.param("skewer_rush", "throw", 2.0);
        Vector look = p.getEyeLocation().getDirection().normalize();
        for (LivingEntity v : dash.carried) {
            if (!v.isValid()) continue;
            v.setVelocity(look.clone().multiply(power).add(new Vector(0, 0.35, 0)));
            TwoFx.p(TwoFx.center(v), Particle.GUST, 1, 0, 0);
        }
        dash.carried.clear();
        TwoFx.sound(p.getLocation(), Sound.ENTITY_WIND_CHARGE_THROW, 1.2f, 0.8f);
        TwoFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.7f);
        TwoFx.p(p.getEyeLocation().add(look.clone().multiply(1.5)), Particle.SWEEP_ATTACK, 3, 0.3, 0);
    }

    // ================================================================== Gungnir (unerring_throw)

    private static boolean unerringThrow(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Player p = ctx.player();
        double range = ctx.num("lock_range", 30);
        double speed = ctx.num("speed", 1.6);
        double damage = ctx.num("damage", 22);
        double movingMult = ctx.num("moving_mult", 1.5);
        LivingEntity target = p != null ? TwoFx.crosshair(p, range, 15) : TwoFx.focus(ctx, range);
        if (target == null) target = nearestInFront(c, range);
        int loan = -1;
        if (p != null) {
            loan = TwoLoan.lend(p, p.getInventory().getHeldItemSlot());
            if (loan < 0) return false;
        }
        Vector d = TwoFx.dir(ctx);
        Location pos = c.getEyeLocation().add(d.clone().multiply(0.8));
        String model = ctx.def() != null ? ctx.def().id : "gungnir";
        ItemDisplay spear = TwoFx.weaponDisplay(pos, model, 1.4f);
        spear.setGlowing(true);
        spear.setGlowColorOverride(GOLD);
        TwoFx.sound(pos, Sound.ITEM_TRIDENT_THROW, 1.2f, 0.7f);
        TwoFx.sound(pos, Sound.ENTITY_BREEZE_WIND_BURST, 0.6f, 1.4f);
        if (target != null) {
            TwoFx.p(TwoFx.center(target).add(0, target.getHeight() / 2 + 0.5, 0), Particle.END_ROD, 8, 0.1, 0.05);
            if (p != null) TwoFx.bar(p, "ᚷ Gungnir seeks its mark", 0xFFD86B);
        }
        LivingEntity tgt = target;
        int loanId = loan;
        Vector vel = d.clone().multiply(speed);
        int[] detours = {0};
        int[] detourTicks = {0};
        Vector detourDir = new Vector();
        Location[] prevTarget = {target != null ? target.getLocation() : null};
        boolean[] moving = {false};
        double[] travelled = {0};
        World w = pos.getWorld();
        TwoFx.loop(1, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded() || t > 90 || travelled[0] > range * 2.2) {
                returnSpear(c, spear, pos, loanId);
                return false;
            }
            boolean phase = detours[0] >= 3;
            if (tgt != null && tgt.isValid() && !tgt.isDead() && tgt.getWorld().equals(w)) {
                Location tl = tgt.getLocation();
                moving[0] = prevTarget[0] != null && prevTarget[0].getWorld().equals(w) && prevTarget[0].distance(tl) > 0.1;
                prevTarget[0] = tl;
                Vector want = TwoFx.center(tgt).toVector().subtract(pos.toVector());
                double dist = want.length();
                want.normalize();
                if (detourTicks[0] > 0) {
                    detourTicks[0]--;
                    want = detourDir.clone();
                } else if (!phase && TwoFx.clear(pos, want, Math.min(dist, 3)) < Math.min(dist, 3) - 0.1) {
                    Vector alt = detour(pos, want);
                    if (alt != null) {
                        detours[0]++;
                        detourDir.copy(alt);
                        detourTicks[0] = 4;
                        want = alt;
                        TwoFx.p(pos, Particle.END_ROD, 4, 0.1, 0.05);
                    } else detours[0] = 3;
                }
                Vector cur = vel.clone().normalize().multiply(0.6).add(want.multiply(0.4));
                if (cur.lengthSquared() > 1e-6) vel.copy(cur.normalize().multiply(speed));
            }
            Vector step = vel.clone();
            double len = step.length();
            Vector sd = step.clone().normalize();
            RayTraceResult er = w.rayTraceEntities(pos, sd, len, 0.6, e -> e instanceof LivingEntity && TwoFx.foe(c, e));
            if (er != null && er.getHitEntity() instanceof LivingEntity victim) {
                Location at = er.getHitPosition().toLocation(w);
                boolean mv = victim.equals(tgt) ? moving[0] : victim.getVelocity().setY(0).length() > 0.1;
                double dmg = damage * (mv ? movingMult : 1);
                Damage.deal(c, victim, dmg);
                victim.setVelocity(victim.getVelocity().add(sd.clone().multiply(0.6).setY(0.25)));
                TwoFx.flash(at, GOLD);
                TwoFx.p(at, Particle.END_ROD, 24, 0.2, 0.25);
                TwoFx.ring(at, 1.4, 20, l -> TwoFx.dust(l, GOLD, 1.3f, 1, 0));
                TwoFx.sound(at, Sound.ITEM_TRIDENT_HIT, 1.4f, 0.8f);
                TwoFx.sound(at, Sound.ITEM_TRIDENT_THUNDER, 0.5f, 1.4f);
                if (mv && c instanceof Player cp) TwoFx.bar(cp, "ᚷ Gungnir strikes true · ×" + movingMult, 0xFFD86B);
                pos.setX(at.getX()); pos.setY(at.getY()); pos.setZ(at.getZ());
                returnSpear(c, spear, pos, loanId);
                return false;
            }
            if (!phase) {
                RayTraceResult br = w.rayTraceBlocks(pos, sd, len, FluidCollisionMode.NEVER, true);
                if (br != null) {
                    Location at = br.getHitPosition().toLocation(w);
                    if (tgt == null || detours[0] >= 3) {
                        TwoFx.sound(at, Sound.ITEM_TRIDENT_HIT_GROUND, 1f, 0.9f);
                        TwoFx.p(at, Particle.END_ROD, 8, 0.1, 0.1);
                        pos.setX(at.getX()); pos.setY(at.getY()); pos.setZ(at.getZ());
                        returnSpear(c, spear, pos, loanId);
                        return false;
                    }
                    detours[0]++;
                    Vector alt = detour(pos, sd);
                    if (alt != null) vel.copy(alt.multiply(speed));
                    return true;
                }
            }
            Location next = pos.clone().add(step);
            TwoFx.line(pos, next, 0.5, l -> {
                TwoFx.dust(l, GOLD, 0.9f, 1, 0.02);
                if (TwoFx.rnd().nextInt(4) == 0) TwoFx.p(l, Particle.WAX_ON, 1, 0.05, 0);
            });
            if (t % 3 == 0) TwoFx.p(pos, Particle.END_ROD, 1, 0.05, 0.01);
            pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
            travelled[0] += len;
            Location l = pos.clone();
            l.setDirection(sd);
            spear.teleport(l);
            if (t % 6 == 0) TwoFx.sound(pos, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.25f, 1.8f);
            return true;
        }), null);
        return true;
    }

    /** First open direction around an obstacle: sideways, then upward. */
    private static Vector detour(Location pos, Vector want) {
        for (double yaw : new double[]{35, -35, 70, -70}) {
            Vector v = want.clone().rotateAroundY(Math.toRadians(yaw)).normalize();
            if (TwoFx.clear(pos, v, 3) >= 3) return v;
        }
        for (double pitch : new double[]{35, 60}) {
            Vector side = want.clone().crossProduct(new Vector(0, 1, 0));
            if (side.lengthSquared() < 1e-4) continue;
            Vector v = want.clone().rotateAroundAxis(side.normalize(), Math.toRadians(pitch)).normalize();
            if (v.getY() < 0) v = want.clone().rotateAroundAxis(side, Math.toRadians(-pitch)).normalize();
            if (TwoFx.clear(pos, v, 3) >= 3) return v;
        }
        return null;
    }

    private static LivingEntity nearestInFront(LivingEntity c, double range) {
        Location eye = c.getEyeLocation();
        Vector look = eye.getDirection().normalize();
        LivingEntity best = null;
        double bd = Double.MAX_VALUE;
        for (LivingEntity e : TwoFx.near(c, eye, range)) {
            Vector to = TwoFx.center(e).toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist < 1e-3 || to.normalize().dot(look) < Math.cos(Math.toRadians(70))) continue;
            if (dist < bd) { bd = dist; best = e; }
        }
        return best;
    }

    private static void returnSpear(LivingEntity c, ItemDisplay spear, Location from, int loan) {
        Location pos = from.clone();
        double[] speed = {1.2};
        TwoFx.loop(4, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!spear.isValid()) return false;
            if (!c.isValid() || c.isDead() || !c.getWorld().equals(pos.getWorld()) || t > 120 || (loan >= 0 && !TwoLoan.active(loan))) return false;
            Location hand = c.getEyeLocation().add(0, -0.4, 0);
            Vector to = hand.toVector().subtract(pos.toVector());
            double dist = to.length();
            if (dist <= speed[0] + 0.6) {
                TwoFx.sound(hand, Sound.ITEM_TRIDENT_RETURN, 1.2f, 1f);
                TwoFx.p(hand, Particle.END_ROD, 10, 0.2, 0.05);
                return false;
            }
            speed[0] = Math.min(2.4, speed[0] + 0.08);
            Vector d = to.normalize();
            Location next = pos.clone().add(d.clone().multiply(speed[0]));
            TwoFx.line(pos, next, 0.6, l -> TwoFx.dust(l, GOLD, 0.7f, 1, 0.02));
            pos.setX(next.getX()); pos.setY(next.getY()); pos.setZ(next.getZ());
            Location l = pos.clone();
            l.setDirection(d);
            spear.teleport(l);
            return true;
        }), () -> {
            TwoFx.kill(spear);
            if (loan >= 0) TwoLoan.giveBack(loan);
        });
    }
}
