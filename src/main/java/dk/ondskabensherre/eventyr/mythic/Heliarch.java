package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Heliarch Uplink Cannon: a tech sniper. Pulse shots while the platform charges, Orbital Ping spends a tenth of the
 * charge on a small precision strike, Target Designator marks an enemy for the holder's team only, and Sneak + F asks
 * the platform for a status report. The Heliarch Strike itself is a signature (another module).
 */
final class Heliarch implements Moveset {

    private static final int CYAN = 0x5FE3FF;
    private static final int RED = 0xFF2B2B;
    static final NamespacedKey CHARGE = Keys.key("heliarch_charge");
    private static final NamespacedKey SHOTS = Keys.key("heliarch_shots_used");
    private static final Map<UUID, Deque<Mark>> MARKS = new HashMap<>();
    private static final String[] REPORTS = {
            "Orbit stable. Lens array nominal.",
            "Reactor temperature within tolerance.",
            "Debris field clear. Awaiting target.",
            "Targeting array aligned to your position.",
            "Heat sinks venting. All systems green.",
            "Uplink latency: 0.4 seconds. Holding."
    };

    @Override public boolean melee() { return false; }
    @Override public int color() { return CYAN; }
    @Override public String glyph() { return "⌖"; }

    /** Forgets every mark (plugin disable; the boxes themselves are temporary entities). */
    static void clear() {
        for (Deque<Mark> marks : MARKS.values()) for (Mark mark : marks) unmark(mark);
        MARKS.clear();
        HeliarchBeam.clear();
    }

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    private static double pw() {
        return Power.of(MythicModule.HELIARCH);
    }

    private static Double charge(ItemStack s) {
        return s.getPersistentDataContainer().get(CHARGE, PersistentDataType.DOUBLE);
    }

    // ------------------------------------------------------------------ combo: held beam (default) or pulse shots

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        if (p.isHandRaised()) return; // scoped: left-click belongs to the strike
        if (HeliarchBeam.enabled()) { HeliarchBeam.attack(p, s); return; } // held sun-plasma beam (TASK70)
        boolean heavy = step == 3;
        Cine.Cast c = new Cine.Cast(p, false);
        HeliarchFx.prime(p, heavy);
        Cine.windup(c, () -> MFx.hand(p).add(0, 0.35, 0).add(p.getEyeLocation().getDirection().multiply(0.6)), heavy ? 7 : 4, CYAN, Particle.ELECTRIC_SPARK,
                Sound.BLOCK_BEACON_POWER_SELECT, 1.2f, 2f, heavy ? 1.6 : 1.0, heavy ? Material.CYAN_STAINED_GLASS : null, false, () -> pulse(p, c, heavy));
    }

    @Override public void unheld(Player p, PState s) { HeliarchBeam.stop(s); }

    /** Pulse Shot (fallback when mythics.heliarch_beam is false): a hitscan plasma bolt drawn as a glowing beam; the Overload Shot is thicker and blows targets back. */
    private static void pulse(Player p, Cine.Cast c, boolean heavy) {
        Moves.Shot shot = Moves.hitscan(p, 48, heavy ? 0.5 : 0.3);
        Location from = MFx.hand(p).add(0, 0.35, 0);
        LivingEntity t = shot.entity();
        Location end = t != null ? MFx.center(t) : shot.end();
        HeliarchFx.tracer(c, from, end, heavy);
        HeliarchFx.muzzle(p, heavy);
        // The mesh carries the continuous line; only twelve gold motes accent the longer Overload tracer.
        if (heavy) for (int i = 1; i <= 12; i++) {
            Location dot = from.clone().add(end.toVector().subtract(from.toVector()).multiply(i / 12.0));
            MFx.dust(dot, HeliarchFx.GOLD, 0.65f, 1, 0);
        }
        MFx.sound(from, Sound.ENTITY_FIREWORK_ROCKET_BLAST, heavy ? 1f : 0.7f, heavy ? 0.9f : 1.8f);
        MFx.sound(from, Sound.BLOCK_BEACON_DEACTIVATE, 0.4f, 2f);
        MFx.sound(from, Sound.ENTITY_GUARDIAN_ATTACK, 0.3f, 2f);
        p.setVelocity(p.getVelocity().add(p.getEyeLocation().getDirection().multiply(heavy ? -0.3 : -0.08)));
        if (t != null) {
            c.hit(t, pw() * (heavy ? 44 : 24));
            Cine.knock(t, p.getLocation(), heavy ? 1.6 : 0.3, heavy ? 0.4 : 0.1);
            // Preserve the old hit-frame camera/velocity punctuation.
            Cine.shake(end, (heavy ? 2.8 : 1.2) * 2.5 + 6, 1);
        }
        HeliarchFx.contact(c, end, heavy ? 2.8 : 1.2, false, heavy);
    }

    // ------------------------------------------------------------------ Orbital Ping

    @Override
    public void skill3(Player p, PState s, ItemDef def) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        Double c = charge(hand);
        if (c == null || c < 0.1) {
            p.sendActionBar(Component.text("Orbital Ping needs 10% charge", NamedTextColor.RED));
            MythicModule.pauseHud(p, 30);
            MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.6f);
            return;
        }
        if (!Moves.ready(p, "orbital_ping", "Orbital Ping")) return;
        Moves.cooldown(p, "orbital_ping", 60);
        double left = Math.max(0, c - 0.1);
        hand.editPersistentDataContainer(pdc -> pdc.set(CHARGE, PersistentDataType.DOUBLE, left));
        p.getInventory().setItemInMainHand(hand);
        Location at = Cine.groundUnder(Targets.aim(p, 120));
        Cine.Cast cast = new Cine.Cast(p, false);
        MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.8f, 1.2f);
        HeliarchFx.telegraph(cast, () -> at, 4, 12, 0);
        Cine.windup(cast, at.clone().add(0, 1, 0), 12, RED, Particle.ELECTRIC_SPARK, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 2f, 4,
                Material.RED_STAINED_GLASS, false, () -> orbitalStrike(p, cast, at, 4, pw() * 60));
    }

    /** One beam from the platform onto {@code at}: a column of light, a sky line, an impact and scorched air. */
    private static void orbitalStrike(Player p, Cine.Cast c, Location at, double radius, double damage) {
        orbitalStrike(p, c, at, radius, damage, null);
    }

    private static void orbitalStrike(Player p, Cine.Cast c, Location at, double radius, double damage, CastBudget volley) {
        if (!p.isOnline() || p.isDead() || c.cancelled || at.getWorld() != p.getWorld() || !at.isChunkLoaded()) return;
        HeliarchFx.orbital(c, at, radius);
        Location hit = at.clone().add(0, 0.6, 0);
        for (LivingEntity victim : Targets.near(p, hit, radius)) {
            c.hit(victim, volley == null ? damage : volley.take(victim.getUniqueId(), damage, damage));
            Cine.knock(victim, hit, 1.2, 0.8);
        }
        hit.getWorld().spawnParticle(Particle.EXPLOSION, hit, 2, 0.5, 0.2, 0.5, 0);
        HeliarchFx.contact(c, hit, radius, true, true);
        Cine.shake(hit, radius * 2.5 + 6, 1);
    }

    // ------------------------------------------------------------------ Target Designator

    private record Mark(LivingEntity target, BlockDisplay box, TextDisplay icon, long until) {}

    @Override
    public void sneakUse(Player p, PState s) {
        if (!Moves.ready(p, "designator", "Target Designator")) return;
        LivingEntity t = Targets.looking(p, 100);
        Location eye = p.getEyeLocation();
        if (t == null) {
            MFx.line(eye, Targets.aim(p, 30), 0.8, l -> MFx.dust(l, 0x803030, 0.5f, 1, 0));
            MFx.sound(eye, Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.5f);
            return;
        }
        Moves.cooldown(p, "designator", 80);
        Cine.Cast c = new Cine.Cast(p, false);
        HeliarchFx.lock(p, t);
        Cine.windup(c, () -> p.getEyeLocation().add(p.getEyeLocation().getDirection()), 5, RED, Particle.ELECTRIC_SPARK,
                Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 2f, 1.2, null, false, () -> {
                    if (t.isValid() && !t.isDead() && t.getWorld() == p.getWorld()) designate(p, c, t);
                });
    }

    /** Paints {@code t}: a red lance, a hit of 20, and a box only the holder's team can see for 10 seconds. */
    private static void designate(Player p, Cine.Cast c, LivingEntity t) {
        Location eye = p.getEyeLocation();
        Cine.beam(c, eye.clone().add(eye.getDirection()), MFx.center(t), 0.06f, Material.RED_CONCRETE, RED, 6);
        MFx.line(eye.clone().add(eye.getDirection()), MFx.center(t), 1.0, l -> MFx.dust(l, RED, 0.7f, 1, 0));
        c.hit(t, pw() * 20);
        Cine.knock(t, p.getLocation(), 0.3, 0.1);
        Cine.impact(c, MFx.center(t), 1.2, RED, Particle.ELECTRIC_SPARK, null, 0,
                Sound.BLOCK_NOTE_BLOCK_PLING, 2f, Sound.ENTITY_SHULKER_BULLET_HIT, 1.4f, Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1.8f);
        t.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS, 60, 1, false, true, true));
        Cine.linger(MFx.center(t), 0.6, 12, RED, Particle.ELECTRIC_SPARK, Sound.BLOCK_NOTE_BLOCK_BASS, 1.6f);
        trackMark(p, c, t);
    }

    /** The persistent team annotation is separate from the lock-on's damage and brief impact. */
    private static void trackMark(Player p, Cine.Cast c, LivingEntity t) {
        Deque<Mark> marks = MARKS.computeIfAbsent(p.getUniqueId(), u -> new ArrayDeque<>());
        marks.removeIf(m -> m.target.equals(t) && unmark(m));
        while (marks.size() >= 3) unmark(marks.removeFirst());
        if (!c.room(2)) return;
        float w = (float) t.getWidth() + 0.2f, h = (float) t.getHeight() + 0.2f;
        BlockDisplay box = MFx.own(p, MFx.spawn(MFx.flat0(t.getLocation()), BlockDisplay.class, d -> {
            d.setBlock(Material.RED_STAINED_GLASS.createBlockData());
            d.setTransformation(new org.bukkit.util.Transformation(new Vector3f(-w / 2, -0.1f, -w / 2), new Quaternionf(), new Vector3f(0.045f, h, 0.045f), new Quaternionf()));
            d.setGlowing(true);
            d.setGlowColorOverride(Color.fromRGB(RED));
            d.setTeleportDuration(1);
            d.setVisibleByDefault(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setBillboard(Display.Billboard.FIXED);
            d.setDisplayWidth(w * 2);
            d.setDisplayHeight(h * 2);
        }));
        TextDisplay icon = MFx.own(p, MFx.spawn(t.getLocation().add(0, t.getHeight() + 0.45, 0), TextDisplay.class, d -> {
            d.text(Component.text("\u2316 MARKED", TextColor.color(RED)));
            d.setBillboard(Display.Billboard.CENTER);
            d.setVisibleByDefault(false);
            d.setSeeThrough(false);
            d.setShadowed(true);
            d.setDefaultBackground(false);
            d.setBackgroundColor(Color.fromARGB(100, 8, 16, 22));
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTeleportDuration(1);
            d.setViewRange(2f);
        }));
        List<Player> team = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) if (Targets.teammates(p, o)) team.add(o);
        String name = t instanceof Player tp ? tp.getName() : t.customName() != null ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(t.customName()) : pretty(t.getType().name());
        for (Player o : team) {
            o.showEntity(Eventyr.get(), box);
            o.showEntity(Eventyr.get(), icon);
            o.playSound(o.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.8f);
            if (!o.equals(p)) o.sendMessage(Component.text("⌖ " + p.getName() + " designated " + name + ".", TextColor.color(RED)));
        }
        ActionBar.message(p, Component.text("\u2316 LOCKED \u00b7 " + name + " \u00b7 10s", TextColor.color(RED)));
        Mark m = new Mark(t, box, icon, Bukkit.getCurrentTick() + 200);
        marks.addLast(m);
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!box.isValid() || !icon.isValid() || !t.isValid() || t.isDead()
                        || Bukkit.getCurrentTick() >= m.until || t.getWorld() != box.getWorld()
                        || !t.getLocation().isChunkLoaded()) return false;
                box.teleport(MFx.flat0(t.getLocation()));
                icon.teleport(t.getLocation().add(0, t.getHeight() + 0.45, 0));
                if (age % 10 == 0) for (Player viewer : Bukkit.getOnlinePlayers()) {
                    boolean ally = viewer.getWorld() == t.getWorld() && Targets.teammates(p, viewer);
                    if (ally) { viewer.showEntity(Eventyr.get(), box); viewer.showEntity(Eventyr.get(), icon); }
                    else { viewer.hideEntity(Eventyr.get(), box); viewer.hideEntity(Eventyr.get(), icon); }
                }
                return true;
            }
            @Override public void end() {
                Deque<Mark> q = MARKS.get(p.getUniqueId());
                if (q != null) { q.remove(m); if (q.isEmpty()) MARKS.remove(p.getUniqueId()); }
                unmark(m);
            }
        });
    }

    private static boolean unmark(Mark m) {
        MFx.remove(m.box);
        MFx.remove(m.icon);
        return true;
    }

    /** No display entities, repeating sound or timer: two small status pixels and an occasional lens glint. */
    @Override public void held(Player p, PState s, long now) {
        HeliarchBeam.hud(p, s, now);
        if (p.isHandRaised() || s.ulting(now) || now - s.lastAttack < 12 || now % 10 != 0) return;
        Location lens = MFx.hand(p).add(0, 0.35, 0).add(p.getEyeLocation().getDirection().multiply(0.6));
        Double charge = charge(p.getInventory().getItemInMainHand());
        int limit = Eventyr.get().getConfig().getInt("mythics.heliarch_shots_per_player", 3);
        int used = dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)?0:p.getPersistentDataContainer().getOrDefault(SHOTS, PersistentDataType.INTEGER, 0);
        int rgb = used >= limit ? RED : charge != null && charge >= 1 ? HeliarchFx.GOLD : CYAN;
        MFx.dust(lens.clone().add(0, -0.06, 0), 0x0C1820, 0.7f, 1, 0);
        MFx.dust(lens, rgb, 0.4f, 1, 0);
        if (now % 40 == 0) MFx.fx(Particle.END_ROD, lens, 1, 0, 0);
    }

    // ------------------------------------------------------------------ status report (Sneak + F)

    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        dk.ondskabensherre.eventyr.ability.AbilityModule am = dk.ondskabensherre.eventyr.ability.AbilityModule.get();
        long left = am == null ? 0 : am.cooldownLeft(p, "mythic:orbital_volley");
        if (left <= 0 && !s.ulting(Bukkit.getCurrentTick()) && volley(p, s)) return true;
        p.sendActionBar(Component.text(left > 0 ? "Orbital Volley cooling down - " + (left+19)/20 + "s"
                : s.ulting(Bukkit.getCurrentTick()) ? "Ultimate already active" : "No target in range", NamedTextColor.YELLOW));
        MythicModule.pauseHud(p, 45);
        report(p, left);
        return false;
    }

    /**
     * Orbital Volley: the platform locks up to six enemies around the aimed point (red rings on each), then beams fall
     * on them one after another, 440 times power each. 60 s cooldown; without targets in reach it falls back to the report.
     */
    private static boolean volley(Player p, PState s) {
        Location aim = Targets.aim(p, 60);
        List<LivingEntity> locked = new ArrayList<>(Targets.near(p, aim, 16));
        if (locked.isEmpty()) return false;
        if (locked.size() > 6) locked = new ArrayList<>(locked.subList(0, 6));
        List<LivingEntity> targets = locked;
        Moves.cooldown(p, "orbital_volley", 1200);
        s.ultUntil = Bukkit.getCurrentTick() + 12 + targets.size() * 6 + 10;
        Cine.Cast c = new Cine.Cast(p, true);
        CastBudget volley = new CastBudget();
        MythicSky.open(c, p.getLocation(), 96, 12 + targets.size() * 6 + 26, 18000);
        ActionBar.message(p, Component.text("\u2316 VOLLEY \u00b7 " + targets.size() + " LOCKS", TextColor.color(CYAN)), 12);
        for (int i = 0; i < targets.size(); i++) {
            LivingEntity target = targets.get(i);
            HeliarchFx.telegraph(c, () -> volleyTarget(p, target, aim), 3, 12 + i * 6, i);
        }
        MFx.sound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 1.6f);
        MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.6f);
        Cine.windup(c, () -> p.getLocation().add(0, 2.2, 0), 12, CYAN, Particle.ELECTRIC_SPARK, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 2f, 3,
                Material.CYAN_STAINED_GLASS, false, () -> {
                    for (int i = 0; i < targets.size(); i++) {
                        LivingEntity t = targets.get(i);
                        int number = i + 1;
                        MFx.later(p, i * 6, () -> {
                            if (c.cancelled) return;
                            Location at = volleyTarget(p, t, aim);
                            if (at == null) return;
                            ActionBar.message(p, Component.text("\u2316 VOLLEY " + number + "/" + targets.size(), TextColor.color(CYAN)), 8);
                            orbitalStrike(p, c, at, 3.5, pw() * 440, volley);
                            Cine.shake(at, 20, 2);
                        });
                    }
                    MFx.later(p, targets.size() * 6 + 2, () -> {
                        if (p.isOnline()) MFx.sound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.2f, 1.4f);
                    });
                });
        return true;
    }

    /** Sneak + F while the volley cools down (or without targets): the platform's status report. */
    private static void report(Player p, long volleyLeft) {
        Double c = charge(p.getInventory().getItemInMainHand());
        int limit = Eventyr.get().getConfig().getInt("mythics.heliarch_shots_per_player", 3);
        int used = dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)?0:p.getPersistentDataContainer().getOrDefault(SHOTS, PersistentDataType.INTEGER, 0);
        boolean sky = skyVisible(p);
        TextColor cy = TextColor.color(CYAN);
        p.sendMessage(Component.text("── HELIARCH PLATFORM · STATUS REPORT ──", cy));
        if (c == null) {
            p.sendMessage(Component.text("Charge: no telemetry yet. Hold the uplink under open sky.", NamedTextColor.GRAY));
        } else if (c >= 1) {
            p.sendMessage(Component.text("Charge: 100% · READY TO FIRE", TextColor.color(0x7CFF7C)));
        } else {
            long secs = Math.round((1 - c) * 600);
            String eta = sky ? String.format(Locale.ROOT, "ETA %dm %02ds", secs / 60, secs % 60) : "charging paused";
            p.sendMessage(Component.text(String.format(Locale.ROOT, "Charge: %d%% · %s", Math.round(c * 100), eta), NamedTextColor.WHITE));
        }
        p.sendMessage(Component.text(volleyLeft > 0 ? String.format(Locale.ROOT, "Orbital Volley: recharging, %ds", (volleyLeft + 19) / 20)
                : "Orbital Volley: ready (aim near enemies)", NamedTextColor.WHITE));
        p.sendMessage(Component.text("Strike shots: " + Math.max(0, limit - used) + "/" + limit, NamedTextColor.WHITE));
        if (used >= limit) p.sendMessage(Component.text("Refill: /recharge \u00b7 " + Eventyr.get().getConfig().getInt("mythics.heliarch_recharge_diamonds", 60)
                + " diamonds for " + limit + " shots. Sky charge fills separately.", TextColor.color(HeliarchFx.GOLD)));
        p.sendMessage(Component.text(sky ? "Sky link: clear." : "Sky link: OBSTRUCTED. The platform cannot see you.", sky ? NamedTextColor.GRAY : NamedTextColor.RED));
        p.sendMessage(Component.text(REPORTS[(int) (Math.random() * REPORTS.length)] + (MythicModule.awakened(MythicModule.HELIARCH)
                ? " Platform two: online." : " Platform two: offline."), TextColor.color(0x8FB8C8)));
        MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.8f);
        MFx.later(p, 3, () -> { if (p.isOnline()) MFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.4f); });
    }

    /** A cross-world target cannot drag the beam into another dimension or load its chunk. */
    private static Location volleyTarget(Player p, LivingEntity target, Location fallback) {
        Location at = target.isValid() && !target.isDead() && target.getWorld() == fallback.getWorld()
                ? target.getLocation() : fallback;
        if (at.getWorld() != p.getWorld() || !at.isChunkLoaded()) return null;
        return Cine.groundUnder(at);
    }

    private static boolean skyVisible(Player p) {
        Location eye = p.getEyeLocation();
        return p.getWorld().getHighestBlockYAt(eye) <= eye.getBlockY();
    }

    /** "ZOMBIE_VILLAGER" → "Zombie villager". */
    private static String pretty(String raw) {
        String s = raw.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
