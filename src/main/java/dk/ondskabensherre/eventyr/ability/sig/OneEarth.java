package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Earth, sea and storm signatures of part one: anvil_of_kharzul, breach, bubble_prison, cinder_path,
 * cyclone_reaping, earthen_bastion, fault_line, glacier_stair and impact_crater. Terrain is only changed through
 * {@link OneFx#tempSet} (snapshotted, restored on expiry, chunk unload, break and disable).
 */
final class OneEarth implements Listener {

    private static final Color MOLTEN = Color.fromRGB(0xFF6A1A);
    private static final Color SEA = Color.fromRGB(0x3FA9F5);

    private static final Map<UUID, Runnable> BREACHING = new HashMap<>();

    private OneEarth() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneEarth(), OneFx.pl());
        m.registerSignature("anvil_of_kharzul", OneEarth::anvil);
        m.registerSignature("breach", OneEarth::breach);
        m.registerSignature("bubble_prison", OneEarth::bubblePrison);
        m.registerSignature("cinder_path", OneEarth::cinderPath);
        m.registerSignature("cyclone_reaping", OneEarth::cyclone);
        m.registerSignature("earthen_bastion", OneEarth::bastion);
        m.registerSignature("fault_line", OneEarth::faultLine);
        m.registerSignature("glacier_stair", OneEarth::glacierStair);
        m.registerSignature("impact_crater", OneEarth::impactCrater);
        OneFx.onDisable(() -> {
            for (Runnable r : new ArrayList<>(BREACHING.values())) r.run();
            BREACHING.clear();
        });
    }

    private static Vector flat(LivingEntity c) {
        Vector d = c.getLocation().getDirection().setY(0);
        return d.lengthSquared() < 1e-4 ? new Vector(1, 0, 0) : d.normalize();
    }

    private static BlockData groundData(Location l) {
        Block b = l.clone().add(0, -0.5, 0).getBlock();
        return b.getType().isSolid() ? b.getBlockData() : Material.DIRT.createBlockData();
    }

    // ------------------------------------------------------------------ anvil_of_kharzul

    private static boolean anvil(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        Location aim = OneFx.aimPoint(c, ctx.target(), ctx.num("range", 20));
        Location ground = OneFx.level(OneFx.ground(aim.clone().add(0, 0.6, 0), 12));
        double height = ctx.num("drop_height", 10);
        int fall = (int) Math.max(5, ctx.num("fall_ticks", 30));
        double radius = ctx.num("radius", 3), dmg = ctx.num("damage", 16);
        int stun = (int) ctx.num("stun_ticks", 20);
        Location top = ground.clone().add(0, height, 0);
        BlockDisplay anvil = OneFx.block(top, Material.ANVIL.createBlockData(), 3f, 3f, 3f);
        anvil.setTeleportDuration(1);
        anvil.setViewRange(3f);
        OneFx.snd(top, Sound.BLOCK_ANVIL_PLACE, 1.2f, 0.5f);
        OneFx.snd(ground, Sound.ITEM_FIRECHARGE_USE, 1f, 0.5f);
        Particle.DustOptions red = new Particle.DustOptions(Color.fromRGB(0xD7261E), 1.6f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> anvil.getLocation(), t -> {
            if (!ground.isChunkLoaded()) return false;
            double u = Math.min(1, (t + 1) / (double) fall);
            Location at = ground.clone().add(0, height * (1 - u * u), 0);
            anvil.teleport(at);
            OneFx.fx(at.clone().add(0, 1.5, 0), Particle.FLAME, 6, 1.0, 0.02);
            if (t % 3 == 0) OneFx.fx(at.clone().add(0, 0.2, 0), Particle.LAVA, 1, 0.8, 0);
            if (t % 2 == 0) {
                OneFx.ring(ground.clone().add(0, 0.1, 0), radius, 24, Particle.DUST, red);
                OneFx.ring(ground.clone().add(0, 0.1, 0), radius * u, 12, Particle.FLAME, null);
            }
            if (u < 1) return true;
            OneFx.snd(ground, Sound.BLOCK_ANVIL_LAND, 2f, 0.5f);
            OneFx.snd(ground, Sound.ENTITY_GENERIC_EXPLODE, 0.9f, 0.6f);
            OneFx.fx(ground, Particle.EXPLOSION, 3, radius * 0.4, 0);
            OneFx.fx(ground.clone().add(0, 0.3, 0), Particle.LAVA, 30, radius * 0.5, 0);
            OneFx.fx(ground.clone().add(0, 0.3, 0), Particle.BLOCK, 60, radius * 0.5, 0.15, groundData(ground));
            for (LivingEntity e : OneFx.near(c, ground, radius + 0.5)) {
                Damage.deal(c, e, dmg);
                if (!OneFx.isBoss(e)) {
                    OneFx.root(e, stun);
                    e.setVelocity(e.getVelocity().setY(0.4));
                }
                e.setFireTicks(Math.max(e.getFireTicks(), 40));
            }
            OneFx.later(15, () -> OneFx.animate(anvil, new Vector3f(-1.5f, -2.6f, -1.5f), new Quaternionf(), new Vector3f(3f), 10));
            OneFx.later(26, () -> OneFx.kill(anvil));
            return false;
        }), null);
        return true;
    }

    // ------------------------------------------------------------------ breach

    private static boolean breach(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        UUID u = c.getUniqueId();
        if (BREACHING.containsKey(u)) return false;
        int ticks = (int) Math.max(4, ctx.num("submerge_ticks", 20));
        double speed = ctx.num("distance", 8) / ticks;
        double radius = ctx.num("radius", 3), dmg = ctx.num("damage", 16), up = ctx.num("knockup", 1.2);
        Vector dir = flat(c);
        boolean wasInvulnerable = c.isInvulnerable();
        boolean wasInvisible = c.isInvisible();
        List<Player> hiders = new ArrayList<>();
        if (c instanceof Player p) {
            for (Player o : p.getWorld().getPlayers()) {
                if (!o.equals(p) && o.canSee(p)) {
                    o.hidePlayer(OneFx.pl(), p);
                    hiders.add(o);
                }
            }
        }
        c.setInvisible(true);
        c.setInvulnerable(true);
        ItemDisplay fin = OneFx.item(c.getLocation(), OneFx.shown(ctx.item(), Material.PRISMARINE_SHARD), 1.1f);
        Runnable restore = () -> {
            BREACHING.remove(u);
            c.setInvulnerable(wasInvulnerable);
            c.setInvisible(wasInvisible);
            if (c instanceof Player p) for (Player o : hiders) if (o.isOnline()) o.showPlayer(OneFx.pl(), p);
            OneFx.kill(fin);
        };
        BREACHING.put(u, restore);
        OneFx.snd(c.getLocation(), Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1f, 0.6f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 1.2f, 0.6f);
        OneFx.fx(c.getLocation(), Particle.BLOCK, 40, 0.5, 0.15, groundData(c.getLocation()));
        Location[] last = {c.getLocation()};
        OneFx.loop(0, 1, t -> {
            if (BREACHING.get(u) != restore) return false;
            if (!c.isValid() || c.isDead()) {
                restore.run();
                return false;
            }
            Location l = c.getLocation();
            boolean wall = t > 2 && l.distanceSquared(last[0]) < speed * speed * 0.15;
            Block ahead = l.clone().add(dir.clone().multiply(0.7)).add(0, 1.2, 0).getBlock();
            if (wall || ahead.getType().isSolid() || t >= ticks) {
                restore.run();
                erupt(c, radius, dmg, up);
                return false;
            }
            last[0] = l;
            c.setVelocity(dir.clone().multiply(speed * 1.6).setY(Math.min(0, c.getVelocity().getY())));
            c.setFallDistance(0);
            Location finAt = l.clone().add(0, 0.15, 0);
            finAt.setDirection(dir);
            fin.teleport(finAt);
            BlockData gd = groundData(l);
            OneFx.fx(l.clone().add(0, 0.1, 0), Particle.BLOCK, 8, 0.35, 0.1, 0.35, 0.1, gd);
            OneFx.fx(l.clone().add(0, 0.2, 0), Particle.SPLASH, 6, 0.3, 0.1);
            OneFx.fx(l.clone().add(0, 0.2, 0), Particle.BUBBLE_POP, 2, 0.3, 0.02);
            if (t % 4 == 0) OneFx.snd(l, Sound.BLOCK_GRAVEL_BREAK, 0.8f, 0.6f);
            if (t % 6 == 0) OneFx.snd(l, Sound.ENTITY_DOLPHIN_SWIM, 0.8f, 0.6f);
            return true;
        }, null);
        return true;
    }

    private static void erupt(LivingEntity c, double radius, double dmg, double up) {
        Location l = c.getLocation();
        c.setVelocity(new Vector(0, 0.8, 0));
        OneFx.fx(l.clone().add(0, 0.5, 0), Particle.SPLASH, 120, radius * 0.4, 0.4);
        OneFx.fx(l.clone().add(0, 0.5, 0), Particle.BLOCK, 60, radius * 0.4, 0.2, groundData(l));
        OneFx.fx(l.clone().add(0, 1, 0), Particle.BUBBLE_POP, 30, radius * 0.3, 0.1);
        OneFx.ring(l.clone().add(0, 0.2, 0), radius, 28, Particle.CLOUD, null);
        OneFx.snd(l, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.7f, 0.6f);
        OneFx.snd(l, Sound.ENTITY_RAVAGER_ROAR, 0.9f, 0.7f);
        OneFx.snd(l, Sound.ENTITY_GENERIC_SPLASH, 1.4f, 0.6f);
        for (LivingEntity e : OneFx.near(c, l, radius + 0.5)) {
            Damage.deal(c, e, dmg);
            if (!OneFx.isBoss(e)) Damage.knock(e, l, 0.4, up);
        }
    }

    // ------------------------------------------------------------------ bubble_prison

    private static boolean bubblePrison(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        boolean wet = c.isInWater() || c.getEyeLocation().getBlock().getType() == Material.WATER;
        double mult = wet ? ctx.num("underwater_mult", 1.5) : 1;
        double width = ctx.num("width", 7) * mult, distance = ctx.num("distance", 20);
        double dmg = ctx.num("damage", 10) * mult, launch = ctx.num("launch", 12) * mult;
        Vector dir = flat(c);
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        Location origin = OneFx.level(c.getLocation().add(dir.clone().multiply(1.2)));
        int segs = 5;
        float segW = (float) (width / segs + 0.15);
        float yaw = (float) Math.atan2(dir.getX(), dir.getZ());
        List<BlockDisplay> wave = new ArrayList<>();
        for (int i = 0; i < segs; i++) {
            BlockDisplay d = OneFx.block(origin, Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), segW, 0.2f, 1f);
            d.setTeleportDuration(1);
            d.setTransformation(waveForm(segW, 0.2f, yaw));
            wave.add(d);
        }
        Set<UUID> caught = new HashSet<>();
        double speed = 0.9;
        int travel = (int) Math.ceil(distance / speed);
        OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 1f, 0.7f);
        OneFx.snd(c.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 1.4f, 0.5f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> wave.get(segs / 2).getLocation(), t -> {
            if (t > travel || !origin.isChunkLoaded()) return false;
            double s = t * speed;
            float h = (float) (t < 4 ? 0.5 * (t + 1) : t > travel - 4 ? 0.5 * (travel - t + 1) : 2.2);
            Location front = origin.clone().add(dir.clone().multiply(s));
            for (int i = 0; i < segs; i++) {
                double off = (i - (segs - 1) / 2.0) * (width / segs);
                Location at = OneFx.ground(front.clone().add(side.clone().multiply(off)).add(0, 2, 0), 5);
                wave.get(i).teleport(at);
                if (t % 2 == 0) OneFx.animate(wave.get(i), waveForm(segW, h, yaw).getTranslation(), new Quaternionf().rotateY(yaw),
                        new Vector3f(segW, h, 1f), 2);
                OneFx.fx(at.clone().add(0, h + 0.1, 0), Particle.SPLASH, 4, segW / 2, 0.1, 0.3, 0.1);
                OneFx.fx(at.clone().add(0, h * 0.5, 0), wet ? Particle.BUBBLE : Particle.BUBBLE_POP, 2, segW / 2, 0.4, 0.3, 0.05);
            }
            if (t % 5 == 0) OneFx.snd(front, Sound.WEATHER_RAIN_ABOVE, 0.8f, 0.6f);
            for (LivingEntity e : OneFx.near(c, front, width / 2 + 2)) {
                Vector rel = e.getLocation().toVector().subtract(origin.toVector());
                double along = rel.dot(dir), lateral = Math.abs(rel.dot(side));
                if (Math.abs(along - s) > 1.3 || lateral > width / 2 + 0.4) continue;
                if (!OneFx.isBoss(e) && caught.size() < 10 && caught.add(e.getUniqueId())) {
                    Damage.deal(c, e, dmg);
                    trap(e, launch);
                } else if (OneFx.isBoss(e) && caught.add(e.getUniqueId())) {
                    Damage.deal(c, e, dmg);
                }
            }
            return true;
        }), () -> {
            for (BlockDisplay d : wave) {
                if (d.isValid()) OneFx.fx(d.getLocation().add(0, 1, 0), Particle.SPLASH, 20, 0.6, 0.2);
            }
            OneFx.killAll(wave);
        });
        return true;
    }

    private static Transformation waveForm(float w, float h, float yaw) {
        Quaternionf q = new Quaternionf().rotateY(yaw);
        return new Transformation(q.transform(new Vector3f(-w / 2, 0, -0.5f)), q, new Vector3f(w, h, 1f), new Quaternionf());
    }

    private static void trap(LivingEntity e, double launch) {
        Location anchor = OneFx.level(e.getLocation().add(0, 1.0, 0));
        float size = (float) Math.max(e.getWidth(), e.getHeight() * 0.7) + 0.9f;
        Location centre = anchor.clone().add(0, e.getHeight() / 2, 0);
        BlockDisplay bubble = OneFx.block(centre, Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), size, size, size);
        Quaternionf tilt = new Quaternionf().rotateXYZ(0.62f, 0.78f, 0);
        bubble.setTransformation(new Transformation(tilt.transform(new Vector3f(-size / 2)), tilt, new Vector3f(size), new Quaternionf()));
        OneFx.snd(centre, Sound.BLOCK_BUBBLE_COLUMN_UPWARDS_INSIDE, 1.2f, 1f);
        OneFx.loop(0, 1, t -> {
            if (!e.isValid() || e.isDead()) return false;
            if (t >= 60) {
                Location at = OneFx.center(e);
                OneFx.fx(at, Particle.SPLASH, 60, 0.6, 0.3);
                OneFx.fx(at, Particle.BUBBLE_POP, 30, 0.5, 0.1);
                OneFx.fx(at, Particle.BLOCK, 20, 0.5, 0.1, Material.LIGHT_BLUE_STAINED_GLASS.createBlockData());
                OneFx.snd(at, Sound.BLOCK_GLASS_BREAK, 1f, 1.4f);
                OneFx.snd(at, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.2f, 1.2f);
                e.setVelocity(new Vector(0, OneFx.rise(launch), 0));
                return false;
            }
            e.setVelocity(new Vector());
            e.setFallDistance(0);
            if (t % 2 == 0 && e.getLocation().distanceSquared(anchor) > 0.04) {
                Location l = anchor.clone();
                l.setYaw(e.getLocation().getYaw());
                l.setPitch(e.getLocation().getPitch());
                e.teleport(l);
            }
            if (t % 5 == 0) {
                Quaternionf q = new Quaternionf().rotateXYZ(0.62f, 0.78f + t * 0.05f, 0);
                OneFx.animate(bubble, q.transform(new Vector3f(-size / 2)), q, new Vector3f(size), 5);
            }
            if (t % 3 == 0) OneFx.fx(centre, Particle.BUBBLE_POP, 3, size * 0.35, 0.02);
            OneFx.dust(centre.clone().add(0, -size / 2, 0), SEA, 0.8f, 1, size * 0.3);
            return true;
        }, () -> OneFx.kill(bubble));
    }

    // ------------------------------------------------------------------ cinder_path

    private static boolean cinderPath(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int duration = (int) ctx.num("duration", 100), tileTicks = (int) ctx.num("tile_ticks", 60);
        double dmg = ctx.num("damage", 2);
        int ignite = (int) (ctx.num("ignite_seconds", 3) * 20);
        Map<Block, Long> tiles = new HashMap<>();
        Map<Block, BlockDisplay> shown = new HashMap<>();
        OneFx.snd(c.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1f, 0.7f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_FIRE_AMBIENT, 1.2f, 0.6f);
        if (c instanceof Player p) p.sendActionBar(Component.text("Your steps burn.", TextColor.color(0xFF7A1A)));
        OneFx.loop(0, 2, t -> {
            long now = OneFx.now();
            for (Map.Entry<Block, Long> en : new ArrayList<>(tiles.entrySet())) {
                if (now - en.getValue() < tileTicks) continue;
                BlockDisplay d = shown.remove(en.getKey());
                if (d != null) {
                    OneFx.animate(d, new Vector3f(-0.05f, 0, -0.05f), new Quaternionf(), new Vector3f(0.1f, 0.02f, 0.1f), 8);
                    OneFx.later(9, () -> OneFx.kill(d));
                }
                tiles.remove(en.getKey());
            }
            if (!c.isValid() || c.isDead() || !c.getLocation().isChunkLoaded()) return !tiles.isEmpty() && c.isValid();
            if (t < duration && t % 4 == 0 && c.isOnGround()) {
                Block feet = c.getLocation().getBlock();
                if (!feet.getRelative(0, -1, 0).getType().isSolid()) feet = feet.getRelative(0, -1, 0);
                if (!tiles.containsKey(feet) && feet.getRelative(0, -1, 0).getType().isSolid()) {
                    tiles.put(feet, now);
                    BlockDisplay d = OneFx.block(feet.getLocation().add(0.5, 0.01, 0.5), Material.MAGMA_BLOCK.createBlockData(), 0.95f, 0.06f, 0.95f);
                    d.setViewRange(1f);
                    shown.put(feet, d);
                }
            }
            for (Block b : shown.keySet()) {
                if (OneFx.rnd().nextInt(3) == 0) OneFx.fx(b.getLocation().add(0.5, 0.15, 0.5), Particle.FLAME, 1, 0.3, 0.05, 0.3, 0.01);
            }
            if (t % 10 == 0 && !tiles.isEmpty()) {
                for (LivingEntity e : OneFx.near(c, c.getLocation(), 24)) {
                    Block at = e.getLocation().getBlock();
                    if (!tiles.containsKey(at) && !tiles.containsKey(at.getRelative(0, -1, 0))) continue;
                    Damage.deal(c, e, dmg, org.bukkit.damage.DamageType.IN_FIRE);
                    e.setFireTicks(Math.max(e.getFireTicks(), ignite));
                    OneFx.fx(e.getLocation().add(0, 0.2, 0), Particle.LAVA, 2, 0.2, 0);
                }
            }
            return t < duration || !tiles.isEmpty();
        }, () -> OneFx.killAll(shown.values()));
        return true;
    }

    // ------------------------------------------------------------------ cyclone_reaping

    private static boolean cyclone(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double distance = ctx.num("distance", 16), lift = ctx.num("lift", 3), dmg = ctx.num("damage", 4);
        int travel = (int) Math.max(10, ctx.num("travel_ticks", 60)), interval = (int) Math.max(1, ctx.num("interval", 10));
        Vector dir = flat(c);
        Vector step = dir.clone().multiply(distance / travel);
        Location pos = OneFx.ground(c.getLocation().add(dir.clone().multiply(1.5)).add(0, 1, 0), 4);
        Map<UUID, LivingEntity> held = new HashMap<>();
        OneFx.snd(pos, Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, 0.6f);
        OneFx.snd(pos, Sound.ITEM_TRIDENT_RIPTIDE_2, 0.8f, 0.8f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (t >= travel || !pos.isChunkLoaded()) return false;
            Location next = OneFx.ground(pos.clone().add(step).add(0, 2, 0), 5);
            if (next.getY() - pos.getY() > 1.6) return false;
            pos.set(pos.getX() + step.getX(), next.getY(), pos.getZ() + step.getZ());
            for (int lvl = 0; lvl < 8; lvl++) {
                double y = lvl * 0.75, r = 0.35 + lvl * 0.2, a = t * 0.7 + lvl * 0.9;
                for (int arm = 0; arm < 2; arm++) {
                    double aa = a + arm * Math.PI;
                    OneFx.fx(pos.clone().add(Math.cos(aa) * r, y, Math.sin(aa) * r), Particle.CLOUD, 1, 0.02, 0.01);
                }
            }
            if (t % 4 == 0) OneFx.fx(pos.clone().add(0, 0.6, 0), Particle.GUST, 1, 0.2, 0);
            OneFx.fx(pos.clone().add(0, 0.2, 0), Particle.BLOCK, 3, 0.6, 0.1, groundData(pos));
            if (t % 10 == 0) OneFx.snd(pos, Sound.ENTITY_BREEZE_IDLE_AIR, 1f, 0.6f);
            for (LivingEntity e : OneFx.near(c, pos.clone().add(0, lift / 2, 0), lift + 2)) {
                if (OneFx.isBoss(e)) continue;
                double dx = e.getLocation().getX() - pos.getX(), dz = e.getLocation().getZ() - pos.getZ();
                if (dx * dx + dz * dz <= 2.25 + e.getWidth()) held.put(e.getUniqueId(), e);
            }
            double a = t * 0.5;
            for (LivingEntity e : new ArrayList<>(held.values())) {
                if (!e.isValid() || e.isDead()) { held.remove(e.getUniqueId()); continue; }
                Location want = pos.clone().add(Math.cos(a) * 0.6, lift, Math.sin(a) * 0.6);
                Vector v = want.toVector().subtract(e.getLocation().toVector()).multiply(0.35);
                if (v.length() > 1.2) v.normalize().multiply(1.2);
                e.setVelocity(v);
                if (t % interval == 0) {
                    Damage.deal(c, e, dmg);
                    OneFx.fx(OneFx.center(e), Particle.SWEEP_ATTACK, 1, 0.2, 0);
                }
            }
            return true;
        }), () -> {
            OneFx.fx(pos.clone().add(0, 1.5, 0), Particle.GUST_EMITTER_SMALL, 1, 0, 0);
            OneFx.snd(pos, Sound.ENTITY_BREEZE_DEATH, 0.8f, 0.8f);
        });
        return true;
    }

    // ------------------------------------------------------------------ earthen_bastion

    private static boolean bastion(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int pillars = (int) ctx.num("pillars", 8), height = (int) ctx.num("pillar_height", 3), size = (int) ctx.num("platform", 3);
        double ring = ctx.num("ring_radius", 4), push = ctx.num("push", 1.4);
        int duration = (int) ctx.num("duration", 200);
        Block base = c.getLocation().getBlock();
        if (!base.getRelative(0, -1, 0).getType().isSolid()) return false;
        List<Block> placed = new ArrayList<>();
        List<Block> pillarFeet = new ArrayList<>();
        for (int i = 0; i < pillars; i++) {
            double a = Math.PI * 2 * i / pillars;
            Location col = c.getLocation().add(Math.cos(a) * ring, 0, Math.sin(a) * ring);
            Location g = OneFx.ground(col.add(0, 2, 0), 6);
            pillarFeet.add(g.getBlock());
        }
        BlockData brick = Material.STONE_BRICKS.createBlockData(), top = Material.CHISELED_STONE_BRICKS.createBlockData();
        BlockData stone = Material.STONE.createBlockData();
        int half = size / 2;
        OneFx.snd(c.getLocation(), Sound.ENTITY_RAVAGER_STEP, 1.4f, 0.5f);
        OneFx.snd(c.getLocation(), Sound.BLOCK_DEEPSLATE_BREAK, 1.4f, 0.5f);
        for (LivingEntity e : OneFx.near(c, c.getLocation(), ring + 0.5)) Damage.knock(e, c.getLocation(), push, 0.45);
        OneFx.loop(0, 2, t -> {
            int layer = t / 2;
            if (layer >= Math.max(height, 3) || !c.isValid()) return false;
            if (layer < 3) {
                Location l = c.getLocation();
                Location up = base.getLocation().add(0.5, layer + 1.02, 0.5);
                up.setYaw(l.getYaw());
                up.setPitch(l.getPitch());
                c.teleport(up);
                c.setFallDistance(0);
                for (int dx = -half; dx <= half; dx++) {
                    for (int dz = -half; dz <= half; dz++) {
                        Block b = base.getRelative(dx, layer, dz);
                        if (OneFx.tempSet(b, stone)) placed.add(b);
                    }
                }
                OneFx.fx(base.getLocation().add(0.5, layer + 0.5, 0.5), Particle.BLOCK, 20, size * 0.4, 0.2, stone);
            }
            if (layer < height) {
                for (Block f : pillarFeet) {
                    Block b = f.getRelative(0, layer, 0);
                    if (OneFx.tempSet(b, layer == height - 1 ? top : brick)) placed.add(b);
                    OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.BLOCK, 6, 0.4, 0.1, brick);
                }
                OneFx.snd(c.getLocation(), Sound.BLOCK_STONE_PLACE, 1.2f, 0.6f + layer * 0.1f);
            }
            if (layer == 1) for (LivingEntity e : OneFx.near(c, base.getLocation().add(0.5, 0, 0.5), ring)) Damage.knock(e, base.getLocation(), push, 0.4);
            return true;
        }, null);
        OneFx.later(duration, () -> {
            for (Block b : placed) {
                if (OneFx.isTemp(b) && b.getChunk().isLoaded() && OneFx.rnd().nextInt(3) == 0) {
                    OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.BLOCK, 6, 0.3, 0.1, b.getBlockData());
                }
            }
            OneFx.restoreAll(placed);
            OneFx.snd(base.getLocation(), Sound.BLOCK_STONE_BREAK, 1.4f, 0.6f);
            OneFx.snd(base.getLocation(), Sound.BLOCK_GRAVEL_BREAK, 1.2f, 0.5f);
        });
        return true;
    }

    // ------------------------------------------------------------------ fault_line

    private static boolean faultLine(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double length = ctx.num("length", 12), width = ctx.num("width", 2), dmg = ctx.num("damage", 10);
        int root = (int) ctx.num("root_ticks", 30);
        Vector dir = flat(c), side = new Vector(-dir.getZ(), 0, dir.getX());
        Location origin = OneFx.level(c.getLocation());
        float yaw = (float) Math.atan2(dir.getX(), dir.getZ());
        double segLen = 1.5;
        int segs = (int) Math.ceil(length / segLen);
        Set<UUID> hit = new HashSet<>();
        OneFx.snd(origin, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.4f, 0.5f);
        OneFx.snd(origin, Sound.ENTITY_WARDEN_DIG, 1f, 0.8f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectilePath(c.getUniqueId(), age -> OneFx.ground(origin.clone().add(dir.clone().multiply((age * segs / 10 + 0.5) * segLen)).add(0, 2.5, 0), 6), t -> {
            int from = t * segs / 10, to = Math.min(segs, (t + 1) * segs / 10);
            if (t >= 10 || from >= segs) return false;
            for (int i = from; i < to; i++) {
                double along = (i + 0.5) * segLen;
                Location mid = OneFx.ground(origin.clone().add(dir.clone().multiply(along)).add(0, 2.5, 0), 6);
                BlockData gd = groundData(mid);
                for (int s = -1; s <= 1; s += 2) {
                    Location at = mid.clone().add(side.clone().multiply(s * width / 4)).add(0, -0.55, 0);
                    float w = (float) (width / 2);
                    Quaternionf rest = new Quaternionf().rotateY(yaw);
                    BlockDisplay d = OneFx.block(at, gd, w, 0.6f, (float) segLen);
                    d.setViewRange(2f);
                    d.setTransformation(new Transformation(rest.transform(new Vector3f(-w / 2, 0, (float) -segLen / 2)), rest,
                            new Vector3f(w, 0.6f, (float) segLen), new Quaternionf()));
                    Quaternionf tilt = new Quaternionf().rotateY(yaw).rotateZ(s * 0.35f);
                    OneFx.later(1, () -> OneFx.animate(d, tilt.transform(new Vector3f(-w / 2, 0.55f, (float) -segLen / 2)), tilt,
                            new Vector3f(w, 0.6f, (float) segLen), 2));
                    Quaternionf sink = new Quaternionf().rotateY(yaw).rotateZ(-s * 0.2f);
                    OneFx.later(5, () -> OneFx.animate(d, sink.transform(new Vector3f(-w / 2, 0.1f, (float) -segLen / 2)), sink,
                            new Vector3f(w, 0.6f, (float) segLen), 6));
                    OneFx.later(24, () -> {
                        if (d.isValid()) OneFx.fx(d.getLocation().add(0, 0.6, 0), Particle.BLOCK, 4, 0.3, 0.05, gd);
                        OneFx.kill(d);
                    });
                }
                OneFx.fx(mid.clone().add(0, 0.2, 0), Particle.BLOCK, 18, width / 3, 0.15, gd);
                if (i % 2 == 0) OneFx.snd(mid, Sound.BLOCK_DEEPSLATE_BREAK, 1.2f, 0.5f);
                for (LivingEntity e : OneFx.near(c, mid, width + segLen)) {
                    Vector rel = e.getLocation().toVector().subtract(origin.toVector());
                    double a = rel.dot(dir), lat = Math.abs(rel.dot(side));
                    if (a < i * segLen - 0.5 || a > (i + 1) * segLen + 0.5 || lat > width / 2 + 0.4) continue;
                    if (Math.abs(e.getLocation().getY() - mid.getY()) > 1.6 || !hit.add(e.getUniqueId())) continue;
                    Damage.deal(c, e, dmg);
                    if (!OneFx.isBoss(e)) {
                        e.setVelocity(new Vector(0, -1, 0));
                        OneFx.root(e, root);
                    }
                    OneFx.fx(e.getLocation().add(0, 0.3, 0), Particle.BLOCK, 16, 0.3, 0.1, gd);
                }
            }
            return true;
        }), null);
        return true;
    }

    // ------------------------------------------------------------------ glacier_stair

    private static boolean glacierStair(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        int selfHeight = (int) ctx.num("self_height", 4), count = (int) ctx.num("pillars", 3);
        double radius = ctx.num("pillar_radius", 6), dmg = ctx.num("damage", 6), knock = ctx.num("knockup", 1.0);
        int duration = (int) ctx.num("duration", 160);
        Block base = c.getLocation().getBlock();
        if (!base.getRelative(0, -1, 0).getType().isSolid()) return false;
        BlockData packed = Material.PACKED_ICE.createBlockData(), blue = Material.BLUE_ICE.createBlockData();
        List<Block> placed = new ArrayList<>();
        List<Block> spots = new ArrayList<>();
        List<LivingEntity> foes = OneFx.near(c, c.getLocation(), radius);
        for (LivingEntity e : foes) {
            if (spots.size() >= count) break;
            spots.add(e.getLocation().getBlock());
            Damage.deal(c, e, dmg);
            if (!OneFx.isBoss(e)) e.setVelocity(e.getVelocity().setY(knock));
            OneFx.fx(e.getLocation(), Particle.SNOWFLAKE, 20, 0.4, 0.1);
        }
        for (int i = 0; spots.size() < count && i < count * 4; i++) {
            double a = OneFx.rnd().nextDouble() * Math.PI * 2, r = 2 + OneFx.rnd().nextDouble() * (radius - 2);
            Location g = OneFx.ground(c.getLocation().add(Math.cos(a) * r, 2, Math.sin(a) * r), 6);
            if (g.getBlock().getRelative(0, -1, 0).getType().isSolid()) spots.add(g.getBlock());
        }
        OneFx.snd(c.getLocation(), Sound.BLOCK_GLASS_PLACE, 1.4f, 0.5f);
        OneFx.snd(c.getLocation(), Sound.ENTITY_PLAYER_HURT_FREEZE, 1f, 0.6f);
        OneFx.loop(0, 2, t -> {
            int layer = t / 2;
            if (layer >= Math.max(selfHeight, 3) || !c.isValid()) return false;
            if (layer < selfHeight) {
                Location l = c.getLocation();
                Location up = base.getLocation().add(0.5, layer + 1.02, 0.5);
                up.setYaw(l.getYaw());
                up.setPitch(l.getPitch());
                c.teleport(up);
                c.setFallDistance(0);
                Block b = base.getRelative(0, layer, 0);
                if (OneFx.tempSet(b, layer == selfHeight - 1 ? blue : packed)) placed.add(b);
                OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.BLOCK, 10, 0.4, 0.1, packed);
                OneFx.snd(b.getLocation(), Sound.BLOCK_GLASS_PLACE, 1f, 0.6f + layer * 0.15f);
            }
            if (layer < 3) {
                for (Block s : spots) {
                    Block b = s.getRelative(0, layer, 0);
                    if (OneFx.tempSet(b, layer == 2 ? blue : packed)) placed.add(b);
                    OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.SNOWFLAKE, 6, 0.4, 0.05);
                    OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.BLOCK, 6, 0.4, 0.1, packed);
                }
            }
            return true;
        }, null);
        OneFx.later(duration, () -> {
            for (Block b : placed) {
                if (OneFx.isTemp(b) && b.getChunk().isLoaded() && OneFx.rnd().nextInt(2) == 0) {
                    OneFx.fx(b.getLocation().add(0.5, 0.5, 0.5), Particle.BLOCK, 8, 0.3, 0.1, packed);
                }
            }
            OneFx.restoreAll(placed);
            OneFx.snd(base.getLocation(), Sound.BLOCK_GLASS_BREAK, 1.4f, 0.6f);
        });
        return true;
    }

    // ------------------------------------------------------------------ impact_crater

    /**
     * Meteor call: a short molten windup at the hammer while the aimed area is marked, then a volley of meteors
     * streaks down onto it (the last and largest on the centre). Each meteor is one block display with a fire and
     * smoke trail; its impact is a block-safe blast (victims through {@link OneFx#near}, damage through
     * {@link Damage}) that leaves a short-lived crater of scorched shards and smoke. At most 4 displays per meteor
     * (20 per cast).
     */
    private static boolean impactCrater(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double range = ctx.num("range", 32);
        Location aim = OneFx.aimPoint(c, ctx.target(), range);
        Location centre = OneFx.level(OneFx.ground(aim.clone().add(0, 0.6, 0), 12));
        int meteors = (int) Math.max(1, Math.min(5, ctx.num("meteors", 5)));
        double spread = ctx.num("spread", ctx.num("max_radius", 12) * 0.5);
        double blast = ctx.num("blast_radius", ctx.num("base_radius", 4));
        double dmg = ctx.num("damage", 18);
        int windup = (int) Math.max(6, ctx.num("windup_ticks", 16));
        Particle.DustOptions mark = new Particle.DustOptions(Color.fromRGB(0xD7261E), 1.6f);
        if (c instanceof Player p) p.sendActionBar(Component.text("☄ The sky answers…", TextColor.color(0xFF7A1A)));
        OneFx.root(c, windup);
        OneFx.snd(c.getLocation(), Sound.BLOCK_FURNACE_FIRE_CRACKLE, 1.4f, 0.6f);
        OneFx.snd(c.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.5f, 1.6f);
        OneFx.loop(0, 1, t -> {
            if (!c.isValid() || !centre.isChunkLoaded()) return false;
            double u = t / (double) windup;
            Location hand = c.getEyeLocation().add(c.getEyeLocation().getDirection().multiply(0.6)).add(0, 0.4, 0);
            // embers spiral inward onto the raised hammer
            double r = 1.6 * (1 - u) + 0.2;
            double a0 = t * 0.7;
            for (int i = 0; i < 4; i++) {
                double a = a0 + Math.PI / 2 * i;
                OneFx.dust(hand.clone().add(Math.cos(a) * r, (i % 2 == 0 ? 0.4 : -0.4) * (1 - u), Math.sin(a) * r), MOLTEN, 1.3f, 1, 0);
            }
            OneFx.fx(hand, Particle.FLAME, 2, 0.12, 0.01);
            if (t % 3 == 0) OneFx.fx(hand, Particle.LAVA, 1, 0.08, 0);
            if (t % 4 == 0) {
                OneFx.snd(c.getLocation(), Sound.ITEM_FIRECHARGE_USE, 0.7f, (float) (0.5 + u));
                OneFx.ring(centre.clone().add(0, 0.15, 0), spread + blast * 0.5, 36, Particle.DUST, mark);
                OneFx.ring(centre.clone().add(0, 0.15, 0), (spread + blast * 0.5) * (1 - u), 18, Particle.FLAME, null);
            }
            if (t < windup) return true;
            OneFx.fx(hand, Particle.EXPLOSION, 1, 0, 0);
            OneFx.fx(hand, Particle.FLAME, 30, 0.2, 0.25);
            OneFx.snd(c.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1.2f, 0.5f);
            OneFx.snd(c.getLocation(), Sound.ENTITY_WITHER_SHOOT, 0.7f, 0.6f);
            OneFx.snd(centre, Sound.ITEM_TRIDENT_THUNDER, 1.2f, 0.7f);
            for (int i = 0; i < meteors; i++) {
                boolean big = i == meteors - 1;
                Location land;
                if (big) land = centre.clone();
                else {
                    double ang = Math.PI * 2 * i / Math.max(1, meteors - 1) + OneFx.rnd().nextDouble() * 0.8;
                    double d = spread * (0.45 + OneFx.rnd().nextDouble() * 0.55);
                    land = OneFx.level(OneFx.ground(centre.clone().add(Math.cos(ang) * d, 4, Math.sin(ang) * d), 10));
                }
                OneFx.later(1 + i * 6L, () -> meteor(c, land, big, big ? blast * 1.35 : blast, big ? dmg : dmg * 0.35));
            }
            return false;
        }, null);
        return true;
    }

    /** One falling meteor: display with a fire trail and a shrinking landing marker, then the impact. */
    private static void meteor(LivingEntity c, Location land, boolean big, double radius, double dmg) {
        if (!land.isChunkLoaded()) return;
        int fall = big ? 22 : 16;
        double height = big ? 30 : 24;
        double ang = OneFx.rnd().nextDouble() * Math.PI * 2;
        Vector slant = new Vector(Math.cos(ang), 0, Math.sin(ang)).multiply(big ? 9 : 7);
        Location top = land.clone().add(slant).add(0, height, 0);
        float size = big ? 2.4f : 1.3f;
        BlockDisplay rock = OneFx.block(top, Material.MAGMA_BLOCK.createBlockData(), size, size, size);
        rock.setTeleportDuration(1);
        rock.setViewRange(4f);
        Quaternionf tilt = new Quaternionf().rotateXYZ(0.6f, (float) ang, 0.4f);
        rock.setTransformation(new Transformation(tilt.transform(new Vector3f(-size / 2, -size / 2, -size / 2)), tilt,
                new Vector3f(size), new Quaternionf()));
        OneFx.snd(land, Sound.ENTITY_GHAST_SHOOT, big ? 1.6f : 1f, big ? 0.5f : 0.8f);
        Particle.DustOptions warn = new Particle.DustOptions(Color.fromRGB(0xFF3A1A), 1.4f);
        OneFx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> rock.getLocation(), t -> {
            if (!land.isChunkLoaded() || !rock.isValid()) return false;
            double u = Math.min(1, (t + 1) / (double) fall);
            double e = u * u;
            Location at = land.clone().add(slant.clone().multiply(1 - e)).add(0, height * (1 - e), 0);
            rock.teleport(at);
            OneFx.fx(at, Particle.FLAME, big ? 6 : 4, size * 0.3, 0.02);
            OneFx.fx(at, Particle.LARGE_SMOKE, big ? 3 : 2, size * 0.25, 0.01);
            OneFx.dust(at, MOLTEN, 2f, 2, size * 0.3);
            if (t % 2 == 0) OneFx.fx(at, Particle.LAVA, 1, 0.2, 0);
            if (t % 3 == 0) OneFx.ring(land.clone().add(0, 0.15, 0), radius * (1 - u * 0.6), 16, Particle.DUST, warn);
            if (u < 1) return true;
            impact(c, land, big, radius, dmg);
            return false;
        }), () -> OneFx.kill(rock));
    }

    /** Block-safe meteor blast: fire, debris, an expanding shock ring, damage with falloff and a brief crater. */
    private static void impact(LivingEntity c, Location g, boolean big, double radius, double dmg) {
        BlockData gd = groundData(g);
        Location up = g.clone().add(0, 0.4, 0);
        OneFx.fx(g, big ? Particle.EXPLOSION_EMITTER : Particle.EXPLOSION, big ? 2 : 3, radius * 0.25, 0);
        OneFx.fx(up, Particle.LAVA, big ? 30 : 14, radius * 0.4, 0);
        OneFx.fx(up, Particle.BLOCK, big ? 80 : 40, radius * 0.4, 0.2, gd);
        OneFx.fx(up, Particle.FLAME, big ? 50 : 25, radius * 0.25, 0.18);
        OneFx.fx(up, Particle.CAMPFIRE_COSY_SMOKE, big ? 14 : 6, radius * 0.3, 0.04);
        OneFx.snd(g, Sound.ENTITY_GENERIC_EXPLODE, big ? 2.4f : 1.6f, big ? 0.55f : 0.8f);
        OneFx.snd(g, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, big ? 1.8f : 1.2f, 0.6f);
        if (big) {
            OneFx.snd(g, Sound.ENTITY_DRAGON_FIREBALL_EXPLODE, 1.6f, 0.5f);
            OneFx.snd(g, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.9f, 0.6f);
        }
        OneFx.loop(0, 1, t -> {
            if (t > 5) return false;
            double r = radius * (t + 1) / 6.0;
            OneFx.ring(g.clone().add(0, 0.2, 0), r, (int) (14 + r * 4), Particle.FLAME, null);
            OneFx.ring(g.clone().add(0, 0.35, 0), r, (int) (6 + r * 2), Particle.BLOCK, gd);
            return true;
        }, null);
        if (c.isValid()) {
            for (LivingEntity e : OneFx.near(c, g, radius)) {
                double d = Math.min(radius, e.getLocation().distance(g));
                Damage.deal(c, e, dmg * (1 - 0.5 * d / radius));
                e.setFireTicks(Math.max(e.getFireTicks(), big ? 80 : 50));
                if (!OneFx.isBoss(e)) Damage.knock(e, g, (big ? 0.6 : 0.3) + 0.9 * (1 - d / radius), big ? 0.6 : 0.4);
            }
        }
        // crater: scorched shards around the rim plus embers and smoke that linger briefly
        List<BlockDisplay> crater = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            double a = Math.PI * 2 * i / 3 + OneFx.rnd().nextDouble() * 0.6;
            Location at = OneFx.ground(g.clone().add(Math.cos(a) * radius * 0.6, 2, Math.sin(a) * radius * 0.6), 5).add(0, -0.15, 0);
            Material m = i == 0 ? Material.MAGMA_BLOCK : Material.BLACKSTONE;
            float w = big ? 1.8f : 1.2f;
            BlockDisplay d = OneFx.block(at, m.createBlockData(), w, 0.35f, w);
            d.setViewRange(2f);
            Quaternionf q = new Quaternionf().rotateY((float) -a).rotateX((float) (OneFx.rnd().nextDouble() - 0.5) * 0.6f);
            d.setTransformation(new Transformation(q.transform(new Vector3f(-w / 2, 0, -w / 2)), q, new Vector3f(w, 0.35f, w), new Quaternionf()));
            crater.add(d);
        }
        OneFx.loop(4, 4, t -> {
            if (t > 48 || !g.isChunkLoaded()) return false;
            OneFx.fx(g.clone().add(0, 0.2, 0), Particle.CAMPFIRE_COSY_SMOKE, 1, radius * 0.25, 0.02);
            OneFx.fx(g.clone().add(0, 0.2, 0), Particle.SMALL_FLAME, 3, radius * 0.35, 0.01);
            OneFx.ring(g.clone().add(0, 0.1, 0), radius * 0.75, 10, Particle.FLAME, null);
            return true;
        }, null);
        OneFx.later(55, () -> {
            for (BlockDisplay d : crater) OneFx.animate(d, new Vector3f(-0.05f, -0.2f, -0.05f), new Quaternionf(), new Vector3f(0.1f), 10);
        });
        OneFx.later(66, () -> OneFx.killAll(crater));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        Runnable r = BREACHING.get(u);
        if (r != null) r.run();
        if (e.getPlayer().hasPotionEffect(PotionEffectType.SLOWNESS)) {
            PotionEffect s = e.getPlayer().getPotionEffect(PotionEffectType.SLOWNESS);
            if (s != null && s.getAmplifier() >= 9) e.getPlayer().removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }
}
