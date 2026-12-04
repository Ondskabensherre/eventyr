package dk.ondskabensherre.eventyr.pantheon;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.entity.Player;

/**
 * Single source for Pantheon boss pools (solo base HP before gear and party scaling).
 *
 * Sizing (2026-11-05, public opening): a post-Hydra player holds a T8 legendary/boss weapon of ~48 DPS
 * (tools/rarity_rework.power median); boss_sim's 60% uptime gives ~29 effective DPS per player.
 * Two players (pool x1.5) then need ~3.9 min for Hel up to ~6.1 min for Ra; solo needs ~5.2 to ~8.1 min.
 * The old pools (16k-27k) put a geared pair at 7-12 minutes, above the 3-6 minute target.
 * Steve stays the owner's deliberate exception: exactly ten times Ra's pool and raw damage, and on top of that he is
 * awakening-gated (SteveFight.gate, STEVE_FINAL.md): unawakened fighters deal 5% capped at 6 per hit / 20 per second
 * while he regenerates 0.025% of his pool per second, so no unawakened party can win inside the 90-minute cap.
 */
public final class PantheonBalance {
   public static final double HEL = 9000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double THOR = 10000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double POSEIDON = 11000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double ANUBIS = 12000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double ZEUS = 13000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double RA = 14000.0 * 5;   // owner 2026-11-06: x15 was set, then back to x5 after the Gjallar wolf nerf ("so they actually beatable")
   public static final double RA_DAMAGE = 32.0;
   public static final double STEVE = RA * 10.0;
   public static final double STEVE_DAMAGE = RA_DAMAGE * 10.0;

   private PantheonBalance() {
   }

   /** +50% pool per extra fighter who lands a hit (pools only grow, current HP keeps its fraction). */
   /**
    * Owner 2026-11-06 "they dont attack / it doesnt damage": god attacks required base.hasLineOfSight(player), but the
    * invisible base sits low in the arena floor, so the check failed and telegraphed attacks never landed. Gods see from
    * 3 blocks above their base; only a solid wall between that point and the player's eyes blocks the hit.
    */
   public static boolean sees(org.bukkit.entity.LivingEntity base, org.bukkit.entity.Player p) {
      if (base == null || p == null || base.getWorld() != p.getWorld()) return false;
      org.bukkit.Location from = base.getLocation().add(0, 3, 0), to = p.getEyeLocation();
      org.bukkit.util.Vector dir = to.toVector().subtract(from.toVector());
      double len = dir.length();
      if (len < 0.5) return true;
      var hit = base.getWorld().rayTraceBlocks(from, dir.normalize(), len, org.bukkit.FluidCollisionMode.NEVER, true);
      return hit == null || hit.getHitBlock() == null;
   }

   public static double party(int fighters) {
      return 1.0 + 0.5 * Math.max(0, fighters - 1);
   }

   /** Gear-aware but gentle: the first hitter's main-hand DPS moves the pool between 85% and 110%. */
   public static double gear(Player p) {
      ItemDef d = ItemModule.defOf(p.getInventory().getItemInMainHand());
      if (d == null) {
         return 0.85;
      } else {
         double dps = d.stat("damage", 28.0) * d.stat("attack_speed", 1.1);
         return Math.clamp(dps / 35.2, 0.85, 1.1);
      }
   }
}
