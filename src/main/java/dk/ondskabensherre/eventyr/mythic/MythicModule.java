package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MythicDef;
import dk.ondskabensherre.eventyr.content.MythicRules;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The eight mythic weapons: their movesets (passives, 3-step combos, extra skills, ultimates on Sneak + F with the
 * ultimate meter and its HUD), Awakening at 1,000 legend kills, the one-copy bond rules ({@link Bond}) and /duel.
 */
public final class MythicModule implements Module, Listener {

    static final String HELIARCH = "heliarch_uplink";
    private static final int AWAKEN_KILLS = 1000;
    private static final NamespacedKey METER = Keys.key("mythic_meter");

    private static MythicModule instance;

    /** Read-only encounter forecast; does not summon, spend or change a mythic's power. */
    public static double hydraArmyPower(Player p) {
        return instance == null ? 0 : instance.monarch.army.hydraPower(p);
    }
    public static int hydraArmySize(Player p) {return instance==null?0:instance.monarch.army.hydraSize(p);}
    /** Null's warned grounding ends only the active ride, retaining its existing fall protection. */
    public static void hydraGround(Player p) {
        if(instance == null)return;
        PState s=instance.states.get(p.getUniqueId());
        if(s!=null && s.meteorRide!=null)s.meteorRide.cancel();
    }

    private final MythicStore store = new MythicStore(Eventyr.get().getDataPath().resolve("mythics.yml"));
    private final Bond bond = new Bond(store);
    private final Duel duel = new Duel();
    static Duel watcherDuels() { return instance == null ? null : instance.duel; }
    private final Map<UUID, PState> states = new HashMap<>();
    private final Map<String, Moveset> movesets = new HashMap<>();
    private final Gavel gavel = new Gavel();
    private final FoolsDeck deck = new FoolsDeck();
    private final WorldTreeBranch branch = new WorldTreeBranch();
    private final Gjallar gjallar = new Gjallar();
    private final Hellgate hellgate = new Hellgate();
    private final Shadowblade monarch = new Shadowblade();
    private final Wyrmspine wyrm = new Wyrmspine();
    private final HollowStar orrery = new HollowStar();
    private final EndMythicDrops endDrops = new EndMythicDrops();
    private final MythicLocks locks = new MythicLocks();
    private final MythicControl control = new MythicControl();
    private final MythicCrate crate = new MythicCrate(bond, store);
    private BukkitTask task;

    /** Arena-only charge controls. Leaving clears all active meter ultimates as well. */
    public static void practiceCharge(Player p, boolean fill) {
        if (fill && !dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return;
        if (!fill) p.getPersistentDataContainer().set(METER,PersistentDataType.DOUBLE,0d);
        if (instance != null) {
            PState s=fill?instance.state(p):instance.states.get(p.getUniqueId());
            if(s==null){dk.ondskabensherre.eventyr.ability.sig.SignatureAbilities.practiceCharge(p,fill);return;}
            s.meter=fill?rules().ultimate_meter.max:0;
            // A charge is combat activity: otherwise idle decay removes 0.1 before the queued HUD runs.
            if(fill) {
                s.lastCombat=Bukkit.getCurrentTick(); s.hudPause=0;
                p.sendActionBar(Component.text("ULTIMATE READY - Sneak+F",NamedTextColor.GOLD));
            }
            if(!fill) { s.ultUntil=0; s.infernoUntil=0; s.fadeUntil=0; s.stillUntil=0; s.queued.clear(); }
            instance.hudSoon(p);
        }
        dk.ondskabensherre.eventyr.ability.sig.SignatureAbilities.practiceCharge(p,fill);
    }

    // ------------------------------------------------------------------ public API

    /** True while the mythic is unclaimed (or lapsed), so a boss, quest or loot table may hand it out. */
    /** Gives the one real copy of a mythic back to its pool (the Axiom forge consumes it). True if it was released. */
    public static boolean release(String itemId, ItemStack stack, Player from, String how) {
        MythicModule m = instance;
        return m != null && m.bond.release(itemId, stack, from, how);
    }

    /** Releases different mythics as one durable transaction, or leaves all ownership records untouched. */
    public static boolean release(List<ItemStack> stacks, Player from, String how) {
        return instance != null && instance.bond.release(stacks, from, how);
    }

    public static boolean isAvailable(String itemId) {
        MythicModule m = instance;
        return m != null && m.bond.available(itemId);
    }

    /** Public historical ownership test; does not reserve, claim or change any record. */
    public static boolean everOwned(String itemId) {
        MythicModule m = instance;
        if (m == null) return true; // missing ownership state must not be treated as a fresh pool
        MythicStore.Rec record = m.store.get(itemId);
        return record.everOwned();
    }

    /** Reserves one physical copy before it leaves the item factory. Missing/broken stores fail closed. */
    public static boolean issue(ItemStack stack) {
        return instance != null && instance.bond.issue(stack);
    }

    public static void checkInventory(Player player) {
        if (instance != null) instance.bond.check(player);
    }

    /** Every generic/native ability entry point must reject unsigned, obsolete and foreign serials. */
    public static boolean canUse(Player player, ItemStack stack) {
        String id = mythicId(stack);
        return id != null && instance != null && owns(player, id) && instance.bond.current(id, stack);
    }

    /** New abilities and held passives belong only to the current main-hand mythic. */
    public static boolean canUseHeld(Player player, ItemStack stack) {
        return canUse(player, stack) && mythicId(stack).equals(instance.heldId(player));
    }

    public static boolean canUseProjectile(Player player, String id) {
        return instance != null && owns(player, id) && instance.bond.carried(player).contains(id);
    }

    /** The legendary given instead of a claimed mythic: same type and tier, the same answer every time. */
    public static String consolationFor(String itemId) {
        MythicModule m = instance;
        return m == null ? null : m.bond.consolation(itemId);
    }

    /** Whether {@code looter} may take {@code mythic} out of the corpse of {@code corpseOwner}. */
    public static boolean canLoot(Player looter, ItemStack mythic, UUID corpseOwner) {
        MythicModule m = instance;
        if (m == null) return looter.getUniqueId().equals(corpseOwner);
        return m.bond.canLoot(looter, mythic, corpseOwner);
    }

    /** Every mythic item id → its holder's name, or "" while unclaimed. */
    public static Map<String, String> holders() {
        MythicModule m = instance;
        return m == null ? Map.of() : m.bond.holders();
    }

    /** Personal world-boss crate roll, including the two persisted one-time guarantees. */
    public static boolean crateDrop(UUID player, String name) {
        return instance != null && instance.crate.drop(player, name);
    }

    public static void deliverBossCrates(Player player) {
        if (instance != null && !instance.crate.spinning(player)) instance.bond.deliverPending(player);
    }

    static boolean spinning(Player player) { return instance != null && instance.crate.spinning(player); }

    /** Uses the existing Bond reservation and offline delivery for the keyless placed crate. */
    public static boolean openPlacedCrate(Player player, ItemStack token, org.bukkit.Location origin) {
        return instance != null && instance.crate.open(player, token, origin);
    }

    public static boolean openPlacedCrate(Player player, ItemStack token, org.bukkit.Location origin, UUID receipt) {
        return instance != null && instance.crate.open(player, token, origin, receipt);
    }

    public static void worldBossFallen(LivingEntity entity, double health, double damage, boolean shadowKill, Player killer) {
        if (instance != null) instance.monarch.army.worldBossFallen(entity, health, damage, shadowKill, killer);
    }

    public static void shadowContribution(Player player, LivingEntity root) {
        if (instance != null) instance.monarch.army.contribution(player, root);
    }

    public static boolean shadowMinion(LivingEntity parent, LivingEntity entity) {
        if (instance != null) return instance.monarch.army.minion(parent, entity);
        entity.remove(); return false;
    }

    public static void shadowMinion(Player owner, LivingEntity entity) {
        if (instance != null) instance.monarch.army.minion(owner, entity);
        else entity.remove();
    }

    public static boolean activeShadow(org.bukkit.entity.Entity source) {
        return instance != null && instance.monarch.army.activeSource(source);
    }

    static boolean owns(Player p, String id) {
        MythicStore.Rec r = instance == null ? null : instance.store.all().get(id);
        return r != null && r.held() && p.getUniqueId().equals(r.holder);
    }

    public static boolean travelling(LivingEntity entity) {
        return instance != null && entity instanceof Player p && instance.monarch.travel.active(p);
    }
    static boolean shadowTravelMode(Player p, org.bukkit.GameMode mode) {
        return instance != null && instance.monarch.travel.changingMode(p, mode);
    }

    /** Duel spectators (including players waiting for a return retry) may not cast or target abilities. */
    public static boolean duelSpectator(LivingEntity entity) {
        return instance != null && entity instanceof Player p && instance.duel.watching(p);
    }

    static UUID armyMatch(Player p) { return instance == null ? null : instance.duel.armyMatch(p); }
    static boolean armyInside(Player p, UUID token, org.bukkit.Location at) {
        return instance != null && instance.duel.armyInside(p, token, at);
    }
    public static Boolean duelArmyTarget(Player p, org.bukkit.entity.Entity target) {
        return instance == null ? null : instance.duel.armyTarget(p, target);
    }
    public static void clearArmy(Player p) {
        if (instance != null) { instance.monarch.travel.finish(p); instance.monarch.army.quit(p); }
    }

    // ------------------------------------------------------------------ package API

    /** The mythic id of a stack (one of the eight in mythics.json), or null. */
    static String mythicId(ItemStack s) {
        String id = ItemModule.idOf(s);
        return id != null && Eventyr.get().content().mythics.containsKey(id) ? id : null;
    }

    /** Keeps the meter HUD off the action bar for a while (so another message stays readable). */
    static void pauseHud(Player p, int ticks) {
        MythicModule m = instance;
        if (m == null) return;
        PState s = m.state(p);
        s.hudPause = Math.max(s.hudPause, Bukkit.getCurrentTick() + ticks);
    }

    static boolean awakened(String id) {
        MythicModule m = instance;
        if (m == null) return false;
        MythicStore.Rec r = m.store.all().get(id);
        return r != null && r.awakened;
    }

    static MythicRules rules() {
        return Eventyr.get().content().mythicRules;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        instance = this;
        store.load();
        movesets.put("astraeons_verdict", new Verdict());
        movesets.put("serpentcoil_whip", new Serpentcoil());
        movesets.put("eclipse_tome", new Eclipse());
        movesets.put("skyfire_scepter", new Skyfire());
        movesets.put("stillwatch_hourglass", new Stillwatch());
        movesets.put("collapsing_star", new Star());
        movesets.put(HELIARCH, new Heliarch());
        movesets.put("whisperwind", new Whisperwind());
        movesets.put(Gavel.ID, gavel);
        movesets.put(FoolsDeck.ID, deck);
        movesets.put(WorldTreeBranch.ID, branch);
        movesets.put(Gjallar.ID, gjallar);
        movesets.put(Hellgate.ID, hellgate);
        movesets.put(Shadowblade.ID, monarch);
        movesets.put(Wyrmspine.ID, wyrm);
        movesets.put(HollowStar.ID, orrery);
        Bukkit.getPluginManager().registerEvents(endDrops, Eventyr.get());
        monarch.army.load();
        monarch.travel.load();
        Bukkit.getPluginManager().registerEvents(bond, Eventyr.get());
        duel.enable();
        Bukkit.getPluginManager().registerEvents(gavel, Eventyr.get());
        Bukkit.getPluginManager().registerEvents(monarch.army, Eventyr.get());
        Bukkit.getPluginManager().registerEvents(monarch.travel, Eventyr.get());
        // Register after the boss modules: a parry reflects the final, scaled boss blow.
        MFx.later(0, () -> {
            if (instance != this) return;
            Bukkit.getPluginManager().registerEvents(locks, Eventyr.get());
            Bukkit.getPluginManager().registerEvents(new Cine.Limits(), Eventyr.get());
            // Run knockout/protection checks after parries and TeamFreeze's friendly-fire override.
            Bukkit.getPluginManager().registerEvents(duel, Eventyr.get());
        });
        Bukkit.getPluginManager().registerEvents(control, Eventyr.get());
        Bukkit.getPluginManager().registerEvents(crate, Eventyr.get());
        AbilityModule am = AbilityModule.get();
        if (am != null) {
            MythicModule self = this;
            am.registerSignature("order_in_court", ctx -> ctx.player() != null && Gavel.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && gavel.order(ctx.player()));
            am.registerSignature("fated_play", ctx -> ctx.player() != null && FoolsDeck.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && deck.play(ctx.player()));
            am.registerSignature("world_tree_grasp", ctx -> ctx.player() != null && WorldTreeBranch.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && branch.grasp(ctx.player()));
            am.registerSignature("hellhook", ctx -> ctx.player() != null && Hellgate.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && hellgate.hellhook(ctx.player(), state(ctx.player())));
            am.registerSignature("wolves_of_ruin", ctx -> ctx.player() != null && Gjallar.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && gjallar.wolves(ctx.player()));
            am.registerSignature("monarch_arise", ctx -> ctx.player() != null && Shadowblade.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && monarch.arise(ctx.player()));
            am.registerSignature("wyrm_breath", ctx -> ctx.player() != null && Wyrmspine.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && wyrm.dragonBreath(ctx.player()));
            am.registerSignature("gravity_well", ctx -> ctx.player() != null && HollowStar.ID.equals(heldId(ctx.player()))
                    && !MythicControl.disabled(ctx.player()) && orrery.gravityWell(ctx.player()));
            am.onUse(ctx -> { if (instance == self) self.abilityUsed(ctx); });
        }
        CommandHub.register(monarch.army.scaleCommand(), "Scale your selected shadow vault from 10 to 150 percent");
        CommandHub.register(monarch.army.command(), "List or release the shadows in your Shadowblade army");
        CommandHub.register(duel.command(), "Challenge a player in the duel arena, or spectate; both players keep their items");
        CommandHub.register(io.papermc.paper.command.brigadier.Commands.literal("recharge")
                .executes(ctx -> rechargeCommand(ctx.getSource().getSender(), null))
                .then(io.papermc.paper.command.brigadier.Commands.argument("mythic", com.mojang.brigadier.arguments.StringArgumentType.word())
                        .executes(ctx -> rechargeCommand(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "mythic")))),
                "Recharge the held Heliarch Strike shots for 60 diamonds");
        for (Player p : Bukkit.getOnlinePlayers()) {
            MFx.clearMods(p);
            loadMeter(p);
        }
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.MythicModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        duel.disable();
        monarch.travel.clear();
        monarch.army.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PState s = states.get(p.getUniqueId());
            if (s != null) {
                if (s.held != null) unheld(p, s);
                saveMeter(p, s);
            }
            MFx.clearMods(p);
        }
        MFx.stopAll();
        MythicSky.clear();
        MythicControl.clear();
        MythicLocks.clear();
        gavel.clear();
        deck.clear();
        branch.clear();
        gjallar.clear();
        hellgate.clear();
        wyrm.clear();
        orrery.clear();
        RECHARGE_ASKED.clear();
        Status.clear();
        Stillwatch.clearHistory();
        Heliarch.clear();
        Star.clear();
        relics.clear();
        HandlerList.unregisterAll(bond);
        HandlerList.unregisterAll(duel);
        HandlerList.unregisterAll(gavel);
        HandlerList.unregisterAll(monarch.army);
        HandlerList.unregisterAll(monarch.travel);
        HandlerList.unregisterAll(locks);
        HandlerList.unregisterAll(control);
        HandlerList.unregisterAll(crate);
        HandlerList.unregisterAll(endDrops);
        store.save(false);
        states.clear();
        instance = null;
    }

    // ------------------------------------------------------------------ state

    static void monarchTravel(Player p) {
        if(instance!=null&&Shadowblade.ID.equals(instance.heldId(p))&&!MythicControl.disabled(p)&&!MythicLocks.locked(p))instance.monarch.travel.use(p);
        else p.sendMessage(Component.text("Hold your Shadowblade to use Shadow Travel.",NamedTextColor.LIGHT_PURPLE));
    }

    static void openArmy(Player p) {
        if(instance!=null&&!MythicControl.disabled(p)&&!MythicLocks.locked(p))instance.monarch.army.menu(p);
    }

    PState state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), PState::new);
    }

    private String heldId(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        String id = mythicId(hand);
        return id != null && owns(p, id) && bond.current(id, hand) ? id : null;
    }

    private void loadMeter(Player p) {
        Double m = p.getPersistentDataContainer().get(METER, PersistentDataType.DOUBLE);
        if (m != null) state(p).meter = p.getPersistentDataContainer().has(Keys.key("testing_home")) ? 0 : m;
    }

    private void saveMeter(Player p, PState s) {
        p.getPersistentDataContainer().set(METER, PersistentDataType.DOUBLE, dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)?0d:s.meter);
    }

    private void unheld(Player p, PState s) {
        Moveset m = movesets.get(s.held);
        if (m != null) {
            try { m.unheld(p, s); } catch (RuntimeException e) { Eventyr.get().getLogger().warning("Mythic unheld failed: " + e); }
        }
        s.held = null;
        s.step = 0;
    }

    // ------------------------------------------------------------------ tick

    private final Mythic77Relics relics = new Mythic77Relics();

    private void tick() {
        long now = Bukkit.getCurrentTick();
        MFx.tickAll();
        MythicControl.tick();
        MythicLocks.tick(now);
        gavel.tick(now);
        monarch.army.tick(now);
        monarch.travel.tick();
        Status.tick(now);
        MythicRules rules = rules();
        int window = rules.combo.window_ticks;
        for (Player p : Bukkit.getOnlinePlayers()) {
            MFx.runOwned(p, () -> relics.tick(p, now));
            PState s = state(p);
            if (now % 100 == 0) freeRecharge(p);
            String id = heldId(p);
            if (!Objects.equals(id, s.held)) {
                if (s.held != null) unheld(p, s);
                s.held = id;
                s.lastAttack = now;
                if (id != null) s.hudPause = Math.min(s.hudPause, now);
                // owner 2026-11-04: the offer spammed on every swap; show it at most once per 10 minutes per mythic
                if (id != null && usesLeft(p, id) == 0) {
                    String key = p.getUniqueId() + ":" + id;
                    Long last = OFFERED.get(key);
                    if (last == null || now - last > 12000) { OFFERED.put(key, now); rechargeOffer(p); }
                }
            }
            if (id == null || p.isDead()) continue;
            Moveset m = movesets.get(id);
            try {
                MFx.runOwned(p, () -> m.held(p, s, now));
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().warning("Mythic " + id + " tick failed: " + e);
            }
            if (s.step > 0 && now - s.stepTick > window) s.step = 0;
            if (!HELIARCH.equals(id)) {
                if (s.meter > 0 && !s.ulting(now) && now - s.lastCombat > rules.ultimate_meter.decay_after_seconds_idle * 20L) {
                    s.meter = Math.max(0, s.meter - 0.1);
                }
                if (s.meter >= rules.ultimate_meter.max && now - s.humTick >= 80
                        && Eventyr.get().getConfig().getBoolean("mythics.hum", false)) {   // owner 2026-11-03: hums off
                    s.humTick = now;
                    p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, SoundCategory.PLAYERS, 0.25f, 1.6f);
                }
            }
            if (now % 10 == 0) hud(p, s, id, m, now);
        }
        if (now % 5 == 0 && store.get("stillwatch_hourglass").held() && Bukkit.getPlayer(store.get("stillwatch_hourglass").holder) != null) {
            Stillwatch.record();
        }
        if (now % 10 == 0) bond.tickDrops();
        if (now % 100 == 0) {
            bond.scanAll();
            seen();
        }
        if (now % 1200 == 0) store.save(true);
        if (now % 72000 == 600) bond.lapseCheck();
    }

    /** Anyone near a holder brandishing their mythic has now seen one. */
    private void seen() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PState s = states.get(p.getUniqueId());
            if (s == null || s.held == null) continue;
            for (Player o : p.getWorld().getPlayers()) {
                if (o.getLocation().distanceSquared(p.getLocation()) <= 24 * 24) AdvancementModule.event(o, "mythic_seen");
            }
        }
    }

    // ------------------------------------------------------------------ HUD

    /** The heliarch has no meter; its charge, shots and scope lines come from the uplink signature (OneHeliarch). */
    private void hud(Player p, PState s, String id, Moveset m, long now) {
        if(WatcherModule.hidesHud(p))return;
        if (now < s.hudPause || HELIARCH.equals(id) || monarch.travel.active(p)) return;
        ItemDef def = Eventyr.get().content().items.get(id);
        if (def == null) return;
        TextColor col = TextColor.color(m.color());
        String extra = m.hud(p, s, now);
        if (m == gavel) {
            ActionBar.hud(p, Component.text(extra + " | Meter " + (int)s.meter + "/" + (int)rules().ultimate_meter.max, col));
            return;
        }
        if(m==monarch) {
            ActionBar.hud(p,Component.text(extra+" | Ult "+(int)(100*s.meter/rules().ultimate_meter.max)+"%"+(s.meter>=rules().ultimate_meter.max?" Sneak+F":""),col));return;
        }
        Component c = Component.text(m.glyph() + " " + def.name + "  ", col);
        double max = rules().ultimate_meter.max;
        boolean full = s.meter >= max;
        int seg = (int) Math.floor(Math.min(1, s.meter / max) * 10);
        StringBuilder on = new StringBuilder(), off = new StringBuilder();
        for (int i = 0; i < 10; i++) (i < seg ? on : off).append(i < seg ? '▮' : '▯');
        TextColor barCol = full ? (now / 10 % 2 == 0 ? TextColor.color(0xFFFFFF) : col) : col;
        c = c.append(Component.text(on.toString(), barCol)).append(Component.text(off.toString(), TextColor.color(0x4A4A4A)));
        if (full) c = c.append(Component.text("  ULTIMATE · Sneak+F", col).decorate(TextDecoration.BOLD));
        if (s.step > 0) c = c.append(Component.text("  " + "◆".repeat(s.step) + "◇".repeat(3 - s.step), TextColor.color(0xBDBDBD)));
        if (extra != null) c = c.append(Component.text("  " + extra, NamedTextColor.GRAY));
        ActionBar.hud(p, c);
    }

    private void hudSoon(Player p) {
        MFx.later(0, () -> {
            if (!p.isOnline()) return;
            PState s = state(p);
            String id = heldId(p);
            if (id != null) hud(p, s, id, movesets.get(id), Bukkit.getCurrentTick());
        });
    }

    // ------------------------------------------------------------------ meter

    private void gain(Player p, double amount) {
        PState s = state(p);
        long now = Bukkit.getCurrentTick();
        s.lastCombat = now;
        if (amount <= 0 || s.ulting(now)) return;
        double max = rules().ultimate_meter.max;
        boolean was = s.meter >= max;
        s.meter = Math.min(max, s.meter + amount);
        if (!was && s.meter >= max) {
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.7f, 1.5f);
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.PLAYERS, 0.8f, 0.8f);
            hudSoon(p);
        }
    }

    // ------------------------------------------------------------------ input

    private int gap(ItemDef def, Moveset m) {
        if (!m.melee()) return 8;
        int window = rules().combo.window_ticks;
        double speed = Math.max(0.3, def.stat("attack_speed", 1.6));
        return (int) Math.max(5, Math.min(window - 8, Math.round(20 / speed * 0.55)));
    }

    /** One left-click: advances the combo (if the weapon is ready for the next step) and performs it. */
    private void click(Player p, PState s, Moveset m, ItemDef def, LivingEntity direct, EntityDamageByEntityEvent hit) {
        if (MythicControl.disabled(p)) return;
        long now = Bukkit.getCurrentTick();
        s.swingTick = now;
        if (now - s.stepTick < (m instanceof Skyfire ? Skyfire.cadence(s, now) : gap(def, m))) return;
        int window = rules().combo.window_ticks;
        int step = s.step > 0 && now - s.stepTick <= window ? s.step % 3 + 1 : 1;
        s.step = step == 3 ? 0 : step;
        s.stepTick = now;
        s.lastAttack = now;
        try {
            MFx.runOwned(p, () -> m.combo(p, s, def, step, direct, hit));
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().warning("Mythic combo failed: " + e);
        }
        hudSoon(p);
    }

    /** Held-item tier (LOW): after world stations, before generic abilities; a mythic in hand wins over the off-hand. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL) return;
        Player p = e.getPlayer();
        boolean left = e.getAction() == Action.LEFT_CLICK_AIR || e.getAction() == Action.LEFT_CLICK_BLOCK;
        if (gavel.choose(p, !left)) {
            e.setCancelled(true); Input.claim(p); return;
        }
        if (MythicControl.disabled(p)) return;
        if (Input.skip(p)) return;
        String id = heldId(p);
        if (id == null) {
            if (mythicId(p.getInventory().getItemInMainHand()) != null) e.setCancelled(true);
            return;
        }
        PState s = state(p);
        Moveset m = movesets.get(id);
        ItemDef def = Eventyr.get().content().items.get(id);
        if (def == null) return;
        long now = Bukkit.getCurrentTick();
        Action a = e.getAction();
        if (m instanceof Skyfire && p.isSneaking() && (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK)) {
            e.setCancelled(true); Input.claim(p); s.useTick = now;
            AbilityRef sunlance = Cine.ref(def, "sig:sunlance_descent");
            if (sunlance != null) MFx.owned(p, () -> m.override(p, s, sunlance));
            return;
        }
        if (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK) {
            if (a == Action.LEFT_CLICK_BLOCK && m.melee()) return;
            if (s.useTick >= now - 1) return;
            // decided a tick later: a click that struck an entity is handled by the damage event instead
            // ...and a swing another action claimed meanwhile (heliarch strike, Q) is not a combo step either
            MFx.later(1, () -> {
                if (p.isOnline() && s.swingTick < now && id.equals(heldId(p)) && !Input.skip(p)) click(p, s, m, def, null, null);
            });
            return;
        }
        s.useTick = now;
        if (Input.blockFirst(e)) return;
        if (p.isSneaking() && !AbilityModule.has(def, "sneak_right_click")) {
            Input.claim(p);
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            MFx.runOwned(p, () -> m.sneakUse(p, s));
            return;
        }
        String trigger = p.isSneaking() ? "sneak_right_click" : "right_click";
        for (AbilityRef ref : def.abilities) {
            if (!trigger.equals(ref.trigger)) continue;
            AbilityRef alt = ref.isSignature() ? null : MFx.owned(p, () -> m.override(p, s, ref));
            AbilityModule am = AbilityModule.get();
            if (alt != null && am != null) {
                Input.claim(p); // the empowered version replaces the plain ability (same cooldown key)
                am.fire(p, alt, trigger, p.getInventory().getItemInMainHand(), def, null, e, null);
                hudSoon(p);
            }
            break;
        }
    }

    /** After the heliarch scope (LOW), which fires the strike on F while aiming and cancels the swap. */
    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (monarch.travel.active(p)) { e.setCancelled(true); monarch.travel.finish(p); return; }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (mythicId(hand) == null) return;
        if (MythicControl.disabled(p)) { e.setCancelled(true); ultimateReason(p, "Blocked in this duel/area or while controlled"); return; }
        String id = heldId(p);
        if (id == null) {
            e.setCancelled(true);
            ultimateReason(p, "This mythic is not bonded to you");
            return;
        }
        ItemDef def = Eventyr.get().content().items.get(id);
        if (def == null) return;
        PState s = state(p);
        Moveset m = movesets.get(id);
        long now = Bukkit.getCurrentTick();
        boolean hasSwap = AbilityModule.has(def, "swap_hand");
        if (m instanceof Skyfire && !p.isSneaking()) {
            e.setCancelled(true); Input.claim(p); MFx.runOwned(p, () -> m.skill3(p, s, def)); return;
        }
        if (!p.isSneaking()) {
            if (!hasSwap) {
                e.setCancelled(true);
                MFx.runOwned(p, () -> m.skill3(p, s, def));
            }
            return;
        }
        e.setCancelled(true);
        if (HELIARCH.equals(id)) {
            if (usesLeft(p, id) <= 0) { rechargeUltimate(p, id, now); return; }
            m.ultimate(p, s, def);
            return;
        }
        if (usesLeft(p, id) <= 0 && !s.ulting(now)) { rechargeUltimate(p, id, now); return; }
        if (s.meter >= rules().ultimate_meter.max && !s.ulting(now)) {
            if (usesLeft(p, id) <= 0) {
                rechargeUltimate(p, id, now);
                return;
            }
            boolean ran;
            s.ultimateFailure = null;
            try {
                ran = MFx.owned(p, () -> m.ultimate(p, s, def));
            } catch (RuntimeException ex) {
                Eventyr.get().getLogger().warning("Mythic ultimate failed: " + ex);
                s.ultimateFailure = "Ultimate failed - the server log has the reason";
                ran = false;
            }
            if (ran) {
                s.meter = 0;
                spendUse(p, id);
                AdvancementModule.event(p, "mythic_ultimate");
                MythicDef md = Eventyr.get().content().mythics.get(id);
                if (md != null && md.ultimate != null) {
                    p.showTitle(Title.title(Component.empty(), Component.text(md.ultimate.name, TextColor.color(m.color())),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(500))));
                }
                hudSoon(p);
            } else {
                ultimateReason(p, s.ultimateFailure == null ? "Blocked in this duel/area" : s.ultimateFailure);
            }
            return;
        }
        // Owner 2026-11-05 "sneak + F no work": Sneak+F is ONLY the ultimate for every mythic. When it is not ready, say
        // why instead of silently running the F move (the Shadowblade summoned its army instead).
        if (s.ulting(now)) { p.sendActionBar(Component.text("Ultimate already active", NamedTextColor.GOLD)); return; }
        double max = rules().ultimate_meter.max;
        p.sendActionBar(Component.text("Ultimate: meter " + (int) s.meter + "/" + (int) max + " - deal or take damage to fill it, then Sneak+F", NamedTextColor.GOLD));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.6f, 0.7f);
    }

    // ------------------------------------------------------------------ limited ultimates (owner 2026-11-03)

    private static void ultimateReason(Player player, String reason) {
        player.sendActionBar(Component.text(reason, NamedTextColor.YELLOW));
        pauseHud(player, 45);
    }

    /** Uses of the ultimate per player before it needs a recharge; mythics.ultimate_uses.<item> in config.yml. */
    private static int maxUses(String id) {
        if (HELIARCH.equals(id)) {
            var sig = Eventyr.get().content().signatures.get("heliarch_strike");
            return Math.max(1, (int) (sig == null || sig.params == null || !sig.params.has("shots_per_player")
                    ? Eventyr.get().getConfig().getInt("mythics.heliarch_shots_per_player", 3) : sig.params.get("shots_per_player").getAsDouble()));
        }
        return Math.max(1, Eventyr.get().getConfig().getInt("mythics.ultimate_uses." + id, 10));
    }

    private static NamespacedKey usedKey(String id) {
        if (HELIARCH.equals(id)) return Keys.key("heliarch_shots_used");
        return Keys.key("ult_used_" + id);
    }

    /** Owner 2026-11-04: ultimates are unlimited, except the Heliarch Strike (it digs the map). */
    private static boolean limited(String id) { return HELIARCH.equals(id); }

    private static int usesLeft(Player p, String id) {
        if (!limited(id) || dk.ondskabensherre.eventyr.testing.PracticeRules.inside(p)) return Integer.MAX_VALUE;
        int used = p.getPersistentDataContainer().getOrDefault(usedKey(id), PersistentDataType.INTEGER, 0);
        return Math.max(0, maxUses(id) - used);
    }

    private static void spendUse(Player p, String id) {
        if (!limited(id)) return;
        int used = p.getPersistentDataContainer().getOrDefault(usedKey(id), PersistentDataType.INTEGER, 0);
        p.getPersistentDataContainer().set(usedKey(id), PersistentDataType.INTEGER, used + 1);
        int left = usesLeft(p, id);
        p.sendActionBar(Component.text(left > 0 ? "Ultimate uses left: " + left + "/" + maxUses(id)
                : "Ultimate spent. Recharge: " + rechargeCost() + " diamonds (Sneak + F)", left > 0 ? NamedTextColor.AQUA : NamedTextColor.GOLD));
        if (left == 0) rechargeOffer(p);
    }

    private static int rechargeCost() {
        return Math.max(0, Eventyr.get().getConfig().getInt("mythics.ultimate_recharge_diamonds", 60));
    }

    /** First Sneak + F with a spent ultimate asks, a second one within 8 s pays the diamonds and refills the uses. */
    private record Recharge(String mythic, long tick) {}
    private static final Map<UUID, Recharge> RECHARGE_ASKED = new HashMap<>();
    private static final Map<String, Long> OFFERED = new HashMap<>();

    /** The click is an explicit purchase for this held mythic, protected against a stale chat click after switching. */
    public static void rechargeOffer(Player p) {
        String id = instance == null ? null : instance.heldId(p);
        if (id == null || !limited(id)) return;
        int cost = HELIARCH.equals(id) ? Math.max(0, Eventyr.get().getConfig().getInt("mythics.heliarch_recharge_diamonds", 60)) : rechargeCost();
        p.sendMessage(Component.text("[Recharge for " + cost + " diamonds]", NamedTextColor.GOLD).decorate(TextDecoration.UNDERLINED)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/recharge " + id))
                .hoverEvent(Component.text("Hold " + Bond.name(id) + " and click to refill its uses. You can also use /recharge.")));
    }

    private int rechargeCommand(org.bukkit.command.CommandSender sender, String expected) {
        if (!(sender instanceof Player p)) { sender.sendMessage(Component.text("Hold a spent mythic in your main hand.")); return 0; }
        String id = heldId(p);
        if (id == null || expected != null && !expected.equals(id)) {
            p.sendMessage(Component.text("Hold the mythic you want to recharge in your main hand.", NamedTextColor.RED)); return 0;
        }
        if (!limited(id)) {
            p.sendMessage(Component.text("This ultimate is unlimited. Fill its meter in combat; no recharge is needed.", NamedTextColor.AQUA));
            return 0;
        }
        rechargeUltimate(p, id, Bukkit.getCurrentTick(), true);
        return 1;
    }

    private static int plainDiamonds(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && it.getType() == Material.DIAMOND && !dk.ondskabensherre.eventyr.recipe.RecipeModule.isEventyr(it)) n += it.getAmount();
        }
        return n;
    }

    private static void rechargeUltimate(Player p, String id, long now) {
        rechargeUltimate(p, id, now, false);
    }

    /** One free refill of every mythic's uses for players named in mythics.free_recharge (consumed on use). */
    private static void freeRecharge(Player p) {
        var cfg = Eventyr.get().getConfig();
        List<String> names = new ArrayList<>(cfg.getStringList("mythics.free_recharge"));
        if (!names.removeIf(n -> n.equalsIgnoreCase(p.getName()))) return;
        var pdc = p.getPersistentDataContainer();
        for (org.bukkit.NamespacedKey k : new ArrayList<>(pdc.getKeys()))
            if (k.getKey().startsWith("ult_used_") || k.getKey().equals("heliarch_shots_used")) pdc.remove(k);
        cfg.set("mythics.free_recharge", names);
        Eventyr.get().saveConfig();
        p.sendMessage(Component.text("Your mythic charges have been refilled.", NamedTextColor.AQUA));
    }

    private static void rechargeUltimate(Player p, String id, long now, boolean purchase) {
        if (!limited(id)) return;
        if (usesLeft(p, id) > 0) { p.sendMessage(Component.text("This mythic still has uses left; no diamonds were taken.", NamedTextColor.AQUA)); return; }
        int cost = HELIARCH.equals(id) ? Math.max(0, Eventyr.get().getConfig().getInt("mythics.heliarch_recharge_diamonds", 60)) : rechargeCost();
        int have = plainDiamonds(p);
        if (have < cost) {
            RECHARGE_ASKED.remove(p.getUniqueId());
            p.sendActionBar(Component.text("Ultimate spent. Recharging it costs " + cost + " diamonds (you have " + have + ").", NamedTextColor.RED));
            p.playSound(p.getLocation(), Sound.BLOCK_DISPENSER_FAIL, SoundCategory.PLAYERS, 0.8f, 0.6f);
            rechargeOffer(p);
            return;
        }
        Recharge asked = RECHARGE_ASKED.get(p.getUniqueId());
        if (!purchase && (asked == null || !asked.mythic.equals(id) || now - asked.tick > 160)) {
            RECHARGE_ASKED.put(p.getUniqueId(), new Recharge(id, now));
            p.sendActionBar(Component.text("Spent. Sneak + F again within 8 seconds to pay " + cost + " diamonds and recharge " + maxUses(id) + " uses.", NamedTextColor.GOLD));
            rechargeOffer(p);
            return;
        }
        RECHARGE_ASKED.remove(p.getUniqueId());
        int left = cost;
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length && left > 0; i++) {
            ItemStack it = inv[i];
            if (it == null || it.getType() != Material.DIAMOND || dk.ondskabensherre.eventyr.recipe.RecipeModule.isEventyr(it)) continue;
            int take = Math.min(left, it.getAmount());
            it.setAmount(it.getAmount() - take);
            inv[i] = it.getAmount() <= 0 ? null : it;
            left -= take;
        }
        p.getInventory().setStorageContents(inv);
        p.getPersistentDataContainer().remove(usedKey(id));
        p.sendMessage(Component.text("Ultimate recharged: " + maxUses(id) + "/" + maxUses(id) + " uses. " + cost + " diamonds paid.", NamedTextColor.AQUA));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.9f, 1.4f);
    }

    private void abilityUsed(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.def() == null || !ctx.def().isMythic()) return;
        String id = heldId(p);
        if (!ctx.def().id.equals(id)) return;
        MFx.runOwned(p, () -> movesets.get(id).used(p, state(p), ctx));
    }

    // ------------------------------------------------------------------ combat

    private static Player attacker(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) return p;
        if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (gavel.choose(p, false)) { e.setCancelled(true); Input.claim(p); return; }
        EntityDamageEvent.DamageCause cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK && cause != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) return;
        String id = heldId(p);
        if (id == null) {
            if (mythicId(p.getInventory().getItemInMainHand()) != null) e.setCancelled(true);
            return;
        }
        if (MythicControl.disabled(p)) { e.setCancelled(true); return; }
        Moveset m = movesets.get(id);
        ItemDef def = Eventyr.get().content().items.get(id);
        if (def == null) return;
        PState s = state(p);
        boolean blocked = e.isCancelled();
        if (m instanceof Skyfire && p.isSneaking()) {
            e.setCancelled(true); Input.claim(p); s.useTick = Bukkit.getCurrentTick();
            AbilityRef sunlance = Cine.ref(def, "sig:sunlance_descent");
            if (sunlance != null) MFx.owned(p, () -> m.override(p, s, sunlance));
            return;
        }
        if (m.melee()) e.setCancelled(true);
        if (!m.melee()) {
            e.setCancelled(true);
            if (cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK) click(p, s, m, def, blocked ? null : victim, null);
            return;
        }
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (blocked) click(p, s, m, def, null, null);
        else click(p, s, m, def, victim, e);
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onDealt(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim)) return;
        Player p = attacker(e);
        if (p == null || p.equals(victim)) return;
        String id = heldId(p);
        if (id != null) MFx.runOwned(p, () -> movesets.get(id).dealt(p, state(p), victim, e));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onGuard(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        PState s = states.get(p.getUniqueId());
        if (s == null) return;
        long now = Bukkit.getCurrentTick();
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && s.noFallUntil > now) {
            e.setCancelled(true);
            return;
        }
        String id = heldId(p);
        if (id != null && !MythicLocks.locked(p)) MFx.runOwned(p, () -> movesets.get(id).guard(p, s, e));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLethal(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getFinalDamage() < p.getHealth() + p.getAbsorptionAmount()) return;
        String id = heldId(p);
        if (id != null) MFx.runOwned(p, () -> movesets.get(id).lethal(p, state(p), e));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMeter(EntityDamageEvent e) {
        MythicRules.Meter rules = rules().ultimate_meter;
        double dmg = e.getFinalDamage();
        if (e instanceof EntityDamageByEntityEvent ee && e.getEntity() instanceof LivingEntity) {
            Player p = attacker(ee);
            if (p != null && !p.equals(e.getEntity())) {
                String id = heldId(p);
                if (id != null && !HELIARCH.equals(id)) gain(p, dmg * rules.per_damage_dealt);
            }
        }
        if (e.getEntity() instanceof Player v) {
            String id = heldId(v);
            if (id == null) return;
            PState s = state(v);
            if (e instanceof EntityDamageByEntityEvent) s.step = 0; // knockback breaks the combo
            if (!HELIARCH.equals(id)) gain(v, dmg * rules.per_damage_taken);
        }
    }

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (ShadowArmy.noRewards(dead)) return;
        Player killer = dead.getKiller();
        if (killer == null || killer.equals(dead)) return;
        String id = heldId(killer);
        if (id == null) return;
        movesets.get(id).killed(killer, state(killer), dead);
        MythicStore.Rec r = store.get(id);
        r.legendKills++;
        store.dirty();
        if (!r.awakened && r.legendKills >= AWAKEN_KILLS) awaken(r, killer);
    }

    private void awaken(MythicStore.Rec r, Player p) {
        r.awakened = true;
        store.dirty();
        store.save(true);
        bond.refreshLore(r.item);
        MythicDef md = Eventyr.get().content().mythics.get(r.item);
        String an = md != null && md.awakening != null ? md.awakening.name : "Awakened";
        String text = md != null && md.awakening != null ? md.awakening.text : "";
        Bukkit.broadcast(Component.text(Bond.name(r.item) + " has Awakened after " + AWAKEN_KILLS + " kills: " + an + ".", Bond.MYTHIC)
                .append(Component.text(" " + text, TextColor.color(0xD8C8E8))));
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.playSound(o.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.PLAYERS, 0.35f, 1.4f);
        }
        p.showTitle(Title.title(Component.text("AWAKENED", Bond.MYTHIC).decorate(TextDecoration.BOLD), Component.text(an, TextColor.color(0xD8C8E8))));
        MFx.fx(org.bukkit.Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 80, 0.6, 0.6);
        MFx.fx(org.bukkit.Particle.END_ROD, p.getLocation().add(0, 1, 0), 40, 0.8, 0.1);
        AdvancementModule.event(p, "mythic_awakened");
    }

    /** Release time-frozen mobs before their chunk is saved, so setAware(false) never sticks to them. */
    @EventHandler
    public void onEntitiesUnload(org.bukkit.event.world.EntitiesUnloadEvent e) {
        for (org.bukkit.entity.Entity x : e.getEntities()) Status.unload(x.getUniqueId());
    }

    @EventHandler
    public void onHeldDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        relics.quit(e.getPlayer());
        Player p = e.getPlayer();
        PState held = states.get(p.getUniqueId());
        if (held != null && held.held != null) { unheld(p, held); held.held = null; }
        MFx.stopOwned(p);
        MythicSky.quit(p);
        deck.cancelVisuals(p); gjallar.cancelVisuals(p);
        monarch.travel.finish(e.getPlayer());
        monarch.travel.forget(e.getPlayer());
        monarch.army.quit(e.getPlayer());
        Status.unload(e.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onCinematicChunkUnload(org.bukkit.event.world.ChunkUnloadEvent e) { MFx.unload(e.getChunk()); }

    @EventHandler
    public void onCinematicWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        relics.quit(e.getPlayer());
        MFx.stopOwned(e.getPlayer());
        MythicSky.quit(e.getPlayer());
        deck.cancelVisuals(e.getPlayer()); gjallar.cancelVisuals(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        monarch.travel.recover(e.getPlayer());
        MFx.clearMods(e.getPlayer());
        loadMeter(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRelicHeal(org.bukkit.event.entity.EntityRegainHealthEvent e) {
        if (e.getEntity() instanceof Player p && e.getAmount() > 0)
            MFx.runOwned(p, () -> relics.healed(p, Bukkit.getCurrentTick()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        relics.quit(p);
        gjallar.cancelVisuals(p);
        deck.quit(p);
        monarch.travel.finish(p);
        monarch.travel.forget(p);
        monarch.army.quit(p);
        RECHARGE_ASKED.remove(p.getUniqueId());
        MythicControl.release(p);
        PState s = states.remove(p.getUniqueId());
        if (s != null) {
            if (s.held != null) unheld(p, s);
            saveMeter(p, s);
        }
        MFx.clearMods(p);
        MFx.stopOwned(p);
        MythicSky.quit(p);
    }
}
