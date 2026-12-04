package dk.ondskabensherre.eventyr.trophy;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * What other modules call when something record-worthy happens. Every method is null-safe, never throws into the
 * caller and silently ignores players who are not "clean" (creative/spectator, a cheat or admin command in the last
 * five minutes, the practice world, the Hall itself): see {@link TrophyModule#clean(Player)}.
 */
public final class Records {

    private Records() {
    }

    /** Party sizes as the Hall shows them: 1, 2, 3, 4+ . */
    static int bucket(int n) {
        return Math.max(1, Math.min(4, n));
    }

    static String bucketName(int b) {
        return switch (b) {
            case 1 -> "Solo";
            case 2 -> "Duo";
            case 3 -> "Trio";
            default -> "Party of 4+";
        };
    }

    /**
     * A real (not test, not practice, not shadow) boss died. {@code party} = players who dealt damage, {@code seconds} =
     * fight length. Credits a kill to each clean fighter, the party-size time record and the boss's first kill.
     */
    public static void bossKilled(String bossId, String bossName, double seconds, Collection<Player> party, Player killer) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || bossId == null || party == null || party.isEmpty()) return;
            List<Player> clean = party.stream().filter(m::clean).toList();
            if (clean.isEmpty()) return;
            boolean wholeParty = clean.size() == party.size();   // one tainted fighter spoils the party's time
            int b = bucket(clean.size());
            String names = clean.stream().map(Player::getName).collect(Collectors.joining(", "));
            String name = bossName == null ? bossId : bossName;
            for (Player p : clean) {
                m.ledger.submit(Cat.BOSS_KILLS.id, Cat.BOSS_KILLS.kind, p.getUniqueId(), p.getName(), 1, null);
                if (seconds > 0 && wholeParty) m.ledger.submit("boss_time:" + bossId + ":" + b, Ledger.Kind.MIN, p.getUniqueId(), p.getName(),
                        seconds, name + "|" + names);
            }
            Player first = killer != null && clean.contains(killer) ? killer : clean.get(0);
            if (m.ledger.first("boss:" + bossId, first.getUniqueId(), first.getName(), name, System.currentTimeMillis()))
                m.ledger.submit(Cat.FIRSTS.id, Cat.FIRSTS.kind, first.getUniqueId(), first.getName(), 1, name);
        });
    }

    /** One player's share of a won world boss fight. */
    public static void worldBoss(Player p, String bossName, double damage) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || !m.clean(p)) return;
            m.ledger.submit(Cat.WB_KILLS.id, Cat.WB_KILLS.kind, p.getUniqueId(), p.getName(), 1, bossName);
            if (damage > 0) m.ledger.submit(Cat.WB_DAMAGE.id, Cat.WB_DAMAGE.kind, p.getUniqueId(), p.getName(), damage, bossName);
        });
    }

    /** A real Hydra fell after {@code seconds}; {@code party} = players who damaged it. */
    public static void hydra(double seconds, Collection<Player> party) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || party == null || party.isEmpty()) return;
            List<Player> clean = party.stream().filter(m::clean).toList();
            String names = clean.stream().map(Player::getName).collect(Collectors.joining(", "));
            for (Player p : clean) {
                m.ledger.submit(Cat.HYDRA_KILLS.id, Cat.HYDRA_KILLS.kind, p.getUniqueId(), p.getName(), 1, null);
                if (seconds > 0 && clean.size() == party.size())
                    m.ledger.submit(Cat.HYDRA_TIME.id, Cat.HYDRA_TIME.kind, p.getUniqueId(), p.getName(), seconds,
                            bucketName(bucket(clean.size())) + ": " + names);
            }
            if (!clean.isEmpty()) m.ledger.first("boss:hydra", clean.get(0).getUniqueId(), clean.get(0).getName(), "The Hydra", System.currentTimeMillis());
        });
    }

    /** A Pantheon god's real clear, credited to one eligible fighter. */
    public static void god(Player p, String godId, String godName) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || !m.clean(p)) return;
            m.ledger.submit(Cat.GODS.id, Cat.GODS.kind, p.getUniqueId(), p.getName(), 1, godName);
            m.ledger.first("god:" + godId, p.getUniqueId(), p.getName(), godName, System.currentTimeMillis());
            if ("steve".equals(godId) && m.ledger.get(Cat.LAST_PLAYER.id, p.getUniqueId()) == null)
                m.ledger.submit(Cat.LAST_PLAYER.id, Cat.LAST_PLAYER.kind, p.getUniqueId(), p.getName(),
                        System.currentTimeMillis() / 1000.0, null);
        });
    }

    public static void colosseumWave(Player p, int wave) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m != null && m.clean(p)) m.ledger.submit(Cat.COLOSSEUM.id, Cat.COLOSSEUM.kind, p.getUniqueId(), p.getName(), wave, null);
        });
    }

    /**
     * A duel ended by knockout or forfeit. Ladder: the winner takes 10 points plus a bonus for beating a higher-ranked
     * player (up to +10); the loser drops 5, never below zero.
     */
    public static void duel(Player winner, Player loser) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || winner == null || loser == null || !m.clean(winner) || !m.clean(loser)) return;
            Ledger.Entry w = m.ledger.get(Cat.DUEL_POINTS.id, winner.getUniqueId());
            Ledger.Entry l = m.ledger.get(Cat.DUEL_POINTS.id, loser.getUniqueId());
            double wp = w == null ? 0 : w.v, lp = l == null ? 0 : l.v;
            double gain = 10 + Math.max(0, Math.min(10, Math.floor((lp - wp) / 10)));
            m.ledger.submit(Cat.DUEL_WINS.id, Cat.DUEL_WINS.kind, winner.getUniqueId(), winner.getName(), 1, loser.getName());
            m.ledger.submit(Cat.DUEL_POINTS.id, Cat.DUEL_POINTS.kind, winner.getUniqueId(), winner.getName(), gain, null);
            m.ledger.submit(Cat.DUEL_POINTS.id, Cat.DUEL_POINTS.kind, loser.getUniqueId(), loser.getName(), -Math.min(5, lp), null);
        });
    }

    /** A landed catch (count 2 for a double catch). */
    public static void fish(Player p, String speciesId, String speciesName, double kg, int count) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || !m.clean(p)) return;
            m.ledger.submit(Cat.FISH_COUNT.id, Cat.FISH_COUNT.kind, p.getUniqueId(), p.getName(), Math.max(1, count), null);
            m.ledger.submit(Cat.FISH_BIG.id, Cat.FISH_BIG.kind, p.getUniqueId(), p.getName(), kg, speciesName);
            m.ledger.submit("fish_species:" + speciesId, Ledger.Kind.MAX, p.getUniqueId(), p.getName(), kg, speciesName);
        });
    }

    /** One finished flight; {@code how} = "Whisperwind" or "Elytra". Flights under 50 blocks are not records. */
    public static void flight(Player p, double blocks, String how) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m == null || blocks < 50 || !m.clean(p)) return;
            m.ledger.submit(Cat.FLIGHT.id, Cat.FLIGHT.kind, p.getUniqueId(), p.getName(), Math.floor(blocks), how);
        });
    }

    /** A creature was captured into the shadow army. */
    public static void shadow(Player p, String creature) {
        safe(() -> {
            TrophyModule m = TrophyModule.get();
            if (m != null && m.clean(p)) m.ledger.submit(Cat.SHADOWS.id, Cat.SHADOWS.kind, p.getUniqueId(), p.getName(), 1, creature);
        });
    }

    static String pretty(String id) {
        if (id == null || id.isEmpty()) return "?";
        String s = id.replace('_', ' ');
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static void safe(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {              // records must never break a boss kill or a catch
            dk.ondskabensherre.eventyr.Eventyr e = dk.ondskabensherre.eventyr.Eventyr.get();
            if (e != null) e.getLogger().log(java.util.logging.Level.WARNING, "Trophy hall record failed", t);
        }
    }
}
