package dk.ondskabensherre.eventyr.artifact;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Artifacts: nine extra equipment slots (head, neck, belt, hands, feet, two rings, two charms) that hold artifacts and
 * accessories. Everything worn stacks: stats become attribute modifiers, library abilities fire as if equipped, and the
 * powers in {@link Specials} read the summed "special" values. Two identical artifacts merge into a higher level.
 * Content: items.json (type "artifact" / "accessory") plus content/artifacts.json (slots, specials, sets, drops).
 */
public final class ArtifactModule implements Module, Listener {

    public static final String[] SLOT = {"head", "neck", "belt", "hands", "feet", "ring", "ring", "charm", "charm"};
    static final String[] LABEL = {"Head", "Neck", "Belt", "Hands", "Feet", "Ring", "Ring", "Charm", "Charm"};
    static final NamespacedKey STORE = Keys.key("artifacts");
    static final NamespacedKey LEVEL = Keys.key("artifact_level");
    static final NamespacedKey WORN_AT = Keys.key("artifact_worn_at");
    static final int MAX_LEVEL = 5;

    private static ArtifactModule instance;

    final Map<UUID, ItemStack[]> worn = new HashMap<>();
    /** Per player: summed stat and special values of everything worn (levels and sets included). */
    final Map<UUID, Map<String, Double>> active = new HashMap<>();
    JsonObject cfg = new JsonObject();
    final Map<String, String> slotOf = new HashMap<>();
    final Map<String, JsonObject> specialsOf = new HashMap<>();
    final List<JsonObject> sets = new ArrayList<>();
    private Specials specials;
    private Drops drops;
    private BukkitTask task;

    public static ArtifactModule get() {
        return instance;
    }

    // ------------------------------------------------------------------ public API

    /** Everything worn in artifact slots (empty list for non-players or when the module is off). */
    public static List<ItemStack> worn(LivingEntity e) {
        if (instance == null || !(e instanceof Player p) || !instance.worn.containsKey(p.getUniqueId())) return List.of();
        List<ItemStack> out = new ArrayList<>(9);
        appendWorn(e, out);
        return out;
    }

    /** Appends to an equipment snapshot without creating a second temporary list in damage handlers. */
    public static void appendWorn(LivingEntity e, List<ItemStack> out) {
        ArtifactModule m = instance;
        if (m == null || !(e instanceof Player p)) return;
        ItemStack[] a = m.worn.get(p.getUniqueId());
        if (a == null) return;
        for (ItemStack s : a) if (s != null && !s.isEmpty()) out.add(s);
    }

    /** Serial-protected rewards share the normal equipment store, with invalid clones removed before stats apply. */
    public void filterWorn(Player p, java.util.function.Predicate<ItemStack> keep) {
        ItemStack[] a = worn.get(p.getUniqueId());
        if (a == null) return;
        boolean changed = false;
        for (int i=0;i<a.length;i++) if (a[i]!=null && !keep.test(a[i])) { a[i]=null; changed=true; }
        if (changed) { savePlayer(p); recompute(p); }
    }

    public static boolean artifactMenu(Inventory inv) { return inv.getHolder(false) instanceof Menu; }

    /** Summed value of a stat or special for {@code p} (0 when nothing worn gives it). */
    public static double value(LivingEntity e, String key) {
        ArtifactModule m = instance;
        if (m == null || e == null) return 0;
        Map<String, Double> a = m.active.get(e.getUniqueId());
        return a == null ? 0 : a.getOrDefault(key, 0.0);
    }

    /** True for items that go in artifact slots: Eventyr artifacts and accessories. */
    public static boolean isArtifact(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        return d != null && ("artifact".equals(d.type) || "accessory".equals(d.type));
    }

    public static int level(ItemStack s) {
        if (s == null || s.isEmpty()) return 1;
        Integer l = s.getPersistentDataContainer().get(LEVEL, PersistentDataType.INTEGER);
        return l == null ? 1 : Math.max(1, Math.min(MAX_LEVEL, l));
    }

    /** Uses exactly the merge level ceiling; the input is never mutated. */
    public static ItemStack tokenLevelUp(ItemStack input) {
        if (!isArtifact(input) || input.getAmount()!=1 || level(input)>=MAX_LEVEL) return null;
        ItemStack result=input.clone();int next=level(input)+1;
        result.editPersistentDataContainer(pdc->pdc.set(LEVEL,PersistentDataType.INTEGER,next));
        decorate(result);return result;
    }

    public String slotFor(ItemDef d) {
        String s = slotOf.get(d.id);
        if (s != null) return s;
        String n = d.name.toLowerCase(Locale.ROOT);
        if (n.contains("ring") || n.contains("band")) return "ring";
        if (n.contains("amulet") || n.contains("pendant") || n.contains("locket") || n.contains("necklace") || n.contains("talisman")) return "neck";
        if (n.contains("crown") || n.contains("circlet") || n.contains("hood") || n.contains("cap")) return "head";
        if (n.contains("boot") || n.contains("tread") || n.contains("sandal")) return "feet";
        if (n.contains("belt") || n.contains("sash") || n.contains("girdle")) return "belt";
        if (n.contains("glove") || n.contains("mitt") || n.contains("bracer")) return "hands";
        return "charm";
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        instance = this;
        load();
        specials = new Specials(this);
        drops = new Drops(this);
        Bukkit.getPluginManager().registerEvents(specials, Eventyr.get());
        Bukkit.getPluginManager().registerEvents(drops, Eventyr.get());
        Bukkit.getPluginManager().registerEvents(new PeakSpecials(), Eventyr.get());
        for (Player p : Bukkit.getOnlinePlayers()) loadPlayer(p);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.ArtifactModule").runTaskTimer(Eventyr.get(), this::tick, 20L, 10L);
        specials.start();
        dk.ondskabensherre.eventyr.ability.AbilityModule.COOLDOWN_FACTOR = e -> Math.max(0.3, 1 - value(e, "cooldown_reduction"));
        dk.ondskabensherre.eventyr.ability.AbilityModule.ECHO_CHANCE = e -> value(e, "echo");
        CommandHub.register(Commands.literal("artifacts")
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) open(p);
                    return 1;
                })
                .then(Commands.literal("give").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player p) {
                                for (String id : drops.pool()) p.getInventory().addItem(ItemModule.get().create(id, 1))
                                        .values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
                            }
                            return 1;
                        })), "Your artifact slots (also: right-click an artifact to put it on)");
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        if (specials != null) specials.stop();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu) p.closeInventory();
            savePlayer(p);
            clearModifiers(p);
        }
        dk.ondskabensherre.eventyr.ability.AbilityModule.COOLDOWN_FACTOR = null;
        dk.ondskabensherre.eventyr.ability.AbilityModule.ECHO_CHANCE = null;
        instance = null;
    }

    @Override
    public void reload() {
        load();
    }

    private void load() {
        Path f = Eventyr.get().contentDir().resolve("artifacts.json");
        try {
            cfg = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "artifacts.json could not be read; artifacts use defaults", e);
            cfg = new JsonObject();
        }
        slotOf.clear();
        specialsOf.clear();
        sets.clear();
        if (cfg.has("artifacts")) {
            for (JsonElement e : cfg.getAsJsonArray("artifacts")) {
                JsonObject o = e.getAsJsonObject();
                String id = o.get("item").getAsString();
                if (o.has("slot")) slotOf.put(id, o.get("slot").getAsString());
                if (o.has("special")) specialsOf.put(id, o.getAsJsonObject("special"));
            }
        }
        if (cfg.has("sets")) for (JsonElement e : cfg.getAsJsonArray("sets")) sets.add(e.getAsJsonObject());
    }

    double num(String path, double fallback) {
        JsonElement e = cfg;
        for (String part : path.split("\\.")) {
            if (e == null || !e.isJsonObject()) return fallback;
            e = e.getAsJsonObject().get(part);
        }
        return e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback;
    }

    // ------------------------------------------------------------------ storage

    void loadPlayer(Player p) {
        ItemStack[] a = new ItemStack[SLOT.length];
        byte[] raw = p.getPersistentDataContainer().get(STORE, PersistentDataType.BYTE_ARRAY);
        if (raw != null) {
            try {
                ItemStack[] got = ItemStack.deserializeItemsFromBytes(raw);
                for (int i = 0; i < Math.min(a.length, got.length); i++) {
                    ItemStack s = got[i];
                    a[i] = s == null || s.isEmpty() ? null : ItemModule.get().refresh(s);
                }
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().log(Level.WARNING, "Could not read artifacts of " + p.getName(), e);
            }
        }
        worn.put(p.getUniqueId(), a);
        recompute(p);
    }

    void savePlayer(Player p) {
        ItemStack[] a = worn.get(p.getUniqueId());
        if (a == null) return;
        ItemStack[] out = new ItemStack[a.length];
        for (int i = 0; i < a.length; i++) out[i] = a[i] == null ? ItemStack.empty() : a[i];
        p.getPersistentDataContainer().set(STORE, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(out));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        loadPlayer(e.getPlayer());
    }

    static final NamespacedKey TOLD = Keys.key("artifact_hint");

    /** The first artifact a player picks up explains where the nine slots are (once per player). */
    @EventHandler(ignoreCancelled = true)
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !isArtifact(e.getItem().getItemStack())) return;
        if (p.getPersistentDataContainer().has(TOLD)) return;
        p.getPersistentDataContainer().set(TOLD, PersistentDataType.BYTE, (byte) 1);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.ArtifactModule").runTaskLater(Eventyr.get(), () -> {
            p.sendMessage(Component.text("✦ You found an artifact! ", NamedTextColor.GOLD)
                    .append(Component.text("Right-click it to wear it. You have 9 artifact slots: open them with ", NamedTextColor.GRAY))
                    .append(Component.text("/artifacts", NamedTextColor.YELLOW)
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/artifacts")))
                    .append(Component.text(" or by clicking the empty crafting result slot in your inventory (E).", NamedTextColor.GRAY)));
            p.playSound(p.getLocation(), Sound.UI_TOAST_IN, 0.8f, 1.2f);
        }, 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        savePlayer(e.getPlayer());
        clearModifiers(e.getPlayer());
        worn.remove(e.getPlayer().getUniqueId());
        active.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ stats

    /** stat key -> attribute and operation. ADD_SCALAR values are fractions (0.1 = +10%). */
    private static final Map<String, Object[]> ATTR = new LinkedHashMap<>();
    static {
        ATTR.put("armor", new Object[]{Attribute.ARMOR, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("toughness", new Object[]{Attribute.ARMOR_TOUGHNESS, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("knockback_resistance", new Object[]{Attribute.KNOCKBACK_RESISTANCE, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("max_health", new Object[]{Attribute.MAX_HEALTH, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("move_speed", new Object[]{Attribute.MOVEMENT_SPEED, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("attack_damage", new Object[]{Attribute.ATTACK_DAMAGE, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("attack_speed", new Object[]{Attribute.ATTACK_SPEED, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("luck", new Object[]{Attribute.LUCK, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("step_height", new Object[]{Attribute.STEP_HEIGHT, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("jump", new Object[]{Attribute.JUMP_STRENGTH, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("safe_fall", new Object[]{Attribute.SAFE_FALL_DISTANCE, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("fall_damage", new Object[]{Attribute.FALL_DAMAGE_MULTIPLIER, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("mining_speed", new Object[]{Attribute.BLOCK_BREAK_SPEED, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("scale", new Object[]{Attribute.SCALE, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("gravity", new Object[]{Attribute.GRAVITY, AttributeModifier.Operation.ADD_SCALAR});
        ATTR.put("oxygen", new Object[]{Attribute.OXYGEN_BONUS, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("swim", new Object[]{Attribute.WATER_MOVEMENT_EFFICIENCY, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("reach", new Object[]{Attribute.BLOCK_INTERACTION_RANGE, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("reach_entity", new Object[]{Attribute.ENTITY_INTERACTION_RANGE, AttributeModifier.Operation.ADD_NUMBER});
        ATTR.put("burning", new Object[]{Attribute.BURNING_TIME, AttributeModifier.Operation.ADD_SCALAR});
    }

    static double levelMult(int level) {
        return 1 + 0.3 * (level - 1);
    }

    /** Recomputes the summed values (stats, specials, set bonuses) and applies the attribute modifiers. */
    void recompute(Player p) {
        Map<String, Double> sum = new HashMap<>();
        ItemStack[] a = worn.getOrDefault(p.getUniqueId(), new ItemStack[0]);
        List<String> ids = new ArrayList<>();
        for (ItemStack s : a) {
            ItemDef d = ItemModule.defOf(s);
            if (d == null) continue;
            if (dk.ondskabensherre.eventyr.mythic.WatcherRewards.unique(d.id)
                    && !dk.ondskabensherre.eventyr.mythic.WatcherRewards.valid(p,s)) continue;
            ids.add(d.id);
            double m = levelMult(level(s));
            if (d.stats != null) {
                for (Map.Entry<String, Double> st : d.stats.entrySet()) {
                    if (st.getKey().equals("durability")) continue;
                    sum.merge(st.getKey(), st.getValue() * m, Double::sum);
                }
            }
            JsonObject sp = specialsOf.get(d.id);
            if (sp != null) addAll(sum, sp, m, level(s));
        }
        for (JsonObject set : sets) {
            int have = 0;
            for (JsonElement group : set.getAsJsonArray("pieces")) {
                for (JsonElement id : group.getAsJsonArray()) if (ids.contains(id.getAsString())) { have++; break; }
            }
            if (have >= set.get("need").getAsInt()) {
                addAll(sum, set.getAsJsonObject("bonus"), 1, 1);
                sum.merge("set:" + set.get("id").getAsString(), 1.0, Double::sum);
            }
        }
        if (sum.containsKey("reach")) sum.put("reach_entity", sum.get("reach"));
        active.put(p.getUniqueId(), sum);
        applyModifiers(p, sum);
    }

    private static void addAll(Map<String, Double> sum, JsonObject o, double mult, int level) {
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isNumber()) continue;
            String k = e.getKey();
            double v = e.getValue().getAsDouble();
            // counts grow by level steps (an extra jump at level 3 and 5), cooldown-like values shrink, the rest scale
            if (k.equals("multi_jump")) v += (level >= 3 ? 1 : 0) + (level >= 5 ? 1 : 0);
            else if (k.endsWith("_cooldown") || k.endsWith("_interval")) v *= Math.max(0.4, 1 - 0.12 * (level - 1));
            else v *= mult;
            if (k.endsWith("_cooldown") || k.endsWith("_interval")) sum.merge(k, v, (x, y) -> Math.min(x, y));
            else sum.merge(k, v, Double::sum);
        }
    }

    private void applyModifiers(Player p, Map<String, Double> sum) {
        double hpBefore = p.getHealth();
        for (Map.Entry<String, Object[]> e : ATTR.entrySet()) {
            AttributeInstance inst = p.getAttribute((Attribute) e.getValue()[0]);
            if (inst == null) continue;
            NamespacedKey key = Keys.key("artifact_" + e.getKey());
            inst.removeModifier(key);
            double v = sum.getOrDefault(e.getKey(), 0.0);
            if (e.getKey().equals("knockback_resistance")) v = Math.min(1, v);
            if (Math.abs(v) > 1e-6) inst.addTransientModifier(new AttributeModifier(key, v, (AttributeModifier.Operation) e.getValue()[1]));
        }
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null && hpBefore > hp.getValue()) p.setHealth(Math.max(1, hp.getValue()));
    }

    void clearModifiers(Player p) {
        for (Map.Entry<String, Object[]> e : ATTR.entrySet()) {
            AttributeInstance inst = p.getAttribute((Attribute) e.getValue()[0]);
            if (inst != null) inst.removeModifier(Keys.key("artifact_" + e.getKey()));
        }
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!worn.containsKey(p.getUniqueId())) loadPlayer(p);
            else recompute(p);
        }
    }

    // ------------------------------------------------------------------ equipping

    /** Puts {@code item} into a free matching slot; returns false if all matching slots are taken. */
    boolean equip(Player p, ItemStack item) {
        if (dk.ondskabensherre.eventyr.mythic.WatcherRewards.unique(ItemModule.idOf(item))
                && !dk.ondskabensherre.eventyr.mythic.WatcherRewards.valid(p,item)) return false;
        ItemDef d = ItemModule.defOf(item);
        if (d == null) return false;
        String type = slotFor(d);
        ItemStack[] a = worn.computeIfAbsent(p.getUniqueId(), k -> new ItemStack[SLOT.length]);
        for (int i = 0; i < a.length; i++) {
            if (!SLOT[i].equals(type) || a[i] != null) continue;
            ItemStack one = item.asOne();
            if (num("artifacts_lock_seconds." + d.id, -1) > 0) {
                one.editPersistentDataContainer(pdc -> pdc.set(WORN_AT, PersistentDataType.LONG, System.currentTimeMillis()));
            }
            a[i] = one;
            savePlayer(p);
            recompute(p);
            p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_GOLD, 0.9f, 1.3f);
            p.sendActionBar(Component.text(d.name + " is on (" + LABEL[i] + " slot).", NamedTextColor.GOLD));
            return true;
        }
        return false;
    }

    /** Seconds left before a locked artifact (cursed) can come off; 0 = free. */
    long lockLeft(ItemStack s) {
        ItemDef d = ItemModule.defOf(s);
        if (d == null) return 0;
        double lock = num("artifacts_lock_seconds." + d.id, -1);
        Long at = s.getPersistentDataContainer().get(WORN_AT, PersistentDataType.LONG);
        if (lock <= 0 || at == null) return 0;
        return Math.max(0, (long) lock - (System.currentTimeMillis() - at) / 1000);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isArtifact(hand)) return;
        ItemDef d = ItemModule.defOf(hand);
        if (d.abilities != null && d.abilities.stream().anyMatch(r -> "right_click".equals(r.trigger))) return;
        e.setCancelled(true);
        if (equip(p, hand)) {
            hand.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(hand.getAmount() <= 0 ? null : hand);
        } else {
            p.sendActionBar(Component.text("Your " + slotFor(d) + " slots are full. Open /artifacts to swap.", NamedTextColor.RED));
        }
    }

    // ------------------------------------------------------------------ menu

    static final class Menu implements InventoryHolder {
        final UUID owner;
        Inventory inv;

        Menu(UUID owner) {
            this.owner = owner;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public void open(Player p) {
        Menu m = new Menu(p.getUniqueId());
        m.inv = Bukkit.createInventory(m, 27, Component.text("Artifacts"));
        draw(p, m.inv);
        p.openInventory(m.inv);
    }

    private void draw(Player p, Inventory inv) {
        ItemStack pane = pane(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        ItemStack[] a = worn.getOrDefault(p.getUniqueId(), new ItemStack[SLOT.length]);
        for (int i = 0; i < SLOT.length; i++) {
            inv.setItem(9 + i, a[i] != null ? a[i] : pane(Material.GRAY_STAINED_GLASS_PANE, "Empty " + LABEL[i] + " slot",
                    List.of("Click an artifact in your inventory", "to put it here.")));
        }
        List<String> info = new ArrayList<>();
        Map<String, Double> sum = active.getOrDefault(p.getUniqueId(), Map.of());
        for (JsonObject set : sets) {
            boolean on = sum.containsKey("set:" + set.get("id").getAsString());
            info.add((on ? "✔ " : "· ") + set.get("name").getAsString() + ": " + set.get("text").getAsString());
        }
        info.add("");
        info.add("Two of the same artifact in a crafting grid");
        info.add("merge into a stronger one (max level " + MAX_LEVEL + ").");
        inv.setItem(22, pane(Material.KNOWLEDGE_BOOK, "Artifact sets", info));
        inv.setItem(4, pane(Material.NETHER_STAR, "Click an artifact to put it on or take it off", List.of(
                "Everything you wear stacks.", "Right-click an artifact in your hand to put it on fast.")));
    }

    private static ItemStack pane(Material m, String name, List<String> lore) {
        ItemStack s = new ItemStack(m);
        s.editMeta(meta -> {
            meta.displayName(Component.text(name, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (String x : lore) l.add(Component.text(x, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
        });
        return s;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.getUniqueId().equals(m.owner)) return;
        ItemStack[] a = worn.computeIfAbsent(p.getUniqueId(), k -> new ItemStack[SLOT.length]);
        int raw = e.getRawSlot();
        if (raw >= 9 && raw < 9 + SLOT.length) {               // take off
            int i = raw - 9;
            if (a[i] == null) return;
            long left = lockLeft(a[i]);
            if (left > 0) {
                p.sendActionBar(Component.text("It won't let go. " + left + " s left.", NamedTextColor.DARK_RED));
                return;
            }
            ItemStack off = a[i];
            off.editPersistentDataContainer(pdc -> pdc.remove(WORN_AT));
            a[i] = null;
            p.getInventory().addItem(off).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
            p.playSound(p.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 1.1f);
        } else if (raw >= e.getView().getTopInventory().getSize()) {   // put on from the player's inventory
            ItemStack cur = e.getCurrentItem();
            if (!isArtifact(cur)) return;
            if (equip(p, cur)) {
                cur.setAmount(cur.getAmount() - 1);
                e.setCurrentItem(cur.getAmount() <= 0 ? null : cur);
            } else {
                p.sendActionBar(Component.text("That slot type is full: take one off first.", NamedTextColor.RED));
            }
        } else {
            return;
        }
        savePlayer(p);
        recompute(p);
        draw(p, e.getView().getTopInventory());
    }

    /** Clicking the empty crafting result in the E inventory (nothing on the cursor) opens the artifact slots. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryShortcut(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getType() != InventoryType.CRAFTING) return;
        if (e.getRawSlot() != 0 || !(e.getWhoClicked() instanceof Player p)) return;
        ItemStack cur = e.getCurrentItem();
        if ((cur != null && !cur.isEmpty()) || !e.getCursor().isEmpty()) return;
        e.setCancelled(true);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.artifact.ArtifactModule").runTask(Eventyr.get(), () -> open(p));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof Menu) e.setCancelled(true);
    }

    /** Puts the artifact's level into its name and lore (called when made, merged or equipped). */
    static void decorate(ItemStack s) {
        int lvl = level(s);
        if (lvl <= 1) return;
        s.editMeta(meta -> {
            List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
            lore.removeIf(c -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c).startsWith("Artifact level"));
            lore.add(0, Component.text("Artifact level " + lvl + " · " + Math.round(levelMult(lvl) * 100) + "% power", TextColor.color(0xFFD34D))
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
        });
    }

    static boolean isOwner(HumanEntity h, Menu m) {
        return h.getUniqueId().equals(m.owner);
    }
}
