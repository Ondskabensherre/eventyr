package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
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
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Whisperwind: long wind blades, a frontal gust, look-steered flight and an expanding wind wave.
 * Wind Edge opens a short double-damage window; Tempest is the kit's largest storm.
 */
public final class Whisperwind implements Moveset {

    private static final int WIND = 0xE8F4FF;
    private static final int STEEL = 0x9AB8D0;
    private static final Color GLOW = Color.fromRGB(WIND);
    private static final Map<Player, Edge> EDGES = new WeakHashMap<>();

    private static final class Edge {
        boolean ready;
        long activeUntil;
        Flight flight;
    }

    /** Shared by all of this weapon's damage paths; multiply before Cine reserves the PvP allowance. */
    public static double damage(Player p, double amount) {
        Edge edge = EDGES.get(p);
        if (edge == null || amount <= 0) return amount;
        long now = Bukkit.getCurrentTick();
        if (edge.ready) {
            edge.ready = false;
            edge.activeUntil = now + 40;
            MFx.flash(MFx.center(p), WIND);
            MFx.sound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.9f, 1.8f);
            p.sendActionBar(Component.text("Wind Edge!", TextColor.color(WIND)));
            MythicModule.pauseHud(p, 20);
        }
        return amount * (now < edge.activeUntil ? 2 : 1);
    }

    private static void hit(Player p, Cine.Cast c, LivingEntity target, double amount) {
        if (!c.cancelled && p.isOnline() && !p.isDead() && target.isValid() && !target.isDead()
                && p.getWorld().equals(target.getWorld()) && Targets.canHit(p, target))
            c.hit(target, damage(p, amount));
    }

    @Override public boolean melee() { return true; }
    @Override public int color() { return WIND; }
    @Override public String glyph() { return "≋"; }

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    private static double pw() {
        return Power.of("whisperwind");
    }

    // ------------------------------------------------------------------ combo

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        if (hit != null) hit.setCancelled(true);
        double dmg = Moves.weapon(def, 60);
        EDGES.computeIfAbsent(p, key -> new Edge());
        Cine.Cast c = new Cine.Cast(p, false);
        List<LivingEntity> victims;
        switch (step) {
            case 1 -> {
                victims = Moves.arc(p, 3.8, 100, direct);
                for (LivingEntity v : victims) hit(p, c, v, dmg * 0.9);
                cut(p, victims, 0, -50, 50);
                windBlade(p, c, 0, dmg * 0.7);
            }
            case 2 -> {
                victims = Moves.arc(p, 3.8, 100, direct);
                for (LivingEntity v : victims) hit(p, c, v, dmg * 0.7);
                cut(p, victims, 45, -50, 50);
                MFx.later(p, 2, () -> {
                    if (!p.isOnline()) return;
                    List<LivingEntity> second = Moves.arc(p, 3.8, 100, null);
                    for (LivingEntity v : second) hit(p, c, v, dmg * 0.7);
                    cut(p, second, -45, 50, -50);
                });
                windBlade(p, c, 45, dmg * 0.7);
                MFx.later(p, 2, () -> { if (p.isOnline()) windBlade(p, c, -45, dmg * 0.7); });
            }
            default -> {
                victims = new ArrayList<>();
                if (direct != null) victims.add(direct);
                severance(p, c, dmg);
            }
        }
        if (MythicModule.awakened("whisperwind")) afterimage(p, c, victims, dmg, step);
    }

    private static void cut(Player p, List<LivingEntity> victims, double tilt, double from, double to) {
        boolean connect = !victims.isEmpty();
        Moves.slash(p, 3.1, from, to, tilt, connect, WIND, Particle.SWEEP_ATTACK);
        Moves.swingSound(p, connect, 1.4f);
        for (LivingEntity v : victims) MFx.fx(Particle.SWEEP_ATTACK, MFx.center(v), 1, 0, 0);
    }

    /**
     * A wind blade: the air gathers on the edge for 4 ticks, then a curved silver crescent (tilted like the cut) flies 26
     * blocks forward, cutting every enemy it passes.
     */
    private static void windBlade(Player p, Cine.Cast c, double tilt, double damage) {
        WindFx.gather(c, () -> MFx.hand(p).add(p.getEyeLocation().getDirection().multiply(0.8)), 4, () -> {
                    Location eye = p.getEyeLocation().subtract(0, 0.3, 0);
                    Vector dir = eye.getDirection().normalize();
                    Vector side = MFx.right(eye).multiply(Math.cos(Math.toRadians(tilt))).add(new Vector(0, Math.sin(Math.toRadians(tilt)), 0)).normalize();
                    Bolt b = new Bolt(p, eye.clone().add(dir.clone().multiply(1.0)), dir.clone().multiply(1.6));
                    b.range = 26;
                    b.radius = 1.2;
                    b.pierce = true;
                    Display slab = c.room(1) ? Mythic77Fx.block("wind", MFx.flat0(eye), Material.WHITE_STAINED_GLASS, 0.05f, 0.05f, 0.05f, GLOW) : null;
                    int[] n = {0};
                    b.each = bolt -> {
                        n[0]++;
                        float w = Math.min(1.25f, 0.3f + n[0] * 0.3f);
                        if (slab != null && slab.isValid()) MFx.stretch(slab, bolt.pos.clone().add(side.clone().multiply(-w * 0.45)),
                                bolt.pos.clone().add(side.clone().multiply(w * 0.45)), 0.32f, 1);
                        for (int i = -3; i <= 3; i++) {
                            double t = i / 3.0;
                            Location edge = bolt.pos.clone().add(side.clone().multiply(t * w))
                                    .subtract(dir.clone().multiply(t * t * 0.55));
                            MFx.dust(edge.clone().add(0, -0.04, 0), 0x24323F, 0.85f, 1, 0);
                            MFx.dust(edge, WIND, 0.45f, 1, 0);
                        }
                    };
                    b.trail = l -> {
                        MFx.fx(Particle.CLOUD, l, 1, 0.1, 0.01);
                        MFx.dust(l, WIND, 0.8f, 1, 0.15);
                    };
                    b.onHit = (e, l) -> {
                        hit(p, c, e, damage);
                        Cine.knock(e, p.getLocation(), 0.5, 0.2);
                        Mythic77Fx.impact("wind", c, l, 1.5, WIND, Particle.CLOUD, Material.WHITE_STAINED_GLASS, 2,
                                Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.4f, Sound.ENTITY_BREEZE_WIND_BURST, 1.6f, Sound.BLOCK_AMETHYST_BLOCK_HIT, 1.8f);
                    };
                    b.onEnd = (l, any) -> {
                        Cine.fadeOut(slab, 3);
                        Cine.linger(l, 0.8, 10, WIND, Particle.CLOUD, Sound.ENTITY_BREEZE_IDLE_GROUND, 1.6f);
                    };
                    b.fire();
                    MFx.sound(eye, Sound.ENTITY_BREEZE_SHOOT, 0.7f, 1.6f);
                });
    }

    /** Wind Severance: 6 ticks of the wind winding round the blade, then a 28-block lance of cutting air. */
    private static void severance(Player p, Cine.Cast c, double dmg) {
        WindFx.gather(c, () -> MFx.hand(p).add(0, 0.2, 0), 6, () -> {
                    Location eye = p.getEyeLocation().subtract(0, 0.3, 0);
                    Vector dir = eye.getDirection().normalize();
                    Location end = MFx.reach(eye, dir, 28);
                    double len = Math.max(1, eye.distance(end));
                    List<LivingEntity> v = Targets.line(p, len, 1.2);
                    for (LivingEntity e : v) {
                        hit(p, c, e, dmg * 1.9);
                        Cine.knock(e, p.getLocation(), 1.1, 0.35);
                        MFx.fx(Particle.CRIT, MFx.center(e), 10, 0.3, 0.3);
                        MFx.flash(MFx.center(e), 0xFFFFFF);
                    }
                    Location from = eye.clone().add(dir);
                    Mythic77Fx.beam("wind", c, from, end, 0.18f, Material.WHITE_CONCRETE, WIND, 5);
                    MFx.line(from, end, 0.5, l -> MFx.fx(Particle.SWEEP_ATTACK, l, 1, 0, 0));
                    MFx.line(from, end, 0.4, l -> MFx.dust(l, WIND, 0.9f, 1, 0.02));
                    Mythic77Fx.impact("wind", c, end, 2.5, WIND, Particle.CLOUD, Material.WHITE_STAINED_GLASS, 5,
                            Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, Sound.ENTITY_WARDEN_SONIC_BOOM, 2f);
                    MFx.sound(eye, Sound.ITEM_TRIDENT_THROW, 1f, 1.4f);
                    Cine.linger(end, 1.5, 18, WIND, Particle.CLOUD, Sound.ENTITY_BREEZE_IDLE_GROUND, 1.2f);
                });
    }

    /** Afterimage: a faint echo of the hit half a second later. */
    private static void afterimage(Player p, Cine.Cast c, List<LivingEntity> victims, double dmg, int step) {
        List<LivingEntity> same = List.copyOf(victims);
        MFx.later(p, 10, () -> {
            if (!p.isOnline()) return;
            MFx.arc(p, 2.9, -50, 50, step == 2 ? 45 : 0, 10, 3, l -> MFx.dust(l, 0x9AA4B0, 0.6f, 1, 0));
            MFx.sound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.4f, 1.9f);
            for (LivingEntity v : same) {
                if (v.isValid() && !v.isDead()) {
                    hit(p, c, v, dmg * 0.35);
                    MFx.fx(Particle.SWEEP_ATTACK, MFx.center(v), 1, 0, 0);
                }
            }
        });
    }

    // ------------------------------------------------------------------ Wind Edge

    @Override
    public void held(Player p, PState s, long now) {
        Edge edge = EDGES.computeIfAbsent(p, key -> new Edge());
        MythicVisuals.idle(p, now, MythicVisuals.Theme.WIND, edge.ready || now < edge.activeUntil);
        if (!edge.ready && now >= edge.activeUntil && now - s.lastAttack >= 60 && !s.ulting(now)) {
            edge.ready = true;
            sheatheSound(p);
            p.sendActionBar(Component.text("Wind Edge ready", TextColor.color(WIND)));
            MythicModule.pauseHud(p, 20);
        }
        if (now % 4 == 0 && (edge.ready || now < edge.activeUntil)) {
            boolean active = now < edge.activeUntil;
            WindFx.edge(p, now, active);
            if (active) MFx.dust(MFx.hand(p), STEEL, 0.45f, 1, 0.02);
        }
        if (now < edge.activeUntil && now % 10 == 0)
            MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.35f, 1.9f);
    }

    @Override
    public void unheld(Player p, PState s) {
        Edge edge = EDGES.remove(p);
        if (edge != null && edge.flight != null) edge.flight.end();
    }

    private static void sheatheSound(Player p) {
        MFx.sound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 0.6f, 1.6f);
        MFx.sound(p.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.3f, 2f);
    }

    @Override
    public String hud(Player p, PState s, long now) {
        Edge edge = EDGES.get(p);
        if (edge == null) return null;
        if (edge.flight != null) return "Wind Flight " + Math.max(0, (edge.flight.deadline - now + 19) / 20) + "s \u00b7 F to land";
        if (now < edge.activeUntil) return "Wind Edge x2 " + String.format(java.util.Locale.ROOT, "%.1fs", (edge.activeUntil - now) / 20.0);
        return edge.ready ? "Wind Edge ready" : null;
    }

    private static boolean holding(Player p, World world) {
        return p.isOnline() && !p.isDead() && world.equals(p.getWorld())
                && "whisperwind".equals(dk.ondskabensherre.eventyr.item.ItemModule.idOf(p.getInventory().getItemInMainHand()))
                && !MythicControl.disabled(p) && !MythicLocks.locked(p);
    }

    /** Origin-based sight check: moving the caster does not let a wave hit through a wall. */
    private static boolean visible(Location from, LivingEntity target) {
        if (!target.isValid() || target.isDead() || !from.getWorld().equals(target.getWorld()) || !from.isChunkLoaded()) return false;
        Location to = MFx.center(target);
        if (!to.isChunkLoaded()) return false;
        Vector ray = to.toVector().subtract(from.toVector());
        double length = ray.length();
        return length < 0.01 || from.getWorld().rayTraceBlocks(from, ray.multiply(1 / length), length,
                org.bukkit.FluidCollisionMode.NEVER, true) == null;
    }

    /** Wind displacement cannot add an unbudgeted lethal fall to a PvP hit. */
    private static void knock(LivingEntity target, Location from, double strength, double up) {
        if (target instanceof Player player) {
            strength = Math.min(strength, 1.25);
            up = Math.min(up, 0.3);
            player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 160, 0, false, false, true));
            player.setFallDistance(0);
        }
        Cine.knock(target, from, strength, up);
    }

    /** A dark underside keeps the white cutting edge readable against a bright sky. */
    private static void stroke(Location at, float size) {
        if (!at.isChunkLoaded()) return;
        MFx.dust(at.clone().add(0, -0.035, 0), 0x24323F, size + 0.3f, 1, 0);
        MFx.dust(at, WIND, size, 1, 0);
    }

    // ------------------------------------------------------------------ Gale Push (right-click)

    @Override
    public AbilityRef override(Player p, PState s, AbilityRef ref) {
        if (!"shockwave".equals(ref.id)) return null;
        ItemDef def = dk.ondskabensherre.eventyr.Eventyr.get().content().items.get("whisperwind");
        if (def == null) return null;
        return Cine.takeOver(p, def, ref, "Gale Push", () -> {
            s.lastAttack = Bukkit.getCurrentTick();
            gust(p, new Cine.Cast(p, false), Moves.weapon(def, 60) * 1.6);
        });
    }

    private static void gust(Player p, Cine.Cast cast, double amount) {
        Location from = p.getEyeLocation().subtract(0, 0.25, 0);
        Vector forward = from.getDirection().normalize();
        Vector right = MFx.right(from).normalize(), up = forward.clone().crossProduct(right).normalize();
        for (LivingEntity target : Targets.cone(p, 9, 100)) {
            if (!visible(from, target)) continue;
            hit(p, cast, target, amount);
            knock(target, from, 2.1, 0.45);
            MFx.fx(Particle.SWEEP_ATTACK, MFx.center(target), 1, 0.1, 0);
        }
        MFx.sound(from, Sound.ENTITY_BREEZE_WIND_BURST, 1.4f, 0.9f);
        MFx.sound(from, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.9f, 1.6f);
        MFx.start(p, age -> {
            if (age >= 10 || !holding(p, from.getWorld()) || cast.cancelled) return false;
            double reach = 9 * (age + 1) / 10.0;
            double distance = reach * Math.cos(Math.toRadians(50)), radius = reach * Math.sin(Math.toRadians(50));
            for (int i = 0; i < 24; i++) {
                double angle = Math.PI * 2 * i / 24;
                Location point = from.clone().add(forward.clone().multiply(distance))
                        .add(right.clone().multiply(Math.cos(angle) * radius)).add(up.clone().multiply(Math.sin(angle) * radius));
                stroke(point, 0.65f - age * 0.035f);
                if (i % 8 == 0) MFx.fx(Particle.SMALL_GUST, point, 1, 0, 0);
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ Wind Flight (F)

    @Override
    public void skill3(Player p, PState s, ItemDef def) {
        Edge edge = EDGES.computeIfAbsent(p, key -> new Edge());
        if (edge.flight != null) { edge.flight.end(); return; }
        if (s.ulting(Bukkit.getCurrentTick()) || !holding(p, p.getWorld()) || p.isSneaking()
                || p.isFlying() || p.isGliding() || p.isInsideVehicle()
                || !Moves.ready(p, "whisperwind:flight", "Wind Flight")) return;
        edge.flight = new Flight(p, s, edge);
        edge.flight.start();
    }

    /** Shared WindFx sheath/orbit drawing remains independent of look pitch. */
    static Vector horizontal(Location at) {
        double yaw = Math.toRadians(at.getYaw());
        return new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
    }

    private static final class Flight implements MFx.Effect {
        final Player p;
        final PState state;
        final Edge edge;
        final World world;
        final long deadline;
        Vector steering;
        boolean finished;
        /** Blocks travelled, for the trophy hall's longest flight. */
        double flown;

        Flight(Player p, PState state, Edge edge) {
            this.p = p; this.state = state; this.edge = edge; world = p.getWorld();
            steering = p.getEyeLocation().getDirection().setY(0.25).normalize();
            deadline = Bukkit.getCurrentTick() + 1200;
        }

        void start() {
            // Switching in midair must not remove protection through the first landing.
            protectFall(p, state, world, () -> !finished);
            MFx.start(p, this);
            MFx.sound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1.1f, 0.8f);
            MFx.sound(p.getLocation(), Sound.ITEM_ELYTRA_FLYING, 0.8f, 1.6f);
            p.sendActionBar(Component.text("Wind Flight \u00b7 F to land", TextColor.color(WIND)));
            MythicModule.pauseHud(p, 30);
        }

        private boolean valid() {
            return !finished && EDGES.get(p) == edge && holding(p, world)   // owner 2026-11-04: Shift does nothing while flying
                    && !p.isFlying() && !p.isGliding() && !p.isInsideVehicle() && Bukkit.getCurrentTick() < deadline;
        }

        @Override public boolean frozen() {
            if (!valid()) return false;
            boolean frozen = TimeStopWorld.paused(p.getLocation(), p.getUniqueId());
            if (frozen) { p.setVelocity(new Vector()); p.setFallDistance(0); }
            return frozen;
        }

        @Override public boolean tick(int age) {
            if (!valid()) return false;
            Location at = p.getLocation();
            steering = MeteorRide.steer(steering, p.getEyeLocation().getDirection());
            if (age < 6) steering.setY(Math.max(0.55, steering.getY())).normalize();
            double wanted = MeteorRide.speed(age); // exact Skyfire ramp, including launch speed
            double allowed = flightClearance(p, at, steering, wanted);
            if (allowed < 0.15) {
                // owner 2026-11-04 "flying works for 1 sec": a blocked path no longer lands you - slide instead:
                // first level out along the ground, then rise over the obstacle, else hover in place
                Vector level = steering.clone().setY(Math.max(0, steering.getY()));
                if (level.lengthSquared() > 1e-4 && (allowed = flightClearance(p, at, level.normalize(), wanted)) >= 0.15) steering = level;
                else if ((allowed = flightClearance(p, at, new Vector(0, 1, 0), wanted * 0.6)) >= 0.15) steering = new Vector(0, 1, 0);
                else { p.setVelocity(new Vector()); p.setFallDistance(0); return true; }
            }
            allowed = TimeStopWorld.travel(at, steering, allowed, p.getUniqueId());
            p.setVelocity(steering.clone().multiply(allowed));
            flown += allowed;
            p.setFallDistance(0);
            state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 20);
            if (age % 2 == 0) {
                WindFx.tailwind(p, age);
                Location tail = at.clone().add(0, 0.45, 0).subtract(steering.clone().multiply(1.5));
                MFx.fx(Particle.SMALL_GUST, tail, 1, 0, 0);
                stroke(tail, 0.7f);
            }
            if (age % 12 == 0) MFx.sound(at, Sound.ENTITY_BREEZE_IDLE_AIR, 0.55f, 1.5f);
            return true;
        }

        @Override public void end() {
            if (finished) return;
            finished = true;
            if (edge.flight == this) edge.flight = null;
            Moves.cooldown(p, "whisperwind:flight", 200);
            state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 40);
            p.setFallDistance(0);
            dk.ondskabensherre.eventyr.trophy.Records.flight(p, flown, "Whisperwind");
            if (!p.isOnline() || p.isDead() || !world.equals(p.getWorld())) return;
            p.setVelocity(new Vector());
            MFx.sound(p.getLocation(), Sound.ENTITY_BREEZE_LAND, 0.8f, 1.3f);
        }
    }

    /** Meteor Ride body sweep plus every border corner, rather than only the player's centre. */
    static double flightClearance(Player p, Location from, Vector direction, double wanted) {
        double allowed = Math.min(wanted, MeteorRide.clearance(p, from, direction, wanted + 0.15));
        BoundingBox body = p.getBoundingBox().clone().expand(0.08, 0, 0.08);
        for (double d = 0; d <= allowed + 0.2; d += 0.2) {
            double step = Math.min(d, allowed);
            BoundingBox moved = body.clone().shift(direction.clone().multiply(step));
            for (double x : new double[]{moved.getMinX(), moved.getMaxX()})
                for (double z : new double[]{moved.getMinZ(), moved.getMaxZ()})
                    if (!from.getWorld().getWorldBorder().isInside(new Location(from.getWorld(), x, from.getY(), z)))
                        return Math.max(0, step - 0.2);
        }
        return allowed;
    }

    static void protectFall(Player p, PState state, World world, java.util.function.BooleanSupplier active) {
        state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 40);
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!world.equals(p.getWorld()) || age > 2400) return false;
                p.setFallDistance(0);
                state.noFallUntil = Math.max(state.noFallUntil, Bukkit.getCurrentTick() + 10);
                return active.getAsBoolean() || !p.isOnGround();
            }
            @Override public void end() {
                if (!p.isDead() && world.equals(p.getWorld()) && !p.isOnGround())
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 3600, 0, false, false, true));
            }
        });
    }

    // ------------------------------------------------------------------ Wind Wave (Sneak + right-click)

    /** Keep the signature id stable for saved weapons; only Whisperwind replaces Thousand Cuts. */
    public static boolean windWave(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.def() == null || !"whisperwind".equals(ctx.def().id) || !holding(p, p.getWorld())) return false;
        Cine.Cast cast = Cine.skillCast(ctx);
        if (cast == null) return false;
        Location origin = p.getLocation().add(0, 1, 0);
        double amount = ctx.num("damage", 150);
        MFx.sound(origin, Sound.ENTITY_BREEZE_INHALE, 1.2f, 0.7f);
        MFx.sound(origin, Sound.ENTITY_BREEZE_WIND_BURST, 1.5f, 0.6f);
        MFx.start(p, new MFx.Effect() {
            final Set<UUID> passed = new HashSet<>();
            @Override public boolean tick(int age) {
                if (age >= 30 || cast.cancelled || !holding(p, origin.getWorld())) return false;
                double inner = 14 * age / 30.0, outer = 14 * (age + 1) / 30.0;
                for (var entity : origin.getWorld().getNearbyEntities(BoundingBox.of(origin, outer, outer, outer))) {
                    if (!(entity instanceof LivingEntity target) || passed.contains(target.getUniqueId()) || !Targets.canHit(p, target)
                            || !shell(origin, target.getBoundingBox(), inner, outer) || !visible(origin, target)) continue;
                    passed.add(target.getUniqueId());
                    hit(p, cast, target, amount);
                    knock(target, origin, 1.8, 0.4);
                    MFx.fx(Particle.SWEEP_ATTACK, MFx.center(target), 1, 0, 0);
                }
                // Three great circles describe the sphere with open space between its wind ribbons.
                for (int plane = 0; plane < 3; plane++) for (int i = 0; i < 56; i++) {
                    double a = Math.PI * 2 * i / 56 + age * 0.04, x = Math.cos(a) * outer, y = Math.sin(a) * outer;
                    Location point = origin.clone().add(plane == 2 ? 0 : x, plane == 0 ? 0 : y, plane == 0 ? y : plane == 2 ? x : 0);
                    stroke(point, 0.55f);
                    if (plane == 0 && i % 14 == 0) MFx.fx(Particle.SMALL_GUST, point, 1, 0, 0);
                }
                if (age % 6 == 0) MFx.sound(origin, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.7f, 0.7f + age / 35f);
                return age < 29;
            }
        });
        return true;
    }

    /** AABB/spherical-shell intersection includes large bosses and excludes the interior behind the front. */
    static boolean shell(Location center, BoundingBox box, double inner, double outer) {
        double near = 0, far = 0;
        double[] c = {center.getX(), center.getY(), center.getZ()};
        double[] lo = {box.getMinX(), box.getMinY(), box.getMinZ()}, hi = {box.getMaxX(), box.getMaxY(), box.getMaxZ()};
        for (int i = 0; i < 3; i++) {
            double n = Math.max(0, Math.max(lo[i] - c[i], c[i] - hi[i]));
            double f = Math.max(Math.abs(lo[i] - c[i]), Math.abs(hi[i] - c[i]));
            near += n * n; far += f * f;
        }
        return near <= outer * outer && far >= inner * inner;
    }

    @Override public void used(Player p, PState s, AbilityContext ctx) {
        if ("sig:thousand_cuts".equals(ctx.ability().id)) s.lastAttack = Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ Tempest (Sneak + F)

    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        Edge edge = EDGES.get(p);
        if (edge != null && edge.flight != null) edge.flight.end();
        Location aim = Targets.aim(p, 24);
        if (!aim.isChunkLoaded()) { s.ultimateFailure = "Target area is not loaded - aim closer"; return false; }
        Location ground = Cine.groundUnder(aim);
        s.ultUntil = Bukkit.getCurrentTick() + 17 + Tempest.LIFE;
        Cine.Cast cast = new Cine.Cast(p, true);
        Cine.ultFlash(p, WIND, "\u224b");
        // Explicit owner scope also covers calls outside MythicModule's input dispatch.
        MFx.start(p, age -> {
            if (!holding(p, ground.getWorld()) || cast.cancelled) return false;
            if (age == 0) Cine.telegraph(ground, Tempest.R, 16, WIND, Particle.SMALL_GUST);
            if (age < 16) {
                if (age % 4 == 0) MFx.sound(ground, Sound.ENTITY_BREEZE_CHARGE, 1.5f, 0.5f + age * 0.04f);
                return true;
            }
            MFx.start(p, new Tempest(p, cast, ground));
            return false;
        });
        return true;
    }

    /** Layered translucent funnel and orbiting debris; the original capture/damage clock is unchanged. */
    private static final class Tempest implements MFx.Effect {
        static final int LIFE = 88, SLAM = 72, BARS = 3;
        static final double R = 18, H = 28;
        final Player p;
        final Cine.Cast cast;
        final Location at;
        final List<Display> bars = new ArrayList<>();
        final List<Display> debris = new ArrayList<>();
        final Display groundRing;
        final Set<LivingEntity> caught = new HashSet<>();

        Tempest(Player p, Cine.Cast cast, Location at) {
            this.p = p; this.cast = cast; this.at = at.clone();
            for (int i = 0; i < BARS; i++) {
                Display shell = Mythic80Fx.prop(cast, at, "wind_funnel");
                if (shell != null) bars.add(shell);
            }
            groundRing = Mythic80Fx.prop(cast,at.clone().add(0,.08,0),"wind_ring");
            for (int i=0;i<8;i++) {
                Display shard=Mythic80Fx.prop(cast,at,"wind_debris");
                if (shard!=null) debris.add(shard);
            }
            MFx.sound(at, Sound.ENTITY_BREEZE_WIND_BURST, 2f, 0.5f);
            MFx.sound(at, Sound.ITEM_TRIDENT_RIPTIDE_3, 2f, 0.6f);
            MFx.quake(at, 40, 3);
        }

        private boolean eligible(LivingEntity e) {
            if (!e.isValid() || e.isDead() || !at.getWorld().equals(e.getWorld()) || !Targets.canHit(p, e)) return false;
            Vector offset = e.getLocation().toVector().subtract(at.toVector());
            return offset.getY() >= -2 && offset.getY() <= H + 2
                    && offset.getX() * offset.getX() + offset.getZ() * offset.getZ() <= R * R
                    && visible(at.clone().add(0, 1, 0), e);
        }

        @Override public boolean tick(int age) {
            if (age >= LIFE || cast.cancelled || !holding(p, at.getWorld())) return false;
            if (age < SLAM) {
                double grow = Math.min(1, (age + 2) / 16.0);
                if (age % 2 == 0) {
                    for (int i=0;i<bars.size();i++) {
                        Display shell=bars.get(i);
                        double layer=1-i*.16;
                        shell.teleport(MFx.flat0(at).add(0,H*grow*.5,0));
                        Mythic80Fx.shape(shell,(float)(R*2*grow*layer),(float)(H*grow),(float)(R*2*grow*layer),
                                new org.joml.Quaternionf().rotateY((float)(age*(i%2==0?.085:-.065)+i*1.1)),2);
                    }
                    Mythic80Fx.shape(groundRing,(float)(R*2*grow),.06f,(float)(R*2*grow),
                            new org.joml.Quaternionf().rotateY(age*.035f),2);
                    for (int i=0;i<debris.size();i++) {
                        double h=2+(i*3+age*.22)%24;
                        double radius=(1.3+16.7*Math.pow(h/H,.8))*.88*grow;
                        double a=age*.19+i*2.4;
                        Display shard=debris.get(i);
                        shard.teleport(MFx.flat0(at).add(Math.cos(a)*radius,h*grow,Math.sin(a)*radius));
                        Cine.size(shard,.55f+i%3*.23f,age*.2f,i+age*.13f,2);
                    }
                }
                for (int i = 0; i < 20; i++) {
                    double h = H * i / 19.0 * grow, radius = (1.3 + 16.7 * Math.pow(h / H, 0.8)) * grow;
                    double a = age * 0.3 + h * 0.48;
                    stroke(at.clone().add(Math.cos(a) * radius, h, Math.sin(a) * radius), 0.9f);
                    stroke(at.clone().add(-Math.cos(a) * radius, h, -Math.sin(a) * radius), 0.65f);
                }
                if (age % 4 == 0) MFx.ring(at.clone().add(0, 0.25, 0), R, 64, l -> stroke(l, 0.65f));
                if (age % 12 == 0) {
                    double a = age * 0.4;
                    Location high = at.clone().add(Math.cos(a) * 13, 26, Math.sin(a) * 13);
                    Location bend = at.clone().add(Math.cos(a + 0.6) * 8, 16, Math.sin(a + 0.6) * 8);
                    MFx.line(high, bend, 0.5, l -> stroke(l, 0.7f));
                    MFx.line(bend, at.clone().add(0, 4, 0), 0.5, l -> stroke(l, 0.7f));
                    MFx.sound(high, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 1.5f);
                }
                if (age % 8 == 0) MFx.sound(at, Sound.ITEM_ELYTRA_FLYING, 1.5f, 0.65f + age / 100f);
                // A cylinder captures ground-level enemies across the full eighteen-block radius.
                for (var entity : at.getWorld().getNearbyEntities(BoundingBox.of(at.clone().add(0, H / 2, 0), R, H / 2 + 2, R))) {
                    if (!(entity instanceof LivingEntity e) || !eligible(e)) continue;
                    Vector radial = e.getLocation().toVector().subtract(at.toVector()).setY(0);
                    if (radial.lengthSquared() > R * R) continue;
                    if (caught.add(e) && e instanceof Player player)
                        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 240, 0, false, false, true));
                    if (Moves.isBoss(e)) { Cine.pull(e, at, 0.12); continue; }
                    double a = Math.atan2(radial.getZ(), radial.getX()) + 0.35;
                    double lift = Math.min(e instanceof Player ? 3.5 : 10, 1 + age * 0.16);
                    Location want = at.clone().add(Math.cos(a) * (2 + lift * 0.35), lift, Math.sin(a) * (2 + lift * 0.35));
                    Vector velocity = want.toVector().subtract(e.getLocation().toVector()).multiply(0.22);
                    double cap = e instanceof Player ? 0.65 : 1.25;
                    if (velocity.length() > cap) velocity.normalize().multiply(cap);
                    e.setVelocity(velocity); // vanilla collision stops walls and ceilings
                    e.setFallDistance(0);
                }
                if (age % 12 == 0) for (LivingEntity e : caught) if (eligible(e)) {
                    hit(p, cast, e, pw() * 18);
                    MFx.fx(Particle.SWEEP_ATTACK, MFx.center(e), 1, 0.1, 0);
                }
                if (age == SLAM - 6) {
                    Mythic77Fx.beat(cast, "Tempest - THE EYE CLOSES", WIND);
                    MFx.sound(at, Sound.ENTITY_BREEZE_INHALE, 2f, 0.5f);
                }
            }
            if (age == SLAM) {
                for (LivingEntity e : caught) if (eligible(e) && !Moves.isBoss(e)) {
                    e.setVelocity(new Vector(0, e instanceof Player ? -0.45 : -2.4, 0));
                    e.setFallDistance(0);
                }
                for (Display bar : bars) Cine.fadeOut(bar, 5);
                for (Display shard : debris) Cine.fadeOut(shard,5);
                Cine.fadeOut(groundRing,5);
            }
            if (age == SLAM + 3) {
                for (LivingEntity e : caught) if (eligible(e)) {
                    hit(p, cast, e, pw() * 900);
                    knock(e, at, 1.6, 0.6);
                }
                for (LivingEntity e : Targets.near(p, at.clone().add(0, 0.6, 0), R)) if (!caught.contains(e) && eligible(e)) {
                    hit(p, cast, e, pw() * 90);
                    knock(e, at, 1.8, 0.6);
                }
                MFx.disc(p, at.clone().add(0, 0.2, 0), R, 10, WIND);
                MFx.sound(at, Sound.ENTITY_WARDEN_SONIC_BOOM, 2f, 0.6f);
                MFx.sound(at, Sound.ENTITY_BREEZE_WIND_BURST, 2f, 0.5f);
                MFx.quake(at, 42, 4);
            }
            return true;
        }

        @Override public void end() {
            for (Display bar : bars) MFx.remove(bar);
            for (Display shard : debris) MFx.remove(shard);
            MFx.remove(groundRing);
            for (LivingEntity e : caught) if (e.isValid() && !e.isDead() && at.getWorld().equals(e.getWorld())) {
                e.setFallDistance(0);
                if (e instanceof Player player && !player.isOnGround())
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 160, 0, false, false, true));
            }
            caught.clear();
        }
    }
}
