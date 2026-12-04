package dk.ondskabensherre.eventyr.eshop;

import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemEnchantments;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * /eshop, the Emerald Shop (task 79). Sells content/eshop.json for emeralds and emerald blocks carried in the main
 * inventory (1 block = 9; ender chest, backpacks and the satchel never count) and gives exact change.
 *
 * <p>Every purchase runs inside one server tick: snapshot the 36 storage slots, plan payment and change with
 * {@link EmeraldPayment}, simulate the delivery into that planned inventory, check the live inventory still equals
 * the snapshot, journal the caps, queue anything that did not fit through the crate-claim queue, then write the whole
 * planned inventory at once. Nothing is taken unless everything can be delivered. Every sale goes to
 * plugins/Eventyr/eshop.log.
 */
public final class EshopModule implements Module, Listener {

    static final String FILE = "eshop.json";
    static final Set<String> CATEGORY_IDS = Set.of("vehicles", "books", "fun", "utility", "materials", "artifacts", "tools",
            "building", "consumables", "cosmetics", "crates", "exclusives", "peak");
    private static final Set<String> PEAK_ITEMS = Set.of("verdant_quarry_grips", "horizon_marksman_visor",
            "bastion_emerald_cinch", "hunters_verdict_ring", "sovereign_shoal_lens", "emerald_crowncleaver");
    private static final Set<String> PEAK_RODS = Set.of("emerald_tideking", "leviathan_treasury",
            "sovereign_triplicate", "worldtide_sceptre");
    private static final Set<String> BANNED_RARITY = Set.of("mythic", "secret", "immortal", "ascended");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private EshopDef def = new EshopDef();
    private final Map<String, EshopDef.Entry> entries = new LinkedHashMap<>();
    private final Map<String, EshopDef.Exclusive> exclusives = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();
    private final Exclusives items = new Exclusives(this);
    private final ShopServices services = new ShopServices(this);
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private final Map<UUID, org.bukkit.Location> trailLast = new HashMap<>();
    private YamlConfiguration state = new YamlConfiguration();
    private File stateFile;
    private Path logFile;
    private boolean writable = true;
    private BukkitTask trailTask;
    private String rotationDay;
    private List<Offer> books = List.of();
    private List<Offer> deals = List.of();

    /** One buyable line as shown in the menu: an entry (or a rotated book) at today's price. */
    record Offer(String key, EshopDef.Entry entry, int price, boolean deal, int cap, boolean lifetime) {
        String capKey() { return deal ? "deal." + key : key; }
    }

    public static EshopModule get() {
        Eventyr e = Eventyr.get();
        return e == null ? null : e.module(EshopModule.class);
    }

    @Override
    public void enable() {
        stateFile = new File(Eventyr.get().getDataFolder(), "eshop-state.yml");
        logFile = Eventyr.get().getDataPath().resolve("eshop.log");
        loadState();
        reload();
        services.enable();
        Bukkit.getPluginManager().registerEvents(items, Eventyr.get());
        trailTask = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.eshop.EshopModule").runTaskTimer(Eventyr.get(), this::trails, 4L, 4L);
        CommandHub.register(Commands.literal("eshop")
                .executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) open(p);
                    return 1;
                })
                .then(Commands.literal("trail").executes(c -> {
                    if (c.getSource().getExecutor() instanceof Player p) toggleTrail(p);
                    return 1;
                }))
                .then(Commands.literal("reload").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(c -> {
                    reload();
                    c.getSource().getSender().sendMessage(Component.text("Emerald Shop reloaded: " + entries.size() + " entries, "
                            + problems.size() + " problems" + (problems.isEmpty() ? "" : " (see console)"), NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("check").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("player", StringArgumentType.word()).executes(c -> {
                            Player t = Bukkit.getPlayerExact(StringArgumentType.getString(c, "player"));
                            if (t != null) c.getSource().getSender().sendMessage(Component.text(t.getName() + ": carries "
                                    + balance(t) + " emeralds, satchel " + satchel(t.getUniqueId()), NamedTextColor.GRAY));
                            return 1;
                        }))),
                "Opens the Emerald Shop: spend emeralds and emerald blocks (/eshop trail toggles the emerald trail)");
    }

    @Override
    public void disable() {
        services.disable();
        if (trailTask != null) trailTask.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof EshopMenu) p.closeInventory();
        }
        saveState();
    }

    @Override
    public void reload() {
        def = loadDef();
        validate();
        TitleModule.register("emerald_patron", "Emerald Patron", "#3DDC84", "Bought at the Emerald Shop (/eshop).");
        rotationDay = null;
    }

    // ------------------------------------------------------------------ content

    /** Reads content/eshop.json, copying the jar's copy over it when missing or when the jar's version is newer. */
    private EshopDef loadDef() {
        Path file = Eventyr.get().contentDir().resolve(FILE);
        try {
            String jar = null;
            try (InputStream in = Eventyr.get().getResource("content/" + FILE)) {
                if (in != null) jar = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            boolean copy = !Files.exists(file);
            if (!copy && jar != null) copy = version(jar) > version(Files.readString(file, StandardCharsets.UTF_8));
            if (copy && jar != null) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, jar, StandardCharsets.UTF_8);
            }
            EshopDef d = Content.parse(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)), EshopDef.class);
            return d == null ? new EshopDef() : d;
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "content/eshop.json could not be loaded; the Emerald Shop keeps its last catalog", e);
            return def;
        }
    }

    private static int version(String json) {
        try {
            return JsonParser.parseString(json).getAsJsonObject().get("version").getAsInt();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Drops every invalid or forbidden line (logged), so a typo can never sell the wrong thing. */
    private void validate() {
        problems.clear();
        entries.clear();
        exclusives.clear();
        if (def.settings == null) def.settings = new EshopDef.Settings();
        if (def.books == null) def.books = new EshopDef.Books();
        if (def.deals == null) def.deals = new EshopDef.Deals();
        if (def.crate == null) def.crate = new EshopDef.Crate();
        for (EshopDef.Exclusive x : def.exclusives) {
            if (x == null || x.id == null || x.name == null || Material.matchMaterial(String.valueOf(x.base)) == null) {
                problems.add("exclusive " + (x == null ? "?" : x.id) + ": id, name and a valid base are required");
                continue;
            }
            exclusives.put(x.id, x);
        }
        for (EshopDef.Entry e : def.entries) {
            String why = check(e);
            if (why != null) { problems.add("entry " + (e == null ? "?" : e.id) + ": " + why); continue; }
            entries.put(e.id, e);
        }
        if (def.books.prices == null || def.books.prices.size() < 5) problems.add("books.prices needs 5 levels");
        int w = 0;
        for (EshopDef.Prize z : def.crate.odds) {
            if (z.weight <= 0 || z.amount < 1 || forbidden(z.item, false) != null
                    || PEAK_ITEMS.contains(z.item.replace("eventyr:","")) || z.item.startsWith("fishing:rod_")) problems.add("crate prize " + z.item + " is invalid");
            else w += z.weight;
        }
        if (w <= 0) problems.add("crate has no valid prizes");
        for (String p : problems) Eventyr.get().getLogger().warning("Emerald Shop: " + p);
    }

    private String check(EshopDef.Entry e) {
        if (e == null || e.id == null || e.id.isBlank()) return "id missing";
        if (entries.containsKey(e.id)) return "duplicate id";
        if (!CATEGORY_IDS.contains(e.category)) return "unknown category " + e.category;
        if (e.price < 1 || e.price > 100_000) return "price must be 1..100000";
        if (e.amount < 1 || e.amount > 64 * 9) return "amount must be 1..576";
        if (e.daily_cap < 0 || e.lifetime_cap < 0) return "caps cannot be negative";
        if (e.item == null) return "item missing";
        boolean peak = PEAK_ITEMS.contains(e.item.replace("eventyr:",""))
                || e.item.startsWith("fishing:rod_") && PEAK_RODS.contains(e.item.substring(12));
        if (peak != e.category.equals("peak")) return "Peak goods belong only in the Peak Treasury";
        if (e.category.equals("peak") && (e.price < 1000 || e.amount != 1 || e.daily_cap != 1
                || e.lifetime_cap < 1 || e.lifetime_cap > 2 || e.deal)) return "Peak needs full price, one item and strict player caps";
        return forbidden(e.item, e.allow_boss);
    }

    /** Null if {@code ref} may be sold; otherwise why not. The rules of task 79: nothing top-tier or exclusive. */
    String forbidden(String ref, boolean allowBoss) {
        if (ref == null) return "item missing";
        String low = ref.toLowerCase(Locale.ROOT);
        if (low.contains("slapper")) return "The Old Slapper stays an exotic catch";
        if (low.startsWith("fishing:rod_")) {
            var fm = dk.ondskabensherre.eventyr.fishing.FishingModule.get();
            String rid = ref.substring(12);
            var rod = fm == null ? null : fm.data().rod(rid);
            return PEAK_RODS.contains(rid) && rod != null && rod.shop_only ? null : "only Peak Treasury rods are sold";
        }
        if (low.startsWith("exclusive:")) return exclusives.containsKey(ref.substring(10)) ? null : "unknown exclusive";
        if (low.startsWith("title:") || low.startsWith("trail:") || low.equals("crate:emerald")
                || low.startsWith("meal:") || low.startsWith("potion:") || low.startsWith("fishing:bait_")) return null;
        if (low.startsWith("minecraft:")) {
            Material m = Material.matchMaterial(ref);
            if (m == null || !m.isItem()) return "unknown vanilla item";
            if (Set.of(Material.SHULKER_SHELL, Material.SHULKER_BOX, Material.ELYTRA, Material.DRAGON_EGG, Material.DRAGON_HEAD,
                    Material.END_ROD, Material.CHORUS_FRUIT, Material.NETHERITE_INGOT, Material.NETHERITE_SCRAP,
                    Material.ANCIENT_DEBRIS, Material.NETHER_STAR, Material.BEACON, Material.DIAMOND, Material.DIAMOND_BLOCK,
                    Material.HEAVY_CORE, Material.MACE, Material.ENCHANTED_GOLDEN_APPLE).contains(m)) return "vanilla item is end-, boss- or sink-exclusive";
            return null;
        }
        if (!low.startsWith("eventyr:")) return "unknown item reference";
        String id = ref.substring(8);
        Content c = Eventyr.get().content();
        if (c.mythics.containsKey(id)) return "mythics are never sold";
        if (dk.ondskabensherre.eventyr.pantheon.ThorRewards.privateId(id) || dk.ondskabensherre.eventyr.pantheon.GodRewards.privateId(id)) return "Pantheon items are never sold";
        ItemDef d = c.items.get(id);
        MaterialDef md = c.materials.get(id);
        if (d == null && md == null) return "unknown Eventyr id";
        String rarity = d != null ? d.rarity : md.rarity;
        if (BANNED_RARITY.contains(rarity)) return rarity + " items are never sold";
        if ("boss".equals(rarity) && !allowBoss) return "boss items are not for sale";
        if (d != null) {
            if (PEAK_ITEMS.contains(id) && "eshop".equals(d.sourceKind()) && "legendary".equals(d.rarity)
                    && d.rng_only) return null;
            String src = d.source == null ? "" : d.source.toString().toLowerCase(Locale.ROOT);
            String kind = d.sourceKind();
            if (src.contains("colosseum") || src.contains("pantheon") || src.contains("voidspire") || src.contains("end_")
                    || kind.equals("hydra") || kind.equals("watcher") || kind.equals("secret") || kind.equals("crate")
                    || (!allowBoss && (kind.equals("boss") || kind.equals("worldboss") || kind.equals("boss_gear"))))
                return "source " + kind + " is exclusive";
            if (d.tier >= 6 && !allowBoss) return "tier " + d.tier + " is top tier";
        }
        if (md != null && md.tier >= 6) return "tier " + md.tier + " material is top tier";
        return null;
    }

    EshopDef def() { return def; }
    List<String> problems() { return problems; }
    EshopDef.Exclusive exclusive(String id) { return exclusives.get(id); }

    List<EshopDef.Category> categories() {
        List<EshopDef.Category> out = new ArrayList<>();
        for (EshopDef.Category c : def.categories) if (c != null && CATEGORY_IDS.contains(c.id)) out.add(c);
        return out;
    }

    // ------------------------------------------------------------------ days, books and deals

    ZoneId zone() {
        try { return ZoneId.of(def.settings.zone); } catch (RuntimeException e) { return ZoneId.systemDefault(); }
    }

    String today() {
        return LocalDate.now(zone()).toString();
    }

    /** Milliseconds until the next shop day. */
    long untilTomorrow() {
        ZonedDateTime now = ZonedDateTime.now(zone());
        return java.time.Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay(zone())).toMillis();
    }

    /** Rolls the day's books and deals (the same for everyone) and clears yesterday's caps. */
    private void roll() {
        String day = today();
        if (day.equals(rotationDay)) return;
        rotationDay = day;
        if (!day.equals(state.getString("day"))) {
            state.set("day", day);
            state.set("daily", null);
            saveState();
        }
        Random r = new Random(LocalDate.parse(day).toEpochDay() * 31L + def.version);
        List<Offer> b = new ArrayList<>();
        List<EshopDef.Book> pool = new ArrayList<>(def.books.pool);
        Collections.shuffle(pool, r);
        Set<String> seen = new HashSet<>();
        for (EshopDef.Book bk : pool) {
            if (b.size() >= def.books.per_day) break;
            Enchantment en = enchantment(bk.enchant);
            if (en == null || !seen.add(bk.enchant)) continue;
            int max = Math.max(1, Math.min(Math.min(bk.max, en.getMaxLevel()), 5));
            int level = 1 + r.nextInt(max);
            int price = bk.price > 0 ? bk.price : def.books.prices.get(level - 1);
            EshopDef.Entry e = new EshopDef.Entry();
            e.id = "book:" + bk.enchant + ":" + level;
            e.category = "books";
            e.item = e.id;
            e.price = price;
            e.daily_cap = def.books.daily_cap;
            b.add(new Offer(e.id, e, price, false, e.daily_cap, false));
        }
        books = List.copyOf(b);
        List<EshopDef.Entry> eligible = new ArrayList<>();
        for (EshopDef.Entry e : entries.values()) if (e.deal) eligible.add(e);
        Collections.shuffle(eligible, r);
        List<Offer> d = new ArrayList<>();
        for (EshopDef.Entry e : eligible) {
            if (d.size() >= def.deals.count) break;
            int price = Math.max(1, (int) Math.round(e.price * (1 - Math.clamp(def.deals.discount, 0, 0.9))));
            d.add(new Offer(e.id, e, price, true, def.deals.per_player, false));
        }
        deals = List.copyOf(d);
    }

    List<Offer> books() { roll(); return books; }
    List<Offer> deals() { roll(); return deals; }

    List<Offer> offers(String category) {
        roll();
        if ("books".equals(category)) return books;
        List<Offer> out = new ArrayList<>();
        for (EshopDef.Entry e : entries.values()) {
            if (!e.category.equals(category)) continue;
            boolean life = e.lifetime_cap > 0;
            out.add(new Offer(e.id, e, e.price, false, life ? e.lifetime_cap : e.daily_cap, life));
        }
        return out;
    }

    /** The offer as it stands right now (price and day may have changed since a menu was drawn). */
    Offer current(Offer shown) {
        roll();
        if (shown.deal()) {
            for (Offer o : deals) if (o.key().equals(shown.key())) return o;
            return null;
        }
        if (shown.key().startsWith("book:")) {
            for (Offer o : books) if (o.key().equals(shown.key())) return o;
            return null;
        }
        EshopDef.Entry e = entries.get(shown.key());
        if (e == null) return null;
        boolean life = e.lifetime_cap > 0;
        return new Offer(e.id, e, e.price, false, life ? e.lifetime_cap : e.daily_cap, life);
    }

    static Enchantment enchantment(String id) {
        try {
            return id == null ? null : RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(Key.key(id));
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ goods

    /** What one purchase delivers (fresh stacks), or null if it cannot be built now. Crate offers roll here. */
    List<ItemStack> goods(EshopDef.Entry e, String[] rolled) {
        if (e.item.equals("crate:emerald")) {
            EshopDef.Prize z = rollPrize();
            if (z == null) return null;
            if (rolled != null) rolled[0] = z.amount + "x " + z.item;
            return build(z.item, z.amount);
        }
        if (e.item.startsWith("title:") || e.item.startsWith("trail:")) return List.of();
        return build(e.item, e.amount);
    }

    private EshopDef.Prize rollPrize() {
        List<EshopDef.Prize> ok = new ArrayList<>();
        int total = 0;
        for (EshopDef.Prize z : def.crate.odds) {
            if (z.weight > 0 && z.amount >= 1 && forbidden(z.item, false) == null) { ok.add(z); total += z.weight; }
        }
        if (total <= 0) return null;
        int roll = java.util.concurrent.ThreadLocalRandom.current().nextInt(total);
        for (EshopDef.Prize z : ok) {
            roll -= z.weight;
            if (roll < 0) return z;
        }
        return null;
    }

    /** Builds {@code amount} of {@code ref}, split into legal stacks; null if anything cannot be built. */
    List<ItemStack> build(String ref, int amount) {
        ItemStack one;
        if (ref.startsWith("book:")) {
            String[] p = ref.split(":");
            Enchantment en = p.length == 4 ? enchantment(p[1] + ":" + p[2]) : null;
            if (en == null) return null;
            one = ItemStack.of(Material.ENCHANTED_BOOK);
            one.setData(DataComponentTypes.STORED_ENCHANTMENTS, ItemEnchantments.itemEnchantments()
                    .add(en, Math.max(1, Integer.parseInt(p[3]))).build());
        } else if (ref.startsWith("exclusive:")) {
            one = Exclusives.create(exclusives.get(ref.substring(10)), 1);
        } else if (ref.startsWith("meal:")) {
            one = dk.ondskabensherre.eventyr.cooking.CookingModule.meal(ref.substring(5), 1);
        } else if (ref.startsWith("potion:")) {
            PotionType t;
            try { t = PotionType.valueOf(ref.substring(7).toUpperCase(Locale.ROOT)); } catch (RuntimeException ex) { return null; }
            one = ItemStack.of(Material.POTION);
            one.editMeta(PotionMeta.class, m -> m.setBasePotionType(t));
        } else if (ref.startsWith("fishing:")) {
            var fm = dk.ondskabensherre.eventyr.fishing.FishingModule.get();
            one = fm == null ? null : dk.ondskabensherre.eventyr.fishing.FishItems.resolve(fm.data(), ref, 1);
        } else {
            ItemModule im = ItemModule.get();
            one = im == null ? null : im.resolve(ref, 1);
        }
        if (one == null || one.getType().isAir()) return null;
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, one.getMaxStackSize());
        for (int left = amount; left > 0; ) {
            int n = Math.min(left, max);
            ItemStack s = one.clone();
            s.setAmount(n);
            out.add(s);
            left -= n;
        }
        return out;
    }

    /** A picture of an offer for the menu (crates and unlocks get their own). */
    ItemStack icon(EshopDef.Entry e) {
        if (e.item.equals("crate:emerald")) return ItemStack.of(Material.CHEST);
        if (e.item.startsWith("title:")) return ItemStack.of(Material.NAME_TAG);
        if (e.item.startsWith("trail:")) return ItemStack.of(Material.LIME_DYE);
        List<ItemStack> g = build(e.item, 1);
        if (g == null || g.isEmpty()) return null;
        ItemStack s = g.getFirst();
        s.setAmount(Math.min(Math.max(1, e.amount), s.getMaxStackSize()));
        return s;
    }

    // ------------------------------------------------------------------ caps and state

    private void loadState() {
        try {
            state = new YamlConfiguration();
            if (stateFile.exists()) state.load(stateFile);
            writable = true;
        } catch (Exception e) {
            writable = false;
            Eventyr.get().getLogger().log(Level.SEVERE, "eshop-state.yml is unreadable; the Emerald Shop will not sell until it is fixed", e);
        }
    }

    private boolean saveState() {
        if (!writable) return false;
        try {
            state.save(stateFile);
            return true;
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Could not save eshop-state.yml", e);
            return false;
        }
    }

    private static String path(String key) {
        return key.replace('.', '_').replace(':', '_');
    }

    int bought(UUID p, Offer o) {
        return o.lifetime() ? state.getInt("life." + p + "." + path(o.capKey()))
                : state.getInt("daily." + p + "." + path(o.capKey()));
    }

    /** How many more the player may buy today (or ever); Integer.MAX_VALUE without a cap. */
    int left(UUID p, Offer o) {
        if (ShopServices.managed(o.entry().item)) return services.left(p, o);
        int left = o.cap() <= 0 ? Integer.MAX_VALUE : o.cap() - bought(p, o);
        if (o.entry().category.equals("peak") && o.lifetime() && o.entry().daily_cap>0)
            left=Math.min(left,o.entry().daily_cap-state.getInt("daily."+p+"."+path(o.capKey())));
        if (o.deal()) { // the deal shares the entry's own cap too
            Offer base = current(new Offer(o.key(), o.entry(), o.entry().price, false, 0, false));
            if (base != null && base.cap() > 0) left = Math.min(left, base.cap() - bought(p, base));
        }
        return Math.max(0, left);
    }

    private void count(UUID p, Offer o, int delta) {
        String k = (o.lifetime() ? "life." : "daily.") + p + "." + path(o.capKey());
        state.set(k, Math.max(0, state.getInt(k) + delta));
        if (o.entry().category.equals("peak") && o.lifetime()) {
            String daily="daily."+p+"."+path(o.capKey());
            state.set(daily,Math.max(0,state.getInt(daily)+delta));
        }
        if (o.deal()) {
            Offer base = current(new Offer(o.key(), o.entry(), o.entry().price, false, 0, false));
            if (base != null && base.cap() > 0) {
                String b = (base.lifetime() ? "life." : "daily.") + p + "." + path(base.capKey());
                state.set(b, Math.max(0, state.getInt(b) + delta));
            }
        }
    }

    long satchel(UUID p) {
        return state.getLong("satchel." + p);
    }

    boolean trailUnlocked(UUID p) {
        return state.getBoolean("trail." + p);
    }

    /** Already owns an unlock (title or trail), so buying it again would waste emeralds. */
    boolean owned(Player p, EshopDef.Entry e) {
        if (e.item.startsWith("title:")) return TitleModule.has(p, e.item.substring(6));
        if (e.item.startsWith("trail:")) return trailUnlocked(p.getUniqueId());
        return false;
    }

    // ------------------------------------------------------------------ money

    static boolean currency(ItemStack s) {
        if (s == null) return false;
        Material t = s.getType();
        return (t == Material.EMERALD || t == Material.EMERALD_BLOCK) && s.isSimilar(ItemStack.of(t));
    }

    static EmeraldPayment.Slot[] classify(ItemStack[] inv) {
        EmeraldPayment.Slot[] out = new EmeraldPayment.Slot[inv.length];
        for (int i = 0; i < inv.length; i++) {
            ItemStack s = inv[i];
            if (s == null || s.getType().isAir()) out[i] = new EmeraldPayment.Slot(EmeraldPayment.Kind.EMPTY, 0);
            else if (currency(s) && s.getAmount() <= 64)
                out[i] = new EmeraldPayment.Slot(s.getType() == Material.EMERALD ? EmeraldPayment.Kind.EMERALD : EmeraldPayment.Kind.BLOCK, s.getAmount());
            else out[i] = new EmeraldPayment.Slot(EmeraldPayment.Kind.OTHER, Math.max(1, Math.min(64, s.getAmount())));
        }
        return out;
    }

    static int balance(Player p) {
        return EmeraldPayment.balance(classify(p.getInventory().getStorageContents()));
    }

    /** The original inventory with the planner's currency slots written in; other slots are untouched clones. */
    static ItemStack[] applyPlan(ItemStack[] orig, EmeraldPayment.Slot[] before, EmeraldPayment.Slot[] plan) {
        ItemStack[] out = new ItemStack[orig.length];
        for (int i = 0; i < orig.length; i++) {
            if (before[i].kind() == EmeraldPayment.Kind.OTHER) { out[i] = orig[i] == null ? null : orig[i].clone(); continue; }
            EmeraldPayment.Slot s = plan[i];
            out[i] = switch (s.kind()) {
                case EMERALD -> ItemStack.of(Material.EMERALD, s.amount());
                case BLOCK -> ItemStack.of(Material.EMERALD_BLOCK, s.amount());
                default -> null;
            };
        }
        return out;
    }

    /** Puts {@code goods} into {@code inv} (merging first, then empty slots); returns what did not fit. */
    static List<ItemStack> fit(ItemStack[] inv, List<ItemStack> goods) {
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack g0 : goods) {
            ItemStack g = g0.clone();
            for (int i = 0; i < inv.length && g.getAmount() > 0; i++) {
                ItemStack s = inv[i];
                if (s == null || !s.isSimilar(g)) continue;
                int room = s.getMaxStackSize() - s.getAmount();
                if (room <= 0) continue;
                int n = Math.min(room, g.getAmount());
                s.setAmount(s.getAmount() + n);
                g.setAmount(g.getAmount() - n);
            }
            for (int i = 0; i < inv.length && g.getAmount() > 0; i++) {
                if (inv[i] != null && !inv[i].getType().isAir()) continue;
                ItemStack put = g.clone();
                put.setAmount(Math.min(g.getAmount(), g.getMaxStackSize()));
                inv[i] = put;
                g.setAmount(g.getAmount() - put.getAmount());
            }
            if (g.getAmount() > 0) left.add(g);
        }
        return left;
    }

    private static boolean same(ItemStack[] a, ItemStack[] b) {
        if (a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            ItemStack x = a[i] == null || a[i].getType().isAir() ? null : a[i];
            ItemStack y = b[i] == null || b[i].getType().isAir() ? null : b[i];
            if (!Objects.equals(x, y)) return false;
        }
        return true;
    }

    /** False (and a message) when a shop click arrives faster than settings.click_ms after the last one. */
    boolean debounce(Player p) {
        long now = System.currentTimeMillis();
        Long last = lastClick.put(p.getUniqueId(), now);
        return last == null || now - last >= Math.max(50, def.settings.click_ms);
    }

    enum Result { OK, OFFLINE, GONE, PRICE_CHANGED, CAP, OWNED, FUNDS, CHANGE_ROOM, NO_ROOM, CHANGED, STORAGE, RECOVERY }

    /**
     * Buys {@code shown} for {@code p}, all or nothing, within this tick. {@code expectPrice} is the price the player
     * saw; if the day rolled over and the price changed, nothing happens.
     */
    Result buy(Player p, Offer shown, int expectPrice) {
        if (!p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return Result.OFFLINE;
        if (!writable) return Result.STORAGE;
        Offer o = current(shown);
        if (o == null) return Result.GONE;
        if (o.price() != expectPrice) return Result.PRICE_CHANGED;
        if (ShopServices.managed(o.entry().item)) return services.buy(p, o);
        UUID id = p.getUniqueId();
        if (left(id, o) <= 0) return Result.CAP;
        if (owned(p, o.entry())) return Result.OWNED;

        ItemStack[] snapshot = p.getInventory().getStorageContents();
        EmeraldPayment.Slot[] before = classify(snapshot);
        int had = EmeraldPayment.balance(before);
        if (had < o.price()) return Result.FUNDS;
        EmeraldPayment.Slot[] plan = EmeraldPayment.plan(before, o.price());
        if (plan == null) return Result.CHANGE_ROOM;

        String[] rolled = {null};
        List<ItemStack> goods = goods(o.entry(), rolled);
        if (goods == null) return Result.GONE;
        ItemStack[] after = applyPlan(snapshot, before, plan);
        List<ItemStack> overflow = fit(after, goods);
        if (!overflow.isEmpty() && Eventyr.get().module(CrateModule.class) == null) return Result.NO_ROOM;

        // the live inventory must still be exactly what was planned against
        if (!same(snapshot, p.getInventory().getStorageContents())) return Result.CHANGED;

        count(id, o, 1);
        if (!saveState()) { count(id, o, -1); return Result.STORAGE; }
        if (!overflow.isEmpty() && !CrateModule.queueItems(id, overflow)) {
            count(id, o, -1);
            saveState();
            return Result.NO_ROOM;
        }
        p.getInventory().setStorageContents(after);
        unlock(p, o.entry());
        dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "shop", o.price());
        int paidE = 0, paidB = 0, change = 0;
        for (int i = 0; i < before.length; i++) {
            if (before[i].kind() == EmeraldPayment.Kind.OTHER) continue;
            int bE = before[i].kind() == EmeraldPayment.Kind.EMERALD ? before[i].amount() : 0;
            int aE = plan[i].kind() == EmeraldPayment.Kind.EMERALD ? plan[i].amount() : 0;
            int bB = before[i].kind() == EmeraldPayment.Kind.BLOCK ? before[i].amount() : 0;
            int aB = plan[i].kind() == EmeraldPayment.Kind.BLOCK ? plan[i].amount() : 0;
            if (aE > bE) change += aE - bE; else paidE += bE - aE;
            paidB += bB - aB;
        }
        int delivered = 0, crated = 0;
        for (ItemStack g : goods) delivered += g.getAmount();
        for (ItemStack g : overflow) crated += g.getAmount();
        log(p, "BUY " + o.key() + (o.deal() ? " (deal)" : "") + " x" + o.entry().amount + " price=" + o.price()
                + " paid=" + paidE + "e+" + paidB + "b change=" + change + " balance=" + had + "->" + (had - o.price())
                + " delivered=" + (delivered - crated) + " crated=" + crated + (rolled[0] != null ? " rolled=" + rolled[0] : ""));
        try { p.saveData(); } catch (RuntimeException ignored) { }
        if (crated > 0) p.sendMessage(Component.text("Your inventory was full: " + crated
                + " item(s) wait in your crate claims and arrive when you free a slot (/crates claim).", NamedTextColor.YELLOW));
        if (rolled[0] != null && !goods.isEmpty()) p.sendMessage(Component.text("The Emerald Crate gives you ", Exclusives.EMERALD)
                .append(goods.getFirst().effectiveName()).append(Component.text(" x" + delivered, NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.9f, 1.15f);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.5f);
        return Result.OK;
    }

    private void unlock(Player p, EshopDef.Entry e) {
        if (e.item.startsWith("title:")) TitleModule.grant(p, e.item.substring(6));
        if (e.item.startsWith("trail:")) {
            state.set("trail." + p.getUniqueId(), true);
            state.set("trail_on." + p.getUniqueId(), true);
            saveState();
            p.sendMessage(Component.text("Emerald trail unlocked and on. /eshop trail turns it off and on.", Exclusives.EMERALD));
        }
    }

    // ------------------------------------------------------------------ the satchel (emerald-only bank, bound to the player)

    static final long SATCHEL_MAX = 1_000_000L;

    void openSatchel(Player p) {
        new EshopMenu(this, p).satchel();
    }

    /** Moves every plain emerald and emerald block from the inventory into the satchel. */
    boolean deposit(Player p) {
        if (!writable) return false;
        ItemStack[] snapshot = p.getInventory().getStorageContents();
        EmeraldPayment.Slot[] cls = classify(snapshot);
        int value = EmeraldPayment.balance(cls);
        if (value <= 0) return false;
        long have = satchel(p.getUniqueId());
        if (have + value > SATCHEL_MAX) return false;
        ItemStack[] after = snapshot.clone();
        for (int i = 0; i < after.length; i++) if (cls[i].kind() == EmeraldPayment.Kind.EMERALD || cls[i].kind() == EmeraldPayment.Kind.BLOCK) after[i] = null;
        state.set("satchel." + p.getUniqueId(), have + value);
        if (!saveState()) { state.set("satchel." + p.getUniqueId(), have); return false; }
        p.getInventory().setStorageContents(after);
        log(p, "SATCHEL deposit " + value + " -> " + (have + value));
        try { p.saveData(); } catch (RuntimeException ignored) { }
        return true;
    }

    /** Takes {@code emeralds} out as blocks (and loose emeralds for the rest). False if short or no room. */
    boolean withdraw(Player p, int emeralds) {
        if (!writable || emeralds <= 0) return false;
        long have = satchel(p.getUniqueId());
        if (have < emeralds) return false;
        List<ItemStack> out = new ArrayList<>();
        int blocks = emeralds / 9, loose = emeralds % 9;
        while (blocks > 0) { int n = Math.min(64, blocks); out.add(ItemStack.of(Material.EMERALD_BLOCK, n)); blocks -= n; }
        if (loose > 0) out.add(ItemStack.of(Material.EMERALD, loose));
        ItemStack[] snapshot = p.getInventory().getStorageContents();
        ItemStack[] after = new ItemStack[snapshot.length];
        for (int i = 0; i < snapshot.length; i++) after[i] = snapshot[i] == null ? null : snapshot[i].clone();
        if (!fit(after, out).isEmpty()) return false;
        state.set("satchel." + p.getUniqueId(), have - emeralds);
        if (!saveState()) { state.set("satchel." + p.getUniqueId(), have); return false; }
        p.getInventory().setStorageContents(after);
        log(p, "SATCHEL withdraw " + emeralds + " -> " + (have - emeralds));
        try { p.saveData(); } catch (RuntimeException ignored) { }
        return true;
    }

    // ------------------------------------------------------------------ trail

    private void toggleTrail(Player p) {
        UUID id = p.getUniqueId();
        if (!trailUnlocked(id)) {
            p.sendMessage(Component.text("Buy the Emerald Trail in /eshop (Cosmetics) first.", NamedTextColor.RED));
            return;
        }
        boolean on = !state.getBoolean("trail_on." + id);
        state.set("trail_on." + id, on);
        saveState();
        p.sendMessage(Component.text("Emerald trail " + (on ? "on." : "off."), Exclusives.EMERALD));
    }

    private void trails() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!state.getBoolean("trail_on." + id) || p.getGameMode() == GameMode.SPECTATOR
                    || p.hasPotionEffect(PotionEffectType.INVISIBILITY)) continue;
            Location now = p.getLocation();
            Location last = trailLast.put(id, now);
            if (last == null || last.getWorld() != now.getWorld() || last.distanceSquared(now) < 0.01) continue;
            p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, now.clone().add(0, 0.15, 0), 2, 0.2, 0.05, 0.2, 0);
        }
    }

    // ------------------------------------------------------------------ log

    void log(Player p, String what) {
        String line = LocalDateTime.now(zone()).format(STAMP) + " " + p.getName() + " " + p.getUniqueId() + " " + what + System.lineSeparator();
        try {
            Files.writeString(logFile, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("eshop.log: " + line.trim() + " (" + e.getMessage() + ")");
        }
    }

    // ------------------------------------------------------------------ menu plumbing

    void open(Player p) {
        services.recover(p);
        if (!p.isOnline()) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;
        new EshopMenu(this, p).main();
        p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.6f, 1.4f);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof EshopMenu m)) return;
        e.setCancelled(true); // nothing moves while the shop is open, in either inventory
        if (e.getClickedInventory() == e.getView().getTopInventory() && e.getWhoClicked() instanceof Player p && m.viewer() == p)
            m.click(e.getRawSlot());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof EshopMenu) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        lastClick.remove(id);
        trailLast.remove(id);
        items.forget(id);
    }
}
