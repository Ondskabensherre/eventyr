package dk.ondskabensherre.eventyr.weekly;

import java.util.*;

/** The public pool. Three group and three personal goals are drawn, with no repeated activity. */
public final class Challenges {
    public enum Mode { SUM, MAX, DISTINCT }
    public record Goal(String id, String label, String metric, int target, boolean group, Mode mode) {}
    private static Goal g(String id, String label, String metric, int target, boolean group) {
        return new Goal(id, label, metric, target, group, switch (metric) {
            case "wave", "mastery" -> Mode.MAX;
            case "guardians" -> Mode.DISTINCT;
            default -> Mode.SUM;
        });
    }
    public static final List<Goal> POOL = List.of(
        g("epic_party", "Catch 5 Epic or better fish", "epic_fish", 5, true),
        g("epic_angler", "Catch 3 Epic or better fish", "epic_fish", 3, false),
        g("fishing_party", "Land 40 fish together", "fish", 40, true),
        g("fishing_solo", "Land 15 fish", "fish", 15, false),
        g("giant_party", "Land a giant together", "giant", 1, true),
        g("giant_solo", "Land a giant", "giant", 1, false),
        g("god_sprint", "Beat a Pantheon god in under 6 minutes", "fast_god", 1, true),
        g("god_solo_sprint", "Help beat a god in under 6 minutes", "fast_god", 1, false),
        g("gods_party", "Defeat 3 Pantheon gods", "god", 3, true),
        g("god_solo", "Help defeat a Pantheon god", "god", 1, false),
        g("wave20_party", "Clear Colosseum wave 20", "wave", 20, true),
        g("wave20_solo", "Clear Colosseum wave 20 yourself", "wave", 20, false),
        g("wave10_party", "Clear Colosseum wave 10", "wave", 10, true),
        g("wave10_solo", "Clear Colosseum wave 10 yourself", "wave", 10, false),
        g("guardians_party", "Kill both End landmark guardians", "guardians", 2, true),
        g("guardians_solo", "Help kill both End landmark guardians", "guardians", 2, false),
        g("games_party", "Win 5 ranked minigames together", "wins", 5, true),
        g("games_solo", "Win 3 ranked minigames", "wins", 3, false),
        g("tokens_party", "Earn 6 daily bounty Armor Tokens", "tokens", 6, true),
        g("tokens_solo", "Earn 3 daily bounty Armor Tokens", "tokens", 3, false),
        g("mastery_party", "Reach mastery 5 on any weapon", "mastery", 5, true),
        g("mastery_solo", "Reach mastery 5 on your weapon", "mastery", 5, false),
        g("worldboss_party", "Slay 3 world bosses", "worldboss", 3, true),
        g("worldboss_solo", "Help slay a world boss", "worldboss", 1, false),
        g("landmark_party", "Discover a new Task76/83 landmark", "landmark", 1, true),
        g("landmark_solo", "Discover a new Task76/83 landmark yourself", "landmark", 1, false),
        g("shop_party", "Spend 500 emeralds in /eshop together", "shop", 500, true),
        g("shop_solo", "Spend 200 emeralds in /eshop", "shop", 200, false),
        g("boss_party", "Defeat 5 structure bosses", "boss", 5, true),
        g("boss_solo", "Help defeat 2 structure bosses", "boss", 2, false)
    );
    public static Goal find(String id) {
        return POOL.stream().filter(g -> g.id.equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown weekly goal: " + id));
    }
    public static List<String> draw(Random random) {
        List<Goal> pool = new ArrayList<>(POOL);
        Collections.shuffle(pool, random);
        List<String> result = new ArrayList<>();
        Set<String> metrics = new HashSet<>();
        for (boolean group : List.of(true, false)) {
            int count = 0;
            for (Goal g : pool) if (g.group == group && metrics.add(g.metric)) {
                result.add(g.id);
                if (++count == 3) break;
            }
        }
        return result;
    }
    private Challenges() {}
}
