package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * The named Colosseum champions (task 67): Varro Chainhand, Kassia Twinfang, Ozmaran the Sand Colossus, Ignara the
 * Pyre Dancer, Brutus Wallbreaker, Rhaskar the Maned Terror and Emperor Aurelion. Vanilla bodies dressed by
 * content/colosseum.json; every kit move is telegraphed (ring, line or wind-up) before it lands. One instance per run;
 * {@link #tick} runs every 2 ticks over this run's champions only.
 */
final class Champions {

    /** Per-champion kit state. */
    static final class State {
        final ColosseumDef.Champion def;
        final Waves.Enemy en;
        final long spawned;
        final Map<String, Long> ready = new HashMap<>();
        final List<String> phasesDone = new ArrayList<>();
        boolean echo;
        long stunnedUntil;
        boolean busy;

        State(ColosseumDef.Champion def, Waves.Enemy en, long now) {
            this.def = def;
            this.en = en;
            this.spawned = now;
        }

        boolean ready(String move, long now) {
            return now >= ready.getOrDefault(move, 0L);
        }

        void use(String move, long now, double seconds) {
            ready.put(move, now + (long) (seconds * 20));
        }

        boolean phase(String id, double below) {
            if (phasesDone.contains(id) || en.e.getHealth() / CFx.maxHealth(en.e) > below) return false;
            phasesDone.add(id);
            return true;
        }
    }

    private final Run run;
    private final Random rnd = new Random();
    final Map<UUID, State> live = new HashMap<>();

    Champions(Run run) {
        this.run = run;
    }

    // ------------------------------------------------------------------ spawning

    /** Spawns champion {@code c} at {@code at}. {@code healthShare} 1 = full champion, less for Aurelion's echoes. */
    LivingEntity spawn(ColosseumDef.Champion c, Location at, int party, double healthShare) {
        EntityType type;
        try { type = EntityType.valueOf(c.base.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ex) { type = EntityType.VINDICATOR; }
        if (type.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(type.getEntityClass())) type = EntityType.VINDICATOR;
        ColosseumDef def = run.mod.def();
        double hp = c.health * ColosseumDef.bySize(def.waves.party_health_factor, party) * healthShare;
        Entity spawned = at.getWorld().spawnEntity(at, type, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> {
            LivingEntity le = (LivingEntity) en;
            le.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, "colosseum_" + c.id);
            setBase(le, Attribute.MAX_HEALTH, hp);
            le.setHealth(CFx.maxHealth(le));
            setBase(le, Attribute.ATTACK_DAMAGE, c.damage);
            setBase(le, Attribute.MOVEMENT_SPEED, c.speed);
            setBase(le, Attribute.ARMOR, c.armor);
            setBase(le, Attribute.SCALE, c.scale * (healthShare < 1 ? 0.85 : 1));
            setBase(le, Attribute.KNOCKBACK_RESISTANCE, 0.9);
            setBase(le, Attribute.FOLLOW_RANGE, 64);
            TextColor col = TextColor.color(CFx.color(c.color, Color.ORANGE).asRGB());
            Component name = Component.text(healthShare < 1 ? "Echo of " + c.name : c.name, col).decorate(TextDecoration.BOLD);
            le.customName(name);
            le.setCustomNameVisible(true);
            le.setGlowing(true);
            if (le instanceof PiglinAbstract pa) pa.setImmuneToZombification(true);
            if (le instanceof Hoglin h) h.setImmuneToZombification(true);
            if (le instanceof Mob m) m.setPersistent(false);
            EntityEquipment eq = le.getEquipment();
            if (eq != null) {
                eq.clear();
                for (Map.Entry<String, String> s : c.equipment.entrySet()) {
                    ItemStack item = ItemModule.get().resolve(s.getValue(), 1);
                    EquipmentSlot slot = switch (s.getKey()) {
                        case "mainhand" -> EquipmentSlot.HAND;
                        case "offhand" -> EquipmentSlot.OFF_HAND;
                        case "head" -> EquipmentSlot.HEAD;
                        case "chest" -> EquipmentSlot.CHEST;
                        case "legs" -> EquipmentSlot.LEGS;
                        case "feet" -> EquipmentSlot.FEET;
                        default -> null;
                    };
                    if (item == null || slot == null) continue;
                    eq.setItem(slot, item);
                    eq.setDropChance(slot, 0);
                }
            }
        });
        return spawned instanceof LivingEntity le ? le : null;
    }

    void track(ColosseumDef.Champion c, Waves.Enemy en, long now, boolean echo) {
        State s = new State(c, en, now);
        s.echo = echo;
        // nothing fires in the first 3 s: the intro title reads first
        for (String m : List.of("a", "b", "c", "d")) s.use(m, now, 3 + rnd.nextDouble() * 2);
        live.put(en.e.getUniqueId(), s);
    }

    State state(UUID id) {
        return live.get(id);
    }

    void clear() {
        live.clear();
    }

    /** Damage the champion takes is multiplied by this (stun window = +50%). */
    double incomingMult(UUID id, long now) {
        State s = live.get(id);
        return s != null && now < s.stunnedUntil ? 1.5 : 1;
    }

    // ------------------------------------------------------------------ kits

    void tick(long t) {
        if (live.isEmpty()) return;
        List<Player> ps = run.players();
        if (ps.isEmpty()) return;
        for (State s : List.copyOf(live.values())) {
            if (!s.en.e.isValid() || s.en.e.isDead()) { live.remove(s.en.e.getUniqueId()); continue; }
            if (t < s.stunnedUntil) {
                if (t % 6 == 0) CFx.p(s.en.e.getLocation().add(0, s.en.e.getHeight() + 0.3, 0), Particle.CRIT, 6, 0.3, 0.1, 0.3, 0.02);
                continue;
            }
            if (s.busy || t % 10 != 0) continue;
            switch (s.def.id) {
                case "varro" -> varro(s, ps, t);
                case "kassia" -> kassia(s, ps, t);
                case "ozmaran" -> ozmaran(s, ps, t);
                case "ignara" -> ignara(s, ps, t);
                case "brutus" -> brutus(s, ps, t);
                case "rhaskar" -> rhaskar(s, ps, t);
                case "aurelion" -> aurelion(s, ps, t);
                default -> { }
            }
        }
    }

    private double dmg(State s, double mult) {
        return s.def.damage * mult * (run.modifier != null && run.modifier.id.equals("blood_games") ? 1 + run.modifier.num("damage", 0.15) : 1);
    }

    private Player nearest(State s, List<Player> ps) {
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Player p : ps) {
            double d = p.getLocation().distanceSquared(s.en.e.getLocation());
            if (d < bd) { bd = d; best = p; }
        }
        return best;
    }

    private Player farthest(State s, List<Player> ps) {
        Player best = null;
        double bd = -1;
        for (Player p : ps) {
            double d = p.getLocation().distanceSquared(s.en.e.getLocation());
            if (d > bd) { bd = d; best = p; }
        }
        return best;
    }

    private Player target(State s, List<Player> ps) {
        if (s.en.e instanceof Mob m && m.getTarget() instanceof Player p && ps.contains(p)) return p;
        return nearest(s, ps);
    }

    private Location floor(Location l) {
        Location g = l.clone();
        g.setY(run.shape.floor + 1.12);
        return g;
    }

    /** A dotted line on the floor from a to b. */
    private static void line(Location a, Location b, Color c, float size) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 0.1) return;
        d.normalize();
        for (double k = 0; k <= len; k += 0.6) CFx.dust(a.clone().add(d.clone().multiply(k)), c, size, 1, 0);
    }

    private static double distToSegment(Location p, Location a, Location b) {
        Vector ap = p.toVector().subtract(a.toVector()).setY(0), ab = b.toVector().subtract(a.toVector()).setY(0);
        double len2 = ab.lengthSquared();
        double k = len2 == 0 ? 0 : Math.max(0, Math.min(1, ap.dot(ab) / len2));
        return ap.subtract(ab.multiply(k)).length();
    }

    // Varro Chainhand, the Beastmaster: chain hook, cleave, hounds at 70% / 35%
    private void varro(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        if (s.phase("hounds1", 0.7) || s.phase("hounds2", 0.35)) {
            run.heraldLine("Varro cracks his chain - the kennels open!");
            int n = (int) s.def.num("hounds", 2) + (ps.size() > 2 ? 1 : 0);
            for (int i = 0; i < n; i++) hound(s, run.gateSpot());
            return;
        }
        Player far = farthest(s, ps);
        if (far != null && s.ready("a", t) && far.getLocation().distanceSquared(e.getLocation()) > 49) {
            s.use("a", t, s.def.num("hook_cd", 7));
            s.busy = true;
            CFx.sound(e.getLocation(), Sound.BLOCK_CHAIN_PLACE, 1.5f, 0.6f);
            run.warn(far, "Varro swings his chain at you - break line of sight or get close!");
            CFx.loop(0, 2, k -> {
                if (!e.isValid() || !far.isOnline() || far.isDead() || !run.isFighter(far.getUniqueId())
                        || far.getWorld() != e.getWorld()) { s.busy = false; return false; }
                Location a = CFx.center(e), b = CFx.center(far);
                if (k < 10) {
                    line(a, b, Color.fromRGB(0x8A8A8A), 1.0f);
                    return true;
                }
                s.busy = false;
                if (a.distance(b) > 22 || !e.hasLineOfSight(far)) return false;
                Vector pull = a.toVector().subtract(b.toVector()).normalize().multiply(1.6).setY(0.45);
                far.setVelocity(pull);
                run.hurt(far, dmg(s, 0.6), a, true);
                CFx.effect(far, PotionEffectType.SLOWNESS, 30, 1);
                CFx.sound(b, Sound.BLOCK_CHAIN_BREAK, 1.5f, 0.8f);
                return false;
            });
            return;
        }
        Player near = nearest(s, ps);
        if (near != null && s.ready("b", t) && near.getLocation().distanceSquared(e.getLocation()) < 16) {
            s.use("b", t, s.def.num("cleave_cd", 5));
            cleave(s, near, 3.6, dmg(s, 1.25), Color.fromRGB(0xC23A2B));
        }
    }

    private void hound(State s, Location at) {
        Entity w = at.getWorld().spawnEntity(at, EntityType.WOLF, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> {
            Wolf wolf = (Wolf) en;
            setBase(wolf, Attribute.MAX_HEALTH, s.def.num("hound_health", 40));
            wolf.setHealth(CFx.maxHealth(wolf));
            setBase(wolf, Attribute.ATTACK_DAMAGE, s.def.damage * 0.45);
            setBase(wolf, Attribute.MOVEMENT_SPEED, 0.38);
            wolf.customName(Component.text("Arena Hound", TextColor.color(0xB0A080)));
            wolf.setAngry(true);
        });
        if (w instanceof LivingEntity le) {
            CFx.p(at.clone().add(0, 1, 0), Particle.LARGE_SMOKE, 12, 0.3, 0.02);
            CFx.sound(at, Sound.ENTITY_RAVAGER_ROAR, 0.7f, 1.8f);
            run.adopt(le);
        }
    }

    /** A wind-up arc in front of the champion, then a sweep that knocks back. */
    private void cleave(State s, Player at, double radius, double damage, Color c) {
        LivingEntity e = s.en.e;
        s.busy = true;
        Vector dir = at.getLocation().toVector().subtract(e.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() < 0.01) dir = e.getLocation().getDirection().setY(0);
        Vector fdir = dir.normalize();
        CFx.sound(e.getLocation(), Sound.ENTITY_EVOKER_PREPARE_ATTACK, 1.2f, 0.7f);
        CFx.loop(0, 2, k -> {
            if (!e.isValid()) { s.busy = false; return false; }
            Location o = floor(e.getLocation());
            double base = Math.atan2(fdir.getZ(), fdir.getX());
            if (k < 8) {
                for (int i = -4; i <= 4; i++) {
                    double a = base + i * 0.2;
                    CFx.dust(o.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius), c, 1.3f, 1, 0);
                    CFx.dust(o.clone().add(Math.cos(a) * radius * 0.5, 0, Math.sin(a) * radius * 0.5), c, 0.9f, 1, 0);
                }
                return true;
            }
            s.busy = false;
            CFx.p(o.clone().add(fdir.clone().multiply(1.6)).add(0, 1, 0), Particle.SWEEP_ATTACK, 4, 0.8, 0.2, 0.8, 0);
            CFx.sound(o, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.4f, 0.6f);
            for (Player p : run.players()) {
                Vector to = p.getLocation().toVector().subtract(o.toVector()).setY(0);
                if (to.length() > radius + 0.4 || to.lengthSquared() > 0.01 && to.clone().normalize().dot(fdir) < 0.55) continue;
                run.hurt(p, damage, o, true);
                p.setVelocity(fdir.clone().multiply(1.1).setY(0.35));
            }
            return false;
        });
    }

    // Kassia Twinfang, the Retiarius: net cast, twin flurry, sidestep (on hurt)
    private void kassia(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        Player tgt = target(s, ps);
        if (tgt == null) return;
        if (s.ready("a", t)) {
            s.use("a", t, s.def.num("net_cd", 8));
            Location at = floor(tgt.getLocation());
            double r = s.def.num("net_radius", 2.6);
            CFx.sound(e.getLocation(), Sound.ENTITY_FISHING_BOBBER_THROW, 1.5f, 0.5f);
            run.warn(tgt, "Kassia throws her net - move!");
            CFx.loop(0, 2, k -> {
                if (run.state != Run.State.FIGHT) return false;
                if (k < 12) {
                    CFx.ring(at, r * (1.4 - k * 0.033), 18, Color.fromRGB(0x5AD2E0), 1.2f);
                    if (k % 2 == 0) CFx.ring(at, r * 0.5, 10, Color.fromRGB(0xD8F4F8), 0.8f);
                    return true;
                }
                CFx.p(at.clone().add(0, 0.6, 0), Particle.ENCHANTED_HIT, 40, r * 0.4, 0.3, r * 0.4, 0.05);
                CFx.sound(at, Sound.BLOCK_COBWEB_PLACE, 1.5f, 0.7f);
                for (Player p : run.players()) {
                    if (p.getLocation().distanceSquared(at) > r * r) continue;
                    run.hurt(p, dmg(s, 0.4), at, true);
                    CFx.effect(p, PotionEffectType.SLOWNESS, (int) s.def.num("net_seconds", 2.5) * 20, 5);
                    run.warn(p, "Netted!");
                }
                return false;
            });
            return;
        }
        if (s.ready("b", t) && tgt.getLocation().distanceSquared(e.getLocation()) < 100) {
            s.use("b", t, s.def.num("flurry_cd", 6));
            s.busy = true;
            CFx.sound(e.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 1.4f, 1.2f);
            CFx.loop(6, 3, k -> {
                if (!e.isValid() || !tgt.isOnline() || tgt.isDead() || !run.isFighter(tgt.getUniqueId())
                        || tgt.getWorld() != e.getWorld()) { s.busy = false; return false; }
                if (k == 0) {
                    Vector v = tgt.getLocation().toVector().subtract(e.getLocation().toVector()).setY(0);
                    if (v.lengthSquared() > 0.01) e.setVelocity(v.normalize().multiply(1.2).setY(0.2));
                    return true;
                }
                if (k > 3) { s.busy = false; return false; }
                CFx.p(CFx.center(e), Particle.SWEEP_ATTACK, 1, 0.4, 0);
                CFx.sound(e.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 1.3f + k * 0.1f);
                if (tgt.getLocation().distanceSquared(e.getLocation()) < 9) run.hurt(tgt, dmg(s, 0.45), e.getLocation(), false);
                return true;
            });
        }
    }

    /** Kassia sidesteps a hit now and then. */
    void onHurt(UUID id, long t) {
        State s = live.get(id);
        if (s == null || !s.def.id.equals("kassia") || !s.ready("dodge", t) || rnd.nextDouble() > 0.2) return;
        s.use("dodge", t, 3);
        LivingEntity e = s.en.e;
        double a = rnd.nextDouble() * Math.PI * 2;
        e.setVelocity(new Vector(Math.cos(a) * 0.9, 0.3, Math.sin(a) * 0.9));
        CFx.p(e.getLocation().add(0, 0.2, 0), Particle.CLOUD, 8, 0.3, 0.02);
    }

    // Ozmaran, the Sand Colossus: earthshatter rings (jump them), quicksand pits, sandstorm below 50%
    private void ozmaran(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        if (s.ready("a", t)) {
            s.use("a", t, s.def.num("slam_cd", 9));
            s.busy = true;
            Location o = floor(e.getLocation());
            for (Player p : ps) run.warn(p, "The Colossus raises its fists - JUMP the shockwaves!");
            CFx.sound(o, Sound.ENTITY_IRON_GOLEM_ATTACK, 2f, 0.5f);
            double band = 1.3, dmg = dmg(s, 0.9);
            CFx.loop(0, 2, k -> {
                if (!e.isValid()) { s.busy = false; return false; }
                if (k < 12) {
                    CFx.p(o.clone().add(0, 0.3 + k * 0.2, 0), Particle.BLOCK, 10, 1.2, 0.2, 1.2, 0, Material.SAND.createBlockData());
                    return true;
                }
                int ring = (k - 12) / 6, sub = (k - 12) % 6;
                if (ring > 2) { s.busy = false; return false; }
                double r = 4 + ring * 4 + sub * 0.6;
                CFx.ringParticle(o, r, (int) (12 + r * 3), Particle.CLOUD);
                if (sub == 0) CFx.sound(o, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.6f);
                for (Player p : run.players()) {
                    double d = p.getLocation().distance(o);
                    if (Math.abs(d - r) > band || !((org.bukkit.entity.Entity) p).isOnGround()) continue;
                    if (run.hitOnce(p, "oz" + ring, t)) {
                        run.hurt(p, dmg, o, true);
                        p.setVelocity(p.getVelocity().setY(0.6));
                    }
                }
                return true;
            });
            return;
        }
        if (s.ready("b", t)) {
            s.use("b", t, s.def.num("pit_cd", 12));
            for (Player p : ps) quicksand(s, floor(p.getLocation()));
            return;
        }
        if (s.en.e.getHealth() / CFx.maxHealth(e) < 0.5 && s.ready("c", t)) {
            s.use("c", t, 18);
            run.heraldLine("The sands rise with the Colossus! Stay close or go blind!");
            CFx.loop(0, 10, k -> {
                if (!e.isValid() || k > 10) return false;
                CFx.p(e.getLocation().add(0, 2, 0), Particle.BLOCK, 80, 8, 2, 8, 0, Material.SAND.createBlockData());
                for (Player p : run.players()) if (p.getLocation().distanceSquared(e.getLocation()) > 81) CFx.effect(p, PotionEffectType.BLINDNESS, 30, 0);
                return true;
            });
        }
    }

    private void quicksand(State s, Location at) {
        double r = 3;
        CFx.loop(0, 5, k -> {
            if (run.state != Run.State.FIGHT || k > 30) return false;
            CFx.ring(at, r, 18, Color.fromRGB(0xD9B26A), 1.4f);
            CFx.p(at.clone().add(0, 0.2, 0), Particle.BLOCK, 6, r * 0.5, 0.05, r * 0.5, 0, Material.SAND.createBlockData());
            if (k < 6 || k % 4 != 0) return true;
            for (Player p : run.players()) {
                if (p.getLocation().distanceSquared(at) > r * r) continue;
                CFx.effect(p, PotionEffectType.SLOWNESS, 25, 2);
                run.hurt(p, dmg(s, 0.15), at, true);
            }
            return true;
        });
    }

    // Ignara, the Pyre Dancer: rotating flame spokes, ember rain, rebirth at 25%
    private void ignara(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        boolean reborn = s.phasesDone.contains("rebirth");
        if (s.phase("rebirth", 0.25)) {
            CFx.heal(e, CFx.maxHealth(e) * s.def.num("rebirth_heal", 0.15));
            for (Player p : ps) run.bigTitle(p, "THE PYRE RISES", "Ignara is reborn - her fire burns twice as often");
            CFx.p(CFx.center(e), Particle.FLAME, 120, 1.2, 0.2);
            CFx.sound(e.getLocation(), Sound.ITEM_TOTEM_USE, 1.5f, 0.8f);
            return;
        }
        if (s.ready("a", t)) {
            s.use("a", t, s.def.num("spokes_cd", 11) * (reborn ? 0.6 : 1));
            int spokes = reborn ? 4 : 3;
            double len = s.def.num("spoke_length", 14), dmg = dmg(s, 0.5);
            double start = rnd.nextDouble() * Math.PI * 2, speed = (rnd.nextBoolean() ? 1 : -1) * 0.045;
            CFx.sound(e.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.6f, 0.5f);
            for (Player p : ps) run.warn(p, "Ignara dances - step over the flame spokes!");
            CFx.loop(0, 2, k -> {
                if (!e.isValid() || k > 70) return false;
                Location o = floor(e.getLocation());
                for (int i = 0; i < spokes; i++) {
                    double a = start + Math.PI * 2 * i / spokes + speed * k * 2;
                    Location b = o.clone().add(Math.cos(a) * len, 0, Math.sin(a) * len);
                    if (k < 15) { line(o, b, Color.fromRGB(0xFF8A1F), 0.9f); continue; }
                    Vector d = b.toVector().subtract(o.toVector()).normalize();
                    for (double q = 1; q <= len; q += 1.4) CFx.p(o.clone().add(d.clone().multiply(q)).add(0, 0.25, 0), Particle.FLAME, 1, 0.05, 0.05, 0.05, 0.005);
                    if (k % 2 != 0) continue;
                    for (Player p : run.players()) {
                        if (distToSegment(p.getLocation(), o, b) > 0.9 || !run.hitOnce(p, "spoke", t + k * 2 / 12)) continue;
                        run.hurt(p, dmg, o, true);
                        p.setFireTicks(Math.max(p.getFireTicks(), 60));
                    }
                }
                return true;
            });
            return;
        }
        if (s.ready("b", t)) {
            s.use("b", t, s.def.num("embers_cd", 7) * (reborn ? 0.6 : 1));
            for (Player p : ps) run.strikeAt(floor(p.getLocation()), 2.4, dmg(s, 0.7), 28, Color.fromRGB(0xFF5A1A), true);
        }
    }

    // Brutus Wallbreaker: telegraphed charge (stunned if it misses), ballista volley
    private void brutus(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        Player tgt = farthest(s, ps);
        if (tgt != null && s.ready("a", t)) {
            s.use("a", t, s.def.num("charge_cd", 8));
            s.busy = true;
            Location from = floor(e.getLocation());
            Vector dir = tgt.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (dir.lengthSquared() < 1) dir = new Vector(1, 0, 0);
            Vector d = dir.normalize();
            double len = 24;
            Location to = from.clone().add(d.clone().multiply(len));
            CFx.sound(from, Sound.ENTITY_RAVAGER_ROAR, 2f, 0.8f);
            run.warn(tgt, "Brutus lowers his horns at you - sidestep the line!");
            boolean[] hitSomeone = {false};
            CFx.loop(0, 2, k -> {
                if (!e.isValid()) { s.busy = false; return false; }
                if (k < 13) {
                    line(from, to, Color.fromRGB(0xE0402B), 1.4f);
                    e.setVelocity(new Vector(0, e.getVelocity().getY(), 0));
                    return true;
                }
                if (k < 23) {
                    e.setVelocity(d.clone().multiply(1.25).setY(-0.1));
                    CFx.p(e.getLocation().add(0, 0.3, 0), Particle.CLOUD, 4, 0.5, 0.02);
                    for (Player p : run.players()) {
                        if (p.getLocation().distanceSquared(e.getLocation()) > 6.25 || !run.hitOnce(p, "charge", t)) continue;
                        hitSomeone[0] = true;
                        run.hurt(p, dmg(s, 1.3), e.getLocation(), true);
                        p.setVelocity(d.clone().multiply(1.2).setY(0.6));
                    }
                    return true;
                }
                s.busy = false;
                if (!hitSomeone[0]) {
                    s.stunnedUntil = run.t() + (long) (s.def.num("stun_seconds", 2.5) * 20);
                    CFx.sound(e.getLocation(), Sound.BLOCK_ANVIL_LAND, 1.5f, 0.5f);
                    for (Player p : run.players()) run.warn(p, "Brutus is STUNNED - he takes +50% damage!");
                }
                return false;
            });
            return;
        }
        if (s.ready("b", t)) {
            s.use("b", t, s.def.num("volley_cd", 13));
            run.heraldLine("Load the ballistae!");
            for (int i = 0; i < 2 + ps.size(); i++) {
                Location at = i < ps.size() ? floor(ps.get(i).getLocation()) : floor(run.shape.randomFloor(26));
                run.strikeAt(at, 1.8, dmg(s, 0.8), 30, Color.fromRGB(0xFFC94A), false);
            }
        }
    }

    // Rhaskar, the Maned Terror: pounce, roar (sneak to brace), pride at 60% / 30%
    private void rhaskar(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        if (s.phase("pride1", 0.6) || s.phase("pride2", 0.3)) {
            run.heraldLine("The pride answers its king!");
            for (int i = 0; i < 2; i++) cub(s, run.gateSpot());
            return;
        }
        if (s.ready("b", t)) {
            s.use("b", t, s.def.num("roar_cd", 15));
            s.busy = true;
            for (Player p : ps) run.warn(p, "Rhaskar draws breath - SNEAK to brace!");
            CFx.loop(0, 2, k -> {
                if (!e.isValid()) { s.busy = false; return false; }
                if (k < 15) {
                    CFx.ring(floor(e.getLocation()), 8 * k / 15.0 + 0.5, 20, Color.fromRGB(0xE8A23A), 1.2f);
                    return true;
                }
                s.busy = false;
                CFx.sound(e.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 3f, 0.5f);
                CFx.p(CFx.center(e), Particle.SONIC_BOOM, 1, 0, 0);
                for (Player p : run.players()) {
                    if (p.getLocation().distanceSquared(e.getLocation()) > 100) continue;
                    if (p.isSneaking()) { run.warn(p, "Braced!"); continue; }
                    CFx.effect(p, PotionEffectType.WEAKNESS, 80, 0);
                    CFx.effect(p, PotionEffectType.SLOWNESS, 60, 1);
                    run.hurt(p, dmg(s, 0.5), e.getLocation(), true);
                }
                return false;
            });
            return;
        }
        Player tgt = target(s, ps);
        if (tgt != null && s.ready("a", t)) {
            s.use("a", t, s.def.num("pounce_cd", 6));
            Location land = floor(tgt.getLocation());
            s.busy = true;
            CFx.sound(e.getLocation(), Sound.ENTITY_HOGLIN_ANGRY, 2f, 0.6f);
            CFx.loop(0, 2, k -> {
                if (!e.isValid()) { s.busy = false; return false; }
                if (k < 9) {
                    CFx.ring(land, 3, 18, Color.fromRGB(0xE8A23A), 1.4f);
                    return true;
                }
                if (k == 9) {
                    Vector v = land.toVector().subtract(e.getLocation().toVector());
                    double h = Math.max(1, v.clone().setY(0).length());
                    e.setVelocity(v.setY(0).normalize().multiply(Math.min(2.2, h * 0.16)).setY(0.75));
                    return true;
                }
                if (k < 17) return true;
                s.busy = false;
                CFx.p(land.clone().add(0, 0.3, 0), Particle.BLOCK, 30, 1.5, 0.1, 1.5, 0, Material.SANDSTONE.createBlockData());
                CFx.sound(land, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.8f);
                for (Player p : run.players()) if (p.getLocation().distanceSquared(land) < 9) run.hurt(p, dmg(s, 1.1), land, true);
                return false;
            });
        }
    }

    private void cub(State s, Location at) {
        Entity c = at.getWorld().spawnEntity(at, EntityType.HOGLIN, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> {
            Hoglin h = (Hoglin) en;
            h.setImmuneToZombification(true);
            setBase(h, Attribute.MAX_HEALTH, s.def.num("cub_health", 80));
            h.setHealth(CFx.maxHealth(h));
            setBase(h, Attribute.ATTACK_DAMAGE, s.def.damage * 0.5);
            setBase(h, Attribute.SCALE, 0.8);
            h.customName(Component.text("Pride Lioness", TextColor.color(0xE8A23A)));
        });
        if (c instanceof LivingEntity le) {
            CFx.sound(at, Sound.ENTITY_HOGLIN_ANGRY, 1.2f, 1.3f);
            run.adopt(le);
        }
    }

    // Emperor Aurelion, the Undying: judgment pillars, echoes of the champions at 66% / 33%, last decree at 10%
    private void aurelion(State s, List<Player> ps, long t) {
        LivingEntity e = s.en.e;
        if (!s.echo && (s.phase("echo1", 0.66) || s.phase("echo2", 0.33))) {
            List<ColosseumDef.Champion> pool = new ArrayList<>();
            for (ColosseumDef.Champion c : run.mod.def().champions) if (!c.id.equals("aurelion")) pool.add(c);
            if (!pool.isEmpty()) {
                ColosseumDef.Champion c = pool.get(rnd.nextInt(pool.size()));
                run.heraldLine("The Emperor calls an old champion back from the sand: " + c.name + "!");
                run.spawnEcho(c, run.gateSpot(), s.def.num("echo_share", 0.12));
            }
            return;
        }
        if (s.phase("decree", 0.1)) {
            for (Player p : ps) run.bigTitle(p, "THE LAST DECREE", "Thumbs down on every fighter - keep moving");
            for (int w = 0; w < 3; w++) {
                int wave = w;
                CFx.later(wave * 20L, () -> { for (Player p : run.players()) run.strikeAt(floor(p.getLocation()), 2.6, dmg(s, 1.0), 26, Color.fromRGB(0xB05CFF), false); });
            }
            return;
        }
        if (s.ready("a", t)) {
            s.use("a", t, s.def.num("edict_cd", 8));
            CFx.sound(e.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 1.6f, 0.6f);
            for (Player p : ps) run.strikeAt(floor(p.getLocation()), 2.5, dmg(s, 1.3), 30, Color.fromRGB(0xFFD45A), false);
            return;
        }
        Player near = nearest(s, ps);
        if (near != null && s.ready("b", t) && near.getLocation().distanceSquared(e.getLocation()) < 20) {
            s.use("b", t, 5);
            cleave(s, near, 4.2, dmg(s, 1.3), Color.fromRGB(0xFFC94A));
        }
    }

    private static void setBase(LivingEntity e, Attribute attr, double v) {
        AttributeInstance a = e.getAttribute(attr);
        if (a != null && v > 0) a.setBaseValue(v);
    }
}
