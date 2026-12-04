package dk.ondskabensherre.eventyr.ascend;

import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The living part of the forge: the lectern-altar model, two tilted rune rings turning like an armillary, the wide
 * crown halo, a soft light shaft from the oculus, the click target and the ambient particles.
 * Everything here is a non-persistent display entity, spawned only while a player is near and removed when the last
 * one leaves, so a crash or restart can never leave orphans. Ten idle displays, one Interaction; ceremonies peak
 * at nineteen displays. Particle budget: about 15 per 10 ticks; transforms every 3 ticks.
 */
final class Shrine {
    static final NamespacedKey FX = Keys.key("ascend_fx");
    static final float ALTAR_SCALE = 2.0f;
    static final float OUTER_SCALE = 4.6f, INNER_SCALE = 3.0f, HALO_SCALE = 7.5f;
    static final int MAX_DISPLAYS = 24;

    final World world;
    final int x, y, z;
    final ForgePlan plan;
    private ItemDisplay altar, book, ringA, ringB, halo, shaft;
    private Interaction click;
    private final List<Entity> extras = new ArrayList<>();
    private double spin;
    /** Ceremony controls: spin multiplier, extra lift of the gyro rings, gyro scale, halo drop and shaft width. */
    double boost = 1, lift = 0, gyroScale = 1, haloDrop = 0, shaftWidth = 1, lock = 0;
    private int displays;
    private int age;

    Shrine(World world, int x, int y, int z, ForgePlan plan) {
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.plan = plan;
    }

    Location at(Vector v) {
        return new Location(world, x + v.getX() + 0.5, y + v.getY(), z + v.getZ() + 0.5);
    }

    Location altarTop() {
        return at(plan.altar).add(0, 20 * ALTAR_SCALE / 16.0 + 0.1, 0);
    }

    boolean spawned() {
        return altar != null && altar.isValid();
    }

    boolean owns(Entity e) {
        return e != null && (e.equals(click) || e.equals(altar));
    }

    boolean near(Location l, double r) {
        return l.getWorld() == world && l.distanceSquared(at(plan.altar)) <= r * r;
    }

    static ItemStack model(String id) {
        ItemStack s = new ItemStack(Material.PAPER);
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", id));
        return s;
    }

    static <T extends Entity> T tag(T e) {
        e.setPersistent(false);
        e.getPersistentDataContainer().set(FX, PersistentDataType.BYTE, (byte) 1);
        return e;
    }

    ItemDisplay display(Location at, String model, float viewRange, Consumer<ItemDisplay> extra) {
        if (displays >= MAX_DISPLAYS) throw new IllegalStateException("Ascend Forge display budget exceeded");
        displays++;
        return world.spawn(at, ItemDisplay.class, d -> {
            tag(d);
            d.setItemStack(model(model));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(viewRange);
            d.setShadowRadius(0);
            d.setTeleportDuration(3);
            // Huge scaled models must not disappear when their origin is offscreen.
            d.setDisplayWidth(model.equals("ascend_halo") ? 24f : model.equals("ascend_ring") ? 18f : 8f);
            d.setDisplayHeight(model.equals("ascend_beam") ? 160f : 18f);
            if (extra != null) extra.accept(d);
        });
    }

    void spawn() {
        if (spawned()) return;
        despawn();
        Location a = at(plan.altar);
        altar = display(a, "ascend_altar", 1.5f, d -> d.setTransformation(new Transformation(
            new Vector3f(0, 0.5f * ALTAR_SCALE, 0), new Quaternionf(), new Vector3f(ALTAR_SCALE), new Quaternionf())));
        book = display(a, "ascend_book", 1.5f, null);
        ringA = display(at(plan.gyro), "ascend_ring", 2f, null);
        ringB = display(at(plan.gyro), "ascend_ring", 2f, null);
        halo = display(at(plan.halo), "ascend_halo", 3f, null);
        Location top = altarTop().add(0, 0.6, 0);
        float len = (float) (at(plan.oculus).getY() + 1 - top.getY());
        shaft = display(top, "ascend_beam", 3f, d -> d.setTransformation(shaftTransform(len, 1)));
        for (Vector p : plan.obelisks) extras.add(display(at(p), "ascend_obelisk", 1.5f, d -> d.setTransformation(
            new Transformation(new Vector3f(0, 1, 0), new Quaternionf(), new Vector3f(2), new Quaternionf()))));
        click = world.spawn(a, Interaction.class, i -> {
            tag(i);
            i.setInteractionWidth(2.4f);
            i.setInteractionHeight(4.2f);
            i.setResponsive(true);
        });
        update(0);
    }

    private Transformation shaftTransform(float len, double width) {
        float w = (float) (0.9 * width);
        return new Transformation(new Vector3f(0, len / 2f, 0), new Quaternionf(), new Vector3f(w, len, w), new Quaternionf());
    }

    void despawn() {
        for (Entity e : new Entity[] {altar, book, ringA, ringB, halo, shaft, click}) if (e != null && e.isValid()) e.remove();
        for (Entity e : extras) if (e.isValid()) e.remove();
        extras.clear();
        altar = book = ringA = ringB = halo = shaft = null;
        displays = 0;
        click = null;
    }

    /** Ceremony entities that must also go when the shrine is torn down. */
    <T extends Entity> T track(T e) {
        if (e instanceof org.bukkit.entity.TextDisplay) {
            if (displays >= MAX_DISPLAYS) { e.remove(); throw new IllegalStateException("Ascend Forge display budget exceeded"); }
            displays++;
        }
        extras.add(e);
        return e;
    }

    void untrack(Entity e) {
        if (extras.remove(e) && e instanceof Display) displays--;
    }

    /** Every tick while spawned. Transforms are re-sent every 3 ticks and interpolated by the client. */
    void tick(boolean ambient) {
        age++;
        spin += 1.4 * boost;
        if (age % 3 == 0) update(3);
        if (ambient && age % 10 == 0) particles();
    }

    private void update(int interp) {
        if (!spawned()) return;
        double rad = Math.toRadians(spin);
        float bob = (float) (Math.sin(age * 0.05) * 0.18);
        float g = (float) gyroScale;
        float free = (float) (1 - lock);
        ring(ringA, new Quaternionf().rotateX((float) Math.toRadians(24) * free).rotateY((float) rad), OUTER_SCALE * g, bob * free + (float) lift + (float) lock * .42f, interp);
        ring(ringB, new Quaternionf().rotateZ((float) Math.toRadians(-36) * free).rotateY((float) (-rad * 1.6)), INNER_SCALE * g, -bob * .6f * free + (float) lift - (float) lock * .42f, interp);
        ring(halo, new Quaternionf().rotateY((float) (rad * -0.35)), HALO_SCALE, (float) (-haloDrop + Math.sin(age * 0.03) * .12 * free), interp);
        if (book != null && book.isValid()) {
            book.setInterpolationDelay(0);
            book.setInterpolationDuration(interp);
            book.setTransformation(new Transformation(new Vector3f(0, 3.1f + bob * .35f, 0),
                new Quaternionf().rotateX((float) Math.toRadians(12)), new Vector3f(1.8f), new Quaternionf()));
        }
        if (shaft != null && shaft.isValid()) {
            float len = (float) (at(plan.oculus).getY() + 1 - shaft.getLocation().getY());
            double pulse = shaftWidth * (0.85 + 0.15 * Math.sin(age * 0.08));
            shaft.setInterpolationDelay(0);
            shaft.setInterpolationDuration(interp);
            shaft.setTransformation(shaftTransform(len, pulse));
        }
    }

    private static void ring(ItemDisplay d, Quaternionf rot, float scale, float dy, int interp) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(interp);
        d.setTransformation(new Transformation(new Vector3f(0, dy, 0), rot, new Vector3f(scale), new Quaternionf()));
    }

    static final Particle.DustOptions GOLD_DUST = new Particle.DustOptions(Color.fromRGB(0xFFD66B), 1.1f);
    static final Particle.DustOptions PALE_DUST = new Particle.DustOptions(Color.fromRGB(0xFFF1B8), 0.8f);

    /** Ambient: rising motes at the pylons and spires, light falling through the oculus, runes on the floor ring. */
    private void particles() {
        for (Vector p : plan.pylons) world.spawnParticle(Particle.END_ROD, at(p).add(0, 0.6, 0), 0, 0, 0.06, 0, 1);
        for (Vector p : plan.spires) world.spawnParticle(Particle.WAX_OFF, at(p).add(0, 0.2, 0), 1, 0.15, 0.2, 0.15, 0);
        Location o = at(plan.oculus);
        for (int i = 0; i < 3; i++) {
            Location s = o.clone().add((Math.random() - 0.5) * 1.6, -0.2, (Math.random() - 0.5) * 1.6);
            world.spawnParticle(Particle.END_ROD, s, 0, 0, -0.09, 0, 1);
        }
        Location top = altarTop();
        world.spawnParticle(Particle.ENCHANT, top.clone().add(0, 0.6, 0), 2, 0.4, 0.3, 0.4, 0.4);
        for (int i = 0; i < 2; i++) {
            double a = Math.random() * Math.PI * 2;
            world.spawnParticle(Particle.DUST, at(new Vector(Math.cos(a) * 7.5, 1.1, Math.sin(a) * 7.5)), 1, 0.1, 0.02, 0.1, 0, GOLD_DUST);
        }
    }

    /** Is any player within this horizontal distance of the altar? */
    boolean watched(double r) {
        Location c = at(plan.altar);
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - c.getX(), dz = l.getZ() - c.getZ();
            if (Math.abs(l.getY() - c.getY()) <= 48 && dx * dx + dz * dz <= r * r) return true;
        }
        return false;
    }

    boolean chunkLoaded() {
        return world.isChunkLoaded(x >> 4, z >> 4);
    }
}
