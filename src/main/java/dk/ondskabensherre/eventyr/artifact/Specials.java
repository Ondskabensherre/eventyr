package dk.ondskabensherre.eventyr.artifact;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Damage;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.FoodProperties;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The artifact powers that are not plain stats or library abilities. Each reads the summed value of its key from
 * {@link ArtifactModule#value} so different artifacts (and levels, and set bonuses) stack.
 */
final class Specials implements Listener {

    private final ArtifactModule m;
    private BukkitTask fast;
    private long tick;

    private final Map<UUID, Integer> jumpsLeft = new HashMap<>();
    private final Set<UUID> weGaveFlight = new HashSet<>();
    private final Map<UUID, Integer> sprintTicks = new HashMap<>();
    private final Map<UUID, ArrayDeque<Object[]>> history = new HashMap<>();
    private final Map<String, Long> cooldownUntil = new HashMap<>();
    private final Map<Location, BlockData> cooled = new HashMap<>();
    private final Map<Location, Long> cooledAt = new HashMap<>();
    private final Set<UUID> shadowStrike = new HashSet<>();
    private boolean areaBreaking;

    Specials(ArtifactModule m) {
        this.m = m;
    }

    void start() {
        fast = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.Specials").runTaskTimer(Eventyr.get(), this::fastTick, 2L, 2L);
    }

    void stop() {
        if (fast != null) fast.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (weGaveFlight.remove(p.getUniqueId()) && survival(p)) { p.setAllowFlight(false); p.setFlying(false); }
            AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
            if (a != null) a.removeModifier(dk.ondskabensherre.eventyr.Keys.key("artifact_momentum"));
        }
        for (Map.Entry<Location, BlockData> e : cooled.entrySet()) restore(e.getKey(), e.getValue());
        cooled.clear();
    }

    private static double v(LivingEntity e, String k) {
        return ArtifactModule.value(e, k);
    }

    private static boolean survival(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    private boolean ready(Player p, String what, double seconds) {
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) return false;
        String k = p.getUniqueId() + ":" + what;
        long now = System.currentTimeMillis();
        if (cooldownUntil.getOrDefault(k, 0L) > now) return false;
        cooldownUntil.put(k, now + (long) (seconds * 1000));
        return true;
    }

    // ------------------------------------------------------------------ every 2 ticks

    private void fastTick() {
        tick += 2;
        for (Player p : Bukkit.getOnlinePlayers()) {
            multiJumpTick(p);
            momentum(p);
            walkOn(p);
            if (tick % 10 == 0) record(p);
            if (tick % 4 == 0) magnet(p);
            if (tick % 20 == 0) {
                stormHalo(p);
                shadow(p);
            }
            if (tick % 40 == 0) autofeed(p);
        }
        if (tick % 20 == 0) {
            long now = System.currentTimeMillis();
            for (Iterator<Map.Entry<Location, Long>> it = cooledAt.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Location, Long> e = it.next();
                if (now - e.getValue() < 4000) continue;
                restore(e.getKey(), cooled.remove(e.getKey()));
                it.remove();
            }
        }
    }

    // ------------------------------------------------------------------ multi jump

    private void multiJumpTick(Player p) {
        if (dk.ondskabensherre.eventyr.mythic.MythicModule.travelling(p)) return;   // Shadow Travel owns the flight state meanwhile
        int jumps = dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p) ? 0 : (int) Math.round(v(p, "multi_jump"));
        UUID id = p.getUniqueId();
        if (jumps <= 0 || !survival(p)) {
            if (weGaveFlight.remove(id) && survival(p)) { p.setFlying(false); p.setAllowFlight(false); }
            jumpsLeft.remove(id);
            return;
        }
        if (p.isOnGround()) jumpsLeft.put(id, jumps);
        if (jumpsLeft.getOrDefault(id, 0) > 0 && !p.getAllowFlight()) {
            p.setAllowFlight(true);
            weGaveFlight.add(id);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlightToggle(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!e.isFlying() || !weGaveFlight.contains(p.getUniqueId()) || !survival(p) || dk.ondskabensherre.eventyr.mythic.MythicModule.travelling(p)) return;
        e.setCancelled(true);
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) { p.setAllowFlight(false); weGaveFlight.remove(p.getUniqueId()); return; }
        int left = jumpsLeft.getOrDefault(p.getUniqueId(), 0);
        if (left <= 0) { p.setAllowFlight(false); weGaveFlight.remove(p.getUniqueId()); return; }
        jumpsLeft.put(p.getUniqueId(), left - 1);
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() > 1e-3) dir.normalize().multiply(0.35);
        p.setVelocity(dir.setY(0.78 + 0.08 * v(p, "jump")));
        p.setFallDistance(0);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 12, 0.3, 0.05, 0.3, 0.02);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.7f, 1.4f);
        if (left - 1 <= 0) { p.setAllowFlight(false); weGaveFlight.remove(p.getUniqueId()); }
    }

    // ------------------------------------------------------------------ momentum skates

    private void momentum(Player p) {
        double max = v(p, "momentum");
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a == null) return;
        var key = dk.ondskabensherre.eventyr.Keys.key("artifact_momentum");
        if (max <= 0) { a.removeModifier(key); sprintTicks.remove(p.getUniqueId()); return; }
        int t = p.isSprinting() ? sprintTicks.merge(p.getUniqueId(), 2, Integer::sum) : 0;
        if (!p.isSprinting()) sprintTicks.put(p.getUniqueId(), 0);
        double bonus = Math.min(max, max * t / 80.0);
        a.removeModifier(key);
        if (bonus > 0.001) {
            a.addTransientModifier(new AttributeModifier(key, bonus, AttributeModifier.Operation.ADD_SCALAR));
            if (bonus >= max * 0.99 && tick % 4 == 0) p.getWorld().spawnParticle(Particle.CRIT, p.getLocation(), 2, 0.2, 0, 0.2, 0);
        }
    }

    // ------------------------------------------------------------------ lava / water walking

    private void walkOn(Player p) {
        boolean lava = v(p, "lava_walk") > 0, water = v(p, "water_walk") > 0;
        if ((!lava && !water) || p.isSneaking() || !survival(p) || p.isInsideVehicle()) return;
        Location feet = p.getLocation();
        World w = p.getWorld();
        int y = feet.getBlockY() - 1;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Block b = w.getBlockAt(feet.getBlockX() + dx, y, feet.getBlockZ() + dz);
                if (!b.getRelative(BlockFace.UP).getType().isAir()) continue;
                boolean source = b.getBlockData() instanceof Levelled l && l.getLevel() == 0;
                if (!source) continue;
                if (lava && b.getType() == Material.LAVA) cool(b, Material.MAGMA_BLOCK);
                else if (water && b.getType() == Material.WATER) b.setType(Material.FROSTED_ICE);   // melts on its own
            }
        }
    }

    private void cool(Block b, Material to) {
        Location k = b.getLocation();
        cooled.putIfAbsent(k, b.getBlockData().clone());
        cooledAt.put(k, System.currentTimeMillis());
        b.setType(to, false);
    }

    private static void restore(Location k, BlockData was) {
        if (was == null) return;
        Block b = k.getBlock();
        if (b.getType() == Material.MAGMA_BLOCK) b.setBlockData(was, false);
    }

    // ------------------------------------------------------------------ revive / rewind / panic / damage taken

    private void record(Player p) {
        if (v(p, "rewind") <= 0) { history.remove(p.getUniqueId()); return; }
        ArrayDeque<Object[]> h = history.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
        h.addLast(new Object[]{p.getLocation().clone(), p.getHealth()});
        while (h.size() > 12) h.removeFirst();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        double max = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        double after = p.getHealth() + p.getAbsorptionAmount() - e.getFinalDamage();
        if (after <= 0 && v(p, "cheat_death") > 0 && ready(p, "phoenix", Math.max(60, v(p, "cheat_death_cooldown")))) {
            e.setCancelled(true);
            p.setHealth(max);
            p.setFireTicks(0);
            p.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 200, 0));
            p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
            Location c = p.getLocation().add(0, 1, 0);
            p.getWorld().spawnParticle(Particle.FLAME, c, 120, 1.2, 1.0, 1.2, 0.15);
            p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, c, 60, 0.6, 1.0, 0.6, 0.4);
            p.getWorld().playSound(c, Sound.ITEM_TOTEM_USE, 1f, 1.2f);
            for (Entity x : p.getNearbyEntities(5, 3, 5)) {
                if (x instanceof LivingEntity le && x instanceof Enemy) {
                    le.setFireTicks(100);
                    Damage.knock(le, p.getLocation(), 1.4, 0.5);
                }
            }
            p.sendMessage(Component.text("The Phoenix Plume burns and you rise again!", NamedTextColor.GOLD));
            return;
        }
        if (after > 0 && after <= max * 0.2 && v(p, "rewind") > 0 && ready(p, "rewind", Math.max(30, v(p, "rewind_cooldown")))) {
            ArrayDeque<Object[]> h = history.get(p.getUniqueId());
            if (h != null && !h.isEmpty()) {
                Object[] back = h.peekFirst();
                e.setCancelled(true);
                Location to = (Location) back[0];
                p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.05);
                p.teleport(to);
                p.setHealth(Math.min(max, Math.max(8, (double) back[1])));
                p.setFallDistance(0);
                p.getWorld().playSound(to, Sound.BLOCK_BEACON_DEACTIVATE, 1f, 1.8f);
                p.sendActionBar(Component.text("The Hourglass Shard rewinds you 5 seconds.", NamedTextColor.AQUA));
                h.clear();
                return;
            }
        }
        if (after > 0 && after <= max * 0.3 && v(p, "panic") > 0 && ready(p, "panic", Math.max(20, v(p, "panic_cooldown")))) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 2));
            p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 120, 0));
            p.getWorld().playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 1f, 1.6f);
            p.sendActionBar(Component.text("Panic Bell! Run!", NamedTextColor.YELLOW));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRegen(EntityRegainHealthEvent e) {
        if (e.getEntity() instanceof Player p && v(p, "no_regen") > 0
                && (e.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED || e.getRegainReason() == EntityRegainHealthEvent.RegainReason.REGEN)) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ dealing damage

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDeal(EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        Player p = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player sh ? sh : null;
        if (p == null || !(e.getEntity() instanceof LivingEntity)) return;
        double mult = 1 + v(p, "damage_mult");
        if (d instanceof Projectile) mult += v(p, "proj_damage");
        double fury = v(p, "fury");
        if (fury > 0 && d == p) {
            double max = p.getAttribute(Attribute.MAX_HEALTH).getValue();
            mult += fury * Math.max(0, 1 - p.getHealth() / max);
        }
        if (shadowStrike.remove(p.getUniqueId()) && !dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) {
            mult *= Math.max(1, v(p, "shadow"));
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            p.getWorld().spawnParticle(Particle.SQUID_INK, e.getEntity().getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
            ready(p, "shadow_reveal", 3);
        }
        if (mult != 1) e.setDamage(e.getDamage() * mult);
    }

    // ------------------------------------------------------------------ bows

    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) return;
        if (e.getProjectile() instanceof AbstractArrow arrow && v(p, "straight_arrows") > 0) {
            arrow.setGravity(false);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.Specials").runTaskLater(Eventyr.get(), () -> { if (arrow.isValid()) arrow.setGravity(true); }, 60L);
        }
        double keep = v(p, "keep_arrow");
        if (keep > 0 && ThreadLocalRandom.current().nextDouble() < keep) {
            e.setConsumeItem(false);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.Specials").runTask(Eventyr.get(), p::updateInventory);
        }
        int extra = (int) Math.round(v(p, "extra_arrow"));
        if (extra > 0 && e.getProjectile() instanceof Arrow base) {
            for (int i = 0; i < extra; i++) {
                Vector vel = base.getVelocity().clone().rotateAroundY((i % 2 == 0 ? 1 : -1) * 0.12 * (1 + i / 2));
                Arrow a = p.launchProjectile(Arrow.class, vel);
                a.setPickupStatus(AbstractArrow.PickupStatus.CREATIVE_ONLY);
                a.setDamage(base.getDamage());
                a.setCritical(base.isCritical());
            }
        }
    }

    // ------------------------------------------------------------------ 3x3 mining

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(p)) return;
        if (areaBreaking || p.isSneaking() || v(p, "mine3x3") <= 0) return;
        ItemStack tool = p.getInventory().getItemInMainHand();
        ItemDef d = ItemModule.defOf(tool);
        boolean pick = tool.getType().name().endsWith("_PICKAXE") || (d != null && ("pickaxe".equals(d.type) || "drill".equals(d.type)));
        if (!pick) return;
        BlockFace face = p.getTargetBlockFace(6);
        if (face == null) return;
        Block c = e.getBlock();
        float hard = c.getType().getHardness();
        areaBreaking = true;
        try {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) continue;
                    Block x = switch (face) {
                        case UP, DOWN -> c.getRelative(a, 0, b);
                        case NORTH, SOUTH -> c.getRelative(a, b, 0);
                        default -> c.getRelative(0, a, b);
                    };
                    Material t = x.getType();
                    if (t.isAir() || x.isLiquid() || t.getHardness() < 0 || t.getHardness() > hard + 3
                            || x.getState(false) instanceof org.bukkit.block.Container || !x.isPreferredTool(tool)) continue;
                    p.breakBlock(x);
                }
            }
        } finally {
            areaBreaking = false;
        }
    }

    // ------------------------------------------------------------------ ore sense

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        Player p = e.getPlayer();
        if (!e.isSneaking() || v(p, "ore_sense") <= 0 || !ready(p, "ore_sense", 6)) return;
        int r = (int) Math.min(16, Math.max(6, v(p, "ore_sense")));
        Location c = p.getLocation();
        List<Block> found = new ArrayList<>();
        for (int x = -r; x <= r && found.size() < 48; x++) {
            for (int y = -r; y <= r && found.size() < 48; y++) {
                for (int z = -r; z <= r && found.size() < 48; z++) {
                    Block b = c.getWorld().getBlockAt(c.getBlockX() + x, c.getBlockY() + y, c.getBlockZ() + z);
                    String n = b.getType().name();
                    if (n.endsWith("_ORE") || n.equals("ANCIENT_DEBRIS") || n.startsWith("INFESTED_")) found.add(b);
                }
            }
        }
        for (Block b : found) {
            BlockDisplay d = b.getWorld().spawn(b.getLocation().add(0.02, 0.02, 0.02), BlockDisplay.class, x -> {
                x.setBlock(b.getBlockData());
                x.setVisibleByDefault(false);
                x.setGlowing(true);
                x.setPersistent(false);
                x.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.Quaternionf(),
                        new org.joml.Vector3f(0.96f, 0.96f, 0.96f), new org.joml.Quaternionf()));
            });
            p.showEntity(Eventyr.get(), d);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.Specials").runTaskLater(Eventyr.get(), d::remove, 70L);
        }
        if (!found.isEmpty()) p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.6f);
    }

    // ------------------------------------------------------------------ storm halo, shadow, magnet, food

    private void stormHalo(Player p) {
        double interval = v(p, "storm_halo");
        if (interval <= 0 || !survival(p)) return;
        double iv = Math.max(2, v(p, "storm_halo_interval") > 0 ? v(p, "storm_halo_interval") : 8);
        if (v(p, "set:storm") > 0) iv = Math.max(2, iv / 2);
        if (!ready(p, "halo", iv)) return;
        LivingEntity best = null;
        double bd = 144;
        for (Entity x : p.getNearbyEntities(12, 6, 12)) {
            if (!(x instanceof LivingEntity le) || !(x instanceof Enemy) || !p.hasLineOfSight(x)) continue;
            double d = x.getLocation().distanceSquared(p.getLocation());
            if (d < bd) { bd = d; best = le; }
        }
        if (best == null) { cooldownUntil.remove(p.getUniqueId() + ":halo"); return; }
        best.getWorld().strikeLightningEffect(best.getLocation());
        Damage.deal(p, best, 6 * interval);
    }

    private void shadow(Player p) {
        if (v(p, "shadow") <= 0 || !p.isSneaking()) return;
        if (cooldownUntil.getOrDefault(p.getUniqueId() + ":shadow_reveal", 0L) > System.currentTimeMillis()) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 30, 0, true, false, true));
        shadowStrike.add(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && v(p, "shadow") > 0 && p.isSneaking() && p.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            e.setCancelled(true);
        }
    }

    private void magnet(Player p) {
        double r = v(p, "magnet");
        if (r <= 0 || p.isDead()) return;
        Location c = p.getLocation().add(0, 0.6, 0);
        for (Entity x : p.getNearbyEntities(r, r, r)) {
            if (x instanceof Item it && it.getPickupDelay() < 20) {
                Vector to = c.toVector().subtract(it.getLocation().toVector());
                if (to.lengthSquared() > 0.25) it.setVelocity(to.normalize().multiply(0.45));
            } else if (x instanceof org.bukkit.entity.ExperienceOrb orb) {
                Vector to = c.toVector().subtract(orb.getLocation().toVector());
                if (to.lengthSquared() > 0.25) orb.setVelocity(to.normalize().multiply(0.45));
            }
        }
    }

    private void autofeed(Player p) {
        if (v(p, "autofeed") <= 0 || p.getFoodLevel() > 14 || !survival(p)) return;
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length; i++) {
            ItemStack s = inv[i];
            if (s == null || s.isEmpty() || ItemModule.isCustom(s) || dk.ondskabensherre.eventyr.recipe.RecipeModule.isEventyr(s)) continue;
            FoodProperties f = s.getData(DataComponentTypes.FOOD);
            if (f == null || s.getType() == Material.ROTTEN_FLESH || s.getType() == Material.SPIDER_EYE || s.getType() == Material.POISONOUS_POTATO) continue;
            p.setFoodLevel(Math.min(20, p.getFoodLevel() + f.nutrition()));
            p.setSaturation(Math.min(p.getFoodLevel(), p.getSaturation() + f.saturation()));
            s.setAmount(s.getAmount() - 1);
            p.getInventory().setItem(i, s.getAmount() <= 0 ? null : s);
            p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EAT, 0.6f, 1.1f);
            return;
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (weGaveFlight.remove(id) && survival(e.getPlayer())) e.getPlayer().setAllowFlight(false);
        jumpsLeft.remove(id);
        sprintTicks.remove(id);
        history.remove(id);
        shadowStrike.remove(id);
    }

    static boolean isOre(Material m) {
        return Tag.COAL_ORES.isTagged(m) || m.name().endsWith("_ORE");
    }
}
