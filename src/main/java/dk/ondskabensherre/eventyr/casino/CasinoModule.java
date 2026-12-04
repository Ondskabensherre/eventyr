package dk.ondskabensherre.eventyr.casino;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Casino and loot crates. A placed Slot Machine (craftable) takes emerald bets on three spinning reels (about 65%
 * paid back over time; three stars is the jackpot). CrateModule handles placed keyless reward spins; the old shulker
 * opening remains a fallback. The free daily spin lives only at the Wandering Gambler.
 */
public final class CasinoModule implements Module, Listener {

    static final String MACHINE = "slot_machine";
    static final String[] CRATES = {"loot_crate_common", "loot_crate_rare", "loot_crate_epic", "loot_crate_legendary"};
    static final NamespacedKey DAILY = Keys.key("daily_spin");
    static final NamespacedKey CRATE_BOX = Keys.key("crate_box");

    /** Reel symbols: icon, weight, three-of-a-kind multiplier. */
    record Sym(Material icon, String name, int weight, double triple) {}

    static final Sym[] SYMS = {
            new Sym(Material.SWEET_BERRIES, "Cherry", 30, 3), new Sym(Material.BELL, "Bell", 20, 6),
            new Sym(Material.EMERALD, "Emerald", 14, 12), new Sym(Material.DIAMOND, "Diamond", 8, 30),
            new Sym(Material.NETHER_STAR, "Star", 2, 150), new Sym(Material.CHEST, "Crate", 3, 5),
            new Sym(Material.WITHER_SKELETON_SKULL, "Skull", 14, 0)};
    /** A pair gives the bet back. With these weights the machine pays back about 65% over time (owner: much harder). */
    static final double TWO_OF_A_KIND = 1.0;
    static final int[] BETS = {1, 5, 10, 32};

    private final Set<String> machines = new HashSet<>();
    private Gambler gambler;

    @Override
    public void disable() {
        if (gambler != null) gambler.stop();
    }
    private final Set<UUID> spinning = new HashSet<>();
    private File file;

    @Override
    public void enable() {
        file = new File(Eventyr.get().getDataFolder(), "casino.yml");
        machines.addAll(YamlConfiguration.loadConfiguration(file).getStringList("machines"));
        gambler = new Gambler(this);
        Bukkit.getPluginManager().registerEvents(gambler, Eventyr.get());
        gambler.start();
        CommandHub.register(Commands.literal("crate").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("gambler").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) gambler.spawnNear(p);
                    return 1;
                }))
                .then(Commands.literal("test").executes(ctx -> {
                    for (int t = 0; t < CRATES.length; t++) {
                        StringBuilder b = new StringBuilder("EVENTYR-CRATETEST " + CRATES[t] + ":");
                        for (ItemStack s : rollLoot(t)) b.append(' ').append(s.getAmount()).append('x').append(
                                ItemModule.idOf(s) != null ? ItemModule.idOf(s) : s.getType().name().toLowerCase());
                        Eventyr.get().getLogger().info(b.toString());
                    }
                    return 1;
                }))
                .executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) for (String c : CRATES) give(p, ItemModule.get().create(c, 1));
                    return 1;
                }), "Give yourself one of each loot crate (admin)");
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("machines", new ArrayList<>(machines));
        try { y.save(file); } catch (IOException e) { Eventyr.get().getLogger().log(Level.WARNING, "casino.yml", e); }
    }

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    static void give(Player p, ItemStack s) {
        if (s == null) return;
        p.getInventory().addItem(s).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
    }

    // ------------------------------------------------------------------ placing machines and crates

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (Input.skip(p)) return;
        Block b = e.getClickedBlock();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b != null && machines.contains(key(b))) {
            e.setCancelled(true);
            Input.claim(p);
            openMachine(p);
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || b == null) return;
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = ItemModule.idOf(hand);
        if (id == null) return;
        if (id.equals(MACHINE)) {
            e.setCancelled(true);
            Input.claim(p);
            Block t = b.getRelative(e.getBlockFace());
            if (!t.getType().isAir()) return;
            t.setType(Material.WAXED_CHISELED_COPPER);
            machines.add(key(t));
            save();
            label(t);
            hand.setAmount(hand.getAmount() - 1);
            p.playSound(t.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.8f, 1.4f);
            p.sendMessage(Component.text("Slot machine placed! Right-click it to play with emeralds.", NamedTextColor.GOLD));
            return;
        }
        int tier = crateTier(id);
        if (tier < 0) return;
        // CrateModule owns the new place-then-open spinner, including protection/refusal cases.
        if (Eventyr.get().module(CrateModule.class) != null) return;
        e.setCancelled(true);
        Block t = b.getRelative(e.getBlockFace());
        if (!t.getType().isAir()) { p.sendActionBar(Component.text("Needs a free block.", NamedTextColor.RED)); return; }
        hand.setAmount(hand.getAmount() - 1);
        openCrate(p, t, tier);
    }

    private static void label(Block t) {
        Location l = t.getLocation().add(0.5, 1.4, 0.5);
        t.getWorld().spawn(l, TextDisplay.class, d -> {
            d.text(Component.text("â˜… Slot Machine â˜…", TextColor.color(0xFFD34D)).append(Component.newline())
                    .append(Component.text("right-click to play", NamedTextColor.GRAY)));
            d.setBillboard(Display.Billboard.CENTER);
            d.setPersistent(true);
            d.addScoreboardTag("eventyr_casino");
        });
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (machines.remove(key(b))) {
            e.setDropItems(false);
            b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 1.4, 0.5), 0.8, 0.8, 0.8, x -> x.getScoreboardTags().contains("eventyr_casino"))
                    .forEach(org.bukkit.entity.Entity::remove);
            ItemStack drop = ItemModule.get().create(MACHINE, 1);
            if (drop != null) b.getWorld().dropItemNaturally(b.getLocation(), drop);
            save();
            return;
        }
        if (b.getState(false) instanceof ShulkerBox box && box.getPersistentDataContainer().has(CRATE_BOX)) {
            e.setDropItems(false);                      // the loot falls out, the box itself is gone
            for (ItemStack s : box.getInventory().getContents()) if (s != null) b.getWorld().dropItemNaturally(b.getLocation(), s);
        }
    }

    // ------------------------------------------------------------------ slot machine

    static final class Machine implements InventoryHolder {
        Inventory inv;
        int bet = 1;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private void openMachine(Player p) {
        Machine m = new Machine();
        m.inv = Bukkit.createInventory(m, 36, Component.text("Slot Machine"));
        draw(m, null, false);
        p.openInventory(m.inv);
    }

    private static ItemStack named(Material mat, Component name, List<String> lore) {
        ItemStack s = new ItemStack(mat);
        s.editMeta(meta -> {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (String x : lore) l.add(Component.text(x, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            meta.lore(l);
        });
        return s;
    }

    private void draw(Machine m, Sym[] reels, boolean busy) {
        ItemStack frame = named(Material.YELLOW_STAINED_GLASS_PANE, Component.text(" "), List.of());
        ItemStack dark = named(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 36; i++) m.inv.setItem(i, i < 27 && (i % 9 < 2 || i % 9 > 6) ? frame : dark);
        for (int r = 0; r < 3; r++) {
            Sym s = reels == null ? SYMS[r * 2] : reels[r];
            m.inv.setItem(12 + r, named(s.icon(), Component.text(s.name(), NamedTextColor.WHITE), List.of()));
        }
        for (int i = 0; i < BETS.length; i++) {
            boolean on = BETS[i] == m.bet;
            m.inv.setItem(28 + i, named(on ? Material.EMERALD_BLOCK : Material.EMERALD,
                    Component.text((on ? "â–º " : "") + "Bet " + BETS[i] + " emerald" + (BETS[i] == 1 ? "" : "s"), on ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                    List.of("Click to choose this bet")));
        }
        m.inv.setItem(33, named(busy ? Material.GRAY_DYE : Material.LEVER, Component.text(busy ? "Spinning..." : "SPIN!", busy ? NamedTextColor.GRAY : NamedTextColor.GOLD),
                List.of("3 of a kind: Cherry 4x, Bell 8x, Emerald 15x,", "Diamond 40x, Crate 6x + a loot crate, Star 100x!",
                        "2 of a kind: your bet back (Skulls pay nothing)")));
        m.inv.setItem(4, named(Material.GOLD_INGOT, Component.text("Slot Machine", TextColor.color(0xFFD34D)), List.of("Pick a bet below, then pull the lever.")));
    }

    private static Sym roll() {
        int total = 0;
        for (Sym s : SYMS) total += s.weight();
        int r = ThreadLocalRandom.current().nextInt(total);
        for (Sym s : SYMS) { r -= s.weight(); if (r < 0) return s; }
        return SYMS[0];
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Machine m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || spinning.contains(p.getUniqueId())) return;
        int raw = e.getRawSlot();
        if (raw >= 28 && raw < 28 + BETS.length) {
            m.bet = BETS[raw - 28];
            draw(m, null, false);
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
        } else if (raw == 33) {
            spin(p, m);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof Machine) e.setCancelled(true);
    }

    private static boolean pay(Player p, int n) {
        if (!p.getInventory().containsAtLeast(new ItemStack(Material.EMERALD), n)) return false;
        p.getInventory().removeItem(new ItemStack(Material.EMERALD, n));
        return true;
    }

    private void spin(Player p, Machine m) {
        if (!pay(p, m.bet)) {
            p.sendActionBar(Component.text("You need " + m.bet + " emerald" + (m.bet == 1 ? "" : "s") + ".", NamedTextColor.RED));
            return;
        }
        Sym[] result = {roll(), roll(), roll()};
        Sym[] shown = {roll(), roll(), roll()};
        spinning.add(p.getUniqueId());
        int bet = m.bet;
        int[] t = {0};
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.casino.CasinoModule").runTaskTimer(Eventyr.get(), task -> {
            t[0] += 2;
            for (int r = 0; r < 3; r++) if (t[0] < 16 + r * 10) shown[r] = roll(); else shown[r] = result[r];
            if (p.getOpenInventory().getTopInventory().getHolder(false) == m) draw(m, shown, true);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 1.2f + 0.02f * t[0]);
            if (t[0] >= 40) {
                task.cancel();
                spinning.remove(p.getUniqueId());
                if (p.getOpenInventory().getTopInventory().getHolder(false) == m) draw(m, result, false);
                payout(p, result, bet);
            }
        }, 0L, 2L);
    }

    private void payout(Player p, Sym[] r, int bet) {
        double mult = 0;
        Sym win = null;
        if (r[0] == r[1] && r[1] == r[2]) { mult = r[0].triple(); win = r[0]; }
        else {
            Sym pair = r[0] == r[1] || r[0] == r[2] ? r[0] : r[1] == r[2] ? r[1] : null;
            if (pair != null && pair.triple() > 0) mult = TWO_OF_A_KIND;
        }
        int won = (int) Math.floor(bet * mult);
        if (won > 0) {
            for (ItemStack s : emeraldStacks(won)) give(p, s);
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, mult >= 8 ? 0.8f : 1.5f);
            p.sendMessage(Component.text("You won " + won + " emerald" + (won == 1 ? "" : "s") + "!", NamedTextColor.GREEN));
        } else {
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            p.sendActionBar(Component.text("No luck this time.", NamedTextColor.GRAY));
        }
        if (win != null && win.name().equals("Crate")) {
            int tier = bet >= 32 ? 2 : bet >= 10 ? 1 : 0;
            give(p, ItemModule.get().create(CRATES[tier], 1));
            p.sendMessage(Component.text("...and a loot crate!", TextColor.color(0xFFD34D)));
        }
        if (win != null && win.name().equals("Star")) {
            p.getWorld().spawnParticle(Particle.FIREWORK, p.getLocation().add(0, 2, 0), 80, 1, 1, 1, 0.2);
            Bukkit.broadcast(Component.text("â˜… JACKPOT! " + p.getName() + " won " + won + " emeralds at the slot machine!", TextColor.color(0xFFD34D)));
        }
    }

    /** Emeralds as blocks where possible. */
    static List<ItemStack> emeraldStacks(int n) {
        List<ItemStack> out = new ArrayList<>();
        int blocks = n / 9, rest = n % 9;
        while (blocks > 0) { int k = Math.min(64, blocks); out.add(new ItemStack(Material.EMERALD_BLOCK, k)); blocks -= k; }
        if (rest > 0) out.add(new ItemStack(Material.EMERALD, rest));
        return out;
    }

    // ------------------------------------------------------------------ loot crates

    static int crateTier(String id) {
        for (int i = 0; i < CRATES.length; i++) if (CRATES[i].equals(id)) return i;
        return -1;
    }

    private static final Material[] BOX = {Material.LIGHT_GRAY_SHULKER_BOX, Material.BLUE_SHULKER_BOX, Material.PURPLE_SHULKER_BOX, Material.ORANGE_SHULKER_BOX};
    private static final String[] TIER_NAME = {"Common", "Rare", "Epic", "Legendary"};

    void openCrate(Player p, Block at, int tier) {
        at.setType(BOX[tier]);
        if (!(at.getState(false) instanceof ShulkerBox box)) return;
        box.getPersistentDataContainer().set(CRATE_BOX, PersistentDataType.BYTE, (byte) 1);
        List<ItemStack> loot = rollLoot(tier);
        for (ItemStack s : loot) box.getInventory().addItem(s);
        box.update();
        World w = at.getWorld();
        Location c = at.getLocation().add(0.5, 1, 0.5);
        w.playSound(c, Sound.BLOCK_SHULKER_BOX_OPEN, 1f, 0.8f);
        w.playSound(c, tier >= 2 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        w.spawnParticle(tier >= 3 ? Particle.TOTEM_OF_UNDYING : Particle.HAPPY_VILLAGER, c, 30 + 20 * tier, 0.4, 0.6, 0.4, 0.15);
        p.sendMessage(Component.text("âœ¦ " + TIER_NAME[tier] + " loot crate opened! Take your loot out of the box.", TextColor.color(0xFFD34D)));
        if (tier >= 3) Bukkit.broadcast(Component.text("âœ¦ " + p.getName() + " opened a Legendary loot crate!", TextColor.color(0xFFA040)));
    }

    /** What a crate holds: emeralds, materials and gear of its tier band, and artifacts in the better ones. */
    List<ItemStack> rollLoot(int tier) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<ItemStack> out = new ArrayList<>();
        out.add(new ItemStack(Material.EMERALD, 1 + r.nextInt(3 + 4 * tier)));
        int lo = tier * 2, hi = Math.min(8, tier * 2 + 3);
        List<MaterialDef> mats = new ArrayList<>();
        for (MaterialDef m : Eventyr.get().content().materials.values()) if (m.tier >= lo && m.tier <= hi
                && !dk.ondskabensherre.eventyr.loot.LootPolicy.dedicatedMaterial(m.id)
                && !dk.ondskabensherre.eventyr.mythic.NetherArts.localReward(m.id)) mats.add(m);
        for (int i = 0; i < 2 + tier && !mats.isEmpty(); i++) {
            ItemStack s = ItemModule.get().create(mats.get(r.nextInt(mats.size())).id, 1 + r.nextInt(4));
            if (s != null) out.add(s);
        }
        // gear by the crate's own rarity band (common crate: common/uncommon ... legendary crate: epic/legendary);
        // boss drops, mythics, secrets and the immortal never come out of a crate
        List<String> band = List.of(new String[][]{{"common", "uncommon"}, {"uncommon", "rare"}, {"rare", "epic"},
                {"epic", "legendary"}}[tier]);
        List<ItemDef> gear = new ArrayList<>();
        for (ItemDef d : Eventyr.get().content().items.values()) {
            if (dk.ondskabensherre.eventyr.reforge.ToolUpgrades.parse(d.id) != null || dk.ondskabensherre.eventyr.loot.LootPolicy.lateTool(d) || dk.ondskabensherre.eventyr.loot.LootPolicy.dedicated(d) || d.tier > hi || dk.ondskabensherre.eventyr.mythic.NetherArts.localReward(d.id) || !band.contains(d.rarity) || d.isMythic() || "artifact".equals(d.type)
                    || "summon".equals(d.type) || "crate".equals(d.sourceKind()) || d.id.equals(MACHINE)) continue;
            gear.add(d);
        }
        int gearRolls = tier >= 2 ? 2 : 1;
        for (int i = 0; i < gearRolls && !gear.isEmpty(); i++) out.add(ItemModule.get().create(gear.get(r.nextInt(gear.size())).id, 1));
        String fitting = toolUpgrade(tier, r);
        if (fitting != null) out.add(ItemModule.get().create(fitting, 1));
        double artifactChance = new double[]{0.08, 0.3, 0.6, 1.0}[tier];
        if (r.nextDouble() < artifactChance) {
            List<ItemDef> arts = new ArrayList<>();
            String[] want = {"common", "uncommon", "rare", "epic", "legendary", "mythic"};
            int minRar = Math.min(4, tier);
            for (ItemDef d : Eventyr.get().content().items.values()) {
                if (!"artifact".equals(d.type) || dk.ondskabensherre.eventyr.loot.LootPolicy.dedicated(d)
                        || d.isMythic() || d.isAscended() || "secret".equals(d.rarity) || "immortal".equals(d.rarity)) continue;
                int ri = java.util.Arrays.asList(want).indexOf(d.rarity);
                if (ri >= minRar && ri <= minRar + 2) arts.add(d);
            }
            if (!arts.isEmpty()) out.add(ItemModule.get().create(arts.get(r.nextInt(arts.size())).id, 1));
        }
        if (tier >= 1 && r.nextDouble() < 0.5) out.add(new ItemStack(Material.DIAMOND, 1 + r.nextInt(2 + tier)));
        if (tier >= 2) out.add(new ItemStack(Material.EXPERIENCE_BOTTLE, 8 + r.nextInt(16)));
        out.removeIf(java.util.Objects::isNull);
        return out;
    }

    /** Ordinary crates: one workshop fitting on 8%, evenly split across seven compatible families. */
    static String toolUpgrade(int tier, java.util.Random random) {
        if (tier < 0 || tier > 3 || random.nextDouble() >= .08) return null;
        var families = dk.ondskabensherre.eventyr.reforge.ToolUpgrades.FAMILIES;
        return "tool_" + families.get(random.nextInt(families.size())) + "_" + Math.min(3, tier + 1);
    }

    @EventHandler
    public void onCrateClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof ShulkerBox box) || !box.getPersistentDataContainer().has(CRATE_BOX)) return;
        if (!e.getInventory().isEmpty()) return;
        Block b = box.getBlock();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.casino.CasinoModule").runTask(Eventyr.get(), () -> {
            if (b.getState(false) instanceof ShulkerBox s && s.getInventory().isEmpty() && s.getPersistentDataContainer().has(CRATE_BOX)) {
                b.getWorld().spawnParticle(Particle.POOF, b.getLocation().add(0.5, 0.5, 0.5), 20, 0.3, 0.3, 0.3, 0.02);
                b.getWorld().playSound(b.getLocation(), Sound.BLOCK_SHULKER_BOX_CLOSE, 0.8f, 1.4f);
                b.setType(Material.AIR);
            }
        });
    }

    /** Crates as rare drops: elites sometimes, bosses often. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onKill(EntityDeathEvent e) {
        if (e.getEntity().getKiller() == null || e.getEntity() instanceof Player) return;
        var pdc = e.getEntity().getPersistentDataContainer();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) || pdc.has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY)) {
            if (r.nextDouble() < 0.6) e.getDrops().add(ItemModule.get().create(CRATES[r.nextDouble() < 0.25 ? 3 : 2], 1));
        } else if (pdc.has(dk.ondskabensherre.eventyr.mob.MobModule.ELITE)) {
            if (r.nextDouble() < 0.06) e.getDrops().add(ItemModule.get().create(CRATES[r.nextDouble() < 0.3 ? 1 : 0], 1));
        }
        e.getDrops().removeIf(java.util.Objects::isNull);
    }

    // ------------------------------------------------------------------ daily spin

    /** Free daily spin, handed out by the Wandering Gambler. Returns false if it was already used today. */
    boolean daily(Player p) {
        long now = System.currentTimeMillis();
        Long last = p.getPersistentDataContainer().get(DAILY, PersistentDataType.LONG);
        if (last != null && now - last < 20 * 3600_000L) {
            long left = 20 * 3600_000L - (now - last);
            p.sendMessage(Component.text("Your next free spin is in " + (left / 3600_000L) + " h " + (left / 60_000L % 60) + " min.", NamedTextColor.GRAY));
            return false;
        }
        p.getPersistentDataContainer().set(DAILY, PersistentDataType.LONG, now);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double x = r.nextDouble();
        String what;
        if (x < 0.02) { give(p, ItemModule.get().create(CRATES[2], 1)); what = "an Epic loot crate!"; }
        else if (x < 0.10) { give(p, ItemModule.get().create(CRATES[1], 1)); what = "a Rare loot crate!"; }
        else if (x < 0.35) { give(p, ItemModule.get().create(CRATES[0], 1)); what = "a Common loot crate."; }
        else if (x < 0.70) { int n = 2 + r.nextInt(7); give(p, new ItemStack(Material.EMERALD, n)); what = n + " emeralds."; }
        else { p.giveExpLevels(3); what = "3 XP levels."; }
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
        p.sendMessage(Component.text("Daily spin: you got " + what + " Come back tomorrow!", TextColor.color(0xFFD34D)));
        return true;
    }

    /** Hours and minutes until {@code p} may spin again (0 = now). */
    long dailyLeft(Player p) {
        Long last = p.getPersistentDataContainer().get(DAILY, PersistentDataType.LONG);
        return last == null ? 0 : Math.max(0, 20 * 3600_000L - (System.currentTimeMillis() - last));
    }
}
