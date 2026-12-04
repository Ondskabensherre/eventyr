package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Small MFx scenes for ordinary combat: two reusable warning props, a contact frame, then fading dust. */
public final class CombatFx {
    private CombatFx() {}

    public static final Set<String> POLISHED = Set.of("ground_slam", "sonic_blast", "earth_spikes", "ice_shards",
            "piercing_beam", "poison_cloud", "holy_smite", "fireball", "web_trap", "life_drain");

    public static final class Cue {
        private final List<BlockDisplay> parts = new ArrayList<>();
        private final int rgb;
        private boolean closed;

        public Cue(Location at, int rgb, int available) {
            this(at, rgb, available, "");
        }

        public Cue(Location at, int rgb, int available, String pattern) {
            this.rgb = rgb;
            if (available >= 2 && at.isChunkLoaded()) {
                Material material = switch (pattern) {
                    case "ground_slam" -> Material.POLISHED_DEEPSLATE;
                    case "sonic_blast" -> Material.SCULK;
                    case "earth_spikes" -> Material.DRIPSTONE_BLOCK;
                    case "ice_shards" -> Material.BLUE_ICE;
                    case "piercing_beam" -> Material.AMETHYST_BLOCK;
                    case "poison_cloud" -> Material.MOSS_BLOCK;
                    case "holy_smite" -> Material.QUARTZ_BLOCK;
                    case "fireball" -> Material.MAGMA_BLOCK;
                    case "web_trap" -> Material.COBWEB;
                    case "life_drain" -> Material.CRYING_OBSIDIAN;
                    default -> rgb == 0xB4E7FF ? Material.BLUE_ICE : Material.WHITE_STAINED_GLASS;
                };
                for (int i = 0; i < 2; i++) parts.add(MFx.block(at, material, 0.08f, 0.08f, 0.08f, Color.fromRGB(rgb)));
            }
            MFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.45f, 0.7f);
        }

        public int displays() { return parts.size(); }

        /** Bars rise into a pointed lane, or opposing edges of a contracting ground seal. */
        public void draw(Location at, Vector forward, double length, double width, double progress, boolean line) {
            if (closed || !at.isChunkLoaded()) return;
            Vector dir = forward.clone().setY(0);
            if (dir.lengthSquared() < 1e-6) dir.setZ(1);
            dir.normalize();
            Vector side = new Vector(-dir.getZ(), 0, dir.getX());
            float thick = (float) (0.045 + Math.min(1, progress) * 0.075);
            for (int i = 0; i < parts.size(); i++) {
                int sign = i == 0 ? -1 : 1;
                Location start = at.clone().add(side.clone().multiply(sign * width));
                Location end = line ? start.clone().add(dir.clone().multiply(length))
                        : at.clone().add(side.clone().multiply(sign * width * 0.25)).add(dir.clone().multiply(sign * width));
                start.add(0, 0.12 + (1 - progress) * 0.6, 0);
                end.setY(start.getY());
                if (start.isChunkLoaded() && end.isChunkLoaded() && parts.get(i).isValid())
                    MFx.stretch(parts.get(i), start, end, thick, 2);
            }
            if (progress > 0.75) MFx.dust(at.clone().add(0, 0.2, 0), 0xFFFFFF, 1.1f, 2, 0.12);
        }

        public void close() {
            if (closed) return;
            closed = true;
            parts.forEach(MFx::remove);
            parts.clear();
        }

        public void impact(Location at) { close(); burst(at, rgb); }
    }

    /** Particle-only aftermath: callers have already released their display budget before it starts. */
    public static void burst(Location point, int rgb) {
        Location at = point.clone();
        if (!at.isChunkLoaded()) return;
        MFx.flash(at.clone().add(0, 0.4, 0), rgb);
        MFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.75f, 0.65f);
        MFx.sound(at, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 0.55f, 0.85f);
        MFx.sound(at, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.4f, 1.2f);
        Cine.shake(at, 9, 1);
        MFx.start(age -> {
            if (age >= 12 || !at.isChunkLoaded()) return false;
            if (age % 3 == 0) MFx.ring(at.clone().add(0, 0.15, 0), 0.7 + age * 0.18, 12,
                    p -> MFx.dust(p, rgb, Math.max(0.5f, 1.4f - age * 0.07f), 1, 0.03));
            return true;
        });
    }

    /** Two heraldic plates, separate from equipment, reserved only for the four new rare champions. */
    public static final class Crest {
        private final LivingEntity base;
        private final List<BlockDisplay> parts = new ArrayList<>();
        public Crest(LivingEntity base, int rgb) {
            this.base = base;
            for (int i = 0; i < 2; i++) {
                BlockDisplay part = MFx.block(base.getLocation(), ShadowArmy.isShadow(base) ? Material.CRYING_OBSIDIAN : Material.AMETHYST_BLOCK,
                        0.16f, 0.42f, 0.16f, Color.fromRGB(rgb));
                ShadowArmy.link(part, base); parts.add(part);
            }
        }
        public void tick(long age) {
            if (!base.isValid() || base.isDead() || !base.getLocation().isChunkLoaded()) { close(); return; }
            for (int i = 0; i < parts.size(); i++) {
                double a = Math.toRadians(base.getBodyYaw()) + Math.PI * i;
                Location at = base.getLocation().add(Math.cos(a) * 0.48, base.getHeight() + 0.16 + Math.sin(age * 0.1) * 0.06,
                        Math.sin(a) * 0.48);
                if (parts.get(i).isValid() && at.isChunkLoaded()) parts.get(i).teleport(at);
            }
        }
        public void close() { parts.forEach(MFx::remove); parts.clear(); }
    }
}
