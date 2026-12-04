package dk.ondskabensherre.eventyr.trophy;

import java.util.Locale;

/**
 * One record board of the Hall. {@code kind} says how a new value combines with the stored one; {@code weekly} names
 * the cosmetic title the week's #1 wears for the following week (null = no weekly crown, e.g. the deaths joke).
 */
enum Cat {
    BOSS_KILLS("bosses_killed", "Most Bosses Slain", Ledger.Kind.SUM, "Bossbane of the Week", "#E8B04A"),
    WB_KILLS("worldbosses", "Most World Bosses", Ledger.Kind.SUM, "Skybreaker of the Week", "#7FC8FF"),
    WB_DAMAGE("wb_damage", "World Boss: Most Damage in One Fight", Ledger.Kind.MAX, "Heaviest Hand of the Week", "#FF7A4A"),
    HYDRA_KILLS("hydra_kills", "Hydra Slayers", Ledger.Kind.SUM, "Hydra's Bane of the Week", "#B48CFF"),
    HYDRA_TIME("hydra_time", "Fastest Hydra", Ledger.Kind.MIN, null, "#B48CFF"),
    GODS("gods_cleared", "Pantheon: Gods Defeated", Ledger.Kind.SUM, null, "#FFE08A"),
    LAST_PLAYER("last_player", "The Last Player", Ledger.Kind.MIN, null, "#FFFFFF"),
    COLOSSEUM("colosseum", "Colosseum: Best Wave", Ledger.Kind.MAX, "Gladiator of the Week", "#E05A4F"),
    DUEL_POINTS("duel_points", "Duel Ladder", Ledger.Kind.SUM, null, "#D8D8E8"),
    DUEL_WINS("duel_wins", "Duel Wins", Ledger.Kind.SUM, "Duelist of the Week", "#D8D8E8"),
    FISH_BIG("fish_big", "Biggest Catch", Ledger.Kind.MAX, "Angler of the Week", "#5FD3C8"),
    FISH_COUNT("fish_count", "Most Fish Caught", Ledger.Kind.SUM, "Net-Caster of the Week", "#5FD3C8"),
    FLIGHT("flight", "Longest Flight", Ledger.Kind.MAX, "Windrider of the Week", "#BFF5FF"),
    DEEPEST("deepest", "Deepest Mine", Ledger.Kind.MIN, null, "#9A8F86"),
    BLOCKS("blocks_mined", "Most Blocks Mined", Ledger.Kind.SUM, "Delver of the Week", "#C9A26B"),
    MOBS("mob_kills", "Most Monsters Slain", Ledger.Kind.SUM, "Monster Hunter of the Week", "#D45A5A"),
    SHADOWS("shadows", "Most Shadows Captured", Ledger.Kind.SUM, "Shadow Monarch of the Week", "#8C6BFF"),
    PLAYTIME("playtime", "Time in the Realm", Ledger.Kind.MAX, null, "#E6D9B8"),
    DEATHS("deaths", "Most Deaths", Ledger.Kind.SUM, null, "#9B9B9B"),
    FIRSTS("boss_firsts", "First Kills", Ledger.Kind.SUM, null, "#FFD34D");

    final String id;
    final String label;
    final Ledger.Kind kind;
    final String weekly;
    final String color;

    Cat(String id, String label, Ledger.Kind kind, String weekly, String color) {
        this.id = id;
        this.label = label;
        this.kind = kind;
        this.weekly = weekly;
        this.color = color;
    }

    String titleId() {
        return "week_" + id;
    }

    /** The number as a reader sees it on a board. */
    String format(double v) {
        return switch (this) {
            case WB_DAMAGE -> String.format(Locale.ROOT, "%,.0f dmg", v);
            case HYDRA_TIME -> time(v);
            case LAST_PLAYER -> "";
            case COLOSSEUM -> "wave " + (long) v;
            case DUEL_POINTS -> (long) v + " pts";
            case FISH_BIG -> String.format(Locale.ROOT, "%,.1f kg", v);
            case FLIGHT -> String.format(Locale.ROOT, "%,.0f blocks", v);
            case DEEPEST -> "Y " + (long) v;
            case PLAYTIME -> String.format(Locale.ROOT, "%,.1f h", v);
            default -> String.format(Locale.ROOT, "%,d", (long) v);
        };
    }

    static String time(double seconds) {
        long s = Math.round(seconds);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    static Cat byId(String id) {
        for (Cat c : values()) if (c.id.equals(id)) return c;
        return null;
    }
}
