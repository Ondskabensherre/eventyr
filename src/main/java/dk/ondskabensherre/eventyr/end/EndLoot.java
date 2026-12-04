package dk.ondskabensherre.eventyr.end;

import com.google.gson.*;
import dk.ondskabensherre.eventyr.Eventyr;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Shared reward manifest: runtime, validator and wiki all read these exact material grants. */
final class EndLoot {
    private EndLoot(){}
    private static final class Manifest {
        static final JsonObject REWARDS = load();
        private static JsonObject load() {
            try (var in = EndLoot.class.getClassLoader().getResourceAsStream("content/end_expedition.json")) {
                if (in == null) throw new IOException("missing End expedition reward manifest");
                return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("rewards");
            } catch (IOException e) { throw new IllegalStateException("Cannot read End rewards", e); }
        }
    }
    static Map<String,Integer> rewards(String id){
        var row=Manifest.REWARDS.getAsJsonObject(id);
        Map<String,Integer> rewards=new LinkedHashMap<>();for(var e:row.entrySet())rewards.put(e.getKey(),e.getValue().getAsInt());return rewards;
    }
}
