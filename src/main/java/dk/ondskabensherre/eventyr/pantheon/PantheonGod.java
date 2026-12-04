package dk.ondskabensherre.eventyr.pantheon;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.World;

public enum PantheonGod {
   HEL("Hel", -128, -365, 99, PantheonBalance.HEL, 22.0, 9360838, "frostbound_sickle", "sickle", "Half a Heart", "The Borrowed Dead", "Two Queens", "The Last Funeral"),
   THOR(
      "Thor",
      0,
      -410,
      99,
      PantheonBalance.THOR,
      26.0,
      12181503,
      "fallen_mjolnir",
      "hammer",
      "The Bound Thunder",
      "Black Bifrost",
      "The Hammer Remembers",
      "Last Storm of Asgard"
   ),
   POSEIDON(
      "Poseidon", 455, -52, 99, PantheonBalance.POSEIDON, 28.0, 6479817, "drowned_trident", "spear", "The Drowned King", "Spring Tide", "The Abyss Answers", "The Last Shore"
   ),
   ANUBIS("Anubis", 212, 284, 99, PantheonBalance.ANUBIS, 30.0, 14925161, "judgement_crook", "staff", "The Feather", "The Heavy Heart", "The Devourer", "A Balanced Soul"),
   ZEUS(
      "Zeus",
      352,
      -112,
      133,
      PantheonBalance.ZEUS,
      30.0,
      14398975,
      "fallen_skybolt",
      "spear",
      "Crown of the Broken Sky",
      "The Eagle's Judgement",
      "King Above the Ruins",
      "No Heaven Remains"
   ),
   RA("Ra", 279, 396, 99, PantheonBalance.RA, PantheonBalance.RA_DAMAGE, 16767370, "dying_sun_scepter", "staff", "The First Ray", "Long Shadows", "The Dying Sun", "Dawn from Ash"),
   STEVE("Steve", 0, 0, 98, PantheonBalance.STEVE, PantheonBalance.STEVE_DAMAGE, 16777215, "ordinary_pickaxe", "pickaxe", "Just Steve", "Something Is Wrong", "Absolutely Feral", "The Last Player");

   public final String display;
   public final String weapon;
   public final String type;
   public final int x;
   public final int z;
   public final int y;
   public final int color;
   public final double hp;
   public final double damage;
   public final String[] phases;

   private PantheonGod(String display, int x, int z, int y, double hp, double damage, int color, String weapon, String type, String... phases) {
      this.display = display;
      this.x = x;
      this.z = z;
      this.y = y;
      this.hp = hp;
      this.damage = damage;
      this.color = color;
      this.weapon = weapon;
      this.type = type;
      this.phases = phases;
   }

   public String id() {
      return this.name().toLowerCase(Locale.ROOT);
   }

   public Location home(World w) {
      return new Location(w, this.x + 0.5, this.y, this.z + 0.5);
   }

   public static PantheonGod find(String id) {
      try {
         return valueOf(id.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var2) {
         return null;
      }
   }

   public static List<String> ids() {
      return Arrays.stream(values()).map(PantheonGod::id).toList();
   }
}
