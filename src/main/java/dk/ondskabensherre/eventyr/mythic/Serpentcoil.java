package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Serpentcoil: a void whip that strikes from 7 blocks (Long Reach) and stacks venom with every hit. Every crack is
 * drawn back first: Lash and Backlash, Coil Snap bursting all venom at once, a Void Lance through the line, the
 * Constrict echo, Shed Skin's exploding husk, and World Serpent, a giant spectral serpent that rises from the ground,
 * coils around the target area and strikes down into it.
 */
final class Serpentcoil implements Moveset {

    private static final int VOID = 0x9B5CFF;
    private static final int VENOM = 0x3B8A2E;
    private static final Color GLOW = Color.fromRGB(VOID);

    @Override public boolean melee() { return false; }
    @Override public int color() { return VOID; }
    @Override public String glyph() { return "∫"; }

    /** This mythic's power knob ({@link Power}); multiplies every flat damage number below. */
    static double pw() {
        return Power.of("serpentcoil_whip");
    }

    private static double reach() {
        return MythicModule.awakened("serpentcoil_whip") ? 9 : 7;
    }

    // ------------------------------------------------------------------ combo

    @Override
    public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        double dmg = Moves.weapon(def, 22);
        Cine.windup(c, () -> MFx.hand(p).add(0, 0.2, 0), step == 3 ? 6 : 4, VOID, Particle.REVERSE_PORTAL,
                Sound.BLOCK_CHAIN_STEP, 0.8f, 1.8f, 1.1, null, false, () -> crack(p, c, step, direct, dmg));
    }

    private static void crack(Player p, Cine.Cast c, int step, LivingEntity direct, double dmg) {
        double reach = reach();
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        Location tip = MFx.reach(eye, dir, reach);
        double len = Math.max(1, eye.distance(tip));
        List<LivingEntity> line = Targets.line(p, len, 0.8);
        LivingEntity first = direct != null && direct.isValid() && Targets.canHit(p, direct) ? direct : line.isEmpty() ? null : line.getFirst();
        Location end = first != null ? MFx.center(first) : tip;
        whip(p, c, end, step == 2);
        boolean connect = first != null;
        MFx.sound(end, Sound.ENTITY_BREEZE_WIND_BURST, connect ? 1.1f : 0.6f, connect ? 1.8f : 1.3f);
        MFx.sound(eye, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 1.6f);
        if (!connect) {
            MFx.fx(Particle.SMALL_GUST, end, 1, 0, 0);
            MFx.dust(end, 0x5A4A70, 0.7f, 3, 0.15);
            return;
        }
        ItemStack item = p.getInventory().getItemInMainHand();
        List<LivingEntity> victims = line.isEmpty() ? List.of(first) : line.subList(0, Math.min(3, line.size()));
        switch (step) {
            case 1 -> {
                for (LivingEntity v : victims) strike(p, c, item, v, dmg * 0.9);
                Mythic77Fx.impact("serpent", c, end, 1.4, VOID, Particle.REVERSE_PORTAL, Material.CRYING_OBSIDIAN, 3,
                        Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.3f, Sound.BLOCK_CHAIN_HIT, 0.8f, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.6f);
                Cine.linger(end, 0.7, 10, VOID, Particle.PORTAL, Sound.BLOCK_CHAIN_STEP, 0.6f);
            }
            case 2 -> {
                for (LivingEntity v : victims) strike(p, c, item, v, dmg * 0.9);
                Vector pull = p.getLocation().toVector().subtract(first.getLocation().toVector());
                if (pull.lengthSquared() > 1) {
                    double d = Math.min(4, pull.length() - 1.2);
                    Moves.push(first, pull.normalize().multiply(0.34 * d).setY(0.3));
                }
                Mythic77Fx.impact("serpent", c, end, 1.6, VENOM, Particle.SQUID_INK, Material.SLIME_BLOCK, 3,
                        Sound.ITEM_CROSSBOW_LOADING_END, 0.7f, Sound.BLOCK_CHAIN_BREAK, 1.2f, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.2f);
                Cine.linger(end, 0.8, 12, VENOM, Particle.SQUID_INK, Sound.BLOCK_SLIME_BLOCK_STEP, 0.7f);
            }
            default -> coilSnap(p, c, item, first, dmg);
        }
    }

    private static void strike(Player p, Cine.Cast c, ItemStack item, LivingEntity v, double dmg) {
        c.hit(v, dmg);
        Cine.knock(v, p.getLocation(), 0.35, 0.12);
        AbilityModule am = AbilityModule.get();
        if (am != null) am.fireItem(p, item, "on_hit", v, null, null);
        Location l = MFx.center(v);
        MFx.dust(l, VOID, 1.4f, 5, 0.25);
        MFx.fx(Particle.SWEEP_ATTACK, l, 1, 0, 0);
    }

    /** Coil Snap: wraps the target, holds it for 12 ticks while the coil tightens, then bursts every venom stack. */
    private static void coilSnap(Player p, Cine.Cast c, ItemStack item, LivingEntity t, double dmg) {
        strike(p, c, item, t, dmg * 0.6);
        Status.hold(t, 12, false);
        MFx.sound(t.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1f, 0.6f);
        MFx.start(age -> {
            if (!t.isValid() || t.isDead() || !p.isOnline()) return false;
            if (age < 12) {
                Location b = t.getLocation();
                double h = t.getHeight();
                for (int i = 0; i < 4; i++) {
                    double y = ((age * 0.12 + i / 4.0) % 1) * h;
                    double a = age * 0.8 + i * 1.6;
                    double r = (t.getWidth() * 0.8 + 0.2) * (1.4 - age / 24.0);
                    MFx.dust(b.clone().add(Math.cos(a) * r, y, Math.sin(a) * r), i % 2 == 0 ? VOID : VENOM, 1.3f, 1, 0);
                }
                if (age % 3 == 0) MFx.sound(b, Sound.BLOCK_CHAIN_STEP, 0.8f, 0.8f + age / 12f);
                return true;
            }
            int n = Status.consumeVenom(t);
            Location l = MFx.center(t);
            c.hit(t, dmg * 0.8 + pw() * 8 * n);
            Cine.knock(t, p.getLocation(), 0.9, 0.5);
            Mythic77Fx.impact("serpent", c, l, 2 + n * 0.4, VENOM, Particle.SQUID_INK, Material.SLIME_BLOCK, 4 + n,
                    Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.1f, Sound.ENTITY_PUFFER_FISH_BLOW_UP, 0.6f, Sound.BLOCK_CHAIN_BREAK, 0.7f);
            MFx.dust(l, VENOM, 2.0f, 6 + n * 5, 0.5);
            Cine.linger(l, 1.5, 24, VENOM, Particle.SQUID_INK, Sound.BLOCK_SLIME_BLOCK_BREAK, 0.6f);
            return false;
        });
    }

    /** The whip itself: a chain of six budgeted thin displays that snaps out to {@code end} and back over 6 ticks. */
    private static void whip(Player p, Cine.Cast c, Location end, boolean backhand) {
        Display[] segs = new Display[c.room(6) ? 6 : 0];
        Location hand = MFx.hand(p);
        for (int i = 0; i < segs.length; i++) segs[i] = Mythic77Fx.block("serpent", hand, i == segs.length - 1 ? Material.CRYING_OBSIDIAN : Material.BLACK_CONCRETE, 0.08f, 0.08f, 0.1f, GLOW);
        Vector side = MFx.right(p.getLocation()).multiply(backhand ? -1 : 1);
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age > 6 || !p.isOnline()) return false;
                double ext = age < 3 ? (age + 1) / 3.0 : (6 - age) / 3.0;
                Location from = MFx.hand(p);
                Vector span = end.toVector().subtract(from.toVector());
                Location prev = from;
                for (int i = 0; i < segs.length; i++) {
                    double f = (i + 1) / (double) segs.length * Math.max(0.05, ext);
                    double sag = Math.sin(Math.PI * (i + 1) / segs.length) * (1.1 - ext) * 0.7;
                    Location pt = from.clone().add(span.clone().multiply(f)).add(side.clone().multiply(sag)).add(0, -sag * 0.4, 0);
                    MFx.stretch(segs[i], prev, pt, i == segs.length - 1 ? 0.1f : 0.055f, 1);
                    MFx.dust(pt, i == segs.length - 1 ? VENOM : VOID, 0.45f, 1, 0);
                    prev = pt;
                }
                if (age == 2) {
                    MFx.fx(Particle.CRIT, end, 6, 0.1, 0.15);
                    MFx.sound(end, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.25f, 2f);
                }
                return true;
            }

            @Override
            public void end() {
                for (Display d : segs) MFx.remove(d);
            }
        });
    }

    // ------------------------------------------------------------------ passive: venom

    @Override
    public void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {
        if (e.getDamageSource().getDamageType() == DamageType.WITHER) return; // venom ticks do not stack venom
        Status.venom(p, victim, 1);
    }

    @Override
    public void held(Player p, PState s, long now) {
        MythicVisuals.idle(p, now, MythicVisuals.Theme.SERPENT, s.meter >= MythicModule.rules().ultimate_meter.max);
    }

    @Override
    public String hud(Player p, PState s, long now) {
        LivingEntity t = Targets.looking(p, reach());
        int n = t == null ? 0 : Status.venom(t);
        return n == 0 ? null : "Venom " + "●".repeat(n) + "○".repeat(5 - n);
    }

    // ------------------------------------------------------------------ Void Lance

    @Override
    public AbilityRef override(Player p, PState s, AbilityRef ref) {
        if (!"piercing_beam".equals(ref.id)) return null;
        ItemDef def = dk.ondskabensherre.eventyr.Eventyr.get().content().items.get("serpentcoil_whip");
        if (def == null) return null;
        return Cine.takeOver(p, def, ref, "Void Lance", () -> voidLance(p, ref.num("damage", 16), ref.num("range", 32)));
    }

    /** Void Lance: venom gathers on the whip for 8 ticks, then a fanged beam pierces everything in the line. */
    private static void voidLance(Player p, double damage, double range) {
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.windup(c, () -> MFx.hand(p).add(p.getEyeLocation().getDirection().multiply(0.7)).add(0, 0.3, 0), 8, VOID, Particle.REVERSE_PORTAL,
                Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 2f, 1.8, Material.PURPLE_STAINED_GLASS, false, () -> {
                    Location eye = p.getEyeLocation();
                    Vector dir = eye.getDirection().normalize();
                    Location end = MFx.reach(eye, dir, range);
                    double len = Math.max(1, eye.distance(end));
                    Location from = MFx.hand(p).add(0, 0.3, 0);
                    Mythic77Fx.beam("serpent", c, from, end, 0.22f, Material.BLACK_CONCRETE, VOID, 6);
                    Mythic77Fx.beam("serpent", c, from, end, 0.075f, Material.LIME_CONCRETE, VENOM, 8);
                    MFx.line(from, end, 0.5, l -> MFx.dust(l, VOID, 0.6f, 1, 0));
                    for (LivingEntity v : Targets.line(p, len, 1.2)) {
                        c.hit(v, damage * 2);
                        Status.venom(p, v, 2, c);
                        Cine.knock(v, p.getLocation(), 1.0, 0.35);
                        MFx.dust(MFx.center(v), VENOM, 1.8f, 8, 0.3);
                        MFx.fx(Particle.CRIT, MFx.center(v), 8, 0.3, 0.3);
                    }
                    Mythic77Fx.impact("serpent", c, end, 3, VOID, Particle.REVERSE_PORTAL, Material.CRYING_OBSIDIAN, 6,
                            Sound.ENTITY_EVOKER_FANGS_ATTACK, 0.8f, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.6f, Sound.BLOCK_END_PORTAL_FRAME_FILL, 0.6f);
                    MFx.sound(eye, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.6f, 1.8f);
                    MFx.sound(eye, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.7f);
                    MFx.sound(eye, Sound.BLOCK_CHAIN_BREAK, 1f, 0.5f);
                    p.setVelocity(p.getVelocity().add(dir.clone().multiply(-0.3)));
                    Cine.linger(end, 2, 24, VENOM, Particle.SQUID_INK, Sound.BLOCK_SLIME_BLOCK_BREAK, 0.5f);
                });
    }

    // ------------------------------------------------------------------ Constrict echo

    @Override
    public void used(Player p, PState s, AbilityContext ctx) {
        if (!"sig:constrict".equals(ctx.ability().id)) return;
        LivingEntity t = ctx.target() != null ? ctx.target() : Targets.looking(p, 16);
        if (t == null || !Targets.canHit(p, t)) return;
        Cine.Cast c = Cine.skillCast(ctx);
        Location base = t.getLocation();
        List<Display> coil = new ArrayList<>();
        for (int i = 0; i < 8 && c.room(1); i++) coil.add(Mythic77Fx.block("serpent", MFx.flat0(base), i == 7 ? Material.CRYING_OBSIDIAN : Material.BLACK_CONCRETE, 0.01f, 0.01f, 0.01f, GLOW));
        Cine.windup(c, () -> MFx.center(t), 10, VENOM, Particle.SQUID_INK, Sound.BLOCK_CHAIN_STEP, 0.6f, 1.6f, 2.5, Material.LIME_STAINED_GLASS, false, () -> {
            Location l = MFx.center(t);
            c.hit(t, pw() * (26 + 6 * Status.venom(t)));
            Status.venom(p, t, 3, c);
            Cine.knock(t, p.getLocation(), 0.4, 0.9);
            Mythic77Fx.impact("serpent", c, l, 2.5, VENOM, Particle.SQUID_INK, Material.SLIME_BLOCK, 4,
                    Sound.BLOCK_CHAIN_BREAK, 0.6f, Sound.ENTITY_PUFFER_FISH_BLOW_UP, 0.8f, Sound.ENTITY_EVOKER_FANGS_ATTACK, 0.9f);
            Cine.linger(l, 1.4, 22, VENOM, Particle.SQUID_INK, Sound.BLOCK_SLIME_BLOCK_BREAK, 0.7f);
        });
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age >= 10 || !t.isValid()) return false;
                Location b = t.getLocation();
                double r = (t.getWidth() * 0.7 + 0.3) * (1.6 - age * 0.08);
                Location prev = null;
                for (int i = 0; i <= coil.size(); i++) {
                    double a = age * 0.6 + i * 0.9;
                    Location pt = b.clone().add(Math.cos(a) * r, i * t.getHeight() / Math.max(1, coil.size()), Math.sin(a) * r);
                    if (prev != null) MFx.stretch(coil.get(i - 1), prev, pt, i == coil.size() ? 0.24f : 0.16f, 1);
                    prev = pt;
                }
                return true;
            }

            @Override
            public void end() {
                for (Display d : coil) Cine.fadeOut(d, 3);
            }
        });
    }

    // ------------------------------------------------------------------ Shed Skin

    @Override
    public void skill3(Player p, PState s, ItemDef def) {
        if (!Moves.ready(p, "shed_skin", "Shed Skin")) return;
        Moves.cooldown(p, "shed_skin", 140);
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.windup(c, () -> p.getLocation().add(0, 1, 0), 4, VENOM, Particle.SQUID_INK, Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 1.6f,
                1.6, Material.LIME_STAINED_GLASS, false, () -> shed(p, c));
    }

    private static void shed(Player p, Cine.Cast c) {
        Location old = p.getLocation();
        Vector back = MFx.flat(old.getDirection()).multiply(-1.05).setY(0.45);
        p.setVelocity(back);
        p.setFallDistance(0);
        MFx.sound(old, Sound.ENTITY_BREEZE_WIND_BURST, 0.9f, 0.8f);
        MFx.sound(old, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1f, 0.5f);
        MFx.sound(old, Sound.BLOCK_SLIME_BLOCK_PLACE, 0.8f, 0.6f);
        MFx.flash(old.clone().add(0, 1, 0), VENOM);
        MFx.dust(old.clone().add(0, 1, 0), VENOM, 1.4f, 14, 0.4);
        Mannequin husk = MFx.spawn(old, Mannequin.class, m -> {
            m.setProfile(ResolvableProfile.resolvableProfile(p.getPlayerProfile()));
            m.setDescription(Component.text("Shed Skin"));
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setGlowing(true);
        });
        MFx.start(new MFx.Effect() {
            @Override
            public boolean tick(int age) {
                if (age >= 40 || !husk.isValid()) return false;
                if (age % 10 == 0) {
                    for (LivingEntity e : Targets.near(p, husk.getLocation(), 8)) {
                        if (e instanceof Mob mob) mob.setTarget(husk);
                    }
                }
                if (age % 4 == 0) MFx.dust(husk.getLocation().add(0, 1 + Math.random(), 0), VENOM, 0.9f, 2, 0.35);
                if (age >= 30 && age % 2 == 0) MFx.sound(husk.getLocation(), Sound.ENTITY_PUFFER_FISH_BLOW_OUT, 0.7f, 0.8f + (age - 30) * 0.1f);
                return true;
            }

            @Override
            public void end() {
                Location l = husk.getLocation().add(0, 1, 0);
                MFx.remove(husk);
                if (!p.isOnline()) return;
                for (LivingEntity e : Targets.near(p, l, 5)) {
                    if (e instanceof Mob mob && husk.equals(mob.getTarget())) mob.setTarget(null);
                    Status.venom(p, e, 3, c);
                    c.hit(e, pw() * 20);
                    Cine.knock(e, l, 1.2, 0.5);
                }
                Mythic77Fx.impact("serpent", c, l, 4, VENOM, Particle.SQUID_INK, Material.SLIME_BLOCK, 8,
                        Sound.ENTITY_PUFFER_FISH_BLOW_UP, 0.6f, Sound.BLOCK_SLIME_BLOCK_BREAK, 0.8f, Sound.ENTITY_GENERIC_EXPLODE, 1.5f);
                MFx.dust(l, VENOM, 2.2f, 30, 0.9);
                Cine.linger(l, 2.5, 30, VENOM, Particle.SQUID_INK, Sound.BLOCK_SLIME_BLOCK_STEP, 0.5f);
            }
        });
    }

    // ------------------------------------------------------------------ World Serpent (ultimate)

    @Override
    public boolean ultimate(Player p, PState s, ItemDef def) {
        Location ground = Cine.groundUnder(Targets.aim(p, 24));
        s.ultUntil = Bukkit.getCurrentTick() + 10 + Serpent.LIFE;
        Cine.Cast c = new Cine.Cast(p, true);
        Cine.ultFlash(p, VOID, "∫");
        Cine.telegraph(ground, Serpent.R, 10 + Serpent.STRIKE, VENOM, Particle.SQUID_INK);
        Cine.windup(c, () -> p.getLocation().add(0, 1.2, 0), 10, VOID, Particle.REVERSE_PORTAL, Sound.ENTITY_EVOKER_PREPARE_SUMMON, 0.6f, 1.4f,
                3, Material.PURPLE_STAINED_GLASS, false, () -> MFx.start(new Serpent(p, c, ground)));
        MFx.sound(p.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.5f);
        MFx.sound(ground, Sound.ENTITY_RAVAGER_ROAR, 1.2f, 0.5f);
        return true;
    }

    /**
     * A spectral serpent of 16 display segments: it bursts out of the ground beside the target area, rises, coils around
     * the area tightening on everything inside, rears up and strikes into the centre.
     */
    private static final class Serpent implements MFx.Effect {
        static final int N = 16, RISE = 20, COIL = 26, STRIKE = 46, LIFE = 58;
        static final double R = 7;
        private final Player p;
        private final Cine.Cast c;
        private final Location t, emerge;
        private final Vector side;
        private final List<Display> segs = new ArrayList<>();

        Serpent(Player p, Cine.Cast c, Location ground) {
            this.p = p;
            this.c = c;
            this.t = ground.clone();
            Vector toCaster = MFx.flat(p.getLocation().toVector().subtract(ground.toVector()));
            this.emerge = ground.clone().add(toCaster.clone().multiply(R - 1));
            this.side = new Vector(-toCaster.getZ(), 0, toCaster.getX());
            for (int i = 0; i < N && c.room(1); i++) {
                Material m = i == 0 ? Material.CRYING_OBSIDIAN : Material.BLACK_CONCRETE;
                Display d = Mythic77Fx.block("serpent", MFx.flat0(emerge), m, 0.01f, 0.01f, 0.01f, i % 3 == 0 ? Color.fromRGB(VENOM) : GLOW);
                d.setViewRange(4f);
                segs.add(d);
            }
            Cine.shake(emerge, 24, 2);
            MFx.flash(emerge, VENOM);
            MFx.fx(Particle.EXPLOSION, emerge, 2, 0.8, 0);
            MFx.sound(emerge, Sound.ENTITY_WARDEN_EMERGE, 2f, 0.8f);
            MFx.sound(emerge, Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.5f, 0.5f);
            MFx.sound(emerge, Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.5f);
        }

        /** Point {@code i} (0 = head) of the body at {@code age}. */
        private Location point(int i, int age) {
            Location rise = rise(i, age), coil = coil(i, age);
            Location pt;
            if (age < RISE - 4) pt = rise;
            else if (age < RISE + 6) pt = lerp(rise, coil, (age - RISE + 4) / 10.0);
            else pt = coil;
            if (age >= STRIKE - 10 && i < 7) {
                Location tc = t.clone();
                double w = 1 - i / 7.0;
                Location goal;
                if (age < STRIKE - 3) {
                    double f = (age - STRIKE + 10) / 7.0;
                    goal = lerp(coil(0, age), tc.clone().add(0, 10, 0), f).add(0, -i * 1.1, 0);
                } else {
                    double f = Math.min(1, (age - STRIKE + 3) / 3.0);
                    goal = lerp(tc.clone().add(0, 10, 0), tc.clone().add(0, 0.6, 0), f).add(0, i * 1.1, 0);
                }
                pt = lerp(pt, goal, w);
            }
            return pt;
        }

        private Location rise(int i, int age) {
            double h = Math.min(1, age / (double) RISE) * 11 - i * 0.75;
            return emerge.clone().add(side.clone().multiply(Math.sin(i * 0.7 + age * 0.4) * 0.7)).add(0, Math.max(-0.6, h), 0);
        }

        private Location coil(int i, int age) {
            double tighten = Math.min(1, Math.max(0, (age - RISE) / (double) (STRIKE - RISE)));
            double r = (R - 1.2) - tighten * 2.2;
            double a = age * 0.16 + i * 0.48;
            return t.clone().add(Math.cos(a) * r, 0.6 + (N - i) * 0.42, Math.sin(a) * r);
        }

        private static Location lerp(Location a, Location b, double f) {
            return a.clone().add(b.toVector().subtract(a.toVector()).multiply(Math.max(0, Math.min(1, f))));
        }

        @Override
        public boolean tick(int age) {
            if (!p.isOnline() || p.isDead() || !p.getWorld().equals(t.getWorld())) return false;
            if (age >= LIFE) return false;
            World w = t.getWorld();
            if (age <= STRIKE + 2) {
                float grow = (float) Math.min(1, (age + 1) / 6.0);
                Location prev = point(0, age);
                for (int i = 0; i < segs.size(); i++) {
                    Location pt = point(i + 1, age);
                    float th = (i == 0 ? 1.6f : 1.1f - i * 0.045f) * grow;
                    MFx.stretch(segs.get(i), prev, pt, th, 1);
                    if (age % 3 == 0) MFx.dust(pt.clone().add(0, th * 0.4, 0), i % 4 == 0 ? VENOM : VOID, 0.65f, 1, 0);
                    prev = pt;
                }
                Location head = point(0, age);
                if (age % 2 == 0) {
                    for (int eye : new int[]{-1, 1}) MFx.dust(head.clone().add(side.clone().multiply(eye * 0.24)).add(0, 0.15, 0), VENOM, 0.55f, 1, 0);
                    MFx.particle(w, Particle.SQUID_INK, head, 2, 0.2, 0.2, 0.2, 0.02, null, false);
                }
                if (age < RISE && age % 2 == 0) {
                    MFx.fx(Particle.CAMPFIRE_COSY_SMOKE, emerge, 2, 0.8, 0.03);
                    MFx.dust(emerge, 0x4A3A2A, 1.8f, 6, 0.8);
                }
            }
            if (age >= RISE && age < STRIKE) {
                for (LivingEntity e : Targets.near(p, t, R)) Cine.pull(e, t, 0.14);
                if (age % 10 == 0) {
                    for (LivingEntity e : Targets.near(p, t, R)) {
                        c.hit(e, pw() * 8);
                        Status.venom(p, e, 1, c);
                        MFx.fx(Particle.CRIT, MFx.center(e), 6, 0.3, 0.2);
                    }
                    MFx.sound(t, Sound.BLOCK_CHAIN_STEP, 2f, 0.5f + (age - RISE) / 40f);
                    MFx.sound(t, Sound.ENTITY_WARDEN_HEARTBEAT, 1.5f, 0.6f);
                }
                if (age % 3 == 0) MFx.ring(t.clone().add(0, 0.2, 0), R - 1, 26, l -> MFx.dust(l, VOID, 1.4f, 1, 0));
            }
            if (age == STRIKE - 10) {
                Mythic77Fx.beat(c, "World Serpent - FANGS RAISED", VENOM);
                MFx.sound(t, Sound.ENTITY_RAVAGER_ROAR, 2f, 0.7f);
                MFx.sound(t, Sound.ENTITY_EVOKER_PREPARE_ATTACK, 2f, 0.5f);
            }
            if (age == STRIKE) strike();
            return true;
        }

        private void strike() {
            Mythic77Fx.beat(c, "World Serpent - DEVOUR", VENOM);
            Location at = t.clone().add(0, 0.8, 0);
            List<LivingEntity> v = Targets.near(p, at, R);
            for (LivingEntity e : v) {
                int n = Status.consumeVenom(e);
                c.hit(e, pw() * (460 + 6 * n));
                Status.venom(p, e, 3, c);
                Cine.knock(e, at, 1.8, 1.1);
            }
            World w = at.getWorld();
            MFx.fx(Particle.EXPLOSION, at, 1, 0.3, 0);
            Mythic77Fx.impact("serpent", c, at, 8, VENOM, Particle.SQUID_INK, Material.SLIME_BLOCK, 8,
                    Sound.ENTITY_EVOKER_FANGS_ATTACK, 0.5f, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.7f, Sound.ENTITY_GENERIC_EXPLODE, 0.8f);
            MFx.sound(at, Sound.ENTITY_RAVAGER_ATTACK, 2f, 0.5f);
            MFx.ring(at, R, 40, l -> MFx.dust(l, VENOM, 2.4f, 1, 0.1));
            Cine.shake(at, 36, 4);
            Cine.ultFlash(p, VENOM, "∫");
            Cine.linger(at, 6, 50, VENOM, Particle.SQUID_INK, Sound.BLOCK_CHAIN_BREAK, 0.5f);
            for (int i = 0; i < segs.size(); i++) {
                Display d = segs.get(i);
                MFx.later(i / 2, () -> Cine.fadeOut(d, 6));
            }
        }

        @Override
        public void end() {
            for (Display d : segs) {
                if (d.isValid()) Cine.fadeOut(d, 3);
            }
            MFx.later(12, () -> {
                for (Display d : segs) MFx.remove(d);
            });
        }
    }
}
