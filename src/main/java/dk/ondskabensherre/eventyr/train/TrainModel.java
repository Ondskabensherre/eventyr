package dk.ondskabensherre.eventyr.train;

import dk.ondskabensherre.eventyr.Eventyr;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One sky train in the world: a steam-and-crystal locomotive (body, a flickering firebox, a spinning crystal and two
 * coupling rods that turn with the wheels), an open observation car with the seat and a floor hatch, a tail car, and
 * a pool of glowing rail pieces that build themselves in front of the train and are recycled from behind. 22 display
 * entities in all (the DEV.md budget is 24), none persistent, all tagged {@link #TAG}. The car bodies are item models
 * from the resource pack ({@code eventyr:train_*}, tools/pack_trains.py) drawn nose toward model -Z, so an item
 * display (which turns its model half a circle) faces its entity yaw.
 */
final class TrainModel {

    static final String TAG = "eventyr_train";
    /** Model scale of every car (one model unit = 1/16 block * SCALE). */
    static final float SCALE = 2.4f;
    private static final float U = SCALE / 16f, GEM = SCALE * 0.6f;
    /** Distances back from the nose (blocks): loco centre, first car centre (the seat), tail car centre, tail end. */
    static final double LOCO = 3.6, SEAT = 10.85, TAIL = 18.1, END = 21.55;
    private static final double HALF_LOCO = 2.9, HALF_CAR = 2.6;
    /** Rail piece length (24 model units) and how many pieces exist. */
    static final double RAIL = 24 * U;
    private static final int RAILS = 12;
    /** Seat height above the rail (floor top at model y 13, plus the rider's sitting offset). */
    private static final double FLOOR = 5 * U, SEAT_UP = 0.62;
    private static final double WHEEL_R = 4.5 * U, CRANK = 2.4 * U;
    private static final int GLOW_RGB = 0x7FE9FF;

    private final World world;
    private final List<Entity> all = new ArrayList<>();
    private final ItemDisplay loco, furnace, crystal, rodL, rodR, car, tail, seat;
    private final BlockDisplay hatchL, hatchR;
    private final ItemDisplay[] rails = new ItemDisplay[RAILS];
    private final long[] railK = new long[RAILS];
    private final int[] railGrow = new int[RAILS];
    private double crank, spin;
    private int age, chug, lastClack = Integer.MIN_VALUE;
    private boolean hatchOpen, fading;

    TrainModel(Location at) {
        world = at.getWorld();
        Location base = flat(at);
        loco = item(base, "train_loco", SCALE, false);
        furnace = item(base, "train_furnace", SCALE, true);
        crystal = item(base, "train_crystal", GEM, true);
        rodL = item(base, "train_rod", SCALE, false);
        rodR = item(base, "train_rod", SCALE, false);
        car = item(base, "train_car", SCALE, false);
        tail = item(base, "train_car_tail", SCALE, false);
        seat = spawn(base, ItemDisplay.class, d -> d.setTeleportDuration(2));
        hatchL = hatch(base);
        hatchR = hatch(base);
        for (int i = 0; i < RAILS; i++) {
            rails[i] = item(base, "train_rail", SCALE, true);
            rails[i].setTeleportDuration(0);
            rails[i].setTransformation(tiny());
            railK[i] = Long.MIN_VALUE;
        }
        setHatch(false, 0);
    }

    // ------------------------------------------------------------------ spawning

    private <T extends Entity> T spawn(Location at, Class<T> type, java.util.function.Consumer<T> init) {
        T e = world.spawn(at, type, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            if (d instanceof Display disp) {
                disp.setViewRange(2.5f);
                disp.setTeleportDuration(2);
            }
            init.accept(d);
        });
        all.add(e);
        return e;
    }

    private ItemDisplay item(Location at, String model, float scale, boolean bright) {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", model));
        return spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(stack);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
            if (bright) d.setBrightness(new Display.Brightness(15, 15));
        });
    }

    private BlockDisplay hatch(Location at) {
        return spawn(at, BlockDisplay.class, d -> d.setBlock(Material.STRIPPED_SPRUCE_WOOD.createBlockData()));
    }

    private static Transformation tiny() {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.001f, 0.001f, 0.001f), new Quaternionf());
    }

    private static Location flat(Location l) {
        Location c = l.clone();
        c.setYaw(0);
        c.setPitch(0);
        return c;
    }

    // ------------------------------------------------------------------ geometry

    static float yaw(Vector d) {
        return (float) Math.toDegrees(Math.atan2(-d.getX(), d.getZ()));
    }

    static float pitch(Vector d) {
        return (float) Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, d.getY()))));
    }

    /** The rotation a display renders with for this yaw/pitch (FIXED billboard). */
    static Quaternionf rot(float yaw, float pitch) {
        return new Quaternionf().rotationYXZ((float) Math.toRadians(-yaw), (float) Math.toRadians(pitch), 0f);
    }

    private Location loc(Vector p, float yaw, float pitch) {
        return new Location(world, p.getX(), p.getY(), p.getZ(), yaw, pitch);
    }

    private static Vector off(Vector base, Quaternionf q, double x, double y, double z) {
        Vector3f v = q.transform(new Vector3f((float) x, (float) y, (float) z));
        return base.clone().add(new Vector(v.x, v.y, v.z));
    }

    /** Where the seat (and so the rider) is for a nose at {@code s}. */
    static Vector seatPoint(TrainPath path, double s) {
        return path.at(s - SEAT);
    }

    // ------------------------------------------------------------------ posing

    /** One pose of the whole train with its nose at arc length {@code s}, moving {@code v} blocks per tick. */
    void pose(TrainPath path, double s, double v) {
        age++;
        double cl = s - LOCO;
        Vector lp = path.at(cl);
        Vector ld = path.at(cl + HALF_LOCO).subtract(path.at(cl - HALF_LOCO));
        if (ld.lengthSquared() < 1e-6) ld = path.dir(cl);
        ld.normalize();
        float ly = yaw(ld), lpit = pitch(ld);
        Quaternionf lq = rot(ly, lpit);
        Location ll = loc(lp, ly, lpit);
        loco.teleport(ll);
        furnace.teleport(ll);

        // the crystal on the boiler spins; the coupling rods follow a crank on the driving wheels
        spin += 0.12 + v * 0.05;
        crystal.teleport(loc(off(lp, lq, 0, 20.5 * U, 0), ly, lpit));
        if (age % 3 == 0) {
            crystal.setInterpolationDelay(0);
            crystal.setInterpolationDuration(3);
            crystal.setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotationY((float) spin),
                    new Vector3f(GEM, GEM, GEM), new Quaternionf()));
        }
        crank += Math.min(1.1, v / WHEEL_R);
        rodL.teleport(loc(off(lp, lq, 8.6 * U, 4 * U + CRANK * Math.sin(crank), -4.5 * U + CRANK * Math.cos(crank)), ly, lpit));
        rodR.teleport(loc(off(lp, lq, -8.6 * U, 4 * U + CRANK * Math.sin(crank + Math.PI / 2), -4.5 * U + CRANK * Math.cos(crank + Math.PI / 2)), ly, lpit));

        Vector cp = car(car, path, s - SEAT);
        Vector cd = path.at(s - SEAT + HALF_CAR).subtract(path.at(s - SEAT - HALF_CAR));
        if (cd.lengthSquared() < 1e-6) cd = path.dir(s - SEAT);
        cd.normalize();
        float cy = yaw(cd), cpit = pitch(cd);
        Quaternionf cq = rot(cy, cpit);
        seat.teleport(loc(off(cp, cq, 0, FLOOR + SEAT_UP, 0), cy, 0), TeleportFlag.EntityState.RETAIN_PASSENGERS);
        Location hl = loc(off(cp, cq, 0, FLOOR, 0), cy, cpit);
        hatchL.teleport(hl);
        hatchR.teleport(hl);
        car(tail, path, s - TAIL);

        flicker();
        smoke(lp, lq, v);
        clack(s, v);
    }

    private Vector car(ItemDisplay d, TrainPath path, double c) {
        Vector p = path.at(c);
        Vector dir = path.at(c + HALF_CAR).subtract(path.at(c - HALF_CAR));
        if (dir.lengthSquared() < 1e-6) dir = path.dir(c);
        dir.normalize();
        d.teleport(loc(p, yaw(dir), pitch(dir)));
        return p;
    }

    private void flicker() {
        if (age % 3 != 0) return;
        int b = 11 + ThreadLocalRandom.current().nextInt(5);
        furnace.setBrightness(new Display.Brightness(b, b));
    }

    private void smoke(Vector lp, Quaternionf lq, double v) {
        Vector stack = off(lp, lq, 0, 24.5 * U, 16 * U);
        int every = (int) Math.max(2, 9 - v * 3);
        if (age % every == 0) {
            Location at = new Location(world, stack.getX(), stack.getY(), stack.getZ());
            world.spawnParticle(Particle.LARGE_SMOKE, at, 3, 0.25, 0.15, 0.25, 0.03, null, true);
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at, 1, 0.1, 0.1, 0.1, 0.01, null, true);
            if (++chug % 2 == 0) {
                Vector fire = off(lp, lq, 0, 8.5 * U, -22 * U);
                Vector steam = off(lp, lq, 0, 3 * U, 15 * U);
                world.spawnParticle(Particle.SMALL_FLAME, new Location(world, fire.getX(), fire.getY(), fire.getZ()), 2, 0.25, 0.2, 0.05, 0.01, null, true);
                world.spawnParticle(Particle.CLOUD, new Location(world, steam.getX(), steam.getY(), steam.getZ()), 3, 0.7, 0.05, 0.5, 0.03, null, true);
            }
            if (v > 0.05) {
                float vol = (float) Math.min(1.1, 0.45 + v * 0.3);
                world.playSound(at, chug % 2 == 0 ? Sound.BLOCK_PISTON_CONTRACT : Sound.BLOCK_PISTON_EXTEND, SoundCategory.NEUTRAL, vol * 0.55f, 0.55f + (float) v * 0.12f);
                world.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.NEUTRAL, vol * 0.18f, 1.6f);
            }
        }
        if (age % 2 == 0) {
            Vector c = off(lp, lq, 0, 20.5 * U, 0);
            world.spawnParticle(Particle.END_ROD, new Location(world, c.getX(), c.getY() + 0.3, c.getZ()), 1, 0.25, 0.3, 0.25, 0.01, null, true);
        }
    }

    private void clack(double s, double v) {
        if (v < 0.08) return;
        int joint = (int) Math.floor((s - SEAT) / RAIL);
        if (joint != lastClack) {
            Vector p = seat.getLocation().toVector();
            Location at = new Location(world, p.getX(), p.getY(), p.getZ());
            if (lastClack != Integer.MIN_VALUE) {
                world.playSound(at, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, SoundCategory.NEUTRAL, 0.22f, 1.7f);
                world.playSound(at, Sound.BLOCK_CHAIN_STEP, SoundCategory.NEUTRAL, 0.35f, 1.3f);
            }
            lastClack = joint;
        }
    }

    // ------------------------------------------------------------------ rails

    /**
     * Keeps rail pieces under and ahead of the train: pieces whose index falls behind {@code from} move to the
     * front of the window. New pieces flash in with sparks; at a station they rise out of the ground
     * ({@code ground} = the height they rise from, or NaN on the move).
     */
    void rails(TrainPath path, double from, double ground, int stagger) {
        long k0 = (long) Math.floor(from / RAIL);
        for (int j = 0; j < RAILS; j++) {
            long k = k0 + j;
            int slot = (int) Math.floorMod(k, (long) RAILS);
            ItemDisplay d = rails[slot];
            if (railK[slot] == k) {
                if (railGrow[slot] > 0 && --railGrow[slot] == 0) grow(d);
                continue;
            }
            railK[slot] = k;
            double a = k * RAIL, b = a + RAIL;
            Vector pa = path.at(a), pb = path.at(b);
            Vector mid = pa.clone().add(pb).multiply(0.5);
            Vector dir = pb.clone().subtract(pa);
            if (dir.lengthSquared() < 1e-6) dir = path.dir(a);
            dir.normalize();
            Location to = loc(mid, yaw(dir), pitch(dir));
            d.setTeleportDuration(0);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(0);
            if (!Double.isNaN(ground)) {
                // rise out of the ground: full size, sunk below the platform, then glide up
                Location low = to.clone();
                low.setY(ground - 1.2);
                d.setTransformation(full());
                d.teleport(low);
                dust(low);
                int delay = 2 + j * stagger;
                float pitchUp = 0.8f + j * 0.05f;
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.TrainModel").runTaskLater(Eventyr.get(), () -> {
                    if (!d.isValid() || railK[slot] != k) return;
                    d.setTeleportDuration(14);
                    d.teleport(to);
                    sound(to, Sound.BLOCK_CHAIN_PLACE, 0.6f, pitchUp);
                }, delay);
            } else {
                d.setTransformation(tiny());
                d.teleport(to);
                railGrow[slot] = 1;
                if (j >= RAILS - 2) sparks(to);
            }
        }
    }

    private static Transformation full() {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(SCALE, SCALE, SCALE), new Quaternionf());
    }

    private void grow(ItemDisplay d) {
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(3);
        d.setTransformation(full());
    }

    private void sparks(Location at) {
        world.spawnParticle(Particle.ELECTRIC_SPARK, at, 6, 0.6, 0.1, 0.6, 0.05, null, true);
        world.spawnParticle(Particle.DUST, at, 4, 0.8, 0.1, 0.8, 0, new Particle.DustOptions(Color.fromRGB(GLOW_RGB), 1.4f), true);
        if (age % 4 == 0) world.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.NEUTRAL, 0.5f, 1.4f + ThreadLocalRandom.current().nextFloat() * 0.5f);
    }

    private void dust(Location at) {
        BlockData ground = at.clone().add(0, 0.6, 0).getBlock().getBlockData();
        if (ground.getMaterial().isAir()) ground = Material.GRAVEL.createBlockData();
        world.spawnParticle(Particle.BLOCK, at.clone().add(0, 1.2, 0), 10, 0.9, 0.1, 0.9, 0.1, ground, true);
    }

    // ------------------------------------------------------------------ hatch, rider, end

    /** Opens (or shuts) the floor hatch under the seat over {@code ticks}. */
    void setHatch(boolean open, int ticks) {
        hatchOpen = open;
        float w = 3 * U, l = 6 * U, t = 1.2f * U;
        for (int side = -1; side <= 1; side += 2) {
            BlockDisplay d = side < 0 ? hatchL : hatchR;
            // closed: the panel lies from the middle out to its hinge on the side of the hole, top flush with the floor
            Vector3f t0 = new Vector3f(side < 0 ? -w : 0, -t, -l / 2);
            Vector3f hinge = new Vector3f(side * w, 0, 0);
            Quaternionf r = open ? new Quaternionf().rotationZ((float) Math.toRadians(side * 95)) : new Quaternionf();
            Vector3f tr = new Vector3f(t0).sub(hinge);
            r.transform(tr);
            tr.add(hinge);
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformation(new Transformation(tr, r, new Vector3f(w, t, l), new Quaternionf()));
        }
    }

    boolean hatchOpen() {
        return hatchOpen;
    }

    ItemDisplay seat() {
        return seat;
    }

    /** Shrinks every part away over {@code ticks}; {@link #remove} afterwards. */
    void fade(int ticks) {
        if (fading) return;
        fading = true;
        for (Entity e : all) {
            if (!(e instanceof Display d) || !d.isValid() || e == seat) continue;
            Transformation t = d.getTransformation();
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(ticks);
            d.setTransformation(new Transformation(t.getTranslation(), t.getLeftRotation(), new Vector3f(0.001f, 0.001f, 0.001f), t.getRightRotation()));
        }
    }

    void remove() {
        for (Entity e : all) {
            e.eject();
            e.remove();
        }
        all.clear();
    }

    boolean valid() {
        return loco.isValid() && seat.isValid();
    }

    /** True if any part stands in this chunk. */
    boolean inChunk(World w, int cx, int cz) {
        if (!w.equals(world)) return false;
        for (Entity e : all) {
            Location l = e.getLocation();
            if (l.getBlockX() >> 4 == cx && l.getBlockZ() >> 4 == cz) return true;
        }
        return false;
    }

    Location seatLocation() {
        return seat.getLocation();
    }

    World world() {
        return world;
    }

    private void sound(Location at, Sound s, float vol, float pitch) {
        world.playSound(at, s, SoundCategory.NEUTRAL, vol, pitch);
    }
}
