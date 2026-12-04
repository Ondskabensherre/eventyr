package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityModule;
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
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Orrery of the Hollow Star (End mythic, 2026-11-05): a shulker-shell staff that holds a captured star. A gravity
 * caster: Shell Plating (orbiting shell plates absorb hits and fire back), homing Shell Shots that float their targets,
 * Gravity Well (right-click), Shell Lock (sneak + right-click), Gravity Flip (F) and the Hollow Sky ultimate, an
 * armillary orrery that unweights the battlefield, rains shell shots and then drops everything at once.
 * Bosses only take damage: no lifts, pulls or slams. No terrain is touched.
 */
final class HollowStar implements Moveset {
    static final String ID = "hollow_star_orrery";
    static final int SHELL = 0xC9A4E8, STAR = 0x7FF5E0, DEEP = 0x5B3A7A, VOID = 0x140F1E;
    private static final int MAX_PLATES = 3;
    /** Awakened (Second Star): plates grow back every 4 s instead of 6 s. */
    private static int plateEvery() { return MythicModule.awakened(ID) ? 80 : 120; }
    private final Map<UUID, Plating> plating = new HashMap<>();
    private final Map<UUID, Long> shellUntil = new HashMap<>();

    private static double pw() { return Power.of(ID); }
    @Override public boolean melee() { return false; }
    @Override public int color() { return SHELL; }
    @Override public String glyph() { return "✪"; }

    // ------------------------------------------------------------------ shared

    /** Weightlessness: non-bosses float (players for half as long). Bosses are never lifted. */
    static void lift(LivingEntity v, int ticks, int amplifier) {
        if (Moves.isBoss(v) || ticks <= 0) return;
        boolean player = v instanceof Player;
        v.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, player ? Math.max(1, ticks / 2) : ticks,
                player ? 0 : amplifier, false, false, true));
    }

    /** A homing shell shot: a small spinning shell (if the cast has display room) with a lavender-teal trail. */
    static void shot(Player p, Cine.Cast c, Location from, Vector dir, LivingEntity seek, double damage, int liftTicks, boolean prop) {
        Bolt b = new Bolt(p, from, dir.clone().normalize().multiply(0.95));
        b.range = 30;
        b.radius = 0.5;
        b.seek = seek;
        b.turn = seek == null ? 0 : 0.2;
        BlockDisplay core = prop && c.room(1) ? MFx.block(p, MFx.flat0(from), Material.PURPUR_BLOCK, 0.26f, 0.26f, 0.26f, Color.fromRGB(STAR)) : null;
        int[] age = {0};
        b.trail = l -> {
            MFx.dust(l, VOID, 0.6f, 1, 0);
            MFx.dust(l.clone().add(0, 0.04, 0), age[0] % 2 == 0 ? SHELL : STAR, 0.45f, 1, 0);
        };
        b.each = bolt -> {
            age[0]++;
            if (core != null && core.isValid()) {
                core.teleport(MFx.flat0(bolt.pos));
                Cine.size(core, 0.26f, age[0] * 0.5f, age[0] * 0.3f, 1);
            }
            if (age[0] % 3 == 0) MFx.fx(Particle.GLOW, bolt.pos, 1, 0.05, 0);
        };
        b.onHit = (v, at) -> {
            c.hit(v, damage);
            lift(v, liftTicks, 0);
            MFx.flash(at, STAR);
            MFx.sound(at, Sound.ENTITY_SHULKER_BULLET_HIT, 0.9f, 1.1f);
        };
        b.onEnd = (at, any) -> {
            if (core != null) MFx.remove(core);
            if (!any && at != null) { MFx.fx(Particle.GLOW, at, 3, 0.15, 0.02); MFx.sound(at, Sound.ENTITY_SHULKER_BULLET_HURT, 0.5f, 1.3f); }
        };
        MFx.start(p, b);
    }

    /** The staff's star: just above and in front of the hand. */
    static Location star(Player p) {
        return MFx.hand(p).add(0, 0.75, 0).add(MFx.flat(p.getLocation().getDirection()).multiply(0.2));
    }

    // ------------------------------------------------------------------ passive: Shell Plating

    private final class Plating {
        final List<BlockDisplay> plates = new ArrayList<>();
        long next, guardTick = -1;
    }

    private BlockDisplay plate(Player p) {
        BlockDisplay d = MFx.block(p, MFx.flat0(p.getLocation()), Material.PURPUR_BLOCK, 0.01f, 0.01f, 0.01f, Color.fromRGB(SHELL));
        d.setTeleportDuration(2);
        return d;
    }

    @Override public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.SHELL, s.meter >= MythicModule.rules().ultimate_meter.max);
        Plating pl = plating.computeIfAbsent(p.getUniqueId(), k -> new Plating());
        pl.plates.removeIf(d -> !d.isValid());
        if (pl.next == 0) pl.next = now + 40;
        if (now >= pl.next && pl.plates.size() < MAX_PLATES && !MythicControl.disabled(p)) {
            pl.plates.add(plate(p));
            pl.next = now + plateEvery();
            MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_CLOSE, 0.45f, 1.5f);
        } else if (pl.plates.size() >= MAX_PLATES) pl.next = now + plateEvery();
        if (now % 2 == 0) for (int i = 0; i < pl.plates.size(); i++) {
            double a = now * 0.07 + i * Math.PI * 2 / Math.max(1, pl.plates.size());
            BlockDisplay d = pl.plates.get(i);
            d.teleport(MFx.flat0(p.getLocation()).add(Math.cos(a) * 0.95, 0.95 + Math.sin(now * 0.09 + i) * 0.07, Math.sin(a) * 0.95));
            Quaternionf q = new Quaternionf().rotateY((float) (-a + Math.PI / 2)).rotateX(0.25f);
            MFx.shape(d, q.transform(new Vector3f(-0.21f, -0.25f, -0.05f)), q, new Vector3f(0.42f, 0.5f, 0.1f), 2);
        }
        if (now % 14 == 0) MFx.fx(Particle.GLOW, star(p), 1, 0.08, 0);
    }

    @Override public void guard(Player p, PState s, EntityDamageEvent e) {
        long now = Bukkit.getCurrentTick();
        if (shellUntil.getOrDefault(p.getUniqueId(), 0L) > now) {
            Damage.reduce(e, 0.75);
            MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_HURT_CLOSED, 0.8f, 1.0f);
            return;
        }
        Plating pl = plating.get(p.getUniqueId());
        if (pl == null || pl.plates.isEmpty() || pl.guardTick == now || e.getDamage() < 1) return;
        if (!(e instanceof EntityDamageByEntityEvent) && e.getCause() != EntityDamageEvent.DamageCause.MAGIC) return;
        // One plate per tick. The reduction applies now; the plate is only spent (and fires back) if the hit was not
        // cancelled later by team, duel or encounter rules.
        pl.guardTick = now;
        Damage.reduce(e, 0.4);
        LivingEntity source = MythicLocks.source(e);
        MFx.later(p, 0, () -> {
            if (e.isCancelled() || pl.plates.isEmpty() || !p.isOnline() || p.isDead()) return;
            BlockDisplay d = pl.plates.removeLast();
            Location at = d.getLocation();
            MFx.remove(d);
            pl.next = Math.max(pl.next, Bukkit.getCurrentTick() + plateEvery());
            MFx.fx(Particle.GLOW, at, 6, 0.2, 0.03);
            MFx.dust(at, SHELL, 0.9f, 4, 0.2);
            MFx.sound(at, Sound.ENTITY_SHULKER_HURT_CLOSED, 0.9f, 1.2f);
            if (source != null && source.isValid() && !source.isDead() && Targets.canHit(p, source)) {
                Cine.Cast c = new Cine.Cast(p, false);
                shot(p, c, at, MFx.center(source).toVector().subtract(at.toVector()), source, pw() * 14, 10, false);
            }
        });
    }

    @Override public String hud(Player p, PState s, long now) {
        Plating pl = plating.get(p.getUniqueId());
        int n = pl == null ? 0 : pl.plates.size();
        AbilityModule am = AbilityModule.get();
        long flip = am == null ? 0 : am.cooldownLeft(p, "mythic:orrery_flip");
        long shell = am == null ? 0 : am.cooldownLeft(p, "mythic:orrery_shell");
        return "Plates " + "◆".repeat(n) + "◇".repeat(MAX_PLATES - n)
                + " · " + (flip > 0 ? "Flip " + (flip + 19) / 20 + "s" : "F Flip")
                + " · " + (shell > 0 ? "Shell " + (shell + 19) / 20 + "s" : "Sneak+R Shell");
    }

    // ------------------------------------------------------------------ combo: Shell Shot x2, Triad Volley

    @Override public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        Location from = star(p);
        Vector dir = p.getEyeLocation().getDirection().normalize();
        if (direct != null && !Targets.canHit(p, direct)) direct = null;
        if (step < 3) {
            LivingEntity seek = direct != null ? direct : Targets.looking(p, 28);
            if (seek == null) {
                List<LivingEntity> cone = Targets.cone(p, 24, 30);
                seek = cone.isEmpty() ? null : cone.getFirst();
            }
            shot(p, c, from, dir, seek, pw() * 30, 16, true);
            MFx.sound(from, Sound.ENTITY_SHULKER_SHOOT, 0.8f, step == 1 ? 1.25f : 1.05f);
            MFx.fx(Particle.GLOW, from, 3, 0.1, 0.02);
            return;
        }
        List<LivingEntity> cone = new ArrayList<>(Targets.cone(p, 24, 70));
        if (direct != null && !cone.contains(direct)) cone.addFirst(direct);
        for (int i = 0; i < 3; i++) {
            double yaw = Math.toRadians((i - 1) * 22);
            Vector d = dir.clone().rotateAroundY(yaw);
            LivingEntity seek = cone.isEmpty() ? null : cone.get(Math.min(i, cone.size() - 1));
            if (cone.size() >= 3) seek = cone.get(i);
            shot(p, c, from, d, seek, pw() * 24, 24, true);
        }
        MFx.sound(from, Sound.ENTITY_SHULKER_SHOOT, 1f, 0.8f);
        MFx.sound(from, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.4f);
        MythicVisuals.cue(c, from, 1.2, 6, MythicVisuals.Theme.SHELL);
    }

    // ------------------------------------------------------------------ right-click: Gravity Well

    /** Signature gravity_well: the star is thrown (22 blocks) and opens a 3-second well that pulls, then inverts. */
    boolean gravityWell(Player p) {
        Cine.Cast c = new Cine.Cast(p, false);
        Location from = star(p);
        Vector dir = p.getEyeLocation().getDirection().normalize();
        Bolt b = new Bolt(p, from, dir.clone().multiply(1.3));
        b.range = 22;
        b.radius = 0.6;
        BlockDisplay orb = c.room(1) ? MFx.block(p, MFx.flat0(from), Material.SEA_LANTERN, 0.35f, 0.35f, 0.35f, Color.fromRGB(STAR)) : null;
        int[] age = {0};
        b.trail = l -> MFx.dust(l, age[0] % 2 == 0 ? STAR : SHELL, 0.6f, 1, 0);
        b.each = bolt -> {
            age[0]++;
            if (orb != null && orb.isValid()) { orb.teleport(MFx.flat0(bolt.pos)); Cine.size(orb, 0.35f, age[0] * 0.6f, age[0] * 0.4f, 1); }
        };
        b.onEnd = (at, any) -> {
            if (!p.isOnline() || p.isDead() || at == null || at.getWorld() != p.getWorld()) { if (orb != null) MFx.remove(orb); return; }
            Location center = at.clone().subtract(dir.clone().multiply(0.4));
            well(p, c, center, orb);
        };
        MFx.sound(from, Sound.ENTITY_SHULKER_SHOOT, 1f, 0.6f);
        MFx.sound(from, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.7f, 1.4f);
        MFx.start(p, b);
        return true;
    }

    private void well(Player p, Cine.Cast c, Location center, BlockDisplay orb) {
        World w = center.getWorld();
        MFx.sound(center, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.6f);
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!p.isOnline() || p.isDead() || p.getWorld() != w || !center.isChunkLoaded()) return false;
                if (orb != null && orb.isValid() && age % 2 == 0) {
                    orb.teleport(MFx.flat0(center));
                    Cine.size(orb, (float) (0.35 + Math.min(1, age / 12.0) * 0.55), age * 0.2f, age * 0.13f, 2);
                }
                if (age % 2 == 0) {
                    MythicVisuals.orbit(center, 2.6, 1.0, age * 0.15, SHELL, 14);
                    MythicVisuals.orbit(center, 3.4, -0.7, -age * 0.11, STAR, 14);
                    MFx.fx(Particle.PORTAL, center, 12, 0.2, 1.6);
                    for (LivingEntity v : Targets.near(p, center, 7)) {
                        if (Moves.isBoss(v)) continue;
                        Vector to = center.toVector().subtract(MFx.center(v).toVector());
                        if (to.lengthSquared() < 1.4) continue;
                        double pull = v instanceof Player ? 0.22 : 0.34;
                        v.setVelocity(to.normalize().multiply(pull).setY(Math.max(-0.1, Math.min(0.15, to.getY() * 0.1))));
                    }
                }
                if (age % 10 == 5) {
                    for (LivingEntity v : Targets.near(p, center, 7)) c.hit(v, pw() * 16);
                    MFx.sound(center, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 0.8f + age * 0.015f);
                }
                if (age >= 60) {
                    for (LivingEntity v : Targets.near(p, center, 7)) {
                        c.hit(v, pw() * 80);
                        if (!Moves.isBoss(v)) {
                            v.setVelocity(v.getVelocity().setY(v instanceof Player ? 0.7 : 1.0));
                            lift(v, 30, 0);
                        }
                    }
                    Cine.impact(c, center, 7, STAR, Particle.GLOW, Material.PURPUR_BLOCK, 3,
                            Sound.ENTITY_SHULKER_SHOOT, 0.5f, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.2f, Sound.ENTITY_SHULKER_BULLET_HIT, 0.6f);
                    return false;
                }
                return true;
            }
            @Override public void end() { if (orb != null) Cine.fadeOut(orb, 6); }
        });
    }

    // ------------------------------------------------------------------ sneak + right-click: Shell Lock

    @Override public void sneakUse(Player p, PState s) {
        if (!Moves.ready(p, "orrery_shell", "Shell Lock")) return;
        Moves.cooldown(p, "orrery_shell", 320);
        Cine.Cast c = new Cine.Cast(p, false);
        long now = Bukkit.getCurrentTick();
        shellUntil.put(p.getUniqueId(), now + 40);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 3, false, false, false));
        List<BlockDisplay> panels = new ArrayList<>();
        for (int i = 0; i < 7 && c.room(1); i++) panels.add(MFx.block(p, MFx.flat0(p.getLocation()), Material.PURPUR_BLOCK, 0.01f, 0.01f, 0.01f, Color.fromRGB(SHELL)));
        World w = p.getWorld();
        MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_CLOSE, 1.3f, 0.6f);
        MFx.sound(p.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.6f, 0.6f);
        MFx.start(p, new MFx.Effect() {
            boolean burst;
            @Override public boolean tick(int age) {
                if (!p.isOnline() || p.isDead() || p.getWorld() != w || !ID.equals(MythicModule.mythicId(p.getInventory().getItemInMainHand()))) return false;
                double close = Math.min(1, (age + 1) / 6.0);
                double r = 1.7 - 0.9 * close;
                Location base = MFx.flat0(p.getLocation());
                if (age % 2 == 0) for (int i = 0; i < panels.size(); i++) {
                    BlockDisplay d = panels.get(i);
                    if (i == 6) {
                        d.teleport(base.clone().add(0, 2.25 + (1 - close) * 1.2, 0));
                        MFx.shape(d, new Vector3f(-0.75f, -0.06f, -0.75f), new Quaternionf().rotateY(age * 0.05f), new Vector3f(1.5f, 0.12f, 1.5f), 2);
                        continue;
                    }
                    double a = i * Math.PI / 3 + age * 0.03;
                    d.teleport(base.clone().add(Math.cos(a) * r, 0.05, Math.sin(a) * r));
                    Quaternionf q = new Quaternionf().rotateY((float) (-a + Math.PI / 2)).rotateX(-0.12f);
                    MFx.shape(d, q.transform(new Vector3f(-0.48f, 0, -0.06f)), q, new Vector3f(0.96f, 2.1f, 0.12f), 2);
                }
                if (age % 5 == 0) MFx.fx(Particle.GLOW, p.getLocation().add(0, 1, 0), 2, 0.5, 0.01);
                if (age >= 40) { burst = true; return false; }
                return true;
            }
            @Override public void end() {
                shellUntil.remove(p.getUniqueId());
                for (int i = 0; i < panels.size(); i++) {
                    BlockDisplay d = panels.get(i);
                    if (!d.isValid()) continue;
                    double a = i * Math.PI / 3;
                    d.teleport(MFx.flat0(d.getLocation()).add(i == 6 ? 0 : Math.cos(a) * 2.2, i == 6 ? 1.5 : 0.6, i == 6 ? 0 : Math.sin(a) * 2.2));
                    Cine.fadeOut(d, 8);
                }
                if (!burst || !p.isOnline() || p.isDead()) return;
                MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_OPEN, 1.4f, 0.7f);
                MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_SHOOT, 1.2f, 0.7f);
                List<LivingEntity> near = Targets.near(p, p.getLocation(), 16);
                Location from = p.getLocation().add(0, 1.2, 0);
                for (int i = 0; i < 6; i++) {
                    double a = i * Math.PI / 3;
                    LivingEntity seek = near.isEmpty() ? null : near.get(i % near.size());
                    shot(p, c, from, new Vector(Math.cos(a), 0.35, Math.sin(a)), seek, pw() * 26, 20, false);
                }
                Plating pl = plating.computeIfAbsent(p.getUniqueId(), k -> new Plating());
                while (pl.plates.size() < MAX_PLATES) pl.plates.add(plate(p));
                MythicVisuals.contact(c, from, 2.2, MythicVisuals.Theme.SHELL, false);
            }
        });
    }

    // ------------------------------------------------------------------ F: Gravity Flip

    @Override public void skill3(Player p, PState s, ItemDef def) {
        LivingEntity look = Targets.looking(p, 24);
        List<LivingEntity> list = look != null ? Targets.near(p, look.getLocation(), 3) : Targets.near(p, Targets.aim(p, 24), 3.5);
        if (look != null && !list.contains(look)) list.addFirst(look);
        if (list.isEmpty()) {
            p.sendActionBar(Component.text("Gravity Flip: look at an enemy", TextColor.color(SHELL)));
            MythicModule.pauseHud(p, 30);
            return;
        }
        if (!Moves.ready(p, "orrery_flip", "Gravity Flip")) return;
        Moves.cooldown(p, "orrery_flip", 200);
        if (list.size() > 4) list = new ArrayList<>(list.subList(0, 4));
        Cine.Cast c = new Cine.Cast(p, false);
        MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_TELEPORT, 1f, 0.7f);
        MFx.sound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.8f, 1.6f);
        Set<UUID> landed = new HashSet<>(), flipped = new HashSet<>();
        for (LivingEntity v : list) flipped.add(v.getUniqueId());
        for (LivingEntity v : list) {
            boolean boss = Moves.isBoss(v);
            boolean player = v instanceof Player;
            if (!boss) v.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, player ? 10 : 14, player ? 3 : 6, false, false, true));
            Location ground = v.getLocation();
            World w = v.getWorld();
            MFx.start(p, age -> {
                if (!v.isValid() || v.isDead() || v.getWorld() != w || !p.isOnline() || p.isDead()) return false;
                if (age < 16) {
                    if (age % 2 == 0) MFx.ring(ground.clone().add(0, 0.1 + age * 0.25, 0), 0.9, 10, l -> MFx.dust(l, age % 4 == 0 ? STAR : SHELL, 0.6f, 1, 0));
                    return true;
                }
                if (age == 16) {
                    if (boss) { slam(p, c, v, landed, flipped); return false; }
                    v.removePotionEffect(PotionEffectType.LEVITATION);
                    v.setVelocity(new Vector(0, player ? -1.5 : -2.2, 0));
                    MFx.sound(v.getLocation(), Sound.ENTITY_SHULKER_BULLET_HURT, 1f, 0.5f);
                }
                if (player) v.setFallDistance(0);
                if (v.isOnGround() || age > 50) { slam(p, c, v, landed, flipped); return false; }
                MFx.fx(Particle.GLOW, MFx.center(v), 1, 0.2, 0);
                return true;
            });
        }
    }

    /** Gravity Flip landing: 70 x power to the flipped target, 30 x power to others within 3 blocks. */
    private void slam(Player p, Cine.Cast c, LivingEntity v, Set<UUID> landed, Set<UUID> flipped) {
        if (!landed.add(v.getUniqueId())) return;
        Location at = v.getLocation();
        c.hit(v, pw() * 70);
        for (LivingEntity o : Targets.near(p, at, 3)) if (!flipped.contains(o.getUniqueId())) c.hit(o, pw() * 30);
        MythicVisuals.contact(c, at.clone().add(0, 0.3, 0), 2.2, MythicVisuals.Theme.SHELL, false);
        MFx.disc(p, at, 3, 5, STAR);
        MFx.sound(at, Sound.ITEM_MACE_SMASH_GROUND, 0.9f, 1.2f);
    }

    // ------------------------------------------------------------------ ultimate: The Hollow Sky

    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        if (!p.isOnline() || p.isDead()) return false;
        Cine.Cast c = new Cine.Cast(p, true);
        Location center = Cine.groundUnder(Targets.aim(p, 22));
        s.ultUntil = Bukkit.getCurrentTick() + 160L;
        Cine.ultFlash(p, SHELL, "✪");
        Cine.telegraph(center, 14, 30, SHELL, Particle.GLOW);
        MFx.sound(p.getLocation(), Sound.ENTITY_SHULKER_OPEN, 1.6f, 0.5f);
        MFx.sound(center, Sound.BLOCK_END_PORTAL_SPAWN, 1.1f, 1.3f);
        MFx.start(p, new Sky(p, c, center));
        return true;
    }

    /** The orrery: a captured star inside three tilted, turning rings of purpur bars, 9 blocks above the field. */
    private final class Sky implements MFx.Effect {
        static final int GROW = 30, DROP = 130, SLAM = 138, BARS = 8;
        static final double ZONE = 14;
        final Player p;
        final Cine.Cast c;
        final Location center, sky;
        final World world;
        final BlockDisplay orb;
        final List<List<BlockDisplay>> rings = new ArrayList<>();
        final double[] radius = {4.6, 6.4, 8.2}, tilt = {0.0, 1.05, -1.05}, spin = {0.05, -0.035, 0.028}, precess = {0, 0.012, -0.016};

        Sky(Player p, Cine.Cast c, Location center) {
            this.p = p;
            this.c = c;
            this.center = center.clone();
            this.sky = center.clone().add(0, 10, 0);
            this.world = center.getWorld();
            BlockDisplay o = c.room(1) ? MFx.block(p, MFx.flat0(sky), Material.SEA_LANTERN, 0.01f, 0.01f, 0.01f, Color.fromRGB(STAR)) : null;
            if (o != null) { o.setViewRange(6f); o.setTeleportDuration(2); }
            this.orb = o;
            for (int k = 0; k < 3; k++) {
                List<BlockDisplay> ring = new ArrayList<>();
                for (int i = 0; i < BARS && c.room(1); i++) {
                    BlockDisplay d = MFx.block(p, MFx.flat0(sky), Material.PURPUR_PILLAR, 0.01f, 0.01f, 0.01f, Color.fromRGB(k == 1 ? STAR : SHELL));
                    d.setViewRange(6f);
                    d.setTeleportDuration(2);
                    ring.add(d);
                }
                rings.add(ring);
            }
        }

        Location ringPoint(int k, double theta, int age, double scale) {
            double phi = age * precess[k] + k * 1.1;
            Vector u = new Vector(Math.cos(phi), 0, Math.sin(phi));
            Vector wv = new Vector(-Math.sin(phi), 0, Math.cos(phi));
            Vector v = wv.multiply(Math.cos(tilt[k])).add(new Vector(0, Math.sin(tilt[k]), 0));
            double r = radius[k] * scale;
            double t = theta + age * spin[k];
            return sky.clone().add(u.multiply(Math.cos(t) * r)).add(v.multiply(Math.sin(t) * r));
        }

        @Override public boolean tick(int age) {
            if (!p.isOnline() || p.isDead() || p.getWorld() != world || !center.isChunkLoaded()) return false;
            double grow = age < GROW ? (age + 1) / (double) GROW : age >= DROP ? Math.max(0.05, 1 - (age - DROP) / 8.0) : 1;
            if (age % 2 == 0) {
                for (int k = 0; k < rings.size(); k++) {
                    List<BlockDisplay> ring = rings.get(k);
                    for (int i = 0; i < ring.size(); i++) {
                        Location a = ringPoint(k, i * Math.PI * 2 / BARS, age, grow);
                        Location b = ringPoint(k, (i + 1) * Math.PI * 2 / BARS, age, grow);
                        MFx.stretch(ring.get(i), a, b, 0.32f, 2);
                    }
                }
                if (orb != null && orb.isValid()) {
                    orb.teleport(MFx.flat0(sky));
                    float size = (float) (2.2 * (age < GROW ? grow : age >= DROP ? 1.4 : 1 + Math.sin(age * 0.2) * 0.06));
                    Cine.size(orb, size, age * 0.08f, age * 0.05f, 2);
                }
                MFx.fx(Particle.GLOW, sky, 2, 0.6, 0.01);
            }
            if (age < GROW) {
                if (age % 5 == 0) MFx.sound(sky, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.2f, 0.6f + age * 0.03f);
                return true;
            }
            if (age < DROP) {
                List<LivingEntity> zone = Targets.near(p, center, ZONE);
                if (age % 5 == 0) for (LivingEntity v : zone) lift(v, 12, 1);
                if (age % 6 == 0 && !zone.isEmpty()) {
                    LivingEntity target = zone.get(ThreadLocalRandom.current().nextInt(zone.size()));
                    int k = ThreadLocalRandom.current().nextInt(rings.size());
                    Location from = ringPoint(k, ThreadLocalRandom.current().nextDouble(Math.PI * 2), age, 1);
                    shot(p, c, from, MFx.center(target).toVector().subtract(from.toVector()), target, pw() * 22, 0, false);
                    MFx.sound(from, Sound.ENTITY_SHULKER_SHOOT, 0.9f, 0.9f + ThreadLocalRandom.current().nextFloat() * 0.4f);
                }
                if (age % 20 == 0) {
                    MFx.sound(sky, Sound.BLOCK_BEACON_AMBIENT, 1.4f, 1.6f);
                    MFx.ring(center.clone().add(0, 0.2, 0), ZONE, 36, l -> MFx.dust(l, SHELL, 0.9f, 1, 0));
                }
                return true;
            }
            if (age == DROP) {
                MFx.sound(sky, Sound.ENTITY_SHULKER_CLOSE, 2f, 0.5f);
                MFx.sound(sky, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 2f, 0.5f);
                for (LivingEntity v : Targets.near(p, center, ZONE + 4)) {
                    if (Moves.isBoss(v)) continue;
                    v.removePotionEffect(PotionEffectType.LEVITATION);
                    v.setVelocity(new Vector(0, v instanceof Player ? -1.6 : -2.4, 0));
                    if (v instanceof Player pl) pl.setFallDistance(0);
                }
            }
            if (age > DROP && age < SLAM) {
                MFx.line(sky, center, 0.8, l -> MFx.dust(l, age % 2 == 0 ? STAR : SHELL, 0.8f, 1, 0.1));
                for (Player o : world.getPlayers()) if (o.getLocation().distanceSquared(center) < (ZONE + 4) * (ZONE + 4)) o.setFallDistance(0);
            }
            if (age >= SLAM) {
                for (LivingEntity v : Targets.near(p, center, ZONE)) c.hit(v, pw() * 220);
                Cine.impact(c, center, ZONE, STAR, Particle.GLOW, Material.PURPUR_BLOCK, 3, Sound.ENTITY_SHULKER_BULLET_HIT, 0.4f,
                        Sound.ENTITY_GENERIC_EXPLODE, 0.6f, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 0.6f);
                Cine.shake(center, 40, 4);
                MythicVisuals.aftermath(c, center, ZONE * 0.7, 40, MythicVisuals.Theme.SHELL, 0);
                return false;
            }
            return true;
        }

        @Override public void end() {
            if (orb != null) Cine.fadeOut(orb, 10);
            for (List<BlockDisplay> ring : rings) for (BlockDisplay d : ring) Cine.fadeOut(d, 8);
        }
    }

    // ------------------------------------------------------------------ cleanup

    @Override public void unheld(Player p, PState s) {
        Plating pl = plating.remove(p.getUniqueId());
        if (pl != null) pl.plates.forEach(MFx::remove);
        shellUntil.remove(p.getUniqueId());
    }

    void clear() {
        for (Plating pl : plating.values()) pl.plates.forEach(MFx::remove);
        plating.clear();
        shellUntil.clear();
    }
}
