package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.ore.OreModule;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reforge Anvil and gem sockets. A placed Reforge Anvil (craftable, a smithing table with an anvil on top) opens
 * {@link AnvilMenu}: pay emeralds + an ore material to roll a prefix ("Keen", "Sturdy" ...), or set, remove and fuse
 * gems. Upgrades live in the item's PDC ({@link Upgrades}) and are re-applied by ItemModule.DECORATE whenever an item
 * is rebuilt. Gems drop from the custom ores here; boss and sunken-treasure drops are content (90_reforge_patch.py).
 */
public final class ReforgeModule implements Module, Listener {

    /** Offensive upgrades on a mythic share a 12% allowance; enchants supply at most another 6%. */
    public static double mythicDamageBonus(ItemStack stack) {
        ItemDef d = ItemModule.defOf(stack);
        if (d == null || !d.isMythic()) return 0;
        var stats = Upgrades.stats(stack);
        double bonus = stats.getOrDefault(Stat.DAMAGE, 0d) + stats.getOrDefault(Stat.ABILITY, 0d)
                + stats.getOrDefault(Stat.ATTACK_SPEED, 0d) + stats.getOrDefault(Stat.CRIT, 0d) * .5
                + stats.getOrDefault(Stat.SLAYER, 0d);
        return Math.clamp(bonus, 0, .12);
    }

    /** Same rarity weights and exclusion of the current prefix as the Reforge Anvil. */
    public static ItemStack tokenReroll(ItemStack input) {
        ItemDef d=ItemModule.defOf(input);
        if(d==null || !d.isMythic() || input.getAmount()!=1 || !Upgrades.reforgeable(d))return null;
        Prefix rolled=Prefix.roll(Category.of(d),d.rarity,Upgrades.prefixId(input),ThreadLocalRandom.current());
        if(rolled==null)return null;
        ItemStack result=input.clone();Upgrades.setPrefix(result,rolled);Upgrades.decorate(result);return result;
    }
    public static boolean tokenEligible(ItemStack input) {
        ItemDef d=ItemModule.defOf(input);
        return d!=null && d.isMythic() && input.getAmount()==1 && Upgrades.reforgeable(d);
    }

    static final String ANVIL = "reforge_anvil";
    private static final String TAG = "eventyr_reforge";
    private static final TextColor GOLD = TextColor.color(0xFFD34D);
    /** Per custom ore: chance per mined block to drop a gem, and the odds of chipped / clear / flawless. */
    private static final Map<OreModule.Ore, double[]> ORE_GEMS = Map.of(
            OreModule.Ore.MAGNETITE, new double[]{0.004, 1.0, 0.0, 0.0},
            OreModule.Ore.BLOOD_RUBY, new double[]{0.012, 0.8, 0.2, 0.0},
            OreModule.Ore.STAR, new double[]{0.03, 0.5, 0.4, 0.1});

    private final Set<String> anvils = new HashSet<>();
    private final Combat combat = new Combat();
    private File file;
    private Consumer<ItemStack> hook, previous;
    private OreModule.Ore oreHit;
    private Block oreBlock;

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        file = new File(Eventyr.get().getDataFolder(), "reforge.yml");
        anvils.clear();
        anvils.addAll(YamlConfiguration.loadConfiguration(file).getStringList("anvils"));
        Bukkit.getPluginManager().registerEvents(combat, Eventyr.get());
        previous = ItemModule.DECORATE;
        Consumer<ItemStack> prev = previous;
        hook = s -> { if (prev != null) prev.accept(s); Upgrades.decorate(s); ToolUpgrades.decorate(s); };
        ItemModule.DECORATE = hook;
        CommandHub.register(Commands.literal("reforge").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("anvil").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) Wallet.give(p, ItemModule.get().create(ANVIL, 1));
                    return 1;
                }))
                .then(Commands.literal("gems").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) {
                        for (Gem g : Gem.values()) for (int gr = 0; gr < 3; gr++) Wallet.give(p, AnvilMenu.gemItem(new Gem.Socketed(g, gr)));
                    }
                    return 1;
                }))
                .then(Commands.literal("open").executes(ctx -> {
                    if (ctx.getSource().getSender() instanceof Player p) new AnvilMenu(p.getUniqueId(), null).open(p);
                    return 1;
                }))
                .then(Commands.literal("test").executes(ctx -> {
                    selfTest(Eventyr.get().getLogger());
                    ctx.getSource().getSender().sendMessage(Component.text("Reforge self-test done: see the console (EVENTYR-REFORGETEST).", NamedTextColor.GRAY));
                    return 1;
                }))
                .executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(Component.text("/reforge anvil | gems | open | test", NamedTextColor.GRAY));
                    return 1;
                }), "Reforge Anvil and gems (admin: anvil, gems, open, test)");
    }

    @Override
    public void disable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof AnvilMenu m) {
                m.giveBack(p);
                p.closeInventory();
            }
        }
        if (ItemModule.DECORATE == hook) ItemModule.DECORATE = previous;
        hook = null;
        previous = null;
        combat.clear();
        oreHit = null;
        oreBlock = null;
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("anvils", new ArrayList<>(anvils));
        try {
            y.save(file);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "reforge.yml", e);
        }
    }

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    // ------------------------------------------------------------------ placing and using the anvil

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        if (b == null) return;
        if (anvils.contains(key(b))) {
            e.setCancelled(true);
            new AnvilMenu(p.getUniqueId(), b.getLocation().add(0.5, 1.0, 0.5)).open(p);
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!ANVIL.equals(ItemModule.idOf(hand))) return;
        e.setCancelled(true);
        Block t = b.getRelative(e.getBlockFace());
        if (!t.getType().isAir() || !t.getRelative(BlockFace.UP).getType().isAir()) {
            p.sendActionBar(Component.text("The anvil needs two free blocks of space.", NamedTextColor.RED));
            return;
        }
        if (!dk.ondskabensherre.eventyr.util.Travel.canBuild(p, t, b)) {
            p.sendActionBar(Component.text("You cannot build here.", NamedTextColor.RED));
            return;
        }
        t.setType(Material.SMITHING_TABLE);
        anvils.add(key(t));
        save();
        fixtures(t, p.getFacing());
        hand.setAmount(hand.getAmount() - 1);
        p.playSound(t.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.8f, 1.1f);
        t.getWorld().spawnParticle(Particle.CRIT, t.getLocation().add(0.5, 1.2, 0.5), 16, 0.3, 0.2, 0.3, 0.2);
        p.sendMessage(Component.text("⚒ Reforge Anvil placed! ", GOLD)
                .append(Component.text("Right-click it to reforge your gear and set gems.", NamedTextColor.GRAY)));
    }

    /** The look of a placed anvil: a real anvil (block display) on the smithing table and a floating label. */
    private static void fixtures(Block t, BlockFace facing) {
        Location top = t.getLocation().add(0.5, 1.0, 0.5);
        BlockData anvil = Material.ANVIL.createBlockData();
        if (anvil instanceof Directional dir) {
            BlockFace f = facing == BlockFace.NORTH || facing == BlockFace.SOUTH ? BlockFace.EAST : BlockFace.NORTH;
            if (dir.getFaces().contains(f)) dir.setFacing(f);
        }
        t.getWorld().spawn(top, BlockDisplay.class, d -> {
            d.setBlock(anvil);
            d.setTransformation(new Transformation(new Vector3f(-0.35f, 0f, -0.35f), new AxisAngle4f(), new Vector3f(0.7f, 0.7f, 0.7f), new AxisAngle4f()));
            d.setPersistent(true);
            d.addScoreboardTag(TAG);
        });
        t.getWorld().spawn(top.clone().add(0, 1.05, 0), TextDisplay.class, d -> {
            d.text(Component.text("⚒ Reforge Anvil ⚒", GOLD).append(Component.newline())
                    .append(Component.text("right-click: reforge · gems", NamedTextColor.GRAY)));
            d.setBillboard(Display.Billboard.CENTER);
            d.setPersistent(true);
            d.addScoreboardTag(TAG);
        });
    }

    private static void removeFixtures(Block b) {
        b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 1.6, 0.5), 0.9, 1.2, 0.9, x -> x.getScoreboardTags().contains(TAG))
                .forEach(Entity::remove);
    }

    /** Last, and only for a break nobody cancelled: a refused break must not hand out a free anvil item. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!anvils.remove(key(b))) return;
        e.setDropItems(false);
        removeFixtures(b);
        if (e.getPlayer().getGameMode() != GameMode.CREATIVE) {
            ItemStack drop = ItemModule.get().create(ANVIL, 1);
            if (drop != null) b.getWorld().dropItemNaturally(b.getLocation(), drop);
        }
        save();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> anvils.contains(key(b)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> anvils.contains(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPush(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> anvils.contains(key(b)))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonPull(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> anvils.contains(key(b)))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ menu events

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof AnvilMenu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.getUniqueId().equals(m.owner)) return;
        m.click(e, p);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof AnvilMenu) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof AnvilMenu m && e.getPlayer() instanceof Player p) m.giveBack(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof AnvilMenu m) m.giveBack(p);
    }

    /**
     * Death closes the menu only after the drops are built and the inventory is wiped: put the item in the drops
     * (NORMAL: after the keep-inventory decisions of the Colosseum, LOWEST, and the Kept Soul totem, LOW, which clear
     * the drops; before the mythic bond, HIGH, and the corpse, HIGHEST, which collect it from there).
     */
    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        if (e.getKeepInventory()) return;   // inventory is kept: the normal close hand-back is fine
        Player p = e.getPlayer();
        if (!(p.getOpenInventory().getTopInventory().getHolder(false) instanceof AnvilMenu m)) return;
        ItemStack s = m.takeItem(p);
        if (s != null) e.getDrops().add(s);
    }

    // ------------------------------------------------------------------ upgrades survive crafting upgrades

    /** The result shown in the grid already carries the consumed gear's gems and prefix, so the player sees it. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPrepare(PrepareItemCraftEvent e) {
        ItemStack out = e.getInventory().getResult();
        ItemStack r = withUpgrades(out, e.getInventory().getMatrix());
        if (r != out) e.getInventory().setResult(r);
    }

    /**
     * {@code out} with the prefix, gems and reforge count of the one piece of gear in {@code matrix} (a craft that
     * upgrades a sword must not eat its gems). Returns {@code out} itself when nothing is carried: no gear, gear
     * without upgrades, two pieces of gear (whose would it be?), or a mythic/secret result.
     */
    public static ItemStack withUpgrades(ItemStack out, ItemStack[] matrix) {
        if (out == null || out.isEmpty()) return out;
        ItemDef od = ItemModule.defOf(out);
        if (Category.of(od) == null && !ToolUpgrades.rod(out)) return out;
        if (od != null && "secret".equals(od.rarity)) return out;
        ItemStack src = null;
        for (ItemStack in : matrix) {
            if (in == null || in.isEmpty() || Category.of(ItemModule.defOf(in)) == null && !ToolUpgrades.rod(in)) continue;
            if (src != null) return out;
            src = in;
        }
        if (src == null) return out;
        var from = src.getPersistentDataContainer();
        String gems = from.get(Upgrades.GEMS, PersistentDataType.STRING), pre = from.get(Upgrades.PREFIX, PersistentDataType.STRING);
        Integer count = from.get(Upgrades.COUNT, PersistentDataType.INTEGER);
        ItemStack r = out.clone();
        r.editPersistentDataContainer(pdc -> {
            if (gems != null) pdc.set(Upgrades.GEMS, PersistentDataType.STRING, gems);
            if (pre != null) pdc.set(Upgrades.PREFIX, PersistentDataType.STRING, pre);
            if (count != null) pdc.set(Upgrades.COUNT, PersistentDataType.INTEGER, count);
        });
        ToolUpgrades.copy(src, r);
        Integer forged = from.get(dk.ondskabensherre.eventyr.Keys.key("forged_tier"), PersistentDataType.INTEGER);
        ItemDef input = ItemModule.defOf(src);
        if (forged != null && od != null && input != null && od.isArmor() && input.type.equals(od.type))
            r.editPersistentDataContainer(pdc -> pdc.set(dk.ondskabensherre.eventyr.Keys.key("forged_tier"), PersistentDataType.INTEGER, Math.min(8, Math.max(od.tier, forged))));
        Consumer<ItemStack> h = ItemModule.DECORATE;
        if (h != null) h.accept(r);
        else Upgrades.decorate(r);
        dk.ondskabensherre.eventyr.forge.ArmorStats.apply(r);
        return r;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onToolDamage(org.bukkit.event.player.PlayerItemDamageEvent e) {
        int level = ToolUpgrades.level(e.getItem(), "durability");
        if (level > 0 && ThreadLocalRandom.current().nextDouble() < .15 * level) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToolXp(BlockBreakEvent e) {
        int level = ToolUpgrades.level(e.getPlayer().getInventory().getItemInMainHand(), "experience");
        if (level > 0 && e.getExpToDrop() > 0) {
            double xp = e.getExpToDrop() * (1 + .1 * level);
            int whole = (int) xp;
            e.setExpToDrop(whole + (ThreadLocalRandom.current().nextDouble() < xp - whole ? 1 : 0));
        }
    }

    /** The item on an open anvil menu (it is in no inventory while there), or null. */
    public static ItemStack onAnvil(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder(false) instanceof AnvilMenu m ? m.item : null;
    }

    // ------------------------------------------------------------------ gems from the custom ores

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onOreEarly(BlockBreakEvent e) {
        oreHit = OreModule.Ore.of(e.getBlock().getType());
        oreBlock = oreHit == null ? null : e.getBlock();
    }

    /** OreModule cancels the event and breaks the ore itself; a gem only falls if it really broke with a fitting pick. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onOre(BlockBreakEvent e) {
        OreModule.Ore o = oreHit;
        Block b = oreBlock;
        oreHit = null;
        oreBlock = null;
        if (o == null || !e.getBlock().equals(b) || !b.getType().isAir()) return;
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE || !OreModule.canMine(ItemModule.defOf(p.getInventory().getItemInMainHand()), o)) return;
        double[] t = ORE_GEMS.get(o);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (t == null || r.nextDouble() >= t[0]) return;
        double x = r.nextDouble();
        int grade = x < t[1] ? 0 : x < t[1] + t[2] ? 1 : 2;
        Gem gem = Gem.ORE[r.nextInt(Gem.ORE.length)];
        Gem.Socketed g = new Gem.Socketed(gem, grade);
        ItemStack s = ItemModule.get().create(g.id(), 1);
        if (s == null) return;
        Location c = b.getLocation().add(0.5, 0.5, 0.5);
        b.getWorld().dropItemNaturally(c, s);
        b.getWorld().spawnParticle(Particle.WAX_ON, c, 10 + grade * 8, 0.3, 0.3, 0.3, 0.1);
        b.getWorld().playSound(c, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 0.9f, 1.3f);
        b.getWorld().playSound(c, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.8f + grade * 0.3f);
        p.sendActionBar(Component.text("◆ A " + gem.fullName(grade) + " fell out of the ore!", gem.color));
    }

    // ------------------------------------------------------------------ self-test (admin: /reforge test)

    /** Builds sample items, upgrades them and checks idempotency, refresh survival and bad-data safety. */
    void selfTest(Logger log) {
        int fails = 0;
        List<ItemDef> picks = new ArrayList<>();
        for (Category c : Category.values()) {
            for (String rar : List.of("epic", "mythic")) {
                Eventyr.get().content().items.values().stream()
                        .filter(d -> Category.of(d) == c && rar.equals(d.rarity)).findFirst().ifPresent(picks::add);
            }
        }
        for (ItemDef d : picks) {
            Category c = Category.of(d);
            ItemStack s = ItemModule.get().template(d.id, 1);
            if (s == null) continue;
            List<Prefix> pool = Prefix.pool(c);
            if (Upgrades.reforgeable(d)) Upgrades.setPrefix(s, pool.get(pool.size() - 1));
            Gem.Socketed[] gems = Upgrades.gems(s);
            int gi = 0;
            for (Gem g : Gem.values()) {
                if (gi >= gems.length) break;
                if (g.statFor(c) != null) gems[gi++] = new Gem.Socketed(g, 2);
            }
            Upgrades.setGems(s, gems);
            Upgrades.decorate(s);
            var mods1 = s.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
            var lore1 = s.getData(DataComponentTypes.LORE);
            var name1 = s.getData(DataComponentTypes.ITEM_NAME);
            Upgrades.decorate(s);
            Upgrades.decorate(s);
            boolean same = Objects.equals(mods1, s.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS))
                    && Objects.equals(lore1, s.getData(DataComponentTypes.LORE)) && Objects.equals(name1, s.getData(DataComponentTypes.ITEM_NAME));
            // a rebuilt item (what ItemModule.refresh does) plus the hook must come out identical
            ItemStack fresh = ItemModule.get().template(d.id, 1);
            var pdc = s.getPersistentDataContainer();
            fresh.editPersistentDataContainer(f -> {
                String pre = pdc.get(Upgrades.PREFIX, PersistentDataType.STRING);
                String gm = pdc.get(Upgrades.GEMS, PersistentDataType.STRING);
                if (pre != null) f.set(Upgrades.PREFIX, PersistentDataType.STRING, pre);
                if (gm != null) f.set(Upgrades.GEMS, PersistentDataType.STRING, gm);
            });
            Consumer<ItemStack> h = ItemModule.DECORATE;
            if (h != null) h.accept(fresh);
            boolean refreshed = Objects.equals(mods1, fresh.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS))
                    && Objects.equals(lore1, fresh.getData(DataComponentTypes.LORE));
            long ours = mods1 == null ? 0 : mods1.modifiers().stream().filter(m -> m.modifier().getKey().getKey().startsWith("rf_")).count();
            boolean ok = same && refreshed;
            if (!ok) fails++;
            log.info("EVENTYR-REFORGETEST " + (ok ? "OK " : "FAIL ") + d.id + " (" + c + ", " + d.rarity + "): idempotent=" + same
                    + " refresh=" + refreshed + " our_modifiers=" + ours + " stats=" + Upgrades.stats(s));
        }
        // bad data: unknown gem kind, bad grade, unknown prefix
        if (!picks.isEmpty()) {
            ItemStack s = ItemModule.get().template(picks.get(0).id, 1);
            s.editPersistentDataContainer(pdc -> {
                pdc.set(Upgrades.GEMS, PersistentDataType.STRING, "bogus:1,garnet:9,,-,sapphire:0");
                pdc.set(Upgrades.PREFIX, PersistentDataType.STRING, "no_such_prefix");
            });
            try {
                Upgrades.decorate(s);
                log.info("EVENTYR-REFORGETEST OK bad data ignored: stats=" + Upgrades.stats(s));
            } catch (RuntimeException ex) {
                fails++;
                log.warning("EVENTYR-REFORGETEST FAIL bad data threw " + ex);
            }
        }
        // roll odds per rarity (quality shares over 20000 rolls)
        Random r = new Random(7);
        for (String rar : List.of("common", "rare", "legendary")) {
            int[] q = new int[4];
            for (int i = 0; i < 20000; i++) q[Prefix.roll(Category.MELEE, rar, null, r).quality()]++;
            log.info("EVENTYR-REFORGETEST rolls " + rar + ": fine " + q[1] / 200 + "% superb " + q[2] / 200 + "% masterwork " + q[3] / 200 + "%");
        }
        log.info("EVENTYR-REFORGETEST done, " + fails + " failures");
    }
}
