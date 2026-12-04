package dk.ondskabensherre.eventyr.minigame;

import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Particle;

import java.util.Locale;

/** The minigames: id for /minigame join, display name, colour, player limits, title and trail they unlock. */
enum Game {
    VOID_FLOOR("voidfloor", "Void Floor", 0x9B6BFF, "void_walker", "Void Walker", "#9B6BFF", Particle.REVERSE_PORTAL,
            "Knock friends off a floor that crumbles under your feet. Last one standing takes the round."),
    SKY_RALLY("skyrally", "Sky Rally", 0x6FD3FF, "sky_racer", "Sky Racer", "#6FD3FF", Particle.CLOUD,
            "Hang-glider race through 12 rings; ride the signal-fire updrafts to climb."),
    CROWN_HEIST("crown", "Crown Heist", 0xFFC94A, "crown_thief", "Crown Thief", "#FFC94A", Particle.WAX_ON,
            "Grab the crown and keep it. Every second you wear it scores; one hit steals it."),
    BOSS_RUSH("bossrush", "Boss Rush Relay", 0xFF7855, "relay_champion", "Relay Champion", "#FF7855", Particle.FLAME,
            "Two teams race three mini-bosses. One runner fights; each kill passes the baton."),
    MOB_SIEGE("mobsiege", "King of the Hill: Mob Siege", 0x77DD88, "siege_sovereign", "Siege Sovereign", "#77DD88", Particle.HAPPY_VILLAGER,
            "Hold the hill alone while waves attack. Clear mobs off the hill to score.");

    final String id, display, titleId, titleName, titleColor, blurb;
    final TextColor color;
    final Particle trail;
    static final int MIN = 2, MAX = 5;

    Game(String id, String display, int color, String titleId, String titleName, String titleColor, Particle trail, String blurb) {
        this.id = id;
        this.display = display;
        this.color = TextColor.color(color);
        this.titleId = titleId;
        this.titleName = titleName;
        this.titleColor = titleColor;
        this.trail = trail;
        this.blurb = blurb;
    }

    static Game of(String id) {
        if (id == null) return null;
        String s = id.toLowerCase(Locale.ROOT);
        for (Game g : values()) if (g.id.equals(s)) return g;
        return null;
    }
}
