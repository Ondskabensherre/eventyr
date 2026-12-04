package dk.ondskabensherre.eventyr.immortal;

import com.google.gson.JsonElement;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mythic.MythicModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * The Immortal rarity and its one weapon, the Axiom (Fourth-Wall Prism): forged from an Axiom Shard (Starwarden,
 * 0.1%) and two different mythic weapons in the crafting grid (both go back to their pools), one copy per server with the
 * mythic one-copy rules, a floating 3D prism while held, Prism Lance, Fold, Gravity Lattice, the projectile ward and
 * the ASCENSION cinematic. Numbers come from the axiom_ascension signature params in signatures.json.
 */
public final class ImmortalModule implements Module, Listener {

    static final String AXIOM = "axiom";
    static final String SHARD = "axiom_shard";
    static final String SIG = "axiom_ascension";
    private static final NamespacedKey SERIAL = Keys.key("axiom_serial");
    private static final NamespacedKey DECO = Keys.key("axiom_deco");
    private static final NamespacedKey ULT_UNTIL = Keys.key("axiom_ult_until");
    private static final TextColor PALE = TextColor.color(0xE8E0FF);
    private static final long DAY_MS = 86_400_000L;

    private static ImmortalModule instance;

    private final AxiomStore store = new AxiomStore(Eventyr.get().getDataPath().resolve("immortal.yml"));
    private final Path airFile = Eventyr.get().getDataPath().resolve("immortal_return.yml");
    private final Map<UUID, Location> airborne = new HashMap<>();
    private final Map<UUID, Prism> prisms = new HashMap<>();
    private final Map<UUID, long[]> wards = new HashMap<>();
    private final Map<UUID, Long> lastMelee = new HashMap<>();
    private final Map<UUID, Long> lastHit = new HashMap<>();
    private final Map<UUID, Long> warned = new HashMap<>();
    private final Map<UUID, long[]> combo = new HashMap<>();
    /** Per holder: which of the four cooldowns were ready at the last HUD tick (-1 = not holding, no cue yet). */
    private final Map<UUID, Integer> readyMask = new HashMap<>();
    /** Per holder: show the status line until this tick even when nothing is recharging (just came back). */
    private final Map<UUID, Long> hudUntil = new HashMap<>();
    private final Set<UUID> handled = new HashSet<>();
    private BukkitTask task;

    // ------------------------------------------------------------------ public API

    /** "axiom" -> holder name, or "" while nobody owns it (for the wiki / stats: "Secret: ???" until first owned). */
    public static Map<String, String> holders() {
        ImmortalModule m = instance;
        return m == null ? Map.of() : Map.of(AXIOM, m.store.held() ? m.store.holderName : "");
    }

    /** True once anyone has ever owned the Axiom (the wiki may then reveal it). */
    public static boolean revealed() {
        ImmortalModule m = instance;
        return m != null && m.store.firstOwned > 0;
    }

    /** True while the Axiom may be forged (nobody holds it). */
    public static boolean available() {
        ImmortalModule m = instance;
        return m == null || !m.store.held();
    }

    // ------------------------------------------------------------------ params

    /** A number from the axiom_ascension signature params (content/signatures.json), or {@code fb}. */
    static double num(String key, double fb) {
        SignatureDef s = Eventyr.get().content().signatures.get(SIG);
        if (s == null || s.params == null) return fb;
        JsonElement v = s.params.get(key);
        try {
            return v == null || !v.isJsonPrimitive() ? fb : v.getAsDouble();
        } catch (RuntimeException e) {
            return fb;
        }
    }

    private static AbilityRef ref(String trigger) {
        ItemDef d = Eventyr.get().content().items.get(AXIOM);
        if (d == null) return null;
        for (AbilityRef r : d.abilities) if (trigger.equals(r.trigger)) return r;
        return null;
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        instance = this;
        store.load();
        int back = Terrain.recover();
        if (back > 0) Eventyr.get().getLogger().warning("ASCENSION crash recovery: put back " + back + " blocks from immortal_restore.txt");
        loadAirborne();
        for (Player p : Bukkit.getOnlinePlayers()) bringDown(p);
        AbilityModule am = AbilityModule.get();
        if (am != null) am.registerSignature(SIG, ctx -> false);   // the ultimate runs on Sneak + F (onSwap), not as a passive
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.immortal.ImmortalModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        Ascension.abort();
        for (Prism pr : prisms.values()) pr.remove();
        prisms.clear();
        Fx.stopAll();
        store.save(false);
        instance = null;
    }

    // ------------------------------------------------------------------ holding

    static boolean isAxiom(ItemStack s) {
        return AXIOM.equals(ItemModule.idOf(s));
    }

    private static String serial(ItemStack s) {
        return s.getPersistentDataContainer().get(SERIAL, PersistentDataType.STRING);
    }

    private boolean current(ItemStack s) {
        return store.serial != null && store.serial.equals(serial(s));
    }

    /** True if {@code p} holds the one real Axiom in the main hand. */
    boolean holds(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        return isAxiom(hand) && current(hand) && store.held() && p.getUniqueId().equals(store.holder);
    }

    void prism(Player p, Consumer<Prism> c) {
        Prism pr = prisms.get(p.getUniqueId());
        if (pr != null) c.accept(pr);
    }

    private boolean[] ready(Player p) {
        long[] w = wards.computeIfAbsent(p.getUniqueId(), u -> new long[3]);
        long now = Bukkit.getCurrentTick();
        return new boolean[]{w[0] <= now, w[1] <= now, w[2] <= now};
    }

    private void tick() {
        long now = Bukkit.getCurrentTick();
        Fx.tickAll();
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean h = holds(p) && !p.isDead() && p.getGameMode() != org.bukkit.GameMode.SPECTATOR;
            Prism pr = prisms.get(p.getUniqueId());
            if (h) {
                if (pr == null || !pr.valid() || !pr.where().getWorld().equals(p.getWorld())) {
                    if (pr != null) pr.remove();
                    pr = new Prism(p);
                    prisms.put(p.getUniqueId(), pr);
                }
                pr.tick(ready(p));
                if (now % 40 == 0) p.getWorld().spawnParticle(Particle.DUST, pr.where(), 1, 0.2, 0.2, 0.2, 0, Fx.dust(Fx.prism((int) (now / 40)), 0.7f));
                if (now % 5 == 0) hud(p, pr, now);
            } else {
                if (pr != null) {
                    pr.remove();
                    prisms.remove(p.getUniqueId());
                }
                readyMask.remove(p.getUniqueId());
            }
        }
        if (now % 100 == 0) for (Player p : Bukkit.getOnlinePlayers()) check(p);
        if (now % 1200 == 0) store.save(true);
        if (now % 72000 == 900) lapseCheck();
        handled.removeIf(u -> Bukkit.getEntity(u) == null);
    }

    // ------------------------------------------------------------------ cooldowns

    private static boolean ready(Player p, String key, String name) {
        AbilityModule am = AbilityModule.get();
        if (am == null) return true;
        long left = am.cooldownLeft(p, AXIOM + ":" + key);
        if (left <= 0) return true;
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.TIMES, Title.Times.times(Duration.ZERO, Duration.ofMillis(700), Duration.ofMillis(200)));
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.TITLE, Component.empty());
        p.sendTitlePart(net.kyori.adventure.title.TitlePart.SUBTITLE, Component.text("⏳ " + name + " · "
                + (left >= 1200 ? (left / 1200) + "m " + (left % 1200) / 20 + "s" : String.format(Locale.ROOT, "%.1fs", left / 20.0)),
                TextColor.color(0xFF9A7A)));
        return false;
    }

    private static void cooldown(Player p, String key, int ticks) {
        AbilityModule am = AbilityModule.get();
        if (am != null) am.setCooldown(p, AXIOM + ":" + key, Math.max(1, ticks));
    }

    // ------------------------------------------------------------------ recharge HUD

    private static final String[] HUD_NAME = {"Lance", "Fold", "Starfall", "ASCENSION"};
    private static final String[] HUD_GLYPH = {"✦", "◈", "✸", "❖"};
    private static final int[] HUD_COLOUR = {0x3AD8FF, 0xC04DFF, 0xFFE83A, 0xFFFFFF};

    /** Ticks left on the four cooldowns: Lance, Fold, Starfall Lattice, ASCENSION (the last also from the player). */
    private long[] left(Player p) {
        AbilityModule am = AbilityModule.get();
        long[] out = new long[4];
        if (am == null) return out;
        out[0] = am.cooldownLeft(p, AXIOM + ":" + key(ref("right_click"), "piercing_beam"));
        out[1] = am.cooldownLeft(p, AXIOM + ":" + key(ref("sneak_right_click"), "blink"));
        out[2] = am.cooldownLeft(p, AXIOM + ":" + key(ref("swap_hand"), "shockwave"));
        long ultMs = p.getPersistentDataContainer().getOrDefault(ULT_UNTIL, PersistentDataType.LONG, 0L) - System.currentTimeMillis();
        out[3] = Math.max(am.cooldownLeft(p, AXIOM + ":" + key(ref("passive"), "sig:" + SIG)), ultMs > 0 ? ultMs / 50 : 0);
        return out;
    }

    private static String time(long ticks) {
        return ticks >= 1200 ? (ticks / 1200) + "m" + (ticks % 1200 >= 20 ? " " + (ticks % 1200) / 20 + "s" : "")
                : String.format(Locale.ROOT, "%.1fs", ticks / 20.0);
    }

    /**
     * The holder's recharge feedback: a status line with all four moves (bright = ready, grey + time = recharging,
     * plus the Falling Star combo pips), and the moment a move comes back a chime, a prism flare in its colour and a
     * prism spin; ASCENSION coming back gets its own call. Status every 10 ticks, edges checked every 5.
     */
    private void hud(Player p, Prism pr, long now) {
        long[] left = left(p);
        int mask = 0;
        for (int i = 0; i < 4; i++) if (left[i] <= 0) mask |= 1 << i;
        Integer before = readyMask.put(p.getUniqueId(), mask);
        if (before != null) {
            int fresh = mask & ~before;
            for (int i = 0; i < 4; i++) if ((fresh & (1 << i)) != 0) recharged(p, pr, i);
            if (fresh != 0) hudUntil.put(p.getUniqueId(), now + 40);
        }
        if (now % 10 != 0 || Ascension.active != null && Ascension.active.carries(p) || Ascension.running(p)) return;
        long[] c = combo.get(p.getUniqueId());
        int need = Math.max(1, (int) num("melee_star_combo", 3));
        int have = c == null || now - c[1] > 60 ? 0 : (int) c[0];
        // only while fighting (a move recharging, a combo running) or just after something came back: an idle holder's
        // action bar stays free for wings, Colosseum timers and the rest
        if (left[0] <= 0 && left[1] <= 0 && left[2] <= 0 && have == 0 && now >= hudUntil.getOrDefault(p.getUniqueId(), 0L)) return;
        Component line = Component.empty();
        for (int i = 0; i < 4; i++) {
            if (i > 0) line = line.append(Component.text("   "));
            boolean ok = left[i] <= 0;
            Component name = i == 3 && ok ? gradient("❖ ASCENSION", true)
                    : Component.text(HUD_GLYPH[i] + " " + HUD_NAME[i], TextColor.color(ok ? HUD_COLOUR[i] : 0x6E6A80));
            line = line.append(name);
            if (!ok) line = line.append(Component.text(" " + time(left[i]), TextColor.color(0xA49CC0)));
        }
        StringBuilder pips = new StringBuilder("   ★ ");
        for (int i = 0; i < need; i++) pips.append(i < have ? '●' : '○');
        line = line.append(Component.text(pips.toString(), TextColor.color(have > 0 ? 0xFFE9A0 : 0x6E6A80)));
        dk.ondskabensherre.eventyr.util.ActionBar.hud(p, line);
    }

    private void recharged(Player p, Prism pr, int i) {
        Location at = pr.where();
        if (i < 3) {
            p.playSound(p, Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.PLAYERS, 1f, 1.1f + i * 0.3f);
            p.playSound(p, Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.PLAYERS, 0.5f, 1.4f + i * 0.2f);
            Sky.flare(at, HUD_COLOUR[i], 0.7f, 5);
            pr.burst(6);
            return;
        }
        p.playSound(p, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 1f, 1.5f);
        p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.6f, 1.8f);
        p.playSound(p, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, SoundCategory.PLAYERS, 1f, 0.7f);
        Sky.flare(at, -1, 1.6f, 10);
        pr.burst(20);
        for (int k = 0; k < 7; k++) {
            int col = Fx.prism(k);
            double a = k * Math.PI * 2 / 7;
            Location base = p.getLocation().add(Math.cos(a) * 1.2, 0.2, Math.sin(a) * 1.2);
            Fx.line(base, base.clone().add(0, 4, 0), 0.5, l -> Fx.dust(l, col, 1f, 1, 0));
        }
        dk.ondskabensherre.eventyr.util.ActionBar.message(p, gradient("❖ ASCENSION is ready · Sneak + F", true), 60);
    }

    private static String key(AbilityRef r, String fb) {
        return r == null ? fb : r.id;
    }

    private static int cd(AbilityRef r, int fb) {
        return r == null ? fb : r.cooldown;
    }

    // ------------------------------------------------------------------ input

    /** Held-item tier (LOW, like the mythics): the Axiom owns every click while held. */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() == Action.PHYSICAL) return;
        Player p = e.getPlayer();
        if (!isAxiom(p.getInventory().getItemInMainHand())) return;
        if (Input.skip(p)) return;
        long now = Bukkit.getCurrentTick();
        Action a = e.getAction();
        boolean left = a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK;
        if (!holds(p)) {
            if (!left && !Input.blockFirst(e)) {
                Input.claim(p);   // a false copy does nothing (the generic item abilities stay quiet too)
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            }
            return;
        }
        if (left) {
            Fx.later(1, () -> {
                Long hit = lastHit.get(p.getUniqueId());
                if (p.isOnline() && (hit == null || hit < now) && holds(p)) AxiomMoves.slash(p, false);
            });
            return;
        }
        if (Input.blockFirst(e)) return;
        Input.claim(p);
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        if (Ascension.running(p)) return;
        if (p.isSneaking()) {
            AbilityRef r = ref("sneak_right_click");
            if (!ready(p, key(r, "blink"), "Fold")) return;
            if (AxiomMoves.fold(p, prisms.get(p.getUniqueId()))) cooldown(p, key(r, "blink"), cd(r, 160));
        } else {
            AbilityRef r = ref("right_click");
            if (!ready(p, key(r, "piercing_beam"), "Prism Lance")) return;
            AxiomMoves.lance(p);
            prism(p, pr -> pr.burst(5));
            cooldown(p, key(r, "piercing_beam"), cd(r, 40));
        }
    }

    /** F = Gravity Lattice, Sneak + F = ASCENSION. Runs before AbilityModule (HIGH, which skips a cancelled swap). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (!isAxiom(p.getInventory().getItemInMainHand())) return;
        e.setCancelled(true);
        if (!holds(p) || Ascension.running(p)) return;
        if (p.isSneaking()) {
            AbilityRef r = ref("passive");
            String k = key(r, "sig:" + SIG);
            // the ultimate's cooldown also lives on the player, so logging out and in does not reset it
            long leftMs = p.getPersistentDataContainer().getOrDefault(ULT_UNTIL, PersistentDataType.LONG, 0L) - System.currentTimeMillis();
            AbilityModule am = AbilityModule.get();
            if (leftMs > 0 && am != null && am.cooldownLeft(p, AXIOM + ":" + k) <= 0) cooldown(p, k, (int) Math.min(Integer.MAX_VALUE, leftMs / 50));
            if (!ready(p, k, "ASCENSION")) return;
            if (p.isInsideVehicle()) {   // the camera would pull them off a seat and land them in the empty air where it was
                p.sendActionBar(Component.text("Step down first", NamedTextColor.RED));
                return;
            }
            if (Ascension.start(this, p)) {
                int ticks = cd(r, 12000);
                cooldown(p, k, ticks);
                p.getPersistentDataContainer().set(ULT_UNTIL, PersistentDataType.LONG, System.currentTimeMillis() + ticks * 50L);
            }
        } else {
            AbilityRef r = ref("swap_hand");
            if (!ready(p, key(r, "shockwave"), "Gravity Lattice")) return;
            AxiomMoves.lattice(p);
            prism(p, pr -> pr.burst(10));
            cooldown(p, key(r, "shockwave"), cd(r, 400));
        }
    }

    /** The prism slash: heavy melee hits at the staff's own rhythm (attack speed from the params). */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (Damage.isAbilityDamage() || !(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK || !holds(p)) return;
        long now = Bukkit.getCurrentTick();
        lastHit.put(p.getUniqueId(), now);
        int gap = (int) Math.round(20 / Math.max(0.2, num("melee_attack_speed", 1.4)));
        Long last = lastMelee.get(p.getUniqueId());
        if (last != null && now - last < gap) {
            e.setDamage(2);
            return;
        }
        lastMelee.put(p.getUniqueId(), now);
        double dmg = num("melee_damage", 60);
        e.setDamage(victim instanceof Player ? dmg * 0.4 : dmg);
        AxiomMoves.slash(p, true);
        // every third heavy hit within 3 s calls a Falling Star onto the one just struck
        long[] c = combo.computeIfAbsent(p.getUniqueId(), u -> new long[2]);
        if (now - c[1] > 60) c[0] = 0;
        c[1] = now;
        if (++c[0] >= Math.max(1, (int) num("melee_star_combo", 3))) {
            c[0] = 0;
            AxiomMoves.fallingStar(p, victim);
        } else {
            prism(p, pr -> pr.burst(2));
        }
        Fx.dust(Fx.center(victim), Fx.prism((int) (now % 7)), 1.8f, 8, 0.3);
        Fx.push(victim, Fx.flat(victim.getLocation().toVector().subtract(p.getLocation().toVector())).multiply(0.5).setY(0.25));
    }

    /** Three prism shards each stop one projectile, then need ward_cooldown ticks to grow back. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onProjectile(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player p) || !(e.getDamager() instanceof Projectile proj) || !holds(p)) return;
        long now = Bukkit.getCurrentTick();
        long[] w = wards.computeIfAbsent(p.getUniqueId(), u -> new long[3]);
        for (int i = 0; i < 3; i++) {
            if (w[i] > now) continue;
            w[i] = now + (long) num("ward_cooldown", 100);
            e.setCancelled(true);
            proj.remove();
            Prism pr = prisms.get(p.getUniqueId());
            Location at = pr != null ? pr.shard(i) : p.getEyeLocation();
            Fx.flash(at, Fx.prism(i * 2));
            Fx.dust(at, Fx.prism(i * 2), 1.5f, 10, 0.25);
            Fx.fx(Particle.END_ROD, at, 6, 0.1, 0.08);
            Fx.sound(at, Sound.BLOCK_AMETHYST_CLUSTER_BREAK, 1f, 1.6f);
            Fx.sound(at, Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.8f);
            return;
        }
    }

    /** No fall damage while held; nothing hurts the caster while the ASCENSION camera carries them. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Ascension a = Ascension.active;
        if (a != null && a.carries(p)) {
            e.setCancelled(true);
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && holds(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDismount(EntityDismountEvent e) {
        Ascension a = Ascension.active;
        if (a != null && e.getEntity() instanceof Player p && a.carries(p) && a.isRig(e.getDismounted())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ airborne casters (crash-safe)

    void markAirborne(Player p, Location back) {
        airborne.put(p.getUniqueId(), back.clone());
        saveAirborne();
    }

    void clearAirborne(UUID u) {
        if (airborne.remove(u) != null) saveAirborne();
    }

    private void saveAirborne() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Location> en : airborne.entrySet()) y.set(en.getKey().toString(), en.getValue());
        try {
            if (airborne.isEmpty()) Files.deleteIfExists(airFile);
            else {
                Files.createDirectories(airFile.getParent());
                Files.writeString(airFile, y.saveToString(), StandardCharsets.UTF_8);
            }
        } catch (IOException ex) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not write immortal_return.yml", ex);
        }
    }

    private void loadAirborne() {
        airborne.clear();
        if (!Files.exists(airFile)) return;
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(Files.readString(airFile, StandardCharsets.UTF_8));
            for (String k : y.getKeys(false)) {
                Location l = y.getLocation(k);
                if (l != null) airborne.put(UUID.fromString(k), l);
            }
        } catch (Exception ex) {
            Eventyr.get().getLogger().log(Level.WARNING, "immortal_return.yml unreadable", ex);
        }
    }

    /** A caster left in the sky by a crash or quit is put back where they cast from. */
    private void bringDown(Player p) {
        Location back = airborne.get(p.getUniqueId());
        if (back == null) return;
        if (p.isInsideVehicle()) p.leaveVehicle();
        p.setFallDistance(0);
        dk.ondskabensherre.eventyr.util.Travel.teleport(p, back);
        dk.ondskabensherre.eventyr.util.Travel.guardFall(p);
        clearAirborne(p.getUniqueId());
    }

    // ------------------------------------------------------------------ forging

    private static boolean isMythicWeapon(ItemStack s) {
        String id = ItemModule.idOf(s);
        if (id == null || !Eventyr.get().content().mythics.containsKey(id)) return false;
        ItemDef d = Eventyr.get().content().items.get(id);
        return d != null && d.isWeapon();
    }

    /** Exactly one shard and two different, unstacked mythic weapons; no other ingredients. */
    /**
     * Owner 2026-11-06: "make it mythic in center any. and 8 shards around it". A 3x3 crafting grid with any one mythic
     * weapon in the centre and an Axiom Shard in each of the 8 slots around it. Returns {centre} or null.
     */
    private static int[] recipe(ItemStack[] matrix) {
        if (matrix.length != 9) return null;
        ItemStack centre = matrix[4];
        if (centre == null || centre.isEmpty() || centre.getAmount() != 1 || !isMythicWeapon(centre)) return null;
        for (int i = 0; i < 9; i++) {
            if (i == 4) continue;
            ItemStack s = matrix[i];
            if (s == null || s.isEmpty() || !SHARD.equals(ItemModule.idOf(s))) return null;
        }
        return new int[]{4};
    }

    private ItemStack preview() {
        ItemModule im = ItemModule.get();
        ItemStack s = im == null ? null : im.create(AXIOM, 1);
        if (s == null) return null;
        decorate(s);
        return s;
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        CraftingInventory inv = e.getInventory();
        int[] r = recipe(inv.getMatrix());
        if (r == null) return;
        // Owner 2026-11-06: "remove the crafting of axiom". The Axiom cannot be forged until the owner turns it back on
        // (config immortal.axiom_crafting: true).
        if (!Eventyr.get().getConfig().getBoolean("immortal.axiom_crafting", true)) { inv.setResult(null); return; }
        inv.setResult(store.held() ? null : preview());
    }

    /**
     * The forge itself is done by hand (never by vanilla crafting, which would just eat the mythics): called from
     * {@link #onClick} for any click on a crafting result slot that shows the Axiom, after the click was cancelled.
     */
    private void forge(Player p, CraftingInventory inv, boolean toInventory) {
        ItemStack[] m = inv.getMatrix();
        int[] r = recipe(m);
        if (r == null || store.held() || !Eventyr.get().getConfig().getBoolean("immortal.axiom_crafting", true)) {
            inv.setResult(null);
            return;
        }
        ItemStack first = m[4];
        String firstId = ItemModule.idOf(first), secondId = null;
        if (!MythicModule.canUse(p, first)) {
            warn(p, "Only the true bearer of the mythic can give it to the Axiom.");
            return;
        }
        // Prepare the output before releasing either mythic; a missing item definition must never eat ingredients.
        ItemModule items = ItemModule.get();
        ItemStack axiom = items == null ? null : items.create(AXIOM, 1);
        if (axiom == null) { warn(p, "The Axiom cannot be forged yet."); return; }
        if (!releaseMythics(first, p)) {
            inv.setResult(null);
            warn(p, "The forge failed. Your Axiom Shard has been kept.");
            return;
        }
        for (int i = 0; i < 9; i++) {
            if (i == 4) { m[i] = null; continue; }
            if (m[i].getAmount() > 1) m[i].setAmount(m[i].getAmount() - 1); else m[i] = null;
        }
        inv.setMatrix(m);
        inv.setResult(null);
        claim(p, axiom, "forged");
        if (!toInventory && (p.getItemOnCursor() == null || p.getItemOnCursor().isEmpty())) p.setItemOnCursor(axiom);
        else give(p, axiom);
        p.updateInventory();
        forged(p, firstId, secondId);
    }

    /** Both releases commit together; any failure leaves the shard untouched and creates no Axiom. */
    private boolean releaseMythics(ItemStack first, Player p) {
        try {
            if (MythicModule.release(List.of(first), p, "gave it to the Axiom")) return true;
        } catch (RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Mythic releases for the Axiom failed", ex);
        }
        Eventyr.get().getLogger().severe("Axiom forge aborted for " + p.getName() + " (" + ItemModule.idOf(first)
                + "): the release did not commit; shards retained, no Axiom created");
        return false;
    }

    private static String name(String id) {
        ItemDef d = id == null ? null : Eventyr.get().content().items.get(id);
        return d == null ? String.valueOf(id) : d.name;
    }

    private void forged(Player p, String firstId, String secondId) {
        Bukkit.broadcast(gradient("A new law of the world was written.", false));
        Bukkit.broadcast(Component.text(p.getName() + " gave " + name(firstId) + " to eight Axiom Shards and forged ", PALE)
                .append(gradient(name(AXIOM), true)).append(Component.text(". The mythic returns to the world.", PALE)));
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.playSound(o, Sound.BLOCK_END_PORTAL_SPAWN, SoundCategory.PLAYERS, 0.6f, 1.4f);
            o.playSound(o, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, 0.6f, 0.7f);
        }
        p.showTitle(Title.title(gradient("IMMORTAL", true), Component.text("Axiom, the Fourth-Wall Prism", PALE)));
        Location at = p.getLocation();
        for (int k = 0; k < 7; k++) {
            int col = Fx.prism(k);
            double a = k * Math.PI * 2 / 7;
            Location base = at.clone().add(Math.cos(a) * 1.4, 0, Math.sin(a) * 1.4);
            Fx.line(base, base.clone().add(0, 14, 0), 0.6, l -> Fx.dust(l, col, 1.2f, 1, 0));
        }
        Fx.flash(at.clone().add(0, 1, 0), 0xFFFFFF);
    }

    // ------------------------------------------------------------------ one copy

    private static void stamp(ItemStack s, String serial) {
        s.editPersistentDataContainer(pdc -> pdc.set(SERIAL, PersistentDataType.STRING, serial));
    }

    private void claim(Player p, ItemStack s, String how) {
        store.serial = AxiomStore.newSerial();
        store.status = AxiomStore.HELD;
        store.holder = p.getUniqueId();
        store.holderName = p.getName();
        store.lastSeen = System.currentTimeMillis();
        if (store.firstOwned == 0) store.firstOwned = store.lastSeen;
        store.pending = null;
        store.pendingFor = null;
        store.addLineage(p.getName(), p.getUniqueId(), how);
        store.dirty();
        store.save(true);
        stamp(s, store.serial);
        decorate(s);
    }

    private void transfer(Player p, ItemStack s) {
        String old = store.holderName;
        store.holder = p.getUniqueId();
        store.holderName = p.getName();
        store.lastSeen = System.currentTimeMillis();
        store.addLineage(p.getName(), p.getUniqueId(), "took");
        store.save(true);
        decorate(s);
        Bukkit.broadcast(Component.text(p.getName() + " took ", PALE).append(gradient(name(AXIOM), true))
                .append(Component.text(" from " + (old == null || old.isEmpty() ? "its last bearer" : old) + ".", PALE)));
        p.playSound(p, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 0.8f, 0.7f);
    }

    private static void dust(Player p) {
        Location c = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.WHITE_ASH, c, 30, 0.3, 0.4, 0.3, 0.02);
        p.playSound(c, Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1f, 0.6f);
        p.sendMessage(Component.text("The false Axiom shatters into light. There is only one.", NamedTextColor.GRAY));
    }

    /** Whether {@code p} carries the real Axiom anywhere. */
    private boolean carries(Player p) {
        for (ItemStack s : p.getInventory().getContents()) if (isAxiom(s) && current(s)) return true;
        return isAxiom(p.getItemOnCursor()) && current(p.getItemOnCursor());
    }

    /** Judges every Axiom in a player's inventory: claims, transfers, turns false copies to light, refreshes lore. */
    void check(Player p) {
        PlayerInventory inv = p.getInventory();
        boolean[] kept = {false};
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!isAxiom(s)) continue;
            String before = s.getPersistentDataContainer().get(DECO, PersistentDataType.STRING);
            ItemStack r = judge(p, s, kept);
            if (r != s || !java.util.Objects.equals(before, s.getPersistentDataContainer().get(DECO, PersistentDataType.STRING))) inv.setItem(i, r);
        }
        ItemStack cur = p.getItemOnCursor();
        if (isAxiom(cur)) {
            ItemStack r = judge(p, cur, kept);
            if (r != cur) p.setItemOnCursor(r);
        }
        if (store.held() && p.getUniqueId().equals(store.holder)) {
            store.lastSeen = System.currentTimeMillis();
            store.dirty();
        }
    }

    private ItemStack judge(Player p, ItemStack s, boolean[] kept) {
        String serial = serial(s);
        if (kept[0]) {
            dust(p);
            return null;
        }
        if (serial == null) {
            if (!store.held() || (p.getUniqueId().equals(store.holder) && !carries(p))) {
                claim(p, s, store.held() ? "restored" : "claimed");   // an admin give / restore becomes the real one
                kept[0] = true;
                return s;
            }
            dust(p);
            return null;
        }
        if (!serial.equals(store.serial)) {
            dust(p);
            return null;
        }
        if (!store.held()) {
            claim(p, s, "claimed");
        } else if (!p.getUniqueId().equals(store.holder)) {
            Player h = Bukkit.getPlayer(store.holder);
            if (h != null && carries(h)) {
                dust(p);
                return null;
            }
            transfer(p, s);
        } else {
            decorate(s);
        }
        kept[0] = true;
        return s;
    }

    private void lapseCheck() {
        long limit = Eventyr.get().getConfig().getLong("mythics.inactive_days", 14) * DAY_MS;
        long now = System.currentTimeMillis();
        if (!store.held() || Bukkit.getPlayer(store.holder) != null) return;
        if (store.lastSeen > 0 && now - store.lastSeen < limit) return;
        String old = store.holderName;
        store.addLineage(old, store.holder, "lapsed");
        store.serial = AxiomStore.newSerial();
        store.status = AxiomStore.UNCLAIMED;
        store.holder = null;
        store.holderName = "";
        store.pending = null;
        store.pendingFor = null;
        store.save(true);
        Bukkit.broadcast(gradient(name(AXIOM), true).append(Component.text(" has slipped from " + old + "'s grasp after "
                + (limit / DAY_MS) + " days away. It can be forged again.", PALE)));
    }

    private void give(Player h, ItemStack s) {
        Map<Integer, ItemStack> left = h.getInventory().addItem(s);
        if (!left.isEmpty()) left = h.getEnderChest().addItem(left.values().toArray(new ItemStack[0]));
        for (ItemStack l : left.values()) protect(h.getWorld().dropItem(h.getLocation(), l));
    }

    /** Puts the real Axiom back with its bearer (inventory, ender chest, or waiting for them), or at world spawn. */
    private void rescue(ItemStack s, Location from) {
        if (!isAxiom(s) || !current(s)) return;
        if (store.held()) {
            Player h = Bukkit.getPlayer(store.holder);
            if (h == null) {
                store.setPending(store.holder, s);
                store.save(true);
                return;
            }
            give(h, s);
            h.sendMessage(Component.text("The Axiom refused to be lost and came back to you.", PALE));
            return;
        }
        World w = from.getWorld();
        Location spot = w.getHighestBlockAt(w.getSpawnLocation()).getLocation().add(0.5, 1.2, 0.5);
        protect(w.dropItem(spot, s, i -> i.setVelocity(new Vector())));
    }

    private static void protect(Item item) {
        item.setInvulnerable(true);
        item.setUnlimitedLifetime(true);
        item.setCanMobPickup(false);
        item.setGlowing(true);
    }

    private void warn(Player p, String text) {
        long now = System.currentTimeMillis();
        Long last = warned.get(p.getUniqueId());
        if (last != null && now - last < 2000) return;
        warned.put(p.getUniqueId(), now);
        p.sendActionBar(Component.text(text, NamedTextColor.RED));
    }

    // ------------------------------------------------------------------ name and tooltip

    /** Text in a seven-colour gradient (bold optional). */
    static Component gradient(String text, boolean bold) {
        Component out = Component.empty();
        int n = Math.max(1, text.length() - 1);
        for (int i = 0; i < text.length(); i++) {
            double f = i / (double) n * (Fx.PRISM.length - 1);
            int a = Fx.PRISM[(int) Math.floor(f)], b = Fx.PRISM[Math.min(Fx.PRISM.length - 1, (int) Math.floor(f) + 1)];
            double t = f - Math.floor(f);
            int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
            int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
            int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
            Component c = Component.text(text.charAt(i), TextColor.color(r, g, bl)).decoration(TextDecoration.ITALIC, false);
            if (bold) c = c.decorate(TextDecoration.BOLD);
            out = out.append(c);
        }
        return out;
    }

    private static Component plain(String s, int rgb) {
        return Component.text(s, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false);
    }

    private static String ordinal(int n) {
        return n <= 1 ? "single" : n == 2 ? "second" : n == 3 ? "third" : n + "th";
    }

    private static String secs(int ticks) {
        return ticks >= 1200 && ticks % 1200 == 0 ? (ticks / 1200) + "m" : ticks % 20 == 0 ? (ticks / 20) + "s" : String.format(Locale.ROOT, "%.1fs", ticks / 20.0);
    }

    /** The gradient name and the Immortal tooltip, rebuilt only when content or the lineage changed. */
    void decorate(ItemStack s) {
        String mark = Eventyr.get().content().version + "#" + String.join(">", store.lastHolders(3)).hashCode();
        if (mark.equals(s.getPersistentDataContainer().get(DECO, PersistentDataType.STRING))) return;
        ItemDef d = Eventyr.get().content().items.get(AXIOM);
        s.setData(DataComponentTypes.ITEM_NAME, gradient(d == null ? "Axiom, the Fourth-Wall Prism" : d.name, true));
        List<Component> lore = new ArrayList<>();
        lore.add(plain("Staff · ", 0x707070).append(gradient("Immortal", false)));
        lore.add(gradient("Only one exists. Ever.", true));
        if (d != null && d.lore != null) {
            lore.add(Component.empty());
            for (String l : ItemModule.wrap(d.lore, 38)) lore.add(plain(l, 0xB8B0D0).decorate(TextDecoration.ITALIC));
        }
        lore.add(Component.empty());
        lore.add(plain("Strikes for " + (int) num("melee_damage", 60) + " · " + num("melee_attack_speed", 1.4) + " per second", 0xA8A8A8));
        AbilityRef rc = ref("right_click"), src = ref("sneak_right_click"), sw = ref("swap_hand"), ult = ref("passive");
        lore.add(plain("Every " + ordinal((int) num("melee_star_combo", 3)) + " heavy hit calls a Falling Star.", 0xA8A8A8));
        lore.add(plain("★ [Right-click] Prism Lance · " + secs(cd(rc, 40)), 0xFFC94A));
        lore.add(plain("★ [Sneak + Right-click] Fold · " + secs(cd(src, 160)), 0xFFC94A));
        lore.add(plain("★ [F] Starfall Lattice · " + secs(cd(sw, 400)), 0xFFC94A));
        lore.add(plain("★ [Sneak + F] ", 0xFFC94A).append(gradient("ASCENSION", true)).append(plain(" · " + secs(cd(ult, 12000)), 0xFFC94A)));
        lore.add(plain("Three prism shards each stop one arrow.", 0xA8A8A8));
        lore.add(plain("You never take fall damage.", 0xA8A8A8));
        List<String> names = store.lastHolders(3);
        if (!names.isEmpty()) {
            lore.add(Component.empty());
            lore.add(plain("Bearers: " + String.join(" → ", names), 0x9A8FB0));
        }
        s.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        s.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
        s.editPersistentDataContainer(pdc -> pdc.set(DECO, PersistentDataType.STRING, mark));
    }

    // ------------------------------------------------------------------ listeners: players

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Fx.later(2, () -> {
            if (!p.isOnline()) return;
            bringDown(p);
            ItemStack pend = store.takePending(p.getUniqueId());
            if (pend != null && isAxiom(pend) && current(pend)) give(p, pend);
            check(p);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Ascension a = Ascension.active;
        if (a != null && a.carries(p)) a.land();
        Prism pr = prisms.remove(p.getUniqueId());
        if (pr != null) pr.remove();
        if (store.held() && p.getUniqueId().equals(store.holder)) {
            store.lastSeen = System.currentTimeMillis();
            store.dirty();
        }
        warned.remove(p.getUniqueId());
        combo.remove(p.getUniqueId());
        readyMask.remove(p.getUniqueId());
        hudUntil.remove(p.getUniqueId());
        lastMelee.remove(p.getUniqueId());
        lastHit.remove(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPickup(EntityPickupItemEvent e) {
        ItemStack s = e.getItem().getItemStack();
        if (!isAxiom(s)) return;
        if (!(e.getEntity() instanceof Player p)) {
            e.setCancelled(true);
            return;
        }
        String serial = serial(s);
        if (serial != null && !serial.equals(store.serial)) {
            e.setCancelled(true);
            handled.add(e.getItem().getUniqueId());
            e.getItem().remove();
            dust(p);
            return;
        }
        Fx.later(0, () -> { if (p.isOnline()) check(p); });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (isAxiom(e.getItemDrop().getItemStack())) protect(e.getItemDrop());
    }

    private static boolean isOwn(Inventory top) {
        InventoryType t = top.getType();
        return t == InventoryType.CRAFTING || t == InventoryType.CREATIVE || t == InventoryType.PLAYER;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getSlotType() == InventoryType.SlotType.RESULT && e.getClickedInventory() instanceof CraftingInventory ci
                && isAxiom(e.getCurrentItem())) {
            e.setCancelled(true);
            forge(p, ci, e.isShiftClick() || e.getHotbarButton() >= 0);
            return;
        }
        ItemStack hotbar = e.getHotbarButton() >= 0 ? p.getInventory().getItem(e.getHotbarButton()) : null;
        boolean cursor = isAxiom(e.getCursor()), cur = isAxiom(e.getCurrentItem()), hb = isAxiom(hotbar);
        boolean off = e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND && isAxiom(p.getInventory().getItemInOffHand());
        if (!cursor && !cur && !hb && !off) return;
        if ((cursor && e.getCurrentItem() != null && e.getCurrentItem().getType().name().endsWith("BUNDLE"))
                || (cur && e.getCursor() != null && e.getCursor().getType().name().endsWith("BUNDLE"))) {
            e.setCancelled(true);
            return;
        }
        Inventory top = e.getView().getTopInventory();
        if (!isOwn(top)) {
            boolean inTop = e.getRawSlot() >= 0 && e.getRawSlot() < top.getSize();
            if ((inTop && (cursor || hb || off)) || (!inTop && cur && (e.isShiftClick() || e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY))) {
                e.setCancelled(true);
                warn(p, "The Axiom cannot be stored. It stays with its bearer.");
                return;
            }
        }
        Fx.later(0, () -> { if (p.isOnline()) check(p); });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (!isAxiom(e.getOldCursor())) return;
        Inventory top = e.getView().getTopInventory();
        if (isOwn(top)) return;
        for (int raw : e.getRawSlots()) {
            if (raw < top.getSize()) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(InventoryMoveItemEvent e) {
        if (isAxiom(e.getItem())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHopperPickup(InventoryPickupItemEvent e) {
        if (isAxiom(e.getItem().getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFrame(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        Entity t = e.getRightClicked();
        if (!(t instanceof org.bukkit.entity.ItemFrame || t instanceof org.bukkit.entity.Allay || t instanceof org.bukkit.entity.ArmorStand
                || t instanceof org.bukkit.entity.Mannequin)) return;
        ItemStack hand = e.getHand() == EquipmentSlot.OFF_HAND ? e.getPlayer().getInventory().getItemInOffHand() : e.getPlayer().getInventory().getItemInMainHand();
        if (isAxiom(hand)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onArmorStand(org.bukkit.event.player.PlayerArmorStandManipulateEvent e) {
        if (isAxiom(e.getPlayerItem())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlockUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !isAxiom(e.getItem())) return;
        Block b = e.getClickedBlock();
        String n = b.getType().name();
        if (b.getType() == org.bukkit.Material.DECORATED_POT || b.getType() == org.bukkit.Material.CHISELED_BOOKSHELF
                || b.getType() == org.bukkit.Material.LECTERN || b.getType() == org.bukkit.Material.FLOWER_POT || n.endsWith("_SHELF")
                || n.endsWith("CAMPFIRE") || b.getType() == org.bukkit.Material.JUKEBOX || b.getType() == org.bukkit.Material.VAULT) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    // ------------------------------------------------------------------ listeners: item entities

    @EventHandler(priority = EventPriority.LOW)
    public void onItemSpawn(ItemSpawnEvent e) {
        ItemStack s = e.getEntity().getItemStack();
        if (!isAxiom(s)) return;
        String serial = serial(s);
        if (serial != null && !serial.equals(store.serial)) {
            e.setCancelled(true);
            return;
        }
        protect(e.getEntity());
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity ent : e.getEntities()) {
            if (!(ent instanceof Item item) || !isAxiom(item.getItemStack())) continue;
            String serial = serial(item.getItemStack());
            if (serial != null && !serial.equals(store.serial)) {
                handled.add(item.getUniqueId());
                item.remove();
                continue;
            }
            protect(item);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onItemDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Item item) || !isAxiom(item.getItemStack())) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID && handled.add(item.getUniqueId())) {
            ItemStack s = item.getItemStack();
            Location at = item.getLocation();
            item.remove();
            rescue(s, at);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onItemBurn(EntityCombustEvent e) {
        if (e.getEntity() instanceof Item item && isAxiom(item.getItemStack())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDespawn(ItemDespawnEvent e) {
        if (!isAxiom(e.getEntity().getItemStack())) return;
        e.setCancelled(true);
        protect(e.getEntity());
    }

    @EventHandler
    public void onRemove(EntityRemoveEvent e) {
        if (!(e.getEntity() instanceof Item item) || !isAxiom(item.getItemStack())) return;
        if (!handled.add(item.getUniqueId())) return;
        switch (e.getCause()) {
            case DEATH, DESPAWN, OUT_OF_WORLD, EXPLODE, ENTER_BLOCK, HIT, DISCARD -> rescue(item.getItemStack(), item.getLocation());
            default -> { }
        }
    }

    @Override
    public void reload() {
        for (Player p : Bukkit.getOnlinePlayers()) check(p);
    }
}
