package dk.ondskabensherre.eventyr.pantheon;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** /pantheon journal [god]: the player's guide book (ladder, mechanics, rewards). */
final class PantheonJournal {
   private PantheonJournal() {
   }

   static void open(Player p, String id) {
      if (!PantheonModule.visible(p)) {
         return;
      }

      Set<String> done = PantheonProgress.cleared(p);
      List<Component> pages = new ArrayList<>();
      StringBuilder ladder = new StringBuilder();
      for (PantheonGod g : PantheonGod.values()) {
         ladder.append(done.contains(g.id()) ? "[x] " : "[ ] ").append(g.display).append('\n');
      }

      pages.add(
         Component.text(
            "THE HALL OF ALL GODS\n\nWeakest to strongest. Each god wakes only after the one before it.\n\n"
               + ladder
               + "\n/pantheon info"
         )
      );
      pages.add(
         Component.text(
            "THE WAY IN\n\nDefeat the Void Hydra for a Shard of the Sealed Gate. Stand at the End fountain and right-click its bedrock with the shard.\n\nThe shard is spent once; after that /pantheon enter at the fountain opens the way."
         )
      );
      pages.add(
         Component.text(
            "IN THE HALL\n\n/pantheon road <god> - walk to an arena you have unlocked\n/pantheon challenge - wake that god\n/pantheon leave - go home\n\nOne god wakes at a time. Dying sends you home; your items stay."
         )
      );

      for (PantheonGod g : PantheonGod.values()) {
         if (id == null || g.id().equalsIgnoreCase(id)) {
            String mechanic = switch (g) {
               case HEL -> "Living half: light/storm/fire. Dead half: shadow/frost. Other weapons still hurt. Cross out of the warned half. Your recent death can rise as a soul.";
               case THOR -> "Leave the hammer circle; sidestep Bifrost; jump the low ring. The white roof circle is a separate strike. Diagonal gaps escape Ragnarok.";
               case POSEIDON -> "Four seconds before flood: climb a turquoise platform. Whirlpools stay where they first appear. Sidestep the trident; leave the retreating ring.";
               case ANUBIS -> "Heart marks add weight. Stand at either white feather to cleanse it. Three marks at a weighing summon a targetable Devourer, then clear your weight.";
               case ZEUS -> "Stand between three lightning lanes; use the ring's center and cross's diagonal gaps. Leave gold eagle dive circles. Only outer scenery collapses.";
               case RA -> "As sunlight fades, shadows rise. Right-click low gold sun pillars for 30 seconds of light. Escape the collapsing core, then punish his long recovery.";
               case STEVE -> "Plain Steve. His feral pool is exactly ten times Ra's and his punches deal ten times Ra's raw damage. Every attack still has a fixed warning and a way out.";
            };
            pages.add(Component.text(g.display.toUpperCase(Locale.ROOT) + (done.contains(g.id()) ? " [cleared]" : "") + "\n\n" + mechanic));
            pages.add(
               Component.text(
                  g.display
                     + " - REWARDS\n\nEvery clear: 8-12 Godmetal (T9 Armor Forge) for each fighter with at least 3% of the damage.\n\nSignature, 8%: "
                     + g.weapon.replace('_', ' ')
                     + "."
                     + (g == PantheonGod.THOR || g == PantheonGod.ZEUS ? "" : "\nLaurel keepsake, 12%.")
                     + "\n\nSolo base: "
                     + (int)g.hp
                     + " HP; +50% per extra fighter who hits."
               )
            );
         }
      }

      pages.add(
         Component.text(
            "CLOSED ROADS\n\nTakamagahara and the Fifth Sun are still sealed. Susanoo, Amaterasu, Quetzalcoatl and the road creatures are not awake yet."
         )
      );
      p.openBook(Book.book(Component.text("The Pantheon"), Component.text("Hall Archivist"), pages));
   }
}
