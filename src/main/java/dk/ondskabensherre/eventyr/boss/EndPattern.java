package dk.ondskabensherre.eventyr.boss;

import java.util.List;

/** Locked local-space strike plans. Drawing and collision share these shapes, including every delayed echo. */
public final class EndPattern {
    enum Shape { LANE, CONE, DISC, ANNULUS, WAVE }
    record Pulse(Shape shape, int at, double x, double z, double angle, double inner, double outer, double width) {
        boolean contains(double px, double py, double pz, int age, double bodyWidth) {
            if (Math.abs(py) > 3) return false;
            double dx = px - x, dz = pz - z;
            double side = dx * Math.cos(angle) - dz * Math.sin(angle);
            double along = dx * Math.sin(angle) + dz * Math.cos(angle);
            double r = Math.hypot(dx, dz), margin = Math.min(.6, bodyWidth / 2);
            return switch (shape) {
                case LANE -> along >= -margin && along <= outer + margin && Math.abs(side) <= width + margin;
                case CONE -> r <= outer + margin && along >= 0 && Math.abs(Math.atan2(side, along)) <= width;
                case DISC -> r <= outer + margin;
                case ANNULUS -> r >= inner - margin && r <= outer + margin;
                case WAVE -> py < .85 && py > -.6 && Math.abs(r - waveRadius(age)) <= width + margin;
            };
        }
        double waveRadius(int age) { return Math.max(0, age - at) * .72 + 1; }
        boolean live(int age) { return shape == Shape.WAVE ? age >= at && age <= at + 18 : age == at; }
    }

    final List<Pulse> pulses;
    final int duration;

    private EndPattern(List<Pulse> pulses) {
        this.pulses = pulses;
        duration = pulses.stream().mapToInt(p -> p.at + (p.shape == Shape.WAVE ? 18 : 0)).max().orElse(0);
    }

    public static boolean handles(String id) { return id != null && (IDS.contains(id) || RESERVE_IDS.contains(id) || B76_IDS.contains(id) || B83_IDS.contains(id)); }
    public static final List<String> B83_IDS = List.of("b83_pressure_gate", "b83_anchor_reprise", "b83_drowned_wake", "b83_heart_sentence",
            "b83_split_jet", "b83_eye_of_gale", "b83_falling_stars", "b83_crown_cross");
    public static final List<String> B76_IDS = List.of(
            "b76_antler_lane", "b76_bell_peal", "b76_root_score", "b76_bough_return",
            "b76_oar_sentence", "b76_crucible_ports", "b76_keel_cross", "b76_furnace_wake",
            "b76_margin_rails", "b76_index_marks", "b76_hollow_word", "b76_final_redaction");
    public static final List<String> RESERVE_IDS = List.of(
            "reserve_briar_lance", "reserve_hedge_shears", "reserve_root_crown", "reserve_thorns_return",
            "reserve_anvil_verdict", "reserve_bellows_cut", "reserve_crucible_step", "reserve_furnace_echo",
            "reserve_mirror_point", "reserve_prism_fork", "reserve_silver_exchange", "reserve_broken_reflection",
            "reserve_oak_splitter", "reserve_watchmans_arc", "reserve_fallen_bough", "reserve_hollow_reversal",
            "reserve_chain_sentence", "reserve_shackled_cross", "reserve_guilty_circle", "reserve_execution_bell",
            "reserve_lens_cut", "reserve_parallax_rails", "reserve_blind_spot", "reserve_iris_closure",
            "reserve_anchor_drag", "reserve_pressure_bells", "reserve_divers_wake", "reserve_last_toll");
    static String hint(String id) {
        return switch (id) {
            case "b83_pressure_gate" -> "Two pressure gates, then the heart - move between each toll";
            case "b83_anchor_reprise" -> "The anchor returns across the other diagonal";
            case "b83_drowned_wake" -> "Jump two tides, then leave the locked drowning mark";
            case "b83_heart_sentence" -> "The side channels close first; leave the centre before the next toll";
            case "b83_split_jet" -> "Stand between the jets, then dodge the crosswind";
            case "b83_eye_of_gale" -> "Shelter in the offset eye, then leave it";
            case "b83_falling_stars" -> "Leave the three star marks; return inside the following orbit";
            case "b83_crown_cross" -> "Two crown cuts, then shelter inside the orbit";
            case "b76_antler_lane" -> "Antlers lower - sidestep the fixed lane";
            case "b76_bell_peal" -> "The bell has a hollow centre - close in";
            case "b76_root_score" -> "Leave the three locked root marks";
            case "b76_bough_return" -> "Antlers sweep back on the second bell";
            case "b76_oar_sentence" -> "Leave the oar lane; it strikes twice";
            case "b76_crucible_ports" -> "Hollow furnace ports - change sides on the bell";
            case "b76_keel_cross" -> "Two perpendicular cuts - change position after the first";
            case "b76_furnace_wake" -> "Jump the low wake, then leave the fixed furnace mark";
            case "b76_margin_rails" -> "The gap between the stone pages stays safe";
            case "b76_index_marks" -> "Leave the ink marks - they strike again";
            case "b76_hollow_word" -> "Enter the hollow word, then leave its centre";
            case "b76_final_redaction" -> "Out, in, then sidestep the final redaction";
            case "end_rift_thrust", "end_chorus_lance" -> "Fixed thrust - sidestep the rails";
            case "end_wing_cleave" -> "Wing Cleave - circle behind the raised wing";
            case "end_crosscut" -> "Crosscut - a second, perpendicular stroke follows";
            case "end_horizon_break", "end_eventide" -> "Close in - the hollow inner orbit is safe";
            case "end_starfall", "end_bloom" -> "Leave the three fixed impact marks";
            case "end_orbit_scissor" -> "Orbit Scissor - avoid both crossed rails";
            case "end_nova" -> "Nova - move out, then return on the second bell";
            case "end_refrain" -> "Refrain - the same marks strike twice";
            case "end_crescendo" -> "Crescendo - jump three low rings";
            case "reserve_briar_lance", "reserve_oak_splitter" -> "Sidestep the locked weapon lane";
            case "reserve_hedge_shears", "reserve_shackled_cross" -> "Avoid the fixed crossing rails";
            case "reserve_root_crown", "reserve_hollow_reversal" -> "Move inside the hollow ring, then leave the centre";
            case "reserve_thorns_return" -> "The same lane returns on the second bell";
            case "reserve_anvil_verdict" -> "Leave the fixed hammer impact";
            case "reserve_bellows_cut", "reserve_watchmans_arc" -> "Circle behind the raised weapon; watch for the return";
            case "reserve_crucible_step" -> "Use the hollow centres of the two offset forge rings";
            case "reserve_furnace_echo" -> "Jump the low wave, then leave the marked hammer impact";
            case "reserve_mirror_point", "reserve_chain_sentence", "reserve_parallax_rails" -> "Central and side rails alternate - change lanes on the bell";
            case "reserve_prism_fork" -> "The gap between the parallel rails stays safe";
            case "reserve_silver_exchange", "reserve_pressure_bells", "reserve_fallen_bough" -> "Leave the locked impact circles";
            case "reserve_broken_reflection", "reserve_lens_cut", "reserve_anchor_drag" -> "A second, differently angled stroke follows";
            case "reserve_guilty_circle" -> "Leave the inner mark, then return before its outer echo";
            case "reserve_execution_bell" -> "Jump two low execution rings";
            case "reserve_blind_spot" -> "Close inside the hollow iris";
            case "reserve_iris_closure" -> "Move out, in, then sidestep the final thrust";
            case "reserve_divers_wake" -> "Jump the wake, then close inside its outer echo";
            case "reserve_last_toll" -> "Leave the fixed circle - three tolls strike it";
            default -> "Read the ground marks";
        };
    }
    static final List<String> IDS = List.of("end_rift_thrust", "end_wing_cleave", "end_crosscut", "end_horizon_break",
            "end_starfall", "end_orbit_scissor", "end_eventide", "end_nova", "end_chorus_lance", "end_bloom",
            "end_refrain", "end_crescendo");

    static EndPattern of(String id, double tx, double tz) {
        // Marks never chase a player. Keep three target circles inside a solid 19-block court.
        double r = Math.hypot(tx, tz);
        if (r > 10) { tx *= 10 / r; tz *= 10 / r; }
        Pulse first = new Pulse(Shape.DISC, 0, tx, tz, 0, 0, 2.5, 0);
        Pulse left = new Pulse(Shape.DISC, 0, tx - 4, tz + 2, 0, 0, 2.1, 0);
        Pulse right = new Pulse(Shape.DISC, 0, tx + 4, tz - 2, 0, 0, 2.1, 0);
        return new EndPattern(switch (id) {
            case "b83_pressure_gate" -> List.of(ring(0, -4, 3, 2.5, 7), ring(40, 4, 3, 2.5, 7), disc(80, 0, 3, 3));
            case "b83_anchor_reprise" -> List.of(lane(0, -.6, 16, 1.5), lane(40, .6, 16, 1.5));
            case "b83_drowned_wake" -> List.of(wave(0), wave(40), disc(80, tx, tz, 3));
            case "b83_heart_sentence" -> List.of(rail(0, -4, 0, 15, 1.2), rail(0, 4, 0, 15, 1.2), lane(40, 0, 16, 1.4));
            case "b83_split_jet" -> List.of(rail(0, -5, 0, 16, 1.4), rail(0, 5, 0, 16, 1.4), lane(40, Math.PI/2, 14, 1.4));
            case "b83_eye_of_gale" -> List.of(ring(0, -3, 3, 4, 13), disc(40, -3, 3, 4));
            case "b83_falling_stars" -> List.of(disc(0, tx, tz, 2.5), disc(0, tx-5, tz-3, 2), disc(0, tx+5, tz-3, 2), ring(40, 0, 0, 5, 14));
            case "b83_crown_cross" -> List.of(lane(0, -.7, 16, 1.3), lane(40, .7, 16, 1.3), ring(80, 0, 0, 5, 14));
            case "b76_antler_lane" -> List.of(lane(0, 0, 16, 1.7));
            case "b76_bell_peal" -> List.of(ring(0, 0, 0, 4.5, 14));
            case "b76_root_score" -> List.of(disc(0, tx, tz, 2.6), disc(0, tx-5, tz, 2), disc(0, tx+5, tz, 2));
            case "b76_bough_return" -> List.of(lane(0, -.7, 15, 1.4), lane(36, .7, 15, 1.4));
            case "b76_oar_sentence" -> List.of(lane(0, 0, 17, 1.8), lane(36, 0, 17, 1.8));
            case "b76_crucible_ports" -> List.of(ring(0, -4, 5, 2.5, 7), ring(40, 4, 5, 2.5, 7));
            case "b76_keel_cross" -> List.of(lane(0, 0, 16, 1.6), lane(36, Math.PI/2, 14, 1.6));
            case "b76_furnace_wake" -> List.of(wave(0), disc(40, tx, tz, 3));
            case "b76_margin_rails" -> List.of(rail(0, -4, 0, 16, 1.2), rail(0, 4, 0, 16, 1.2));
            case "b76_index_marks" -> List.of(disc(0, tx-3, tz, 2.3), disc(0, tx+3, tz, 2.3),
                    disc(36, tx-3, tz, 2.3), disc(36, tx+3, tz, 2.3));
            case "b76_hollow_word" -> List.of(ring(0, 0, 0, 4.5, 14), disc(40, 0, 0, 4.5));
            case "b76_final_redaction" -> List.of(disc(0, 0, 0, 5), ring(40, 0, 0, 5, 14), lane(80, 0, 17, 1.3));
            case "reserve_briar_lance" -> List.of(lane(0, 0, 16, 1.3));
            case "reserve_hedge_shears" -> List.of(lane(0, -.65, 14, 1), lane(0, .65, 14, 1));
            case "reserve_root_crown" -> List.of(ring(0, 0, 0, 4, 13), disc(34, 0, 0, 4));
            case "reserve_thorns_return" -> List.of(lane(0, 0, 15, 1.4), lane(30, 0, 15, 1.4));
            case "reserve_anvil_verdict" -> List.of(disc(0, 0, 5, 4));
            case "reserve_bellows_cut" -> List.of(new Pulse(Shape.CONE, 0, 0, 0, 0, 0, 10, 1.3));
            case "reserve_crucible_step" -> List.of(ring(0, -4, 4, 2.5, 7), ring(34, 4, 4, 2.5, 7));
            case "reserve_furnace_echo" -> List.of(wave(0), disc(34, tx, tz, 3.5));
            case "reserve_mirror_point" -> List.of(lane(0, 0, 16, .9), rail(30, -3, 0, 16, 1.1), rail(30, 3, 0, 16, 1.1));
            case "reserve_prism_fork" -> List.of(rail(0, -3, 0, 16, 1.1), rail(0, 3, 0, 16, 1.1));
            case "reserve_silver_exchange" -> List.of(disc(0, tx, tz, 3), disc(32, tx, tz-6, 3));
            case "reserve_broken_reflection" -> List.of(lane(0, -.7, 16, 1.2), lane(30, .7, 16, 1.2));
            case "reserve_oak_splitter" -> List.of(lane(0, 0, 12, 1.8));
            case "reserve_watchmans_arc" -> List.of(new Pulse(Shape.CONE, 0, 0, 0, -.8, 0, 8, .8), new Pulse(Shape.CONE, 30, 0, 0, .8, 0, 8, .8));
            case "reserve_fallen_bough" -> List.of(disc(0, tx, tz, 2.5), disc(0, tx-5, tz, 2.2), disc(0, tx+5, tz, 2.2));
            case "reserve_hollow_reversal" -> List.of(ring(0, 0, 0, 4, 12), disc(34, 0, 0, 4));
            case "reserve_chain_sentence" -> List.of(rail(0, -3, 0, 14, .9), rail(0, 3, 0, 14, .9), lane(30, 0, 14, 1.2));
            case "reserve_shackled_cross" -> List.of(lane(0, 0, 15, 1.2), lane(0, Math.PI/2, 13, 1.2));
            case "reserve_guilty_circle" -> List.of(disc(0, tx, tz, 3.5), ring(34, tx, tz, 3.5, 8));
            case "reserve_execution_bell" -> List.of(wave(0), wave(30));
            case "reserve_lens_cut" -> List.of(lane(0, -.7, 15, 1.1), lane(30, 0, 15, 1.1));
            case "reserve_parallax_rails" -> List.of(rail(0, -4, 0, 15, 1.1), rail(0, 4, 0, 15, 1.1), lane(30, 0, 15, 1.1));
            case "reserve_blind_spot" -> List.of(ring(0, 0, 0, 4.5, 15));
            case "reserve_iris_closure" -> List.of(disc(0, 0, 0, 5), ring(30, 0, 0, 5, 14), lane(60, 0, 14, 1.1));
            case "reserve_anchor_drag" -> List.of(lane(0, 0, 13, 1.6), lane(32, Math.PI/2, 11, 1.6));
            case "reserve_pressure_bells" -> List.of(disc(0, tx-3, tz, 3), disc(34, tx+3, tz, 3));
            case "reserve_divers_wake" -> List.of(wave(0), ring(34, 0, 0, 4, 13));
            case "reserve_last_toll" -> List.of(disc(0, tx, tz, 3.5), disc(30, tx, tz, 3.5), disc(60, tx, tz, 3.5));
            case "end_rift_thrust", "end_chorus_lance" -> List.of(lane(0, 0, 16, 1.1));
            case "end_wing_cleave" -> List.of(new Pulse(Shape.CONE, 0, 0, 0, 0, 0, 9, 1.15));
            case "end_crosscut" -> List.of(lane(0, 0, 16, 1.2), lane(24, Math.PI / 2, 13, 1.2));
            case "end_horizon_break", "end_eventide" -> List.of(new Pulse(Shape.ANNULUS, 0, 0, 0, 0, 4, 16, 0));
            case "end_starfall", "end_bloom" -> List.of(first, left, right);
            case "end_orbit_scissor" -> List.of(lane(0, -.65, 17, 1.1), lane(0, .65, 17, 1.1));
            case "end_nova" -> List.of(new Pulse(Shape.DISC, 0, 0, 0, 0, 0, 6, 0),
                    new Pulse(Shape.ANNULUS, 32, 0, 0, 0, 6, 16, 0));
            case "end_refrain" -> List.of(first, left, right,
                    new Pulse(Shape.DISC, 28, tx, tz, 0, 0, 2.5, 0),
                    new Pulse(Shape.DISC, 28, tx - 4, tz + 2, 0, 0, 2.1, 0),
                    new Pulse(Shape.DISC, 28, tx + 4, tz - 2, 0, 0, 2.1, 0));
            case "end_crescendo" -> List.of(wave(0), wave(26), wave(52));
            default -> throw new IllegalArgumentException("Unknown End attack " + id);
        });
    }

    private static Pulse lane(int at, double angle, double range, double width) {
        return new Pulse(Shape.LANE, at, 0, 0, angle, 0, range, width);
    }
    private static Pulse rail(int at, double x, double angle, double range, double width) {
        return new Pulse(Shape.LANE, at, x, 0, angle, 0, range, width);
    }
    private static Pulse disc(int at, double x, double z, double radius) { return new Pulse(Shape.DISC, at, x, z, 0, 0, radius, 0); }
    private static Pulse ring(int at, double x, double z, double inner, double outer) { return new Pulse(Shape.ANNULUS, at, x, z, 0, inner, outer, 0); }
    private static Pulse wave(int at) { return new Pulse(Shape.WAVE, at, 0, 0, 0, 0, 15, .6); }
}
