package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Visual-only staging. Every prop spends the calling move's allowance; none of these methods deals damage. */
final class MythicVisuals {
    private MythicVisuals() {}

    enum Theme {
        COURT(0xDBCCFF, Material.AMETHYST_BLOCK, Particle.ENCHANT,
                Sound.BLOCK_ANVIL_LAND, Sound.BLOCK_BELL_USE, Sound.BLOCK_CHAIN_BREAK, Sound.BLOCK_GRINDSTONE_USE),
        FATE(0xFFD98A, Material.AMETHYST_BLOCK, Particle.ENCHANT,
                Sound.ITEM_BOOK_PAGE_TURN, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.ENTITY_FIREWORK_ROCKET_BLAST, Sound.BLOCK_ENCHANTMENT_TABLE_USE),
        BLOOM(0x83E89A, Material.OAK_LEAVES, Particle.CHERRY_LEAVES,
                Sound.BLOCK_ROOTED_DIRT_BREAK, Sound.BLOCK_WOOD_BREAK, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.BLOCK_AZALEA_LEAVES_STEP),
        RUIN(0xFF4939, Material.MAGMA_BLOCK, Particle.SMALL_FLAME,
                Sound.ENTITY_GENERIC_EXPLODE, Sound.ITEM_GOAT_HORN_SOUND_0, Sound.BLOCK_BASALT_BREAK, Sound.BLOCK_FIRE_EXTINGUISH),
        MONARCH(0xAD52FF, Material.CRYING_OBSIDIAN, Particle.SOUL_FIRE_FLAME,
                Sound.ENTITY_WARDEN_ATTACK_IMPACT, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, Sound.ENTITY_PHANTOM_FLAP, Sound.BLOCK_SCULK_CATALYST_BLOOM),
        VERDICT(0xFFD25A, Material.GOLD_BLOCK, Particle.END_ROD,
                Sound.ITEM_MACE_SMASH_GROUND_HEAVY, Sound.BLOCK_BELL_USE, Sound.ITEM_ARMOR_EQUIP_GOLD, Sound.BLOCK_AMETHYST_BLOCK_CHIME),
        SERPENT(0x9B5CFF, Material.CRYING_OBSIDIAN, Particle.REVERSE_PORTAL,
                Sound.BLOCK_CHAIN_BREAK, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.BLOCK_CHAIN_STEP, Sound.BLOCK_SLIME_BLOCK_STEP),
        ECLIPSE(0x8C6BFF, Material.BLACK_CONCRETE, Particle.SOUL,
                Sound.ENTITY_WARDEN_HEARTBEAT, Sound.BLOCK_BEACON_DEACTIVATE, Sound.ITEM_BOOK_PAGE_TURN, Sound.BLOCK_SCULK_CATALYST_BLOOM),
        SOLAR(0xFF6028, Material.MAGMA_BLOCK, Particle.SMALL_FLAME,
                Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, Sound.BLOCK_LAVA_POP, Sound.ENTITY_BLAZE_SHOOT, Sound.BLOCK_FIRE_EXTINGUISH),
        TIME(0x9FD8FF, Material.LIGHT_BLUE_STAINED_GLASS, Particle.ENCHANT,
                Sound.BLOCK_GLASS_HIT, Sound.BLOCK_BELL_RESONATE, Sound.BLOCK_NOTE_BLOCK_HAT, Sound.BLOCK_AMETHYST_BLOCK_CHIME),
        GRAVITY(0xB070FF, Material.OBSIDIAN, Particle.REVERSE_PORTAL,
                Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, Sound.BLOCK_BEACON_DEACTIVATE, Sound.ENTITY_SHULKER_SHOOT, Sound.BLOCK_AMETHYST_BLOCK_RESONATE),
        UPLINK(0x5FE3FF, Material.CYAN_STAINED_GLASS, Particle.ELECTRIC_SPARK,
                Sound.ENTITY_SHULKER_BULLET_HIT, Sound.BLOCK_NOTE_BLOCK_BIT, Sound.BLOCK_BEACON_POWER_SELECT, Sound.BLOCK_FIRE_EXTINGUISH),
        WIND(0xE8F4FF, Material.LIGHT_GRAY_STAINED_GLASS, Particle.SMALL_GUST,
                Sound.ENTITY_PLAYER_ATTACK_SWEEP, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.ITEM_ARMOR_EQUIP_IRON, Sound.ENTITY_BREEZE_IDLE_AIR),
        HELL(0xFF3A1C, Material.BLACKSTONE, Particle.SMALL_FLAME,
                Sound.BLOCK_CHAIN_BREAK, Sound.ITEM_FIRECHARGE_USE, Sound.BLOCK_CHAIN_HIT, Sound.BLOCK_FIRE_EXTINGUISH),
        /** Wyrmspine Glaive (End): dragon bone and violet breath. */
        WYRM(0xB64BFF, Material.BONE_BLOCK, Particle.WITCH,
                Sound.ENTITY_ENDER_DRAGON_HURT, Sound.BLOCK_END_PORTAL_FRAME_FILL, Sound.ENTITY_ENDER_DRAGON_FLAP, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE),
        /** Orrery of the Hollow Star (End): lavender shulker shell around a teal star. */
        SHELL(0xC9A4E8, Material.PURPUR_BLOCK, Particle.GLOW,
                Sound.ENTITY_SHULKER_BULLET_HIT, Sound.BLOCK_AMETHYST_BLOCK_CHIME, Sound.ENTITY_SHULKER_CLOSE, Sound.ENTITY_SHULKER_OPEN);

        final int rgb;
        final Material material;
        final Particle particle;
        final Sound hit, tone, edge, decay;
        Theme(int rgb, Material material, Particle particle, Sound hit, Sound tone, Sound edge, Sound decay) {
            this.rgb = rgb; this.material = material; this.particle = particle;
            this.hit = hit; this.tone = tone; this.edge = edge; this.decay = decay;
        }
    }

    /** Three moving edge points below the eyes: no persistent entity and no constant idle sound. */
    static void idle(org.bukkit.entity.Player p, long now, Theme theme, boolean charged) {
        if (now % 8 != 0) return;
        Location hand = MFx.hand(p).add(p.getLocation().getDirection().setY(0).multiply(0.35));
        for (int i = 0; i < 3; i++) {
            double angle = now * 0.06 + i * 0.7;
            Location edge = hand.clone().add(Math.cos(angle) * 0.16, -0.3 + i * 0.18, Math.sin(angle) * 0.16);
            MFx.dust(edge, 0x16121E, 0.7f, 1, 0);
            MFx.dust(edge.clone().add(0, 0.035, 0), theme.rgb, charged ? 0.65f : 0.4f, 1, 0);
        }
    }

    /** Inclined open orbit. Geometry is deterministic and bounded, so even a large event stays sparse. */
    static void orbit(Location center, double radius, double tilt, double phase, int rgb, int points) {
        int count = Math.max(6, Math.min(32, points));
        for (int i = 0; i < count; i++) {
            double a = phase + i * Math.PI * 2 / count;
            Location edge = center.clone().add(Math.cos(a) * radius, Math.sin(a) * radius * Math.sin(tilt),
                    Math.sin(a) * radius * Math.cos(tilt));
            MFx.dust(edge, 0x15101F, 1.05f, 1, 0);
            MFx.dust(edge.clone().add(0, 0.045, 0), rgb, i % 4 == 0 ? 0.85f : 0.5f, 1, 0);
        }
    }

    /** Sparse helical accents keep a narrow pillar readable without filling its cross-section. */
    static void column(Cine.Cast c, Location at, double radius, double height, int life, int rgb) {
        Location base = at.clone();
        MFx.start(c.p, age -> {
            if (c.cancelled || age >= life || !base.isChunkLoaded()) return false;
            if (age % 3 == 0) for (int i = 0; i < 8; i++) {
                double y = height * i / 8;
                double a = age * 0.16 + i * 0.9;
                MFx.dust(base.clone().add(Math.cos(a) * radius, y, Math.sin(a) * radius), rgb, 0.6f, 1, 0);
            }
            return true;
        });
    }

    /** A brief gathering cue for instantaneous defenses/procs, without delaying their gameplay activation. */
    static void cue(Cine.Cast c, Location at, double radius, int ticks, Theme theme) {
        Location center = at.clone();
        MFx.start(c.p, age -> {
            if (age >= ticks) return false;
            double r = radius * (1 - age / (double) ticks);
            if (age % 2 == 0) MFx.ring(center, r, 10, l -> MFx.dust(l, theme.rgb, 0.65f, 1, 0));
            return true;
        });
        MFx.sound(center, theme.edge, 0.35f, 1.7f);
    }

    /** Defense mechanics stay immediate while their visual shell gathers and locks into place a few frames later. */
    static void awaken(Cine.Cast c, Location at, double radius, int ticks, Theme theme) {
        Location center = at.clone();
        cue(c, center, radius, ticks, theme);
        MFx.later(c.p, ticks, () -> contact(c, center, radius, theme, true));
    }

    /** Contact followed by drifting themed debris. Small/multi-target contacts use no new displays. */
    static void contact(Cine.Cast c, Location at, double radius, Theme theme, boolean props) {
        if (props) Cine.impact(c, at, radius, theme.rgb, theme.particle, theme.material, 2,
                theme.hit, 0.65f, theme.tone, 1.15f, theme.edge, 0.8f);
        else {
            MFx.flash(at, theme.rgb);
            MFx.fx(theme.particle, at, 7, radius * 0.25, 0.04);
            MFx.sound(at, theme.hit, 0.45f, 1.35f);
            MFx.sound(at, theme.tone, 0.3f, 1.6f);
            MFx.quake(at, radius + 4, 1);
        }
        aftermath(c, at, radius, props ? 26 : 12, theme, props ? 3 : 0);
    }

    /** Reuses a small set of displays for the whole aftermath; no entity spawning in its tick loop. */
    static void aftermath(Cine.Cast c, Location at, double radius, int life, Theme theme, int count) {
        List<Display> props = new ArrayList<>();
        Location base = Cine.groundUnder(at);
        for (int i = 0; theme == Theme.FATE && i < count && c.room(1); i++) {
            ItemDisplay prop = MFx.item(MFx.flat0(base), FoolsDeck.art(i % 2 == 0 ? "back" : "fool"), 0.65f);
            prop.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            props.add(MFx.own(c.p, prop));
        }
        MFx.start(c.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age >= life || !base.isChunkLoaded()) return false;
                float fade = 1 - age / (float) life;
                if (age % 4 == 0) {
                    MFx.fx(theme.particle, base.clone().add(0, 0.35, 0), 3, radius * 0.3, 0.01);
                    for (int i = 0; i < 3; i++) {
                        double a = i * Math.PI * 2 / 3 + 0.12;
                        Location edge = base.clone().add(Math.cos(a) * radius * fade, 0.08, Math.sin(a) * radius * fade);
                        // Broken drifting strokes rather than spokes carpeting the entire battlefield.
                        MFx.dust(edge, theme.rgb, 0.6f * fade + 0.2f, 1, 0);
                        MFx.dust(edge.clone().add(0, 0.15, 0), 0x16121E, 0.85f * fade, 1, 0);
                    }
                }
                if (age % 2 == 0) for (int i = 0; i < props.size(); i++) {
                    Display d = props.get(i);
                    if (!d.isValid()) continue;
                    double a = i * Math.PI * 2 / props.size() + age * 0.045;
                    double y = 0.25 + age * 0.025;
                    d.teleport(MFx.flat0(base).add(Math.cos(a) * radius * 0.55, y, Math.sin(a) * radius * 0.55));
                    float size = 0.7f * fade;
                    Vector3f scale = new Vector3f(size);
                    MFx.shape(d, new Vector3f(),
                            new Quaternionf().rotateXYZ(age * 0.07f, (float) a, i * 0.7f), scale, 2);
                }
                return true;
            }
            @Override public void end() { props.forEach(MFx::remove); }
        });
    }

    /** Long-lived architectural halo, reserved before repeated ultimate hits can spend their remaining allowance. */
    static Runnable halo(Cine.Cast c, Location at, double radius, int life, Theme theme, int count) {
        List<BlockDisplay> ribs = new ArrayList<>();
        boolean[] active = {true};
        for (int i = 0; i < count && c.room(1); i++) {
            BlockDisplay rib = MFx.own(c.p, MFx.block(MFx.flat0(at), theme.material, 0.02f, 0.02f, 0.02f, Color.fromRGB(theme.rgb)));
            rib.setViewRange(4);
            ribs.add(rib);
        }
        MFx.start(c.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (!active[0] || age >= life || !at.isChunkLoaded()) return false;
                double growth = Math.min(1, (age + 1) / 30.0);
                if (age % 3 == 0) for (int i = 0; i < ribs.size(); i++) {
                    double a = i * Math.PI * 2 / ribs.size() + age * (age < 30 ? 0.002 : 0.012);
                    Location from = at.clone().add(Math.cos(a) * radius * growth, 0, Math.sin(a) * radius * growth);
                    Location to = at.clone().add(Math.cos(a + 0.45) * radius * growth, 0, Math.sin(a + 0.45) * radius * growth);
                    MFx.stretch(ribs.get(i), from, to, (float) (0.065 * growth), 3);
                    MFx.fx(theme.particle, from, 1, 0.1, 0);
                }
                return true;
            }
            @Override public void end() { ribs.forEach(MFx::remove); }
        });
        return () -> { active[0] = false; ribs.forEach(MFx::remove); };
    }
}
