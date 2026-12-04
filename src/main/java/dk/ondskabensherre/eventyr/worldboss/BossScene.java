package dk.ondskabensherre.eventyr.worldboss;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Phase-scaled sky monument, cosmetic floor fissures and reversible personal eclipse time. */
final class BossScene {
    private final WorldBossFight f;
    private final Display core;
    private final BlockDisplay rim;
    private final Map<UUID, SkyTime> times = new HashMap<>();
    private record SkyTime(Player player, long time, boolean relative) {}

    BossScene(WorldBossFight fight) {
        f = fight;
        Material m = switch (f.def.id) {
            case "nocthera" -> Material.BLACK_CONCRETE;
            case "kaelthyr" -> Material.SEA_LANTERN;
            case "gorrmoth" -> Material.MAGMA_BLOCK;
            case "aurelion" -> Material.SHROOMLIGHT;
            case "kragh" -> Material.REDSTONE_BLOCK;
            case "twin_wardens" -> Material.PACKED_ICE;
            default -> Material.MOSSY_COBBLESTONE;
        };
        boolean eclipse = f.def.id.equals("nocthera");
        boolean sea = f.def.id.equals("tidewrought_leviathan"), forge = f.def.id.equals("ashen_colossus");
        core = sea || forge ? WProps.item(f, sky(), sea ? "drowned_compass" : "embercrown_reliquary")
                : eclipse ? WProps.item(f, sky(), "worldboss_black_sun") : WProps.block(f, sky(), m, 3);
        rim = eclipse || sea || forge ? null : WProps.block(f, sky().add(0, 0, -0.3), Material.GOLD_BLOCK, 3.5f);
    }

    private Location sky() {
        Location l = f.ground.center().add(0, 18, 0);
        l.setY(Math.min(l.getY(), f.world().getMaxHeight() - 6));
        return l;
    }

    void tick(int death) {
        double phase = f.phaseIndex() + 1;
        float size = (float) ((2.5 + phase * 1.2) * (death < 0 ? 1 : Math.max(0.01, 1 - death / 55.0)));
        int age = (int) f.now();
        if (core != null && core.isValid()) {
            core.teleport(sky().subtract(0, death < 0 ? 0 : death * 0.08, 0));
            core.setInterpolationDelay(0);
            core.setTransformationMatrix(core instanceof ItemDisplay ? new Matrix4f().rotateZ(age * 0.007f).scale(size, size, 1)
                    : new Matrix4f().rotateZ(age * 0.012f).translate(-size / 2, -size / 2, -0.12f).scale(size, size, 0.24f));
        }
        if (rim != null && rim.isValid()) {
            float s = size * 1.12f;
            rim.setInterpolationDelay(0);
            rim.setTransformationMatrix(new Matrix4f().rotateZ(-age * 0.009f).translate(-s / 2, -s / 2, -0.15f).scale(s, s, 0.08f));
        }
        if (death >= 0) { restoreAll(); return; }
        if (age % 4 == 0) {
            // Decorative cracks never alter arena blocks or the height map.
            for (int spoke = 0; spoke <= f.phaseIndex(); spoke++) {
                double a = spoke * 2.399 + age * 0.0008;
                for (int i = 2; i < 11; i++) {
                    Location l = f.ground.center().add(Math.cos(a) * i, 0, Math.sin(a) * i);
                    l.setY(f.floorAt(l) + 0.04);
                    f.world().spawnParticle(Particle.DUST, l, 1, 0.12, 0, 0.12, 0, WFx.dust(f.color, 1.2f), true);
                }
            }
        }
        if (!f.def.id.equals("nocthera") || age % 10 != 0) return;
        Set<UUID> near = new HashSet<>();
        for (Player p : f.near()) {
            near.add(p.getUniqueId());
            times.computeIfAbsent(p.getUniqueId(), id -> new SkyTime(p,
                    p.isPlayerTimeRelative() ? p.getPlayerTimeOffset() : p.getPlayerTime(), p.isPlayerTimeRelative()));
            p.setPlayerTime(14000 + f.phaseIndex() * 1200, false);
        }
        for (UUID id : new HashSet<>(times.keySet())) if (!near.contains(id)) restore(id);
    }

    void restore(UUID id) {
        SkyTime time = times.remove(id);
        if (time != null) time.player().setPlayerTime(time.time(), time.relative());
    }

    void restoreAll() {
        for (UUID id : new HashSet<>(times.keySet())) restore(id);
    }
}
