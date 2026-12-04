package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Slime;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Builds and spawns waves: which mobs (by tier, rising with the wave), how many (by party size), elites with affixes,
 * mini-bosses every 5th wave, bosses every 10th; health/damage/speed scaling. Spawns through the mob and boss modules
 * reflectively when they exist, otherwise from the content stats on a vanilla base.
 */
final class Waves {

    static final org.bukkit.NamespacedKey ENEMY = Keys.key("colosseum_mob");

    /** What to spawn. {@code boss} = full or mini boss through the boss module. */
    record Spec(String id, Kind kind, int affixes, double healthMult, double scale) {}

    enum Kind { MOB, ELITE, CHAMPION, MINIBOSS, BOSS, SPLIT, MINION, NAMED }

    /** A live enemy of the current run. */
    static final class Enemy {
        final LivingEntity e;
        final Spec spec;
        final List<ColosseumDef.Affix> affixes = new ArrayList<>();
        final double damageMult;
        double partyDamage;
        long lastHurt, lastMoved, nextBlink, blinkAt;
        Location lastLoc, blinkTo;
        boolean exploded, enraged, summoned;
        double rage = 1;
        long nextThunder, nextPull;

        Enemy(LivingEntity e, Spec spec, double damageMult, long now) {
            this.e = e;
            this.spec = spec;
            this.damageMult = damageMult;
            this.lastHurt = now;
            this.lastMoved = now;
            this.lastLoc = e.getLocation();
        }

        boolean has(String affix) {
            for (ColosseumDef.Affix a : affixes) if (a.id.equals(affix)) return true;
            return false;
        }

        ColosseumDef.Affix affix(String id) {
            for (ColosseumDef.Affix a : affixes) if (a.id.equals(id)) return a;
            return null;
        }

        boolean boss() {
            return spec.kind == Kind.BOSS || spec.kind == Kind.MINIBOSS || spec.kind == Kind.NAMED;
        }
    }

    /** The parts of mobs.json / bosses.json the Colosseum needs. */
    static final class Lite {
        String id, name, title, base;
        int tier;
        double health = 20, damage = 3, speed = 0.25, scale = 1, armor;
        Map<String, String> equipment = Map.of();
    }

    private final Map<String, Lite> mobs = new HashMap<>();
    private final Map<String, Lite> bosses = new HashMap<>();
    private final Random rnd = new Random();
    private String lastBoss;

    void reload(Content c) {
        mobs.clear();
        bosses.clear();
        for (Lite l : c.parse("mobs", Lite.class)) mobs.put(l.id, l);
        for (Lite l : c.parse("bosses", Lite.class)) bosses.put(l.id, l);
    }

    // ------------------------------------------------------------------ scaling curves

    static int tierCap(ColosseumDef def, int wave) {
        ColosseumDef.Tier t = def.waves.tier;
        return Math.min(t.cap, t.start + (wave - 1) / Math.max(1, t.waves_per_tier));
    }

    static double health(ColosseumDef def, int wave, int party) {
        return def.waves.health.at(wave) * ColosseumDef.bySize(def.waves.party_health_factor, party);
    }

    static double damage(ColosseumDef def, int wave) {
        return def.waves.damage.at(wave);
    }

    static boolean bossWave(ColosseumDef def, int wave) {
        return def.waves.boss_every > 0 && wave % def.waves.boss_every == 0;
    }

    static boolean miniWave(ColosseumDef def, int wave) {
        return !bossWave(def, wave) && def.waves.miniboss_every > 0 && wave % def.waves.miniboss_every == 0;
    }

    static int affixCount(ColosseumDef def, int wave) {
        int n = 0;
        for (int w : def.waves.elite.affix_waves) if (wave >= w) n++;
        return Math.max(1, n);
    }

    // ------------------------------------------------------------------ planning

    /** Picks this wave's arena condition (or null). */
    ColosseumDef.Modifier modifier(ColosseumDef def, int wave) {
        ColosseumDef.Modifiers m = def.modifiers;
        if (wave < m.from_wave || m.list.isEmpty() || (!m.boss_waves && bossWave(def, wave)) || rnd.nextDouble() >= m.chance) return null;
        double total = 0;
        for (ColosseumDef.Modifier x : m.list) total += Math.max(0, x.weight);
        double r = rnd.nextDouble() * total;
        for (ColosseumDef.Modifier x : m.list) {
            r -= Math.max(0, x.weight);
            if (r < 0) return x;
        }
        return null;
    }

    /** The list of enemies of wave {@code wave} for {@code party} fighters under condition {@code mod}, in spawn order. */
    List<Spec> plan(ColosseumDef def, int wave, int party, ColosseumDef.Modifier mod) {
        ColosseumDef.Waves w = def.waves;
        String mid = mod == null ? "" : mod.id;
        double countMult = mid.equals("swarm") || mid.equals("titans") ? mod.num("count", 1) : 1;
        double hpMult = mid.equals("swarm") || mid.equals("titans") ? mod.num("health", 1) : 1;
        double scale = mid.equals("titans") ? mod.num("scale", 1.25) : 1;
        int count = (int) Math.round((w.base_enemies + w.enemies_per_wave * wave) * ColosseumDef.bySize(w.party_count_factor, party) * countMult);
        count = Math.max(1, Math.min(w.max_enemies, count));
        List<Spec> out = new ArrayList<>();
        boolean bossMod = hasBossModule();
        if (bossWave(def, wave)) {
            String b = pickBoss(tierCap(def, wave) + w.boss.tier_cap_offset);
            if (b != null) out.add(new Spec(b, Kind.BOSS, wave >= w.boss.affix_from_wave ? 1 : 0, bossHealth(def, wave, party, false), 1));
            count = (int) Math.round(count * w.boss.adds_share);
        } else if (miniWave(def, wave)) {
            String b = bossMod ? pickBoss(Math.max(2, tierCap(def, wave) - 1)) : null;
            if (b != null) {
                out.add(new Spec(b, Kind.MINIBOSS, 0, bossHealth(def, wave, party, true), 1));
            } else {
                String champ = pickMob(def, tierCap(def, wave), tierCap(def, wave));
                if (champ != null) out.add(new Spec(champ, Kind.CHAMPION, affixCount(def, wave) + 1, w.miniboss.champion_health_mult, w.miniboss.champion_scale));
                for (int i = 0; i < w.miniboss.elite_pack; i++) {
                    String m = pickMob(def, wave);
                    if (m != null) out.add(new Spec(m, Kind.ELITE, affixCount(def, wave) + 1, w.elite.health_mult, 1));
                }
            }
            count = (int) Math.round(count * w.miniboss.normal_share);
        }
        double eliteChance = wave < w.elite.from_wave ? 0
                : Math.min(w.elite.max_chance, w.elite.base_chance + w.elite.per_wave * (wave - w.elite.from_wave));
        if (mid.equals("elite_hunt")) eliteChance = Math.min(0.9, eliteChance + mod.num("elite_chance", 0.35));
        for (int i = 0; i < count; i++) {
            String m = pickMob(def, wave);
            if (m == null) break;
            if (rnd.nextDouble() < eliteChance) out.add(new Spec(m, Kind.ELITE, affixCount(def, wave), w.elite.health_mult * hpMult, scale));
            else out.add(new Spec(m, Kind.MOB, 0, hpMult, scale));
        }
        return out;
    }

    /**
     * A champion wave (task 67): the named champion first, then a reduced pack of ordinary foes ({@code share} of a
     * normal wave, elites included). No old boss or mini-boss on these waves.
     */
    List<Spec> planChampion(ColosseumDef def, int wave, int party, ColosseumDef.Modifier mod, String champion, double share) {
        List<Spec> out = new ArrayList<>();
        out.add(new Spec(champion, Kind.NAMED, 0, 1, 1));
        ColosseumDef.Waves w = def.waves;
        int count = (int) Math.round((w.base_enemies + w.enemies_per_wave * wave) * ColosseumDef.bySize(w.party_count_factor, party) * share);
        double eliteChance = Math.min(w.elite.max_chance, w.elite.base_chance + w.elite.per_wave * Math.max(0, wave - w.elite.from_wave));
        if (mod != null && mod.id.equals("elite_hunt")) eliteChance = Math.min(0.9, eliteChance + mod.num("elite_chance", 0.35));
        for (int i = 0; i < Math.max(1, Math.min(w.max_enemies, count)); i++) {
            String m = pickMob(def, wave);
            if (m == null) break;
            out.add(rnd.nextDouble() < eliteChance ? new Spec(m, Kind.ELITE, affixCount(def, wave), w.elite.health_mult, 1) : new Spec(m, Kind.MOB, 0, 1, 1));
        }
        return out;
    }

    private double bossHealth(ColosseumDef def, int wave, int party, boolean mini) {
        ColosseumDef.Waves w = def.waves;
        double base = mini ? w.miniboss.boss_health_mult : w.boss.health_mult;
        return base * Math.pow(w.health.at(wave), w.boss.growth_exponent) * ColosseumDef.bySize(w.party_health_factor, party);
    }

    private String pickMob(ColosseumDef def, int wave) {
        int cap = tierCap(def, wave);
        return pickMob(def, Math.max(1, cap - def.waves.tier.spread), cap);
    }

    /** Weighted pick from the pool, favouring the higher tiers of the window. */
    String pickMob(ColosseumDef def, int lo, int hi) {
        List<Lite> pool = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0;
        for (int widen = 0; widen < 8 && pool.isEmpty(); widen++) {
            for (Lite l : mobs.values()) {
                if (def.waves.excluded_mobs.contains(l.id) || l.tier < lo - widen || l.tier > hi + widen) continue;
                double wt = (1 + Math.max(0, l.tier - lo)) * def.waves.mob_weights.getOrDefault(l.id, 1.0);
                if (wt <= 0) continue;
                pool.add(l);
                weights.add(wt);
                total += wt;
            }
        }
        if (pool.isEmpty()) return null;
        double r = rnd.nextDouble() * total;
        for (int i = 0; i < pool.size(); i++) {
            r -= weights.get(i);
            if (r < 0) return pool.get(i).id;
        }
        return pool.getLast().id;
    }

    /** A boss of at most {@code cap} tier, among the three highest available, avoiding a repeat. */
    private String pickBoss(int cap) {
        List<Lite> ok = new ArrayList<>();
        var module = dk.ondskabensherre.eventyr.boss.BossModule.get();
        List<Lite> released = bosses.values().stream().filter(b -> module != null && module.enabled(b.id)).toList();
        for (Lite b : released) if (b.tier <= cap) ok.add(b);
        if (ok.isEmpty()) ok.addAll(released);
        if (ok.isEmpty()) return null;
        ok.sort((a, b) -> Integer.compare(b.tier, a.tier));
        List<Lite> top = new ArrayList<>(ok.subList(0, Math.min(3, ok.size())));
        if (top.size() > 1) top.removeIf(b -> b.id.equals(lastBoss));
        String id = top.get(rnd.nextInt(top.size())).id;
        lastBoss = id;
        return id;
    }

    int tierOf(String id) {
        Lite l = mobs.get(id);
        if (l == null) l = bosses.get(id);
        return l == null ? 1 : l.tier;
    }

    String name(String id) {
        Lite l = mobs.get(id);
        if (l == null) l = bosses.get(id);
        return l == null ? id : l.name;
    }

    String title(String id) {
        Lite l = bosses.get(id);
        return l == null || l.title == null ? "" : l.title;
    }

    // ------------------------------------------------------------------ spawning

    /** Spawns one enemy and applies wave scaling; null if it could not spawn. */
    LivingEntity spawn(ColosseumDef def, Spec spec, Location at, int wave, int party, String runId) {
        LivingEntity e;
        boolean boss = spec.kind == Kind.BOSS || spec.kind == Kind.MINIBOSS;
        if (boss) {
            var module = dk.ondskabensherre.eventyr.boss.BossModule.get();
            if (module == null || !module.enabled(spec.id)) return null;
            e = summonBoss(spec.id, at, spec.healthMult);
            if (e == null) e = fallback(bosses.get(spec.id), at, spec.healthMult * 0.6, true);
        } else {
            e = spawnMob(spec.id, at);
            if (e == null) e = fallback(mobs.get(spec.id), at, 1, false);
        }
        if (e == null) return null;
        e.getPersistentDataContainer().set(ENEMY, PersistentDataType.STRING, runId);
        markSummoned(e);
        e.setRemoveWhenFarAway(false);
        e.setPersistent(false);
        e.setCanPickupItems(false);
        if (e instanceof PiglinAbstract pa) pa.setImmuneToZombification(true);
        if (e instanceof Hoglin h) h.setImmuneToZombification(true);
        ColosseumDef.Waves w = def.waves;
        double hp = boss ? 1 : health(def, wave, party) * spec.healthMult;
        if (spec.kind == Kind.SPLIT) hp = spec.healthMult;
        multiply(e, Attribute.MAX_HEALTH, hp);
        e.setHealth(CFx.maxHealth(e));
        multiply(e, Attribute.MOVEMENT_SPEED, 1 + w.speed.at(wave));
        add(e, Attribute.KNOCKBACK_RESISTANCE, w.knockback_resistance.at(wave));
        if (spec.scale != 1) multiply(e, Attribute.SCALE, spec.scale);
        AttributeInstance follow = e.getAttribute(Attribute.FOLLOW_RANGE);
        if (follow != null) follow.setBaseValue(Math.max(follow.getBaseValue(), 64));
        if (spec.kind == Kind.CHAMPION || boss) e.setGlowing(true);
        if (spec.kind == Kind.CHAMPION) {
            e.customName(Component.text("Champion ", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD).append(baseName(e, spec.id)));
            e.setCustomNameVisible(true);
        }
        return e;
    }

    /** Copies of a Splitting enemy: same mob, a fraction of the parent's health, smaller. */
    Spec splitSpec(Enemy parent, ColosseumDef.Affix a) {
        double hp = CFx.maxHealth(parent.e) * a.num("health", 0.4) / Math.max(1, baseHealth(parent.spec.id));
        return new Spec(parent.spec.id, Kind.SPLIT, 0, hp, a.num("scale", 0.7));
    }

    private double baseHealth(String id) {
        Lite l = mobs.get(id);
        return l == null ? 20 : l.health;
    }

    static Component baseName(LivingEntity e, String id) {
        Component n = e.customName();
        return n != null ? n : Component.text(id);
    }

    static void multiply(LivingEntity e, Attribute attr, double f) {
        AttributeInstance a = e.getAttribute(attr);
        if (a != null && f > 0) a.setBaseValue(a.getBaseValue() * f);
    }

    static void add(LivingEntity e, Attribute attr, double v) {
        AttributeInstance a = e.getAttribute(attr);
        if (a != null) a.setBaseValue(Math.min(1, a.getBaseValue() + v));
    }

    // ------------------------------------------------------------------ module bridges (reflective, optional)

    private static Object module(String className) {
        try {
            Class<?> c = Class.forName(className);
            return Eventyr.get().module(c.asSubclass(Module.class));
        } catch (ClassNotFoundException | ClassCastException e) {
            return null;
        }
    }

    static boolean hasBossModule() {
        Object m = module("dk.ondskabensherre.eventyr.boss.BossModule");
        if (m == null) return false;
        try {
            m.getClass().getMethod("summonBoss", String.class, Location.class, double.class, boolean.class);
            return true;
        } catch (NoSuchMethodException e) {
            return false;
        }
    }

    private static LivingEntity spawnMob(String id, Location at) {
        Object m = module("dk.ondskabensherre.eventyr.mob.MobModule");
        if (m == null) return null;
        try {
            Method spawn = m.getClass().getMethod("spawn", String.class, Location.class);
            return spawn.invoke(m, id, at) instanceof LivingEntity le ? le : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static LivingEntity summonBoss(String id, Location at, double healthMult) {
        Object m = module("dk.ondskabensherre.eventyr.boss.BossModule");
        if (m == null) return null;
        try {
            Method summon = m.getClass().getMethod("summonBoss", String.class, Location.class, double.class, boolean.class);
            return summon.invoke(m, id, at, healthMult, false) instanceof LivingEntity le ? le : null;
        } catch (ReflectiveOperationException e) {
            Eventyr.get().getLogger().warning("Colosseum: BossModule.summonBoss failed for " + id + ": " + e);
            return null;
        }
    }

    private static void markSummoned(Entity e) {
        Object m = module("dk.ondskabensherre.eventyr.mob.MobModule");
        if (m == null) return;
        try {
            m.getClass().getMethod("markSummoned", Entity.class).invoke(null, e);
        } catch (ReflectiveOperationException ignored) {
            // older mob module: drops are cleared by the Colosseum anyway
        }
    }

    /** Vanilla base with the content stats, used when the mob/boss module is missing. */
    private LivingEntity fallback(Lite d, Location at, double healthMult, boolean boss) {
        if (d == null || d.base == null) return null;
        EntityType type;
        try { type = EntityType.valueOf(d.base.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ex) { return null; }
        if (type.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(type.getEntityClass())) return null;
        Entity spawned = at.getWorld().spawnEntity(at, type, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> {
            LivingEntity le = (LivingEntity) en;
            le.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, d.id);
            setBase(le, Attribute.MAX_HEALTH, d.health * healthMult);
            le.setHealth(CFx.maxHealth(le));
            setBase(le, Attribute.ATTACK_DAMAGE, d.damage);
            setBase(le, Attribute.MOVEMENT_SPEED, d.speed);
            setBase(le, Attribute.ARMOR, d.armor);
            setBase(le, Attribute.SCALE, d.scale);
            if (le instanceof Slime s) s.setSize(Math.max(1, (int) Math.round(d.scale * 2)));
            TextColor col = boss ? TextColor.color(0xFF4D6D) : TextColor.color(0xE0E0E0);
            Component name = Component.text(d.name, col);
            if (boss && d.title != null && !d.title.isEmpty()) name = name.append(Component.text(" - " + d.title, TextColor.color(0xB0B0B0)));
            le.customName(name);
            le.setCustomNameVisible(boss);
            EntityEquipment eq = le.getEquipment();
            if (eq != null) {
                eq.clear();
                for (Map.Entry<String, String> s : d.equipment.entrySet()) {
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
            if (le instanceof Mob mob) mob.setPersistent(false);
        });
        return spawned instanceof LivingEntity le ? le : null;
    }

    private static void setBase(LivingEntity e, Attribute attr, double v) {
        AttributeInstance a = e.getAttribute(attr);
        if (a != null && v > 0) a.setBaseValue(v);
    }

    static UUID ownerOf(Entity e) {
        String s = e.getPersistentDataContainer().get(Keys.key("owner"), PersistentDataType.STRING);
        if (s == null) return null;
        try { return UUID.fromString(s); } catch (IllegalArgumentException ex) { return null; }
    }
}
