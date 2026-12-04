package dk.ondskabensherre.eventyr.mob;

import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PiglinAbstract;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Custom regional enemies from content/mobs.json.
 *
 * Natural spawns of a mob's base type inside its region become that mob with its replace_chance. Mobs get their
 * stats as attribute base values, a tier-colored name, an optional colored glow, Eventyr-only equipment (never
 * dropped) and their content drops. While a mob has a target it tries one of its abilities every 2–4 s. Robots are
 * an invisible base under a small block-display model; ghosts are an invisible base drawn as a colored outline with
 * a few particles. {@link #spawn} is used by structures, summons, bosses and the Colosseum; entities tagged
 * {@link #SPAWN_REQUEST} with a mob id (ability summons) are finished here. About 4 % of converted natural spawns
 * are elites: "Elite" name, +60 % health, +25 % damage, slightly larger, double drops and more xp.
 */
public final class MobModule implements Module, Listener {

    /** Scoreboard tag + Keys.MOB_ID on a fresh vanilla entity = "turn me into that Eventyr mob". */
    public static final String SPAWN_REQUEST = "eventyr_spawn_request";
    /** On mobs summoned by abilities or bosses: no item drops, little xp. */
    public static final NamespacedKey SUMMONED = Keys.key("summoned");
    /** On player-owned summons (set by the ability library). */
    public static final NamespacedKey OWNER = Keys.key("owner");
    /** On elite variants of natural mobs (tougher, double drops). */
    public static final NamespacedKey ELITE = Keys.key("elite");
    private static final double ELITE_CHANCE = 0.04;
    /** On an entity any Eventyr mob or boss may target although it is not a player (boss stress-test dummy). */
    public static final NamespacedKey DUMMY = Keys.key("target_dummy");

    static final Set<String> GHOSTS = Set.of("shrine_spirit", "hushwing", "wailing_soulghast");
    private static final Map<String, String> GHOST_GLOW = Map.of("hushwing", "#9FD8FF", "wailing_soulghast", "#6FE3FF");
    /** Bases that do not hunt players by themselves; the module hands them a target. */
    private static final Set<EntityType> NEUTRAL = Set.of(EntityType.WOLF, EntityType.IRON_GOLEM, EntityType.ENDERMAN,
            EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.PIGLIN, EntityType.ZOMBIFIED_PIGLIN, EntityType.POLAR_BEAR,
            EntityType.BEE, EntityType.LLAMA, EntityType.GOAT);
    /** Bases whose vanilla target goals would pick fights with other mobs. */
    private static final Set<EntityType> RETARGET = Set.of(EntityType.WOLF, EntityType.IRON_GOLEM);
    /** Bases whose movement speed is relative (flyers): content speed 0.25 = vanilla speed. */
    private static final Set<EntityType> FLYERS = Set.of(EntityType.VEX, EntityType.BREEZE, EntityType.GHAST, EntityType.PHANTOM,
            EntityType.BLAZE, EntityType.ALLAY, EntityType.BAT, EntityType.BEE, EntityType.PARROT);
    private static final Map<EntityType, String> DEFAULT_WEAPON = Map.of(
            EntityType.SKELETON, "bow", EntityType.STRAY, "bow", EntityType.BOGGED, "bow", EntityType.PILLAGER, "crossbow",
            EntityType.WITHER_SKELETON, "sword", EntityType.PIGLIN, "sword", EntityType.ZOMBIFIED_PIGLIN, "sword",
            EntityType.VINDICATOR, "axe", EntityType.PIGLIN_BRUTE, "axe");
    private static final TextColor[] TIER_COLORS = {
            TextColor.color(0xC8C8C8), TextColor.color(0xE8915A), TextColor.color(0xE6E6E6), TextColor.color(0xC08CFF),
            TextColor.color(0x4FC2C4), TextColor.color(0xFF6A2A), TextColor.color(0x36C6E0), TextColor.color(0xD08CFF),
            TextColor.color(0xFFD966)};

    private Map<String, MobDef> defs = Map.of();
    private Map<EntityType, List<MobDef>> byBase = Map.of();
    private Map<String, List<ItemDef>> weapons = Map.of();
    private final Map<UUID, Tracked> tracked = new HashMap<>();
    private final Map<UUID, Tracked> robots = new HashMap<>();
    private final Map<UUID, Tracked> champions = new HashMap<>();
    private final List<Rig> doomed = new ArrayList<>();
    private BukkitTask task;
    private long ticks;

    private static final class Tracked {
        final LivingEntity entity;
        final String id;
        final boolean robot, ghost;
        long nextCast, nextSwing;
        Rig rig;
        /** Skeletal rig body (rig/), preferred over the block-display {@link #rig}; glow = its outline color. */
        dk.ondskabensherre.eventyr.rig.Rig skin;
        String glow;
        dk.ondskabensherre.eventyr.mythic.CombatFx.Crest crest;

        Tracked(LivingEntity entity, String id) {
            this.entity = entity;
            this.id = id;
            this.robot = RobotModels.MODELS.containsKey(id);
            this.ghost = GHOSTS.contains(id);
        }
    }

    public static MobModule get() {
        return Eventyr.get().module(MobModule.class);
    }

    @Override
    public void enable() {
        reload();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mob.MobModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e instanceof Display && e.getScoreboardTags().contains(Rig.TAG)) e.remove();
                else adopt(e);
            }
        }
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        for (Tracked t : tracked.values()) {
            if (t.rig != null) t.rig.remove();
            if (t.crest != null) t.crest.close();
            t.crest = null;
            if (t.skin != null) t.skin.remove();
            Glow.clear(t.entity);
        }
        doomed.forEach(Rig::remove);
        doomed.clear();
        tracked.clear();
        robots.clear();
        champions.clear();
    }

    @Override
    public void reload() {
        Map<String, MobDef> d = new LinkedHashMap<>();
        Map<EntityType, List<MobDef>> b = new EnumMap<>(EntityType.class);
        for (MobDef m : Eventyr.get().content().parse("mobs", MobDef.class)) {
            if (m.id == null || m.base == null) continue;
            m.prepare();
            EntityType type = type(m.base);
            if (type == null) {
                Eventyr.get().getLogger().warning("mobs.json: unknown base " + m.base + " for " + m.id);
                continue;
            }
            d.put(m.id, m);
            if (m.replace_chance > 0) b.computeIfAbsent(type, k -> new ArrayList<>()).add(m);
        }
        Map<String, List<ItemDef>> w = new HashMap<>();
        for (ItemDef i : Eventyr.get().content().items.values()) {
            if (!"craft".equals(i.sourceKind()) || !("common".equals(i.rarity) || "uncommon".equals(i.rarity))) continue;
            w.computeIfAbsent(i.type, k -> new ArrayList<>()).add(i);
        }
        w.values().forEach(l -> l.sort(Comparator.comparingInt((ItemDef i) -> i.tier).reversed()));
        defs = d;
        byBase = b;
        weapons = w;
    }

    // ------------------------------------------------------------------ public API

    /** Spawns Eventyr mob {@code mobId} at {@code loc}; null if the id is unknown or the spawn was blocked. */
    public LivingEntity spawn(String mobId, Location loc) {
        MobDef d = defs.get(mobId);
        if (d == null || loc.getWorld() == null) return null;
        EntityType type = type(d.base);
        if (type == null || type.getEntityClass() == null || !LivingEntity.class.isAssignableFrom(type.getEntityClass())) return null;
        Entity e = loc.getWorld().spawnEntity(loc, type, CreatureSpawnEvent.SpawnReason.CUSTOM, en -> apply((LivingEntity) en, d));
        if (!(e instanceof LivingEntity le) || !le.isValid()) return null;
        track(le, d);
        return le;
    }

    /** The definition of a mob id (null if unknown). Do not keep it across a content reload. */
    public MobDef def(String mobId) {
        return defs.get(mobId);
    }

    public java.util.Collection<String> ids() {
        return defs.keySet();
    }

    /** The Eventyr mob/boss id of an entity, or null. */
    public static String idOf(Entity e) {
        return e == null ? null : e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
    }

    /** Marks a mob as summoned (no item drops). */
    public static void markSummoned(Entity e) {
        e.getPersistentDataContainer().set(SUMMONED, PersistentDataType.BYTE, (byte) 1);
    }

    public static TextColor tierColor(int tier) {
        return TIER_COLORS[Math.max(0, Math.min(TIER_COLORS.length - 1, tier))];
    }

    /** Sets an attribute's base value if the entity has that attribute. */
    public static void base(LivingEntity e, Attribute a, double value) {
        AttributeInstance i = e.getAttribute(a);
        if (i != null) i.setBaseValue(value);
    }

    /** Sets movement speed: absolute for walkers, relative to vanilla (0.25 = vanilla) for flyers; 0 = stationary. */
    public static void speed(LivingEntity e, double speed) {
        AttributeInstance i = e.getAttribute(Attribute.MOVEMENT_SPEED);
        if (i == null) return;
        if (speed <= 0) i.setBaseValue(0);
        else if (FLYERS.contains(e.getType())) {
            double mult = Math.max(0.5, Math.min(1.6, speed / 0.25));
            i.setBaseValue(i.getDefaultValue() * mult);
            AttributeInstance f = e.getAttribute(Attribute.FLYING_SPEED);
            if (f != null) f.setBaseValue(f.getDefaultValue() * mult);
        } else i.setBaseValue(speed);
    }

    /** True for vanilla weapons, tools and armor (never dropped by Eventyr mobs). */
    public static boolean isGear(Material m) {
        String n = m.name();
        return n.endsWith("_SWORD") || n.endsWith("_AXE") || n.endsWith("_PICKAXE") || n.endsWith("_SHOVEL") || n.endsWith("_HOE")
                || n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS")
                || n.endsWith("_SPEAR") || m == Material.BOW || m == Material.CROSSBOW || m == Material.TRIDENT || m == Material.MACE;
    }

    /** True if an Eventyr mob/boss may choose {@code target}: players, player-owned pets/summons and test dummies. */
    public static boolean huntable(Entity target) {
        if (target instanceof Player p) return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
        if (target == null) return false;
        if (target.getPersistentDataContainer().has(DUMMY) || target.getPersistentDataContainer().has(OWNER)) return true;
        return target instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null;
    }

    // ------------------------------------------------------------------ building a mob

    private void apply(LivingEntity e, MobDef d) {
        e.getPersistentDataContainer().set(Keys.MOB_ID, PersistentDataType.STRING, d.id);
        if (e instanceof Slime s) s.setSize(2);
        // outside the nether these would zombify into a plain vanilla mob that nothing tracks (or cleans up)
        if (e instanceof PiglinAbstract p) p.setImmuneToZombification(true);
        if (e instanceof Hoglin h) h.setImmuneToZombification(true);
        base(e, Attribute.MAX_HEALTH, d.health);
        e.setHealth(Math.max(1, d.health));
        base(e, Attribute.ATTACK_DAMAGE, d.damage);
        base(e, Attribute.ARMOR, Math.min(30, d.armor));
        base(e, Attribute.SCALE, d.scale);
        speed(e, d.speed);
        e.customName(Component.text(d.name == null ? d.id : d.name, tierColor(d.tier)));
        e.setCustomNameVisible(false);
        e.setCanPickupItems(false);
        boolean robot = RobotModels.MODELS.containsKey(d.id), ghost = GHOSTS.contains(d.id), rigged = RobotModels.rigged(d.id);
        if (robot || ghost || rigged) e.setInvisible(true);
        if (robot) e.setSilent(true);
        if (e instanceof Mob m && !e.getPersistentDataContainer().has(OWNER)) m.setRemoveWhenFarAway(true);
        equip(e, d, robot || ghost || rigged);
    }

    private void equip(LivingEntity e, MobDef d, boolean bare) {
        EntityEquipment eq = e.getEquipment();
        if (eq == null) return;
        eq.clear();
        boolean hasMain = false;
        for (Map.Entry<String, String> en : d.equipment.entrySet()) {
            EquipmentSlot slot = slot(en.getKey());
            if (slot == null) continue;
            ItemStack s = ItemModule.get().resolve(en.getValue(), 1);
            if (s == null || (!ItemModule.isCustom(s) && isGear(s.getType()))) continue;
            if (d.cosmetic_equipment) {
                s.setData(io.papermc.paper.datacomponent.DataComponentTypes.ATTRIBUTE_MODIFIERS,
                        io.papermc.paper.datacomponent.item.ItemAttributeModifiers.itemAttributes().build());
                s.editMeta(meta -> meta.getPersistentDataContainer().remove(Keys.ITEM_ID));
            }
            eq.setItem(slot, s);
            hasMain |= slot == EquipmentSlot.HAND;
        }
        String type = DEFAULT_WEAPON.get(e.getType());
        if (!hasMain && bare && ("bow".equals(type) || "crossbow".equals(type))) {
            // rigged/invisible archers keep their ranged AI: an Eventyr weapon whose held model is empty (eventyr:empty)
            for (ItemDef i : weapons.getOrDefault(type, List.of())) {
                if (i.tier > d.tier) continue;
                ItemStack s = ItemModule.get().create(i.id, 1);
                if (s != null) {
                    s.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, net.kyori.adventure.key.Key.key("eventyr", "empty"));
                    eq.setItemInMainHand(s);
                }
                break;
            }
        }
        if (!hasMain && !bare && type != null) {
            for (ItemDef i : weapons.getOrDefault(type, List.of())) {
                if (i.tier > d.tier) continue;
                ItemStack s = ItemModule.get().create(i.id, 1);
                if (s != null) eq.setItemInMainHand(s);
                break;
            }
        }
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
                EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            try { eq.setDropChance(s, 0f); } catch (IllegalArgumentException | UnsupportedOperationException ignored) { }
        }
    }

    private static EquipmentSlot slot(String key) {
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "mainhand", "hand" -> EquipmentSlot.HAND;
            case "offhand", "off_hand" -> EquipmentSlot.OFF_HAND;
            case "head", "helmet" -> EquipmentSlot.HEAD;
            case "chest", "chestplate" -> EquipmentSlot.CHEST;
            case "legs", "leggings" -> EquipmentSlot.LEGS;
            case "feet", "boots" -> EquipmentSlot.FEET;
            default -> null;
        };
    }

    private void track(LivingEntity e, MobDef d) {
        Tracked t = new Tracked(e, d.id);
        t.nextCast = ticks + 20 + ThreadLocalRandom.current().nextInt(40);
        tracked.put(e.getUniqueId(), t);
        if (t.robot) robots.put(e.getUniqueId(), t);
        String glow = t.ghost ? (d.glow_color != null ? d.glow_color : GHOST_GLOW.getOrDefault(d.id, "#DDEEFF")) : d.glow_color;
        t.glow = glow;
        if (d.crest) {
            Color crestColor = color(glow);
            t.crest = new dk.ondskabensherre.eventyr.mythic.CombatFx.Crest(e, crestColor == null ? 0xB48CFF : crestColor.asRGB());
            champions.put(e.getUniqueId(), t);
        }
        t.skin = RobotModels.skin(null, e, d.id, glow);
        if (glow != null && !t.robot && t.skin == null) Glow.apply(e, glow);
        if (e instanceof Mob m && RETARGET.contains(e.getType()) && !owned(e)) Bukkit.getMobGoals().removeAllGoals(m, GoalType.TARGET);
    }

    private void adopt(Entity e) {
        if (!(e instanceof LivingEntity le) || tracked.containsKey(e.getUniqueId())) return;
        String id = idOf(le);
        MobDef d = id == null ? null : defs.get(id);
        if (d != null) track(le, d);
    }

    private void forget(Tracked t) {
        tracked.remove(t.entity.getUniqueId());
        robots.remove(t.entity.getUniqueId());
        champions.remove(t.entity.getUniqueId());
        if (t.rig != null) doomed.add(t.rig);
        if (t.crest != null) t.crest.close();
        t.crest = null;
        if (t.skin != null) t.skin.remove();
        t.skin = null;
        t.rig = null;
        Glow.clear(t.entity);
    }

    /** Arrows shot by Eventyr mobs cannot be picked up and vanish shortly after they land (no litter after fights). */
    @EventHandler
    public void onMobArrowHit(org.bukkit.event.entity.ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.AbstractArrow arrow)) return;
        if (!(arrow.getShooter() instanceof LivingEntity shooter) || idOf(shooter) == null) return;
        arrow.setPickupStatus(org.bukkit.entity.AbstractArrow.PickupStatus.DISALLOWED);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mob.MobModule").runTaskLater(Eventyr.get(), () -> { if (arrow.isValid()) arrow.remove(); }, 60L);
    }

    // ------------------------------------------------------------------ spawning

    /** Cosmetic bows must use the enemy's configured hit, without borrowing the displayed player's weapon procs. */
    @EventHandler(ignoreCancelled = true)
    public void onRegionalArrow(org.bukkit.event.entity.EntityShootBowEvent event) {
        MobDef def = defs.get(idOf(event.getEntity()));
        if (def == null || !def.cosmetic_equipment || !(event.getProjectile() instanceof org.bukkit.entity.Projectile shot)) return;
        double damage = def.damage * (event.getEntity().getPersistentDataContainer().has(ELITE) ? 1.25 : 1);
        shot.getPersistentDataContainer().set(Keys.PROJECTILE_DAMAGE, PersistentDataType.DOUBLE, damage);
        if (shot instanceof org.bukkit.entity.AbstractArrow arrow) {
            arrow.setDamage(Math.max(0.5, damage / 3));
            arrow.setPickupStatus(org.bukkit.entity.AbstractArrow.PickupStatus.DISALLOWED);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        LivingEntity le = e.getEntity();
        if (idOf(le) != null) {
            if (le.getScoreboardTags().contains(SPAWN_REQUEST)) finishRequest(le);
            return;
        }
        switch (e.getSpawnReason()) {
            case NATURAL -> convert(le);
            case CHUNK_GEN -> {
                // block access while a chunk is still being promoted is unsafe: decide one tick later
                if (byBase.containsKey(le.getType())) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mob.MobModule").runTask(Eventyr.get(), () -> {
                    if (le.isValid() && idOf(le) == null) convert(le);
                });
            }
            case CUSTOM -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mob.MobModule").runTask(Eventyr.get(), () -> {
                if (le.isValid() && le.getScoreboardTags().contains(SPAWN_REQUEST)) finishRequest(le);
            });
            default -> { }
        }
    }

    private void convert(LivingEntity le) {
        List<MobDef> candidates = byBase.get(le.getType());
        if (candidates == null) return;
        Location loc = le.getLocation();
        String dim = dimension(loc.getWorld());
        String biome = loc.getBlock().getBiome().getKey().toString();
        int y = loc.getBlockY();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int start = r.nextInt(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            MobDef d = candidates.get((start + i) % candidates.size());
            if (!d.region.allows(dim, biome, y) || r.nextDouble() >= d.replace_chance) continue;
            apply(le, d);
            if (!d.crest && r.nextDouble() < ELITE_CHANCE) elite(le, d);
            track(le, d);
            return;
        }
    }

    private static void elite(LivingEntity e, MobDef d) {
        e.getPersistentDataContainer().set(ELITE, PersistentDataType.BYTE, (byte) 1);
        base(e, Attribute.MAX_HEALTH, d.health * 1.6);
        e.setHealth(d.health * 1.6);
        base(e, Attribute.ATTACK_DAMAGE, d.damage * 1.25);
        base(e, Attribute.SCALE, d.scale * 1.12);
        e.customName(Component.text("Elite ", TextColor.color(0xFFC94A)).append(Component.text(d.name == null ? d.id : d.name, tierColor(d.tier))));
    }

    private void finishRequest(LivingEntity le) {
        le.removeScoreboardTag(SPAWN_REQUEST);
        MobDef d = defs.get(idOf(le));
        if (d == null || tracked.containsKey(le.getUniqueId())) return;
        apply(le, d);
        markSummoned(le);
        track(le, d);
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        ticks++;
        if (!doomed.isEmpty()) {
            doomed.forEach(Rig::remove);
            doomed.clear();
        }
        for (Tracked t : robots.values()) {
            LivingEntity e = t.entity;
            if (!e.isValid() || t.skin != null) continue;
            if (t.rig != null && (!t.rig.valid() || t.rig.world() != e.getWorld())) {
                t.rig.remove();
                t.rig = null;
            }
            if (t.rig == null) {
                MobDef d = defs.get(t.id);
                if (d == null) continue;
                Color glow = color(d.glow_color);
                t.rig = Rig.spawn(e.getLocation(), RobotModels.MODELS.get(t.id), (float) d.scale, glow, 1.0f);
            }
            t.rig.follow(e.getLocation(), e.getBodyYaw(), ticks);
        }
        for (Tracked t : new ArrayList<>(champions.values())) if (t.crest != null) t.crest.tick(ticks);
        if (ticks % 10 != 0) return;
        for (Tracked t : new ArrayList<>(tracked.values())) {
            try {
                think(t);
            } catch (Throwable ex) {
                Eventyr.get().getLogger().warning("Mob " + t.id + " tick failed: " + ex);
            }
        }
    }

    private void think(Tracked t) {
        LivingEntity e = t.entity;
        if (!e.isValid() || e.isDead()) return;
        MobDef d = defs.get(t.id);
        if (d == null) return;
        if (t.skin != null || RobotModels.rigged(t.id)) {
            t.skin = RobotModels.skin(t.skin, e, t.id, t.glow);
            if (t.skin != null && t.rig != null) {
                t.rig.remove();
                t.rig = null;
            }
        }
        if (t.ghost && t.skin == null && ticks % 20 == 0) ghost(e, t.id);
        else if (ticks % 30 == 0 && !t.robot && e.getPersistentDataContainer().has(ELITE)) {
            e.getWorld().spawnParticle(Particle.WAX_ON, e.getLocation().add(0, e.getHeight() + 0.2, 0), 2, 0.2, 0.1, 0.2, 0);
        }
        if (!(e instanceof Mob m)) return;
        boolean owned = owned(e);
        LivingEntity target = m.getTarget();
        if (target != null && (!target.isValid() || target.isDead() || target.getWorld() != e.getWorld())) target = null;
        if (!owned && target == null && NEUTRAL.contains(e.getType())) {
            target = nearestPlayer(e, 16);
            if (target != null) m.setTarget(target);
        }
        if (!owned && target != null && e instanceof Wolf w) w.setAngry(true);
        if (!owned && e instanceof org.bukkit.entity.Drowned) target = drownedAssist(m, t, target);
        if (dk.ondskabensherre.eventyr.mythic.MythicControl.disabled(e)) return;
        if (target == null || ticks < t.nextCast || d.abilities.isEmpty()) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        t.nextCast = ticks + 40 + r.nextInt(41);
        double dist = e.getLocation().distance(target.getLocation());
        int n = d.abilities.size(), start = r.nextInt(n);
        for (int i = 0; i < n; i++) {
            MobAbility a = d.abilities.get((start + i) % n);
            if (a.id == null || "explode_on_death".equals(a.id) || dist > a.range || r.nextDouble() >= a.chance) continue;
            face(e, target.getLocation().add(0, target.getHeight() / 2, 0));
            if (RobotModels.cast(t.skin, e, a, target)) break;
        }
    }

    /**
     * Vanilla drowned only fight at night or against a target in water, so Eventyr drowned (Leviathan's Maw, the
     * reliquary) stood idle in dry arenas by day. While vanilla would refuse, they chase and strike on their own.
     */
    private LivingEntity drownedAssist(Mob m, Tracked t, LivingEntity target) {
        if (target == null) {
            target = nearestPlayer(m, 16);
            if (target != null) m.setTarget(target);
        }
        if (target == null || !m.getWorld().isDayTime() || target.isInWater()) return target;
        double dist = m.getLocation().distance(target.getLocation());
        if (dist > 2.2) {
            m.getPathfinder().moveTo(target, 1.15);
        } else if (ticks >= t.nextSwing && m.hasLineOfSight(target)) {
            t.nextSwing = ticks + 20;
            face(m, target.getLocation().add(0, target.getHeight() / 2, 0));
            m.swingMainHand();
            m.attack(target);
        }
        return target;
    }

    /** Reuse the original rig's impact timing for a captured mob without re-adopting it as an enemy. */
    public static boolean shadowCast(dk.ondskabensherre.eventyr.rig.Rig rig, LivingEntity entity, MobAbility ability, LivingEntity target) {
        return RobotModels.cast(rig, entity, ability, target);
    }

    private static void ghost(LivingEntity e, String id) {
        if (e.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            e.setGlowing(false);
            return;
        }
        e.setGlowing(true);
        Location at = e.getLocation().add(0, e.getHeight() * 0.6, 0);
        Particle p = switch (id) {
            case "hushwing" -> Particle.SCULK_SOUL;
            case "wailing_soulghast" -> Particle.SOUL_FIRE_FLAME;
            default -> Particle.END_ROD;
        };
        e.getWorld().spawnParticle(p, at, 3, e.getWidth() * 0.4, e.getHeight() * 0.3, e.getWidth() * 0.4, 0.01);
    }

    private static Player nearestPlayer(LivingEntity e, double radius) {
        Player best = null;
        double bd = Double.MAX_VALUE;
        Collection<Player> near = e.getWorld().getNearbyPlayers(e.getLocation(), radius);
        for (Player p : near) {
            if (!huntable(p)) continue;
            double dd = p.getLocation().distanceSquared(e.getLocation());
            if (dd < bd && e.hasLineOfSight(p)) {
                bd = dd;
                best = p;
            }
        }
        return best;
    }

    /** Turns an entity to look at a point (abilities fired right after aim along the look direction). */
    public static void face(LivingEntity e, Location point) {
        Location eye = e.getEyeLocation();
        double dx = point.getX() - eye.getX(), dy = point.getY() - eye.getY(), dz = point.getZ() - eye.getZ();
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(1e-4, h)));
        e.setRotation(yaw, pitch);
    }

    // ------------------------------------------------------------------ death, cleanup, behavior rules

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) {
            e.getDrops().clear(); e.setDroppedExp(0);
            Tracked t = tracked.get(e.getEntity().getUniqueId());
            if (t != null) forget(t);
            return;
        }
        LivingEntity le = e.getEntity();
        String id = idOf(le);
        MobDef d = id == null ? null : defs.get(id);
        if (d == null) return;
        boolean summoned = le.getPersistentDataContainer().has(SUMMONED);
        boolean elite = le.getPersistentDataContainer().has(ELITE);
        if (summoned) e.getDrops().clear();
        else {
            e.getDrops().removeIf(s -> !ItemModule.isCustom(s) && isGear(s.getType()));
            ThreadLocalRandom r = ThreadLocalRandom.current();
            for (int roll = 0; roll < (elite ? 2 : 1); roll++) {
                for (Drop dr : d.drops) {
                    if (!dk.ondskabensherre.eventyr.loot.LootPolicy.allows(dr.item) || r.nextDouble() >= dr.chance) continue;
                    ItemStack s = ItemModule.get().resolve(dr.item, dr.amount());
                    if (s != null) {
                        dk.ondskabensherre.eventyr.loot.RareFinds.mark(s, elite ? 1-Math.pow(1-dr.chance,2) : dr.chance);
                        e.getDrops().add(s);
                    }
                }
            }
        }
        e.setDroppedExp(summoned ? Math.max(1, d.xp / 4) : elite ? (int) (d.xp * 2.5) : d.xp);
        if (elite) le.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, le.getLocation().add(0, le.getHeight() / 2, 0), 20, 0.3, 0.4, 0.3, 0.2);
        Player killer = le.getKiller();
        for (MobAbility a : d.abilities) {
            if ("explode_on_death".equals(a.id)) AbilityModule.get().fire(le, a.ref(), "death", null, null, killer, e, null);
        }
        if (killer != null) AdvancementModule.criterion(killer, "kill_mob:" + id);
        Tracked t = tracked.get(le.getUniqueId());
        if (t != null) {
            if (t.robot) {
                Location at = le.getLocation().add(0, le.getHeight() / 2, 0);
                le.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, at, 16, 0.3, 0.3, 0.3, 0.2);
                le.getWorld().spawnParticle(Particle.LARGE_SMOKE, at, 4, 0.2, 0.2, 0.2, 0.02);
                le.getWorld().playSound(at, Sound.BLOCK_COPPER_BULB_BREAK, 1f, 0.7f);
            }
            forget(t);
        }
    }

    @EventHandler
    public void onRemove(EntityRemoveFromWorldEvent e) {
        Tracked t = tracked.get(e.getEntity().getUniqueId());
        if (t != null) forget(t);
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) adopt(en);
    }

    /** Eventyr mobs and bosses fight players (and their pets/summons), not each other or villagers. */
    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        Entity self = e.getEntity();
        if (e.getTarget() == null || idOf(self) == null || owned(self)) return;
        if (!huntable(e.getTarget())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent e) {
        // plain EntityCombustEvent = sunlight; fire and lava use the ByBlock/ByEntity subclasses
        if (e.getClass() == EntityCombustEvent.class && idOf(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSplit(SlimeSplitEvent e) {
        if (idOf(e.getEntity()) != null) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean owned(Entity e) {
        return e.getPersistentDataContainer().has(OWNER) || (e instanceof Tameable t && t.isTamed());
    }

    static EntityType type(String base) {
        try {
            return EntityType.valueOf(base.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public static String dimension(World w) {
        return switch (w.getEnvironment()) {
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "overworld";
        };
    }

    /** "#RRGGBB" to a Bukkit color, null if absent or malformed. */
    public static Color color(String hex) {
        if (hex == null) return null;
        try {
            return Color.fromRGB(Integer.parseInt(hex.startsWith("#") ? hex.substring(1) : hex, 16));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
