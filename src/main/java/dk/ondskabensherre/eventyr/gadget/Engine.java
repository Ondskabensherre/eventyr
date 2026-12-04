package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Engine heat of drills and chainsaws (0-100 per player and item). Work adds heat, it cools by the item's
 * cool_per_second, and at 100 the engine jams for jam_ticks: steam, a hiss, Mining Fatigue for drills, no bore or
 * grind until it has cooled. A heat gauge is shown on the action bar while the item is held and warm. One timer runs
 * only while some engine is warm.
 */
final class Engine {
    private Engine() {}

    private static final class Heat {
        double heat;
        long at;
        long jamUntil;
        int jamTicks;
        double cool;
        String name;
        boolean warned;
    }

    private static final Map<UUID, Map<String, Heat>> HEAT = new HashMap<>();
    private static boolean ticking;

    private static Heat state(Player p, String item, boolean create) {
        Map<String, Heat> m = create ? HEAT.computeIfAbsent(p.getUniqueId(), u -> new HashMap<>()) : HEAT.get(p.getUniqueId());
        if (m == null) return null;
        return create ? m.computeIfAbsent(item, k -> new Heat()) : m.get(item);
    }

    private static double cooled(Heat h, long now) {
        if (now < h.jamUntil) return 100.0 * (h.jamUntil - now) / Math.max(1, h.jamTicks);
        return Math.max(0, h.heat - h.cool * (now - h.at) / 20.0);
    }

    /** Current heat 0..100. */
    static double get(Player p, String item) {
        Heat h = state(p, item, false);
        return h == null ? 0 : cooled(h, GFx.now());
    }

    /** Ticks the engine stays jammed (0 = running). */
    static long jammed(Player p, String item) {
        Heat h = state(p, item, false);
        return h == null ? 0 : Math.max(0, h.jamUntil - GFx.now());
    }

    /**
     * Adds work heat. Returns true if this jammed the engine (effects are played here).
     * @param drill drills also get Mining Fatigue while jammed
     */
    static boolean add(Player p, String item, double amount, double coolPerSecond, int jamTicks, boolean drill) {
        long now = GFx.now();
        Heat h = state(p, item, true);
        if (now < h.jamUntil) return false;
        h.heat = Math.min(100, cooled(h, now) + amount);
        h.at = now;
        h.cool = Math.max(1, coolPerSecond);
        h.jamTicks = Math.max(10, jamTicks);
        if (h.name == null) {
            var def = ItemModule.defOf(p.getInventory().getItemInMainHand());
            h.name = def != null ? def.name : "Engine";
        }
        start();
        if (h.heat >= 80 && !h.warned) {
            h.warned = true;
            GFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.8f);
            GFx.later(3, () -> GFx.sound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 1.8f));
        }
        if (h.heat < 70) h.warned = false;
        if (h.heat < 100) return false;
        h.jamUntil = now + h.jamTicks;
        h.heat = 35;          // what is left once the jam has cleared
        h.at = h.jamUntil;
        h.warned = false;
        jamFx(p, drill, h.jamTicks);
        return true;
    }

    /** Dumps all heat (vents, lance). */
    static void dump(Player p, String item) {
        Heat h = state(p, item, false);
        if (h == null) return;
        h.heat = 0;
        h.at = GFx.now();
    }

    private static void jamFx(Player p, boolean drill, int ticks) {
        Location at = GFx.hand(p, 0.7);
        GFx.sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 1f, 0.6f);
        GFx.sound(at, Sound.BLOCK_PISTON_CONTRACT, 0.8f, 0.5f);
        GFx.sound(at, Sound.ENTITY_ITEM_BREAK, 0.5f, 0.6f);
        at.getWorld().spawnParticle(Particle.CLOUD, at, 26, 0.25, 0.25, 0.25, 0.08);
        at.getWorld().spawnParticle(Particle.LARGE_SMOKE, at, 10, 0.2, 0.2, 0.2, 0.03);
        GFx.dust(at, Color.fromRGB(0xFF5A1E), 1.2f, 8, 0.2);
        if (drill) GFx.effect(p, PotionEffectType.MINING_FATIGUE, ticks, 1);
        GFx.bar(p, "OVERHEATED! The engine jammed (" + GFx.secs(ticks) + ")", 0xFF5A3A);
        // steam keeps leaking while it is jammed
        GFx.loop(5, 5, i -> {
            if (!p.isOnline() || i * 5 >= ticks) return false;
            Location l = GFx.hand(p, 0.6);
            l.getWorld().spawnParticle(Particle.CLOUD, l, 3, 0.1, 0.1, 0.1, 0.03);
            if (i % 3 == 0) GFx.sound(l, Sound.BLOCK_FIRE_EXTINGUISH, 0.25f, 1.4f);
            return true;
        }, null);
    }

    // ------------------------------------------------------------------ gauge

    private static void start() {
        if (ticking) return;
        ticking = true;
        GFx.loop(2, 4, i -> {
            long now = GFx.now();
            for (Iterator<Map.Entry<UUID, Map<String, Heat>>> it = HEAT.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, Map<String, Heat>> en = it.next();
                en.getValue().values().removeIf(h -> now >= h.jamUntil && cooled(h, now) <= 0);
                if (en.getValue().isEmpty()) { it.remove(); continue; }
                Player p = Bukkit.getPlayer(en.getKey());
                if (p == null) { it.remove(); continue; }
                String held = ItemModule.idOf(p.getInventory().getItemInMainHand());
                Heat h = held == null ? null : en.getValue().get(held);
                if (h == null) continue;
                ActionBar.hud(p, gauge(h, now));
                double v = cooled(h, now);
                if (v > 60 && now >= h.jamUntil) {             // running hot: the housing smokes and ticks
                    Location l = GFx.hand(p, 0.5);
                    l.getWorld().spawnParticle(v > 85 ? Particle.LARGE_SMOKE : Particle.SMOKE, l, 1, 0.05, 0.05, 0.05, 0.02);
                    if (i % 3 == 0) GFx.sound(l, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 0.4f, 1.2f);
                }
            }
            return !HEAT.isEmpty();
        }, () -> ticking = false);
    }

    private static Component gauge(Heat h, long now) {
        double v = cooled(h, now);
        boolean jam = now < h.jamUntil;
        int seg = 20, full = (int) Math.round(v / 100 * seg);
        TextComponent.Builder b = Component.text();
        b.append(Component.text("⚙ " + h.name + "  ", TextColor.color(0xC8C8C8)));
        for (int i = 0; i < seg; i++) {
            int rgb = i >= full ? 0x3A3A3A : i < 10 ? 0x6BD66B : i < 16 ? 0xFFC93A : 0xFF4A2A;
            if (jam && i < full) rgb = 0xA0A0A0;
            b.append(Component.text("|", TextColor.color(rgb)));
        }
        if (jam) b.append(Component.text("  JAMMED " + GFx.secs(h.jamUntil - now), TextColor.color(0xFF5A3A)));
        else b.append(Component.text("  " + (int) Math.round(v) + "°", TextColor.color(v >= 80 ? 0xFF5A3A : 0xC8C8C8)));
        return b.build();
    }

    static void shutdown() {
        HEAT.clear();
        ticking = false;
    }

    static void forget(UUID id) {
        HEAT.remove(id);
    }
}
