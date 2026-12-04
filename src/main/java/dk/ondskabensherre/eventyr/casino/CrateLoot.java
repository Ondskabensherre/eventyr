package dk.ondskabensherre.eventyr.casino;

import dk.ondskabensherre.eventyr.worldboss.WorldBossDef;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Reward references, kept separate from Bukkit so odds and boss coverage can be checked without a server. */
final class CrateLoot {
    private CrateLoot() {}

    enum Tier {
        COMMON(0xD9E0E8, 36, 1), RARE(0x55A6FF, 48, 2), EPIC(0xC06BFF, 60, 3),
        LEGENDARY(0xFFAA22, 72, 4), MYTHIC(0xFF4D6D, 84, 5);

        final int color, ticks, rings;
        Tier(int color, int ticks, int rings) { this.color = color; this.ticks = ticks; this.rings = rings; }
        String label() { return name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT); }
    }

    record Prize(String ref, int amount) {}
    record Theme(String id, String name, int color, List<String> rewards) {}

    static final List<Theme> EVENTS = List.of(
            new Theme("meteor_shower", "Meteor", 0xFF9C57, List.of("eventyr:star_fragment", "eventyr:astral_dust", "eventyr:geode_core", "minecraft:diamond")),
            new Theme("blood_moon", "Blood", 0xC0242B, List.of("eventyr:blood_ruby", "eventyr:void_essence", "minecraft:emerald", "minecraft:experience_bottle")),
            new Theme("merchant_caravan", "Caravan", 0xEBC66A, List.of("minecraft:emerald", "minecraft:gold_ingot", "eventyr:resonant_heart", "minecraft:diamond")),
            new Theme("rift_surge", "Rift", 0xAF74FF, List.of("eventyr:void_essence", "eventyr:astral_dust", "minecraft:ender_pearl", "eventyr:void_heart")),
            new Theme("treasure_hunt", "Treasure", 0x48D9B0, List.of("minecraft:diamond", "minecraft:emerald", "minecraft:gold_ingot", "eventyr:geode_core")));

    static String bossId(String boss) { return "boss_crate_" + boss; }
    static String eventId(String event) { return "event_crate_" + event; }

    static List<Prize> boss(WorldBossDef boss, Random random) {
        List<Prize> out = new ArrayList<>();
        // One spin awards a bundle. The central reel is its bonus prize; materials always come with it.
        // 2026-11-06: each material keeps its own drop chance (owner: rarest thing 5%); a guaranteed one still always drops.
        for (WorldBossDef.Stack s : boss.rewards.materials) if (s.chance >= 1 || random.nextDouble() < Math.max(0.05, s.chance)) out.add(stack(s, random));
        if ("hydra".equals(boss.id)) {
            out.add(new Prize(boss.rewards.armor.get(random.nextInt(boss.rewards.armor.size())), 1));
            if(random.nextDouble()<.08)out.add(new Prize(boss.rewards.signature,1));
            if(random.nextDouble()<.08)out.add(new Prize("eventyr:hydra_heart_charm",1));
            return out;
        }
        double roll = random.nextDouble();
        String signature = boss.rewards.signature != null ? boss.rewards.signature
                : boss.rewards.rare_signature == null || boss.rewards.rare_signature.isEmpty() ? null
                : boss.rewards.rare_signature.get(random.nextInt(boss.rewards.rare_signature.size()));
        if (signature != null && roll < 0.04) out.add(new Prize(signature, 1));
        else if (!boss.rewards.exclusives.isEmpty() && roll < 0.20)
            out.add(new Prize(boss.rewards.exclusives.get(random.nextInt(boss.rewards.exclusives.size())), 1));
        else if (!boss.rewards.bonus.isEmpty()) out.add(stack(boss.rewards.bonus.get(random.nextInt(boss.rewards.bonus.size())), random));
        if (out.isEmpty()) out.add(new Prize("minecraft:emerald", 8));
        if (boss.rewards.armor != null && !boss.rewards.armor.isEmpty() && random.nextDouble() < .40)
            out.add(new Prize(boss.rewards.armor.get(random.nextInt(boss.rewards.armor.size())), 1));
        return out;
    }

    private static Prize stack(WorldBossDef.Stack s, Random random) {
        int min = Math.max(1, s.min), max = Math.max(min, s.max);
        return new Prize(s.item, min + random.nextInt(max - min + 1));
    }

    static List<Prize> event(Theme theme, Random random) {
        List<Prize> out = new ArrayList<>();
        out.add(new Prize("minecraft:emerald", 4 + random.nextInt(9)));
        for (int i = 0; i < 3; i++) {
            String ref = theme.rewards.get(random.nextInt(theme.rewards.size()));
            // Hearts and fragments are meaningful rare materials, never stacks of endgame cores.
            int amount = ref.endsWith("void_heart") || ref.endsWith("star_fragment") ? 1 : 1 + random.nextInt(3);
            out.add(new Prize(ref, amount));
        }
        return out;
    }
}
