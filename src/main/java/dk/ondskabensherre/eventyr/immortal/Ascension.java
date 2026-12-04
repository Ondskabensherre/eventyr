package dk.ondskabensherre.eventyr.immortal;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ASCENSION, the Axiom's ultimate (Sneak + F), about 30 seconds:
 * <ol>
 *   <li>0-2 s: a seven-colour grid of 8 x 8 cells burns into the ground at the crosshair; a beacon hum rises.</li>
 *   <li>2-6 s: the caster's camera (riding an invisible display) shoots straight up past the clouds while the stars
 *       stretch into warp streaks; a wireframe hypercube with orbiting lights waits up there. Everyone else sees a
 *       pillar of light from the sky.</li>
 *   <li>6-9 s: the hypercube drops through rings of light into the middle of the grid; the grid flares rainbow.</li>
 *   <li>9 s: a white full-screen flash and the word ASCENSION for everyone near; the caster is back on the ground.</li>
 *   <li>9.5 s: a glitch frame and the hit: everything on the grid takes the damage.</li>
 *   <li>10-30 s: every cell is torn out of the ground and floats, tilted, with glowing edges, round a spinning
 *       wireframe cube; then they sink back and every block is put back exactly ({@link Terrain}).</li>
 * </ol>
 * One at a time on the whole server. Terrain work is time-budgeted per tick and the tick cost is logged.
 */
final class Ascension {

    static Ascension active;

    static final Key FONT = Key.key("eventyr", "immortal");
    static final String FLASH = "", GLITCH = "", WARP = "";

    private static final int GRID_END = 40, UP_END = 120, DROP_END = 180, HIT = 190;

    private final Player p;
    private final World w;
    private final Location centre;
    private final Location returnTo;
    private final Terrain terrain;
    private final int cell, perSide, floatEnd, end;
    private final double half;
    private final Fx.Cast cast;
    private final ImmortalModule module;
    private final Random rnd = new Random();

    private final List<BlockDisplay> grid = new ArrayList<>();
    private final List<Integer> gridDelay = new ArrayList<>();
    private final List<Location> gridEnd = new ArrayList<>();
    private Wire tess;
    private ItemDisplay rig;
    private Sky.Column pillar;
    /** One slant for every star of this cast, so the shower streaks in parallel like a real meteor shower. */
    private final Vector slant;
    private boolean riding, lifted;
    private double top, tessY;
    private final List<Terrain.Cell> floating = new ArrayList<>();
    /** Cells that touched down and wait for their blocks (restored under a time budget, display kept until then). */
    private final java.util.ArrayDeque<Terrain.Cell> landing = new java.util.ArrayDeque<>();
    private int age = -1;
    private long maxNs, sumNs;
    private int peak;
    private boolean finished;

    private static double num(String k, double fb) {
        return ImmortalModule.num(k, fb);
    }

    private Ascension(ImmortalModule module, Player p, Location centre) {
        this.module = module;
        this.p = p;
        this.w = centre.getWorld();
        this.centre = centre;
        this.returnTo = p.getLocation();
        this.cell = (int) num("ult_cell", 8);
        this.perSide = (int) num("ult_cells", 5);
        this.half = cell * perSide / 2.0;
        int floatTicks = (int) (num("ult_float_seconds", 18.5) * 20);
        this.floatEnd = HIT + floatTicks;
        this.end = floatEnd + 40;
        this.terrain = new Terrain(w, centre.getBlockX(), centre.getBlockZ(), centre.getBlockY(), cell, perSide, (int) num("ult_depth", 3));
        this.cast = new Fx.Cast(p, true);
        double a = rnd.nextDouble() * Math.PI * 2;
        this.slant = new Vector(Math.cos(a), 0, Math.sin(a));
    }

    /** Starts ASCENSION at the crosshair; false (nothing used) if another one is running or the aim is unusable. */
    static boolean start(ImmortalModule module, Player p) {
        if (active != null) {
            p.sendActionBar(Component.text("The sky is already open somewhere", TextColor.color(0xFF7A7A)));
            return false;
        }
        Location aim = Targets.aim(p, num("ult_range", 80));
        Location c = Fx.ground(aim.clone().add(0, 1, 0), 24);
        c = new Location(c.getWorld(), c.getBlockX() + 0.5, c.getBlockY(), c.getBlockZ() + 0.5);
        Ascension a = new Ascension(module, p, c);
        active = a;
        Fx.start(new Fx.Effect() {
            @Override
            public boolean tick(int age) {
                long t0 = System.nanoTime();
                boolean more = a.step();
                long ns = System.nanoTime() - t0;
                a.sumNs += ns;
                a.maxNs = Math.max(a.maxNs, ns);
                a.peak = Math.max(a.peak, Fx.live());
                return more;
            }

            @Override
            public void end() {
                a.stop();
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ the timeline

    private boolean step() {
        age++;
        if (age <= HIT + 5 && !terrain.scanned()) {
            boolean done = terrain.scan(2_500_000L);
            if (done) terrain.writeJournal();
        }
        if (age == 0) open();
        if (age < GRID_END) grid(age);
        if (age == GRID_END - 2) launch();
        if (age >= GRID_END && age < UP_END) rise(age - GRID_END);
        if (age >= UP_END && age < DROP_END) drop(age - UP_END);
        if (age == DROP_END) flash();
        if (age == DROP_END + 2) for (BlockDisplay d : grid) Fx.fadeOut(d, 3);
        if (age == HIT) hit();
        if (age >= HIT && !lifted && terrain.scanned()) {
            lifted = terrain.lift(6_000_000L, this::raise);
            if (lifted) terrain.writeJournal();   // lift drops records of changed blocks: a crash must not replay them
        }
        if (age >= HIT && age < floatEnd) drift(age - HIT);
        if (age >= floatEnd) {
            // never leave anything half lifted; an unfinished scan lifts nothing (unscanned cells stay put)
            if (!lifted && terrain.scanned()) {
                lifted = terrain.lift(Long.MAX_VALUE, c -> {});
                terrain.writeJournal();
            }
            fall(age - floatEnd);
        }
        if (!landing.isEmpty()) {
            long until = System.nanoTime() + 6_000_000L;
            while (!landing.isEmpty() && System.nanoTime() < until) settle(landing.removeFirst());
        }
        if (age >= end && landing.isEmpty() && terrain.allRestored()) return false;
        return age < end + 100;
    }

    private void open() {
        Fx.sound(centre, Sound.BLOCK_BEACON_ACTIVATE, 3f, 0.6f);
        Fx.sound(centre, Sound.BLOCK_END_PORTAL_FRAME_FILL, 3f, 0.5f);
        // the music cue follows each listener (the caster flies away from the centre); a client without the sound
        // in its pack simply plays nothing
        double r = num("ult_flash_radius", 64);
        for (Player o : w.getPlayers()) {
            if (o.equals(p) || o.getLocation().distanceSquared(centre) <= r * r) {
                o.playSound(o, "eventyr:music.immortal_ascension", SoundCategory.RECORDS, 1f, 1f);
            }
        }
        module.prism(p, pr -> pr.cube(true));
        // the grid: one line on every cell edge (display budget), laid on the ground under its middle
        int segs = 1;
        double segLen = half * 2 / segs;
        for (int k = 0; k <= perSide; k++) {
            double o = -half + k * cell;
            for (int s = 0; s < segs; s++) {
                for (int dir = 0; dir < 2; dir++) {
                    double u0 = -half + s * segLen, u1 = u0 + segLen;
                    double ax = dir == 0 ? u0 : o, az = dir == 0 ? o : u0, bx = dir == 0 ? u1 : o, bz = dir == 0 ? o : u1;
                    Location mid = centre.clone().add((ax + bx) / 2, 16, (az + bz) / 2);
                    double y = Fx.ground(mid, 40).getY() + 0.08;
                    Location a = new Location(w, centre.getX() + ax, y, centre.getZ() + az);
                    Location b = new Location(w, centre.getX() + bx, y, centre.getZ() + bz);
                    int colour = k + dir * 3;
                    BlockDisplay d = Fx.block(a, Fx.CONCRETE[Math.floorMod(colour, 7)], 0.01f, 0.01f, 0.01f, Fx.prism(colour));
                    d.setViewRange(8f);
                    Fx.stretch(d, a, a.clone().add(0.01, 0, 0.01), 0.01f, 0);
                    double dist = Math.hypot((ax + bx) / 2, (az + bz) / 2);
                    grid.add(d);
                    gridDelay.add((int) (dist / half * 26));
                    gridEnd.add(b);
                }
            }
        }
    }

    private void grid(int t) {
        for (int i = 0; i < grid.size(); i++) {
            if (gridDelay.get(i) != t) continue;
            BlockDisplay d = grid.get(i);
            Location a = d.getLocation();
            Location b = gridEnd.get(i);
            Fx.stretch(d, a, b, 0.3f, 6);
            Fx.fx(Particle.END_ROD, a.clone().add(0, 0.3, 0), 2, 0.1, 0.05);
        }
        if (t % 4 == 0) Fx.sound(centre, Sound.BLOCK_BEACON_AMBIENT, 2.5f, 0.6f + t / 40f * 1.4f);
        if (t % 2 == 0) {
            for (int i = 0; i < 6; i++) {
                Location l = centre.clone().add((rnd.nextDouble() - 0.5) * half * 2, 0.6, (rnd.nextDouble() - 0.5) * half * 2);
                Fx.dust(Fx.ground(l.add(0, 8, 0), 20).add(0, 0.2, 0), Fx.prism(rnd.nextInt(7)), 2f, 2, 0.3, true);
            }
        }
        p.sendActionBar(Component.text("◇ ASCENSION · " + (int) Math.round(t / (double) GRID_END * 100) + "%", TextColor.color(Fx.prism(t / 4))));
    }

    private void launch() {
        if (!p.isOnline()) return;
        top = Math.min(w.getMaxHeight() + 40, returnTo.getY() + num("ult_rise", 150));
        rig = Fx.spawn(p.getLocation(), ItemDisplay.class, d -> d.setTeleportDuration(3));
        riding = rig.addPassenger(p);
        if (riding) module.markAirborne(p, returnTo);
        p.setRotation(p.getLocation().getYaw(), 80f);
        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 220, 0, false, false, false));
        pillar = new Sky.Column(centre, centre.clone().add(0, 240, 0), 3.2f);
        Fx.sound(centre, Sound.ENTITY_WARDEN_SONIC_BOOM, 3f, 0.5f);
        Fx.sound(returnTo, Sound.ITEM_ELYTRA_FLYING, 1.5f, 1.4f);
    }

    private void rise(int t) {
        if (riding && rig.isValid()) {
            double f = t / (double) (UP_END - GRID_END);
            double e = f < 0.5 ? 4 * f * f * f : 1 - Math.pow(-2 * f + 2, 3) / 2;
            Location to = returnTo.clone();
            to.setY(returnTo.getY() + (top - returnTo.getY()) * e);
            rig.teleport(Fx.flat0(to), TeleportFlag.EntityState.RETAIN_PASSENGERS);
            if (t > 6) {
                Location eye = to.clone().add(0, 1.6, 0);
                int streaks = (int) (6 + 18 * Math.sin(Math.PI * f));
                for (int i = 0; i < streaks; i++) {
                    double a = rnd.nextDouble() * Math.PI * 2, r = 3 + rnd.nextDouble() * 9;
                    Location s = eye.clone().add(Math.cos(a) * r, 6 + rnd.nextDouble() * 10, Math.sin(a) * r);
                    p.spawnParticle(Particle.END_ROD, s, 0, 0, -1, 0, 2.5 + 3 * Math.sin(Math.PI * f));
                }
            }
            if (t % 10 == 0 && t >= 20) {
                p.showTitle(Title.title(Component.text(WARP).font(FONT), Component.empty(),
                        Title.Times.times(Duration.ofMillis(t == 20 ? 400 : 0), Duration.ofMillis(800), Duration.ofMillis(400))));
            }
        }
        if (t == 50) {
            tessY = top - 18;
            Location at = new Location(w, centre.getX(), tessY, centre.getZ());
            tess = new Wire(at, 12, 0.35f, 0);   // a turning cube: 12 bars (display budget), not the 32-bar hypercube
            Fx.sound(at, Sound.BLOCK_BEACON_POWER_SELECT, 4f, 0.5f);
            Fx.sound(returnTo.clone().add(0, top - returnTo.getY(), 0), Sound.BLOCK_END_PORTAL_SPAWN, 1f, 1.6f);
        }
        if (tess != null) spinTess(t - 50, Math.min(1f, (t - 50) / 20f));
    }

    /** Turns the hypercube (inner cube the other way) and runs four lights round it. */
    private void spinTess(int t, float grow) {
        Location at = new Location(w, centre.getX(), tessY, centre.getZ());
        if (t % 2 == 0) {
            Quaternionf outer = new Quaternionf().rotateY(t * 0.05f).rotateX(0.3f + t * 0.02f);
            tess.cube(outer, 6f * grow, new Vector3f(), 2);
            tess.teleport(at);
            tess.cycle(t / 2);
        }
        for (int k = 0; k < 4; k++) {
            double a = t * 0.18 + k * Math.PI / 2;
            Location l = at.clone().add(Math.cos(a) * 10, Math.sin(a * 0.7) * 3, Math.sin(a) * 10);
            Fx.dust(l, k % 2 == 0 ? 0xFFB040 : 0xFFFFFF, 3.5f, 2, 0.1, true);
            if (t % 3 == 0) w.spawnParticle(Particle.END_ROD, l, 1, 0, 0, 0, 0, null, true);
        }
    }

    private void drop(int t) {
        if (tess == null) return;
        double f = t / (double) (DROP_END - UP_END);
        double ease = f * f;
        double floor = centre.getY() + 14;
        tessY = (top - 18) + (floor - (top - 18)) * ease;
        spinTess(50 + 20 + t, 1f);
        // a tunnel of glowing rings between the hypercube and the ground
        int ring = t % 5;
        double ry = floor + (top - 18 - floor) * (ring + 0.5) / 5.0;
        if (ry < tessY) {
            Location rc = new Location(w, centre.getX(), ry, centre.getZ());
            int col = Fx.prism(ring + t / 5);
            double r = 9 + ring * 1.2;
            Fx.ring(rc, r, 36, t * 0.05, l -> Fx.dust(l, col, 3.2f, 1, 0, true));
        }
        if (t % 2 == 0) {
            int phase = t / 2;
            for (int i = 0; i < grid.size(); i++) {
                BlockDisplay d = grid.get(i);
                if (d.isValid()) d.setGlowColorOverride(Color.fromRGB(Fx.prism(i + phase)));
            }
        }
        if (t == 0) Fx.sound(centre, Sound.BLOCK_END_PORTAL_SPAWN, 4f, 0.7f);
        // the meteor shower: stars streak in parallel out of the sky into the grid, faster as the cube falls
        if (t < DROP_END - UP_END - 4 && t % (t < 30 ? 4 : 2) == 0) {
            Location to = Fx.ground(centre.clone().add((rnd.nextDouble() - 0.5) * half * 1.8, 30, (rnd.nextDouble() - 0.5) * half * 1.8), 50);
            Sky.star(Sky.skyPoint(to, slant, 70), () -> to, 10, 2.4f, -1, at -> Sky.starLanding(at, 1.1f, rnd.nextInt(3) == 0));
        }
        if (t == 40 || t == 56) w.strikeLightningEffect(centre.clone().add((rnd.nextDouble() - 0.5) * half, 0, (rnd.nextDouble() - 0.5) * half));
        if (t % 6 == 0) Fx.sound(centre, Sound.BLOCK_BEACON_POWER_SELECT, 3f, 0.6f + (float) f);
    }

    private void flash() {
        List<Player> who = new ArrayList<>();
        double r = num("ult_flash_radius", 64);
        for (Player o : w.getPlayers()) if (o.getLocation().distanceSquared(centre) <= r * r || o.equals(p)) who.add(o);
        Component word = Component.empty();
        String text = "ASCENSION";
        for (int i = 0; i < text.length(); i++) {
            word = word.append(Component.text(text.charAt(i), TextColor.color(Fx.prism(i))).decorate(TextDecoration.BOLD));
        }
        for (Player o : who) {
            o.showTitle(Title.title(Component.text(FLASH).font(FONT), word,
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(450), Duration.ofMillis(500))));
            o.playSound(o, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.PLAYERS, 1f, 0.6f);
            o.playSound(o, Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.PLAYERS, 1f, 0.5f);
        }
        land();
        if (pillar != null) pillar.fade(4);
        Fx.later(10, () -> {
            for (Player o : who) {
                if (!o.isOnline()) continue;
                o.showTitle(Title.title(Component.text(GLITCH).font(FONT), Component.empty(),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(150), Duration.ofMillis(100))));
                o.playSound(o, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1f, 0.5f);
                o.playSound(o, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, SoundCategory.PLAYERS, 1f, 0.6f);
            }
        });
    }

    /** Brings the caster back to where they cast from (also on quit and on disable). */
    void land() {
        if (!riding) return;
        riding = false;
        if (rig != null && rig.isValid()) {
            rig.eject();
            Fx.remove(rig);
        }
        if (p.isOnline()) {
            p.setFallDistance(0);
            dk.ondskabensherre.eventyr.util.Travel.teleport(p, returnTo);
            dk.ondskabensherre.eventyr.util.Travel.guardFall(p);   // cast mid-jump or mid-fall: the spot may be in the air
            p.removePotionEffect(PotionEffectType.NIGHT_VISION);
        }
        module.clearAirborne(p.getUniqueId());
    }

    boolean carries(Player o) {
        return riding && o.equals(p);
    }

    boolean isRig(org.bukkit.entity.Entity e) {
        return rig != null && rig.equals(e);
    }

    private void hit() {
        Fx.quake(centre, half * 2.2, 4);
        // the orbital strike: a beam a quarter of the grid wide comes down on the centre and burns for a second
        new Sky.Orbital(centre, 160, (float) (half * 0.45), 1, 18, 14, Fx.prism(4), Fx.prism(6), () -> {}).start();
        Sky.flare(centre.clone().add(0, 3, 0), -1, (float) (half * 0.6), 12);
        Sky.ring(centre, 4f, (float) (half * 2.6), 14);
        Fx.later(5, () -> Sky.ring(centre, 2f, (float) (half * 1.7), 11));
        Fx.later(10, () -> Sky.ring(centre, 1f, (float) half, 9));
        Fx.sound(centre, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.5f);
        Fx.sound(centre, Sound.ENTITY_WARDEN_SONIC_BOOM, 4f, 0.8f);
        Fx.sound(centre, Sound.BLOCK_END_PORTAL_SPAWN, 3f, 1.2f);
        for (int i = 0; i < 4; i++) {
            Location l = centre.clone().add((rnd.nextDouble() - 0.5) * half * 1.6, 1, (rnd.nextDouble() - 0.5) * half * 1.6);
            Fx.flash(l, Fx.prism(i * 2));
        }
        if (!p.isOnline()) return;
        double dmg = num("ult_damage", 1000), bossDmg = num("ult_boss_damage", 600), pct = num("ult_boss_percent", 0.10);
        Location mid = centre.clone().add(0, 8, 0);
        for (LivingEntity t : Targets.near(p, mid, half * 1.45 + 12)) {
            Location l = t.getLocation();
            if (Math.abs(l.getX() - centre.getX()) > half || Math.abs(l.getZ() - centre.getZ()) > half) continue;
            if (l.getY() < centre.getY() - 16 || l.getY() > centre.getY() + 40) continue;
            boolean boss = Fx.isBoss(t);
            cast.hit(t, boss ? bossDmg + pct * Fx.maxHp(t) : dmg);
            if (!boss) Fx.push(t, new Vector(0, 0.9, 0));
            Fx.fx(Particle.END_ROD, Fx.center(t), 10, 0.3, 0.2);
        }
    }

    /** A cell has just been emptied: its copy appears exactly where the ground was, then tears free and rises. */
    private void raise(Terrain.Cell c) {
        int depth = (int) num("ult_depth", 3);
        Location at = new Location(w, c.x0 + cell / 2.0, c.top, c.z0 + cell / 2.0);
        BlockDisplay d = Fx.block(at, c.face, 0.01f, 0.01f, 0.01f, Fx.prism(c.ix + c.iz));
        d.setBrightness(null);
        d.setViewRange(6f);
        d.setTeleportDuration(0);
        Vector3f size = new Vector3f(cell - 0.02f, depth, cell - 0.02f);
        Fx.box(d, new Vector3f(0, -depth / 2f, 0), new Quaternionf(), size, 0);
        c.display = d;
        floating.add(c);
        double dist = Math.hypot(c.x0 + cell / 2.0 - centre.getX(), c.z0 + cell / 2.0 - centre.getZ()) / half;
        int delay = 2 + (int) (dist * 10);
        Fx.later(delay, () -> {
            if (!d.isValid()) return;
            Fx.box(d, liftPos(c, 0), liftRot(c, 0), size, 30);
            w.spawnParticle(Particle.BLOCK, at, 12, cell / 3.0, 0.3, cell / 3.0, 0.1, c.face);
            if (rnd.nextInt(4) == 0) Fx.sound(at, Sound.BLOCK_ROOTED_DIRT_BREAK, 2f, 0.5f);
        });
    }

    private Vector3f liftPos(Terrain.Cell c, int wave) {
        long seed = (long) c.ix * 31 + c.iz;
        Random r = new Random(seed);
        double dist = Math.hypot(c.ix - (perSide - 1) / 2.0, c.iz - (perSide - 1) / 2.0);
        float h = (float) (5 + r.nextDouble() * 9 + (perSide / 2.0 - dist) * 1.2);
        float bob = (float) Math.sin(wave * 0.9 + seed) * 0.7f;
        return new Vector3f(0, h + bob, 0);
    }

    private Quaternionf liftRot(Terrain.Cell c, int wave) {
        Random r = new Random((long) c.ix * 131 + c.iz * 17L);
        float rx = (float) Math.toRadians((r.nextDouble() - 0.5) * 50), rz = (float) Math.toRadians((r.nextDouble() - 0.5) * 50);
        float ry = (float) Math.toRadians((r.nextDouble() - 0.5) * 30 + wave * 4);
        return new Quaternionf().rotateY(ry).rotateX(rx).rotateZ(rz);
    }

    private void drift(int t) {
        int depth = (int) num("ult_depth", 3);
        if (t > 40 && t % 40 == 0) {
            int wave = t / 40;
            for (Terrain.Cell c : floating) {
                if (c.display != null && c.display.isValid()) {
                    Fx.box(c.display, liftPos(c, wave), liftRot(c, wave), new Vector3f(cell - 0.02f, depth, cell - 0.02f), 40);
                }
            }
        }
        if (t % 6 == 0) {
            int phase = t / 6;
            for (Terrain.Cell c : floating) {
                if (c.display != null && c.display.isValid() && (c.ix + c.iz + phase) % 3 == 0) {
                    c.display.setGlowColorOverride(Color.fromRGB(Fx.prism(c.ix + c.iz + phase)));
                }
            }
        }
        if (tess != null && t % 4 == 0) {
            Location at = centre.clone().add(0, 14, 0);
            tess.teleport(at);
            tess.cube(new Quaternionf().rotateY(t * 0.04f).rotateX(t * 0.025f).rotateZ(0.4f), 3f, new Vector3f(), 4);
            tess.cycle(t / 4);
        }
        if (t % 5 == 0) {
            Location at = centre.clone().add(0, 14, 0);
            Fx.dust(at, Fx.prism(t / 5), 2.5f, 3, 0.8, true);
            w.spawnParticle(Particle.END_ROD, at, 2, 1.5, 1.5, 1.5, 0.02, null, true);
        }
        if (t % 40 == 0) Fx.sound(centre, Sound.BLOCK_BEACON_AMBIENT, 3f, 0.5f);
        int every = Math.max(4, (int) num("ult_star_interval", 12));
        if (t >= 20 && t < floatEnd - HIT - 20 && t % every == 0) starRain(t / every);
    }

    /**
     * Aftermath: while the ground floats, stars keep hunting whatever is still standing on the grid (ult_star_damage
     * in ult_star_radius, bosses too, through the same ultimate damage book as the hit). With nobody left, every
     * other star still falls for the look.
     */
    private void starRain(int n) {
        if (!p.isOnline()) return;
        List<LivingEntity> foes = new ArrayList<>();
        for (LivingEntity t : Targets.near(p, centre.clone().add(0, 8, 0), half * 1.45 + 12)) {
            Location l = t.getLocation();
            if (Math.abs(l.getX() - centre.getX()) > half || Math.abs(l.getZ() - centre.getZ()) > half) continue;
            if (l.getY() < centre.getY() - 16 || l.getY() > centre.getY() + 40) continue;
            foes.add(t);
        }
        double dmg = num("ult_star_damage", 40), radius = num("ult_star_radius", 3);
        if (foes.isEmpty()) {
            if (n % 2 == 1) return;
            Location to = Fx.ground(centre.clone().add((rnd.nextDouble() - 0.5) * half * 1.6, 30, (rnd.nextDouble() - 0.5) * half * 1.6), 50);
            Sky.star(Sky.skyPoint(to, slant, 60), () -> to, 10, 2.2f, -1, at -> Sky.starLanding(at, 1.1f, true));
            return;
        }
        LivingEntity mark = foes.get(rnd.nextInt(foes.size()));
        Location first = Fx.center(mark);
        Sky.star(Sky.skyPoint(first, slant, 60), () -> mark.isValid() && mark.getWorld().equals(w) ? Fx.center(mark) : null, 10, 2.2f, -1, at -> {
            Sky.starLanding(at, 1.2f, true);
            for (LivingEntity t : Targets.near(p, at, radius + 1)) {
                if (Fx.center(t).distance(at) > radius + t.getWidth() / 2) continue;
                cast.hit(t, dmg);
                if (!Fx.isBoss(t)) Fx.push(t, new Vector(0, 0.4, 0));
            }
        });
    }

    private void fall(int t) {
        int depth = (int) num("ult_depth", 3);
        for (Terrain.Cell c : floating) {
            double dist = Math.hypot(c.ix - (perSide - 1) / 2.0, c.iz - (perSide - 1) / 2.0);
            int start = (int) ((perSide / 2.0 + 1 - dist) * 3);       // the outer ring comes down first
            start = Math.max(0, Math.min(18, start));
            if (t == start && c.display != null && c.display.isValid()) {
                Fx.box(c.display, new Vector3f(0, -depth / 2f, 0), new Quaternionf(), new Vector3f(cell - 0.02f, depth, cell - 0.02f), 16);
            }
            if (t == start + 17) landing.add(c);
        }
        if (t == 0 && tess != null) {
            tess.fade(20);
            tess = null;
        }
        if (t == 20) Fx.sound(centre, Sound.BLOCK_BEACON_DEACTIVATE, 3f, 0.6f);
        if (t == 36) Fx.quake(centre, half * 2, 2);
    }

    private void settle(Terrain.Cell c) {
        terrain.restore(c);
        if (c.display != null) {
            Location at = c.display.getLocation();
            Fx.remove(c.display);
            c.display = null;
            if (rnd.nextInt(3) == 0) Fx.sound(at, Sound.BLOCK_GRAVEL_PLACE, 2f, 0.6f);
            w.spawnParticle(Particle.BLOCK, at, 10, cell / 3.0, 0.2, cell / 3.0, 0.05, c.face);
        }
    }

    /** Ends everything at once: lands the caster, puts every block back, removes every display. Safe to call twice. */
    void stop() {
        if (finished) return;
        finished = true;
        land();
        terrain.restoreAll();
        Terrain.clearJournal();
        for (BlockDisplay d : grid) Fx.remove(d);
        for (Terrain.Cell c : floating) if (c.display != null) Fx.remove(c.display);
        if (tess != null) tess.remove();
        if (pillar != null) pillar.remove();
        if (p.isOnline()) module.prism(p, pr -> pr.cube(false));
        if (active == this) active = null;
        int ticks = Math.max(1, age + 1);
        Eventyr.get().getLogger().info(String.format(java.util.Locale.ROOT,
                "ASCENSION by %s: %d blocks moved and put back, %d cells, peak %d displays, main thread avg %.2f ms max %.2f ms per tick",
                p.getName(), terrain.moved(), floating.size(), peak, sumNs / 1e6 / ticks, maxNs / 1e6));
    }

    /** Disable / quit-time abort (also called if the server stops mid-cast). */
    static void abort() {
        Ascension a = active;
        if (a != null) a.stop();
    }

    static boolean running(Player p) {
        Ascension a = active;
        return a != null && a.p.equals(p) && a.age < HIT;
    }

}
