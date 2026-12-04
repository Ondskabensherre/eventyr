package dk.ondskabensherre.eventyr.quest;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.loot.Mythics;
import dk.ondskabensherre.eventyr.recipe.RecipeModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.WrittenBookContent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Side quests (content/quests.json). A quest lectern hands out a scroll; progress lives in the player's PDC (the scroll
 * mirrors it in its lore and can be re-fetched from the lectern). Steps: kill, collect (counted from the inventory),
 * visit (structure), deliver (right-click the quest's lectern holding the item), craft and kill_boss (everyone who hurt
 * the boss in its last 30 s). Completing the last step pays the reward and records the advancement.
 */
public final class QuestModule implements Module, Listener {

    private static final NamespacedKey ACTIVE = Keys.key("quests");
    private static final NamespacedKey DONE = Keys.key("quests_done");
    private static final NamespacedKey SCROLL = Keys.key("quest");
    private static final NamespacedKey OWNER = Keys.key("quest_owner");
    private static final long BOSS_CREDIT_MS = 30_000;
    private static final double SHARE_RANGE = 32;
    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final TextColor INK = TextColor.color(0x3B2A1A);
    private static final TextColor RUBRIC = TextColor.color(0x8A1C1C);

    private volatile Map<String, QuestDef> quests = Map.of();
    private volatile Set<String> bosses = Set.of();
    /** Boss id → arena structure id. */
    private volatile Map<String, String> arenas = Map.of();
    /** Boss uuid → player uuid → last time that player hurt it. */
    private final Map<UUID, Map<UUID, Long>> bossDamage = new HashMap<>();
    private final Set<UUID> pendingCollect = new HashSet<>();
    private BukkitTask task;

    /** Mutable progress of one active quest. */
    private static final class Progress {
        int step;
        int count;

        Progress(int step, int count) {
            this.step = step;
            this.count = count;
        }
    }

    public static QuestModule get() {
        return Eventyr.get().module(QuestModule.class);
    }

    @Override
    public void enable() {
        index();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.quest.QuestModule").runTaskTimer(Eventyr.get(), this::tick, 40L, 40L);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        bossDamage.clear();
    }

    @Override
    public void reload() {
        index();
        for (Player p : Bukkit.getOnlinePlayers()) for (String id : active(p).keySet()) refreshScrolls(p, id);
    }

    private void index() {
        Map<String, QuestDef> m = new LinkedHashMap<>();
        for (QuestDef q : Eventyr.get().content().parse("quests", QuestDef.class)) if (q.id != null) m.put(q.id, q);
        quests = m;
        Set<String> b = new HashSet<>();
        Map<String, String> a = new HashMap<>();
        JsonElement raw = Eventyr.get().content().raw("bosses");
        if (raw != null && raw.isJsonArray()) {
            for (JsonElement e : raw.getAsJsonArray()) {
                if (!e.isJsonObject() || !e.getAsJsonObject().has("id")) continue;
                String id = e.getAsJsonObject().get("id").getAsString();
                b.add(id);
                JsonElement arena = e.getAsJsonObject().get("arena");
                if (arena != null && !arena.isJsonNull()) a.put(id, arena.getAsString());
            }
        }
        bosses = b;
        arenas = a;
    }

    public Map<String, QuestDef> quests() {
        return quests;
    }

    // ------------------------------------------------------------------ player state (PDC)

    private static Map<String, Progress> active(Player p) {
        Map<String, Progress> out = new LinkedHashMap<>();
        String raw = p.getPersistentDataContainer().get(ACTIVE, PersistentDataType.STRING);
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(",")) {
            String[] f = part.split(":");
            if (f.length != 3) continue;
            try {
                out.put(f[0], new Progress(Integer.parseInt(f[1]), Integer.parseInt(f[2])));
            } catch (NumberFormatException ignored) {
                // corrupt entry: dropped on next save
            }
        }
        return out;
    }

    private static void store(Player p, Map<String, Progress> map) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Progress> e : map.entrySet()) parts.add(e.getKey() + ":" + e.getValue().step + ":" + e.getValue().count);
        if (parts.isEmpty()) p.getPersistentDataContainer().remove(ACTIVE);
        else p.getPersistentDataContainer().set(ACTIVE, PersistentDataType.STRING, String.join(",", parts));
    }

    private static Set<String> done(Player p) {
        String raw = p.getPersistentDataContainer().get(DONE, PersistentDataType.STRING);
        Set<String> out = new LinkedHashSet<>();
        if (raw != null && !raw.isEmpty()) out.addAll(List.of(raw.split(",")));
        return out;
    }

    /** Whether this player finished the quest. */
    public static boolean isDone(Player p, String questId) {
        return done(p).contains(questId);
    }

    /** Whether this player has the quest in progress. */
    public static boolean isActive(Player p, String questId) {
        return active(p).containsKey(questId);
    }

    /** True when the player's current step of this quest is a delivery to its lectern. */
    public boolean awaitsDelivery(Player p, String questId) {
        QuestDef q = quests.get(questId);
        Progress pr = active(p).get(questId);
        return q != null && pr != null && pr.step < q.steps.size() && "deliver".equals(q.steps.get(pr.step).type);
    }

    // ------------------------------------------------------------------ lecterns and scrolls

    /** The written book shown on a quest lectern. */
    public ItemStack lecternBook(String questId) {
        QuestDef q = quests.get(questId);
        if (q == null) return null;
        ItemStack book = ItemStack.of(Material.WRITTEN_BOOK);
        String title = q.name.length() > 32 ? q.name.substring(0, 32) : q.name;
        Component first = Component.text(q.name + "\n\n", RUBRIC, TextDecoration.BOLD)
                .append(Component.text(q.description == null ? "" : q.description, INK).decoration(TextDecoration.BOLD, false));
        TextComponent.Builder second = Component.text().append(Component.text("What must be done\n\n", RUBRIC, TextDecoration.BOLD));
        int n = 1;
        for (QuestDef.Step s : q.steps) {
            second.append(Component.text(n++ + ". ", RUBRIC)).append(Component.text(s.text + "\n", INK));
        }
        Component third = Component.text("Lay your hand on the lectern to take up this task.\n\n", INK)
                .append(Component.text("Bring offerings to this same lectern when the task asks for them.", NamedTextColor.DARK_GRAY, TextDecoration.ITALIC));
        book.setData(DataComponentTypes.WRITTEN_BOOK_CONTENT, WrittenBookContent.writtenBookContent(title, "Unknown")
                .addPage(first).addPage(second.build()).addPage(third).build());
        return book;
    }

    /**
     * Right-click on a quest lectern. Delivers the held item when the quest is waiting for it (returns true: the click
     * is consumed); otherwise starts the quest or hands back a lost scroll and lets the book open (returns false).
     */
    public boolean onLectern(Player p, String questId) {
        QuestDef q = quests.get(questId);
        if (q == null) return false;
        Map<String, Progress> map = active(p);
        Progress pr = map.get(questId);
        if (pr == null) {
            if (isDone(p, questId)) {
                p.sendActionBar(Component.text("You have already finished " + q.name + ".", NamedTextColor.GRAY));
                return false;
            }
            start(p, q);
            return false;
        }
        QuestDef.Step step = pr.step < q.steps.size() ? q.steps.get(pr.step) : null;
        if (step != null && "deliver".equals(step.type)) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (matchesItem(step.target, hand)) {
                int take = Math.min(hand.getAmount(), step.need() - pr.count);
                hand.setAmount(hand.getAmount() - take);
                p.getWorld().playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_FRAME_FILL, 1f, 0.8f);
                p.getWorld().spawnParticle(Particle.ENCHANT, p.getLocation().add(0, 1.2, 0), 40, 0.6, 0.4, 0.6, 0.6);
                add(p, q, map, pr, take);
                return true;
            }
            p.sendActionBar(Component.text(step.text, NamedTextColor.YELLOW));
        }
        if (!hasScroll(p, questId)) giveScroll(p, q, pr);
        return false;
    }

    private void start(Player p, QuestDef q) {
        Map<String, Progress> map = active(p);
        boolean first = map.isEmpty() && done(p).isEmpty();
        Progress pr = new Progress(0, 0);
        map.put(q.id, pr);
        store(p, map);
        giveScroll(p, q, pr);
        if (first) AdvancementModule.event(p, "quest_started");
        p.showTitle(Title.title(Component.text(q.name, GOLD), Component.text("Quest accepted", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(700))));
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.8f);
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.6f, 1.2f);
        checkCollect(p, q.id);
    }

    private void giveScroll(Player p, QuestDef q, Progress pr) {
        ItemStack s = ItemStack.of(Material.PAPER);
        s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        s.setData(DataComponentTypes.ITEM_MODEL, net.kyori.adventure.key.Key.key("eventyr", "quest_scroll"));
        s.editPersistentDataContainer(pdc -> {
            pdc.set(SCROLL, PersistentDataType.STRING, q.id);
            pdc.set(OWNER, PersistentDataType.STRING, p.getUniqueId().toString());
        });
        dress(s, q, pr);
        for (ItemStack left : p.getInventory().addItem(s).values()) p.getWorld().dropItem(p.getLocation(), left);
    }

    private void dress(ItemStack s, QuestDef q, Progress pr) {
        s.setData(DataComponentTypes.ITEM_NAME, Component.text("Quest: " + q.name, GOLD));
        List<Component> lore = new ArrayList<>();
        for (String line : ItemModule.wrap(q.description == null ? "" : q.description, 38)) {
            lore.add(plain(line, NamedTextColor.GRAY).decorate(TextDecoration.ITALIC));
        }
        lore.add(Component.empty());
        for (int i = 0; i < q.steps.size(); i++) {
            QuestDef.Step st = q.steps.get(i);
            if (i < pr.step) {
                lore.add(plain("✔ " + st.text, NamedTextColor.DARK_GREEN));
            } else if (i == pr.step) {
                String count = st.need() > 1 ? " (" + Math.min(pr.count, st.need()) + "/" + st.need() + ")" : "";
                lore.add(plain("▶ " + st.text + count, NamedTextColor.YELLOW));
            } else {
                lore.add(plain("• " + st.text, NamedTextColor.DARK_GRAY));
            }
        }
        lore.add(Component.empty());
        lore.add(plain("Right-click to read your progress", NamedTextColor.DARK_GRAY));
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
    }

    private static Component plain(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static String scrollQuest(ItemStack s) {
        if (s == null || s.getType() != Material.PAPER || !s.hasItemMeta()) return null;
        return s.getPersistentDataContainer().get(SCROLL, PersistentDataType.STRING);
    }

    private static boolean hasScroll(Player p, String questId) {
        for (ItemStack s : p.getInventory().getContents()) if (questId.equals(scrollQuest(s))) return true;
        return false;
    }

    private void refreshScrolls(Player p, String questId) {
        QuestDef q = quests.get(questId);
        Progress pr = active(p).get(questId);
        if (q == null || pr == null) return;
        for (ItemStack s : p.getInventory().getContents()) if (questId.equals(scrollQuest(s))) dress(s, q, pr);
    }

    private static void removeScrolls(Player p, String questId) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) if (questId.equals(scrollQuest(c[i]))) p.getInventory().setItem(i, null);
    }

    /**
     * Right-clicking a scroll prints the quest log; a scroll from another player offers their quest. Held-item tier
     * (LOW): doors, chests and lecterns clicked with a scroll are used normally.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onUseScroll(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        String id = scrollQuest(e.getItem());
        QuestDef q = id == null ? null : quests.get(id);
        if (q == null) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getType() == Material.LECTERN) return;
        Player p = e.getPlayer();
        if (Input.skip(p) || Input.blockFirst(e)) return;
        e.setCancelled(true);
        Input.claim(p);
        Progress pr = active(p).get(id);
        if (pr == null) {
            if (isDone(p, id)) p.sendMessage(Component.text("You have already finished " + q.name + ".", NamedTextColor.GRAY));
            else start(p, q);
            return;
        }
        p.sendMessage(Component.text("━ " + q.name + " ━", GOLD));
        for (int i = 0; i < q.steps.size(); i++) {
            QuestDef.Step st = q.steps.get(i);
            NamedTextColor c = i < pr.step ? NamedTextColor.DARK_GREEN : i == pr.step ? NamedTextColor.YELLOW : NamedTextColor.DARK_GRAY;
            String count = i == pr.step && st.need() > 1 ? " (" + Math.min(pr.count, st.need()) + "/" + st.need() + ")" : "";
            p.sendMessage(Component.text((i < pr.step ? " ✔ " : i == pr.step ? " ▶ " : " • ") + st.text + count, c));
        }
        QuestDef.Step cur = pr.step < q.steps.size() ? q.steps.get(pr.step) : null;
        String place = cur == null ? null : "visit".equals(cur.type) ? cur.target : "kill_boss".equals(cur.type) ? arenas.get(cur.target) : null;
        if (place != null) rumor(p, place);
        dress(e.getItem(), q, pr);
    }

    /** "Rumor has it": rough direction and distance to the nearest generated copy of a structure. */
    private static void rumor(Player p, String structureId) {
        StructureModule sm = StructureModule.get();
        if (sm == null) return;
        Location at = sm.nearest(structureId, p.getLocation());
        if (at == null) {
            p.sendMessage(Component.text("  No one has found " + sm.name(structureId) + " yet. Keep exploring.", NamedTextColor.DARK_GRAY, TextDecoration.ITALIC));
            return;
        }
        double dx = at.getX() - p.getX(), dz = at.getZ() - p.getZ();
        int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz) / 50.0) * 50;
        String[] dirs = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        double deg = Math.toDegrees(Math.atan2(-dx, dz));
        String dir = dirs[(int) Math.floorMod(Math.round(deg / 45.0), 8L)];
        p.sendMessage(Component.text("  Rumor has it " + sm.name(structureId) + " lies "
                + (dist <= 50 ? "very close" : "about " + dist + " blocks " + dir) + ".", NamedTextColor.GRAY, TextDecoration.ITALIC));
    }

    // ------------------------------------------------------------------ progress

    /** Adds progress to the current step of one quest and advances/completes as needed. */
    private void add(Player p, QuestDef q, Map<String, Progress> map, Progress pr, int amount) {
        if (amount <= 0 || pr.step >= q.steps.size()) return;
        QuestDef.Step st = q.steps.get(pr.step);
        pr.count += amount;
        if (pr.count >= st.need()) {
            pr.step++;
            pr.count = 0;
            if (pr.step >= q.steps.size()) {
                map.remove(q.id);
                store(p, map);
                complete(p, q);
                return;
            }
            store(p, map);
            QuestDef.Step next = q.steps.get(pr.step);
            p.sendMessage(Component.text("✔ " + st.text, NamedTextColor.DARK_GREEN)
                    .append(Component.text("  Next: " + next.text, NamedTextColor.YELLOW)));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 0.7f);
            refreshScrolls(p, q.id);
            checkCollect(p, q.id);
            return;
        }
        store(p, map);
        p.sendActionBar(Component.text(q.name + ": ", GOLD)
                .append(Component.text(st.text + " (" + pr.count + "/" + st.need() + ")", NamedTextColor.YELLOW)));
        refreshScrolls(p, q.id);
    }

    /** Applies {@code amount} to every active quest whose current step has this type and accepts this target. */
    private void progress(Player p, String type, java.util.function.Predicate<String> target, int amount) {
        Map<String, Progress> map = active(p);
        for (Map.Entry<String, Progress> e : new ArrayList<>(map.entrySet())) {
            QuestDef q = quests.get(e.getKey());
            Progress pr = e.getValue();
            if (q == null || pr.step >= q.steps.size()) continue;
            QuestDef.Step st = q.steps.get(pr.step);
            if (type.equals(st.type) && target.test(st.target)) add(p, q, map, pr, amount);
        }
    }

    /**
     * A quest that was shortened in content while a player was on a later step (2026-11-03: quests cut to <= 3 steps)
     * counts as done: they already did more than the new quest asks. Checked on join.
     */
    @org.bukkit.event.EventHandler
    public void onJoinFinishShortened(org.bukkit.event.player.PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Map<String, Progress> map = active(p);
        for (Map.Entry<String, Progress> en : new ArrayList<>(map.entrySet())) {
            QuestDef q = quests.get(en.getKey());
            if (q == null || en.getValue().step < q.steps.size()) continue;
            map.remove(q.id);
            store(p, map);
            complete(p, q);
        }
    }

    private void complete(Player p, QuestDef q) {
        removeScrolls(p, q.id);
        Set<String> d = done(p);
        d.add(q.id);
        p.getPersistentDataContainer().set(DONE, PersistentDataType.STRING, String.join(",", d));
        String rewardId = q.reward != null && q.reward.startsWith("eventyr:") ? q.reward.substring(8) : null;
        String give = rewardId == null ? null : Mythics.rewardFor(rewardId);
        ItemModule items = ItemModule.get();
        ItemStack reward = null;
        if (items != null) reward = rewardId == null ? items.resolve(q.reward, 1) : give == null ? null : items.create(give, 1);
        if (reward != null) for (ItemStack left : p.getInventory().addItem(reward).values()) p.getWorld().dropItem(p.getLocation(), left);
        if (rewardId != null && give != null && !give.equals(rewardId)) {
            p.sendMessage(Component.text("The prize of this tale already has a bearer; you are given something else of worth.", NamedTextColor.GRAY));
        }
        if (q.xp > 0) p.giveExp(q.xp);
        AdvancementModule.criterion(p, "quest:" + q.id);
        AdvancementModule.addUnique(p, "unique_quests", q.id);
        p.showTitle(Title.title(Component.text("Quest complete", GOLD), Component.text(q.name, NamedTextColor.WHITE),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(3500), Duration.ofMillis(1000))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.4);
        Bukkit.broadcast(Component.text(p.getName() + " completed the quest ", NamedTextColor.GRAY)
                .append(Component.text(q.name, GOLD)).append(Component.text(".", NamedTextColor.GRAY)));
    }

    // ------------------------------------------------------------------ step sources

    /** Visiting a structure (called by the structure module when a player enters one). */
    public void onVisit(Player p, String structureId) {
        progress(p, "visit", structureId::equals, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        if (dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(e.getEntity())) { bossDamage.remove(e.getEntity().getUniqueId()); return; }
        LivingEntity dead = e.getEntity();
        String mobId = dead.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        Map<UUID, Long> hurt = bossDamage.remove(dead.getUniqueId());
        if (mobId != null && bosses.contains(mobId)) {
            Set<Player> credit = new LinkedHashSet<>();
            long now = System.currentTimeMillis();
            if (hurt != null) {
                for (Map.Entry<UUID, Long> h : hurt.entrySet()) {
                    Player p = Bukkit.getPlayer(h.getKey());
                    if (p != null && now - h.getValue() <= BOSS_CREDIT_MS) credit.add(p);
                }
            }
            if (dead.getKiller() != null) credit.add(dead.getKiller());
            for (Player p : credit) progress(p, "kill_boss", mobId::equals, 1);
            return;
        }
        Player killer = dead.getKiller();
        if (killer == null) return;
        String vanilla = dead.getType().getKey().toString();
        java.util.function.Predicate<String> match = t -> mobId != null ? mobId.equals(t) : vanilla.equals(t.toLowerCase(Locale.ROOT));
        Set<Player> credit = new LinkedHashSet<>();
        credit.add(killer);
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(killer.getName());
        if (team != null) {
            for (Player o : dead.getLocation().getNearbyPlayers(SHARE_RANGE)) if (team.hasEntry(o.getName())) credit.add(o);
        }
        for (Player p : credit) progress(p, "kill", match, 1);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onBossHurt(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        String mobId = victim.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (mobId == null || !bosses.contains(mobId)) return;
        Player p = attacker(e.getDamager());
        if (p != null) bossDamage.computeIfAbsent(victim.getUniqueId(), k -> new HashMap<>()).put(p.getUniqueId(), System.currentTimeMillis());
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (damager instanceof Tameable t && t.getOwner() instanceof Player p) return p;
        return null;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onCraft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack result = e.getCurrentItem();
        if (result == null || result.isEmpty()) return;
        onCrafted(p, result);
    }

    /** Counts a crafted item for craft steps (also called by the recipe module for crafts it performs itself). */
    public void onCrafted(Player p, ItemStack result) {
        int amount = Math.max(1, result.getAmount());
        progress(p, "craft", t -> matchesItem(t, result), amount);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !pendingCollect.add(p.getUniqueId())) return;
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.quest.QuestModule").runTask(Eventyr.get(), () -> {
            pendingCollect.remove(p.getUniqueId());
            checkCollect(p, null);
        });
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) checkCollect(p, null);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        bossDamage.values().removeIf(m -> {
            m.values().removeIf(t -> now - t > BOSS_CREDIT_MS * 4);
            return m.isEmpty();
        });
        for (Player p : Bukkit.getOnlinePlayers()) checkCollect(p, null);
    }

    /** Collect steps count matching items in the inventory; enough of them completes the step. */
    private void checkCollect(Player p, String only) {
        if (!p.isOnline()) return;
        Map<String, Progress> map = active(p);
        for (Map.Entry<String, Progress> e : new ArrayList<>(map.entrySet())) {
            if (only != null && !only.equals(e.getKey())) continue;
            QuestDef q = quests.get(e.getKey());
            Progress pr = e.getValue();
            if (q == null || pr.step >= q.steps.size()) continue;
            QuestDef.Step st = q.steps.get(pr.step);
            if (!"collect".equals(st.type)) continue;
            int have = 0;
            for (ItemStack s : p.getInventory().getStorageContents()) if (matchesItem(st.target, s)) have += s.getAmount();
            have = Math.min(have, st.need());
            if (have == pr.count) continue;
            if (have < pr.count) {
                pr.count = have;
                store(p, map);
                refreshScrolls(p, q.id);
            } else {
                add(p, q, map, pr, have - pr.count);
            }
        }
    }

    /** "eventyr:x" matches by Eventyr id, "minecraft:x" only plain vanilla stacks of that item. */
    private static boolean matchesItem(String target, ItemStack s) {
        if (target == null || s == null || s.isEmpty()) return false;
        if (target.startsWith("eventyr:")) return target.substring(8).equals(ItemModule.idOf(s));
        if (RecipeModule.isEventyr(s)) return false;
        String key = target.contains(":") ? target : "minecraft:" + target;
        return s.getType().getKey().toString().equals(key.toLowerCase(Locale.ROOT));
    }

    /** Owner of a quest scroll (null if it is not one). */
    public static UUID scrollOwner(ItemStack s) {
        if (scrollQuest(s) == null) return null;
        String raw = s.getPersistentDataContainer().get(OWNER, PersistentDataType.STRING);
        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
