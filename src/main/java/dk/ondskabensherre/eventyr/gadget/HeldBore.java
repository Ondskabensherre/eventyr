package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Task 66: hold right-click with any drill to bore. Drills carry a never-ending "use" (consumable, no animation, see
 * ItemModule), so the client keeps the item in use while the button is held and the server reads
 * {@link Player#isHandRaised()}. The motor spins up (rising whine, exhaust smoke), then the bit grinds the block in
 * the crosshair with crack progress, sparks, dust and grinding sounds, at the drill's mining speed (+ Efficiency)
 * times a held-bore bonus. Each finished block is broken with {@link Player#breakBlock}: protection plugins, the
 * Colosseum, drops, fortune, durability and the drill's own on_break abilities (area_mine, vein_mine, auto_smelt,
 * the gadget bores) all apply exactly as for a normal swing, so a tier-5 drill bores a 3x3 tunnel as you walk it in.
 * Tile entities (chests, furnaces, spawners), unbreakable blocks and non-drill blocks (wood, wool, glass) are never
 * cut. Engine heat rises per block and jams at 100 like the gadget drills; drops of a held bore go straight into the
 * inventory (see {@link GadgetModule#onDrops}). A foe in the crosshair gets ground instead.
 */
final class HeldBore {
    private HeldBore() {}

    private static final class Session {
        final String item;
        final int tier;
        Block target;
        double progress;
        boolean tile;
        int idle;
        long lastPress;

        Session(String item, int tier) { this.item = item; this.tier = tier; }
    }

    private static final Map<UUID, Session> RUN = new HashMap<>();

    static boolean active(Player p) {
        return RUN.containsKey(p.getUniqueId());
    }

    /** First right-click with a drill: start the motor (repeat clicks while it runs are ignored). */
    static void start(Player p, ItemDef def) {
        Session cur = RUN.get(p.getUniqueId());
        if (cur != null) {
            cur.lastPress = GFx.now();       // repeat use packets (an item without the use component, aimed at a block)
            return;
        }
        long jam = Engine.jammed(p, def.id);
        if (jam > 0) {
            GFx.bar(p, "Jammed: let it cool · " + GFx.secs(jam), 0xFF8A5A);
            return;
        }
        Session s = new Session(def.id, Math.max(1, def.tier));
        s.lastPress = GFx.now();
        RUN.put(p.getUniqueId(), s);
        int spin = Math.max(5, 14 - s.tier);
        double speed = speed(p, def);
        double heatPer = Math.max(1.5, 6.0 - s.tier * 0.45);
        GFx.sound(p.getLocation(), Sound.BLOCK_PISTON_EXTEND, 0.6f, 0.6f);
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead() || !GFx.holds(p, s.item) || RUN.get(p.getUniqueId()) != s) return false;
            boolean held = p.isHandRaised() && p.getActiveItemHand() == EquipmentSlot.HAND;
            if (t > 3 && !held && GFx.now() - s.lastPress > Saws.HOLD_GAP) return false;
            if (Engine.jammed(p, s.item) > 0) return false;
            Location exhaust = GFx.hand(p, 0.15).add(0, 0.25, 0);
            if (t < spin) {                                     // spin-up: the motor catches and climbs
                if (t % 2 == 0) GFx.sound(exhaust, Sound.UI_STONECUTTER_TAKE_RESULT, 0.45f, 0.5f + 1.0f * t / spin);
                if (t % 3 == 0) GFx.p(exhaust, Particle.SMOKE, 2, 0.04, 0.02);
                if (t == spin - 1) GFx.sound(exhaust, Sound.BLOCK_PISTON_CONTRACT, 0.4f, 1.6f);
                return true;
            }
            double heat = Engine.get(p, s.item);
            if (t % 5 == 0) GFx.sound(exhaust, Sound.UI_STONECUTTER_TAKE_RESULT, 0.3f, 1.3f + (float) (heat * 0.004));
            if (t % 4 == 0) GFx.p(exhaust, heat > 70 ? Particle.LARGE_SMOKE : Particle.SMOKE, 1, 0.03, 0.02);
            RayTraceResult r = p.rayTraceBlocks(4.5, FluidCollisionMode.NEVER);
            Block b = r == null ? null : r.getHitBlock();
            if (b == null || r.getHitPosition() == null) {
                clear(p, s);
                grindMob(p, s, t);
                return true;
            }
            if (!b.equals(s.target)) {
                clear(p, s);
                s.target = b;
                s.tile = b.getState() instanceof TileState;
            }
            ItemStack tool = p.getInventory().getItemInMainHand();
            Material m = b.getType();
            float hard = m.getHardness();
            if (s.tile || hard < 0 || !Drills.diggable(m) || !b.isPreferredTool(tool)) {
                if (++s.idle % 20 == 1) {
                    GFx.bar(p, "The bit skids off " + m.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '), 0xC8C8C8);
                    GFx.sound(r.getHitPosition().toLocation(b.getWorld()), Sound.BLOCK_ANVIL_LAND, 0.25f, 1.8f);
                }
                return true;
            }
            s.idle = 0;
            Location hit = r.getHitPosition().toLocation(b.getWorld());
            Vector back = p.getEyeLocation().getDirection().multiply(-0.08);
            hit.add(back);
            s.progress += speed / (Math.max(0.3, hard) * 30.0);
            p.sendBlockDamage(b.getLocation(), (float) Math.min(0.99, s.progress), p);
            if (t % 2 == 0) {                                   // contact: sparks, chips of the block, grinding
                hit.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, hit, 3, 0.12, 0.12, 0.12, 0.18);
                hit.getWorld().spawnParticle(Particle.BLOCK, hit, 4, 0.15, 0.15, 0.15, 0, b.getBlockData());
                if (heat > 55) GFx.dust(hit, Color.fromRGB(0xFF7A2A), 0.7f, 1, 0.1);
            }
            if (t % 3 == 0) {
                GFx.sound(hit, Sound.BLOCK_GRINDSTONE_USE, 0.45f, 0.9f + (float) (heat * 0.006));
                GFx.sound(hit, b.getBlockSoundGroup().getHitSound(), 0.6f, 0.8f);
            }
            if (s.progress < 1.0) return true;
            clear(p, s);
            hit.getWorld().spawnParticle(Particle.CRIT, hit, 6, 0.2, 0.2, 0.2, 0.3);
            GFx.sound(hit, b.getBlockSoundGroup().getBreakSound(), 0.9f, 0.85f);
            p.breakBlock(b);                                    // protections, drops, abilities, durability
            if (!Kit.DRILLS.containsKey(s.item)) {             // gadget drills heat themselves in Drills.bore
                Engine.add(p, s.item, heatPer, 12, 80, true);
            }
            return true;
        }, () -> {
            if (RUN.get(p.getUniqueId()) == s) RUN.remove(p.getUniqueId());
            if (!p.isOnline()) return;
            clear(p, s);
            Location l = GFx.hand(p, 0.5);
            GFx.sound(l, Sound.BLOCK_PISTON_CONTRACT, 0.5f, 0.7f);
            GFx.sound(l, Sound.BLOCK_FIRE_EXTINGUISH, 0.2f, 1.6f);
            l.getWorld().spawnParticle(Particle.SMOKE, l, 6, 0.1, 0.1, 0.1, 0.03);
        });
    }

    /** Mining speed of the drill in hand: its mining_speed stat, plus vanilla Efficiency, times the held bonus. */
    private static double speed(Player p, ItemDef def) {
        double base = def.stat("mining_speed", 4.0 + def.tier);
        int eff = p.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.EFFICIENCY);
        if (eff > 0) base += eff * eff + 1;
        return base * 1.35;
    }

    private static void grindMob(Player p, Session s, int t) {
        if (t % 6 != 0) return;
        LivingEntity e = Targets.looking(p, 3.5);
        if (e == null || !GFx.foe(p, e)) return;
        Damage.deal(p, e, 1.5 + s.tier * 0.5);
        Location c = e.getLocation().add(0, e.getHeight() * 0.55, 0);
        c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, 5, 0.2, 0.25, 0.2, 0.25);
        c.getWorld().spawnParticle(Particle.CRIT, c, 4, 0.2, 0.25, 0.2, 0.3);
        GFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 0.6f, 1.4f);
        Engine.add(p, s.item, 2, 12, 80, true);
    }

    private static void clear(Player p, Session s) {
        if (s.target != null) {
            p.sendBlockDamage(s.target.getLocation(), 0f, p);
            s.target = null;
        }
        s.progress = 0;
    }

    static void shutdown() {
        RUN.clear();
    }

    static void forget(Player p) {
        Session s = RUN.remove(p.getUniqueId());
        if (s != null && p.isOnline()) clear(p, s);
    }
}
