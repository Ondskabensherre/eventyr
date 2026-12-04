package dk.ondskabensherre.eventyr.event;

import java.util.List;

/** Server-free event timing, participation and scaling rules, shared by the runtime and regression checks. */
final class EventRules {
    static final List<String> IDS = List.of("meteor_shower", "blood_moon", "merchant_caravan", "rift_surge", "treasure_hunt");
    private EventRules() {}

    static String canonical(String id) { return "starfall".equals(id) ? "meteor_shower" : id; }
    static boolean night(long time) { return time >= 13000 && time < 23000; }
    static boolean bloodStart(long time) { return time >= 13000 && time <= 16000; }
    static boolean bloodFits(long time, int countdownSeconds, int minimumOutside) {
        return night(time) && 23000 - time >= 20L * (countdownSeconds + minimumOutside + 5L);
    }
    static int players(int count) { return Math.clamp(count, 2, 6); }
    static int mobs(int count) { return 2 + players(count); }
    static int rifts(int count) { return count <= 3 ? 2 : 3; }
    static boolean survived(int outside, int elapsed, int minimum, boolean failed) {
        return !failed && elapsed >= minimum && outside >= minimum && (long) outside * 4 >= (long) elapsed * 3;
    }
    static boolean ready(long now, long due, int online, int minimum, boolean busy) {
        return now >= due && online >= minimum && !busy;
    }
    static long next(long now, int seconds) { return now + Math.clamp(seconds, 300, 86400); }
    static boolean caravanReward(int escortSeconds, boolean fought) { return escortSeconds >= 45 || escortSeconds >= 20 && fought; }
    static boolean riftReward(int effort) { return effort >= 6; }
}
