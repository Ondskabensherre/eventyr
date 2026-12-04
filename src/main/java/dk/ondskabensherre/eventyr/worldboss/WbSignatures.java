package dk.ondskabensherre.eventyr.worldboss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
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
import java.util.function.IntPredicate;

/**
 * The signatures of the exclusive world-boss rewards: island_drop (Cloudbreaker Halberd), cloudstep (Windborne
 * Keystone), stormquill (Thunderquill), gale_ascent (Galeheart Locket), caldera_rupture (Calderamaw Maul), afterburn
 * (Ashen Heartstone), crescent_orbit (Umbral Crescent) and penumbra (Penumbral Sigil). Every effect runs on its own
 * short task; {@link #shutdown()} cancels them all and removes every display they spawned.
 */
final class WbSignatures {

    private static final NamespacedKey STORM_SHOT = Keys.key("wb_stormquill");
    private static final Set<BukkitTask> TASKS = new HashSet<>();
    private static final Set<Display> DISPLAYS = new HashSet<>();
    /** Thunderquill arrows in flight: arrow -> shot params. */
    private static final Map<UUID, Shot> SHOTS = new HashMap<>();
    /** Cloudstep: bearers currently cushioned (waiting for their landing). */
    private static final Map<UUID, Cushion> CUSHIONS = new HashMap<>();

    private record Shot(UUID caster, double damage, int chains, double chainRange, double falloff) {}

    private record Cushion(double startY, double fallen, int lastSlow) {}

    private WbSignatures() {}

    static void register(AbilityModule m) {
        m.registerSignature("undertow_covenant", ctx -> spectacleSignature(ctx, true));
        m.registerSignature("first_forge", ctx -> spectacleSignature(ctx, false));
        m.registerSignature("ossuary_reaping", ctx -> {
            Player p = ctx.player(); if (p == null) return false;
            Location at = p.getLocation();
            WFx.ring(at.getWorld(), at, 6, WFx.dust(Color.fromRGB(0xE5DFC5), 1.1f), 36);
            later(20, () -> {
                if (!p.isOnline() || p.isDead() || !p.getWorld().equals(at.getWorld())
                        || !"ossuary_greataxe".equals(ItemModule.idOf(p.getInventory().getItemInMainHand()))) return;
                for (LivingEntity target : Targets.cone(p, 6, 110)) {
                    if (!p.hasLineOfSight(target)) continue;
                    double damage = ctx.num("damage", 32);
                    if (target instanceof Player) damage = Math.min(damage * .4,
                            target.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue() * .35);
                    Damage.deal(p, target, damage, org.bukkit.damage.DamageType.PLAYER_ATTACK);
                }
                WFx.sound(at, Sound.ENTITY_WITHER_SKELETON_DEATH, 1f, .6f);
            });
            return true;
        });
        m.registerSignature("island_drop", WbSignatures::islandDrop);
        m.registerSignature("cloudstep", WbSignatures::cloudstep);
        m.registerSignature("stormquill", WbSignatures::stormquill);
        m.registerSignature("gale_ascent", WbSignatures::galeAscent);
        m.registerSignature("caldera_rupture", WbSignatures::calderaRupture);
        m.registerSignature("afterburn", WbSignatures::afterburn);
        m.registerSignature("crescent_orbit", WbSignatures::crescentOrbit);
        m.registerSignature("penumbra", WbSignatures::penumbra);
        m.registerSignature("skybreak_oath", WbSignatures::islandDrop);
        m.registerSignature("crown_verdict", WbSignatures::stormquill);
        m.registerSignature("caldera_oath", WbSignatures::calderaRupture);
        m.registerSignature("dusk_requiem", WbSignatures::crescentOrbit);
        dk.ondskabensherre.eventyr.mythic.SolarArsenal.register(m);
    }

    static void shutdown() {
        dk.ondskabensherre.eventyr.mythic.SolarArsenal.shutdown();
        for (BukkitTask t : TASKS) t.cancel();
        TASKS.clear();
        for (Display d : DISPLAYS) d.remove();
        DISPLAYS.clear();
        SHOTS.clear();
        CUSHIONS.clear();
    }

    // ------------------------------------------------------------------ helpers

    /** Fixed-origin, interruptible versions of the earned boss patterns, using the normal armor/PvP pipeline. */
    private static boolean spectacleSignature(AbilityContext ctx, boolean tide) {
        Player p=ctx.player();if(p==null || TASKS.size()>=24)return false;
        String item=tide?"undertow_trident":"first_forge_maul";
        Location from=p.getLocation();Vector dir=Attacks.Cast.flat(from.getDirection());
        var shape=tide?SpectaclePattern.ring(from.getX(),from.getZ(),2,6)
                :SpectaclePattern.lane(from.getX(),from.getZ(),dir.getX(),dir.getZ(),9,1.5);
        Particle.DustOptions dust=WFx.dust(Color.fromRGB(tide?0x78E4D7:0xFFA551),1.3f);
        loop(1,age->{
            if(!p.isOnline() || p.isDead() || !p.getWorld().equals(from.getWorld())
                    || !item.equals(ItemModule.idOf(p.getInventory().getItemInMainHand())))return false;
            if(age<24) {
                if(age%4==0) {
                    if(tide){WFx.ring(from.getWorld(),from,2,dust,18);WFx.ring(from.getWorld(),from,6,dust,32);}
                    else for(int side:new int[]{-1,1})for(int i=0;i<=18;i++)from.getWorld().spawnParticle(Particle.DUST,
                            from.clone().add(dir.clone().multiply(i*.5)).add(-dir.getZ()*side*1.5,.15,dir.getX()*side*1.5),1,dust);
                }
                return true;
            }
            for(LivingEntity v:Targets.near(p,from,11)) {
                Location at=v.getLocation();
                if(Math.abs(at.getY()-from.getY())>3 || !shape.contains(at.getX(),at.getZ()) || !p.hasLineOfSight(v))continue;
                double damage=ctx.num("damage",tide?34:42);
                if(v instanceof Player)damage=Math.min(4,damage*.25);
                Damage.deal(p,v,damage,org.bukkit.damage.DamageType.PLAYER_ATTACK);
                if(tide) {Vector pull=from.toVector().subtract(at.toVector()).setY(.1);if(pull.lengthSquared()>.1)v.setVelocity(pull.normalize().multiply(.35));}
            }
            WFx.sound(from,tide?Sound.ITEM_TRIDENT_RETURN:Sound.BLOCK_ANVIL_LAND,1,.7f);return false;
        });
        return true;
    }

    /** Runs {@code step} every {@code period} ticks with a counter (0, 1, 2 ...) until it returns false. */
    private static void loop(int period, IntPredicate step) {
        int[] n = {0};
        BukkitTask[] self = new BukkitTask[1];
        self[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.WbSignatures").runTaskTimer(Eventyr.get(), () -> {
            boolean go;
            try {
                go = step.test(n[0]++);
            } catch (RuntimeException ex) {
                Eventyr.get().getLogger().warning("World boss signature effect failed: " + ex);
                go = false;
            }
            if (!go) {
                self[0].cancel();
                TASKS.remove(self[0]);
            }
        }, 1L, Math.max(1, period));
        TASKS.add(self[0]);
    }

    private static void later(int delay, Runnable r) {
        BukkitTask[] self = new BukkitTask[1];
        self[0] = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.WbSignatures").runTaskLater(Eventyr.get(), () -> {
            TASKS.remove(self[0]);
            r.run();
        }, Math.max(1, delay));
        TASKS.add(self[0]);
    }

    private static void removeDisplay(Display d) {
        DISPLAYS.remove(d);
        d.remove();
    }

    private static boolean alive(LivingEntity e) {
        return e != null && e.isValid() && !e.isDead();
    }

    /** First solid floor at or below {@code l} (up to {@code depth} blocks), standing height; null if none. */
    private static Location ground(Location l, int depth) {
        Block b = l.getBlock();
        for (int i = 0; i <= depth; i++) {
            Block below = b.getRelative(0, -i - 1, 0);
            if (below.getType().isSolid() && !b.getRelative(0, -i, 0).getType().isSolid()) {
                return new Location(l.getWorld(), l.getX(), below.getY() + 1.0, l.getZ());
            }
        }
        return null;
    }

    private static boolean standing(LivingEntity e) {
        Location l = e.getLocation();
        return l.clone().subtract(0, 0.08, 0).getBlock().getType().isSolid() && e.getVelocity().getY() <= 0.01;
    }

    private static void sound(Location at, Sound s, float volume, float pitch) {
        at.getWorld().playSound(at, s, SoundCategory.PLAYERS, volume, pitch);
    }

    private static void ring(World w, Location c, double r, Particle.DustOptions dust, int max) {
        WFx.ring(w, c, r, dust, max);
    }

    // ------------------------------------------------------------------ island_drop (Cloudbreaker Halberd)

    private static boolean islandDrop(AbilityContext ctx) {
        LivingEntity caster = ctx.caster();
        double damage = ctx.num("damage", 14), radius = ctx.num("radius", 4), launch = ctx.num("launch", 0.9);
        int delay = (int) Math.max(8, ctx.num("delay", 18));
        Location aim = Targets.aim(caster, ctx.num("range", 24));
        Location floor = ground(aim.clone().add(0, 0.5, 0), 10);
        if (floor == null) floor = aim;
        Location impact = floor;
        World w = impact.getWorld();
        float s = 2.2f;
        Location top = impact.clone().add(-s / 2, 14, -s / 2);
        top.setYaw(0);
        top.setPitch(0);
        BlockDisplay grass = chunk(top, Material.GRASS_BLOCK.createBlockData(), s, 0);
        BlockDisplay dirt = chunk(top, Material.COARSE_DIRT.createBlockData(), s * 0.8f, -s * 0.8f);
        w.spawnParticle(Particle.CLOUD, top.clone().add(s / 2, 0.5, s / 2), 30, 1.4, 0.4, 1.4, 0.05, null, true);
        sound(top, Sound.BLOCK_ROOTED_DIRT_BREAK, 2f, 0.5f);
        sound(caster.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.6f);
        Particle.DustOptions warn = WFx.dust(Color.fromRGB(0x9BD46B), 1.6f);
        Particle.DustOptions hot = WFx.dust(Color.fromRGB(0xFFF2B0), 1.8f);
        loop(1, t -> {
            double p = Math.min(1, (t + 1) / (double) delay);
            double y = 14 * (1 - p * p);
            Location at = impact.clone().add(-s / 2, y, -s / 2);
            if (grass.isValid()) grass.teleport(at);
            if (dirt.isValid()) dirt.teleport(at);
            if (t % 2 == 0) {
                ring(w, impact.clone().add(0, 0.15, 0), radius, p > 0.75 ? hot : warn, 32);
                ring(w, impact.clone().add(0, 0.15, 0), radius * p, warn, 20);
            }
            if (t % 3 == 0) w.spawnParticle(Particle.FALLING_DUST, at.clone().add(s / 2, -0.4, s / 2), 3, 0.8, 0.1, 0.8, 0,
                    Material.DIRT.createBlockData(), true);
            if (t + 1 < delay) return true;
            w.spawnParticle(Particle.EXPLOSION, impact, 2, 0.6, 0.2, 0.6, 0, null, true);
            w.spawnParticle(Particle.BLOCK, impact.clone().add(0, 0.4, 0), 40, radius * 0.4, 0.3, radius * 0.4, 0,
                    Material.GRASS_BLOCK.createBlockData(), true);
            w.spawnParticle(Particle.BLOCK, impact.clone().add(0, 0.4, 0), 30, radius * 0.4, 0.3, radius * 0.4, 0,
                    Material.DIRT.createBlockData(), true);
            sound(impact, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.7f);
            sound(impact, Sound.BLOCK_ROOTED_DIRT_BREAK, 2f, 0.6f);
            for (LivingEntity v : Targets.near(caster, impact, radius)) {
                Damage.deal(caster, v, damage);
                v.setVelocity(v.getVelocity().add(new Vector(0, launch, 0)));
            }
            later(6, () -> {
                for (BlockDisplay d : List.of(grass, dirt)) {
                    if (d.isValid()) w.spawnParticle(Particle.BLOCK, d.getLocation().add(s / 2, 0.5, s / 2), 20, 0.8, 0.5, 0.8, 0,
                            d.getBlock(), true);
                    removeDisplay(d);
                }
                sound(impact, Sound.BLOCK_GRASS_BREAK, 1.4f, 0.6f);
            });
            return false;
        });
        return true;
    }

    private static BlockDisplay chunk(Location at, BlockData data, float size, float yOffset) {
        BlockDisplay d = at.getWorld().spawn(at, BlockDisplay.class, bd -> {
            bd.setPersistent(false);
            bd.addScoreboardTag(WorldBossModule.TAG);
            bd.setBlock(data);
            bd.setTeleportDuration(1);
            bd.setViewRange(4f);
            float inset = (2.2f - size) / 2;
            bd.setTransformation(new Transformation(new Vector3f(inset, yOffset, inset), new Quaternionf(),
                    new Vector3f(size), new Quaternionf()));
        });
        DISPLAYS.add(d);
        return d;
    }

    // ------------------------------------------------------------------ cloudstep (Windborne Keystone)

    private static boolean cloudstep(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || CUSHIONS.containsKey(p.getUniqueId())) return false;
        double minFall = ctx.num("min_fall", 7);
        if (p.getFallDistance() < minFall || p.isGliding() || p.isFlying() || p.isInWater() || p.getVelocity().getY() > -0.2) return false;
        int slowTicks = (int) ctx.num("slow_ticks", 50);
        double radius = ctx.num("radius", 4), base = ctx.num("damage", 4), perBlock = ctx.num("damage_per_block", 0.4);
        double max = ctx.num("max_damage", 16);
        UUID id = p.getUniqueId();
        CUSHIONS.put(id, new Cushion(p.getLocation().getY(), p.getFallDistance(), Bukkit.getCurrentTick()));
        cushion(p, slowTicks);
        loop(1, t -> {
            Cushion c = CUSHIONS.get(id);
            if (c == null || !p.isOnline() || p.isDead() || t > 240) {
                CUSHIONS.remove(id);
                return false;
            }
            if (p.isInWater() || p.isFlying()) {
                CUSHIONS.remove(id);
                return false;
            }
            if (!standing(p)) {
                if (Bukkit.getCurrentTick() - c.lastSlow() >= 60 && !p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
                    cushion(p, slowTicks);
                    CUSHIONS.put(id, new Cushion(c.startY(), c.fallen(), Bukkit.getCurrentTick()));
                }
                if (t % 4 == 0) p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 2, 0.3, 0.05, 0.3, 0.01, null, true);
                return true;
            }
            CUSHIONS.remove(id);
            double fallen = c.fallen() + Math.max(0, c.startY() - p.getLocation().getY());
            double dmg = Math.min(max, base + perBlock * fallen);
            Location at = p.getLocation();
            World w = p.getWorld();
            w.spawnParticle(Particle.CLOUD, at.clone().add(0, 0.2, 0), 26, radius * 0.35, 0.1, radius * 0.35, 0.12, null, true);
            w.spawnParticle(Particle.GUST_EMITTER_SMALL, at, 1, 0, 0, 0, 0, null, true);
            ring(w, at.clone().add(0, 0.2, 0), radius, WFx.dust(Color.fromRGB(0xE8F4FF), 1.6f), 30);
            sound(at, Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, 0.8f);
            sound(at, Sound.BLOCK_WOOL_PLACE, 1f, 0.5f);
            for (LivingEntity v : Targets.near(p, at, radius)) {
                Damage.deal(p, v, dmg);
                Damage.knock(v, at, 0.9, 0.35);
            }
            p.sendActionBar(Component.text("Cloudstep · landing shockwave " + Math.round(dmg), TextColor.color(0xBFE6FF)));
            return false;
        });
        return true;
    }

    private static void cushion(Player p, int ticks) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, Math.max(10, ticks), 0, true, false, true));
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 14, 0.5, 0.1, 0.5, 0.03, null, true);
        sound(p.getLocation(), Sound.BLOCK_WOOL_PLACE, 1f, 0.6f);
    }

    // ------------------------------------------------------------------ stormquill (Thunderquill)

    private static boolean stormquill(AbilityContext ctx) {
        Projectile proj = ctx.projectile();
        if (proj == null) return false;
        Shot shot = new Shot(ctx.caster().getUniqueId(), ctx.num("damage", 12), (int) ctx.num("chains", 3),
                ctx.num("chain_range", 6), ctx.num("falloff", 0.2));
        proj.getPersistentDataContainer().set(STORM_SHOT, PersistentDataType.BYTE, (byte) 1);
        SHOTS.put(proj.getUniqueId(), shot);
        sound(ctx.caster().getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.6f, 1.6f);
        UUID pid = proj.getUniqueId();
        loop(1, t -> {
            if (!proj.isValid() || t > 60 || !SHOTS.containsKey(pid)) {
                if (t > 60) SHOTS.remove(pid);
                return false;
            }
            proj.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, proj.getLocation(), 3, 0.08, 0.08, 0.08, 0.02, null, true);
            if (t % 4 == 0) proj.getWorld().spawnParticle(Particle.CLOUD, proj.getLocation(), 1, 0.05, 0.05, 0.05, 0, null, true);
            return true;
        });
        return true;
    }

    /** Called by the module for every projectile hit; resolves Thunderquill arrows. */
    static void onProjectileHit(ProjectileHitEvent e) {
        Projectile proj = e.getEntity();
        if (!proj.getPersistentDataContainer().has(STORM_SHOT)) return;
        Shot shot = SHOTS.remove(proj.getUniqueId());
        proj.getPersistentDataContainer().remove(STORM_SHOT);
        if (shot == null) return;
        Entity ce = Bukkit.getEntity(shot.caster());
        if (!(ce instanceof LivingEntity caster) || !caster.isValid()) return;
        Location at = proj.getLocation();
        LivingEntity first = null;
        if (e.getHitEntity() instanceof LivingEntity le && Targets.canHit(caster, le)) first = le;
        else if (e.getHitBlock() != null) {
            List<LivingEntity> near = Targets.near(caster, at, 2.5);
            if (!near.isEmpty()) first = near.getFirst();
        }
        World w = at.getWorld();
        Location strikeAt = first != null ? first.getLocation() : at;
        w.strikeLightningEffect(strikeAt);
        w.spawnParticle(Particle.ELECTRIC_SPARK, strikeAt.clone().add(0, 1, 0), 30, 0.6, 1, 0.6, 0.2, null, true);
        if (first == null) return;
        LivingEntity cur = first;
        double dmg = shot.damage();
        Set<UUID> struck = new HashSet<>();
        for (int jump = 0; jump <= shot.chains() && cur != null; jump++) {
            LivingEntity victim = cur;
            struck.add(victim.getUniqueId());
            Damage.deal(caster, victim, dmg);
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 0, false, true, true));
            LivingEntity next = null;
            for (LivingEntity n : Targets.near(caster, victim.getLocation(), shot.chainRange())) {
                if (!struck.contains(n.getUniqueId())) { next = n; break; }
            }
            if (next != null) {
                WFx.line(w, victim.getLocation().add(0, victim.getHeight() / 2, 0), next.getLocation().add(0, next.getHeight() / 2, 0),
                        Particle.ELECTRIC_SPARK, null, 0.35);
                sound(next.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.5f, 1.8f);
            }
            dmg *= Math.max(0, 1 - shot.falloff());
            cur = next;
        }
    }

    // ------------------------------------------------------------------ gale_ascent (Galeheart Locket)

    private static boolean galeAscent(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || p.getLocation().getPitch() > -55 || !standing(p) || p.isFlying()) return false;
        double power = ctx.num("power", 1.5), radius = ctx.num("radius", 5), damage = ctx.num("damage", 6);
        double knock = ctx.num("knockback", 1.6);
        int slow = (int) ctx.num("slow_ticks", 80);
        Location at = p.getLocation();
        World w = p.getWorld();
        for (LivingEntity v : Targets.near(p, at, radius)) {
            Damage.deal(p, v, damage);
            Damage.knock(v, at, knock, 0.4);
        }
        p.setVelocity(p.getVelocity().setY(power));
        p.setFallDistance(0);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, slow, 0, true, false, true));
        w.spawnParticle(Particle.GUST_EMITTER_SMALL, at, 1, 0, 0, 0, 0, null, true);
        ring(w, at.clone().add(0, 0.2, 0), radius, WFx.dust(Color.fromRGB(0xD8F0FF), 1.5f), 32);
        sound(at, Sound.ENTITY_BREEZE_WIND_BURST, 1.4f, 0.9f);
        loop(1, t -> {
            if (t >= 14 || !p.isOnline()) return false;
            Location l = p.getLocation();
            for (int i = 0; i < 3; i++) {
                double a = t * 0.9 + i * Math.PI * 2 / 3;
                w.spawnParticle(Particle.CLOUD, l.getX() + Math.cos(a) * 0.9, l.getY() - 0.4, l.getZ() + Math.sin(a) * 0.9,
                        1, 0, 0, 0, 0, null, true);
            }
            return true;
        });
        return true;
    }

    // ------------------------------------------------------------------ caldera_rupture (Calderamaw Maul)

    private static boolean calderaRupture(AbilityContext ctx) {
        LivingEntity caster = ctx.caster();
        int count = (int) Math.max(1, ctx.num("count", 5));
        double spacing = ctx.num("spacing", 3), radius = ctx.num("radius", 2.5), damage = ctx.num("damage", 11);
        double knockup = ctx.num("knockup", 0.7);
        int fire = (int) (ctx.num("fire_seconds", 3) * 20);
        Vector dir = caster.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        dir.normalize();
        Location origin = caster.getLocation();
        World w = origin.getWorld();
        List<Location> points = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Location probe = origin.clone().add(dir.clone().multiply(spacing * i)).add(0, 2, 0);
            Location g = ground(probe, 8);
            points.add(g != null ? g : probe.subtract(0, 2, 0));
        }
        double length = spacing * count;
        BlockData magma = Material.MAGMA_BLOCK.createBlockData();
        Map<UUID, Integer> hits = new HashMap<>();
        Vector d = dir.clone();
        sound(origin, Sound.BLOCK_BASALT_BREAK, 1.6f, 0.5f);
        loop(1, t -> {
            if (!alive(caster)) return false;
            if (t < 10) {
                double reach = length * (t + 1) / 10.0;
                for (double s = reach - length / 10; s <= reach; s += 0.8) {
                    if (s < 0.5) continue;
                    Location l = origin.clone().add(d.clone().multiply(s));
                    Location g = ground(l.clone().add(0, 2, 0), 8);
                    w.spawnParticle(Particle.BLOCK, (g != null ? g : l).add(0, 0.1, 0), 3, 0.15, 0.05, 0.15, 0, magma, true);
                }
                if (t % 3 == 0) sound(origin.clone().add(d.clone().multiply(reach)), Sound.BLOCK_BASALT_BREAK, 1.2f, 0.6f);
                return true;
            }
            int k = t - 10;
            if (k % 4 != 0) return true;
            int i = k / 4;
            if (i >= points.size()) return false;
            Location g = points.get(i);
            w.spawnParticle(Particle.FLAME, g.clone().add(0, 1.4, 0), 26, 0.35, 1.3, 0.35, 0.04, null, true);
            w.spawnParticle(Particle.LAVA, g.clone().add(0, 0.5, 0), 8, 0.4, 0.3, 0.4, 0, null, true);
            w.spawnParticle(Particle.LARGE_SMOKE, g.clone().add(0, 2.5, 0), 4, 0.3, 0.4, 0.3, 0.02, null, true);
            sound(g, Sound.ENTITY_BLAZE_SHOOT, 1.4f, 0.6f);
            for (LivingEntity v : Targets.near(caster, g.clone().add(0, 0.8, 0), radius)) {
                int n = hits.merge(v.getUniqueId(), 1, Integer::sum);
                if (n > 2) continue;
                Damage.deal(caster, v, damage);
                v.setVelocity(v.getVelocity().add(new Vector(0, knockup, 0)));
                v.setFireTicks(Math.max(v.getFireTicks(), fire));
            }
            return i + 1 < points.size();
        });
        return true;
    }

    // ------------------------------------------------------------------ afterburn (Ashen Heartstone)

    private static boolean afterburn(AbilityContext ctx) {
        LivingEntity caster = ctx.caster();
        LivingEntity dead = ctx.target();
        if (dead == null) return false;
        Location at = dead.getLocation().add(0, 0.6, 0);
        int delay = (int) Math.max(2, ctx.num("delay", 10));
        double radius = ctx.num("radius", 4), damage = ctx.num("damage", 8);
        int fire = (int) (ctx.num("fire_seconds", 4) * 20);
        World w = at.getWorld();
        sound(at, Sound.BLOCK_FIRE_AMBIENT, 1.4f, 0.7f);
        loop(1, t -> {
            if (t < delay) {
                double r = 1.2 * (1 - (double) t / delay) + 0.2;
                for (int i = 0; i < 4; i++) {
                    double a = t * 0.8 + i * Math.PI / 2;
                    w.spawnParticle(Particle.SMALL_FLAME, at.getX() + Math.cos(a) * r, at.getY() + t * 0.04, at.getZ() + Math.sin(a) * r,
                            1, 0, 0, 0, 0, null, true);
                }
                if (t % 3 == 0) w.spawnParticle(Particle.LAVA, at, 1, 0.2, 0.2, 0.2, 0, null, true);
                return true;
            }
            w.spawnParticle(Particle.FLAME, at, 40, radius * 0.3, 0.4, radius * 0.3, 0.12, null, true);
            w.spawnParticle(Particle.EXPLOSION, at, 1, 0, 0, 0, 0, null, true);
            sound(at, Sound.ENTITY_BLAZE_HURT, 1.2f, 0.5f);
            sound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.3f);
            if (!alive(caster)) return false;
            for (LivingEntity v : Targets.near(caster, at, radius)) {
                Damage.deal(caster, v, damage);
                v.setFireTicks(Math.max(v.getFireTicks(), fire));
            }
            return false;
        });
        return true;
    }

    // ------------------------------------------------------------------ crescent_orbit (Umbral Crescent)

    private static boolean crescentOrbit(AbilityContext ctx) {
        LivingEntity caster = ctx.caster();
        double range = ctx.num("range", 10), damage = ctx.num("damage", 12), heal = ctx.num("heal_percent", 0.2);
        int dark = (int) ctx.num("darkness_ticks", 50);
        ItemStack shown = ctx.item() != null ? ctx.item().clone() : ItemModule.get().create("umbral_crescent", 1);
        if (shown == null) shown = new ItemStack(Material.NETHERITE_HOE);
        shown.setAmount(1);
        Vector look = caster.getLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1e-4) look = new Vector(0, 0, 1);
        look.normalize();
        double startAngle = Math.atan2(look.getZ(), look.getX());
        Location from = caster.getLocation().add(0, 1.1, 0);
        ItemStack item = shown;
        ItemDisplay blade = from.getWorld().spawn(from, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(WorldBossModule.TAG);
            d.setItemStack(item);
            d.setTeleportDuration(1);
            d.setInterpolationDuration(1);
            d.setViewRange(4f);
            d.setBrightness(new Display.Brightness(10, 10));
        });
        DISPLAYS.add(blade);
        World w = from.getWorld();
        List<Set<UUID>> legs = List.of(new HashSet<>(), new HashSet<>(), new HashSet<>());
        sound(from, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 0.5f);
        loop(1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(caster.getUniqueId(), () -> blade.getLocation(), t -> {
            if (!alive(caster) || caster.getWorld() != w || !blade.isValid() || t >= 36) {
                w.spawnParticle(Particle.SQUID_INK, blade.getLocation(), 6, 0.2, 0.2, 0.2, 0.02, null, true);
                removeDisplay(blade);
                return false;
            }
            Location hand = caster.getLocation().add(0, 1.1, 0);
            int leg = t / 12;
            double p = (t % 12 + 1) / 12.0;
            Location pos;
            if (leg == 0) {
                double a = startAngle;
                pos = hand.clone().add(Math.cos(a) * range * p, 0, Math.sin(a) * range * p);
            } else if (leg == 1) {
                double a = startAngle + Math.PI * p;
                pos = hand.clone().add(Math.cos(a) * range, 0, Math.sin(a) * range);
            } else {
                double a = startAngle + Math.PI;
                double r = range * (1 - p);
                pos = hand.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
            }
            pos.setYaw(0);
            pos.setPitch(0);
            blade.teleport(pos);
            blade.setInterpolationDelay(0);
            blade.setTransformation(new Transformation(new Vector3f(),
                    new Quaternionf().rotateY(t * 1.1f).rotateX((float) Math.PI / 2), new Vector3f(1.8f), new Quaternionf()));
            w.spawnParticle(Particle.SQUID_INK, pos, 2, 0.15, 0.05, 0.15, 0.01, null, true);
            if (t % 2 == 0) w.spawnParticle(Particle.END_ROD, pos, 1, 0.1, 0.05, 0.1, 0.01, null, true);
            if (t % 4 == 0) sound(pos, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 0.55f);
            Set<UUID> done = legs.get(Math.min(2, leg));
            for (LivingEntity v : Targets.near(caster, pos, 1.8 + 0.6)) {
                if (!done.add(v.getUniqueId())) continue;
                double before = v.getHealth();
                Damage.deal(caster, v, damage);
                double dealt = Math.max(0, before - (v.isDead() ? 0 : v.getHealth()));
                v.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, dark, 0, false, true, true));
                w.spawnParticle(Particle.SWEEP_ATTACK, v.getLocation().add(0, v.getHeight() / 2, 0), 1, 0, 0, 0, 0, null, true);
                var max = caster.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                if (dealt > 0 && max != null) caster.setHealth(Math.min(max.getValue(), caster.getHealth() + dealt * heal));
            }
            return true;
        }));
        return true;
    }

    // ------------------------------------------------------------------ penumbra (Penumbral Sigil)

    private static boolean penumbra(AbilityContext ctx) {
        LivingEntity bearer = ctx.caster();
        if (!(ctx.event() instanceof EntityDamageEvent e) || e.isCancelled()) return false;
        var maxAttr = bearer.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        double max = maxAttr == null ? 20 : maxAttr.getValue();
        double after = bearer.getHealth() - e.getFinalDamage();
        if (after >= max * ctx.num("threshold", 0.4)) return false;
        double reduce = Math.max(0, Math.min(1, ctx.num("reduce", 0.5)));
        Damage.reduce(e, reduce);
        int shroud = (int) ctx.num("shroud_ticks", 70);
        double radius = ctx.num("radius", 7);
        bearer.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, shroud, 1, false, true, true));
        bearer.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, shroud, 0, false, false, true));
        bearer.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, shroud / 2, 1, false, true, true));
        Location at = bearer.getLocation().add(0, 1, 0);
        World w = at.getWorld();
        w.spawnParticle(Particle.SQUID_INK, at, 40, 0.6, 0.8, 0.6, 0.05, null, true);
        w.spawnParticle(Particle.REVERSE_PORTAL, at, 50, 0.8, 1, 0.8, 0.1, null, true);
        sound(at, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.4f, 0.7f);
        for (Entity n : w.getNearbyEntities(at, radius, radius, radius, x -> x instanceof Mob)) {
            Mob m = (Mob) n;
            if (bearer.equals(m.getTarget())) m.setTarget(null);
        }
        for (LivingEntity v : Targets.near(bearer, at, radius)) {
            v.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, true, true));
            v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, false, true, true));
        }
        if (bearer instanceof Player p) p.sendActionBar(Component.text("Penumbra · you fold into the eclipse", TextColor.color(0xB48CFF)));
        loop(5, t -> {
            if (t * 5 >= shroud || !alive(bearer)) return false;
            w.spawnParticle(Particle.SQUID_INK, bearer.getLocation().add(0, 0.3, 0), 2, 0.3, 0.1, 0.3, 0.01, null, true);
            return true;
        });
        return true;
    }
}
