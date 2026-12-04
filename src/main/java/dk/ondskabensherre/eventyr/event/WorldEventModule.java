package dk.ondskabensherre.eventyr.event;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Night events in the overworld (rolled once per night, remembered in the world's PDC so a restart keeps them):
 * Blood Moon (~1 in 10: hostile spawns come in packs, kills drop double), Starfall Night (~1 in 7: falling stars and
 * craters with star loot) and, rarely on a clear night, The Lost Duelist. Plus small world reactions: two mythic
 * holders hum near each other, storm weapons drink a thunderstorm, frost weapons freeze water underfoot and fire
 * abilities hiss into blinding steam in the rain.
 */
public final class WorldEventModule implements Module, Listener {

    private static final NamespacedKey NIGHT_DAY = Keys.key("night_day");
    private static final NamespacedKey NIGHT_EVENT = Keys.key("night_event");
    private static final NamespacedKey BLOOD_PACK = Keys.key("blood_pack");
    private static final NamespacedKey STORM_TOKEN = Keys.key("storm_charge_token");
    private static final TextColor BLOOD = TextColor.color(0xC0242B);
    private static final TextColor STAR = TextColor.color(0xBFD8FF);
    private static final TextColor PALE = TextColor.color(0xD8D0B8);
    private static final TextColor HUM = TextColor.color(0xE6B8FF);
    private static final Color BLOOD_DUST = Color.fromRGB(0x8E1015);

    static final String NONE = "none", BLOOD_MOON = "blood_moon", STARFALL = "starfall", DUELIST = "duelist";

    private static volatile String bloodMoonWorld;

    private BukkitTask tickTask;
    private BukkitTask slowTask;
    private String event = NONE;
    private int nightTicks;
    private int duelistAt = -1;
    private Starfall starfall;
    private Duelist duelist;
    private final Map<UUID, Long> lastSneak = new HashMap<>();
    private final Map<String, Long> humCooldown = new HashMap<>();
    private final Map<String, Long> stormStart = new HashMap<>();
    private final Deque<FrostBlock> frost = new ArrayDeque<>();
    private final Set<Block> frostSet = new HashSet<>();

    private record FrostBlock(Block block, long placed) {}

    @Override
    public void enable() {
        Eventyr plugin = Eventyr.get();
        resume();
        tickTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.event.WorldEventModule").runTaskTimer(plugin, this::tick, 1L, 1L);
        slowTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.event.WorldEventModule").runTaskTimer(plugin, this::slow, 20L, 20L);
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) abilities.onUse(this::onAbilityUse);
    }

    @Override
    public void disable() {
        if (tickTask != null) tickTask.cancel();
        if (slowTask != null) slowTask.cancel();
        if (starfall != null) starfall.clear();
        if (duelist != null) duelist.finish();
        duelist = null;
        for (FrostBlock f : frost) if (f.block().getType() == Material.FROSTED_ICE) f.block().setType(Material.WATER);
        frost.clear();
        frostSet.clear();
        bloodMoonWorld = null;
    }

    /** True while a Blood Moon is up in {@code world}. */
    public static boolean isBloodMoon(World world) {
        return world != null && (WorldEventsModule.scheduledBlood(world) || world.getName().equals(bloodMoonWorld) && night(world));
    }

    private static World overworld() {
        return Bukkit.getWorlds().getFirst();
    }

    private static boolean night(World w) {
        long t = w.getTime();
        return t >= 13000 && t < 23000;
    }

    // ------------------------------------------------------------------ night events

    /** Picks the night's event back up after a restart or reload. */
    private void resume() {
        World w = overworld();
        PersistentDataContainer pdc = w.getPersistentDataContainer();
        long day = w.getFullTime() / 24000;
        Long stored = pdc.get(NIGHT_DAY, PersistentDataType.LONG);
        if (night(w) && stored != null && stored == day) {
            begin(pdc.getOrDefault(NIGHT_EVENT, PersistentDataType.STRING, NONE), false);
        }
    }

    private void tick() {
        if (starfall != null) starfall.tick();
        if (!event.equals(NONE)) nightTicks++;
        if (duelistAt >= 0 && nightTicks >= duelistAt && duelist == null && nightTicks % 20 == 0) trySpawnDuelist();
    }

    /** Once a second: night rolls, ambience and the small world reactions. */
    private void slow() {
        World w = overworld();
        if (night(w)) {
            PersistentDataContainer pdc = w.getPersistentDataContainer();
            long day = w.getFullTime() / 24000;
            Long stored = pdc.get(NIGHT_DAY, PersistentDataType.LONG);
            if (stored == null || stored != day) {
                pdc.set(NIGHT_DAY, PersistentDataType.LONG, day);
                String rolled = roll(w);
                pdc.set(NIGHT_EVENT, PersistentDataType.STRING, rolled);
                begin(rolled, true);
            }
        } else if (!event.equals(NONE)) {
            end();
        }
        if (event.equals(BLOOD_MOON)) bloodAmbience(w);
        long now = Bukkit.getCurrentTick();
        trackStorms();
        List<Player> holders = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (holdsMythic(p)) holders.add(p);
            stormCharge(p);
        }
        hum(holders, now);
        meltFrost(now);
    }

    private static String roll(World w) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        // The configured scheduler owns Blood Moon/Meteors. Keep the independent Lost Duelist encounter.
        WorldEventsModule scheduled = WorldEventsModule.get();
        if (scheduled != null && scheduled.busy()) return NONE;
        if (w.isClearWeather() && r.nextInt(12) == 0) return DUELIST;
        return NONE;
    }

    /** Starts a night event (also used by /eventyr event). */
    public void begin(String what, boolean announce) {
        if (!event.equals(NONE)) end();
        World w = overworld();
        event = what == null ? NONE : what;
        nightTicks = 0;
        switch (event) {
            case BLOOD_MOON -> {
                bloodMoonWorld = w.getName();
                if (announce) announce(w, Component.text("Blood Moon", BLOOD),
                        Component.text("The dead walk in packs tonight.", PALE), Sound.ENTITY_WITHER_AMBIENT, 0.5f);
                for (Player p : w.getPlayers()) AdvancementModule.discover(p, "blood_moon");
            }
            case STARFALL -> {
                starfall = new Starfall(w);
                if (announce) announce(w, Component.text("Starfall Night", STAR),
                        Component.text("Watch the sky.", PALE), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.3f);
                for (Player p : w.getPlayers()) AdvancementModule.discover(p, "starfall_night");
            }
            case DUELIST -> duelistAt = 600 + ThreadLocalRandom.current().nextInt(3000);
            default -> event = NONE;
        }
    }

    /** Starts a Lost Duelist night with the duelist appearing within a second (for /eventyr event duelist). */
    public void summonDuelist() {
        begin(DUELIST, false);
        duelistAt = 0;
    }

    /** Ends the current night event (dawn, or /eventyr event stop). */
    public void end() {
        World w = overworld();
        if (event.equals(BLOOD_MOON)) {
            for (Player p : w.getPlayers()) p.sendActionBar(Component.text("The blood moon sets.", BLOOD));
        }
        if (starfall != null) starfall.clear();
        starfall = null;
        bloodMoonWorld = null;
        duelistAt = -1;
        if (duelist != null) duelist.finish();
        duelist = null;
        event = NONE;
    }

    /** The current night event id: none, blood_moon, starfall or duelist. */
    public String current() {
        return event;
    }

    private static void announce(World w, Component title, Component sub, Sound sound, float pitch) {
        Title t = Title.title(title, sub, Title.Times.times(Duration.ofMillis(800), Duration.ofMillis(3000), Duration.ofMillis(1200)));
        for (Player p : w.getPlayers()) {
            p.showTitle(t);
            p.playSound(p.getLocation(), sound, 0.8f, pitch);
        }
    }

    // ------------------------------------------------------------------ blood moon

    private static void bloodAmbience(World w) {
        for (Player p : w.getPlayers()) {
            if (p.getLocation().getBlock().getLightFromSky() < 12) continue;
            p.spawnParticle(Particle.DUST, p.getLocation().add(0, 3, 0), 6, 8, 3, 8, 0, new Particle.DustOptions(BLOOD_DUST, 1.6f));
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.NATURAL || !(e.getEntity() instanceof Monster m)) return;
        if (!isBloodMoon(m.getWorld()) || m.getPersistentDataContainer().has(Keys.MOB_ID)) return;
        if (WorldEventsModule.scheduledBlood(m.getWorld())) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int extra = r.nextDouble() < 0.5 ? 1 : r.nextDouble() < 0.4 ? 2 : 0;
        if (extra == 0) return;
        EntityType type = m.getType();
        Location at = m.getLocation();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.event.WorldEventModule").runTask(Eventyr.get(), () -> {
            if (!at.isChunkLoaded() || at.getWorld().getNearbyEntitiesByType(Monster.class, at, 16).size() > 12) return;
            for (int i = 0; i < extra; i++) {
                Location spot = at.clone().add(r.nextDouble(-2, 2), 0, r.nextDouble(-2, 2));
                if (!spot.getBlock().isPassable() || !spot.clone().add(0, 1, 0).getBlock().isPassable()) spot = at;
                Entity extraMob = at.getWorld().spawnEntity(spot, type, CreatureSpawnEvent.SpawnReason.CUSTOM);
                extraMob.getPersistentDataContainer().set(BLOOD_PACK, PersistentDataType.BYTE, (byte) 1);
            }
            at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1, 0), 12, 0.6, 0.8, 0.6, 0,
                    new Particle.DustOptions(BLOOD_DUST, 1.4f));
        });
    }

    /** Double drops for hostiles killed by a player under the blood moon. Mythics and bosses are never doubled. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (!(dead instanceof Monster) || dead.getKiller() == null || !isBloodMoon(dead.getWorld())) return;
        if (dead.getPersistentDataContainer().has(Keys.key("boss")) || dead.getPersistentDataContainer().has(Keys.key("worldboss"))) return;
        String mob = dead.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (mob != null && isBoss(mob)) return;
        List<ItemStack> extra = new ArrayList<>();
        for (ItemStack s : e.getDrops()) {
            if (s == null || s.isEmpty() || s.getPersistentDataContainer().has(Keys.MYTHIC_SERIAL)) continue;
            ItemDef def = ItemModule.defOf(s);
            if (def != null && (def.isMythic() || def.isAscended() || "secret".equals(def.rarity) || "immortal".equals(def.rarity))) continue;
            extra.add(s.clone());
        }
        e.getDrops().addAll(extra);
        e.setDroppedExp(e.getDroppedExp() * 2);
    }

    private static boolean isBoss(String id) {
        JsonElement bosses = Eventyr.get().content().raw("bosses");
        if (bosses == null || !bosses.isJsonArray()) return false;
        for (JsonElement b : bosses.getAsJsonArray()) {
            if (b.isJsonObject() && b.getAsJsonObject().has("id") && id.equals(b.getAsJsonObject().get("id").getAsString())) return true;
        }
        return false;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (isBloodMoon(p.getWorld())) {
            AdvancementModule.discover(p, "blood_moon");
            p.sendActionBar(Component.text("A blood moon is up.", BLOOD));
        }
        if (starfall != null && p.getWorld().equals(overworld())) AdvancementModule.discover(p, "starfall_night");
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && e.getItem().getPersistentDataContainer().has(Starfall.LOOT)) {
            AdvancementModule.discover(p, "starfall_night");
        }
    }

    // ------------------------------------------------------------------ the lost duelist

    private void trySpawnDuelist() {
        World w = overworld();
        if (!w.isClearWeather()) return;
        List<Player> out = new ArrayList<>();
        for (Player p : w.getPlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR || p.isDead()) continue;
            if (p.getLocation().getBlock().getLightFromSky() >= 14) out.add(p);
        }
        if (out.isEmpty()) return;
        Player near = out.get(ThreadLocalRandom.current().nextInt(out.size()));
        duelist = Duelist.spawnNear(this, near);
        if (duelist != null) {
            duelistAt = -1;
            near.sendActionBar(Component.text("A lone figure stands on the hill.", PALE));
        }
    }

    /** Called by the duelist when it is gone for good. */
    void duelistGone(Duelist d) {
        if (duelist == d) duelist = null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking() || duelist == null || !duelist.valid()) return;
        Player p = e.getPlayer();
        long now = Bukkit.getCurrentTick();
        Long last = lastSneak.put(p.getUniqueId(), now);
        if (last != null && now - last <= 60) {
            lastSneak.remove(p.getUniqueId());
            duelist.bowedBack(p);
        }
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onDuelistDamage(EntityDamageEvent e) {
        if (duelist == null || !e.getEntity().equals(duelist.entity)) return;
        Player by = null;
        if (e instanceof EntityDamageByEntityEvent d) {
            Entity src = d.getDamager();
            if (src instanceof Projectile pr && pr.getShooter() instanceof Player shooter) src = shooter;
            if (src instanceof Player p) by = p;
        }
        if (duelist.state != Duelist.State.FIGHTING || by == null || !by.getUniqueId().equals(duelist.challenger)) {
            e.setCancelled(true);
            return;
        }
        duelist.onHurt(by);
    }

    @EventHandler
    public void onDuelistDeath(EntityDeathEvent e) {
        if (!e.getEntity().getPersistentDataContainer().has(Duelist.KEY)) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (duelist != null && e.getEntity().equals(duelist.entity)) duelist.defeated();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastSneak.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ mythic holders

    private static boolean holdsMythic(Player p) {
        for (ItemStack s : p.getInventory().getContents()) {
            if (s == null || s.isEmpty()) continue;
            ItemDef d = ItemModule.defOf(s);
            if (d != null && d.isMythic()) return true;
        }
        return false;
    }

    private void hum(List<Player> holders, long now) {
        for (int i = 0; i < holders.size(); i++) {
            for (int j = i + 1; j < holders.size(); j++) {
                Player a = holders.get(i), b = holders.get(j);
                if (!a.getWorld().equals(b.getWorld()) || a.getLocation().distanceSquared(b.getLocation()) > 100) continue;
                String pair = a.getUniqueId().compareTo(b.getUniqueId()) < 0 ? a.getUniqueId() + "|" + b.getUniqueId()
                        : b.getUniqueId() + "|" + a.getUniqueId();
                Long until = humCooldown.get(pair);
                if (until != null && until > now) continue;
                humCooldown.put(pair, now + 400);
                for (Player p : new Player[]{a, b}) {
                    Player other = p == a ? b : a;
                    p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 0.5f);
                    p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 0.8f, 1.6f);
                    p.spawnParticle(Particle.ENCHANT, p.getLocation().add(0, 1.2, 0), 30, 0.4, 0.6, 0.4, 0.6);
                    p.sendActionBar(Component.text("Your mythic hums. Another bearer is near: " + other.getName() + ".", HUM));
                    AdvancementModule.discover(p, "bearer_meeting");
                }
            }
        }
        if (humCooldown.size() > 64) humCooldown.values().removeIf(t -> t < now);
    }

    // ------------------------------------------------------------------ storm, frost, fire

    private void trackStorms() {
        for (World w : Bukkit.getWorlds()) {
            if (w.isThundering()) stormStart.putIfAbsent(w.getName(), w.getFullTime());
            else stormStart.remove(w.getName());
        }
    }

    private static String element(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        return d == null || d.element == null ? "none" : d.element;
    }

    private void stormCharge(Player p) {
        World w = p.getWorld();
        Long start = stormStart.get(w.getName());
        if (start == null || !"storm".equals(element(p.getInventory().getItemInMainHand()))) return;
        Location at = p.getLocation();
        if (w.getHighestBlockYAt(at) > at.getBlockY() + 1) return; // under a roof
        String token = w.getName() + ":" + start;
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (token.equals(pdc.get(STORM_TOKEN, PersistentDataType.STRING))) return;
        pdc.set(STORM_TOKEN, PersistentDataType.STRING, token);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        w.strikeLightningEffect(at.clone().add(r.nextDouble(-3, 3), 0, r.nextDouble(-3, 3)));
        w.spawnParticle(Particle.ELECTRIC_SPARK, at.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.2);
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) abilities.resetCooldowns(p);
        p.sendActionBar(Component.text("Your weapon drinks the storm. Every cooldown is ready.", TextColor.color(0x9AD7FF)));
        AdvancementModule.discover(p, "storm_charge");
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedBlock()) return;
        Player p = e.getPlayer();
        if (p.isFlying() || p.isGliding() || p.getGameMode() == GameMode.SPECTATOR || p.isInsideVehicle()) return;
        if (!"frost".equals(element(p.getInventory().getItemInMainHand()))) return;
        Location to = e.getTo();
        Block feet = to.getBlock();
        if (!feet.isPassable() || feet.isLiquid()) return;
        Block below = feet.getRelative(0, -1, 0);
        boolean any = false;
        long now = Bukkit.getCurrentTick();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx * dx + dz * dz > 5) continue;
                Block b = below.getRelative(dx, 0, dz);
                if (!sourceWater(b) || !b.getRelative(0, 1, 0).getType().isAir()) continue;
                b.setType(Material.FROSTED_ICE, false);
                if (frostSet.add(b)) frost.add(new FrostBlock(b, now));
                any = true;
            }
        }
        if (any) {
            p.getWorld().spawnParticle(Particle.SNOWFLAKE, below.getLocation().add(0.5, 1, 0.5), 6, 1, 0.1, 1, 0.01);
            AdvancementModule.discover(p, "frost_walk");
        }
    }

    private static boolean sourceWater(Block b) {
        if (b.getType() != Material.WATER) return false;
        BlockData data = b.getBlockData();
        return data instanceof Levelled l && l.getLevel() == 0;
    }

    /** Frosted ice cracks over ~4 s and turns back into water (only blocks this module froze). */
    private void meltFrost(long now) {
        while (!frost.isEmpty()) {
            FrostBlock f = frost.peekFirst();
            long age = now - f.placed();
            if (age < 60) break;
            Block b = f.block();
            if (b.getType() != Material.FROSTED_ICE) {
                frost.pollFirst();
                frostSet.remove(b);
                continue;
            }
            if (age >= 100) {
                frost.pollFirst();
                frostSet.remove(b);
                b.setType(Material.WATER);
                b.getWorld().playSound(b.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.25f, 1.6f);
                continue;
            }
            break;
        }
        for (FrostBlock f : frost) {
            long age = now - f.placed();
            if (age < 40) break;
            if (f.block().getBlockData() instanceof Ageable a && f.block().getType() == Material.FROSTED_ICE) {
                int stage = (int) Math.min(a.getMaximumAge(), (age - 40) / 20 + 1);
                if (a.getAge() != stage) {
                    a.setAge(stage);
                    f.block().setBlockData(a, false);
                }
            }
        }
    }

    /** Fire abilities used in the rain hiss into steam that blinds nearby enemies. */
    private void onAbilityUse(AbilityContext ctx) {
        if (Eventyr.get().module(WorldEventModule.class) != this) return; // a stale listener after a code reload
        Player p = ctx.player();
        if (p == null || ctx.def() == null || !"fire".equals(ctx.def().element)) return;
        World w = p.getWorld();
        Location at = p.getLocation();
        if (!w.hasStorm() || w.getHighestBlockYAt(at) > at.getBlockY() + 1) return;
        double temp = at.getBlock().getTemperature();
        if (temp < 0.15 || at.getBlock().getHumidity() <= 0) return; // snowing or a dry biome: no rain here
        Location center = ctx.target() != null ? ctx.target().getLocation() : at.clone().add(at.getDirection().multiply(3));
        w.spawnParticle(Particle.CLOUD, center.clone().add(0, 1, 0), 40, 2, 1, 2, 0.02);
        w.spawnParticle(Particle.WHITE_SMOKE, center.clone().add(0, 0.5, 0), 30, 2.5, 0.6, 2.5, 0.01);
        w.playSound(center, Sound.BLOCK_FIRE_EXTINGUISH, 1.2f, 0.7f);
        w.playSound(center, Sound.BLOCK_LAVA_EXTINGUISH, 0.8f, 1.2f);
        for (LivingEntity v : Targets.near(p, center, 5)) {
            v.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, false, true, true));
        }
        AdvancementModule.discover(p, "fire_rain");
    }
}
