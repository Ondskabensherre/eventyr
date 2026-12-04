package dk.ondskabensherre.eventyr.quest;

import java.util.List;

/** One entry of content/quests.json. Field names match the JSON. */
public final class QuestDef {
    public String id;
    public String name;
    public String description;
    public String giver;
    public List<Step> steps = List.of();
    public String reward;
    public int xp;

    public static final class Step {
        /** kill, collect, visit, deliver, craft or kill_boss. */
        public String type;
        public String target;
        public int amount = 1;
        public String text;

        public int need() {
            return Math.max(1, amount);
        }
    }
}
