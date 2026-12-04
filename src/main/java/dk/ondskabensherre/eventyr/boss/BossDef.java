package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.mob.Drop;
import dk.ondskabensherre.eventyr.mob.MobAbility;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One entry of content/bosses.json. Field names match the JSON. */
public final class BossDef {

    public String id;
    public int loot_armor_tier;
    public String trophy;
    public boolean enabled = true;
    public String name;
    public String title;
    public String base;
    public int tier;
    public double health = 600;
    /** Opt-in measured party DPS budget, used by the Task76 encounters only. */
    public double gear_seconds;
    public dk.ondskabensherre.eventyr.forge.BossGear.Family gear;
    public double damage = 14;
    public double armor = 10;
    public double scale = 2.5;
    public double speed = 0.3;
    public String boss_bar_color = "RED";
    public String arena;
    public String summon_item;
    public String music;
    public List<String> minions = List.of();
    public List<Phase> phases = List.of();
    public List<Drop> drops = List.of();
    public String description;

    /** A fight phase: active while health is below {@code hp_below} (fraction of max health). */
    public static final class Phase {
        public double hp_below = 1.0;
        public String name = "Phase";
        public double speed_mult = 1.0;
        public List<MobAbility> abilities = List.of();
    }

    /** Summon item id without the "eventyr:" prefix. */
    public String summonId() {
        return summon_item == null ? null : summon_item.startsWith("eventyr:") ? summon_item.substring(8) : summon_item;
    }

    public String displayName() {
        return name == null ? id : name;
    }

    void prepare() {
        if (minions == null) minions = List.of();
        if (drops == null) drops = List.of();
        List<Phase> p = new ArrayList<>(phases == null ? List.of() : phases);
        for (Phase ph : p) if (ph.abilities == null) ph.abilities = List.of();
        p.sort(Comparator.comparingDouble((Phase ph) -> ph.hp_below).reversed());
        if (p.isEmpty()) p.add(new Phase());
        phases = p;
    }
}
