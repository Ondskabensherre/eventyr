package dk.ondskabensherre.eventyr.mythic;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.Content;
import java.util.HashMap;
import java.util.Map;

final class Power {
   static final double VERDICT = 0.65;
   static final double SERPENTCOIL = 0.75;
   static final double ECLIPSE = 0.8;
   static final double SKYFIRE = 0.9;
   static final double STILLWATCH = 1.0;
   static final double STAR = 0.8;
   static final double HELIARCH = 0.95;
   static final double WHISPERWIND = 0.58;
   private static final Map<String, Double> FALLBACK = Map.ofEntries(
      Map.entry("astraeons_verdict", 0.65),
      Map.entry("serpentcoil_whip", 0.75),
      Map.entry("eclipse_tome", 0.8),
      Map.entry("skyfire_scepter", 0.9),
      Map.entry("stillwatch_hourglass", 1.0),
      Map.entry("collapsing_star", 0.8),
      Map.entry("heliarch_uplink", 0.95),
      Map.entry("whisperwind", 0.58),
      Map.entry("gavel_of_the_last_judge", 0.9),
      Map.entry("the_fools_deck", 0.7),
      Map.entry("world_tree_branch", 1.25),
      Map.entry("gjallar_horn_of_ending", 0.96),
      Map.entry("shadowblade_of_the_monarch", 0.55)
   );
   private static String version = "";
   private static Map<String, Double> live = Map.of();

   private Power() {
   }

   static double of(String id) {
      Content c = Eventyr.get().content();
      if (!c.version.equals(version)) {
         live = read(c);
         version = c.version;
      }

      Double v = live.get(id);
      return v != null ? v : FALLBACK.getOrDefault(id, 1.0);
   }

   private static Map<String, Double> read(Content c) {
      Map<String, Double> out = new HashMap<>();

      try {
         JsonElement raw = c.raw("mythics");
         if (raw == null || !raw.isJsonObject() || !raw.getAsJsonObject().has("mythics")) {
            return out;
         }

         for (JsonElement e : raw.getAsJsonObject().getAsJsonArray("mythics")) {
            if (e.isJsonObject()) {
               JsonObject o = e.getAsJsonObject();
               if (o.has("item") && o.has("power") && o.get("power").isJsonPrimitive()) {
                  double v = o.get("power").getAsDouble();
                  if (v > 0.0 && v < 20.0) {
                     out.put(o.get("item").getAsString(), v);
                  }
               }
            }
         }
      } catch (RuntimeException var8) {
      }

      return out;
   }
}
