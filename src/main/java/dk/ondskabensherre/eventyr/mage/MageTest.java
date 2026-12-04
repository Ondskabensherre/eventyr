package dk.ondskabensherre.eventyr.mage;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * /mage test: an unattended check on a sky platform far from spawn (chunk held by a plugin ticket, blocks restored).
 * Site rules, 1500 stock rolls (no mythics, every ware buildable, lucky odds), a spawn with its rig and the one-mage
 * rule, sales from a test wallet (emeralds, blocks, change, sold out, too poor), the dupe guards of the GUI, a kill
 * (0 items, 0 xp, no staff, shop gone), the timed despawn and the angry exit. One "EVENTYR-MAGETEST" line per check
 * plus a summary; warnings/exceptions logged meanwhile count as failures.
 */
final class MageTest {

    private final MageModule mod;
    private final CommandSender sender;
    private final Logger log = Eventyr.get().getLogger();
    private final Deque<IntSupplier> steps = new ArrayDeque<>();
    private final Map<Block, BlockData> restore = new LinkedHashMap<>();
    private final List<String> failures = new ArrayList<>();
    private final List<Chunk> tickets = new ArrayList<>();
    private int checks, warnings, wait;
    private long savedGlobal;
    private Location at;
    private Handler tap;

    MageTest(MageModule mod, CommandSender sender) {
        this.mod = mod;
        this.sender = sender;
    }

    void start() {
        if (mod.config() == null) {
            say("EVENTYR-MAGETEST FAIL content/mage.json not loaded");
            return;
        }
        if (mod.current() != null) mod.end(mod.current(), null, true);
        tap = new Handler() {
            @Override
            public void publish(LogRecord r) {
                String m = r.getMessage() == null ? "" : r.getMessage();
                if (m.startsWith("EVENTYR-MAGETEST")) return;
                if (r.getThrown() != null || r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings++;
                    if (warnings <= 6) failures.add("log: " + m);
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        log.addHandler(tap);
        savedGlobal = mod.nextGlobalForTest();
        World w = Bukkit.getWorlds().getFirst();
        Location sp = w.getSpawnLocation();
        at = new Location(w, sp.getBlockX() + 1200.5, 231, sp.getBlockZ() + 1200.5);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Chunk c = w.getChunkAt((at.getBlockX() >> 4) + dx, (at.getBlockZ() >> 4) + dz);
            c.addPluginChunkTicket(Eventyr.get());
            tickets.add(c);
        }
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
            Block b = w.getBlockAt(at.getBlockX() + x, 230, at.getBlockZ() + z);
            restore.put(b, b.getBlockData());
            b.setType(Material.SMOOTH_STONE, false);
        }
        plan();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mage.MageTest").runTaskTimer(Eventyr.get(), t -> {
            if (wait > 0) {
                wait--;
                return;
            }
            if (steps.isEmpty()) {
                t.cancel();
                finish();
                return;
            }
            try {
                wait = steps.poll().getAsInt();
            } catch (Throwable e) {
                check("step threw " + e, false);
                Eventyr.get().getLogger().log(Level.INFO, "EVENTYR-MAGETEST step failure", e);
            }
        }, 2L, 1L);
    }

    private void plan() {
        MageConfig cfg = mod.config();
        World w = at.getWorld();
        // ---- site rules
        steps.add(() -> {
            check("site: world spawn is refused", !mod.siteOk(w.getSpawnLocation().clone().add(5, 0, 5)));
            double half = w.getWorldBorder().getSize() / 2;
            Location out = w.getWorldBorder().getCenter().clone().add(half - 10, 0, 0);
            out.setY(at.getY());
            check("site: inside the border margin is refused", !mod.siteOk(out));
            check("site: the test platform is allowed", mod.siteOk(at));
            return 0;
        });
        // ---- stock rolls
        steps.add(() -> {
            int n = 1500, epic = 0, legend = 0, empty = 0, bad = 0, mythic = 0, dupLines = 0;
            for (int i = 0; i < n; i++) {
                List<MageShop.Item> s = MageShop.roll(cfg, at);
                if (s.isEmpty()) empty++;
                java.util.Set<String> keys = new java.util.HashSet<>();
                for (MageShop.Item it : s) {
                    if (!keys.add(it.entry.key())) dupLines++;
                    if (it.tier.equals("epic")) epic++;
                    if (it.tier.equals("legendary")) {
                        legend++;
                        var md = it.entry.item == null ? null : Eventyr.get().content().materials.get(it.entry.item.substring(8));
                        if (md == null || !"legendary".equals(md.rarity)) bad++;
                    }
                    if (it.entry.item != null && MageShop.isMythic(it.entry.item)) mythic++;
                    if (it.left < 1 || it.price < 1) bad++;
                }
                if (s.size() > MageShop.SLOTS.length) bad++;
            }
            check("rolls: never empty (" + empty + ")", empty == 0);
            check("rolls: no mythics (" + mythic + ")", mythic == 0);
            check("rolls: lines distinct, legendaries are legendary materials, qty/price >= 1 (" + bad + ", " + dupLines + ")", bad == 0 && dupLines == 0);
            double le = legend / (double) n, ep = epic / (double) n;
            check(String.format("rolls: legendary about 1 in 8 (%.3f)", le), le > 0.08 && le < 0.17);
            check(String.format("rolls: epic chance as configured (%.3f vs %.3f)", ep, cfg.stock.epic_chance), Math.abs(ep - cfg.stock.epic_chance) < 0.05);
            int buildable = 0, total = 0;
            for (MageConfig.Entry e : allEntries(cfg)) {
                if (e.map != null) continue; // maps depend on placed structures
                total++;
                if (MageShop.valid(e, at)) buildable++;
            }
            check("rolls: every item/book line in mage.json is buildable (" + buildable + "/" + total + ")", buildable == total);
            boolean emeraldTop = true;
            for (MageConfig.Entry e : cfg.stock.legendary) emeraldTop &= e.price >= 9 * 9;
            check("prices: legendaries cost at least 9 emerald blocks", emeraldTop && !cfg.stock.legendary.isEmpty());
            return 0;
        });
        // ---- spawn
        steps.add(() -> {
            MageModule.Mage m = mod.spawn(at.clone(), null);
            check("spawn: mage spawned", m != null && m.base.isValid());
            check("spawn: rig attached (" + (m == null || m.rig == null ? 0 : m.rig.capacity()) + " displays <= 24)",
                    m != null && m.rig != null && m.rig.valid() && m.rig.capacity() <= 24 && m.rig.has("wares") && m.rig.has("vanish"));
            check("spawn: stock rolled (" + (m == null ? 0 : m.stock.size()) + ")", m != null && !m.stock.isEmpty());
            check("spawn: at most one mage", mod.spawn(at.clone().add(3, 0, 0), null) == null);
            return 10;
        });
        // ---- sales
        steps.add(() -> {
            MageModule.Mage m = mod.current();
            if (m == null) {
                check("shop: mage present", false);
                return 0;
            }
            MageShop.Item a = line(m, "eventyr:arcane_dust", 30, 5), b = line(m, "eventyr:storm_glass", 20, 1);
            int ia = m.stock.indexOf(a), ib = m.stock.indexOf(b);
            Inventory wallet = Bukkit.createInventory(null, 36);
            wallet.addItem(new ItemStack(Material.EMERALD, 5), new ItemStack(Material.EMERALD_BLOCK, 10));
            List<ItemStack> got = new ArrayList<>();
            String r = mod.sell(m, ia, wallet, at, got::add);
            int purse = MageShop.purse(wallet) + count(got, Material.EMERALD) + 9 * count(got, Material.EMERALD_BLOCK);
            check("buy: emeralds + blocks pay 30 of 95 (" + r + ", left " + purse + ")", r.equals("ok") && purse == 65);
            check("buy: goods are fresh items, not icons", got.stream().anyMatch(s -> "arcane_dust".equals(ItemModule.idOf(s)) && !MageShop.isIcon(s)));
            check("buy: stock decremented", a.left == 4);
            Inventory blocks = Bukkit.createInventory(null, 36);
            blocks.addItem(new ItemStack(Material.EMERALD_BLOCK, 3));
            got.clear();
            r = mod.sell(m, ib, blocks, at, got::add);
            check("buy: 3 blocks for 20 gives 7 change (" + r + ", change " + count(got, Material.EMERALD) + ", blocks left "
                    + count(java.util.Arrays.asList(blocks.getStorageContents()), Material.EMERALD_BLOCK) + ")",
                    r.equals("ok") && count(got, Material.EMERALD) == 7 && count(java.util.Arrays.asList(blocks.getStorageContents()), Material.EMERALD_BLOCK) == 0);
            Inventory rich = Bukkit.createInventory(null, 36);
            rich.addItem(new ItemStack(Material.EMERALD_BLOCK, 5));
            got.clear();
            r = mod.sell(m, ib, rich, at, got::add);
            check("buy: sold out line refuses and takes nothing (" + r + ")", r.equals("sold_out") && MageShop.purse(rich) == 45 && got.isEmpty());
            Inventory poor = Bukkit.createInventory(null, 36);
            poor.addItem(new ItemStack(Material.EMERALD, 29));
            got.clear();
            r = mod.sell(m, ia, poor, at, got::add);
            check("buy: 29 emeralds cannot buy a 30 line, wallet untouched (" + r + ")", r.equals("poor") && MageShop.purse(poor) == 29 && got.isEmpty());
            ItemStack named = new ItemStack(Material.EMERALD, 40);
            MageShop.mark(named);
            Inventory fake = Bukkit.createInventory(null, 36);
            fake.addItem(named);
            check("buy: shop icons never count as money", MageShop.purse(fake) == 0);
            // ---- dupe guards
            int okClicks = 0, badClicks = 0;
            for (ClickType c : ClickType.values()) {
                int idx = MageShop.decide(c, true, MageShop.SLOTS[0], m.stock.size());
                if (c == ClickType.LEFT || c == ClickType.RIGHT) okClicks += idx == 0 ? 1 : 0;
                else badClicks += idx >= 0 ? 1 : 0;
            }
            check("gui: only plain left/right click buys (shift, number keys, offhand, double, drop, middle, creative never)", okClicks == 2 && badClicks == 0);
            check("gui: clicks in the player's own inventory never buy", MageShop.decide(ClickType.LEFT, false, MageShop.SLOTS[0], m.stock.size()) < 0);
            check("gui: decor/info/purse slots never buy", MageShop.decide(ClickType.LEFT, true, MageShop.INFO, m.stock.size()) < 0
                    && MageShop.decide(ClickType.LEFT, true, MageShop.PURSE, m.stock.size()) < 0 && MageShop.decide(ClickType.LEFT, true, 0, m.stock.size()) < 0);
            Inventory view = MageShop.open(m, mod);
            MageShop.render(view, m, 50, 100);
            boolean allIcons = true;
            for (ItemStack s : view.getContents()) if (s != null && !s.isEmpty()) allIcons &= MageShop.isIcon(s);
            check("gui: every item shown is a tagged display icon", allIcons && view.getHolder(false) instanceof MageShop.Holder);
            return 0;
        });
        // ---- kill
        int[] before = new int[1];
        steps.add(() -> {
            MageModule.Mage m = mod.current();
            if (m == null) {
                check("kill: mage present", false);
                return 0;
            }
            before[0] = loose(m.base.getLocation());
            mod.lastDeathDrops = -1;
            mod.lastDeathXp = -1;
            m.base.setHealth(0);
            return 4;
        });
        steps.add(() -> {
            check("kill: 0 items dropped (" + mod.lastDeathDrops + ")", mod.lastDeathDrops == 0);
            check("kill: 0 xp dropped (" + mod.lastDeathXp + ")", mod.lastDeathXp == 0);
            check("kill: no item or xp entities appeared, no staff", loose(at) == before[0] && !staffNearby());
            check("kill: shop is gone for everyone", mod.current() == null);
            return 80;
        });
        steps.add(() -> {
            check("kill: rig displays cleaned up after the death clip", rigDisplays() == 0);
            return 0;
        });
        // ---- timed despawn
        steps.add(() -> {
            MageModule.Mage m = mod.spawn(at.clone(), null);
            check("despawn: respawned", m != null);
            if (m != null) m.leaveAt = mod.now() + 2;
            return 60;
        });
        steps.add(() -> {
            check("despawn: he vanished after his time", mod.current() == null);
            check("despawn: base, rig displays and drops cleaned up", rigDisplays() == 0 && baseCount() == 0 && loose(at) == before[0]);
            return 0;
        });
        // ---- angry exit
        steps.add(() -> {
            MageModule.Mage m = mod.spawn(at.clone(), null);
            if (m == null) {
                check("anger: respawned", false);
                return 0;
            }
            mod.anger(m);
            Inventory w2 = Bukkit.createInventory(null, 36);
            w2.addItem(new ItemStack(Material.EMERALD_BLOCK, 30));
            check("anger: the shop refuses sales once he is hit", mod.sell(m, 0, w2, at, s -> {}).equals("gone") && MageShop.purse(w2) == 270);
            m.angryUntil = mod.now() + 20;
            return 80;
        });
        steps.add(() -> {
            check("anger: a surviving angry mage storms off", mod.current() == null && baseCount() == 0);
            check("anger: no displays left", rigDisplays() == 0);
            return 0;
        });
    }

    private static List<MageConfig.Entry> allEntries(MageConfig c) {
        List<MageConfig.Entry> out = new ArrayList<>(c.stock.common);
        out.addAll(c.stock.epic);
        out.addAll(c.stock.legendary);
        return out;
    }

    /** Adds a deterministic test line to the mage's stock. */
    private static MageShop.Item line(MageModule.Mage m, String item, int price, int qty) {
        MageConfig.Entry e = new MageConfig.Entry();
        e.item = item;
        e.price = price;
        e.qty = new int[]{qty, qty};
        e.weight = 0;
        MageShop.Item it = new MageShop.Item(e, "common");
        m.stock.add(it);
        return it;
    }

    private static int count(List<ItemStack> l, Material m) {
        int n = 0;
        for (ItemStack s : l) if (s != null && s.getType() == m) n += s.getAmount();
        return n;
    }

    private int loose(Location l) {
        int n = 0;
        for (Entity e : l.getWorld().getNearbyEntities(at, 10, 10, 10)) if (e instanceof Item || e instanceof ExperienceOrb) n++;
        return n;
    }

    private boolean staffNearby() {
        for (Entity e : at.getWorld().getNearbyEntities(at, 10, 10, 10)) {
            if (e instanceof Item i && i.getItemStack().toString().toLowerCase().contains("staff")) return true;
        }
        return false;
    }

    private int rigDisplays() {
        int n = 0;
        for (Entity e : at.getWorld().getNearbyEntities(at, 12, 12, 12)) if (e.getScoreboardTags().contains(Rig.TAG)) n++;
        return n;
    }

    private int baseCount() {
        int n = 0;
        for (Entity e : at.getWorld().getNearbyEntities(at, 12, 12, 12)) if (e.getScoreboardTags().contains(MageModule.TAG) && e.isValid()) n++;
        return n;
    }

    private void check(String name, boolean ok) {
        checks++;
        if (!ok) failures.add(name);
        say("EVENTYR-MAGETEST " + (ok ? "ok " : "FAIL ") + name);
    }

    private void finish() {
        if (mod.current() != null) mod.end(mod.current(), null, true);
        for (Entity e : at.getWorld().getNearbyEntities(at, 12, 12, 12)) if (e instanceof Item || e instanceof ExperienceOrb) e.remove();
        for (Map.Entry<Block, BlockData> e : restore.entrySet()) e.getKey().setBlockData(e.getValue(), false);
        for (Chunk c : tickets) c.removePluginChunkTicket(Eventyr.get());
        mod.restoreGlobalForTest(savedGlobal);
        log.removeHandler(tap);
        int bad = (int) failures.stream().filter(f -> !f.startsWith("log: ")).count();
        say("EVENTYR-MAGETEST summary: " + (checks - bad) + "/" + checks + " checks ok, " + warnings + " warnings/exceptions logged");
        for (String f : failures) say("EVENTYR-MAGETEST failure: " + f);
    }

    private void say(String msg) {
        log.info(msg);
        if (!(sender instanceof org.bukkit.command.ConsoleCommandSender)) sender.sendMessage(msg);
    }
}
