package dk.ondskabensherre.eventyr.pantheon;

import java.time.Duration;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/** A three-second arena beat followed by sparse ambience; particles expire without cleanup tasks. */
final class PantheonPhase {
    private int started = -1000;

    void begin(PantheonGod god, Location home, int age, int phase, String title, List<Player> viewers) {
        started = age;
        for (Player p : viewers) {
            p.showTitle(Title.title(Component.text(title), Component.text(switch (god) {
                case HEL -> "The frozen dead answer";
                case THOR -> "The storm closes above Asgard";
                case POSEIDON -> "The tide climbs the palace walls";
                case ANUBIS -> "The scales turn toward your heart";
                case ZEUS -> "Olympus breaks above the clouds";
                case RA -> "The sun slips behind its shadow";
                default -> "";
            }), Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1600), Duration.ofMillis(500))));
            p.playSound(home, PantheonTelegraph.cue(god), 1.0f, .55f + phase * .1f);
        }
    }

    boolean active(int age) { return age - started < 60; }

    void tick(PantheonGod god, Location home, int age, int phase, List<Player> viewers) {
        if (phase == 0 || age % (active(age) ? 4 : 16) != 0) return;
        int t = age - started;
        for (Player p : viewers) {
            for (int i = 0; i < 48; i++) {
                double a = i * Math.PI / 24;
                Location at;
                int color = god.color;
                switch (god) {
                    case HEL -> {
                        at = home.clone().add(Math.cos(a) * 33, 10 + phase * 2 + Math.sin(a * 4 + age * .03) * 3, Math.sin(a) * 33);
                        color = i % 3 == 0 ? 0xF1F9FF : 0x689BBC;
                    }
                    case THOR, ZEUS -> {
                        double r = 22 + phase * 3 + Math.sin(age * .02 + a * 3) * 4;
                        at = home.clone().add(Math.cos(a + age * .007) * r, 27 + Math.sin(a * 3) * 3, Math.sin(a + age * .007) * r);
                        color = i % 4 == 0 ? god.color : 0x31394E;
                    }
                    case POSEIDON -> {
                        at = home.clone().add(Math.cos(a) * 33, 1 + phase * 1.5 + Math.sin(a * 3 + age * .04), Math.sin(a) * 33);
                        color = i % 4 == 0 ? 0xD1FFF8 : 0x288CB5;
                    }
                    case ANUBIS -> {
                        // Two rising pans beyond the fighting disk leave the cleansing feathers unobscured.
                        at = home.clone().add((i < 24 ? -1 : 1) * 29 + Math.cos(a * 2) * 5,
                                17 + (i < 24 ? 1 : -1) * Math.sin(age * .02) * phase, -39 + Math.sin(a * 2) * 3);
                        color = i % 2 == 0 ? 0xFFE8A1 : 0x8B69BD;
                    }
                    case RA -> {
                        // A black crescent eats the overhead disk; the floor and world clock stay bright.
                        at = home.clone().add(Math.cos(a) * 13, 32 + Math.sin(a) * 13, -20);
                        color = i < phase * 12 ? 0x29243D : 0xFFD66B;
                    }
                    default -> { continue; }
                }
                PantheonAtmosphere.dust(p, at, color, active(age) ? 2.8f : 2.0f);
            }
            if (active(age) && t % 12 == 0)
                p.spawnParticle(god == PantheonGod.POSEIDON ? Particle.BUBBLE_POP : Particle.END_ROD,
                        home.clone().add(0, 14, 0), 10, 12, 2, 12, .01);
        }
    }
}
