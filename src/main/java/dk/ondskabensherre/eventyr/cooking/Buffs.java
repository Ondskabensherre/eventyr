package dk.ondskabensherre.eventyr.cooking;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The one meal buff a player can have. Tracks it in memory (for the hot paths: damage, xp, drops), keeps it in the
 * player's PDC (meal id, quality, expiry) so it survives relogs, and applies the continuous parts (attributes,
 * potion effects, regeneration, ore glow) from a 1 s tick that only visits players who actually have a buff.
 *
 * Buff types: damage, resist, cooldown, max_health, speed, knockback_resist, jump, safe_fall, swim, water_breathing,
 * fire_immunity, night_vision, ore_glow, haste, regen, xp, mob_drops, fishing_luck, fishing_zone, fishing_lure,
 * fishing_double, flight_energy, venom, full_belly.
 */
final class Buffs {

    static final NamespacedKey BUFF = Keys.key("meal_buff");
    static final NamespacedKey QUALITY = Keys.key("meal_quality");
    /** Absolute expiry in epoch ms while online; the negative remaining ms while the player is offline. */
    static final NamespacedKey UNTIL = Keys.key("meal_until");

    private static final int POTION_TICKS = 400;
    private static final int POTION_REFRESH_BELOW = 260;
    private static final long OUT_OF_COMBAT_MS = 6000;
    private static final int ORE_SCAN_EVERY = 3;

    /** The attribute-backed types: name, attribute, operation. */
    private record AttrBuff(String type, Attribute attribute, AttributeModifier.Operation op) {}

    private static final List<AttrBuff> ATTRS = List.of(
            new AttrBuff("max_health", Attribute.MAX_HEALTH, AttributeModifier.Operation.ADD_NUMBER),
            new AttrBuff("speed", Attribute.MOVEMENT_SPEED, AttributeModifier.Operation.ADD_SCALAR),
            new AttrBuff("knockback_resist", Attribute.KNOCKBACK_RESISTANCE, AttributeModifier.Operation.ADD_NUMBER),
            new AttrBuff("jump", Attribute.JUMP_STRENGTH, AttributeModifier.Operation.ADD_SCALAR),
            new AttrBuff("safe_fall", Attribute.SAFE_FALL_DISTANCE, AttributeModifier.Operation.ADD_NUMBER),
            new AttrBuff("swim", Attribute.WATER_MOVEMENT_EFFICIENCY, AttributeModifier.Operation.ADD_NUMBER));

    /** The buff a player currently has. */
    static final class Active {
        final MealDef def;
        final double quality;
        final Map<String, Double> amounts;
        long until;
        long showUntil;
        boolean warned;

        Active(MealDef def, double quality, long until, Map<String, Double> amounts) {
            this.def = def;
            this.quality = quality;
            this.until = until;
            this.amounts = amounts;
        }
    }

    private final CookingModule module;
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<UUID, Long> lastHurt = new HashMap<>();
    private final OreGlow oreGlow;
    private int tickCount;

    Buffs(CookingModule module) {
        this.module = module;
        this.oreGlow = new OreGlow(module);
    }

    // ------------------------------------------------------------------ queries

    Active get(Player p) {
        return active.get(p.getUniqueId());
    }

    /** Capped amount of a buff type the player has right now, 0 if none. */
    double amount(Player p, String type) {
        Active a = active.get(p.getUniqueId());
        if (a == null) return 0;
        Double v = a.amounts.get(type);
        return v == null ? 0 : v;
    }

    boolean any() {
        return !active.isEmpty();
    }

    // ------------------------------------------------------------------ describing

    /** Tooltip text of one buff, e.g. "+10% damage dealt". */
    static String describe(String type, double v) {
        return switch (type) {
            case "damage" -> "+" + pct(v) + " damage dealt";
            case "resist" -> "-" + pct(v) + " damage taken";
            case "cooldown" -> "-" + pct(v) + " ability cooldowns";
            case "max_health" -> "+" + num(v / 2) + " max hearts";
            case "speed" -> "+" + pct(v) + " movement speed";
            case "knockback_resist" -> "+" + pct(v) + " knockback resistance";
            case "jump" -> "+" + pct(v) + " jump height";
            case "safe_fall" -> "+" + num(v) + " blocks of safe falling";
            case "swim" -> "+" + pct(v) + " swim speed";
            case "water_breathing" -> "Water breathing";
            case "fire_immunity" -> "Immune to fire, lava and magma";
            case "night_vision" -> "Night vision";
            case "ore_glow" -> "Ores glow through walls within " + num(v) + " blocks";
            case "haste" -> "Haste " + (v >= 1 ? "II" : "I");
            case "regen" -> "Regenerate " + num(v) + " hp/s out of combat";
            case "xp" -> "+" + pct(v) + " experience";
            case "mob_drops" -> "+" + pct(v) + " chance of extra monster drops";
            case "fishing_luck" -> "+" + num(v) + " fishing luck";
            case "fishing_zone" -> "+" + pct(v) + " catch zone";
            case "fishing_lure" -> "+" + num(v) + " fishing lure";
            case "fishing_double" -> "+" + pct(v) + " chance to catch two";
            case "flight_energy" -> "+" + pct(v) + " flight energy";
            case "venom" -> pct(v) + " chance to poison on hit";
            case "full_belly" -> "Hunger drains " + pct(v) + " slower";
            default -> type;
        };
    }

    private static String pct(double v) {
        return num(Math.round(v * 100)) + "%";
    }

    private static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    static String clock(long seconds) {
        return (seconds / 60) + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
    }

    // ------------------------------------------------------------------ activate / clear

    /** Replaces the player's buff with this meal. */
    void activate(Player p, MealDef d, double quality) {
        double oldMax = maxHealth(p);
        Active old = active.remove(p.getUniqueId());
        if (old != null) removeEffects(p);
        Map<String, Double> amounts = new LinkedHashMap<>();
        Map<String, Double> caps = module.meals().settings.caps;
        for (MealDef.Buff b : d.buffs) {
            double cap = caps.getOrDefault(b.type, Double.MAX_VALUE);
            amounts.merge(b.type, Math.min(b.amount, cap), Math::max);
        }
        long now = System.currentTimeMillis();
        Active a = new Active(d, quality, now + module.meals().duration(d, quality) * 1000L, amounts);
        a.showUntil = now + 5000;
        active.put(p.getUniqueId(), a);
        save(p, a);
        applyEffects(p, a);
        double gained = maxHealth(p) - oldMax;
        if (gained > 0) p.setHealth(Math.min(maxHealth(p), p.getHealth() + gained));
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1.2, 0), 8, 0.4, 0.4, 0.4, 0);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.7f, 1.1f);
        showStatus(p, a);
    }

    /** Ends the buff early (death, command). */
    void clear(Player p, boolean message) {
        Active a = active.remove(p.getUniqueId());
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        pdc.remove(BUFF);
        pdc.remove(QUALITY);
        pdc.remove(UNTIL);
        if (a == null) return;
        removeEffects(p);
        if (message) {
            p.sendActionBar(Component.text(a.def.name + " has worn off.", NamedTextColor.GRAY));
            p.playSound(p.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 0.3f, 1.6f);
        }
    }

    private static void save(Player p, Active a) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        pdc.set(BUFF, PersistentDataType.STRING, a.def.id);
        pdc.set(QUALITY, PersistentDataType.DOUBLE, a.quality);
        pdc.set(UNTIL, PersistentDataType.LONG, a.until);
    }

    /** Restores a buff from the player's PDC on join (an offline player's buff does not run down). */
    void load(Player p) {
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        String id = pdc.get(BUFF, PersistentDataType.STRING);
        Long until = pdc.get(UNTIL, PersistentDataType.LONG);
        removeEffects(p);
        if (id == null || until == null) return;
        MealDef d = module.meals().byId.get(id);
        long now = System.currentTimeMillis();
        long end = until < 0 ? now - until : until;
        if (d == null || end <= now) {
            pdc.remove(BUFF);
            pdc.remove(QUALITY);
            pdc.remove(UNTIL);
            return;
        }
        Map<String, Double> amounts = new LinkedHashMap<>();
        Map<String, Double> caps = module.meals().settings.caps;
        for (MealDef.Buff b : d.buffs) {
            amounts.merge(b.type, Math.min(b.amount, caps.getOrDefault(b.type, Double.MAX_VALUE)), Math::max);
        }
        Active a = new Active(d, pdc.getOrDefault(QUALITY, PersistentDataType.DOUBLE, 0.0), end, amounts);
        a.showUntil = now + 4000;
        active.put(p.getUniqueId(), a);
        pdc.set(UNTIL, PersistentDataType.LONG, end);
        applyEffects(p, a);
    }

    /** Pauses the buff while the player is offline and removes its live effects. */
    void unload(Player p) {
        lastHurt.remove(p.getUniqueId());
        Active a = active.remove(p.getUniqueId());
        if (a == null) return;
        long left = Math.max(1, a.until - System.currentTimeMillis());
        p.getPersistentDataContainer().set(UNTIL, PersistentDataType.LONG, -left);
        removeEffects(p);
    }

    /** Plugin shutdown / code reload: drop live effects but keep the saved buffs. */
    void shutdown() {
        for (UUID id : active.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) removeEffects(p);
        }
        active.clear();
        lastHurt.clear();
        oreGlow.clearAll();
    }

    void hurt(Player p) {
        if (active.containsKey(p.getUniqueId())) lastHurt.put(p.getUniqueId(), System.currentTimeMillis());
    }

    // ------------------------------------------------------------------ continuous effects

    void tick() {
        if (active.isEmpty()) return;
        tickCount++;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Active>> it = active.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Active> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            Active a = e.getValue();
            if (p == null || !p.isOnline()) {
                it.remove();
                continue;
            }
            if (now >= a.until) {
                it.remove();
                PersistentDataContainer pdc = p.getPersistentDataContainer();
                pdc.remove(BUFF);
                pdc.remove(QUALITY);
                pdc.remove(UNTIL);
                removeEffects(p);
                ActionBar.message(p, Component.text(a.def.name + " has worn off.", NamedTextColor.GRAY));
                p.playSound(p.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 0.3f, 1.6f);
                continue;
            }
            applyEffects(p, a);
            regen(p, a, now);
            Double glow = a.amounts.get("ore_glow");
            if (glow != null && tickCount % ORE_SCAN_EVERY == 0) oreGlow.update(p, (int) Math.round(glow));
            long left = (a.until - now) / 1000;
            if (now < a.showUntil) showStatus(p, a);
            else if (left <= 30 && !a.warned) {
                a.warned = true;
                ActionBar.message(p, Component.text(a.def.name + " fades in " + left + "s", NamedTextColor.GOLD));
            }
        }
    }

    private void regen(Player p, Active a, long now) {
        Double rate = a.amounts.get("regen");
        if (rate == null || p.isDead()) return;
        double max = maxHealth(p);
        if (p.getHealth() >= max || now - lastHurt.getOrDefault(p.getUniqueId(), 0L) < OUT_OF_COMBAT_MS) return;
        p.setHealth(Math.min(max, p.getHealth() + rate));
        if (tickCount % 2 == 0) p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2.1, 0), 1, 0.2, 0.1, 0.2, 0);
    }

    private void applyEffects(Player p, Active a) {
        for (AttrBuff ab : ATTRS) {
            Double v = a.amounts.get(ab.type());
            setModifier(p, ab, v == null ? 0 : v);
        }
        if (a.amounts.containsKey("water_breathing")) potion(p, PotionEffectType.WATER_BREATHING, 0);
        if (a.amounts.containsKey("fire_immunity")) potion(p, PotionEffectType.FIRE_RESISTANCE, 0);
        if (a.amounts.containsKey("night_vision")) potion(p, PotionEffectType.NIGHT_VISION, 0);
        Double haste = a.amounts.get("haste");
        if (haste != null) potion(p, PotionEffectType.HASTE, (int) Math.round(haste));
    }

    private static void setModifier(Player p, AttrBuff ab, double amount) {
        AttributeInstance inst = p.getAttribute(ab.attribute());
        if (inst == null) return;
        NamespacedKey key = Keys.key("meal_" + ab.type());
        AttributeModifier cur = inst.getModifier(key);
        if (amount == 0) {
            if (cur != null) inst.removeModifier(key);
            return;
        }
        if (cur != null && cur.getAmount() == amount) return;
        if (cur != null) inst.removeModifier(key);
        inst.addTransientModifier(new AttributeModifier(key, amount, ab.op()));
    }

    /** Meal potion effects are ambient, without particles or icon: that is how they are told apart from real ones. */
    private static void potion(Player p, PotionEffectType type, int amplifier) {
        PotionEffect cur = p.getPotionEffect(type);
        if (cur != null && cur.getAmplifier() >= amplifier && cur.getDuration() > POTION_REFRESH_BELOW) return;
        if (cur != null && cur.getAmplifier() > amplifier) return;
        p.addPotionEffect(new PotionEffect(type, POTION_TICKS, amplifier, true, false, false));
    }

    private void removeEffects(Player p) {
        for (AttrBuff ab : ATTRS) {
            AttributeInstance inst = p.getAttribute(ab.attribute());
            if (inst != null && inst.getModifier(Keys.key("meal_" + ab.type())) != null) inst.removeModifier(Keys.key("meal_" + ab.type()));
        }
        for (PotionEffectType t : List.of(PotionEffectType.WATER_BREATHING, PotionEffectType.FIRE_RESISTANCE,
                PotionEffectType.NIGHT_VISION, PotionEffectType.HASTE)) {
            PotionEffect cur = p.getPotionEffect(t);
            if (cur != null && cur.isAmbient() && !cur.hasIcon() && !cur.hasParticles()) p.removePotionEffect(t);
        }
        oreGlow.clear(p);
        double max = maxHealth(p);
        if (p.getHealth() > max) p.setHealth(max);
    }

    private static double maxHealth(Player p) {
        AttributeInstance inst = p.getAttribute(Attribute.MAX_HEALTH);
        return inst == null ? 20 : inst.getValue();
    }

    // ------------------------------------------------------------------ status

    /** Action bar line: meal name, time left and the first buffs. */
    void showStatus(Player p, Active a) {
        long left = Math.max(0, (a.until - System.currentTimeMillis()) / 1000);
        TextColor color = Meals.color(a.def.rarity);
        Component line = Component.text(a.def.name, color).append(Component.text("  " + clock(left), NamedTextColor.WHITE));
        int shown = 0;
        for (Map.Entry<String, Double> e : a.amounts.entrySet()) {
            if (shown++ == 2) break;
            line = line.append(Component.text("  " + describe(e.getKey(), e.getValue()), NamedTextColor.GREEN));
        }
        ActionBar.message(p, line, 20);
    }
}
