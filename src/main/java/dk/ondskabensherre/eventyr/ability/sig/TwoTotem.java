package dk.ondskabensherre.eventyr.ability.sig;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.EntityEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.entity.ThrowableProjectile;
import org.bukkit.entity.Trident;
import org.bukkit.entity.WitherSkull;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffectType;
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
 * Accessories: the totems outer_dark_return, quakeborn_rising and skyward_escape, the projectile mirror
 * mirror_of_rime and the tailwind mantle. Totem order: a held vanilla Totem of Undying resolves first, then the
 * off-hand Eventyr totem, then the main hand.
 */
final class TwoTotem implements Listener {

    private static final Color ABYSS = Color.fromRGB(0x3A1A6A);
    private static final Color QUAKE = Color.fromRGB(0xB0864A);
    private static final Color SKY = Color.fromRGB(0xCFEFFF);
    private static final Color RIME = Color.fromRGB(0xBFEFFF);
    private static final NamespacedKey AIR_MOD = Keys.key("tailwind_air");

    static void register(AbilityModule m) {
        Bukkit.getPluginManager().registerEvents(new TwoTotem(), Eventyr.get());
        TwoFx.onShutdown(TwoTotem::shutdown);
        m.registerSignature("outer_dark_return", TwoTotem::outerDark);
        m.registerSignature("quakeborn_rising", TwoTotem::quakeborn);
        m.registerSignature("skyward_escape", TwoTotem::skyward);
        m.registerSignature("mirror_of_rime", TwoTotem::mirror);
        m.registerSignature("tailwind", TwoTotem::tailwind);
        startSampler();
    }

    private static void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) removeAir(p);
        SAFE.clear();
        TAIL.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        SAFE.remove(e.getPlayer().getUniqueId());
        TAIL.remove(e.getPlayer().getUniqueId());
        removeAir(e.getPlayer());
    }

    // ================================================================== totem core

    private static boolean vanillaTotem(Player p) {
        for (ItemStack s : new ItemStack[]{p.getInventory().getItemInMainHand(), p.getInventory().getItemInOffHand()}) {
            if (s.getType() == Material.TOTEM_OF_UNDYING && !ItemModule.isCustom(s)) return true;
        }
        return false;
    }

    private static boolean voidish(EntityDamageEvent e, Player p) {
        var cause = e.getCause();
        return cause == EntityDamageEvent.DamageCause.VOID || cause == EntityDamageEvent.DamageCause.FALL
                || p.getLocation().getY() < p.getWorld().getMinHeight();
    }

    /** Would this off-hand item save its holder from {@code e}? (Eventyr totems; the outer dark one only from falls.) */
    private static boolean offhandSaves(ItemStack s, EntityDamageEvent e, Player p) {
        String id = ItemModule.idOf(s);
        ItemDef def = ItemModule.defOf(s);
        if (id == null || !id.endsWith("_totem") || !AbilityModule.has(def, "on_hurt")) return false;
        if (id.equals(TwoFx.itemOf("outer_dark_return"))) return voidish(e, p);
        return true;
    }

    /** The holder if this totem should save them from this damage now, else null. */
    private static Player saving(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || !(ctx.event() instanceof EntityDamageEvent e) || e.isCancelled()) return null;
        if (e.getFinalDamage() < p.getHealth() + p.getAbsorptionAmount()) return null;
        if (vanillaTotem(p)) return null;
        String id = ItemModule.idOf(ctx.item());
        if (id == null) return null;
        PlayerInventory inv = p.getInventory();
        if (!id.equals(ItemModule.idOf(inv.getItemInOffHand()))) {
            if (id.equals(ItemModule.idOf(inv.getItemInMainHand())) && TotemRules.offhandSaves(inv.getItemInOffHand(), e, p)) return null;
        }
        return p;
    }

    /** Consumes one totem (off-hand first, then main hand, then worn), plays the animation and reports it. */
    private static void consume(Player p, String id, Color colour) {
        PlayerInventory inv = p.getInventory();
        EquipmentSlot slot = null;
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.OFF_HAND, EquipmentSlot.HAND, EquipmentSlot.HEAD,
                EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            if (id.equals(ItemModule.idOf(inv.getItem(s)))) { slot = s; break; }
        }
        if (slot != null) {
            ItemStack s = inv.getItem(slot);
            s.setAmount(s.getAmount() - 1);
            inv.setItem(slot, s.getAmount() <= 0 ? null : s);
        }
        p.playEffect(EntityEffect.PROTECTED_FROM_DEATH);
        Location c = TwoFx.center(p);
        TwoFx.dust(c, colour, 1.7f, 40, 0.6);
        TwoFx.p(c, Particle.TOTEM_OF_UNDYING, 24, 0.4, 0.5);
        TwoFx.sound(c, Sound.ITEM_TOTEM_USE, 1f, 1.1f);
        AdvancementModule.event(p, "totem_saved");
        AdvancementModule.addUnique(p, "unique_totems", id);
    }

    private static void revive(Player p, EntityDamageEvent e, double health) {
        e.setCancelled(true);
        p.setHealth(Math.max(1, Math.min(TwoFx.maxHealth(p), health)));
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setNoDamageTicks(20);
    }

    // ================================================================== outer_dark_return

    private static final Map<UUID, Location> SAFE = new HashMap<>();

    private static boolean holdsOuterDark(Player p) {
        String id = TwoFx.itemOf("outer_dark_return");
        for (ItemStack s : AbilityModule.equipped(p)) if (id.equals(ItemModule.idOf(s))) return true;
        return false;
    }

    private static void startSampler() {
        int every = (int) Math.max(5, TwoFx.param("outer_dark_return", "sample_ticks", 20));
        TwoFx.loop(every, every, t -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead() || !p.isOnGround() || p.isInLava() || !holdsOuterDark(p)) continue;
                Location l = p.getLocation();
                Block below = l.clone().subtract(0, 0.2, 0).getBlock();
                if (!below.getType().isSolid() || !below.getType().isOccluding() || below.getType() == Material.MAGMA_BLOCK) continue;
                if (!TwoFx.passable(l)) continue;
                SAFE.put(p.getUniqueId(), l.clone());
            }
            return true;
        }, null);
    }

    private static boolean outerDark(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null || !voidish((EntityDamageEvent) ctx.event(), p)) return false;
        EntityDamageEvent e = (EntityDamageEvent) ctx.event();
        Location from = p.getLocation();
        revive(p, e, ctx.num("health", 8));
        consume(p, ctx.def() != null ? ctx.def().id : TwoFx.itemOf("outer_dark_return"), ABYSS);
        Location safe = SAFE.get(p.getUniqueId());
        if (safe == null || !safe.getWorld().equals(p.getWorld())) safe = p.getWorld().getSpawnLocation();
        Location dest = safe.clone();
        dest.setYaw(from.getYaw());
        dest.setPitch(from.getPitch());
        p.setVelocity(new Vector());
        TwoFx.p(from.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 40, 0.4, 0.1);
        p.teleport(dest);
        p.setFallDistance(0);
        TwoFx.noFall(p, 60);
        TwoFx.effect(p, PotionEffectType.SLOW_FALLING, (int) ctx.num("slow_fall_ticks", 100), 0);
        Location at = dest.clone().add(0, 1, 0);
        TwoFx.p(at, Particle.REVERSE_PORTAL, 60, 0.4, 0.8, 0.4, 0.05);
        TwoFx.p(at, Particle.SQUID_INK, 20, 0.4, 0.05);
        TwoFx.fade(at, ABYSS, Color.BLACK, 1.8f, 20, 0.5);
        TwoFx.sound(at, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.5f);
        TwoFx.sound(at, Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, 1f, 0.8f);
        TwoFx.title(p, "", 0, "The outer dark spits you back out", 0x9A7AD8, 5, 40, 15);
        return true;
    }

    // ================================================================== quakeborn_rising

    private static boolean quakeborn(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null) return false;
        revive(p, (EntityDamageEvent) ctx.event(), ctx.num("health", 8));
        consume(p, ctx.def() != null ? ctx.def().id : TwoFx.itemOf("quakeborn_rising"), QUAKE);
        TwoFx.effect(p, PotionEffectType.ABSORPTION, (int) ctx.num("absorption_ticks", 100), 1);
        double radius = ctx.num("radius", 6);
        double damage = ctx.num("damage", 10);
        double knockup = ctx.num("knockup", 1.0);
        Location c = p.getLocation();
        BlockData ground = TwoFx.groundData(c);
        TwoFx.p(c, Particle.EXPLOSION, 2, 0.4, 0);
        TwoFx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.6f);
        TwoFx.sound(c, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.4f, 0.7f);
        TwoFx.sound(c, Sound.BLOCK_DEEPSLATE_BREAK, 1.6f, 0.5f);
        List<Display> spikes = new ArrayList<>();
        Set<LivingEntity> hit = new HashSet<>();
        TwoFx.loop(0, 1, t -> {
            if (t > 6) return false;
            double r = radius * (t + 1) / 7.0;
            TwoFx.ring(c.clone().add(0, 0.15, 0), r, (int) Math.min(48, r * 8), l -> TwoFx.block(l, ground, 2, 0.15));
            if (t % 2 == 0) TwoFx.ringDust(c.clone().add(0, 0.3, 0), r, QUAKE, 1.4f);
            if (t == 3 || t == 6) {
                for (int i = 0; i < 4; i++) {
                    double a = TwoFx.rnd().nextDouble() * Math.PI * 2;
                    Location at = TwoFx.ground(c.clone().add(Math.cos(a) * r, 0.5, Math.sin(a) * r));
                    BlockDisplay spike = TwoFx.blockDisplay(at, ground, new Vector3f(0.01f));
                    Quaternionf q = new Quaternionf().rotateY((float) -a).rotateZ((float) Math.toRadians(20 + TwoFx.rnd().nextInt(25)));
                    TwoFx.morphCentered(spike, q, new Vector3f(0.6f, 1.4f + TwoFx.rnd().nextFloat(), 0.6f), 3);
                    spikes.add(spike);
                }
            }
            for (LivingEntity v : TwoFx.near(p, c, r + 0.5)) {
                if (!hit.add(v)) continue;
                Damage.deal(p, v, damage);
                Vector out = v.getLocation().toVector().subtract(c.toVector()).setY(0);
                if (out.lengthSquared() < 1e-3) out = new Vector(1, 0, 0);
                TwoFx.push(v, out.normalize().multiply(0.7).setY(knockup));
            }
            return true;
        }, () -> TwoFx.later(16, () -> {
            for (Display d : spikes) {
                if (!d.isValid()) continue;
                TwoFx.morphCentered(d, new Quaternionf(), new Vector3f(0.01f), 8);
                TwoFx.later(8, () -> TwoFx.kill(d));
            }
        }));
        TwoFx.title(p, "", 0, "The earth refuses your death", 0xD8B07A, 5, 35, 15);
        return true;
    }

    // ================================================================== skyward_escape

    private static boolean skyward(AbilityContext ctx) {
        Player p = saving(ctx);
        if (p == null) return false;
        revive(p, (EntityDamageEvent) ctx.event(), ctx.num("health", 8));
        consume(p, ctx.def() != null ? ctx.def().id : TwoFx.itemOf("skyward_escape"), SKY);
        Location c = p.getLocation();
        for (LivingEntity v : TwoFx.near(p, c, ctx.num("repel_radius", 5))) {
            Vector out = v.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (out.lengthSquared() < 1e-3) out = new Vector(1, 0, 0);
            TwoFx.push(v, out.normalize().multiply(1.2).setY(0.4));
        }
        double launch = ctx.num("launch", 1.2);
        TwoFx.later(1, () -> { if (p.isOnline()) p.setVelocity(new Vector(0, launch, 0)); });
        TwoFx.effect(p, PotionEffectType.SLOW_FALLING, (int) ctx.num("slow_fall_ticks", 200), 0);
        TwoFx.noFall(p, 200);
        TwoFx.p(c.clone().add(0, 0.5, 0), Particle.GUST_EMITTER_LARGE, 1, 0, 0);
        TwoFx.p(c.clone().add(0, 0.5, 0), Particle.GUST, 6, 1, 0.3, 1, 0);
        TwoFx.p(c.clone().add(0, 1, 0), Particle.CLOUD, 30, 0.6, 0.15);
        TwoFx.sound(c, Sound.ENTITY_BREEZE_WIND_BURST, 1.6f, 0.8f);
        TwoFx.sound(c, Sound.ENTITY_PHANTOM_FLAP, 1.2f, 0.6f);
        grantFlight(p, ctx.num("flight_seconds", 8));
        TwoFx.title(p, "", 0, "The sky catches you", 0xCFEFFF, 5, 35, 15);
        return true;
    }

    /** Temporary flight through the library's energy flight (refreshed while it lasts), else plain allow-flight. */
    private static void grantFlight(Player p, double seconds) {
        AbilityModule m = AbilityModule.get();
        AbilityRef ref = new AbilityRef();
        ref.id = "flight";
        ref.trigger = "passive";
        ref.cooldown = 0;
        ref.params = new JsonObject();
        ref.params.addProperty("energy_seconds", seconds);
        ref.params.addProperty("recharge_seconds", 600);
        int ticks = (int) (seconds * 20);
        boolean library = m != null && m.hasHandler(ref);
        boolean[] granted = {false};
        if (!library && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) {
            p.setAllowFlight(true);
            granted[0] = true;
        }
        TwoFx.loop(2, 10, t -> {
            if (!p.isOnline() || p.isDead() || t * 10 >= ticks) return false;
            if (library) m.fire(p, ref, "passive", null, null, null, null, null);
            if (t % 2 == 0) TwoFx.dust(p.getLocation().add(0, 0.3, 0), SKY, 1.2f, 4, 0.4);
            TwoFx.bar(p, "Wings: " + TwoFx.meter(1 - t * 10.0 / ticks, 16, '▮', '▯'), 0xCFEFFF);
            return true;
        }, () -> {
            if (granted[0] && p.isOnline() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)) {
                p.setFlying(false);
                p.setAllowFlight(false);
            }
        });
    }

    // ================================================================== mirror_of_rime

    private static ItemStack projectileItem(Projectile pr) {
        if (pr instanceof ThrowableProjectile tp) return tp.getItem();
        if (pr instanceof Trident t) return t.getItemStack();
        if (pr instanceof SpectralArrow) return new ItemStack(Material.SPECTRAL_ARROW);
        if (pr instanceof WitherSkull) return new ItemStack(Material.WITHER_SKELETON_SKULL);
        if (pr instanceof Fireball) return new ItemStack(Material.FIRE_CHARGE);
        if (pr instanceof ShulkerBullet) return new ItemStack(Material.SHULKER_SHELL);
        return new ItemStack(Material.ARROW);
    }

    private static boolean mirror(AbilityContext ctx) {
        LivingEntity holder = ctx.caster();
        Projectile pr = ctx.projectile();
        if (pr == null || !(ctx.event() instanceof EntityDamageByEntityEvent e) || e.isCancelled()) return false;
        double dmg = Math.max(1, e.getDamage()) * ctx.num("damage_multiplier", 1.5);
        double speed = Math.max(1.0, pr.getVelocity().length());
        LivingEntity shooter = pr.getShooter() instanceof LivingEntity le ? le : null;
        e.setCancelled(true);
        ItemStack look = projectileItem(pr);
        Location at = pr.getLocation();
        pr.remove();
        Location hold = TwoFx.center(holder).add(shooter != null && shooter.getWorld().equals(holder.getWorld())
                ? TwoFx.center(shooter).toVector().subtract(TwoFx.center(holder).toVector()).normalize().multiply(1.1)
                : at.toVector().subtract(TwoFx.center(holder).toVector()).normalize().multiply(1.1));
        ItemDisplay frozen = TwoFx.itemDisplay(hold, look, 0.6f);
        BlockDisplay ice = TwoFx.blockDisplay(hold, Material.ICE.createBlockData(), 0.01f);
        TwoFx.morphCentered(ice, new Quaternionf().rotateXYZ(0.4f, 0.6f, 0.2f), new Vector3f(0.7f), 3);
        TwoFx.sound(hold, Sound.BLOCK_GLASS_PLACE, 1.2f, 1.6f);
        TwoFx.sound(hold, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.8f, 1.4f);
        TwoFx.p(hold, Particle.SNOWFLAKE, 20, 0.25, 0.05);
        int holdTicks = (int) Math.max(1, ctx.num("hold_ticks", 20));
        int freeze = (int) ctx.num("freeze_ticks", 40);
        TwoFx.loop(1, 2, t -> {
            if (t * 2 >= holdTicks || !frozen.isValid()) return false;
            TwoFx.p(hold, Particle.SNOWFLAKE, 2, 0.2, 0.01);
            return true;
        }, () -> {
            TwoFx.kill(ice);
            TwoFx.block(hold, Material.ICE.createBlockData(), 16, 0.25);
            TwoFx.sound(hold, Sound.BLOCK_GLASS_BREAK, 1f, 1.5f);
            boolean back = shooter != null && shooter.isValid() && !shooter.isDead() && holder.isValid()
                    && shooter.getWorld().equals(hold.getWorld()) && shooter.getLocation().distance(hold) <= 48 && TwoFx.foe(holder, shooter);
            if (!back) {
                TwoFx.kill(frozen);
                TwoFx.p(hold, Particle.SNOWFLAKE, 12, 0.2, 0.05);
                return;
            }
            Vector d = TwoFx.center(shooter).toVector().subtract(hold.toVector()).normalize();
            TwoFx.sound(hold, Sound.ITEM_CROSSBOW_SHOOT, 1f, 1.4f);
            new TwoMissile(holder, hold, d).speed(speed).range(52).radius(0.45).homing(shooter, 0.2)
                    .visual(frozen, true)
                    .trail(l -> {
                        TwoFx.dust(l, RIME, 0.9f, 1, 0.02);
                        if (TwoFx.rnd().nextInt(3) == 0) TwoFx.p(l, Particle.SNOWFLAKE, 1, 0.02, 0);
                    })
                    .impact((l, hit, face) -> {
                        TwoFx.kill(frozen);
                        TwoFx.block(l, Material.ICE.createBlockData(), 12, 0.2);
                        if (hit == null) return;
                        Damage.deal(holder, hit, dmg);
                        TwoFx.effect(hit, PotionEffectType.SLOWNESS, freeze, 4);
                        hit.setFreezeTicks(Math.max(hit.getFreezeTicks(), 140 + freeze));
                        if (!TwoFx.isBoss(hit)) TwoHold.hold(hit, freeze);
                        TwoFx.p(TwoFx.center(hit), Particle.SNOWFLAKE, 30, 0.4, 0.05);
                        TwoFx.sound(l, Sound.ENTITY_PLAYER_HURT_FREEZE, 1.2f, 0.8f);
                        TwoFx.sound(l, Sound.BLOCK_GLASS_BREAK, 1f, 0.8f);
                    }).launch();
        });
        if (holder instanceof Player p) TwoFx.bar(p, "❄ Mirror of Rime", 0xBFEFFF);
        return true;
    }

    // ================================================================== tailwind

    private static final class Tail {
        long until;
        boolean watching;
        boolean air;
    }

    private static final Map<UUID, Tail> TAIL = new HashMap<>();

    private static boolean tailwind(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null) return false;
        Tail s = TAIL.computeIfAbsent(p.getUniqueId(), u -> new Tail());
        s.until = TwoFx.now() + 25;
        if (s.watching) return true;
        s.watching = true;
        double bonus = ctx.num("air_speed_bonus", 0.2);
        TwoFx.loop(0, 2, t -> {
            if (!p.isOnline() || p.isDead() || TwoFx.now() > s.until || TAIL.get(p.getUniqueId()) != s) return false;
            boolean air = !p.isOnGround() && !p.isFlying() && !p.isGliding() && !p.isInWater() && p.getGameMode() != GameMode.SPECTATOR;
            if (air != s.air) {
                s.air = air;
                if (air) addAir(p, bonus);
                else removeAir(p);
            }
            if (air && t % 2 == 0) {
                Vector v = p.getVelocity();
                Vector h = v.clone().setY(0);
                if (h.lengthSquared() > 0.01 && h.lengthSquared() < 0.5) {
                    p.setVelocity(v.add(h.normalize().multiply(0.04 * bonus / 0.2)));
                }
                if (t % 4 == 0) TwoFx.dust(p.getLocation().add(0, 0.2, 0), SKY, 0.7f, 1, 0.15);
            }
            return true;
        }, () -> {
            s.watching = false;
            s.air = false;
            removeAir(p);
        });
        return true;
    }

    private static void addAir(Player p, double bonus) {
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a == null) return;
        a.removeModifier(AIR_MOD);
        a.addTransientModifier(new AttributeModifier(AIR_MOD, bonus, AttributeModifier.Operation.ADD_SCALAR));
    }

    private static void removeAir(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a != null) a.removeModifier(AIR_MOD);
    }

    /** The library turns the flight toggle into the double jump (cancelling it); every such jump leaves a stream. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDoubleJump(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        Tail s = TAIL.get(p.getUniqueId());
        if (s == null || !e.isFlying() || !e.isCancelled() || TwoFx.now() > s.until) return;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        stream(p);
    }

    private static void stream(Player p) {
        int life = (int) TwoFx.param("tailwind", "stream_ticks", 40);
        int amp = (int) TwoFx.param("tailwind", "ally_speed", 1);
        List<Location> points = new ArrayList<>();
        World w = p.getWorld();
        TwoFx.sound(p.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.7f, 1.5f);
        TwoFx.sound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.3f);
        TwoFx.p(p.getLocation(), Particle.GUST, 1, 0, 0);
        TwoFx.loop(0, 1, t -> {
            if (t >= life + 10 || !p.isOnline()) return false;
            if (t < 10 && points.size() < 20 && p.getWorld().equals(w)) points.add(p.getLocation().add(0, 0.6, 0));
            if (t % 2 != 0) return true;
            for (Location pt : points) {
                TwoFx.p(pt, Particle.CLOUD, 1, 0.15, 0.01);
                if (t % 4 == 0) TwoFx.dust(pt, SKY, 1.1f, 1, 0.1);
            }
            if (t % 4 == 0) {
                for (Player o : w.getPlayers()) {
                    if (o.equals(p) || !Targets.teammates(p, o)) continue;
                    for (Location pt : points) {
                        if (o.getLocation().add(0, 0.9, 0).distanceSquared(pt) <= 1.8) {
                            if (!o.hasPotionEffect(PotionEffectType.SPEED)) o.playSound(o.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.6f, 1.6f);
                            TwoFx.effect(o, PotionEffectType.SPEED, 60, amp);
                            break;
                        }
                    }
                }
            }
            return true;
        }, null);
    }
}
