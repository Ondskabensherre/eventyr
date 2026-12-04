package dk.ondskabensherre.eventyr.mythic;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stillwatch Hourglass: a time mage. The combo is Tick, Tock and the freezing Toll; Borrowed Seconds pulls a dying
 * holder back three seconds; Stillwatch (timestop) saves up the holder's damage and lands it all at once; Rewind turns
 * the holder and nearby teammates back five seconds.
 */
final class Stillwatch implements Moveset {

    private static final int TIME = 0x9FD8FF;
    private static final int SAND = 0xE8D7A8;
    /** One snapshot every 5 ticks, 21 kept = a little over five seconds. */
    private static final int KEEP = 21;
    private static final Map<UUID, ArrayDeque<Snap>> HISTORY = new HashMap<>();
    private static long lastRecord;

    private record Snap(Location loc, double health, int fire, Collection<PotionEffect> effects) {}

    @Override public boolean melee() { return false; }
    @Override public int color() { return TIME; }
    @Override public String glyph() { return "⌛"; }

    // ------------------------------------------------------------------ history (Rewind, Borrowed Seconds)

    /** Records every online player's position, health, fire and effects (while the hourglass has an online holder). */
    static void record() {
        // a gap (holder was offline) makes every stored snapshot stale: start over instead of rewinding hours back
        long now = Bukkit.getCurrentTick();
        if (now - lastRecord > 10) HISTORY.clear();
        lastRecord = now;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead()) continue;
            ArrayDeque<Snap> q = HISTORY.computeIfAbsent(p.getUniqueId(), u -> new ArrayDeque<>());
            q.addLast(new Snap(p.getLocation(), p.getHealth(), p.getFireTicks(), List.copyOf(p.getActivePotionEffects())));
            while (q.size() > KEEP) q.removeFirst();
        }
        HISTORY.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
    }

    static void clearHistory() {
        HISTORY.clear();
    }

    /** The snapshot from about {@code ticks} ago (the oldest one if the history is shorter), or null. */
    private static Snap ago(Player p, int ticks) {
        ArrayDeque<Snap> q = HISTORY.get(p.getUniqueId());
        if (q == null || q.isEmpty()) return null;
        int back = Math.min(q.size() - 1, ticks / 5);
        int i = q.size() - 1 - back;
        for (Snap s : q) if (i-- == 0) return s;
        return q.peekFirst();
    }

    private static void restore(Player p, Snap s, boolean effects) {
        Location from = p.getLocation();
        if (s.loc.getWorld().equals(p.getWorld())) {
            Location to = s.loc.clone();
            to.setYaw(from.getYaw());
            to.setPitch(from.getPitch());
            MFx.line(from.clone().add(0, 1, 0), to.clone().add(0, 1, 0), 0.5, l -> MFx.fx(Particle.REVERSE_PORTAL, l, 1, 0.05, 0));
            p.teleport(to);
            p.setVelocity(new Vector());
            p.setFallDistance(0);
        }
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        p.setHealth(Math.max(1, Math.min(cap, Math.max(s.health, 1))));
        p.setFireTicks(s.fire);
        if (effects) {
            for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
            p.addPotionEffects(s.effects);
        }
        clock(p.getLocation().add(0, 0.1, 0), 1.2);
    }

    /** A ring of clock marks with a hand sweeping backwards. */
    private static void clock(Location c, double r) {
        MFx.start(age -> {
            if (age > 8) return false;
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * 2 * i / 12;
                MFx.dust(c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r), i % 3 == 0 ? SAND : TIME, i % 3 == 0 ? 1.2f : 0.7f, 1, 0);
            }
            double h = -age * 0.8;
            MFx.line(c, c.clone().add(Math.cos(h) * r * 0.85, 0, Math.sin(h) * r * 0.85), 0.15, l -> MFx.dust(l, SAND, 0.6f, 1, 0));
            return true;
        });
    }

    // ------------------------------------------------------------------ combo

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    private static double pw() {
        return Power.of("stillwatch_hourglass");
    }

    /** Saved-up damage lands this much harder when time resumes. */
    private static final double RELEASE_BONUS = 1.4;

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false).timeDamage();
        if (step < 3) {
            // a tick of sand gathers on the glass, then the needle flies
            Cine.windup(c, () -> MFx.hand(p).add(0, 0.3, 0).add(p.getEyeLocation().getDirection().multiply(0.4)), 3, TIME, Particle.ENCHANT,
                    Sound.BLOCK_NOTE_BLOCK_HAT, 1.4f, 2f, 0.9, null, false, () -> needle(p, c, step));
            return;
        }
        Cine.windup(c, () -> MFx.hand(p).add(0, 0.5, 0), 6, SAND, Particle.ENCHANT, Sound.BLOCK_BELL_RESONATE, 1.6f, 0.8f, 1.6,
                Material.YELLOW_STAINED_GLASS, false, () -> toll(p, c));
    }

    /** Tick and Tock: a hitscan needle of time; Tock also slows the target and stamps a clock under it. */
    private static void needle(Player p, Cine.Cast c, int step) {
        Moves.Shot shot = Moves.hitscan(p, 32, 0.35);
        Location from = MFx.hand(p).add(0, 0.3, 0);
        LivingEntity t = shot.entity();
        Location end = t != null ? MFx.center(t) : shot.end();
        boolean hitAny = t != null;
        MFx.line(from, end, 0.4, l -> MFx.dust(l, TIME, hitAny ? 0.9f : 0.5f, 1, 0));
        MFx.line(from.clone().add(0, -0.04, 0), end.clone().add(0, -0.04, 0), 0.8, l -> MFx.dust(l, 0x142536, 0.85f, 1, 0));
        // no flash at the hand: it blinked the caster's whole screen blue (owner 2026-11-04)
        MFx.sound(from, Sound.BLOCK_NOTE_BLOCK_HAT, 0.9f, step == 1 ? 2f : 1.5f);
        MFx.sound(from, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, step == 1 ? 1.9f : 1.4f);
        if (!hitAny) {
            MFx.fx(Particle.ENCHANT, end, 6, 0.1, 0.4);
            MFx.dust(end, 0xB0B0B0, 0.6f, 3, 0.1);
            return;
        }
        c.hit(t, pw() * (1 + dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timecombo", .25)) * (step == 1 ? 16 : 18));   // owner 2026-11-04: combo +25% (private)
        MFx.flash(end, TIME);
        MFx.fx(Particle.ENCHANTED_HIT, end, 12, 0.25, 0.15);
        MFx.dust(end, SAND, 1.4f, 6, 0.25);
        MFx.sound(end, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1f, step == 1 ? 1.8f : 1.2f);
        MFx.sound(end, Sound.BLOCK_GLASS_HIT, 0.8f, step == 1 ? 1.6f : 1.1f);
        Cine.linger(end, 0.6, 10, TIME, Particle.ENCHANT, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f);
        if (step == 2) {
            t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3, false, true, true));
            clock(t.getLocation().add(0, 0.1, 0), Math.max(0.9, t.getWidth()));
            MFx.quake(p.getLocation(), 4, 1);
        }
    }

    /** Toll: the bell strikes, a sepia shock ring stops everything around the target for over a second. */
    private static void toll(Player p, Cine.Cast c) {
        Moves.Shot shot = Moves.hitscan(p, 32, 0.35);
        Location from = MFx.hand(p).add(0, 0.3, 0);
        LivingEntity t = shot.entity();
        Location end = t != null ? MFx.center(t) : shot.end();
        MFx.line(from, end, 0.5, l -> MFx.dust(l, SAND, 1.0f, 1, 0));
        MFx.line(from, end, 1.0, l -> MFx.fx(Particle.END_ROD, l, 1, 0.01, 0));
        MFx.flash(end, SAND);
        // no flash at the hand: it blinked the caster's whole screen blue (owner 2026-11-04)
        MFx.sound(end, Sound.BLOCK_BELL_USE, 1.4f, 0.7f);
        MFx.sound(end, Sound.BLOCK_BELL_RESONATE, 1f, 1.1f);
        MFx.sound(end, Sound.BLOCK_GLASS_BREAK, 0.8f, 0.6f);
        MFx.sound(end, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.35f, 1.9f);
        MFx.quake(end, 10, 2);
        if (t != null) c.hit(t, pw() * 28 * (1 + dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timecombo", .25)));
        List<LivingEntity> frozen = Targets.near(p, end, 5);
        for (LivingEntity e : frozen) {
            Status.hold(e, 24, true);
            if (!e.equals(t)) c.hit(e, pw() * 10 * (1 + dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timecombo", .25)));
            clock(e.getLocation().add(0, 0.1, 0), Math.max(0.8, e.getWidth()));
        }
        int[] r = {0};
        boolean any = !frozen.isEmpty();
        MFx.disc(end.clone().subtract(0, Math.min(1.0, end.getY() - Math.floor(end.getY())), 0), 5, 4, any ? TIME : 0xC8C8C8);
        MFx.start(age -> {
            MFx.ring(end, 0.8 + age * 0.9, 12 + age * 5, l -> MFx.dust(l, any ? TIME : 0xC8C8C8, any ? 1.4f : 0.8f, 1, 0));
            MFx.ring(end.clone().add(0, 0.3, 0), 0.6 + age * 0.8, 10, l -> MFx.dust(l, SAND, 1.0f, 1, 0));
            return ++r[0] < 6;
        });
        if (any) MFx.fx(Particle.ENCHANT, end, 40, 1.5, 0.6);
        Cine.linger(end, 2.5, 24, SAND, Particle.ENCHANT, Sound.BLOCK_BELL_RESONATE, 1.6f);
    }

    // ------------------------------------------------------------------ Borrowed Seconds

    @Override
    public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.TIME, s.meter >= MythicModule.rules().ultimate_meter.max);
        if (++s.storeClock >= 200) {
            s.storeClock = 0;
            if (s.stored < 5) {
                s.stored++;
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.4f);
            }
        }
        if (now % 20 == 0) MFx.dust(MFx.hand(p).add(0, 0.2, 0), SAND, 0.5f, 1, 0.05);
    }

    @Override
    public void lethal(Player p, PState s, EntityDamageEvent e) {
        long now = Bukkit.getCurrentTick();
        // Second Life (owner 2026-11-04, private): every lethal hit has a 75% chance to be refused, no cooldown, no
        // once-per-life limit
        if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() < dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timedeathchance", .75)) {
            e.setCancelled(true);
            secondLife(p);
            return;
        }
        if (s.stored < 3 || now < s.borrowReady) return;
        Snap snap = ago(p, 60);
        if (snap == null) return;
        e.setCancelled(true);
        s.stored -= 3;
        s.borrowReady = now + 6000;
        clock(p.getLocation().add(0, 0.1, 0), 1.4);
        restore(p, snap, false);
        p.setNoDamageTicks(20);
        MFx.sound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
        MFx.sound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 1f, 1.6f);
        p.sendActionBar(Component.text("Borrowed Seconds · pulled back three seconds", TextColor.color(TIME)));
        MythicModule.pauseHud(p, 40);
    }

    /** The once-per-life revive: half health back, a moment of untouchable time, enemies around blown away. */
    private static void secondLife(Player p) {
        double max = Cine.maxHp(p);
        p.setHealth(Math.max(1, Math.min(max, max * 0.5 * dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timehealth", 1))));
        p.setFireTicks(0);
        p.setNoDamageTicks(60);
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 4, false, false, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1, false, false, true));
        Location at = p.getLocation();
        clock(at.clone().add(0, 0.1, 0), 3.0);
        Cine.ultFlash(p, SAND, "⌛");
        Cine.shake(at, 16, 2);
        MFx.sound(at, Sound.ITEM_TOTEM_USE, 1.2f, 0.8f);
        MFx.sound(at, Sound.BLOCK_BELL_RESONATE, 1.6f, 1.2f);
        MFx.fx(Particle.TOTEM_OF_UNDYING, at.clone().add(0, 0.2, 0), 12, 0.5, 0.08);
        MFx.ring(at.clone().add(0, 0.2, 0), 4, 36, l -> MFx.dust(l, TIME, 1.6f, 1, 0.05));
        for (LivingEntity t : Targets.near(p, at, 6)) Cine.knock(t, at, 1.6, 0.5);
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text("Second Life", TextColor.color(SAND)),
                Component.text("The glass refused your death", TextColor.color(TIME)),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1500), java.time.Duration.ofMillis(500))));
        MythicModule.pauseHud(p, 40);
    }

    @Override
    public String hud(Player p, PState s, long now) {
        String t = "⧗ " + s.stored + "/5";
        if (now < s.borrowReady) t += " (" + (s.borrowReady - now) / 1200 + "m)";
        if (now < s.stillUntil && !s.queued.isEmpty()) {
            double sum = 0;
            for (double d : s.queued.values()) sum += d;
            t += "  saved " + Math.round(sum);
        }
        return t;
    }

    // ------------------------------------------------------------------ Stillwatch (timestop) extension

    @Override
    public AbilityRef override(Player p, PState s, AbilityRef ref) {
        if (!"timestop".equals(ref.id) || !MythicModule.awakened("stillwatch_hourglass")) return null;
        AbilityModule am = AbilityModule.get();
        if (am != null && am.cooldownLeft(p, "stillwatch_hourglass:timestop") > 0) return null;
        AbilityRef wide = new AbilityRef();
        wide.id = ref.id;
        wide.trigger = ref.trigger;
        wide.cooldown = ref.cooldown;
        JsonObject params = ref.params == null ? new JsonObject() : ref.params.deepCopy();
        params.addProperty("radius", 14);
        wide.params = params;
        return wide;
    }

    @Override
    public void used(Player p, PState s, AbilityContext ctx) {
        if (!"timestop".equals(ctx.ability().id)) return;
        long now = Bukkit.getCurrentTick();
        int duration = (int) Math.max(20, ctx.num("duration", 100));
        s.stillUntil = now + duration;
        s.stillCenter = p.getLocation();
        s.stillRadius = Math.max(2, ctx.num("radius", 12));
        s.queued.clear();
        MFx.start(new StillField(p, s, duration, MythicModule.awakened("stillwatch_hourglass")));
    }

    /**
     * What everyone near a Stillwatch sees while time stands still (the freezing itself is the timestop library
     * ability). Spaced glass needles mark the edge without obscuring the world;
     * every player inside gets the frost vignette at the edge of the screen; a giant clock is laid out on the ground
     * and its hand jumps once per tick-tock as the stop runs out;
     * specks of dust hang motionless in the air; and every projectile caught in the stop is ringed and shows a frozen
     * streak behind it. When time resumes the hands spin back, the glass shatters and the hourglass turns over.
     * Displays: 12 clock marks + 2 hands + 8 perimeter needles = 22. No overhead hourglass.
     */
    private static final class StillField implements MFx.Effect {
        private static final int GREY = 0xB4B4B4, PALE = 0xE8DCC4;
        private static final int WALLS = 8, MOTES = 40, ARROW_CAP = 12;
        private final Player p;
        private final PState s;
        private final int duration;
        private final boolean awake;
        private final double r;
        private final Location c;
        private final World w;
        private final List<BlockDisplay> marks = new ArrayList<>();
        private final List<BlockDisplay> walls = new ArrayList<>();
        private final BlockDisplay minute, hour;
        private final ItemDisplay glass;
        private final List<Location> motes = new ArrayList<>();
        private final Map<UUID, Vector> flight = new HashMap<>();
        private final float wallH, side;
        private boolean arrowsSeen;

        StillField(Player p, PState s, int duration, boolean awake) {
            this.p = p;
            this.s = s;
            this.duration = duration;
            this.awake = awake;
            this.r = s.stillRadius;
            this.c = MFx.flat0(Cine.groundUnder(s.stillCenter)).add(0, 0.04, 0);
            this.w = c.getWorld();
            this.wallH = (float) Math.min(9, Math.max(4, r * 0.7));
            this.side = (float) (2 * r * Math.tan(Math.PI / WALLS));
            // the clock face: 12 marks around the rim (every third a long one)
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * 2 * i / 12;
                boolean major = i % 3 == 0;
                double r0 = r * (major ? 0.74 : 0.82);
                BlockDisplay m = MFx.block(c.clone().add(Math.cos(a) * r0, 0, Math.sin(a) * r0), Material.WHITE_CONCRETE, 0.01f, 0.01f, 0.01f,
                        Color.fromRGB(major ? SAND : PALE));
                m.setViewRange(3f);
                marks.add(m);
                float len = (float) (r * (0.93 - (major ? 0.74 : 0.82))), thick = major ? 0.42f : 0.22f;
                MFx.later(i / 2, () -> MFx.spoke(m, a - Math.PI / 2, len, thick, 4));
            }
            minute = MFx.block(c.clone().add(0, 0.06, 0), Material.WHITE_CONCRETE, 0.01f, 0.01f, 0.01f, Color.fromRGB(SAND));
            hour = MFx.block(c.clone().add(0, 0.08, 0), Material.WHITE_CONCRETE, 0.01f, 0.01f, 0.01f, Color.fromRGB(TIME));
            minute.setViewRange(3f);
            hour.setViewRange(3f);
            MFx.later(2, () -> {
                MFx.spoke(minute, hand(0, 1) - Math.PI / 2, (float) (r * 0.7), 0.32f, 5);
                MFx.spoke(hour, hand(0, 12) - Math.PI / 2, (float) (r * 0.42), 0.55f, 5);
            });
            // Spaced clock needles replace the solid glass curtain at the boundary.
            for (int k = 0; k < WALLS; k++) {
                double a = Math.PI * 2 * k / WALLS;
                Location at = c.clone().add(Math.cos(a) * r, -0.04, Math.sin(a) * r);
                Quaternionf q = new Quaternionf().rotateY((float) (-a - Math.PI / 2));
                BlockDisplay d = MFx.spawn(at, BlockDisplay.class, e -> {
                    e.setBlock(Material.LIGHT_GRAY_STAINED_GLASS.createBlockData());
                    e.setTransformation(new Transformation(q.transform(new Vector3f(-0.045f, 0, -0.045f)), q, new Vector3f(0.09f, 0.01f, 0.09f), new Quaternionf()));
                    e.setBrightness(new Display.Brightness(13, 13));
                    e.setViewRange(4f);
                });
                walls.add(d);
                int delay = k % 2;
                MFx.later(1 + delay, () -> {
                    if (d.isValid()) MFx.shape(d, q.transform(new Vector3f(-0.045f, 0, -0.045f)), q, new Vector3f(0.09f, wallH, 0.09f), 8);
                });
            }
            // the hourglass itself, huge, above the caster
            ItemStack item = null;   // owner 2026-11-04: no giant hourglass above the head during the time stop
            glass = item == null ? null : MFx.item(MFx.flat0(p.getLocation()).add(0, 3.4, 0), item, 0.1f);
            if (glass != null) {
                glass.setTeleportDuration(2);
                glass.setViewRange(3f);
                MFx.later(1, () -> {
                    if (glass.isValid()) MFx.shape(glass, new Vector3f(), new Quaternionf(), new Vector3f(2.4f, 2.4f, 2.4f), 6);
                });
            }
            // dust that hangs dead still in the air
            for (int i = 0; i < MOTES; i++) motes.add(MFx.onSphere(c.clone().add(0, 0.6, 0), r * (0.25 + Math.random() * 0.7), true));
            // the frame where time stops: a flash, a crack of glass and the world powering down
            Location mid = c.clone().add(0, 1.2, 0);
            MFx.flash(mid, 0xFFFFFF);
            w.spawnParticle(Particle.END_ROD, mid, 40, r * 0.3, 0.6, r * 0.3, 0.0, null, false);
            MFx.sound(mid, Sound.BLOCK_BEACON_DEACTIVATE, 2f, 0.5f);
            MFx.sound(mid, Sound.BLOCK_BELL_RESONATE, 2f, 0.5f);
            MFx.sound(mid, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.5f);
            MFx.sound(mid, Sound.ITEM_TRIDENT_RIPTIDE_3, 1.2f, 0.5f);
            MFx.quake(mid, r + 10, 3);
            remember();
        }

        /** Angle of a hand that turns once every {@code laps} durations, {@code age} ticks in (0 = twelve o'clock). */
        private double hand(int age, int laps) {
            return -Math.PI / 2 + Math.PI * 2 * age / (double) (duration * laps);
        }

        /** Records the flight of every projectile in the radius before the stop zeroes it (for the frozen streaks). */
        private void remember() {
            for (Entity e : w.getNearbyEntities(c, r, r, r, x -> x instanceof Projectile)) {
                Vector v = e.getVelocity();
                if (v.lengthSquared() > 0.01) flight.putIfAbsent(e.getUniqueId(), v.clone().normalize());
            }
        }

        @Override
        public boolean tick(int age) {
            if (!p.isOnline() || age >= duration || !p.getWorld().equals(w)) return false;
            if (age < 3 || age % 2 == 0) remember();
            // the frost vignette for every player inside: enemies get it full, the caster's side a lighter veil
            if (age % 2 == 0) {
                for (Player o : w.getPlayers()) {
                    if (o.getLocation().distanceSquared(c) > r * r) continue;
                    int want = o.equals(p) || Targets.teammates(p, o) ? 100 : 138;
                    if (o.getFreezeTicks() < want) o.setFreezeTicks(want);
                }
            }
            // the minute hand jumps once per tick-tock (the library ticks the sound every 10 ticks)
            if (age > 2 && age % 10 == 0) {
                MFx.spoke(minute, hand(age, 1) - Math.PI / 2, (float) (r * 0.7), 0.32f, 2);
                MFx.spoke(hour, hand(age, 12) - Math.PI / 2, (float) (r * 0.42), 0.55f, 2);
                MFx.dust(c.clone().add(0, 0.2, 0), SAND, 1.6f, 4, 0.2);
            }
            if (age % 4 == 0) {
                for (Location m : motes) MFx.dust(m, (m.hashCode() & 1) == 0 ? GREY : PALE, 0.9f, 1, 0);
            }
            if (age % 3 == 0) hungProjectiles(age);
            if (age % 40 == 20) {
                MFx.sound(c, Sound.BLOCK_BEACON_AMBIENT, 1.6f, 0.5f);
                MFx.sound(c, Sound.BLOCK_BELL_RESONATE, 0.8f, 0.5f);
            }
            if (glass != null && glass.isValid() && age % 2 == 0) {
                Location g = p.getLocation().add(0, 3.4 + Math.sin(age * 0.08) * 0.1, 0);
                g.setYaw((age * 2) % 360);
                g.setPitch(0);
                glass.teleport(g);
            }
            if (age % 10 == 0) {
                for (UUID u : s.queued.keySet()) {
                    if (Bukkit.getEntity(u) instanceof LivingEntity le) MFx.fx(Particle.ENCHANT, MFx.center(le), 4, 0.3, 0.3);
                }
            }
            return true;
        }

        /** Each projectile hanging in the stop: a pale ring around it and a dotted, frozen streak behind it. */
        private void hungProjectiles(int age) {
            int shown = 0;
            boolean arrows = false;
            for (Entity e : w.getNearbyEntities(c, r, r, r, x -> x instanceof Projectile)) {
                if (shown >= ARROW_CAP) break;
                if (e.getLocation().distanceSquared(c) > r * r || e.getVelocity().lengthSquared() > 0.0025) continue;
                if (e instanceof AbstractArrow a && a.isInBlock()) continue;
                arrows |= e instanceof AbstractArrow;
                shown++;
                Location l = e.getLocation().add(0, e.getHeight() / 2, 0);
                double spin = age * 0.2;
                for (int i = 0; i < 5; i++) {
                    double a = spin + Math.PI * 2 * i / 5;
                    MFx.dust(l.clone().add(Math.cos(a) * 0.4, Math.sin(a * 2) * 0.08, Math.sin(a) * 0.4), PALE, 0.55f, 1, 0);
                }
                Vector back = flight.get(e.getUniqueId());
                if (back != null) {
                    for (int i = 1; i <= 3; i++) MFx.dust(l.clone().subtract(back.clone().multiply(i * 0.5)), GREY, 0.9f - i * 0.18f, 1, 0);
                }
                if (age % 12 == 0) MFx.fx(Particle.END_ROD, l, 1, 0.02, 0);
            }
            if (arrows && !arrowsSeen) {
                arrowsSeen = true;
                AdvancementModule.discover(p, "frozen_arrows");
            }
        }

        @Override
        public void end() {
            release(p, s);
            // time resumes: the hands spin back, the glass shatters and the hourglass turns over
            MFx.spoke(minute, hand(0, 1) - Math.PI / 2 - Math.PI * 1.3, (float) (r * 0.7), 0.32f, 4);
            MFx.spoke(hour, hand(0, 12) - Math.PI / 2 - Math.PI * 0.6, (float) (r * 0.42), 0.55f, 4);
            for (int k = 0; k < walls.size(); k++) {
                BlockDisplay d = walls.get(k);
                if (!d.isValid()) continue;
                Location at = d.getLocation().add(0, wallH / 2, 0);
                if (k % 2 == 0) w.spawnParticle(Particle.WHITE_ASH, at, 12, side * 0.3, wallH * 0.3, side * 0.3, 0.05, null, false);
                Cine.fadeOut(d, 4);
            }
            for (int i = 0; i < 4; i++) MFx.sound(c.clone().add(Math.cos(i * 1.6) * r, 1, Math.sin(i * 1.6) * r), Sound.BLOCK_GLASS_BREAK, 1.4f, 0.6f + i * 0.1f);
            MFx.sound(c, Sound.ITEM_TRIDENT_RIPTIDE_1, 1.4f, 1.6f);
            if (glass != null && glass.isValid()) {
                MFx.shape(glass, new Vector3f(), new Quaternionf().rotateX((float) Math.PI), new Vector3f(2.4f, 2.4f, 2.4f), 6);
                MFx.later(7, () -> Cine.fadeOut(glass, 4));
            }
            MFx.later(5, () -> {
                MFx.remove(minute);
                MFx.remove(hour);
                for (BlockDisplay m : marks) Cine.fadeOut(m, 4);
            });
            if (awake && p.isOnline()) MFx.later(2, () -> aimArrows(p, s));
        }
    }

    /** Time resumes: every saved-up hit lands at once with one crack. */
    private static void release(Player p, PState s) {
        s.stillUntil = 0;
        if (s.queued.isEmpty() || !p.isOnline()) {
            s.queued.clear();
            return;
        }
        Map<UUID, Double> due = new HashMap<>(s.queued);
        s.queued.clear();
        Location at = p.getLocation();
        Cine.Cast cast = new Cine.Cast(p, false).timeDamage();
        int n = 0;
        for (Map.Entry<UUID, Double> e : due.entrySet()) {
            if (!(Bukkit.getEntity(e.getKey()) instanceof LivingEntity t) || t.isDead()) continue;
            // every saved blow lands at once, harder, and throws the victim away from the caster
            cast.hit(t, e.getValue() * RELEASE_BONUS * dk.ondskabensherre.eventyr.admin.OwnerControl.time(p, "timerelease", 1));
            Location c = MFx.center(t);
            if (t.isValid() && !t.isDead()) Moves.push(t, MFx.flat(t.getLocation().toVector().subtract(at.toVector())).multiply(0.9).setY(0.55));
            MFx.fx(Particle.CRIT, c, 20, 0.3, 0.45);
            MFx.fx(Particle.END_ROD, c, 8, 0.2, 0.2);
            MFx.dust(c, SAND, 1.6f, 6, 0.3);
            if (n++ < 8) {
                MFx.flash(c, TIME);
                MFx.sound(c, Sound.BLOCK_GLASS_BREAK, 1f, 0.7f + n * 0.08f);
            }
        }
        MFx.flash(p.getEyeLocation(), 0xFFFFFF);
        MFx.sound(at, Sound.BLOCK_GLASS_BREAK, 1.5f, 0.5f);
        MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.9f, 1.4f);
        MFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.8f);
        MFx.sound(at, Sound.BLOCK_BELL_USE, 1.2f, 0.6f);
        MFx.quake(at, 16, 4);
    }

    /** Unhurried: arrows that hung in the frozen time fly where the holder looks. */
    private static void aimArrows(Player p, PState s) {
        if (s.stillCenter == null || !p.getWorld().equals(s.stillCenter.getWorld())) return;
        Vector dir = p.getEyeLocation().getDirection().normalize().multiply(2.8);
        for (Entity e : p.getWorld().getNearbyEntities(s.stillCenter, s.stillRadius, s.stillRadius, s.stillRadius, x -> x instanceof AbstractArrow)) {
            AbstractArrow a = (AbstractArrow) e;
            if (a.isInBlock()) continue;
            a.setShooter(p);
            a.setVelocity(dir);
            MFx.fx(Particle.ENCHANTED_HIT, a.getLocation(), 2, 0.05, 0.05);
        }
    }

    @Override
    public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        if (storeLastSecond(p, victim, e)) return;
        long now = Bukkit.getCurrentTick();
        if (now >= s.stillUntil || s.stillCenter == null || !victim.getWorld().equals(s.stillCenter.getWorld())) return;
        if (victim.getLocation().distanceSquared(s.stillCenter) > s.stillRadius * s.stillRadius
                || !dk.ondskabensherre.eventyr.ability.lib.Freeze.locked(victim)) return;
        s.queued.merge(victim.getUniqueId(), Math.min(120 * pw(), Cine.deferredAmount(e)), (a, b) -> Math.min(120 * pw(), a + b));
        e.setCancelled(true);
        Location c = MFx.center(victim);
        MFx.fx(Particle.ENCHANTED_HIT, c, 4, 0.2, 0.1);
        MFx.sound(c, Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 0.6f);
    }

    // ------------------------------------------------------------------ Last Second (ultimate)

    /** Running Last Seconds by caster. */
    private static final Map<UUID, LastSecond> LAST = new HashMap<>();

    /**
     * Last Second (owner 2026-11-03: "8 second freeze, world turns black and inverted, insane, and I stack damage"):
     * time stops for everything around the holder for eight seconds. The sky goes black for every player nearby, the
     * frozen glow white against it, ink hangs in the air and a clock beats once a second. Every blow the holder lands
     * on a frozen target is stored on it (a growing number over its head) instead of landing. When time snaps back
     * the marks detonate one after another, harder than they were struck, in a chain of bells and breaking glass.
     */
    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        if (LAST.containsKey(p.getUniqueId())) { s.ultimateFailure = "Last Second already active"; return false; }
        Cine.Cast c = new Cine.Cast(p, true).timeDamage();
        s.ultUntil = Bukkit.getCurrentTick() + LastSecond.LIFE + 40;
        LastSecond ls = new LastSecond(p, c);
        LAST.put(p.getUniqueId(), ls);
        MFx.start(ls);
        return true;
    }

    /** Stores a blow on a frozen target during Last Second; true if it was taken (the hit is then cancelled). */
    private static boolean storeLastSecond(Player p, LivingEntity victim, EntityDamageByEntityEvent e) {
        LastSecond ls = LAST.get(p.getUniqueId());
        if (ls == null || !victim.getWorld().equals(ls.center.getWorld())
                || victim.getLocation().distanceSquared(ls.center) > LastSecond.R * LastSecond.R
                || !dk.ondskabensherre.eventyr.ability.lib.Freeze.locked(victim)) return false;
        ls.store(victim, Cine.deferredAmount(e));
        e.setCancelled(true);
        return true;
    }

    private static final class LastSecond implements MFx.Effect {
        static final int LIFE = 160;
        static final double R = 26, SKY = 56;
        static final double BONUS = 1.6;
        private final Player p;
        private final Cine.Cast c;
        private final Location center;
        final List<LivingEntity> held;
        private final Map<UUID, Double> stored = new HashMap<>();
        private final Map<UUID, org.bukkit.entity.TextDisplay> marks = new HashMap<>();
        private record Sky(Player player, long time, boolean relative) {}
        private final List<Sky> darkened = new ArrayList<>();
        private final Map<UUID, Boolean> glowing = new HashMap<>();
        private int blows;

        LastSecond(Player p, Cine.Cast c) {
            this.p = p;
            this.c = c;
            this.center = p.getLocation();
            this.held = new ArrayList<>(dk.ondskabensherre.eventyr.ability.lib.TimeStop.targets(p, center, R));
            dk.ondskabensherre.eventyr.ability.lib.TimeStop.start(p, R, LIFE);
            for (LivingEntity e : held) {
                glowing.put(e.getUniqueId(), e.isGlowing());
                e.setGlowing(true);
            }
            // the world goes black: midnight sky for every player around, the holder sees by an eerie light
            for (Player o : center.getWorld().getPlayers()) {
                if (o.getLocation().distanceSquared(center) > SKY * SKY) continue;
                darkened.add(new Sky(o, o.isPlayerTimeRelative() ? o.getPlayerTimeOffset() : o.getPlayerTime(), o.isPlayerTimeRelative()));
                // (no night: owner 2026-11-05)
            }
            p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, LIFE + 20, 0, false, false, false));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, LIFE, 2, false, false, false));
            Cine.ultFlash(p, 0xFFFFFF, "⌛");
            Cine.shake(center, 48, 4);
            MFx.sound(center, Sound.BLOCK_BELL_RESONATE, 3f, 0.5f);
            MFx.sound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.4f, 0.5f);
            MFx.sound(center, Sound.BLOCK_END_PORTAL_SPAWN, 2f, 0.6f);
            MFx.sound(center, Sound.BLOCK_BEACON_DEACTIVATE, 2f, 0.5f);
            World w = center.getWorld();
            MFx.flash(center.clone().add(0, 0.15, 0), TIME);
            MythicVisuals.orbit(center.clone().add(0, 0.15, 0), R, 0, 0, TIME, 32);
            p.showTitle(net.kyori.adventure.title.Title.title(Component.text("LAST SECOND", TextColor.color(0xFFFFFF)),
                    Component.text("Time has stopped. Strike everything.", TextColor.color(TIME)),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1600), java.time.Duration.ofMillis(400))));
            MythicModule.pauseHud(p, 40);
        }

        void store(LivingEntity t, double dmg) {
            stored.merge(t.getUniqueId(), Math.min(dmg, 200 * pw()), (a, b) -> Math.min(200 * pw(), a + b));
            blows++;
            Location at = MFx.center(t);
            MFx.fx(Particle.ENCHANTED_HIT, at, 10, 0.3, 0.2);
            MFx.fx(Particle.END_ROD, at, 4, 0.2, 0.05);
            MFx.flash(at, 0xFFFFFF);
            MFx.sound(at, Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, (float) Math.min(2.0, 0.6 + blows * 0.05));
            MFx.sound(at, Sound.BLOCK_GLASS_HIT, 1f, 1.6f);
            org.bukkit.entity.TextDisplay m = marks.get(t.getUniqueId());
            if (m == null || !m.isValid()) {
                if (!c.room(1)) return;
                m = t.getWorld().spawn(t.getLocation().add(0, t.getHeight() + 0.6, 0), org.bukkit.entity.TextDisplay.class, d -> {
                    d.setBillboard(Display.Billboard.CENTER);
                    d.setShadowed(true);
                    d.setPersistent(false);
                    d.setSeeThrough(true);
                    d.setBackgroundColor(Color.fromARGB(160, 0, 0, 0));
                });
                marks.put(t.getUniqueId(), m);
            }
            double sum = stored.get(t.getUniqueId());
            m.text(Component.text("⧗ " + Math.round(sum * BONUS), TextColor.color(sum * BONUS >= 100 ? 0xFF4A3D : 0xFFFFFF)));
            m.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1.2f + (float) Math.min(1.6, sum / 120), 1.2f + (float) Math.min(1.6, sum / 120), 1f), new Quaternionf()));
        }

        @Override
        public boolean tick(int age) {
            if (!p.isOnline() || p.isDead() || !p.getWorld().equals(center.getWorld())) return false;
            if (age >= LIFE) return false;
            World w = center.getWorld();
            // everything held stays exactly where time caught it
            for (LivingEntity e : held) {
                if (!e.isValid() || e.isDead()) continue;
                if (!dk.ondskabensherre.eventyr.ability.lib.Freeze.locked(e)) {
                    e.setGlowing(glowing.getOrDefault(e.getUniqueId(), false)); continue;
                }
                org.bukkit.entity.TextDisplay m = marks.get(e.getUniqueId());
                if (m != null && m.isValid()) m.teleport(e.getLocation().add(0, e.getHeight() + 0.6, 0));
            }
            // hanging ink, specks of light that do not move, a slow heartbeat clock
            if (age % 4 == 0) {
                Location base = p.getLocation();
                for (int i = 0; i < 6; i++) {
                    Location at = base.clone().add(ThreadLocalRandom.current().nextDouble(-14, 14), ThreadLocalRandom.current().nextDouble(0.5, 7),
                            ThreadLocalRandom.current().nextDouble(-14, 14));
                    MFx.dust(at, i % 2 == 0 ? 0x000000 : 0xFFFFFF, i % 2 == 0 ? 2.4f : 1.0f, 1, 0);
                }
                w.spawnParticle(Particle.SQUID_INK, base.clone().add(0, 3, 0), 6, 8, 3, 8, 0);
            }
            if (age % 20 == 0) {
                int left = (LIFE - age) / 20;
                MFx.sound(center, Sound.BLOCK_BELL_RESONATE, 0.8f, 0.5f + (8 - left) * 0.08f);
                MFx.sound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.7f + (8 - left) * 0.05f);
                MFx.ring(center.clone().add(0, 0.2, 0), R * (left / 8.0), 64, l -> MFx.dust(l, 0xFFFFFF, 1.6f, 1, 0));
                clock(p.getLocation().add(0, 0.1, 0), 2.2);
            }
            if (age % 10 == 0) {
                int left = (int) Math.ceil((LIFE - age) / 20.0);
                p.sendActionBar(Component.text("LAST SECOND · " + left + "   ·   stored " + Math.round(total() * BONUS), TextColor.color(0xFFFFFF)));
            }
            return true;
        }

        private double total() {
            double t = 0;
            for (double d : stored.values()) t += d;
            return t;
        }

        @Override
        public void end() {
            LAST.remove(p.getUniqueId());
            for (Sky sky : darkened) {
                Player o = sky.player();
                if (o.isOnline() && !o.isPlayerTimeRelative() && o.getPlayerTime() == 18000) o.setPlayerTime(sky.time(), sky.relative());
            }
            for (LivingEntity e : held) if (e.isValid()) e.setGlowing(glowing.getOrDefault(e.getUniqueId(), false));
            if (!p.isOnline()) {
                for (org.bukkit.entity.TextDisplay m : marks.values()) m.remove();
                return;
            }
            // time snaps back: a crack of light, then every mark detonates in turn, biggest first
            Location at = p.getLocation();
            Cine.ultFlash(p, 0xFFFFFF, "⌛");
            Cine.shake(at, 48, 5);
            MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 2f, 0.8f);
            MFx.sound(at, Sound.BLOCK_GLASS_BREAK, 2f, 0.5f);
            MFx.sound(at, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.5f, 0.6f);
            List<Map.Entry<UUID, Double>> order = new ArrayList<>(stored.entrySet());
            order.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            int i = 0;
            for (Map.Entry<UUID, Double> en : order) {
                int n = i++;
                double dmg = en.getValue() * BONUS;
                org.bukkit.entity.TextDisplay m = marks.get(en.getKey());
                MFx.later(4 + n * 3, () -> {
                    if (m != null) m.remove();
                    if (!(Bukkit.getEntity(en.getKey()) instanceof LivingEntity t) || t.isDead() || !p.isOnline()) return;
                    Location tc = MFx.center(t);
                    c.hit(t, dmg);
                    Cine.impact(c, tc, 2.5, TIME, Particle.END_ROD, Material.LIGHT_BLUE_STAINED_GLASS, 6,
                            Sound.BLOCK_GLASS_BREAK, 0.8f + Math.min(1.0f, n * 0.08f), Sound.BLOCK_BELL_USE, 0.6f + Math.min(1.0f, n * 0.06f),
                            Sound.ENTITY_GENERIC_EXPLODE, 1.2f);
                    tc.getWorld().spawnParticle(Particle.EXPLOSION, tc, 2, 0.3, 0.3, 0.3, 0);
                    MFx.flash(tc, 0xFFFFFF);
                });
            }
            for (Map.Entry<UUID, org.bukkit.entity.TextDisplay> en : marks.entrySet()) {
                if (!stored.containsKey(en.getKey())) en.getValue().remove();
            }
            MFx.later(8 + order.size() * 3, () -> {
                if (!p.isOnline()) return;
                Location e2 = p.getLocation();
                MFx.ring(e2.clone().add(0, 0.3, 0), 10, 48, l -> MFx.dust(l, TIME, 2.2f, 1, 0.1));
                MFx.sound(e2, Sound.BLOCK_BEACON_DEACTIVATE, 1.5f, 0.6f);
            });
        }
    }

    // ------------------------------------------------------------------ Rewind

    /** Ticks the glass turns before Rewind lands. */
    private static final int REWIND_WINDUP = 10;

    /**
     * Rewind: the glass turns (half a second of sand rushing back into the caster, a clock spinning backwards under
     * them), then the caster and teammates within 8 blocks snap back five seconds, enemy projectiles near them fly
     * backwards, and a ring of reversed time lingers where they stood.
     */
    /** Rewind is the secondary skill; Last Second owns the ultimate slot. */
    public boolean rewindUltimate(Player p, PState s, ItemDef def) {
        if (ago(p, 100) == null) return false;
        s.ultUntil = Bukkit.getCurrentTick() + REWIND_WINDUP + 20;
        Cine.Cast c = new Cine.Cast(p, true).timeDamage();
        Cine.ultFlash(p, TIME, "⌛");
        Location start = p.getLocation();
        MFx.sound(start, Sound.BLOCK_BELL_RESONATE, 1.4f, 0.5f);
        MFx.sound(start, Sound.BLOCK_PORTAL_TRIGGER, 0.5f, 2f);
        MFx.start(age -> {
            if (age > REWIND_WINDUP || !p.isOnline()) return false;
            double h = -age * 0.9;
            Location g = p.getLocation().add(0, 0.1, 0);
            MFx.line(g, g.clone().add(Math.cos(h) * 2.4, 0, Math.sin(h) * 2.4), 0.2, l -> MFx.dust(l, SAND, 0.9f, 1, 0));
            if (age % 2 == 0) MFx.ring(g, 2.6, 16, l -> MFx.dust(l, TIME, 1.1f, 1, 0));
            return true;
        });
        Cine.windup(c, () -> p.getLocation().add(0, 1, 0), REWIND_WINDUP, TIME, Particle.REVERSE_PORTAL, Sound.ITEM_TRIDENT_RIPTIDE_2, 1.6f, 0.6f,
                3.5, Material.LIGHT_BLUE_STAINED_GLASS, false, () -> rewind(p, c));
        return true;
    }

    private static void rewind(Player p, Cine.Cast c) {
        List<Player> who = new ArrayList<>(Moves.allies(p, 8));
        if (!who.contains(p)) who.add(p);
        for (Player o : who) {
            Location was = o.getLocation();
            Snap snap = ago(o, 100 + REWIND_WINDUP);
            if (snap == null) continue;
            restore(o, snap, true);
            Cine.linger(was.clone().add(0, 1, 0), 1.2, 30, TIME, Particle.REVERSE_PORTAL, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f);
        }
        int flipped = 0;
        for (Entity e : p.getWorld().getNearbyEntities(p.getLocation(), 16, 16, 16, x -> x instanceof Projectile)) {
            Projectile pr = (Projectile) e;
            if (pr.getShooter() instanceof Player sp && Targets.teammates(p, sp)) continue;
            if (pr instanceof AbstractArrow a && a.isInBlock()) continue;
            pr.setVelocity(pr.getVelocity().multiply(-1));
            MFx.fx(Particle.REVERSE_PORTAL, pr.getLocation(), 4, 0.1, 0.02);
            if (++flipped >= 40) break;
        }
        Location at = p.getLocation();
        Cine.impact(c, at.clone().add(0, 1, 0), 4, TIME, Particle.REVERSE_PORTAL, Material.LIGHT_BLUE_STAINED_GLASS, 6,
                Sound.ENTITY_ENDERMAN_TELEPORT, 0.5f, Sound.BLOCK_BELL_RESONATE, 0.7f, Sound.BLOCK_GLASS_BREAK, 0.6f);
        clock(at.clone().add(0, 0.1, 0), 3);
        Cine.linger(at, 3, 40, SAND, Particle.ENCHANT, Sound.BLOCK_BEACON_DEACTIVATE, 1.4f);
    }
}
