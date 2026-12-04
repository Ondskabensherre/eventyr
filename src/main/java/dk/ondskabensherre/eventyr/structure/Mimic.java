package dk.ondskabensherre.eventyr.structure;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * A chest that bites: an invisible husk wearing a chest BlockDisplay that follows it and snaps its "jaw" (the whole
 * chest pitches back) when it attacks or is hit. Killing it drops the chest's loot table twice. If it is unloaded or the
 * plugin disables, the chest is put back (still a mimic).
 */
final class Mimic {

    static final org.bukkit.NamespacedKey CHEST_KEY = Keys.key("mimic");
    static final org.bukkit.NamespacedKey MOB_KEY = Keys.key("mimic_mob");

    final Husk body;
    final BlockDisplay shell;
    final String lootTable;
    final Location origin;
    final BlockFace facing;
    private int snapTicks;
    private int age;

    private Mimic(Husk body, BlockDisplay shell, String lootTable, Location origin, BlockFace facing) {
        this.body = body;
        this.shell = shell;
        this.lootTable = lootTable;
        this.origin = origin;
        this.facing = facing;
    }

    /** Turns the chest block into a mimic; the caller removes the block afterwards. */
    static Mimic reveal(Block block, String lootTable) {
        BlockFace facing = block.getBlockData() instanceof Directional d ? d.getFacing() : BlockFace.SOUTH;
        Location at = block.getLocation().add(0.5, 0, 0.5);
        at.setYaw(yawOf(facing));
        Husk husk = block.getWorld().spawn(at, Husk.class, h -> {
            h.setInvisible(true);
            h.setSilent(true);
            h.setPersistent(false);
            h.setCanPickupItems(false);
            h.getEquipment().clear();
            h.customName(net.kyori.adventure.text.Component.text("Mimic"));
            h.setCustomNameVisible(false);
            attr(h, Attribute.MAX_HEALTH, 40);
            h.setHealth(40);
            attr(h, Attribute.ATTACK_DAMAGE, 7);
            attr(h, Attribute.MOVEMENT_SPEED, 0.3);
            attr(h, Attribute.SCALE, 0.55);
            attr(h, Attribute.FOLLOW_RANGE, 24);
            h.getPersistentDataContainer().set(MOB_KEY, PersistentDataType.STRING, lootTable);
        });
        BlockData chest = Material.CHEST.createBlockData();
        if (chest instanceof Directional d) d.setFacing(BlockFace.SOUTH);
        BlockDisplay shell = block.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setBlock(chest);
            d.setPersistent(false);
            d.setTeleportDuration(2);
            d.setInterpolationDuration(2);
            d.setBrightness(null);
            d.setShadowRadius(0.45f);
            d.setTransformation(pose(0));
        });
        Mimic m = new Mimic(husk, shell, lootTable, block.getLocation(), facing);
        m.snap();
        return m;
    }

    private static void attr(LivingEntity e, Attribute a, double v) {
        AttributeInstance i = e.getAttribute(a);
        if (i != null) i.setBaseValue(v);
    }

    private static float yawOf(BlockFace f) {
        return switch (f) {
            case NORTH -> 180f;
            case EAST -> -90f;
            case WEST -> 90f;
            default -> 0f;
        };
    }

    /** Chest centered on the body, tipped back by {@code open} (0..1) like a jaw. */
    private static Transformation pose(float open) {
        float pitch = -0.6f * open;
        return new Transformation(new Vector3f(-0.5f, 0.05f * open, -0.5f + 0.25f * open),
                new AxisAngle4f(pitch, 1, 0, 0), new Vector3f(1, 1, 1), new AxisAngle4f());
    }

    void snap() {
        snapTicks = 6;
        shell.setInterpolationDelay(0);
        shell.setTransformation(pose(1));
        Location l = body.getLocation();
        l.getWorld().playSound(l, Sound.BLOCK_CHEST_CLOSE, 1f, 0.6f);
        l.getWorld().playSound(l, Sound.ENTITY_EVOKER_FANGS_ATTACK, 0.7f, 1.3f);
        l.getWorld().spawnParticle(Particle.BLOCK, l.clone().add(0, 0.6, 0), 8, 0.3, 0.2, 0.3, Material.OAK_PLANKS.createBlockData());
    }

    /** Follows the body; returns false when the mimic is gone. */
    boolean tick() {
        if (!body.isValid() || body.isDead()) return false;
        age++;
        Location l = body.getLocation();
        shell.teleport(l);
        if (snapTicks > 0 && --snapTicks == 3) {
            shell.setInterpolationDelay(0);
            shell.setTransformation(pose(0));
        }
        if (age % 50 == 0 && body.getTarget() == null) {
            l.getWorld().playSound(l, Sound.BLOCK_CHEST_OPEN, 0.5f, 0.5f);
            shell.setInterpolationDelay(0);
            shell.setTransformation(pose(0.4f));
            snapTicks = 5;
        }
        return true;
    }

    /** Removes the entities and puts the chest back where it stood (still a mimic). */
    void restore() {
        remove();
        Block b = origin.getBlock();
        if (!b.getType().isAir()) return;
        BlockData data = Material.CHEST.createBlockData();
        if (data instanceof Directional d) d.setFacing(facing);
        b.setBlockData(data, false);
        if (b.getState(false) instanceof Chest c) {
            c.getPersistentDataContainer().set(CHEST_KEY, PersistentDataType.STRING, lootTable);
            c.update();
        }
    }

    void remove() {
        if (shell.isValid()) shell.remove();
        if (body.isValid()) body.remove();
    }

    static boolean isBody(org.bukkit.entity.Entity e) {
        return e.getPersistentDataContainer().has(MOB_KEY, PersistentDataType.STRING);
    }
}
