package dk.ondskabensherre.eventyr.cooking;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Cooking and meals. Fish (fishing module), mob drops and vanilla produce are cooked in a Cooking Pot (campfire with a
 * hanging pot) into meals that give one buff at a time; caught fish also cook on furnaces, smokers and campfires.
 * Legendary meals can be set out as shared feasts. See meals.json for the recipes and tasks/cooking.md for the design.
 *
 * Per-player data: eventyr:set_meals_known (comma set of recipe ids the player has cooked, read by the journal),
 * eventyr:meal_buff / meal_quality / meal_until (the active buff).
 * Static API for other modules: {@link #fishingBonus}, {@link #bonus}, {@link #activeMeal}, {@link #knows}.
 */
public final class CookingModule implements Module, Listener {

    /** Fishing bonuses of the player's meal: luck and lure in the fishing module's stat units, zone as a fraction. */
    public record FishingBonus(double luck, double zone, double lure, double doubleCatch) {
        public static final FishingBonus NONE = new FishingBonus(0, 0, 0, 0);
    }

    private static final NamespacedKey KNOWN = Keys.key("set_meals_known");
    private static final NamespacedKey POT_RECIPE = Keys.key("cooking_pot");

    private Eventyr plugin;
    private volatile Meals meals;
    private Buffs buffs;
    private Pots pots;
    private Feasts feasts;
    private FireCooking fire;
    private boolean enabled;
    private final Map<UUID, PotMenu> potMenus = new HashMap<>();
    private final Map<UUID, BookMenu> books = new HashMap<>();
    private BukkitTask buffTask;
    private BukkitTask worldTask;

    public static CookingModule get() {
        Eventyr e = Eventyr.get();
        return e == null ? null : e.module(CookingModule.class);
    }

    // ------------------------------------------------------------------ public API

    /** A standard-quality (0.5) meal by id, for shops. Null for unknown ids, feasts, or when cooking is off. */
    public static org.bukkit.inventory.ItemStack meal(String id, int amount) {
        CookingModule m = get();
        Meals ms = m == null ? null : m.meals;
        MealDef d = ms == null ? null : ms.byId.get(id);
        return d == null || d.feast ? null : ms.build(d, 0.5, amount);
    }

    /** Fishing bonuses from the player's active meal (all zero without one). Safe to call every cast. */
    public static FishingBonus fishingBonus(Player p) {
        CookingModule m = get();
        if (m == null || !m.enabled) return FishingBonus.NONE;
        return new FishingBonus(m.buffs.amount(p, "fishing_luck"), m.buffs.amount(p, "fishing_zone"),
                m.buffs.amount(p, "fishing_lure"), m.buffs.amount(p, "fishing_double"));
    }

    /**
     * Amount of a buff type from the player's meal, 0 without one. Types used by other modules: flight_energy (fraction
     * added to the dolphin mount's maximum energy and regeneration), fishing_luck, fishing_zone.
     */
    public static double bonus(Player p, String type) {
        CookingModule m = get();
        return m == null || !m.enabled ? 0 : m.buffs.amount(p, type);
    }

    /** Id of the meal whose buff the player has right now, or null. */
    public static String activeMeal(Player p) {
        CookingModule m = get();
        if (m == null || !m.enabled) return null;
        Buffs.Active a = m.buffs.get(p);
        return a == null ? null : a.def.id;
    }

    /** True if the player has cooked this recipe once (the journal shows only those). */
    public static boolean knows(Player p, String mealId) {
        return known(p).contains(mealId);
    }

    // ------------------------------------------------------------------ internals used by the screens

    Eventyr plugin() {
        return plugin;
    }

    Meals meals() {
        return meals;
    }

    Buffs buffs() {
        return buffs;
    }

    Pots pots() {
        return pots;
    }

    private static Set<String> known(Player p) {
        String raw = p.getPersistentDataContainer().getOrDefault(KNOWN, PersistentDataType.STRING, "");
        return raw.isEmpty() ? new HashSet<>() : new HashSet<>(Arrays.asList(raw.split(",")));
    }

    /** Records a cooked recipe; true if it was new. */
    boolean learn(Player p, MealDef d) {
        Set<String> set = known(p);
        AdvancementModule.addStat(p, "meals_cooked", 1);
        if (!set.add(d.id)) return false;
        p.getPersistentDataContainer().set(KNOWN, PersistentDataType.STRING, String.join(",", set));
        AdvancementModule.event(p, "first_cook");
        AdvancementModule.addUnique(p, "unique_recipes", d.id);
        if (set.size() >= meals.byId.size()) AdvancementModule.event(p, "all_recipes");
        return true;
    }

    /** Advancement bookkeeping for one meal eaten (from a stack or a feast). */
    void noteEaten(Player p, MealDef d) {
        AdvancementModule.event(p, "first_meal");
        AdvancementModule.addUnique(p, "unique_meals", d.id);
        AdvancementModule.addStat(p, "meals_eaten", 1);
        if (d.rarityIndex() >= 3) AdvancementModule.event(p, "legendary_meal");
    }

    /** Empty container that comes back when an ingredient is used up, or null. */
    static Material container(Material m) {
        return switch (m) {
            case HONEY_BOTTLE -> Material.GLASS_BOTTLE;
            case MILK_BUCKET, WATER_BUCKET, POWDER_SNOW_BUCKET -> Material.BUCKET;
            default -> null;
        };
    }

    void forget(PotMenu menu) {
        potMenus.remove(menu.player().getUniqueId(), menu);
    }

    void openBook(Player p, PotMenu from) {
        if (from != null) from.suspend();
        BookMenu b = new BookMenu(this, p, from);
        books.put(p.getUniqueId(), b);
        b.open();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        plugin = Eventyr.get();
        try {
            meals = Meals.load(plugin);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Cooking is disabled: meals.json could not be loaded", e);
            return;
        }
        enabled = true;
        buffs = new Buffs(this);
        pots = new Pots(this);
        feasts = new Feasts(this);
        fire = new FireCooking(this);
        fire.register();
        registerPotRecipe();
        feasts.restore();
        pots.scanLoaded();
        for (Player p : Bukkit.getOnlinePlayers()) {
            buffs.load(p);
            p.discoverRecipe(POT_RECIPE);
        }
        buffTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.CookingModule").runTaskTimer(plugin, buffs::tick, 20L, 20L);
        worldTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.CookingModule").runTaskTimer(plugin, this::worldTick, 20L, 20L);
        AbilityModule abilities = AbilityModule.get();
        if (abilities != null) {
            abilities.onUse(ctx -> {
                Player p = ctx.player();
                if (!enabled || p == null || ctx.ability().cooldown <= 0) return;
                double cut = buffs.amount(p, "cooldown");
                if (cut <= 0) return;
                String key = (ctx.def() != null ? ctx.def().id : "_") + ":" + ctx.ability().id;
                abilities.setCooldown(p, key, (int) Math.max(1, Math.round(ctx.ability().cooldown * (1 - cut))));
            });
        }
        registerCommands();
        plugin.getLogger().info("Cooking: " + meals.byId.size() + " meals, " + meals.fish.size() + " fish species known");
    }

    @Override
    public void disable() {
        if (!enabled) return;
        enabled = false;
        if (buffTask != null) buffTask.cancel();
        if (worldTask != null) worldTask.cancel();
        for (PotMenu m : new ArrayList<>(potMenus.values())) {
            m.close();
            m.player().closeInventory();
        }
        potMenus.clear();
        for (BookMenu b : new ArrayList<>(books.values())) b.getInventory().getViewers().forEach(v -> v.closeInventory());
        books.clear();
        buffs.shutdown();
        pots.shutdown();
        feasts.shutdown();
        fire.unregister();
        Bukkit.removeRecipe(POT_RECIPE, false);
    }

    @Override
    public void reload() {
        if (!enabled) return;
        Meals fresh;
        try {
            fresh = Meals.load(plugin);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "meals.json reload failed, keeping the old meals", e);
            return;
        }
        meals = fresh;
        fire.unregister();
        fire.register();
        registerPotRecipe();
        for (Player p : Bukkit.getOnlinePlayers()) {
            buffs.unload(p);
            buffs.load(p);
            refreshInventory(p);
        }
        plugin.getLogger().info("Cooking: reloaded " + meals.byId.size() + " meals");
    }

    private void registerPotRecipe() {
        Bukkit.removeRecipe(POT_RECIPE, false);
        Meals.PotRecipe def = meals.settings.pot;
        if (def.shape.isEmpty()) return;
        ShapedRecipe r = new ShapedRecipe(POT_RECIPE, meals.buildPot());
        r.shape(def.shape.toArray(String[]::new));
        for (Map.Entry<String, String> e : def.key.entrySet()) {
            Material m = Material.matchMaterial(e.getValue());
            if (m == null) {
                plugin.getLogger().warning("Cooking pot recipe: unknown item " + e.getValue());
                return;
            }
            r.setIngredient(e.getKey().charAt(0), m);
        }
        Bukkit.addRecipe(r, false);
        for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(POT_RECIPE);
    }

    /** Rebuilds the meal stacks in a player's inventory after meals.json changed. */
    private void refreshInventory(Player p) {
        ItemStack[] contents = p.getInventory().getContents();
        boolean changed = false;
        for (int i = 0; i < contents.length; i++) {
            ItemStack s = contents[i];
            String id = Meals.mealId(s);
            MealDef d = id == null ? null : meals.byId.get(id);
            if (d == null) continue;
            contents[i] = meals.build(d, Meals.qualityOf(s), s.getAmount());
            changed = true;
        }
        if (changed) p.getInventory().setContents(contents);
    }

    /** Once a second: keep pots and feasts standing, close screens the player walked away from. */
    private void worldTick() {
        pots.maintain();
        if (feasts.any()) feasts.maintain();
        for (PotMenu m : new ArrayList<>(potMenus.values())) {
            Player p = m.player();
            Block b = m.pot();
            if (!p.isOnline() || !p.getWorld().equals(b.getWorld()) || p.getLocation().distanceSquared(b.getLocation().add(0.5, 0.5, 0.5)) > 64
                    || !pots.isPot(b)) {
                p.closeInventory();
            }
        }
    }

    // ------------------------------------------------------------------ players

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        buffs.load(p);
        p.discoverRecipe(POT_RECIPE);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.cooking.CookingModule").runTaskLater(plugin, () -> refreshInventory(p), 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        PotMenu m = potMenus.remove(p.getUniqueId());
        if (m != null) m.close();
        BookMenu b = books.remove(p.getUniqueId());
        if (b != null) b.closed();
        buffs.unload(p);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        buffs.clear(e.getEntity(), false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        String id = Meals.mealId(e.getItem());
        MealDef d = id == null ? null : meals.byId.get(id);
        if (d == null) return;
        Player p = e.getPlayer();
        buffs.activate(p, d, Meals.qualityOf(e.getItem()));
        noteEaten(p, d);
    }

    // ------------------------------------------------------------------ pots and feasts in the world

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (Meals.isPot(e.getItemInHand())) pots.place(e.getBlockPlaced());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!pots.isPot(b)) return;
        e.setDropItems(false);
        pots.drop(b, e.getPlayer());
        pots.remove(b);
        for (PotMenu m : new ArrayList<>(potMenus.values())) {
            if (m.pot().equals(b)) m.player().closeInventory();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(pots::isPot);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(pots::isPot);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!pots.filterPots(e.getBlocks()).isEmpty()) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!pots.filterPots(e.getBlocks()).isEmpty()) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent e) {
        pots.scan(e.getChunk());
    }

    @EventHandler(ignoreCancelled = true)
    public void onChunkUnload(org.bukkit.event.world.ChunkUnloadEvent e) {
        pots.unload(e.getChunk());
    }

    /** A world station (LOWEST): the pot wins over held items, except a sneaking player's own use (block, ability). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Block block = e.getClickedBlock();
        Player p = e.getPlayer();
        ItemStack hand = e.getItem();
        if (Input.skip(p)) return;
        if (block != null && pots.isPot(block)) {
            boolean igniter = hand != null && (hand.getType() == Material.FLINT_AND_STEEL || hand.getType() == Material.FIRE_CHARGE);
            if (igniter && !pots.lit(block)) return;
            if (Input.sneakUse(p)) return;
            Input.claim(p);
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);
            if (potMenus.containsKey(p.getUniqueId())) return;
            if (!pots.lit(block)) p.sendActionBar(Component.text("The fire under the pot is out. Light it with flint and steel.", NamedTextColor.GOLD));
            PotMenu menu = new PotMenu(this, p, block);
            potMenus.put(p.getUniqueId(), menu);
            menu.open();
            return;
        }
        String id = Meals.mealId(hand);
        MealDef d = id == null ? null : meals.byId.get(id);
        if (d != null && d.feast && block != null && e.getBlockFace() == org.bukkit.block.BlockFace.UP && !Input.blockFirst(e)) {
            Input.claim(p);
            e.setCancelled(true);
            if (feasts.place(p, block, d, Meals.qualityOf(hand))) hand.subtract(1);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction hit)) return;
        if (feasts.interact(e.getPlayer(), hit)) {
            e.setCancelled(true);
            Input.claim(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCook(BlockCookEvent e) {
        fire.onCook(e);
    }

    // ------------------------------------------------------------------ screens

    /** LOW: the pot and book screens decide their clicks before the backpack's right-click-to-open (HIGH). */
    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent e) {
        var holder = e.getInventory().getHolder();
        if (holder instanceof PotMenu m) m.click(e);
        else if (holder instanceof BookMenu b) b.click(e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        var holder = e.getInventory().getHolder();
        if (holder instanceof PotMenu m) m.drag(e);
        else if (holder instanceof BookMenu) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        var holder = e.getInventory().getHolder();
        if (holder instanceof PotMenu m) {
            if (!m.suspended()) m.close();
        } else if (holder instanceof BookMenu b) {
            books.remove(e.getPlayer().getUniqueId(), b);
            b.closed();
        }
    }

    // ------------------------------------------------------------------ buff effects

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageDealt(EntityDamageByEntityEvent e) {
        Player p = e.getDamager() instanceof Player pl ? pl
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player pl2 ? pl2 : null;
        if (p == null || p.equals(e.getEntity())) return;
        double dmg = buffs.amount(p, "damage");
        if (dmg > 0) e.setDamage(e.getDamage() * (1 + dmg));
        double venom = buffs.amount(p, "venom");
        if (venom > 0 && e.getEntity() instanceof LivingEntity victim && Targets.canHit(p, victim)
                && ThreadLocalRandom.current().nextDouble() < venom) {
            victim.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 0, false, true));
            victim.getWorld().spawnParticle(Particle.ITEM_SLIME, victim.getLocation().add(0, victim.getHeight() / 2, 0), 6, 0.2, 0.3, 0.2, 0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageTaken(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !buffs.any()) return;
        buffs.hurt(p);
        if (e.getCause() == EntityDamageEvent.DamageCause.HOT_FLOOR && buffs.amount(p, "fire_immunity") > 0) {
            e.setCancelled(true);
            return;
        }
        double resist = buffs.amount(p, "resist");
        if (resist > 0 && e.getCause() != EntityDamageEvent.DamageCause.VOID && e.getCause() != EntityDamageEvent.DamageCause.SUICIDE
                && e.getCause() != EntityDamageEvent.DamageCause.STARVATION && e.getCause() != EntityDamageEvent.DamageCause.KILL) {
            dk.ondskabensherre.eventyr.util.Damage.reduce(e, resist);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExp(PlayerExpChangeEvent e) {
        double bonus = buffs.amount(e.getPlayer(), "xp");
        if (bonus <= 0 || e.getAmount() <= 0) return;
        double raw = e.getAmount() * (1 + bonus);
        int whole = (int) raw;
        e.setAmount(whole + (ThreadLocalRandom.current().nextDouble() < raw - whole ? 1 : 0));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (!(e.getEntity() instanceof Player p) || e.getFoodLevel() >= p.getFoodLevel()) return;
        double slow = buffs.amount(p, "full_belly");
        if (slow > 0 && ThreadLocalRandom.current().nextDouble() < slow) e.setCancelled(true);
    }

    /** Extra drops from Eventyr monsters. Common to rare materials only: epic drops and mythic items never double. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMobDeath(EntityDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer == null || !buffs.any() || e.getEntity() instanceof Player) return;
        double chance = buffs.amount(killer, "mob_drops");
        if (chance <= 0 || !e.getEntity().getPersistentDataContainer().has(Keys.MOB_ID, PersistentDataType.STRING)) return;
        List<ItemStack> extra = new ArrayList<>();
        for (ItemStack drop : e.getDrops()) {
            String id = ItemModule.idOf(drop);
            MaterialDef m = id == null ? null : Eventyr.get().content().materials.get(id);
            if (m == null || !(m.rarity.equals("common") || m.rarity.equals("uncommon") || m.rarity.equals("rare"))) continue;
            if (ThreadLocalRandom.current().nextDouble() < chance) extra.add(drop.asOne());
        }
        if (extra.isEmpty()) return;
        e.getDrops().addAll(extra);
        e.getEntity().getWorld().spawnParticle(Particle.HAPPY_VILLAGER, e.getEntity().getLocation().add(0, 1, 0), 6, 0.3, 0.3, 0.3, 0);
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        SuggestionProvider<CommandSourceStack> ids = (ctx, builder) -> {
            String typed = builder.getRemainingLowerCase();
            for (String id : meals.byId.keySet()) if (id.startsWith(typed)) builder.suggest(id);
            if ("all".startsWith(typed)) builder.suggest("all");
            return builder.buildFuture();
        };
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("meal")
                .executes(this::cmdStatus)
                .then(Commands.literal("recipes").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) openBook(p, null);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) buffs.clear(p, true);
                    return 1;
                }))
                .then(Commands.literal("give").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("id", StringArgumentType.word()).suggests(ids)
                                .executes(ctx -> cmdGive(ctx, 1))
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 16))
                                        .executes(ctx -> cmdGive(ctx, IntegerArgumentType.getInteger(ctx, "amount"))))))
                .then(Commands.literal("pot").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) Gui.give(p, meals.buildPot());
                    return 1;
                }))
                .then(Commands.literal("learn").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("id", StringArgumentType.word()).suggests(ids).executes(this::cmdLearn)))
                .then(Commands.literal("forget").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) {
                        p.getPersistentDataContainer().remove(KNOWN);
                        p.sendMessage(Component.text("Forgot every recipe.", NamedTextColor.GRAY));
                    }
                    return 1;
                }));
        CommandHub.register(root, "Meals: active buff, recipe book (admin: give, pot, learn, forget)");
    }

    private int cmdStatus(CommandContext<CommandSourceStack> ctx) {
        CommandSender s = ctx.getSource().getSender();
        if (!(s instanceof Player p)) return 0;
        Buffs.Active a = buffs.get(p);
        int total = meals.byId.size();
        if (a == null) {
            p.sendMessage(Component.text("No meal buff. ", NamedTextColor.GRAY)
                    .append(Component.text("Cook at a Cooking Pot (iron and a campfire) and eat the result.", NamedTextColor.DARK_GRAY)));
        } else {
            long left = Math.max(0, (a.until - System.currentTimeMillis()) / 1000);
            p.sendMessage(Component.text(a.def.name, Meals.color(a.def.rarity)).append(Component.text("  " + Buffs.clock(left) + " left", NamedTextColor.WHITE)));
            a.amounts.forEach((t, v) -> p.sendMessage(Component.text("  " + Buffs.describe(t, v), NamedTextColor.GREEN)));
        }
        p.sendMessage(Component.text("Recipes known: " + known(p).size() + " / " + total + "  (/meal recipes)", NamedTextColor.GOLD));
        return 1;
    }

    private int cmdGive(CommandContext<CommandSourceStack> ctx, int amount) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        MealDef d = meals.byId.get(StringArgumentType.getString(ctx, "id"));
        if (d == null) {
            p.sendMessage(Component.text("Unknown meal.", NamedTextColor.RED));
            return 0;
        }
        Gui.give(p, meals.build(d, 0, amount));
        return 1;
    }

    private int cmdLearn(CommandContext<CommandSourceStack> ctx) {
        if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
        String id = StringArgumentType.getString(ctx, "id");
        if (id.equals("all")) {
            for (MealDef d : meals.byId.values()) learn(p, d);
            p.sendMessage(Component.text("You now know every recipe.", NamedTextColor.GREEN));
            return 1;
        }
        MealDef d = meals.byId.get(id);
        if (d == null) {
            p.sendMessage(Component.text("Unknown meal.", NamedTextColor.RED));
            return 0;
        }
        learn(p, d);
        p.sendMessage(Component.text("Learned " + d.name + ".", NamedTextColor.GREEN));
        return 1;
    }
}
