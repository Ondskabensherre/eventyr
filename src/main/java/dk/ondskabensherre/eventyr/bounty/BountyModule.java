package dk.ondskabensherre.eventyr.bounty;

import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.StringArgumentType;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.bounty.Boards.Board;
import dk.ondskabensherre.eventyr.bounty.BountyState.Bounty;
import dk.ondskabensherre.eventyr.fishing.FishCaughtEvent;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.ore.OreModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * Bounty boards: three personal daily bounties and one shared weekly big bounty, read and turned in at boards in every
 * village (and crafted ones). Progress is counted automatically from what players already do: Eventyr kills (killer
 * and teammates within a few blocks), the fishing minigame, boss kills (everyone near), ores mined by hand (not placed
 * ones, no silk touch), meals cooked and new places found (both read from the stats other modules keep). Turning in pays
 * emeralds, XP, sometimes a loot crate, and bounty reputation; reputation ranks are titles. Dailies refresh at a fixed
 * local hour (content/bounties.json settings.reset_hour), the weekly on settings.weekly_reset_day. A finished bounty
 * that was never turned in is paid at the reset, so nothing is lost. Nothing repeats: at most three dailies, one bonus
 * and one weekly per player.
 */
public final class BountyModule implements Module, Listener {

    static final String ITEM = "bounty_board";
    private static final org.bukkit.NamespacedKey FOUND = Keys.key("structures_found");
    private static final TextColor GOLD = BoardMenu.GOLD;
    private static final int PLACED_MEMORY = 20_000;
    /** Chunk data: "x:y:z" of ores placed there by players. */
    private static final org.bukkit.NamespacedKey PLACED = Keys.key("bounty_placed_ores");

    private BountyConfig cfg = new BountyConfig();
    private Generator gen;
    private Boards boards;
    private BukkitTask task;
    private final Map<UUID, BountyState> cache = new HashMap<>();
    /** Baselines for polled stats: meals cooked and places found when we last looked (online players only). */
    private final Map<UUID, Integer> mealsSeen = new HashMap<>();
    private final Map<UUID, Set<String>> placesSeen = new HashMap<>();
    private final Map<UUID, String> told = new HashMap<>();
    /** Ore blocks placed by players since start (never counted when mined again). */
    private final LinkedHashSet<String> placedOres = new LinkedHashSet<>();

    public static BountyModule get() {
        return Eventyr.get().module(BountyModule.class);
    }

    @Override
    public void enable() {
        boards = new Boards(new File(Eventyr.get().getDataFolder(), "bounty_boards.yml"));
        boards.load();
        rebuild();
        for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) boards.scanChunk(c);
        for (Player p : Bukkit.getOnlinePlayers()) baseline(p);
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.bounty.BountyModule").runTaskTimer(Eventyr.get(), this::poll, 80L, 80L);
        registerCommands();
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof BoardMenu) p.closeInventory();
        }
        if (boards != null) boards.save();
        cache.clear();
    }

    @Override
    public void reload() {
        rebuild();
    }

    private void rebuild() {
        cfg = BountyConfig.load();
        JsonElement fishing = null;
        try {
            var f = Eventyr.get().contentDir().resolve("fishing.json");
            if (java.nio.file.Files.exists(f)) fishing = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(f));
        } catch (Exception e) {
            Eventyr.get().getLogger().warning("Bounties: fishing.json unreadable, fish bounties ask for any fish");
        }
        gen = new Generator(cfg, Eventyr.get().content().raw("mobs"), fishing);
    }

    BountyConfig cfg() {
        return cfg;
    }

    // ------------------------------------------------------------------ time

    private LocalDate today() {
        return LocalDateTime.now().minusHours(cfg.settings.reset_hour).toLocalDate();
    }

    private DayOfWeek resetDay() {
        try {
            return DayOfWeek.valueOf(cfg.settings.weekly_reset_day.toUpperCase());
        } catch (RuntimeException e) {
            return DayOfWeek.MONDAY;
        }
    }

    private String dayKey() {
        return today().toString();
    }

    private String weekKey() {
        return today().with(TemporalAdjusters.previousOrSame(resetDay())).toString();
    }

    Duration untilDaily() {
        return Duration.between(LocalDateTime.now(), today().plusDays(1).atTime(cfg.settings.reset_hour, 0));
    }

    Duration untilWeekly() {
        return Duration.between(LocalDateTime.now(), LocalDate.parse(weekKey()).plusDays(7).atTime(cfg.settings.reset_hour, 0));
    }

    static String duration(Duration d) {
        long m = Math.max(0, d.toMinutes());
        if (m >= 48 * 60) return (m / 1440) + " days " + (m / 60 % 24) + " h";
        if (m >= 60) return (m / 60) + " h " + (m % 60) + " min";
        return m + " min";
    }

    // ------------------------------------------------------------------ state

    /** The player's bounties, rolled over to the current day and week; null before their first board. */
    BountyState state(Player p) {
        BountyState s = cache.get(p.getUniqueId());
        if (s == null) {
            s = BountyState.read(p);
            if (s == null) return null;
            cache.put(p.getUniqueId(), s);
        }
        boolean changed = false;
        String day = dayKey();
        if (!day.equals(s.day)) {
            if (s.day != null) payForgotten(p, s.daily, false);
            s.day = day;
            s.daily = gen.daily(seed(day, p.getUniqueId(), s.region), s.region, cfg.settings.daily_count);
            s.rerolls = 0;
            s.bonus = false;
            changed = true;
        }
        String week = weekKey();
        if (!week.equals(s.week)) {
            if (s.week != null && s.weekly != null) payForgotten(p, List.of(s.weekly), true);
            s.week = week;
            s.weekly = gen.weekly(week.hashCode() * 1_000_003L + 77);
            changed = true;
        }
        if (changed) s.write(p);
        return s;
    }

    private static long seed(String day, UUID player, String region) {
        return day.hashCode() * 1_000_003L ^ player.getMostSignificantBits() ^ (player.getLeastSignificantBits() * 31) ^ (region == null ? 0 : region.hashCode());
    }

    /** Reading a board: starts the player's bounties (first time) and makes this board's land the next day's region. */
    private void visit(Player p, Board b) {
        BountyState s = state(p);
        if (s == null) {
            s = new BountyState();
            s.region = b.biome();
            cache.put(p.getUniqueId(), s);
            s = state(p);
            p.sendMessage(Component.text("✦ Your first bounties! New ones come every day at " + cfg.settings.reset_hour
                    + ":00, drawn for the land of the last board you read.", GOLD));
        } else if (!b.biome().equals(s.region)) {
            s.region = b.biome();
            s.write(p);
        }
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.9f, 1f);
        new BoardMenu(this, p, true).open();
    }

    /** Adds progress to every open bounty of {@code type} that {@code match} accepts. */
    void progress(Player p, String type, Predicate<Bounty> match, int amount) {
        if (amount <= 0 || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        BountyState s = state(p);
        if (s == null) return;
        List<Bounty> all = new ArrayList<>(s.daily);
        if (s.weekly != null) all.add(s.weekly);
        boolean changed = false;
        for (Bounty b : all) {
            if (b.claimed || b.done() || !type.equals(b.type) || !match.test(b)) continue;
            b.have = Math.min(b.need, b.have + amount);
            changed = true;
            if (b.done()) {
                p.sendMessage(Component.text("✦ Bounty done: ", GOLD).append(Component.text(b.label, NamedTextColor.WHITE))
                        .append(Component.text(" Turn it in at a Bounty Board.", NamedTextColor.GRAY)));
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.6f);
            } else {
                p.sendActionBar(Component.text("Bounty: " + b.label + "  ", GOLD).append(BoardMenu.bar(b.have, b.need)));
            }
        }
        if (changed) s.write(p);
    }

    // ------------------------------------------------------------------ rewards

    private static int at(int[] a, int i) {
        return a == null || a.length == 0 ? 0 : a[Math.max(0, Math.min(a.length - 1, i))];
    }

    private static double at(double[] a, int i) {
        return a == null || a.length == 0 ? 0 : a[Math.max(0, Math.min(a.length - 1, i))];
    }

    String rewardText(Bounty b, boolean weekly) {
        BountyConfig.Rewards r = cfg.rewards;
        if (weekly) return r.weekly_emeralds + " emeralds, " + r.weekly_xp + " XP, +" + r.weekly_rep + " reputation and a loot crate";
        int d = b.diff;
        String crate = at(r.crate_chance, d) + at(r.rare_crate_chance, d) > 0 ? ", maybe a loot crate" : "";
        return Math.round(at(r.emeralds, d) * b.mult) + " emeralds, " + Math.round(at(r.xp, d) * b.mult) + " XP, +"
                + Math.round(at(r.rep, d) * b.mult) + " reputation" + crate;
    }

    void claim(BoardMenu menu, int index) {
        Player p = menu.player;
        BountyState s = state(p);
        if (s == null) return;
        Bounty b = index < 0 ? s.weekly : index < s.daily.size() ? s.daily.get(index) : null;
        if (b == null || b.claimed) return;
        if (!b.done()) {
            p.sendActionBar(Component.text("Not finished yet: " + b.have + "/" + b.need, NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.8f);
            return;
        }
        if (!menu.atBoard) {
            p.sendActionBar(Component.text("Turn it in at any Bounty Board (every village has one).", NamedTextColor.YELLOW));
            return;
        }
        b.claimed = true;
        s.write(p);
        pay(p, b, index < 0, false);
        if (index >= 0 && !s.bonus && s.daily.stream().allMatch(x -> x.claimed)) {
            s.bonus = true;
            s.write(p);
            BountyConfig.Rewards r = cfg.rewards;
            give(p, emeralds(r.all_daily_emeralds));
            String crate = ThreadLocalRandom.current().nextDouble() < r.all_daily_crate_chance ? "loot_crate_common" : null;
            if (crate != null) give(p, List.of(ItemModule.get().create(crate, 1)));
            addRep(p, r.all_daily_rep);
            p.sendMessage(Component.text("✦ All of today's bounties done! Bonus: " + r.all_daily_emeralds + " emeralds, +"
                    + r.all_daily_rep + " reputation" + (crate != null ? " and a Common Loot Crate!" : "."), GOLD));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
        }
    }

    /** Pays a finished bounty. {@code late}: paid at the reset because it was never turned in. */
    private void pay(Player p, Bounty b, boolean weekly, boolean late) {
        BountyConfig.Rewards r = cfg.rewards;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        int em, xp, rep;
        String crate = null;
        if (weekly) {
            em = r.weekly_emeralds;
            xp = r.weekly_xp;
            rep = r.weekly_rep;
            crate = rnd.nextDouble() < r.weekly_better_crate_chance ? r.weekly_better_crate : r.weekly_crate;
        } else {
            int d = b.diff;
            em = (int) Math.round(at(r.emeralds, d) * b.mult);
            xp = (int) Math.round(at(r.xp, d) * b.mult);
            rep = (int) Math.round(at(r.rep, d) * b.mult);
            double x = rnd.nextDouble();
            if (x < at(r.rare_crate_chance, d)) crate = "loot_crate_rare";
            else if (x < at(r.rare_crate_chance, d) + at(r.crate_chance, d)) crate = "loot_crate_common";
        }
        give(p, emeralds(em));
        p.giveExp(xp);
        ItemStack box = crate == null ? null : ItemModule.get().create(crate, 1);
        if (box != null) give(p, List.of(box));
        addInt(p, "bounty_done", 1);
        if (weekly) addInt(p, "bounty_weekly_done", 1);
        AdvancementModule.addStat(p, "bounties_done", 1);
        addRep(p, rep);
        Component msg = Component.text(late ? "✦ Paid at the reset for a finished bounty: " : "✦ Bounty turned in: ", GOLD)
                .append(Component.text(b.label, NamedTextColor.WHITE))
                .append(Component.text("  +" + em + " emeralds, +" + xp + " XP, +" + rep + " reputation", NamedTextColor.GREEN));
        if (box != null) msg = msg.append(Component.text(" and a loot crate!", TextColor.color(0xFFD34D)));
        p.sendMessage(msg);
        Location at = p.getLocation().add(0, 1, 0);
        p.playSound(at, Sound.ENTITY_VILLAGER_YES, 0.8f, 1.1f);
        p.playSound(at, weekly ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        p.getWorld().spawnParticle(weekly ? Particle.TOTEM_OF_UNDYING : Particle.HAPPY_VILLAGER, at, weekly ? 60 : 20, 0.5, 0.7, 0.5, weekly ? 0.3 : 0.05);
        if (weekly && !late) {
            Bukkit.broadcast(Component.text("✦ " + p.getName() + " finished the weekly big bounty: ", GOLD)
                    .append(Component.text(b.label, NamedTextColor.WHITE)));
        }
        TitleModule.check(p);
    }

    private void payForgotten(Player p, List<Bounty> list, boolean weekly) {
        for (Bounty b : list) {
            if (b == null || b.claimed || !b.done()) continue;
            b.claimed = true;
            pay(p, b, weekly, true);
        }
    }

    private void addRep(Player p, int n) {
        int before = rep(p);
        addInt(p, "bounty_rep", n);
        BountyConfig.Rank was = rank(before), now = rank(before + n);
        if (now != null && now != was && now.rep > 0) {
            p.showTitle(net.kyori.adventure.title.Title.title(Component.text(now.name, GOLD), Component.text("New bounty rank", NamedTextColor.GRAY)));
            Bukkit.broadcast(Component.text("✦ " + p.getName() + " is now a " + now.name + " of the bounty boards!", GOLD));
        }
    }

    static int rep(Player p) {
        return num(p, "bounty_rep");
    }

    static int num(Player p, String key) {
        return p.getPersistentDataContainer().getOrDefault(Keys.key(key), PersistentDataType.INTEGER, 0);
    }

    private static void addInt(Player p, String key, int n) {
        p.getPersistentDataContainer().set(Keys.key(key), PersistentDataType.INTEGER, num(p, key) + n);
    }

    BountyConfig.Rank rank(int rep) {
        BountyConfig.Rank best = null;
        for (BountyConfig.Rank r : cfg.ranks) if (rep >= r.rep && (best == null || r.rep > best.rep)) best = r;
        return best;
    }

    BountyConfig.Rank nextRank(int rep) {
        BountyConfig.Rank next = null;
        for (BountyConfig.Rank r : cfg.ranks) if (r.rep > rep && (next == null || r.rep < next.rep)) next = r;
        return next;
    }

    private static List<ItemStack> emeralds(int n) {
        List<ItemStack> out = new ArrayList<>();
        int blocks = n / 9, rest = n % 9;
        if (blocks > 0) out.add(new ItemStack(Material.EMERALD_BLOCK, blocks));
        if (rest > 0) out.add(new ItemStack(Material.EMERALD, rest));
        return out;
    }

    private static void give(Player p, List<ItemStack> items) {
        for (ItemStack s : items) {
            if (s == null) continue;
            for (ItemStack left : p.getInventory().addItem(s).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    void reroll(Player p, int i) {
        BountyState s = state(p);
        if (s == null || i >= s.daily.size()) return;
        Bounty b = s.daily.get(i);
        if (b.claimed || b.done()) return;
        if (s.rerolls >= cfg.settings.rerolls_per_day) {
            p.sendActionBar(Component.text("No swaps left today.", NamedTextColor.RED));
            return;
        }
        Bounty fresh = gen.reroll(seed(s.day, p.getUniqueId(), s.region) ^ (0x9E3779B97F4A7C15L * (s.rerolls + 1)), s.region, s.daily);
        if (fresh == null) {
            p.sendActionBar(Component.text("There is nothing else to swap to here.", NamedTextColor.GRAY));
            return;
        }
        s.daily.set(i, fresh);
        s.rerolls++;
        s.write(p);
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.9f, 0.8f);
    }

    // ------------------------------------------------------------------ boards: use, place, protect

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Block clicked = e.getClickedBlock();
        Board b = boards.at(clicked);
        if (b != null) {
            e.setCancelled(true);                            // never edit the sign, never place onto the post
            if (e.getHand() == EquipmentSlot.HAND) visit(e.getPlayer(), b);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || e.useItemInHand() == org.bukkit.event.Event.Result.DENY) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!ITEM.equals(ItemModule.idOf(hand))) return;
        e.setCancelled(true);
        Block target = clicked.getRelative(e.getBlockFace());
        if (!target.getType().isAir() || !target.getRelative(BlockFace.UP).getType().isAir()) {
            p.sendActionBar(Component.text("Needs two free blocks of space.", NamedTextColor.RED));
            return;
        }
        if (!target.getRelative(BlockFace.DOWN).getType().isSolid()) {
            p.sendActionBar(Component.text("Place it on solid ground.", NamedTextColor.RED));
            return;
        }
        if (!dk.ondskabensherre.eventyr.util.Travel.canBuild(p, target, clicked)) {
            p.sendActionBar(Component.text("You cannot build here.", NamedTextColor.RED));
            return;
        }
        boards.create(target.getLocation(), Boards.facing(target.getLocation(), p.getLocation()), false, p.getUniqueId().toString());
        if (p.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
        p.playSound(target.getLocation(), Sound.BLOCK_WOOD_PLACE, 1f, 0.9f);
        p.playSound(target.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
        p.sendMessage(Component.text("Bounty Board placed. Right-click it for bounties; only you can take it down.", GOLD));
    }

    /** HIGHEST: a break another protection refused never takes the board down or drops a free one. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Board b = boards.at(e.getBlock());
        if (b == null) return;
        Player p = e.getPlayer();
        e.setCancelled(true);
        boolean mine = b.owner().equals(p.getUniqueId().toString());
        boolean admin = p.hasPermission("eventyr.admin");   // admins can clear any board (one may spawn by a moved bell)
        if ((b.natural() && !admin) || (!b.natural() && !mine && !admin)) {
            p.sendActionBar(Component.text("This board belongs to the village.", NamedTextColor.GRAY));
            return;
        }
        boards.remove(b);
        Location l = b.loc();
        if (l != null && !b.natural() && p.getGameMode() != GameMode.CREATIVE) {
            ItemStack drop = ItemModule.get().create(ITEM, 1);
            if (drop != null) l.getWorld().dropItemNaturally(l, drop);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(x -> boards.at(x) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(x -> boards.at(x) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPush(BlockPistonExtendEvent e) {
        for (Block x : e.getBlocks()) if (boards.at(x) != null) { e.setCancelled(true); return; }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPull(BlockPistonRetractEvent e) {
        for (Block x : e.getBlocks()) if (boards.at(x) != null) { e.setCancelled(true); return; }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSign(SignChangeEvent e) {
        if (boards.at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        boards.scanChunk(e.getChunk());
    }

    // ------------------------------------------------------------------ menu

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof BoardMenu m) m.click(e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof BoardMenu) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ progress: kills and bosses

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) return;
        LivingEntity le = e.getEntity();
        if (le instanceof Player) return;
        var pdc = le.getPersistentDataContainer();
        if (pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) || pdc.has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY)) {
            for (Player p : near(le, cfg.settings.boss_radius)) progress(p, "boss", b -> true, 1);
            return;
        }
        String mob = MobModule.idOf(le);
        if (mob == null || pdc.has(MobModule.SUMMONED)) return;
        Player killer = le.getKiller();
        if (killer == null) return;                         // died to the world: nobody hunted it
        addInt(killer, "kills_" + mob, 1);                  // per-creature counters for titles (Goblin Bane, ...)
        TitleModule.check(killer);
        Set<Player> credit = new HashSet<>(near(le, cfg.settings.assist_radius));
        credit.add(killer);
        for (Player p : credit) progress(p, "kill", b -> b.target.equals(mob), 1);
    }

    private static List<Player> near(Entity at, double r) {
        List<Player> out = new ArrayList<>();
        for (Entity x : at.getNearbyEntities(r, r, r)) {
            if (x instanceof Player p && p.getGameMode() != GameMode.SPECTATOR && p.getGameMode() != GameMode.CREATIVE) out.add(p);
        }
        return out;
    }

    // ------------------------------------------------------------------ progress: fishing

    @EventHandler(priority = EventPriority.MONITOR)
    public void onFish(FishCaughtEvent e) {
        String sp = e.species();
        if (sp == null) return;                             // sunken treasure
        int rank = Generator.rarityRank(e.rarity());
        progress(e.getPlayer(), "fish", b -> b.target.equals("any") || b.target.equals(sp)
                || (b.target.startsWith("rarity:") && rank >= Generator.rarityRank(b.target.substring(7))), 1);
    }

    // ------------------------------------------------------------------ progress: mining

    private static String blockKey(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    private BountyConfig.Ore oreOf(Material m) {
        OreModule.Ore custom = OreModule.Ore.of(m);
        for (BountyConfig.Ore o : cfg.ores) {
            if (custom != null ? custom.name().equals(o.custom) : o.blocks.contains(m.name())) return o;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceOre(BlockPlaceEvent e) {
        if (oreOf(e.getBlockPlaced().getType()) == null) return;
        Block b = e.getBlockPlaced();
        placedOres.add(blockKey(b));
        if (placedOres.size() > PLACED_MEMORY) placedOres.remove(placedOres.iterator().next());
        // also in the chunk's data, so a restart does not turn a placed ore into a "mined" one
        var pdc = b.getChunk().getPersistentDataContainer();
        List<String> list = new ArrayList<>(pdc.getOrDefault(PLACED, PersistentDataType.LIST.strings(), List.of()));
        String k = b.getX() + ":" + b.getY() + ":" + b.getZ();
        if (!list.contains(k)) list.add(k);
        while (list.size() > 256) list.removeFirst();
        pdc.set(PLACED, PersistentDataType.LIST.strings(), list);
    }

    /** True (and forgotten) if {@code b} is an ore a player placed. */
    private boolean takePlaced(Block b) {
        boolean placed = placedOres.remove(blockKey(b));
        var pdc = b.getChunk().getPersistentDataContainer();
        List<String> list = pdc.get(PLACED, PersistentDataType.LIST.strings());
        if (list == null) return placed;
        List<String> rest = new ArrayList<>(list);
        if (!rest.remove(b.getX() + ":" + b.getY() + ":" + b.getZ())) return placed;
        if (rest.isEmpty()) pdc.remove(PLACED);
        else pdc.set(PLACED, PersistentDataType.LIST.strings(), rest);
        return true;
    }

    /** Custom ores: OreModule cancels their break event (HIGH) and breaks them itself, so they are counted before. */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onMineCustom(BlockBreakEvent e) {
        OreModule.Ore o = OreModule.Ore.of(e.getBlock().getType());
        if (o == null) return;
        Player p = e.getPlayer();
        if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) return;
        if (!OreModule.canMine(ItemModule.defOf(p.getInventory().getItemInMainHand()), o)) return;
        mined(p, e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMineVanilla(BlockBreakEvent e) {
        if (OreModule.Ore.of(e.getBlock().getType()) != null) return;
        Player p = e.getPlayer();
        if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) return;
        if (p.getInventory().getItemInMainHand().containsEnchantment(Enchantment.SILK_TOUCH)) return;
        mined(p, e.getBlock());
    }

    private void mined(Player p, Block b) {
        BountyConfig.Ore o = oreOf(b.getType());
        if (o == null || takePlaced(b)) return;
        addInt(p, "ores_" + o.id, 1);
        progress(p, "mine", x -> x.target.equals(o.id), 1);
    }

    // ------------------------------------------------------------------ progress: polled (meals, places) + resets

    private void baseline(Player p) {
        mealsSeen.put(p.getUniqueId(), AdvancementModule.stat(p, "meals_cooked"));
        placesSeen.put(p.getUniqueId(), places(p));
        told.put(p.getUniqueId(), dayKey());
    }

    private static Set<String> places(Player p) {
        String raw = p.getPersistentDataContainer().get(FOUND, PersistentDataType.STRING);
        Set<String> out = new HashSet<>();
        if (raw != null) for (String s : raw.split(";")) if (!s.isBlank()) out.add(s);
        return out;
    }

    private void poll() {
        String day = dayKey();
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!mealsSeen.containsKey(id)) { baseline(p); continue; }
            int meals = AdvancementModule.stat(p, "meals_cooked");
            int before = mealsSeen.put(id, meals);
            if (meals > before) progress(p, "cook", b -> true, meals - before);
            Set<String> now = places(p);
            Set<String> seen = placesSeen.put(id, now);
            int fresh = 0;
            if (seen != null) for (String k : now) if (!seen.contains(k)) fresh++;
            if (fresh > 0) progress(p, "explore", b -> true, fresh);
            if (!day.equals(told.get(id))) {
                told.put(id, day);
                if (state(p) != null) {
                    p.sendMessage(Component.text("✦ New bounties are up on the Bounty Boards!", GOLD));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.6f, 1.4f);
                }
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        baseline(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        cache.remove(id);
        mealsSeen.remove(id);
        placesSeen.remove(id);
        told.remove(id);
    }

    // ------------------------------------------------------------------ commands

    private void registerCommands() {
        var admin = (java.util.function.Predicate<io.papermc.paper.command.brigadier.CommandSourceStack>) s -> s.getSender().hasPermission("eventyr.admin");
        CommandHub.register(Commands.literal("bounties")
                .executes(ctx -> {
                    if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                    if (state(p) == null) {
                        p.sendMessage(Component.text("Find a Bounty Board (every village has one, next to the bell) to get your first bounties.", GOLD));
                        return 1;
                    }
                    new BoardMenu(this, p, false).open();
                    return 1;
                })
                .then(Commands.literal("place").requires(admin).executes(ctx -> {
                    if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                    Location spot = p.getLocation().getBlock().getLocation();
                    if (!spot.getBlock().getType().isAir() || !spot.getBlock().getRelative(BlockFace.UP).getType().isAir()) {
                        p.sendMessage(Component.text("Stand where there are two free blocks.", NamedTextColor.RED));
                        return 0;
                    }
                    Location look = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(-2));
                    boards.create(spot.clone(), Boards.facing(spot, look), true, "");
                    p.teleport(p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(-1.2)));
                    p.sendMessage(Component.text("Village bounty board placed.", NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("boards").requires(admin).executes(ctx -> {
                    var s = ctx.getSource().getSender();
                    List<Board> list = boards.list();
                    long natural = list.stream().filter(Board::natural).count();
                    s.sendMessage(Component.text(list.size() + " bounty boards (" + natural + " in villages, " + (list.size() - natural) + " crafted).", GOLD));
                    if (s instanceof Player p) {
                        Board best = null;
                        double bd = Double.MAX_VALUE;
                        for (Board b : list) {
                            Location l = b.loc();
                            if (l == null || l.getWorld() != p.getWorld()) continue;
                            double d = l.distanceSquared(p.getLocation());
                            if (d < bd) { bd = d; best = b; }
                        }
                        if (best != null) s.sendMessage(Component.text("Nearest: " + best.x() + " " + best.y() + " " + best.z()
                                + " (" + pretty(best.biome()) + ", " + (int) Math.sqrt(bd) + " blocks)", NamedTextColor.GRAY));
                    }
                    return 1;
                }))
                .then(Commands.literal("finish").requires(admin).executes(ctx -> {
                    if (!(ctx.getSource().getSender() instanceof Player p)) return 0;
                    BountyState s = state(p);
                    if (s == null) return 0;
                    for (Bounty b : s.daily) b.have = b.need;
                    if (s.weekly != null) s.weekly.have = s.weekly.need;
                    s.write(p);
                    p.sendMessage(Component.text("Test: your bounties are marked finished. Turn them in at a board.", NamedTextColor.YELLOW));
                    return 1;
                }))
                .then(Commands.literal("reset").requires(admin)
                        .then(Commands.argument("player", StringArgumentType.word()).executes(ctx -> {
                            Player t = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
                            if (t == null) return 0;
                            t.getPersistentDataContainer().remove(BountyState.KEY);
                            cache.remove(t.getUniqueId());
                            ctx.getSource().getSender().sendMessage(Component.text("Bounties of " + t.getName() + " cleared (reputation kept).", NamedTextColor.YELLOW));
                            return 1;
                        }))), "Your bounties (turn them in at a Bounty Board)");
    }

    /** "minecraft:snowy_plains" -> "Snowy Plains". */
    static String pretty(String biome) {
        if (biome == null) return "";
        String p = biome.substring(biome.indexOf(':') + 1);
        StringBuilder b = new StringBuilder();
        for (String w : p.split("_")) if (!w.isEmpty()) b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        return b.toString().trim();
    }
}
