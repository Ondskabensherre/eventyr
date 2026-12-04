package dk.ondskabensherre.eventyr.ability.sig;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spellcraft of part one: a held beam (abyssal_gaze), a magnetic pole (compass_lock), delayed echoes
 * (countdown_whisper, hourglass_echo), a projectile-swallowing singularity (event_horizon) and the moon-phase
 * tome (lunar_script).
 */
final class OneArcane implements Listener {

    private static final Color ABYSS = Color.fromRGB(0x3FE0C8);
    private static final Color VOID = Color.fromRGB(0x2A0F45);
    private static final Color ARCANE = Color.fromRGB(0xB48CFF);

    private record Gaze(UUID target, long started) {}
    private record Pole(UUID pole, long until) {}
    private record Whisper(UUID caster, double[] recorded) {}
    private record Echo(Location at, double amount) {}

    private static final Map<UUID, Gaze> GAZES = new HashMap<>();
    private static final Map<UUID, Pole> POLES = new HashMap<>();
    private static final Map<UUID, Whisper> WHISPERS = new HashMap<>();
    private static final Map<UUID, List<Echo>> RECORDING = new HashMap<>();

    private OneArcane() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneArcane(), OneFx.pl());
        m.registerSignature("abyssal_gaze", OneArcane::abyssalGaze);
        m.registerSignature("compass_lock", OneArcane::compassLock);
        m.registerSignature("countdown_whisper", OneArcane::countdownWhisper);
        m.registerSignature("event_horizon", OneArcane::eventHorizon);
        m.registerSignature("hourglass_echo", OneArcane::hourglassEcho);
        m.registerSignature("lunar_script", OneArcane::lunarScript);
        OneFx.onDisable(() -> {
            GAZES.clear();
            POLES.clear();
            WHISPERS.clear();
            RECORDING.clear();
        });
    }

    // ------------------------------------------------------------------ abyssal_gaze

    private static boolean abyssalGaze(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        OneFx.press(c);
        UUID u = c.getUniqueId();
        if (GAZES.containsKey(u)) return false; // still held: the running gaze reads the press
        double range = ctx.num("range", 20);
        LivingEntity t = OneFx.aimed(c, ctx.target(), range);
        if (t == null) {
            if (c instanceof Player p) p.sendActionBar(Component.text("Nothing to gaze upon.", NamedTextColor.DARK_AQUA));
            return false;
        }
        int max = (int) ctx.num("max_ticks", 60);
        double start = ctx.num("start_damage", 2), end = ctx.num("end_damage", 8);
        int slow = (int) ctx.num("slow", 1);
        Gaze g = new Gaze(t.getUniqueId(), OneFx.now());
        GAZES.put(u, g);
        OneFx.snd(c.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 1.2f, 0.8f);
        OneFx.snd(t.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.5f, 1.6f);
        OneFx.loop(0, 1, k -> {
            if (GAZES.get(u) != g || k >= max || !OneFx.held(c) || !c.isValid() || c.isDead()) return false;
            if (!t.isValid() || t.isDead() || !t.getWorld().equals(c.getWorld())
                    || t.getLocation().distanceSquared(c.getLocation()) > range * range || !c.hasLineOfSight(t)) return false;
            double heat = k / (double) max;
            Location eye = c.getEyeLocation().add(c.getEyeLocation().getDirection().multiply(0.4)).add(0, -0.15, 0);
            Color col = Color.fromRGB((int) (0x3F + heat * 0xA0), (int) (0xE0 - heat * 0xB0), (int) (0xC8 - heat * 0x40));
            OneFx.line(eye, OneFx.center(t), 0.45, Particle.DUST, new Particle.DustOptions(col, (float) (0.7 + heat * 0.7)));
            if (k % 3 == 0) OneFx.fx(OneFx.center(t), Particle.ENCHANTED_HIT, 3, 0.25, 0.05);
            if (k > 0 && k % 10 == 0) {
                Damage.deal(c, t, start + (end - start) * heat);
                t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, slow, false, true, true));
                OneFx.dust(OneFx.center(t), ABYSS, 1.4f, 10, 0.3);
                OneFx.fx(OneFx.center(t), Particle.SQUID_INK, 4, 0.2, 0.02);
                OneFx.snd(t.getLocation(), Sound.ENTITY_GUARDIAN_HURT, 0.7f, (float) (0.6 + heat));
            }
            return true;
        }, () -> {
            GAZES.remove(u, g);
            OneFx.snd(c.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT_LAND, 0.6f, 1.4f);
            if (c instanceof Player) OneFx.startCooldown(ctx);
        });
        return !(c instanceof Player); // players: the cooldown starts when the gaze ends
    }

    // ------------------------------------------------------------------ compass_lock

    private static boolean compassLock(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity pole = OneFx.aimed(c, ctx.target(), ctx.num("range", 24));
        if (pole == null) {
            if (c instanceof Player p) p.sendActionBar(Component.text("No foe to magnetise.", NamedTextColor.BLUE));
            return false;
        }
        int duration = (int) ctx.num("duration", 100);
        double pullRadius = ctx.num("pull_radius", 10), pull = ctx.num("pull", 0.4), collide = ctx.num("collide_damage", 3);
        long until = OneFx.now() + duration;
        Pole pl = new Pole(pole.getUniqueId(), until);
        POLES.put(c.getUniqueId(), pl);
        Map<UUID, Long> lastHit = new HashMap<>();
        Color red = Color.fromRGB(0xE23B3B), blue = Color.fromRGB(0x3B6BE2);
        OneFx.snd(pole.getLocation(), Sound.ITEM_LODESTONE_COMPASS_LOCK, 1.4f, 0.7f);
        OneFx.snd(pole.getLocation(), Sound.BLOCK_LODESTONE_PLACE, 1.2f, 0.6f);
        OneFx.line(c.getEyeLocation(), OneFx.center(pole), 0.4, Particle.ELECTRIC_SPARK, null);
        OneFx.loop(0, 1, k -> {
            if (POLES.get(c.getUniqueId()) != pl || OneFx.now() > until || !pole.isValid() || pole.isDead()) return false;
            Location pc = OneFx.center(pole);
            if (k % 2 == 0) {
                double a0 = k * 0.25;
                for (int i = 0; i < 16; i++) {
                    double a = a0 + Math.PI * 2 * i / 16;
                    Location l = pc.clone().add(Math.cos(a) * 1.1, Math.sin(a * 2) * 0.15, Math.sin(a) * 1.1);
                    OneFx.dust(l, i < 8 ? red : blue, 1.1f, 1, 0);
                }
            }
            if (k % 5 != 0) return true;
            long now = OneFx.now();
            for (LivingEntity e : OneFx.near(c, pc, pullRadius)) {
                if (e.equals(pole) || OneFx.isBoss(e)) continue;
                Vector to = pc.toVector().subtract(OneFx.center(e).toVector());
                double d = to.length();
                if (d > 0.01) e.setVelocity(e.getVelocity().multiply(0.5).add(to.normalize().multiply(pull).setY(0.05)));
                if (k % 10 == 0) OneFx.line(OneFx.center(e), pc, 0.8, Particle.DUST, new Particle.DustOptions(blue, 0.6f));
                if (d <= (e.getWidth() + pole.getWidth()) / 2 + 0.7) {
                    Long a = lastHit.get(e.getUniqueId());
                    if (a == null || now - a >= 10) {
                        lastHit.put(e.getUniqueId(), now);
                        Damage.deal(c, e, collide);
                        Long b = lastHit.get(pole.getUniqueId());
                        if (b == null || now - b >= 10) {
                            lastHit.put(pole.getUniqueId(), now);
                            Damage.deal(c, pole, collide);
                        }
                        OneFx.fx(pc, Particle.CRIT, 12, 0.3, 0.3);
                        OneFx.snd(pc, Sound.BLOCK_ANVIL_LAND, 0.4f, 1.6f);
                    }
                }
            }
            return true;
        }, () -> {
            POLES.remove(c.getUniqueId(), pl);
            if (pole.isValid()) OneFx.snd(pole.getLocation(), Sound.BLOCK_LODESTONE_BREAK, 1f, 0.8f);
        });
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof LivingEntity shooter)) return;
        Pole pl = POLES.get(shooter.getUniqueId());
        if (pl == null) return;
        Projectile proj = e.getEntity();
        OneFx.loop(1, 1, k -> {
            Pole cur = POLES.get(shooter.getUniqueId());
            if (cur != pl || k > 80 || !proj.isValid() || proj instanceof AbstractArrow a && a.isInBlock()) return false;
            Entity pole = Bukkit.getEntity(pl.pole());
            if (!(pole instanceof LivingEntity le) || !le.getWorld().equals(proj.getWorld())) return false;
            Vector v = proj.getVelocity();
            double speed = v.length();
            if (speed < 0.2) return false;
            Vector want = OneFx.center(le).toVector().subtract(proj.getLocation().toVector()).normalize().multiply(speed);
            proj.setVelocity(v.multiply(0.88).add(want.multiply(0.12)).normalize().multiply(speed));
            if (k % 2 == 0) OneFx.dust(proj.getLocation(), Color.fromRGB(0x3B6BE2), 0.7f, 1, 0);
            return true;
        }, null);
    }

    // ------------------------------------------------------------------ countdown_whisper

    private static boolean countdownWhisper(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        LivingEntity t = OneFx.aimed(c, ctx.target(), ctx.num("range", 20));
        if (t == null || WHISPERS.containsKey(t.getUniqueId())) {
            if (c instanceof Player p) p.sendActionBar(Component.text("No one to whisper to.", NamedTextColor.GRAY));
            return false;
        }
        int delay = (int) ctx.num("delay", 100);
        double echo = ctx.num("echo_percent", 0.4), base = ctx.num("base_damage", 6);
        Whisper w = new Whisper(c.getUniqueId(), new double[1]);
        WHISPERS.put(t.getUniqueId(), w);
        TextDisplay label = OneFx.text(t.getEyeLocation().add(0, 0.7, 0), Component.text(""));
        label.setTransformation(new org.bukkit.util.Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1.6f), new Quaternionf()));
        OneFx.snd(t.getLocation(), Sound.ENTITY_ALLAY_AMBIENT_WITHOUT_ITEM, 1f, 0.5f);
        OneFx.line(c.getEyeLocation(), t.getEyeLocation(), 0.5, Particle.SCULK_SOUL, null);
        int[] shown = {-1};
        OneFx.loop(0, 1, k -> {
            if (WHISPERS.get(t.getUniqueId()) != w) return false;
            if (!t.isValid() || t.isDead()) {
                WHISPERS.remove(t.getUniqueId(), w);
                return false;
            }
            label.teleport(t.getEyeLocation().add(0, 0.7, 0));
            int sec = (int) Math.ceil((delay - k) / 20.0);
            if (sec != shown[0] && sec > 0) {
                shown[0] = sec;
                double f = 1 - sec / Math.max(1.0, Math.ceil(delay / 20.0));
                label.text(Component.text(String.valueOf(sec), TextColor.lerp((float) f, TextColor.color(0xE8E8F0), TextColor.color(0xE0303A))));
                OneFx.snd(t.getLocation(), Sound.BLOCK_SCULK_SENSOR_CLICKING, 1f, (float) (0.8 + f * 0.8));
                OneFx.fx(t.getEyeLocation(), Particle.SCULK_SOUL, 4, 0.3, 0.02);
            }
            if (k < delay) return true;
            WHISPERS.remove(t.getUniqueId(), w);
            double dmg = base + echo * w.recorded()[0];
            Location at = OneFx.center(t);
            OneFx.snd(at, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 1.2f, 0.6f);
            OneFx.snd(at, Sound.ENTITY_WARDEN_NEARBY_CLOSER, 1f, 1.2f);
            OneFx.fx(at, Particle.SCULK_SOUL, 30, 0.4, 0.08);
            OneFx.fx(at, Particle.SONIC_BOOM, 1, 0, 0);
            Damage.deal(c, t, dmg);
            if (c instanceof Player p) p.sendActionBar(Component.text("The whisper returns: " + Math.round(dmg) + " damage.", TextColor.color(0x7FD8D8)));
            return false;
        }, () -> OneFx.kill(label));
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRecordDamage(EntityDamageEvent e) {
        Whisper w = WHISPERS.get(e.getEntity().getUniqueId());
        if (w != null) w.recorded()[0] += e.getFinalDamage();
        if (!(e instanceof EntityDamageByEntityEvent be)) return;
        Entity d = be.getDamager();
        if (d instanceof Projectile pr && pr.getShooter() instanceof Entity s) d = s;
        List<Echo> rec = RECORDING.get(d.getUniqueId());
        if (rec != null && !d.equals(e.getEntity()) && rec.size() < 40 && e.getFinalDamage() > 0) {
            rec.add(new Echo(OneFx.center(e.getEntity()), e.getFinalDamage()));
        }
    }

    // ------------------------------------------------------------------ event_horizon

    /**
     * Event Horizon: the wielder becomes a singularity for {@code duration} ticks. An implosion flash, a tilted
     * accretion disk of obsidian and violet glass orbiting the wielder, enemies near the rim pulled in, slowed and
     * crushed every second, enemy projectiles swallowed. It always ends in a gravity collapse: a flash, a sonic
     * boom, an outward shock ring that damages and hurls every enemy within 8 blocks, plus one void bolt per
     * swallowed projectile and three more. Displays: core + 10 disk blocks.
     */
    private static boolean eventHorizon(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        int duration = (int) ctx.num("duration", 60);
        double radius = ctx.num("radius", 5), boltDmg = ctx.num("bolt_damage", 8);
        int max = (int) ctx.num("max_absorb", 12);
        int[] absorbed = {0};
        Location start = OneFx.center(c);
        var cinematic = dk.ondskabensherre.eventyr.mythic.Cine.skillCast(ctx);
        BlockDisplay core = cinematic == null || cinematic.reserveDisplay()
                ? OneFx.block(OneFx.level(start), Material.BLACK_CONCRETE.createBlockData(), 0.35f, 0.35f, 0.35f) : null;
        if (core != null) {
            core.setTeleportDuration(1);
            core.setBrightness(new org.bukkit.entity.Display.Brightness(0, 0));
        }
        List<BlockDisplay> disk = new ArrayList<>();
        Material[] mats = {Material.OBSIDIAN, Material.PURPLE_STAINED_GLASS, Material.CRYING_OBSIDIAN, Material.MAGENTA_STAINED_GLASS};
        for (int i = 0; i < 6 && (cinematic == null || cinematic.reserveDisplay()); i++) {
            BlockDisplay d = OneFx.block(OneFx.level(start), mats[i % mats.length].createBlockData(), 0.3f, 0.3f, 0.3f);
            d.setTeleportDuration(1);
            disk.add(d);
        }
        for (int i = 0; i < 40; i++) {
            Vector off = new Vector(OneFx.rnd().nextGaussian(), OneFx.rnd().nextGaussian() * 0.5, OneFx.rnd().nextGaussian()).normalize().multiply(radius);
            start.getWorld().spawnParticle(Particle.REVERSE_PORTAL, start.clone().add(off), 0, -off.getX(), -off.getY(), -off.getZ(), 0.12);
        }
        dk.ondskabensherre.eventyr.mythic.Cine.glint(start, 0xB070FF);
        OneFx.snd(c.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.5f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.5f, 1.8f);
        OneFx.snd(c.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.9f, 0.7f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.5f);
        OneFx.loop(0, 1, k -> {
            if (!c.isValid() || c.isDead() || k >= duration) return false;
            Location cc = OneFx.center(c);
            if (core != null) core.teleport(OneFx.level(cc.clone().add(0, 0.1, 0)));
            if (k % 4 == 0) OneFx.animate(core, new Vector3f(-0.2f - absorbed[0] * 0.015f), new Quaternionf().rotateXYZ(k * 0.3f, k * 0.5f, 0),
                    new Vector3f(0.4f + absorbed[0] * 0.03f), 4);
            double spin = k * (0.18 + absorbed[0] * 0.01);
            for (int i = 0; i < disk.size(); i++) {
                BlockDisplay d = disk.get(i);
                if (!d.isValid()) continue;
                double a = spin + Math.PI * 2 * i / disk.size();
                double r = 2.2 + 0.25 * Math.sin(k * 0.2 + i);
                Location at = cc.clone().add(Math.cos(a) * r, Math.sin(a) * r * 0.35 + 0.2, Math.sin(a) * r);
                d.teleport(OneFx.level(at));
                if (k % 3 == 0) OneFx.animate(d, new Vector3f(-0.15f), new Quaternionf().rotateXYZ((float) a, k * 0.2f, 0), new Vector3f(0.24f, 0.08f, 0.24f), 3);
            }
            if (k % 2 == 0) {
                double a0 = k * 0.3;
                for (int i = 0; i < 18; i++) {
                    double a = a0 + Math.PI * 2 * i / 18;
                    OneFx.dust(cc.clone().add(Math.cos(a) * radius, Math.sin(a * 3) * 0.3, Math.sin(a) * radius), VOID, 1.4f, 1, 0);
                }
            }
            OneFx.fx(cc, Particle.REVERSE_PORTAL, 6, radius * 0.4, 0.02);
            if (k % 12 == 0) OneFx.snd(cc, Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 0.6f);
            for (LivingEntity v : OneFx.near(c, cc, radius * 1.6)) {
                Vector to = cc.toVector().subtract(OneFx.center(v).toVector());
                double dist = to.length();
                if (dist > 1.5) v.setVelocity(v.getVelocity().multiply(0.7).add(to.normalize().multiply(0.18)));
                if (k % 20 == 10) {
                    damageHit.accept(v, 3 * dk.ondskabensherre.eventyr.mythic.Cine.powerOf(ctx));
                    v.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS, 25, 2, true, false));
                    OneFx.fx(OneFx.center(v), Particle.SQUID_INK, 6, 0.2, 0.02);
                }
            }
            for (Projectile p : cc.getWorld().getNearbyEntitiesByType(Projectile.class, cc, radius)) {
                if (absorbed[0] >= max || !OneFx.hostileProjectile(c, p)) continue;
                OneFx.line(p.getLocation(), cc, 0.35, Particle.PORTAL, null);
                OneFx.fx(p.getLocation(), Particle.SQUID_INK, 6, 0.1, 0.02);
                p.remove();
                absorbed[0]++;
                OneFx.snd(cc, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.8f);
                if (c instanceof Player pl) pl.sendActionBar(Component.text("Swallowed " + absorbed[0] + "/" + max, ARCANE_TEXT));
            }
            return true;
        }, () -> {
            OneFx.kill(core);
            for (BlockDisplay d : disk) OneFx.kill(d);
            if (!c.isValid()) return;
            Location cc = OneFx.center(c);
            dk.ondskabensherre.eventyr.mythic.Cine.glint(cc, 0xB070FF);
            OneFx.snd(cc, Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, 0.8f);
            OneFx.snd(cc, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.6f);
            OneFx.snd(cc, Sound.BLOCK_END_PORTAL_SPAWN, 0.5f, 1.4f);
            OneFx.fx(cc, Particle.REVERSE_PORTAL, 12, 0.3, 0.12);
            OneFx.fx(cc, Particle.SONIC_BOOM, 1, 0, 0);
            for (int ring = 0; ring < 3; ring++) {
                int rr = ring;
                OneFx.later(rr * 2L + 1, () -> {
                    double r = 2.5 + rr * 2.5;
                    for (int i = 0; i < 28; i++) {
                        double a = Math.PI * 2 * i / 28;
                        OneFx.dust(cc.clone().add(Math.cos(a) * r, 0.1, Math.sin(a) * r), VOID, 1.8f, 1, 0.02);
                    }
                });
            }
            for (LivingEntity v : OneFx.near(c, cc, 8)) {
                damageHit.accept(v, (10 + absorbed[0]) * dk.ondskabensherre.eventyr.mythic.Cine.powerOf(ctx));
                Vector out = OneFx.center(v).toVector().subtract(cc.toVector()).setY(0);
                if (out.lengthSquared() < 1e-4) out = new Vector(1, 0, 0);
                v.setVelocity(out.normalize().multiply(1.6).setY(0.75));
            }
            for (int i = 0; i < absorbed[0] + 3; i++) {
                OneFx.later(2L * i + 4, () -> voidBolt(c, boltDmg, damageHit));
            }
        });
        return true;
    }

    private static final TextColor ARCANE_TEXT = TextColor.color(0xB48CFF);

    private static void voidBolt(LivingEntity c, double dmg, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        if (!c.isValid() || c.isDead()) return;
        Location from = OneFx.center(c).add(0, 0.6, 0);
        List<LivingEntity> foes = OneFx.near(c, from, 16);
        LivingEntity target = foes.isEmpty() ? null : foes.get(OneFx.rnd().nextInt(foes.size()));
        Vector dir = target != null ? OneFx.center(target).toVector().subtract(from.toVector())
                : new Vector(OneFx.rnd().nextGaussian(), 0.4, OneFx.rnd().nextGaussian());
        dir.add(new Vector(OneFx.rnd().nextGaussian() * 0.3, 0.5, OneFx.rnd().nextGaussian() * 0.3));
        OneFx.snd(from, Sound.ENTITY_SHULKER_SHOOT, 0.8f, 0.6f);
        OneMissile m = new OneMissile(c, from, dir).speed(1.1).range(24).width(0.5)
                .trail(l -> {
                    OneFx.dust(l, VOID, 1.3f, 2, 0.05);
                    OneFx.fx(l, Particle.REVERSE_PORTAL, 2, 0.05, 0.01);
                })
                .impact((l, e) -> {
                    OneFx.fx(l, Particle.SQUID_INK, 10, 0.2, 0.05);
                    OneFx.fx(l, Particle.REVERSE_PORTAL, 20, 0.2, 0.3);
                    OneFx.snd(l, Sound.ENTITY_ENDERMAN_HURT, 0.6f, 0.6f);
                    if (e != null) damageHit.accept(e, dmg);
                });
        if (target != null) m.homing(target, 0.3);
        m.launch();
    }

    // ------------------------------------------------------------------ hourglass_echo

    private static boolean hourglassEcho(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.limitedDamage(ctx, 120 * dk.ondskabensherre.eventyr.mythic.Cine.power("stillwatch_hourglass"));
        UUID u = c.getUniqueId();
        if (RECORDING.containsKey(u)) return false;
        int ticks = (int) ctx.num("record_ticks", 100);
        double pct = ctx.num("echo_percent", 0.5);
        List<Echo> rec = new ArrayList<>();
        RECORDING.put(u, rec);
        ItemDisplay glass = OneFx.item(OneFx.level(echoPoint(c)), OneFx.shown(ctx.item(), Material.CLOCK), 0.45f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 0.6f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_SAND_PLACE, 1f, 0.8f);
        org.bukkit.block.data.BlockData sand = Material.SAND.createBlockData();
        OneFx.loop(0, 2, k -> {
            if (RECORDING.get(u) != rec || !c.isValid() || c.isDead() || k >= ticks) return false;
            glass.teleport(OneFx.level(echoPoint(c)));
            if (k % 20 == 0) OneFx.animate(glass, new Vector3f(), new Quaternionf().rotateZ((float) Math.PI * (k / 20 % 2)), new Vector3f(0.45f), 10);
            OneFx.fx(echoPoint(c).subtract(0, 0.15, 0), Particle.FALLING_DUST, 1, 0.05, 0, sand);
            if (k % 10 == 0) OneFx.snd(c.getLocation(), Sound.BLOCK_SAND_FALL, 0.5f, 1.4f);
            if (c instanceof Player p && k % 20 == 0) p.sendActionBar(Component.text("Recording · " + rec.size() + " strikes · "
                    + (ticks - k) / 20 + "s", TextColor.color(0xE8C67A)));
            return true;
        }, () -> {
            OneFx.kill(glass);
            RECORDING.remove(u, rec);
            OneFx.snd(c.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.8f, 1.6f);
            for (int i = 0; i < rec.size(); i++) {
                Echo e = rec.get(i);
                OneFx.later(4L + i * 2L, () -> echoBurst(c, e.at(), e.amount() * pct, damageHit));
            }
        });
        return true;
    }

    private static void echoBurst(LivingEntity c, Location at, double dmg, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        if (!c.isValid() || !at.isChunkLoaded()) return;
        OneFx.fx(at, Particle.ENCHANT, 6, 0.2, 0.12);
        OneFx.dust(at, Color.fromRGB(0x9FD8FF), 0.7f, 4, 0.2);
        OneFx.ring(at, 0.9, 12, Particle.END_ROD, null);
        dk.ondskabensherre.eventyr.mythic.Cine.glint(at, 0xE8D7A8);
        OneFx.snd(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
        OneFx.snd(at, Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.5f, 1.6f);
        for (LivingEntity e : OneFx.near(c, at, 1.5)) damageHit.accept(e, dmg);
    }

    private static Location echoPoint(LivingEntity c) {
        double yaw = Math.toRadians(c.getLocation().getYaw());
        return c.getLocation().add(-Math.cos(yaw) * 0.7, 1.05, -Math.sin(yaw) * 0.7);
    }

    // ------------------------------------------------------------------ lunar_script

    private static final String[] PHASES = {"full", "waning_gibbous", "last_quarter", "waning_crescent", "new_moon",
            "waxing_crescent", "first_quarter", "waxing_gibbous"};
    private static final String[] PHASE_NAMES = {"Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent", "New Moon",
            "Waxing Crescent", "First Quarter", "Waxing Gibbous"};
    private static final String[] SPELL_NAMES = {"Moonfall Missiles", "Silver Lance", "Shadow Volley", "Crescent Drain",
            "Lightless Bolt", "Frost Crescents", "Tidal Lightning", "Gibbous Smite"};

    private static double grab(String spec, String regex, double fallback) {
        Matcher m = Pattern.compile(regex).matcher(spec);
        return m.find() ? Double.parseDouble(m.group(1)) : fallback;
    }

    private static boolean lunarScript(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        int phase = (int) ((c.getWorld().getFullTime() / 24000L) % 8);
        String spec = ctx.str(PHASES[phase], "");
        double dmg = grab(spec, "dmg (\\d+(?:\\.\\d+)?)", 8);
        if (c instanceof Player p) {
            p.sendActionBar(Component.text(PHASE_NAMES[phase], TextColor.color(0xD6E4FF))
                    .append(Component.text("  ·  ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(SPELL_NAMES[phase], TextColor.color(0xB48CFF))));
        }
        OneFx.ring(c.getLocation().add(0, 0.1, 0), 0.9, 16, Particle.END_ROD, null);
        OneFx.snd(c.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.5f + phase * 0.15f);
        return switch (phase) {
            case 0 -> library(ctx, "homing_missiles", "count", grab(spec, "x(\\d+)", 6), "damage", dmg);
            case 1 -> library(ctx, "piercing_beam", "damage", dmg, null, 0);
            case 2 -> shadowBolts(c, ctx.target(), (int) grab(spec, "^(\\d+)", 3), dmg, damageHit);
            case 3 -> moonBolt(c, ctx.target(), dmg, grab(spec, "heal (\\d+(?:\\.\\d+)?)", 4), false, damageHit);
            case 4 -> moonBolt(c, ctx.target(), dmg, 0, true, damageHit);
            case 5 -> library(ctx, "ice_shards", "count", grab(spec, "x(\\d+)", 6), "damage", dmg);
            case 6 -> library(ctx, "lightning_chain", "targets", grab(spec, "(\\d+) targets", 5), "damage", dmg);
            default -> library(ctx, "holy_smite", "radius", grab(spec, "r(\\d+)", 3), "damage", dmg);
        };
    }

    /** Casts a library ability with the given numbers (no cooldown of its own). */
    private static boolean library(AbilityContext ctx, String id, String k1, double v1, String k2, double v2) {
        AbilityModule m = AbilityModule.get();
        AbilityRef ref = new AbilityRef();
        ref.id = id;
        ref.trigger = ctx.trigger();
        ref.cooldown = 0;
        ref.params = new JsonObject();
        ref.params.addProperty(k1, v1);
        if (k2 != null) ref.params.addProperty(k2, v2);
        return m != null && dk.ondskabensherre.eventyr.mythic.Cine.child(ctx, () -> m.fire(ctx.caster(), ref, ctx.trigger(), ctx.item(), ctx.def(), ctx.target(), ctx.event(), ctx.projectile()));
    }

    private static Vector aimDir(LivingEntity c, LivingEntity hint, Location from) {
        if (c instanceof Player) return c.getEyeLocation().getDirection();
        LivingEntity t = OneFx.aimed(c, hint, 32);
        return t != null ? OneFx.center(t).toVector().subtract(from.toVector()) : c.getEyeLocation().getDirection();
    }

    private static boolean shadowBolts(LivingEntity c, LivingEntity hint, int count, double dmg, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        Location from = c.getEyeLocation().add(0, -0.2, 0);
        Vector dir = aimDir(c, hint, from).normalize();
        OneFx.snd(from, Sound.ENTITY_WITHER_SHOOT, 0.6f, 1.4f);
        for (int i = 0; i < count; i++) {
            double off = (i - (count - 1) / 2.0) * Math.toRadians(8);
            Vector d = dir.clone().rotateAroundY(off);
            OneFx.later(1L + i * 2L, () -> new OneMissile(c, from, d).speed(1.4).range(28).width(0.4)
                    .trail(l -> {
                        OneFx.dust(l, Color.fromRGB(0x2B1640), 1.3f, 2, 0.05);
                        OneFx.fx(l, Particle.SMOKE, 1, 0.05, 0);
                    })
                    .impact((l, e) -> {
                        OneFx.fx(l, Particle.SQUID_INK, 8, 0.2, 0.05);
                        OneFx.snd(l, Sound.ENTITY_PHANTOM_HURT, 0.5f, 0.6f);
                        if (e != null) damageHit.accept(e, dmg);
                    }).launch());
        }
        return true;
    }

    private static boolean moonBolt(LivingEntity c, LivingEntity hint, double dmg, double heal, boolean blinding, java.util.function.ObjDoubleConsumer<LivingEntity> damageHit) {
        Location from = c.getEyeLocation().add(0, -0.2, 0);
        Vector dir = aimDir(c, hint, from);
        LivingEntity lock = OneFx.aimed(c, hint, 28);
        Color col = blinding ? Color.fromRGB(0x0E0B18) : Color.fromRGB(0xB0102A);
        OneFx.snd(from, blinding ? Sound.ENTITY_WARDEN_ATTACK_IMPACT : Sound.ENTITY_EVOKER_CAST_SPELL, 0.7f, blinding ? 0.6f : 1.4f);
        OneMissile m = new OneMissile(c, from, dir).speed(1.3).range(28).width(0.45)
                .trail(l -> {
                    OneFx.dust(l, col, 1.5f, 2, 0.06);
                    if (blinding) OneFx.fx(l, Particle.SQUID_INK, 1, 0.05, 0);
                    else OneFx.fx(l, Particle.DAMAGE_INDICATOR, 1, 0.05, 0);
                })
                .impact((l, e) -> {
                    OneFx.fx(l, blinding ? Particle.SQUID_INK : Particle.DAMAGE_INDICATOR, 12, 0.25, 0.05);
                    if (e == null) return;
                    damageHit.accept(e, dmg);
                    if (blinding) {
                        e.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, true, true));
                        OneFx.snd(l, Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 0.7f);
                    }
                    if (heal > 0 && c.isValid()) {
                        OneFx.heal(c, heal);
                        OneFx.line(l, OneFx.center(c), 0.5, Particle.DUST, new Particle.DustOptions(Color.fromRGB(0xE0405A), 1f));
                        OneFx.fx(OneFx.center(c), Particle.HEART, 3, 0.4, 0);
                        OneFx.snd(c.getLocation(), Sound.ENTITY_GENERIC_DRINK, 0.6f, 0.8f);
                    }
                });
        if (lock != null) m.homing(lock, 0.2);
        m.launch();
        return true;
    }
}
