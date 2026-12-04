package dk.ondskabensherre.eventyr.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.journal.Hooks;
import dk.ondskabensherre.eventyr.util.ActionBar;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.RayTraceResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Look-at info (WAILA for vanilla clients): aim at a block or creature and a per-player boss bar at the top of the
 * screen names it, says what tool a block needs and shows a creature's tier and health. Each player is ray-traced
 * every 3 ticks (players are spread over the ticks); the text is only rebuilt when the target or its health changes.
 * /hud look on|off, /hud position top|actionbar.
 */
public final class LookHudModule implements Module, Listener {

    private static final NamespacedKey OFF = Keys.key("hud_look_off");
    /** Players who asked for the old full bar (/hud look full); everyone else gets the compact line. */
    private static final NamespacedKey FULL = Keys.key("hud_look_full");
    private static final NamespacedKey ACTIONBAR = Keys.key("hud_look_actionbar");
    private static final NamespacedKey CORPSE = Keys.key("corpse");
    private static final NamespacedKey CORPSE_ITEMS = Keys.key("corpse_items");
    private static final NamespacedKey CORPSE_CREATED = Keys.key("corpse_created");
    private static final int PERIOD = 3;
    private static final int HIDE_AFTER = 10;
    private static final double BLOCK_RANGE = 6;
    private static final double ENTITY_RANGE = 24;
    private static final TextColor SEP = TextColor.color(0x707070);
    private static final TextColor NAME = TextColor.color(0xF0F0F0);
    private static final TextColor TIER = TextColor.color(0xFFC94A);
    private static final TextColor HEART = TextColor.color(0xFF5A5A);
    private static final TextColor OK = TextColor.color(0x6CD06C);
    private static final TextColor BAD = TextColor.color(0xFF6A5A);
    private static final TextColor HINT = TextColor.color(0xA8A8A8);

    private final Map<UUID, State> states = new HashMap<>();
    private final Map<String, Mob> mobs = new HashMap<>();
    private final Set<String> bosses = new HashSet<>();
    private BukkitTask task;
    private long tick;

    private static final class State {
        final BossBar bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS);
        boolean shown;
        Target last;
        long lastSeen;
        Material block;                 // the block last looked at (compact line shows its icon)
    }

    private record Mob(String name, int tier) {}

    private record Target(String key, Component text, float progress, BossBar.Color color, boolean boss) {}

    @Override
    public void enable() {
        index();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.hud.LookHudModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        CommandHub.register(Commands.literal("hud")
                .then(Commands.literal("look")
                        .then(Commands.literal("on").executes(ctx -> toggle(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> toggle(ctx.getSource(), false)))
                        .then(Commands.literal("full").executes(ctx -> full(ctx.getSource(), true)))
                        .then(Commands.literal("compact").executes(ctx -> full(ctx.getSource(), false))))
                .then(Commands.literal("position")
                        .then(Commands.literal("top").executes(ctx -> position(ctx.getSource(), false)))
                        .then(Commands.literal("actionbar").executes(ctx -> position(ctx.getSource(), true)))), "HUD settings");
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        task = null;
        for (Map.Entry<UUID, State> e : states.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) p.hideBossBar(e.getValue().bar);
        }
        states.clear();
    }

    @Override
    public void reload() {
        index();
        states.values().forEach(s -> s.last = null);
    }

    private void index() {
        mobs.clear();
        bosses.clear();
        Content c = Eventyr.get().content();
        for (String file : List.of("mobs", "bosses")) {
            JsonElement raw = c.raw(file);
            if (raw == null || !raw.isJsonArray()) continue;
            for (JsonElement el : raw.getAsJsonArray()) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!o.has("id")) continue;
                String id = o.get("id").getAsString();
                if (file.equals("bosses")) bosses.add(id);
                else mobs.put(id, new Mob(o.has("name") ? o.get("name").getAsString() : id, o.has("tier") ? o.get("tier").getAsInt() : 0));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        State s = states.remove(e.getPlayer().getUniqueId());
        if (s != null) e.getPlayer().hideBossBar(s.bar);
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        tick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (Math.floorMod(p.getUniqueId().hashCode() + tick, PERIOD) != 0) continue;
            update(p);
        }
    }

    private void update(Player p) {
        State s = states.computeIfAbsent(p.getUniqueId(), k -> new State());
        if(dk.ondskabensherre.eventyr.mythic.WatcherModule.hidesHud(p)){hide(p,s);return;}
        PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (pdc.has(OFF) || p.getGameMode() == GameMode.SPECTATOR) { hide(p, s); return; }
        Target t = target(p, s);
        if (t == null) {
            if (tick - s.lastSeen > HIDE_AFTER) hide(p, s);
            return;
        }
        s.lastSeen = tick;
        if (t.boss || otherBar(p, s)) { hide(p, s); return; }
        s.last = t;
        if (!pdc.has(FULL)) {                                   // compact (default): hearts for creatures, icon for blocks
            if (s.shown) { p.hideBossBar(s.bar); s.shown = false; }
            Component c = compact(t, s);
            if (c != null) ActionBar.hud(p, c);
            return;
        }
        if (pdc.has(ACTIONBAR)) {
            if (s.shown) { p.hideBossBar(s.bar); s.shown = false; }
            ActionBar.hud(p, t.text);
            return;
        }
        s.bar.name(t.text);
        s.bar.progress(Math.max(0f, Math.min(1f, t.progress)));
        s.bar.color(t.color);
        if (!s.shown) { p.showBossBar(s.bar); s.shown = true; }
    }

    /** The compact look-at line: creatures show only their hearts, blocks only their icon (plus a red ✖ if your tool can't harvest it). */
    private static Component compact(Target t, State s) {
        if (t.key().startsWith("e:")) {
            int full = Math.round(Math.max(0f, Math.min(1f, t.progress())) * 10);
            if (full == 0 && t.progress() > 0) full = 1;
            return Component.text("❤".repeat(full), BAD).append(Component.text("❤".repeat(10 - full), TextColor.color(0x3A3A3A)));
        }
        if (t.key().startsWith("b:")) {            // blocks stay quiet unless your tool can't harvest them
            return null;
        }
        return null;                    // corpses and the rest: nothing in compact mode
    }

    private static void hide(Player p, State s) {
        if (s.shown) { p.hideBossBar(s.bar); s.shown = false; }
        s.last = null;
    }

    /** True while another boss bar (a boss fight, an event) is on screen. */
    private static boolean otherBar(Player p, State s) {
        for (BossBar b : p.activeBossBars()) if (b != s.bar) return true;
        return false;
    }

    // ------------------------------------------------------------------ targets

    private Target target(Player p, State s) {
        Location eye = p.getEyeLocation();
        RayTraceResult hit = p.getWorld().rayTrace(eye, eye.getDirection(), ENTITY_RANGE, FluidCollisionMode.NEVER, true, 0.2,
                e -> e != p && targetable(p, e));
        if (hit != null && hit.getHitEntity() != null) return entity(p, hit.getHitEntity(), s);
        Block b = p.getTargetBlockExact((int) BLOCK_RANGE, FluidCollisionMode.NEVER);
        if (b == null || b.getType().isAir()) return null;
        return block(p, b, s);
    }

    private static boolean targetable(Player viewer, Entity e) {
        if (!viewer.canSee(e)) return false;
        if (e instanceof Interaction i) return i.getPersistentDataContainer().has(CORPSE);
        if (!(e instanceof LivingEntity le)) return false;
        if (e instanceof ArmorStand a && (a.isMarker() || a.isInvisible())) return false;
        if (e instanceof Player o && o.getGameMode() == GameMode.SPECTATOR) return false;
        return !le.isInvisible() || le.getPersistentDataContainer().has(CORPSE_ITEMS);
    }

    // ------------------------------------------------------------------ blocks

    private Target block(Player p, Block b, State s) {
        Material m = b.getType();
        s.block = m;
        ItemStack hand = p.getInventory().getItemInMainHand();
        String handId = ItemModule.idOf(hand);
        String key = "b:" + b.getWorld().getName() + b.getX() + "," + b.getY() + "," + b.getZ() + m + "|" + hand.getType() + handId;
        if (s.last != null && key.equals(s.last.key)) return s.last;
        Component ore = dk.ondskabensherre.eventyr.ore.OreModule.lookText(m, hand);
        if (ore != null) return new Target(key, ore, 1f, BossBar.Color.WHITE, false);
        BlockData data = b.getBlockData();
        Component name = Component.translatable(m.getBlockTranslationKey(), NAME);
        Component icon = BlockIcons.icon(m);
        Component text = icon == null ? name : icon.append(Component.text(" ")).append(name);
        BossBar.Color color = BossBar.Color.WHITE;
        String tool = toolKind(m);
        if (m.getHardness() < 0) {
            text = text.append(sep()).append(Component.text("Unbreakable", BAD));
            color = BossBar.Color.RED;
        } else if (data.requiresCorrectToolForDrops()) {
            int tier = requiredTier(m);
            boolean works = data.isPreferredTool(hand);
            String tierName = ItemModule.tierName(tierFor(tier));
            String article = "AEIOU".indexOf(tierName.charAt(0)) >= 0 ? "an " : "a ";
            text = text.append(sep()).append(Component.text("Needs " + article + tierName + " " + (tool == null ? "tool" : tool) + " or better",
                    works ? OK : BAD));
            color = works ? BossBar.Color.GREEN : BossBar.Color.RED;
        } else if (tool != null) {
            boolean right = data.isPreferredTool(hand) && holdsKind(hand, tool);
            text = text.append(sep()).append(Component.text("Faster with a " + tool, right ? OK : HINT));
        }
        return new Target(key, text, 1f, color, false);
    }

    private static String toolKind(Material m) {
        if (Tag.MINEABLE_PICKAXE.isTagged(m)) return "pickaxe";
        if (Tag.MINEABLE_AXE.isTagged(m)) return "axe";
        if (Tag.MINEABLE_SHOVEL.isTagged(m)) return "shovel";
        if (Tag.MINEABLE_HOE.isTagged(m)) return "hoe";
        return null;
    }

    /** Lowest mining tier (0 wood … 4 netherite) that harvests the block, from the vanilla incorrect_for_* tags. */
    private static int requiredTier(Material m) {
        if (!Tag.INCORRECT_FOR_WOODEN_TOOL.isTagged(m)) return 0;
        if (!Tag.INCORRECT_FOR_STONE_TOOL.isTagged(m)) return 1;
        if (!Tag.INCORRECT_FOR_IRON_TOOL.isTagged(m)) return 2;
        if (!Tag.INCORRECT_FOR_DIAMOND_TOOL.isTagged(m)) return 3;
        return 4;
    }

    /** The first Eventyr tier whose tools reach a mining tier (SPEC table 1). */
    private static int tierFor(int miningTier) {
        return switch (miningTier) { case 0 -> 0; case 1 -> 1; case 2 -> 2; case 3 -> 3; default -> 5; };
    }

    private static boolean holdsKind(ItemStack hand, String tool) {
        ItemDef d = ItemModule.defOf(hand);
        if (d != null) {
            return switch (tool) {
                case "pickaxe" -> d.type.equals("pickaxe") || d.type.equals("drill");
                case "shovel" -> d.type.equals("shovel") || d.type.equals("drill");
                case "axe" -> d.type.equals("woodaxe") || d.type.equals("axe");
                default -> d.type.equals(tool);
            };
        }
        return hand.getType().name().endsWith("_" + tool.toUpperCase(java.util.Locale.ROOT));
    }

    // ------------------------------------------------------------------ entities

    private Target entity(Player viewer, Entity e, State s) {
        if (e instanceof Interaction i) {
            String id = i.getPersistentDataContainer().get(CORPSE, PersistentDataType.STRING);
            for (Entity near : i.getNearbyEntities(1.5, 1.5, 1.5)) {
                if (near instanceof Mannequin m && id != null && id.equals(m.getPersistentDataContainer().get(CORPSE, PersistentDataType.STRING)))
                    return corpse(m, s);
            }
            return null;
        }
        if (e instanceof Mannequin m && m.getPersistentDataContainer().has(CORPSE_ITEMS)) return corpse(m, s);
        LivingEntity le = (LivingEntity) e;
        double hp = le.getHealth(), max = maxHealth(le);
        String mobId = le.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (mobId != null && bosses.contains(mobId)) return new Target("boss", Component.empty(), 0, BossBar.Color.RED, true);
        String key = "e:" + e.getUniqueId() + ":" + (int) Math.ceil(hp) + "/" + (int) Math.ceil(max);
        float progress = (float) (max <= 0 ? 0 : hp / max);
        if (s.last != null && key.equals(s.last.key)) return s.last;
        if (e instanceof Player o) {
            return new Target(key, player(viewer, o, hp, max), progress, playerColor(viewer, o), false);
        }
        Mob mob = mobId == null ? null : mobs.get(mobId);
        BossBar.Color color = threat(viewer, le, mob);
        Component name = mob != null ? Component.text(mob.name, NAME)
                : le.customName() != null ? le.customName().colorIfAbsent(NAME) : Component.translatable(le.getType().translationKey(), NAME);
        Component text = name;
        if (mob != null) text = text.append(sep()).append(Component.text(ItemModule.stage(mob.tier), TIER));
        if (le instanceof Tameable t && t.isTamed() && t.getOwnerUniqueId() != null) {
            String owner = Bukkit.getOfflinePlayer(t.getOwnerUniqueId()).getName();
            if (owner != null) text = text.append(sep()).append(Component.text(owner + "'s", HINT));
        }
        text = text.append(sep()).append(hearts(hp, max));
        return new Target(key, text, progress, color, false);
    }

    private Component player(Player viewer, Player o, double hp, double max) {
        Team team = Hooks.team(o);
        TextColor nameColor = team != null && team.hasColor() ? team.color() : NAME;
        Component text = Component.text(o.getName(), nameColor);
        if (team != null) text = text.append(sep()).append(team.displayName().colorIfAbsent(nameColor));
        text = text.append(sep()).append(hearts(hp, max));
        String mythic = heldMythic(o);
        if (mythic != null) text = text.append(sep()).append(Component.text("Holds " + mythic, TextColor.color(0xFF4D6D)));
        return text;
    }

    /** Names of all this player's mythics: from MythicModule.holders(), else from their inventory. */
    private static String heldMythic(Player o) {
        Content c = Eventyr.get().content();
        Map<String, String> holders = Hooks.mythicHolders();
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        if (holders != null) {
            for (Map.Entry<String, String> h : holders.entrySet()) {
                if (!o.getName().equals(h.getValue())) continue;
                ItemDef d = c.items.get(h.getKey());
                names.add(d == null ? h.getKey() : d.name);
            }
            return names.isEmpty() ? null : String.join(", ", names);
        }
        for (ItemStack s : o.getInventory().getContents()) {
            String id = ItemModule.idOf(s);
            if (id != null && c.mythics.containsKey(id)) {
                ItemDef d = c.items.get(id);
                names.add(d == null ? id : d.name);
            }
        }
        return names.isEmpty() ? null : String.join(", ", names);
    }

    private static BossBar.Color playerColor(Player viewer, Player o) {
        if (Hooks.sameTeam(viewer, o)) return BossBar.Color.BLUE;
        return o.getWorld().getPVP() ? BossBar.Color.PINK : BossBar.Color.WHITE;
    }

    /** Green below your gear tier, yellow around it, red when the creature outclasses you. */
    private static BossBar.Color threat(Player viewer, LivingEntity le, Mob mob) {
        if (!(le instanceof Enemy)) return le instanceof Animals || le instanceof Tameable ? BossBar.Color.GREEN : BossBar.Color.WHITE;
        if (mob == null) return BossBar.Color.YELLOW;
        int gear = gearTier(viewer);
        if (mob.tier < gear) return BossBar.Color.GREEN;
        if (mob.tier <= gear + 1) return BossBar.Color.YELLOW;
        return BossBar.Color.RED;
    }

    private static int gearTier(Player p) {
        int best = 0;
        ItemDef hand = ItemModule.defOf(p.getInventory().getItemInMainHand());
        if (hand != null) best = hand.tier;
        for (ItemStack a : p.getInventory().getArmorContents()) {
            ItemDef d = ItemModule.defOf(a);
            if (d != null) best = Math.max(best, d.tier);
        }
        return best;
    }

    private static Target corpse(Mannequin m, State s) {
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        int items = pdc.getOrDefault(CORPSE_ITEMS, PersistentDataType.INTEGER, 0);
        long created = pdc.getOrDefault(CORPSE_CREATED, PersistentDataType.LONG, System.currentTimeMillis());
        long minutes = Math.max(0, (System.currentTimeMillis() - created) / 60_000L);
        String key = "c:" + m.getUniqueId() + ":" + items + ":" + minutes;
        if (s.last != null && key.equals(s.last.key)) return s.last;
        Component name = m.customName() == null ? Component.text("Corpse", NAME) : m.customName();
        String ago = minutes == 0 ? "just now" : minutes < 60 ? minutes + " min ago" : (minutes / 60) + " h ago";
        Component text = name.append(sep()).append(Component.text(items + (items == 1 ? " item" : " items"), NAME))
                .append(sep()).append(Component.text(ago, HINT));
        return new Target(key, text, 1f, BossBar.Color.WHITE, false);
    }

    private static double maxHealth(LivingEntity le) {
        AttributeInstance a = le.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? Math.max(1, le.getHealth()) : a.getValue();
    }

    private static Component hearts(double hp, double max) {
        return Component.text("❤ " + (int) Math.ceil(hp) + " / " + (int) Math.ceil(max), HEART);
    }

    private static Component sep() {
        return Component.text(" · ", SEP);
    }

    // ------------------------------------------------------------------ commands

    private static int toggle(CommandSourceStack src, boolean on) {
        if (!(src.getSender() instanceof Player p)) return 0;
        if (on) p.getPersistentDataContainer().remove(OFF);
        else p.getPersistentDataContainer().set(OFF, PersistentDataType.BYTE, (byte) 1);
        p.sendMessage(Component.text("Look-at info " + (on ? "on" : "off") + ".", NamedTextColor.GRAY));
        return 1;
    }

    private static int full(CommandSourceStack src, boolean full) {
        if (!(src.getSender() instanceof Player p)) return 0;
        if (full) p.getPersistentDataContainer().set(FULL, PersistentDataType.BYTE, (byte) 1);
        else p.getPersistentDataContainer().remove(FULL);
        p.sendMessage(Component.text("Look-at info: " + (full ? "full details." : "compact (hearts / block icon)."), NamedTextColor.GRAY));
        return 1;
    }

    private static int position(CommandSourceStack src, boolean actionbar) {
        if (!(src.getSender() instanceof Player p)) return 0;
        if (actionbar) p.getPersistentDataContainer().set(ACTIONBAR, PersistentDataType.BYTE, (byte) 1);
        else p.getPersistentDataContainer().remove(ACTIONBAR);
        p.sendMessage(Component.text("Look-at info now shows " + (actionbar ? "above the hotbar." : "at the top of the screen."), NamedTextColor.GRAY));
        return 1;
    }
}
