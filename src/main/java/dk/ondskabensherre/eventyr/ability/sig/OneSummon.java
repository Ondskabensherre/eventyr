package dk.ondskabensherre.eventyr.ability.sig;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Summons of part one: bone_phalanx (a stationary skeleton shield-wall that draws aggression and blocks
 * projectiles), deploy_turret (a plasma turret with a hitbox and health) and legion_muster (owned iron golems that
 * leap at whatever their owner strikes). Summons carry PDC {@link OneFx#OWNER} and join the owner's team; they drop
 * nothing and are removed on expiry, owner logout and plugin disable.
 */
final class OneSummon implements Listener {

    private static final Color PLASMA = Color.fromRGB(0x4FE6FF);

    private record Phalanx(List<Skeleton> wall, BlockData bone) {}
    private static final class Turret {
        UUID owner;
        Interaction box;
        List<org.bukkit.entity.Display> parts = new ArrayList<>();
        BlockDisplay head;
        double hp, maxHp;
        long lastHurt;
    }
    private static final class Legion {
        final List<IronGolem> golems = new ArrayList<>();
        final Map<UUID, Long> lastLeap = new HashMap<>();
        double leapRange;
    }

    private static final Map<UUID, Phalanx> PHALANXES = new HashMap<>();
    private static final Map<UUID, UUID> WALL_OWNER = new HashMap<>();
    private static final Map<UUID, Turret> TURRETS = new HashMap<>();
    private static final Map<UUID, Turret> TURRET_BOXES = new HashMap<>();
    private static final Map<UUID, Legion> LEGIONS = new HashMap<>();
    private static final Map<UUID, UUID> GOLEM_OWNER = new HashMap<>();

    private OneSummon() {}

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new OneSummon(), OneFx.pl());
        m.registerSignature("bone_phalanx", OneSummon::bonePhalanx);
        m.registerSignature("deploy_turret", OneSummon::deployTurret);
        m.registerSignature("legion_muster", OneSummon::legionMuster);
        OneFx.onDisable(() -> {
            for (Phalanx p : PHALANXES.values()) for (Skeleton s : p.wall()) leaveTeam(s);
            for (Legion l : LEGIONS.values()) for (IronGolem g : l.golems) leaveTeam(g);
            PHALANXES.clear();
            WALL_OWNER.clear();
            TURRETS.clear();
            TURRET_BOXES.clear();
            LEGIONS.clear();
            GOLEM_OWNER.clear();
        });
    }

    private static void own(Player p, Entity e) {
        e.getPersistentDataContainer().set(OneFx.OWNER, PersistentDataType.STRING, p.getUniqueId().toString());
        Team t = Targets.team(p);
        if (t != null) t.addEntity(e);
    }

    private static void leaveTeam(Entity e) {
        Team t = Bukkit.getScoreboardManager().getMainScoreboard().getEntityTeam(e);
        if (t != null) t.removeEntity(e);
    }

    private static Entity source(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof Projectile p && p.getShooter() instanceof Entity s) return s;
        return d;
    }

    /** True if {@code who} is the owner or a teammate of the owner. */
    private static boolean friendly(UUID owner, Entity who) {
        if (who.getUniqueId().equals(owner)) return true;
        Player op = Bukkit.getPlayer(owner);
        return op != null && who instanceof Player wp && Targets.teammates(op, wp);
    }

    // ------------------------------------------------------------------ bone_phalanx

    private static boolean bonePhalanx(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        collapse(p.getUniqueId(), 0);
        int count = (int) ctx.num("count", 5);
        int duration = (int) ctx.num("duration", 300);
        double collapseDmg = ctx.num("collapse_damage", 4);
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(1, 0, 0);
        dir.normalize();
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        Location centre = p.getLocation().add(dir.clone().multiply(2));
        float yaw = p.getLocation().getYaw();
        BlockData bone = Material.BONE_BLOCK.createBlockData();
        List<Skeleton> wall = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Location g = OneFx.ground(centre.clone().add(side.clone().multiply((i - (count - 1) / 2.0) * 1.1)).add(0, 2, 0), 6);
            if (!OneFx.standable(g.getBlock())) continue;
            g.setYaw(yaw);
            g.setPitch(0);
            Location below = g.clone().add(0, -1.6, 0);
            Skeleton s = OneFx.track(p.getWorld().spawn(below, Skeleton.class, sk -> {
                sk.setPersistent(false);
                sk.setAI(false);
                sk.setSilent(true);
                sk.setCanPickupItems(false);
                sk.setShouldBurnInDay(false);
                sk.setRemoveWhenFarAway(false);
                var eq = sk.getEquipment();
                eq.clear();
                eq.setItemInOffHand(ItemStack.of(Material.SHIELD));
                eq.setItemInMainHand(ItemStack.of(Material.BONE));
                eq.setHelmet(ItemStack.of(Material.CHAINMAIL_HELMET));
                for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD}) eq.setDropChance(slot, 0f);
                sk.customName(Component.text("Bone Phalanx", TextColor.color(0xE8E0C8)));
                sk.setCustomNameVisible(false);
            }));
            own(p, s);
            WALL_OWNER.put(s.getUniqueId(), p.getUniqueId());
            wall.add(s);
            OneFx.loop(0, 1, k -> {
                if (!s.isValid() || k > 5) return false;
                s.teleport(below.clone().add(0, 1.6 * (k + 1) / 6.0, 0));
                OneFx.fx(g.clone().add(0, 0.1, 0), Particle.BLOCK, 6, 0.3, 0.1, bone);
                return true;
            }, null);
        }
        if (wall.isEmpty()) return false;
        Phalanx ph = new Phalanx(wall, bone);
        PHALANXES.put(p.getUniqueId(), ph);
        OneFx.snd(centre, Sound.ENTITY_SKELETON_AMBIENT, 1.4f, 0.5f);
        OneFx.snd(centre, Sound.BLOCK_BONE_BLOCK_PLACE, 1.4f, 0.6f);
        OneFx.snd(centre, Sound.ITEM_SHIELD_BLOCK, 1f, 0.7f);
        UUID u = p.getUniqueId();
        OneFx.loop(10, 10, k -> {
            if (PHALANXES.get(u) != ph) return false;
            ph.wall().removeIf(s -> !s.isValid() || s.isDead());
            if (k >= duration || ph.wall().isEmpty() || !p.isOnline()) {
                collapse(u, collapseDmg);
                return false;
            }
            if (k % 20 == 0) {
                Location mid = ph.wall().get(ph.wall().size() / 2).getLocation();
                for (LivingEntity e : OneFx.near(p, mid, 12)) {
                    if (!(e instanceof Mob mob) || e instanceof Player || OneFx.isBoss(e)) continue;
                    if (mob.getTarget() != null && WALL_OWNER.containsKey(mob.getTarget().getUniqueId())) continue;
                    Skeleton nearest = null;
                    double best = Double.MAX_VALUE;
                    for (Skeleton s : ph.wall()) {
                        double d = s.getLocation().distanceSquared(e.getLocation());
                        if (d < best) { best = d; nearest = s; }
                    }
                    mob.setTarget(nearest);
                    OneFx.fx(e.getEyeLocation().add(0, 0.5, 0), Particle.ANGRY_VILLAGER, 1, 0.1, 0);
                }
                for (Skeleton s : ph.wall()) OneFx.fx(s.getEyeLocation(), Particle.SOUL, 1, 0.15, 0.01);
            }
            return true;
        }, null);
        return true;
    }

    /** Ends a player's phalanx; each skeleton collapses, hurting nearby enemies by {@code damage}. */
    private static void collapse(UUID owner, double damage) {
        Phalanx ph = PHALANXES.remove(owner);
        if (ph == null) return;
        Player p = Bukkit.getPlayer(owner);
        for (Skeleton s : ph.wall()) {
            WALL_OWNER.remove(s.getUniqueId());
            if (!s.isValid()) continue;
            Location l = OneFx.center(s);
            OneFx.fx(l, Particle.BLOCK, 30, 0.3, 0.6, 0.3, 0.1, ph.bone());
            OneFx.snd(l, Sound.ENTITY_SKELETON_DEATH, 0.9f, 0.7f);
            OneFx.snd(l, Sound.BLOCK_BONE_BLOCK_BREAK, 1f, 0.8f);
            if (p != null && damage > 0) for (LivingEntity e : OneFx.near(p, l, 2)) Damage.deal(p, e, damage);
            leaveTeam(s);
            OneFx.kill(s);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWallHit(ProjectileHitEvent e) {
        Entity hit = e.getHitEntity();
        if (hit == null) return;
        if (WALL_OWNER.containsKey(hit.getUniqueId())) {
            e.setCancelled(true);
            OneFx.fx(e.getEntity().getLocation(), Particle.CRIT, 8, 0.2, 0.2);
            OneFx.snd(hit.getLocation(), Sound.ITEM_SHIELD_BLOCK, 1f, 1f);
            e.getEntity().remove();
        }
    }

    // ------------------------------------------------------------------ deploy_turret

    private static boolean deployTurret(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        Block target = p.getTargetBlockExact(6, FluidCollisionMode.NEVER);
        if (target == null || !target.getType().isSolid() || !target.getRelative(BlockFace.UP).isPassable()
                || !target.getRelative(0, 2, 0).isPassable()) {
            p.sendActionBar(Component.text("Plant the core on solid ground.", TextColor.color(0x8FD8E8)));
            return false;
        }
        removeTurret(p.getUniqueId(), false);
        Location at = target.getLocation().add(0.5, 1, 0.5);
        int duration = (int) ctx.num("duration", 300), interval = (int) Math.max(4, ctx.num("interval", 15));
        double dmg = ctx.num("damage", 6), range = ctx.num("range", 16);
        Turret tu = new Turret();
        tu.owner = p.getUniqueId();
        tu.maxHp = tu.hp = ctx.num("turret_health", 20);
        BlockDisplay base = OneFx.block(at, Material.POLISHED_BLACKSTONE.createBlockData(), 0.8f, 0.45f, 0.8f);
        BlockDisplay neck = OneFx.block(at.clone().add(0, 0.45, 0), Material.IRON_CHAIN.createBlockData(), 0.5f, 0.2f, 0.5f);
        BlockData obs = Material.OBSERVER.createBlockData();
        if (obs instanceof Directional d) d.setFacing(BlockFace.NORTH);
        BlockDisplay head = OneFx.block(at.clone().add(0, 0.6, 0), obs, 0.6f, 0.6f, 0.6f);
        head.setTransformation(headForm(0));
        ItemDisplay core = OneFx.item(at.clone().add(0, 1.45, 0), OneFx.shown(ctx.item(), Material.HEART_OF_THE_SEA), 0.45f);
        tu.parts.add(base);
        tu.parts.add(neck);
        tu.parts.add(head);
        tu.parts.add(core);
        tu.head = head;
        Interaction box = OneFx.track(p.getWorld().spawn(at, Interaction.class, i -> {
            i.setPersistent(false);
            i.setInteractionWidth(0.9f);
            i.setInteractionHeight(1.6f);
            i.setResponsive(true);
        }));
        own(p, box);
        tu.box = box;
        TURRETS.put(p.getUniqueId(), tu);
        TURRET_BOXES.put(box.getUniqueId(), tu);
        OneFx.snd(at, Sound.BLOCK_ANVIL_PLACE, 0.8f, 1.6f);
        OneFx.snd(at, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.8f);
        OneFx.fx(at.clone().add(0, 0.5, 0), Particle.ELECTRIC_SPARK, 20, 0.4, 0.2);
        p.sendActionBar(Component.text("Turret online · " + duration / 20 + "s", TextColor.color(0x8FE8FF)));
        Location muzzle = at.clone().add(0, 0.9, 0);
        LivingEntity[] aim = {null};
        OneFx.loop(0, 1, k -> {
            if (TURRETS.get(tu.owner) != tu) return false;
            if (!p.isOnline() || k >= duration || tu.hp <= 0 || !at.isChunkLoaded()) {
                removeTurret(tu.owner, tu.hp <= 0);
                return false;
            }
            core.teleport(at.clone().add(0, 1.45 + Math.sin(k * 0.15) * 0.06, 0));
            if (k % 5 == 0) aim[0] = acquire(p, muzzle, range, aim[0]);
            LivingEntity t = aim[0];
            if (t != null && k % 3 == 0) {
                Vector to = OneFx.center(t).toVector().subtract(muzzle.toVector());
                tu.head.setInterpolationDelay(0);
                tu.head.setInterpolationDuration(3);
                tu.head.setTransformation(headForm((float) Math.atan2(to.getX(), to.getZ())));
            }
            if (t != null && k % interval == 0) fire(p, muzzle, t, dmg);
            if (k % 10 == 0) OneFx.fx(core.getLocation(), Particle.END_ROD, 1, 0.1, 0.01);
            if (k % 20 == 0) {
                for (LivingEntity e : OneFx.near(p, at, 2.2)) {
                    if (!(e instanceof Enemy) || !(e instanceof Mob mob)) continue;
                    mob.swingMainHand();
                    hurtTurret(tu, 3);
                }
            }
            if (k == duration - 60) p.sendActionBar(Component.text("Turret power failing…", TextColor.color(0x8FE8FF)));
            return true;
        }, null);
        return true;
    }

    private static Transformation headForm(float yaw) {
        Quaternionf q = new Quaternionf().rotateY(yaw + (float) Math.PI);
        return new Transformation(q.transform(new Vector3f(-0.3f, 0, -0.3f)), q, new Vector3f(0.6f), new Quaternionf());
    }

    private static LivingEntity acquire(Player owner, Location muzzle, double range, LivingEntity current) {
        if (current != null && current.isValid() && !current.isDead() && current.getWorld().equals(muzzle.getWorld())
                && current.getLocation().distanceSquared(muzzle) <= range * range && sees(muzzle, current)) return current;
        for (LivingEntity e : OneFx.near(owner, muzzle, range)) {
            if (sees(muzzle, e)) return e;
        }
        return null;
    }

    private static boolean sees(Location from, LivingEntity e) {
        Vector to = OneFx.center(e).toVector().subtract(from.toVector());
        double d = to.length();
        if (d < 0.5) return true;
        RayTraceResult r = from.getWorld().rayTraceBlocks(from, to.normalize(), d, FluidCollisionMode.NEVER, true);
        return r == null;
    }

    private static void fire(Player owner, Location muzzle, LivingEntity t, double dmg) {
        Vector dir = OneFx.center(t).toVector().subtract(muzzle.toVector());
        OneFx.snd(muzzle, Sound.ENTITY_BLAZE_SHOOT, 0.6f, 1.8f);
        OneFx.snd(muzzle, Sound.BLOCK_BEACON_DEACTIVATE, 0.4f, 2f);
        muzzle.getWorld().spawnParticle(Particle.FLASH, muzzle.clone().add(dir.clone().normalize().multiply(0.5)), 1, 0, 0, 0, 0,
                Color.fromARGB(140, 120, 230, 255), true);
        new OneMissile(owner, muzzle.clone().add(dir.clone().normalize().multiply(0.6)), dir).speed(1.6).range(24).width(0.35)
                .homing(t, 0.12)
                .trail(l -> {
                    OneFx.dust(l, PLASMA, 1.1f, 2, 0.03);
                    OneFx.fx(l, Particle.ELECTRIC_SPARK, 1, 0.03, 0);
                })
                .impact((l, e) -> {
                    OneFx.fx(l, Particle.ELECTRIC_SPARK, 12, 0.2, 0.2);
                    OneFx.dust(l, PLASMA, 1.4f, 6, 0.2);
                    OneFx.snd(l, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 1.8f);
                    if (e != null) Damage.deal(owner, e, dmg, org.bukkit.damage.DamageType.ARROW);   // owner 2026-11-04: armor counts against turret shots
                }).launch();
    }

    private static void hurtTurret(Turret tu, double amount) {
        tu.hp -= amount;
        tu.lastHurt = OneFx.now();
        Location l = tu.box.getLocation().add(0, 0.8, 0);
        OneFx.fx(l, Particle.ELECTRIC_SPARK, 10, 0.3, 0.2);
        OneFx.fx(l, Particle.SMOKE, 4, 0.2, 0.02);
        OneFx.snd(l, Sound.BLOCK_ANVIL_HIT, 0.6f, 1.6f);
        Player p = Bukkit.getPlayer(tu.owner);
        if (p != null) p.sendActionBar(Component.text("Turret " + (int) Math.max(0, Math.ceil(tu.hp)) + "/" + (int) tu.maxHp,
                TextColor.color(0xFF8A6A)));
    }

    private static void removeTurret(UUID owner, boolean destroyed) {
        Turret tu = TURRETS.remove(owner);
        if (tu == null) return;
        TURRET_BOXES.remove(tu.box.getUniqueId());
        Location l = tu.box.getLocation().add(0, 0.6, 0);
        if (l.isChunkLoaded()) {
            if (destroyed) {
                OneFx.fx(l, Particle.EXPLOSION, 1, 0, 0);
                OneFx.fx(l, Particle.BLOCK, 30, 0.4, 0.1, Material.POLISHED_BLACKSTONE.createBlockData());
                OneFx.snd(l, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.4f);
            } else {
                OneFx.fx(l, Particle.SMOKE, 12, 0.3, 0.02);
                OneFx.snd(l, Sound.BLOCK_BEACON_DEACTIVATE, 0.8f, 1.4f);
            }
        }
        OneFx.killAll(tu.parts);
        OneFx.kill(tu.box);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTurretAttack(PrePlayerAttackEntityEvent e) {
        Turret tu = TURRET_BOXES.get(e.getAttacked().getUniqueId());
        if (tu == null) return;
        e.setCancelled(true);
        Player a = e.getPlayer();
        if (friendly(tu.owner, a) || !a.getWorld().getPVP() || OneFx.now() - tu.lastHurt < 8) return;
        AttributeInstance atk = a.getAttribute(Attribute.ATTACK_DAMAGE);
        hurtTurret(tu, atk == null ? 1 : Math.max(1, atk.getValue()));
    }

    // ------------------------------------------------------------------ legion_muster

    private static boolean legionMuster(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        disband(p.getUniqueId());
        int n = (int) ctx.num("golems", 2);
        int duration = (int) ctx.num("duration", 800);
        Legion lg = new Legion();
        lg.leapRange = ctx.num("leap_range", 16);
        BlockData stone = Material.STONE.createBlockData();
        for (int i = 0; i < n; i++) {
            double a = Math.toRadians(p.getLocation().getYaw() + 90 + (i % 2 == 0 ? 0 : 180) + i / 2 * 30);
            Location spot = OneFx.safe(p.getLocation().add(Math.cos(a) * 2.2, 0, Math.sin(a) * 2.2));
            if (spot == null) spot = p.getLocation();
            spot.setYaw(p.getLocation().getYaw());
            Location rise = spot.clone().add(0, -2.6, 0);
            Location land = spot;
            IronGolem g = OneFx.track(p.getWorld().spawn(rise, IronGolem.class, gl -> {
                gl.setPersistent(false);
                gl.setPlayerCreated(true);
                gl.setRemoveWhenFarAway(false);
                gl.setAI(false);
                gl.customName(Component.text(p.getName() + "'s Legionnaire", TextColor.color(0xB8B0A0)));
                gl.setCustomNameVisible(false);
            }));
            own(p, g);
            GOLEM_OWNER.put(g.getUniqueId(), p.getUniqueId());
            lg.golems.add(g);
            OneFx.loop(0, 1, k -> {
                if (!g.isValid()) return false;
                if (k >= 8) {
                    g.teleport(land);
                    g.setAI(true);
                    OneFx.snd(land, Sound.ENTITY_IRON_GOLEM_REPAIR, 1f, 0.6f);
                    return false;
                }
                g.teleport(rise.clone().add(0, 2.6 * (k + 1) / 8.0, 0));
                OneFx.fx(land.clone().add(0, 0.1, 0), Particle.BLOCK, 10, 0.6, 0.1, stone);
                return true;
            }, null);
        }
        LEGIONS.put(p.getUniqueId(), lg);
        OneFx.snd(p.getLocation(), Sound.BLOCK_STONE_PLACE, 1.4f, 0.5f);
        OneFx.snd(p.getLocation(), Sound.ENTITY_RAVAGER_STEP, 1.2f, 0.5f);
        p.sendActionBar(Component.text("The stone legion musters.", TextColor.color(0xC8C0B0)));
        UUID u = p.getUniqueId();
        OneFx.loop(20, 20, k -> {
            if (LEGIONS.get(u) != lg) return false;
            lg.golems.removeIf(g -> !g.isValid() || g.isDead());
            if (k >= duration || lg.golems.isEmpty() || !p.isOnline() || p.isDead()) {
                disband(u);
                return false;
            }
            for (IronGolem g : lg.golems) {
                LivingEntity t = g.getTarget();
                if (t != null && (!t.isValid() || t.isDead() || !OneFx.foe(p, t))) {
                    g.setTarget(null);
                    t = null;
                }
                if (!g.getWorld().equals(p.getWorld())) continue;
                double d = g.getLocation().distanceSquared(p.getLocation());
                if (d > 32 * 32) {
                    Location s = OneFx.safe(p.getLocation().add(p.getLocation().getDirection().multiply(-2)));
                    if (s != null) {
                        OneFx.fx(OneFx.center(g), Particle.BLOCK, 20, 0.5, 0.1, stone);
                        g.teleport(s);
                    }
                } else if (t == null && d > 8 * 8) {
                    g.getPathfinder().moveTo(p, 1.0);
                }
            }
            if (k == duration - 100) p.sendActionBar(Component.text("The legion begins to crumble…", TextColor.color(0xC8C0B0)));
            return true;
        }, null);
        return true;
    }

    private static void disband(UUID owner) {
        Legion lg = LEGIONS.remove(owner);
        if (lg == null) return;
        BlockData stone = Material.STONE.createBlockData();
        for (IronGolem g : lg.golems) {
            GOLEM_OWNER.remove(g.getUniqueId());
            if (g.isValid()) {
                OneFx.fx(OneFx.center(g), Particle.BLOCK, 40, 0.5, 0.8, 0.5, 0.1, stone);
                OneFx.snd(g.getLocation(), Sound.ENTITY_IRON_GOLEM_DEATH, 0.8f, 0.8f);
                OneFx.snd(g.getLocation(), Sound.BLOCK_STONE_BREAK, 1.2f, 0.6f);
            }
            leaveTeam(g);
            OneFx.kill(g);
        }
    }

    private static void leap(IronGolem g, LivingEntity t) {
        Vector to = t.getLocation().toVector().subtract(g.getLocation().toVector());
        double dist = Math.sqrt(to.getX() * to.getX() + to.getZ() * to.getZ());
        Vector v = to.clone().setY(0);
        if (v.lengthSquared() > 1e-4) v.normalize().multiply(Math.min(1.6, dist * 0.11 + 0.2));
        v.setY(Math.min(1.1, 0.45 + dist * 0.03 + Math.max(0, to.getY()) * 0.08));
        g.setVelocity(v);
        g.setTarget(t);
        OneFx.fx(g.getLocation().add(0, 0.2, 0), Particle.BLOCK, 20, 0.6, 0.1, g.getLocation().add(0, -0.5, 0).getBlock().getBlockData());
        OneFx.snd(g.getLocation(), Sound.ENTITY_IRON_GOLEM_ATTACK, 1f, 0.7f);
        OneFx.snd(g.getLocation(), Sound.ENTITY_RAVAGER_STEP, 0.8f, 0.8f);
    }

    // ------------------------------------------------------------------ summon listeners

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerStrike(EntityDamageByEntityEvent e) {
        if (LEGIONS.isEmpty() || !(source(e) instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        Legion lg = LEGIONS.get(p.getUniqueId());
        if (lg == null || GOLEM_OWNER.containsKey(v.getUniqueId()) || !OneFx.foe(p, v)) return;
        long now = OneFx.now();
        for (IronGolem g : lg.golems) {
            if (!g.isValid() || !g.getWorld().equals(v.getWorld())) continue;
            if (g.getLocation().distanceSquared(v.getLocation()) > lg.leapRange * lg.leapRange) continue;
            Long last = lg.lastLeap.get(g.getUniqueId());
            if (g.getTarget() == v && last != null && now - last < 40) continue;
            lg.lastLeap.put(g.getUniqueId(), now);
            leap(g, v);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSummonDamage(EntityDamageByEntityEvent e) {
        UUID golemOwner = GOLEM_OWNER.get(e.getDamager().getUniqueId());
        if (golemOwner != null) {
            Player op = Bukkit.getPlayer(golemOwner);
            if (op == null || !OneFx.foe(op, e.getEntity())) e.setCancelled(true);
            return;
        }
        UUID victimOwner = GOLEM_OWNER.getOrDefault(e.getEntity().getUniqueId(), WALL_OWNER.get(e.getEntity().getUniqueId()));
        if (victimOwner != null && friendly(victimOwner, source(e))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSummonTarget(EntityTargetLivingEntityEvent e) {
        UUID owner = GOLEM_OWNER.get(e.getEntity().getUniqueId());
        if (owner == null || e.getTarget() == null) return;
        Player op = Bukkit.getPlayer(owner);
        if (op == null || !OneFx.foe(op, e.getTarget())) e.setCancelled(true);
    }

    @EventHandler
    public void onSummonDeath(EntityDeathEvent e) {
        UUID id = e.getEntity().getUniqueId();
        if (!GOLEM_OWNER.containsKey(id) && !WALL_OWNER.containsKey(id)) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        leaveTeam(e.getEntity());
        GOLEM_OWNER.remove(id);
        WALL_OWNER.remove(id);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        collapse(u, 0);
        removeTurret(u, false);
        disband(u);
    }
}
