package dk.ondskabensherre.eventyr.content;

import java.util.List;

/** One of the eight mythics in content/mythics.json: its full moveset. */
public final class MythicDef {
    public String item;
    public String epithet;
    public String playstyle;
    public String whisper_on_claim;
    public Move passive;
    public List<Move> combo = List.of();
    public Move skill_1;
    public Move skill_2;
    public Move skill_3;
    public Move extra_skill;
    public Move ultimate;
    public Move awakening;

    public static final class Move {
        public String name;
        public String text;
        public String mechanic;
    }
}
