package dk.ondskabensherre.eventyr.colosseum;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Task 67 set pieces: every 5th wave the arena itself changes. Crowd Vote, Lava Rings, Siege Engines, Beast Gates,
 * Lights Out and Sandstorm are standalone; champion waves bring their champion's set piece (Duel of Champions for
 * Kassia). Everything here is particles, sounds and potion effects - no blocks are placed and nothing is left behind
 * when the wave ends ({@link Active#tick} simply stops being called).
 */
final class SetPieces {

    private SetPieces() {}

    /** The set piece of {@code wave}, or null for a normal wave. */
    static ColosseumDef.SetPiece forWave(ColosseumDef def, int wave) {
        ColosseumDef.SetPieces sp = def.set_pieces;
        if (sp.every <= 0 || wave % sp.every != 0 || sp.list.isEmpty()) return null;
        ColosseumDef.Champion c = def.championAt(wave);
        if (c != null) return c.set_piece == null || c.set_piece.isEmpty() ? null : sp.get(c.set_piece);
        if (sp.rotation.isEmpty()) return null;
        int idx = 0;
        for (int w = sp.every; w < wave; w += sp.every) if (def.championAt(w) == null) idx++;
        return sp.get(sp.rotation.get(idx % sp.rotation.size()));
    }

    /** One wave's live set piece. */
    static final class Active {
        final ColosseumDef.SetPiece def;
        final Run run;
        final long start;
        private final Random rnd = new Random();
        // crowd vote
        final List<ColosseumDef.Modifier> options = new ArrayList<>();
        final Map<UUID, Integer> votes = new HashMap<>();
        boolean voting;
        // duel
        UUID challenger;
        UUID duelChampion;
        boolean duelOver;
        // beast gates
        int released;
        // lava rings
        double safe = ArenaShape.INNER;

        Active(ColosseumDef.SetPiece def, Run run, long now) {
            this.def = def;
            this.run = run;
            this.start = now;
        }

        long voteTicks() {
            return (long) (def.num("vote_seconds", 8) * 20);
        }

        /** True while the wave must not spawn yet (the crowd is still voting). */
        boolean holding(long t) {
            return voting && t - start < voteTicks();
        }

        void begin(List<Player> ps) {
            TextColor col = TextColor.color(CFx.color(def.color, Color.ORANGE).asRGB());
            for (Player p : ps) {
                p.sendMessage(Component.text("SET PIECE: ", TextColor.color(0xFFC94A)).decorate(TextDecoration.BOLD)
                        .append(Component.text(def.name, col).decorate(TextDecoration.BOLD))
                        .append(Component.text(" - " + def.text, NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
            }
            run.herald(def.herald);
            if (def.id.equals("crowd_vote")) startVote(ps);
        }

        private void startVote(List<Player> ps) {
            List<ColosseumDef.Modifier> pool = new ArrayList<>(run.mod.def().modifiers.list);
            while (options.size() < 3 && !pool.isEmpty()) options.add(pool.remove(rnd.nextInt(pool.size())));
            if (options.isEmpty()) return;
            voting = true;
            Component line = Component.text("The crowd chants! Vote for the twist: ", TextColor.color(0xFFC94A));
            for (int i = 0; i < options.size(); i++) {
                ColosseumDef.Modifier m = options.get(i);
                TextColor mc = TextColor.color(CFx.color(m.color, Color.WHITE).asRGB());
                line = line.append(Component.text("[" + (i + 1) + ": " + m.name + "]", mc).decorate(TextDecoration.BOLD)
                        .clickEvent(ClickEvent.runCommand("/colosseum vote " + (i + 1)))
                        .hoverEvent(HoverEvent.showText(Component.text(m.text + " (+1 extra spoils roll for the vote)", NamedTextColor.GRAY))))
                        .append(Component.text(" "));
            }
            for (Player p : ps) {
                p.sendMessage(line);
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_CELEBRATE, 1f, 0.7f);
            }
        }

        void vote(Player p, int option) {
            if (!voting || option < 1 || option > options.size()) return;
            votes.put(p.getUniqueId(), option - 1);
            for (Player o : run.players()) o.sendMessage(Component.text(p.getName() + " votes for ", NamedTextColor.GRAY)
                    .append(Component.text(options.get(option - 1).name, TextColor.color(0xFFC94A))));
        }

        /** Ends the vote: majority wins, ties are settled by the crowd (random). */
        ColosseumDef.Modifier tally() {
            voting = false;
            if (options.isEmpty()) return null;
            int[] count = new int[options.size()];
            for (int v : votes.values()) count[v]++;
            int best = -1;
            List<Integer> top = new ArrayList<>();
            for (int i = 0; i < count.length; i++) {
                if (count[i] > best) { best = count[i]; top.clear(); }
                if (count[i] == best) top.add(i);
            }
            return options.get(top.get(rnd.nextInt(top.size())));
        }

        /** Every 2 ticks while the wave is fought. */
        void tick(long t) {
            long since = t - start;
            switch (def.id) {
                case "lava_rings" -> lavaRings(since);
                case "siege" -> siege(since);
                case "beast_gates" -> beastGates(since);
                case "darkness" -> darkness(since);
                case "sandstorm" -> sandstorm(since);
                case "duel" -> duel(since, t);
                default -> { }
            }
        }

        private double dmg(double base) {
            return base * Waves.damage(run.mod.def(), run.wave);
        }

        // ---- lava rings: the burning edge closes in and opens again; stand inside the safe circle
        private void lavaRings(long since) {
            long period = (long) def.num("period", 240);
            double[] radii = {ArenaShape.INNER, def.num("r1", 21), def.num("r2", 14), def.num("r1", 21)};
            if (since < 60) return;
            long k = (since - 60) / period, in = (since - 60) % period;
            double next = radii[(int) ((k + 1) % radii.length)];
            safe = radii[(int) (k % radii.length)];
            Location c = run.shape.center().add(0, 0.15, 0);
            if (in >= period - 60 && next < safe && in % 6 == 0) {
                CFx.ring(c, next, (int) (next * 3), Color.fromRGB(0xFF6A1A), 1.6f);
                if (in == period - 60) {
                    CFx.sound(c, Sound.BLOCK_LAVA_AMBIENT, 3f, 0.6f);
                    for (Player p : run.players()) run.warn(p, "The sand burns closer - get inside the orange ring!");
                }
            }
            if (safe >= ArenaShape.INNER - 0.5) return;
            if (in % 10 == 0) {
                CFx.ringParticle(c, safe, (int) (safe * 2.5), Particle.FLAME);
                for (int i = 0; i < 6; i++) {
                    double a = rnd.nextDouble() * Math.PI * 2, d = safe + 1 + rnd.nextDouble() * (ArenaShape.INNER - safe - 1);
                    CFx.p(c.clone().add(Math.cos(a) * d, 0.1, Math.sin(a) * d), Particle.LAVA, 1, 0.1, 0);
                }
            }
            if (in % 20 != 0) return;
            for (Player p : run.players()) {
                Location l = p.getLocation();
                double dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
                if (Math.sqrt(dx * dx + dz * dz) <= safe) continue;
                run.hurt(p, dmg(def.num("damage", 3)), l, true);
                p.setFireTicks(Math.max(p.getFireTicks(), 40));
            }
        }

        // ---- siege engines: ballista bolts across the arena (golden lines) and catapult stones (big rings)
        private void siege(long since) {
            long every = (long) def.num("interval", 110);
            if (since < 60 || (since - 60) % every != 0) return;
            long volley = (since - 60) / every;
            List<Player> ps = run.players();
            if (ps.isEmpty()) return;
            if (volley % 3 == 2) {
                CFx.sound(run.shape.center(), Sound.ENTITY_IRON_GOLEM_HURT, 3f, 0.5f);
                run.heraldLine("Catapults! Look up!");
                for (int i = 0; i < 2 + ps.size(); i++) {
                    Location at = i < ps.size() ? ps.get(i).getLocation() : run.shape.randomFloor(26);
                    at.setY(run.shape.floor + 1);
                    run.strikeAt(at, 3.2, dmg(def.num("stone_damage", 7)), 40, Color.fromRGB(0x9A7B4F), false);
                }
                return;
            }
            Player aim = ps.get(rnd.nextInt(ps.size()));
            double a = rnd.nextDouble() * Math.PI;
            Location mid = aim.getLocation().clone();
            mid.setY(run.shape.floor + 1.15);
            Vector d = new Vector(Math.cos(a), 0, Math.sin(a));
            Location from = mid.clone().add(d.clone().multiply(-30)), to = mid.clone().add(d.clone().multiply(30));
            double damage = dmg(def.num("bolt_damage", 8));
            CFx.sound(from, Sound.ITEM_CROSSBOW_LOADING_END, 3f, 0.5f);
            CFx.loop(0, 2, k -> {
                if (run.state != Run.State.FIGHT) return false;
                if (k < 15) {
                    for (double q = 0; q <= 60; q += 1.2) {
                        Location pt = from.clone().add(d.clone().multiply(q));
                        if (run.shape.inInterior(pt)) CFx.dust(pt, Color.fromRGB(0xFFC94A), 1.1f, 1, 0);
                    }
                    return true;
                }
                CFx.sound(mid, Sound.ITEM_TRIDENT_THROW, 3f, 0.5f);
                for (double q = 0; q <= 60; q += 1.5) {
                    Location pt = from.clone().add(d.clone().multiply(q)).add(0, 0.8, 0);
                    if (run.shape.inInterior(pt)) CFx.p(pt, Particle.CRIT, 2, 0.05, 0.05, 0.05, 0.1);
                }
                Vector side = new Vector(-d.getZ(), 0, d.getX());
                for (Player p : run.players()) {
                    Vector ap = p.getLocation().toVector().subtract(from.toVector()).setY(0);
                    double along = ap.dot(d);
                    double off = ap.clone().subtract(d.clone().multiply(along)).length();
                    if (off > 1.3) continue;
                    run.hurt(p, damage, mid, true);
                    double sgn = ap.dot(side) >= 0 ? 1 : -1;
                    p.setVelocity(side.clone().multiply(0.9 * sgn).setY(0.4));
                }
                return false;
            });
        }

        // ---- beast gates: a gate horn, then beasts burst from that gate
        private void beastGates(long since) {
            long every = (long) def.num("interval", 200);
            int max = (int) (def.num("max", 8) + 2 * Math.max(0, run.players().size() - 1));
            if (since < 100 || (since - 100) % every != 0 || released >= max) return;
            int gate = rnd.nextInt(ArenaShape.GATES);
            Location at = run.shape.sigil(gate);
            CFx.sound(at, Sound.ITEM_GOAT_HORN_SOUND_2, 3f, 0.7f);
            run.heraldLine("Open gate " + (gate + 1) + "! Release the beasts!");
            int n = (int) def.num("per_gate", 2);
            released += n;
            CFx.loop(0, 4, k -> {
                if (run.state != Run.State.FIGHT) return false;
                if (k < 10) {
                    CFx.p(at.clone().add(0, 1.5, 0), Particle.LARGE_SMOKE, 6, 0.6, 0.8, 0.6, 0.02);
                    CFx.ring(at.clone().add(0, 0.15, 0), 2.2, 14, Color.fromRGB(0xC23A2B), 1.3f);
                    return true;
                }
                run.release(at, n);
                return false;
            });
        }

        // ---- lights out: darkness everywhere except in the light of four braziers
        private void darkness(long since) {
            if (since % 10 != 0) return;
            double r = def.num("light_radius", 6);
            List<Location> lights = lights();
            for (Location l : lights) {
                CFx.p(l.clone().add(0, 1.2, 0), Particle.FLAME, 8, 0.25, 0.4, 0.25, 0.01);
                if (since % 20 == 0) CFx.ringParticle(l.clone().add(0, 0.1, 0), r, 24, Particle.SMALL_FLAME);
            }
            if (since % 20 != 0) return;
            for (Player p : run.players()) {
                boolean lit = false;
                for (Location l : lights) if (p.getLocation().distanceSquared(l) <= r * r) { lit = true; break; }
                if (lit) {
                    p.removePotionEffect(PotionEffectType.DARKNESS);
                    p.removePotionEffect(PotionEffectType.BLINDNESS);
                    CFx.effect(p, PotionEffectType.NIGHT_VISION, 60, 0);
                } else {
                    p.removePotionEffect(PotionEffectType.NIGHT_VISION);
                    CFx.effect(p, PotionEffectType.DARKNESS, 60, 0);
                    CFx.effect(p, PotionEffectType.BLINDNESS, 30, 0);
                }
            }
        }

        /** The four brazier lights; they slowly walk around the ring so nobody camps one forever. */
        List<Location> lights() {
            double turn = (run.t() - start) / 20.0 * def.num("turn_per_second", 0.03);
            List<Location> out = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                double a = turn + Math.PI / 2 * i;
                out.add(run.shape.center().add(Math.cos(a) * 14, 0, Math.sin(a) * 14));
            }
            return out;
        }

        // ---- sandstorm: telegraphed gusts that shove everyone one way
        private void sandstorm(long since) {
            long every = (long) def.num("interval", 160);
            if (since % 20 == 0) CFx.p(run.shape.center().add(0, 3, 0), Particle.BLOCK, 60, 22, 2, 22, 0, Material.SAND.createBlockData());
            if (since < 60 || (since - 60) % every != 0) return;
            double a = rnd.nextDouble() * Math.PI * 2;
            Vector wind = new Vector(Math.cos(a), 0, Math.sin(a));
            for (Player p : run.players()) run.warn(p, "A gust is coming - brace (sneak) or be thrown!");
            CFx.sound(run.shape.center(), Sound.ITEM_ELYTRA_FLYING, 2f, 0.6f);
            CFx.loop(0, 2, k -> {
                if (run.state != Run.State.FIGHT) return false;
                if (k < 15) {
                    for (Player p : run.players()) {
                        Location l = p.getLocation().add(0, 1, 0);
                        for (int i = 1; i <= 3; i++) CFx.dust(l.clone().add(wind.clone().multiply(i * 0.8)), Color.fromRGB(0xE8D3A0), 1.0f, 1, 0);
                    }
                    return true;
                }
                for (Player p : run.players()) {
                    if (p.isSneaking()) continue;
                    p.setVelocity(wind.clone().multiply(def.num("strength", 1.6)).setY(0.35));
                    CFx.effect(p, PotionEffectType.BLINDNESS, 25, 0);
                }
                return false;
            });
        }

        // ---- duel of champions: one fighter is challenged; the champion shrugs off everyone else for a while
        private void duel(long since, long t) {
            if (duelOver || duelChampion == null) return;
            if (challenger == null) {
                List<Player> ps = run.players();
                if (ps.size() < 2) { duelOver = true; return; }
                Player c = ps.get(rnd.nextInt(ps.size()));
                challenger = c.getUniqueId();
                for (Player p : ps) run.bigTitle(p, "DUEL OF CHAMPIONS", c.getName() + " is challenged - the rest hold back the adds");
                run.focus(duelChampion, c);
            }
            Player c = org.bukkit.Bukkit.getPlayer(challenger);
            var en = run.enemies.get(duelChampion);
            if (c == null || c.isDead() || en == null || since > def.num("duel_seconds", 35) * 20
                    || en.e.getHealth() / CFx.maxHealth(en.e) < def.num("ends_below", 0.5)) {
                duelOver = true;
                for (Player p : run.players()) run.warn(p, "The duel is over - everyone may strike the champion!");
                return;
            }
            if (since % 10 == 0) {
                CFx.ring(c.getLocation().add(0, 0.15, 0), 1.2, 12, Color.fromRGB(0xFFC94A), 1.0f);
                run.focus(duelChampion, c);
            }
        }

        /** Damage from fighters other than the challenger is cut during the duel. */
        double duelMult(UUID champion, UUID attacker) {
            if (!def.id.equals("duel") || duelOver || challenger == null || !champion.equals(duelChampion) || challenger.equals(attacker)) return 1;
            return def.num("others_mult", 0.25);
        }
    }
}
