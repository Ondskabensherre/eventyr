package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/**
 * One player's bounties, stored as JSON in the player's PDC (eventyr:bounties). Plain data: it survives code and
 * content reloads and travels with the player file.
 */
final class BountyState {

    static final NamespacedKey KEY = Keys.key("bounties");
    private static final Gson GSON = new Gson();

    /** The daily key (date after the reset hour) and the weekly key (date the week started). */
    String day;
    String week;
    /** Biome of the board the player read last: the next day's set is drawn for it. */
    String region;
    List<Bounty> daily = new ArrayList<>();
    Bounty weekly;
    int rerolls;
    /** The "all of today's bounties" bonus was paid. */
    boolean bonus;

    /** One task. {@code type}: kill, fish, explore, boss, cook, mine. */
    static final class Bounty {
        String type;
        /** kill: mob id; fish: species id, "any" or "rarity:&lt;r&gt;"; mine: ore id; others: "any". */
        String target;
        String label;
        int need;
        int have;
        /** 0 easy, 1 medium, 2 hard: picks the reward row. */
        int diff;
        /** Reward multiplier (boss bounties pay double). */
        double mult = 1;
        boolean claimed;

        boolean done() {
            return have >= need;
        }
    }

    static BountyState read(Player p) {
        String raw = p.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
        if (raw == null || raw.isEmpty()) return null;
        try {
            BountyState s = GSON.fromJson(raw, BountyState.class);
            if (s != null && s.daily == null) s.daily = new ArrayList<>();
            return s;
        } catch (RuntimeException e) {
            return null;                         // a broken entry starts fresh at the next board
        }
    }

    void write(Player p) {
        p.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, GSON.toJson(this));
    }
}
