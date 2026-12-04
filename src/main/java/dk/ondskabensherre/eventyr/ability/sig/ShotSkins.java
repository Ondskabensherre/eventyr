package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.util.Vector;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Element skins for the real arrows of the Exile's secret bows and crossbows (Inferno, Frostbite, Zeus' Repeater,
 * Singularity Crossbow): the vanilla arrow is hidden and an elongated glowing bolt display of the element rides it,
 * with a tracer streak and an element burst where it lands. Damage stays the arrow's own (tagged by the ability
 * module). Budget: at most {@value #MAX_LIVE} bolt displays per shooter; arrows beyond that get the streak only.
 */
final class ShotSkins implements Listener {

    private static final int MAX_LIVE = 12;
    private static final Set<String> SKINNED = Set.of("inferno_minigun_bow", "frostbite_sniper", "zeus_repeater", "singularity_crossbow");
    private static final Map<UUID, Integer> LIVE = new HashMap<>();
    private static final Map<UUID, Skin> BY_ARROW = new HashMap<>();

    /** Look of one element: bolt block, glow, tracer colours, trail particle and the landing burst. */
    record Skin(Material core, Color glow, Color streak, Color tip, Particle trail, Sound land, Sound land2, Particle burst) {}

    static Skin skin(String element) {
        return switch (element == null ? "none" : element) {
            case "fire" -> new Skin(Material.MAGMA_BLOCK, Color.fromRGB(0xFF7A1A), Color.fromRGB(0xFF5A10), Color.fromRGB(0xFFE08A),
                    Particle.FLAME, Sound.ITEM_FIRECHARGE_USE, Sound.BLOCK_FIRE_EXTINGUISH, Particle.LAVA);
            case "frost" -> new Skin(Material.BLUE_ICE, Color.fromRGB(0xBDEFFF), Color.fromRGB(0x9FE0FF), Color.WHITE,
                    Particle.SNOWFLAKE, Sound.BLOCK_GLASS_BREAK, Sound.ENTITY_PLAYER_HURT_FREEZE, Particle.ITEM_SNOWBALL);
            case "storm" -> new Skin(Material.WHITE_CONCRETE, Color.fromRGB(0x9FE8FF), Color.fromRGB(0xBFEFFF), Color.WHITE,
                    Particle.ELECTRIC_SPARK, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, Sound.BLOCK_COPPER_BULB_TURN_ON, Particle.ELECTRIC_SPARK);
            case "void" -> new Skin(Material.CRYING_OBSIDIAN, Color.fromRGB(0x9B3BFF), Color.fromRGB(0x5A1A8A), Color.fromRGB(0xD9A8FF),
                    Particle.REVERSE_PORTAL, Sound.ENTITY_ENDERMAN_TELEPORT, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, Particle.PORTAL);
            default -> new Skin(Material.QUARTZ_BLOCK, Color.WHITE, Color.fromRGB(0xE0E0E0), Color.WHITE,
                    Particle.CRIT, Sound.ENTITY_ARROW_HIT, Sound.ENTITY_ARROW_HIT, Particle.CRIT);
        };
    }

    /** A real bow/crossbow shot of a skinned weapon that its ability left in flight (e.g. on cooldown, uncharged). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        ItemDef def = ItemModule.defOf(e.getBow());
        if (def == null || !SKINNED.contains(def.id)) return;
        if (!(e.getProjectile() instanceof AbstractArrow a) || a.isDead()) return;
        dress(a, e.getEntity(), def.element, e.getForce() >= 0.95f);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onHit(ProjectileHitEvent e) {
        Skin s = BY_ARROW.get(e.getEntity().getUniqueId());
        // a non-piercing arrow is removed by the hit and bursts in its own loop; a piercing one flies on
        if (s == null || e.getHitEntity() == null || !(e.getEntity() instanceof AbstractArrow a) || a.getPierceLevel() <= 0) return;
        burst(e.getEntity().getLocation(), s, false);
    }

    /** Hides {@code a} and gives it the element bolt, streak and landing burst. */
    static void dress(AbstractArrow a, LivingEntity shooter, String element, boolean heavy) {
        Skin s = skin(element);
        a.setVisibleByDefault(false);
        BY_ARROW.put(a.getUniqueId(), s);
        UUID owner = shooter == null ? null : shooter.getUniqueId();
        boolean withCore = owner == null || LIVE.getOrDefault(owner, 0) < MAX_LIVE;
        if (withCore && owner != null) LIVE.merge(owner, 1, Integer::sum);
        BlockDisplay[] core = {null};
        Location[] prev = {null};
        float len = heavy ? 0.85f : 0.6f, thick = heavy ? 0.16f : 0.12f;
        TwoFx.loop(1, 1, t -> {
            if (!a.isValid() || a.isDead()) {
                if (prev[0] != null) burst(prev[0], s, heavy);
                return false;
            }
            Location at = a.getLocation();
            if (a.isInBlock()) {
                burst(at, s, heavy);
                if (a.getPickupStatus() == AbstractArrow.PickupStatus.ALLOWED) a.setVisibleByDefault(true);
                else a.remove();
                return false;
            }
            Vector v = a.getVelocity();
            Location look = at.clone();
            if (v.lengthSquared() > 1e-4) look.setDirection(v);
            if (withCore && core[0] == null) {
                core[0] = TwoFx.blockDisplay(at, s.core().createBlockData(), new Vector3f(thick, thick, len));
                core[0].setGlowing(true);
                core[0].setGlowColorOverride(s.glow());
            }
            if (core[0] != null && core[0].isValid()) core[0].teleport(look);
            Location from = prev[0] == null ? at.clone().subtract(v.clone().normalize().multiply(0.8)) : prev[0];
            int n = 0;
            for (double k = 0, d = from.distance(at); k <= d && n < (heavy ? 10 : 6); k += 0.5, n++) {
                Location pt = from.clone().add(at.toVector().subtract(from.toVector()).multiply(d < 1e-3 ? 0 : k / d));
                TwoFx.dust(pt, n % 3 == 0 ? s.tip() : s.streak(), heavy ? 1.1f : 0.8f, 1, 0.01);
            }
            TwoFx.p(at, s.trail(), heavy ? 2 : 1, 0.04, 0.01);
            if (element != null && element.equals("fire") && t % 2 == 0) TwoFx.p(at, Particle.SMALL_FLAME, 1, 0.05, 0.01);
            prev[0] = at;
            return t < 200;
        }, () -> {
            TwoFx.kill(core[0]);
            BY_ARROW.remove(a.getUniqueId());
            if (withCore && owner != null) LIVE.computeIfPresent(owner, (k, c) -> c <= 1 ? null : c - 1);
        });
    }

    /** Where a skinned shot lands: flash, element burst, embers / shards and a two-layer sound. */
    static void burst(Location at, Skin s, boolean heavy) {
        TwoFx.flash(at, s.glow());
        TwoFx.p(at, s.burst(), heavy ? 8 : 4, 0.15, 0.05);
        TwoFx.p(at, s.trail(), heavy ? 10 : 6, 0.2, 0.06);
        TwoFx.dust(at, s.tip(), 1.3f, heavy ? 6 : 3, 0.2);
        TwoFx.sound(at, s.land(), heavy ? 0.9f : 0.6f, 1.2f + TwoFx.rnd().nextFloat() * 0.3f);
        TwoFx.sound(at, s.land2(), 0.4f, 1.4f);
    }

    static void shutdown() {
        LIVE.clear();
        BY_ARROW.clear();
    }
}
