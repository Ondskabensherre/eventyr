package dk.ondskabensherre.eventyr.weekly;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.bounty.BossBounties;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.title.TitleModule;
import dk.ondskabensherre.eventyr.trophy.TrophyModule;
import io.papermc.paper.command.brigadier.Commands;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.logging.Level;

/** The six-goal board and short progress pings. Every reward starts as a durable receipt-backed obligation. */
public final class WeeklyModule implements Module, Listener {
    private record Ping(BossBar bar, long until) {}
    private WeeklyLedger ledger;
    private BukkitTask task;
    private final Map<UUID, Ping> pings = new HashMap<>();
    private final Map<UUID, Location> last = new HashMap<>();
    public static WeeklyModule get() { return Eventyr.get() == null ? null : Eventyr.get().module(WeeklyModule.class); }
    @Override public void enable() {
        try { ledger = new WeeklyLedger(Eventyr.get().getDataPath().resolve("weekly-challenges.json")); }
        catch (IOException e) { throw new IllegalStateException("Weekly challenges could not load safely", e); }
        refresh();
        TitleModule.register("weekly_wayfarer", "Weekly Wayfarer", "#FFD36E", "Claim challenge 3 on /weekly.");
        TitleModule.register("sixfold_challenger", "Sixfold Challenger", "#DCA6FF", "Claim all six challenges in one week.");
        task = Bukkit.getScheduler().runTaskTimer(Eventyr.get(), this::tick, 20, 20);
        CommandHub.register(Commands.literal("weekly").executes(c -> {
            if (c.getSource().getExecutor() instanceof Player p) show(p);
            return 1;
        }).then(Commands.literal("claim").executes(c -> {
            if (c.getSource().getExecutor() instanceof Player p) claim(p, -1);
            return 1;
        }).then(Commands.argument("slot", IntegerArgumentType.integer(1, 6)).executes(c -> {
            if (c.getSource().getExecutor() instanceof Player p) claim(p, IntegerArgumentType.getInteger(c, "slot") - 1);
            return 1;
        }))).then(Commands.literal("trail").executes(c -> {
            if (c.getSource().getExecutor() instanceof Player p) trail(p);
            return 1;
        })), "Six weekly challenges: shared goals, personal goals, claims and cosmetic trails");
    }
    @Override public void disable() {
        if (task != null) task.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) hide(p);
        pings.clear(); last.clear();
    }
    private void refresh() { ledger.reset(ZonedDateTime.now(), new Random()); }
    public static boolean clean(Player p) {
        TrophyModule trophy = TrophyModule.get();
        return trophy != null && trophy.clean(p);
    }
    /** Call only at the accepted real gameplay source, after practice/test/command-spawn guards. */
    public static void event(String metric, int value, String detail, Collection<Player> party, String receipt) {
        WeeklyModule m = get();
        if (m == null) return;
        List<Player> clean = party.stream().filter(WeeklyModule::clean).distinct().toList();
        if (clean.isEmpty()) return;
        try {
            m.refresh();
            List<Integer> changed = m.ledger.record(metric, value, detail, clean.stream().map(Player::getUniqueId).toList(), receipt);
            for (int slot : changed) {
                Challenges.Goal g = m.ledger.goals().get(slot);
                for (Player p : g.group() ? Bukkit.getOnlinePlayers() : clean) m.ping(p, g);
            }
        } catch (RuntimeException e) { m.failure(e); }
    }
    public static void event(Player p, String metric, int value) {
        if (p != null) event(metric, value, null, List.of(p), UUID.randomUUID().toString());
    }
    public static void encounter(String metric, Collection<UUID> players, String receipt, String detail) {
        event(metric, 1, detail, players.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList(), receipt);
    }
    public List<Component> lines(Player p) {
        refresh();
        List<Component> out = new ArrayList<>();
        out.add(Component.text("Weekly challenges | " + ledger.week() + " | Monday 06:00 server time", NamedTextColor.GOLD));
        List<Challenges.Goal> goals = ledger.goals();
        for (int i = 0; i < goals.size(); i++) {
            Challenges.Goal g = goals.get(i);
            int have = ledger.progress(g, p.getUniqueId());
            boolean paid = ledger.claimed(p.getUniqueId(), i);
            String reward = "16-emerald pouch" + ((i == 0 || i == 3) ? " + 1 Armor Token" : i == 2 ? " + title" : i == 5 ? " + gold trail" : "");
            out.add(Component.text((i + 1) + ". [" + (g.group() ? "Group" : "Personal") + "] " + g.label() + " "
                + have + "/" + g.target() + (paid ? " [claimed]" : " | " + reward),
                paid ? NamedTextColor.DARK_GREEN : have >= g.target() ? NamedTextColor.GREEN : NamedTextColor.YELLOW)
                .clickEvent(ClickEvent.runCommand("/weekly claim " + (i + 1))));
        }
        out.add(Component.text("/weekly claim [1-6] | first claim: this week's Challenger crest | all 6: rare prism trail + title", NamedTextColor.AQUA));
        out.add(Component.text("Group goals are shared by everyone. /weekly trail cycles unlocked trails/off.", NamedTextColor.GRAY));
        return out;
    }
    public void show(Player p) { lines(p).forEach(p::sendMessage); sync(p); }
    private void claim(Player p, int selected) {
        if (!clean(p)) { p.sendMessage(Component.text("Claims require clean play outside practice and minigames.", NamedTextColor.RED)); return; }
        try {
            refresh();
            int count = 0;
            for (int i = 0; i < 6; i++) if ((selected < 0 || selected == i) && ledger.claim(p.getUniqueId(), i, ledger.week())) count++;
            deliver(); sync(p);
            p.sendMessage(Component.text(count == 0 ? "No new completed challenges to claim." : "Claimed " + count + " challenge(s). Rewards are queued safely for delivery.", NamedTextColor.GOLD));
            show(p);
        } catch (RuntimeException e) { failure(e); p.sendMessage(Component.text("Weekly storage is unavailable; claims stay protected. Tell the owner.", NamedTextColor.RED)); }
    }
    private static ItemStack cosmetic(Material material, String name, List<Component> lore) {
        ItemStack item = ItemStack.of(material);
        item.editMeta(meta -> { meta.displayName(Component.text(name, NamedTextColor.GOLD)); meta.lore(lore); });
        return item;
    }
    static ItemStack pouch() {
        ItemStack item = cosmetic(Material.RABBIT_HIDE, "Weekly Emerald Pouch", List.of(Component.text("Right-click for 16 emeralds. Keep until there is room.", NamedTextColor.GRAY)));
        item.editPersistentDataContainer(pdc -> pdc.set(Keys.key("weekly_pouch"), PersistentDataType.BYTE, (byte)1));
        return item;
    }
    private void deliver() {
        for (WeeklyLedger.Reward r : ledger.pending()) {
            UUID player = UUID.fromString(r.player());
            List<ItemStack> goods = new ArrayList<>(); goods.add(pouch());
            if (r.crest()) {
                ItemStack crest = cosmetic(Material.PAPER, "Challenger Crest | " + r.week(), List.of(
                    Component.text("Weekly Challenger - week of " + r.week(), NamedTextColor.LIGHT_PURPLE),
                    Component.text("A cosmetic keepsake. No combat bonuses.", NamedTextColor.GRAY)));
                crest.editPersistentDataContainer(pdc -> pdc.set(Keys.key("weekly_crest"), PersistentDataType.STRING, r.week()));
                goods.add(crest);
            }
            // Each destination has its own durable receipt, so a crash between writes can safely replay this outbox.
            if (!CrateModule.queueItems(player, r.receipt(), goods)) continue;
            if (r.tokens() > 0 && !BossBounties.weeklyTokens(player, r.receipt(), r.tokens())) continue;
            ledger.delivered(r.receipt());
        }
    }
    private void sync(Player p) {
        for (String title : List.of("weekly_wayfarer", "sixfold_challenger"))
            if (ledger.cosmetics(p.getUniqueId()).contains(title)) TitleModule.grant(p, title);
    }
    private void trail(Player p) {
        Set<String> owned = ledger.cosmetics(p.getUniqueId());
        List<String> choices = new ArrayList<>(List.of("off"));
        if (owned.contains("gold_trail")) choices.add("gold_trail");
        if (owned.contains("prism_trail")) choices.add("prism_trail");
        String current = p.getPersistentDataContainer().getOrDefault(Keys.key("weekly_trail"), PersistentDataType.STRING, "off");
        String next = choices.get((choices.indexOf(current) + 1) % choices.size());
        p.getPersistentDataContainer().set(Keys.key("weekly_trail"), PersistentDataType.STRING, next);
        p.sendMessage(Component.text("Weekly trail: " + next.replace('_', ' ') + ". Unlock gold with challenge 6, prism with all six.", NamedTextColor.AQUA));
    }
    private void ping(Player p, Challenges.Goal g) {
        hide(p);
        int have = ledger.progress(g, p.getUniqueId());
        BossBar bar = BossBar.bossBar(Component.text("Weekly: " + g.label() + " " + have + "/" + g.target()),
            Math.min(1f, have / (float)g.target()), have >= g.target() ? BossBar.Color.GREEN : BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        p.showBossBar(bar); pings.put(p.getUniqueId(), new Ping(bar, System.currentTimeMillis() + 4000));
    }
    private void hide(Player p) { Ping old = pings.remove(p.getUniqueId()); if (old != null) p.hideBossBar(old.bar()); }
    private void tick() {
        try { refresh(); deliver(); } catch (RuntimeException e) { failure(e); }
        for (Player p : Bukkit.getOnlinePlayers()) {
            Ping ping = pings.get(p.getUniqueId());
            if (ping != null && ping.until() <= System.currentTimeMillis()) hide(p);
            sync(p);
            String trail = p.getPersistentDataContainer().getOrDefault(Keys.key("weekly_trail"), PersistentDataType.STRING, "off");
            Location at = p.getLocation(), previous = last.put(p.getUniqueId(), at);
            if (!ledger.cosmetics(p.getUniqueId()).contains(trail) || !clean(p) || previous == null
                || previous.getWorld() != at.getWorld() || previous.distanceSquared(at) < .09) continue;
            p.getWorld().spawnParticle(trail.equals("prism_trail") ? Particle.END_ROD : Particle.WAX_ON, at.clone().add(0, .15, 0), 3, .15, .08, .15, .005);
        }
    }
    @EventHandler public void quit(PlayerQuitEvent e) { hide(e.getPlayer()); last.remove(e.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.HIGH) public void openPouch(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick() || e.getItem() == null
            || !e.getItem().getPersistentDataContainer().has(Keys.key("weekly_pouch"), PersistentDataType.BYTE)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!clean(p)) return;
        // Simulate consuming the pouch and fitting its emeralds; no ground drops or lost overflow.
        ItemStack[] before = p.getInventory().getStorageContents();
        Inventory trial = Bukkit.createInventory(null, 36);
        for (int i = 0; i < before.length; i++) if (before[i] != null) trial.setItem(i, before[i].clone());
        int hand = p.getInventory().getHeldItemSlot();
        ItemStack held = trial.getItem(hand);
        if (held == null || !held.getPersistentDataContainer().has(Keys.key("weekly_pouch"), PersistentDataType.BYTE)) return;
        held.setAmount(held.getAmount() - 1);
        if (!trial.addItem(ItemStack.of(Material.EMERALD, 16)).isEmpty()) {
            p.sendMessage(Component.text("Make room for 16 emeralds first. Your pouch is safe.", NamedTextColor.YELLOW)); return;
        }
        p.getInventory().setStorageContents(trial.getStorageContents());
        p.saveData(); p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .6f, 1.4f);
    }
    private boolean warned;
    private void failure(RuntimeException e) {
        if (!warned) { warned = true; Eventyr.get().getLogger().log(Level.SEVERE, "Weekly challenge storage failed; refusing unsafe writes", e); }
    }
}
