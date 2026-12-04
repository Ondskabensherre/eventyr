package dk.ondskabensherre.eventyr.gang;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.colosseum.ColosseumModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Small rigged pets from gangs and rare content rewards (content/gangs.json "pets"). One active pet per player.
 *
 * <p>The pet charm summons and dismisses the pet. A summoned pet is an invisible, silent, non-colliding pig base
 * (non-persistent, so it never outlives the server) under the pet's rig; it follows its owner with vanilla pathfinding
 * a couple of times per second, teleports to them when far or in another world and floats in water. It is small and
 * fragile (about 3.5 hearts): mobs, enemy players (where PvP is on), fire, lava, falls and explosions can kill it, and
 * a dead pet is gone for good (its charm turns into "Remains" and the one-pet slot frees up). Its owner and their
 * teammates cannot hurt it. Mobs fighting the owner sometimes turn on the pet for a few seconds. A dismissed pet is
 * safe and heals over time. Pets leave with their owner on logout and come back on login; they wait outside the
 * Colosseum. Each kind has one small non-combat perk.
 *
 * <p>Task88 companions are safe cosmetics, retain their charms when swapped and pause utility in PvP or while
 * sitting. Original gang pets keep their fragile rules described above.
 * <p>State lives on the owner (PDC): the current bond ("kind|bondId"), sitting/out state, pending charms, stored health and
 * the bond ids that are no longer valid, so a stale charm can never revive a dead or released pet.
 */
public final class PetModule implements Module, Listener {

    /** On the base entity: owner UUID. */
    static final NamespacedKey BASE = Keys.key("pet_base");
    /** On the owner: "kind|bondId" of their current pet. */
    static final NamespacedKey BOND = Keys.key("pet_bond_of");
    /** On the owner: 1 while the pet is summoned (it returns after a relog or respawn). */
    static final NamespacedKey OUT = Keys.key("pet_out");
    /** On the owner: "health|epochMillis" of the pet when it was last put away. */
    static final NamespacedKey HP = Keys.key("pet_hp");
    /** On the owner: comma-separated bond ids that died or were released. */
    static final NamespacedKey RETIRED = Keys.key("pet_retired");
    /** On the owner: comma-separated pet kinds ever bonded (journal + Pet Collector). */
    static final NamespacedKey KNOWN = Keys.key("pet_known");
    static final NamespacedKey SITTING = Keys.key("pet_sitting");
    /** Earned companions wait on the owner when there is no inventory room for their charm. */
    static final NamespacedKey PENDING = Keys.key("pet_pending");
    static final String TAG = "eventyr_pet";

    private static final int PERIOD = 5;
    /** Health regained per {@link #REGEN_MS} while summoned or put away (half-hearts). */
    private static final long REGEN_MS = 15_000;
    private static final double FOLLOW = 3.2, RUN = 8, TELEPORT = 22;
    private static final double RETARGET_CHANCE = 0.12;

    private final Map<UUID, Pet> pets = new HashMap<>();
    private final Map<UUID, UUID> ownerOfBase = new HashMap<>();
    /** Mob UUID -> tick until which it may target a pet (our own retargets pass the mob target filters). */
    private final Map<UUID, Long> allowed = new HashMap<>();
    private final Map<UUID, Long> confirm = new HashMap<>();
    private final Map<UUID, ItemStack> confirmItem = new HashMap<>();
    private final Map<UUID, Long> useCooldown = new HashMap<>();
    private final Map<UUID, Long> pvpUntil = new HashMap<>();
    private BukkitTask task;
    private boolean stopping;
    private long ticks;

    /** A summoned pet. */
    static final class Pet {
        final UUID owner;
        final String kind, bond;
        Pig base;
        Rig rig;
        long born, nextHappy, nextAmbient, nextRegen, perkAt, puffReady, nextHurtMsg, clickReady;
        Mob forced;
        long forcedUntil;

        Pet(UUID owner, String kind, String bond) {
            this.owner = owner;
            this.kind = kind;
            this.bond = bond;
        }
    }

    public static PetModule get() {
        return Eventyr.get().module(PetModule.class);
    }

    @Override
    public void enable() {
        stopping = false;
        for (World w : Bukkit.getWorlds()) {
            for (Pig p : w.getEntitiesByClass(Pig.class)) if (p.getScoreboardTags().contains(TAG)) p.remove();
        }
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.PetModule").runTaskTimer(Eventyr.get(), this::tick, PERIOD, PERIOD);
        CommandHub.register(command(), "Your pet (admins: give, kill, list)");
        // a code reload: bring back the pets of everyone online
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.PetModule").runTaskLater(Eventyr.get(), () -> {
            for (Player p : Bukkit.getOnlinePlayers()) restore(p);
        }, 20L);
    }

    @Override
    public void disable() {
        stopping = true;
        if (task != null) task.cancel();
        for (Pet p : new ArrayList<>(pets.values())) despawn(p, false, true);
        pets.clear();
        ownerOfBase.clear();
        pvpUntil.clear();
        allowed.clear();
        confirm.clear();
        confirmItem.clear();
        useCooldown.clear();
    }

    static GangConfig cfg() {
        GangModule g = GangModule.get();
        return g == null ? null : g.config();
    }

    static GangConfig.PetDef def(String kind) {
        GangConfig c = cfg();
        return c == null ? null : c.pet(kind);
    }

    // ------------------------------------------------------------------ owner state

    /** "kind|bond" of the owner's current pet, or null. */
    static String[] bond(Entity owner) {
        String v = owner.getPersistentDataContainer().get(BOND, PersistentDataType.STRING);
        if (v == null) return null;
        int i = v.indexOf('|');
        return i < 0 ? null : new String[]{v.substring(0, i), v.substring(i + 1)};
    }

    private static boolean retired(Entity owner, String bond) {
        String v = owner.getPersistentDataContainer().get(RETIRED, PersistentDataType.STRING);
        return v != null && bond != null && Arrays.asList(v.split(",")).contains(bond);
    }

    private static void retire(Entity owner, String bond) {
        PersistentDataContainer pdc = owner.getPersistentDataContainer();
        String v = pdc.get(RETIRED, PersistentDataType.STRING);
        List<String> list = new ArrayList<>(v == null || v.isEmpty() ? List.of() : Arrays.asList(v.split(",")));
        list.add(bond);
        while (list.size() > 40) list.removeFirst();
        pdc.set(RETIRED, PersistentDataType.STRING, String.join(",", list));
    }

    private static void storeHp(Entity owner, double hp) {
        owner.getPersistentDataContainer().set(HP, PersistentDataType.STRING, hp + "|" + System.currentTimeMillis());
    }

    /** Stored health plus what it regained since it was put away. */
    private static double storedHp(Entity owner, GangConfig.PetDef d) {
        String v = owner.getPersistentDataContainer().get(HP, PersistentDataType.STRING);
        if (v == null) return d.health;
        try {
            String[] p = v.split("\\|");
            double hp = Double.parseDouble(p[0]);
            long since = System.currentTimeMillis() - Long.parseLong(p[1]);
            return Math.max(1, Math.min(d.health, hp + since / REGEN_MS));
        } catch (RuntimeException e) {
            return d.health;
        }
    }

    /** The live pet of an owner, or null. */
    public Pet pet(UUID owner) {
        return pets.get(owner);
    }

    /** Number of summoned pets (diagnostics). */
    public int live() {
        return pets.size();
    }

    /** Creates a soulbound shop payload before its durable purchase transaction. */
    public ItemStack charm(Player owner, String kind) {
        GangConfig.PetDef d = def(kind);
        return d == null ? null : PetItems.charm(d, owner.getUniqueId(), owner.getName());
    }

    /** One independent roll from an actual, qualified reward path; never called by preview/practice paths. */
    public static void reward(Player player, String event) {
        PetModule m = get();
        GangConfig c = cfg();
        if (m == null || c == null || player == null || !player.isOnline() || player.isDead()
                || player.getGameMode() != GameMode.SURVIVAL
                || ColosseumModule.inRun(player)
                || dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(player)
                || dk.ondskabensherre.eventyr.testing.PracticeRules.inside(player)) return;
        for (GangConfig.PetDef d : c.petMap().values()) {
            if (rewardRoll(d, event, ThreadLocalRandom.current().nextDouble())) m.grant(player, d.id);
        }
    }

    /** Invalid content cannot turn a rare reward into a guaranteed or repeatable grant. */
    static boolean rewardRoll(GangConfig.PetDef d, String event, double roll) {
        return d.companion && event != null && event.equals(d.reward_event)
                && d.reward_chance >= .01 && d.reward_chance <= .03
                && roll >= 0 && roll < d.reward_chance;
    }

    /** Evaluated at the bite, so sitting, dismissing, a duel or recent PvP immediately removes the aura. */
    public static double fishingLuck(Player player) {
        PetModule m = get();
        if (m == null) return 0;
        Pet p = m.pets.get(player.getUniqueId());
        GangConfig.PetDef d = p == null ? null : def(p.kind);
        return d != null && "fishing_luck".equals(d.perk) && m.utility(p, player) ? .02 : 0;
    }

    private boolean utility(Pet pet, Player player) {
        return player.isOnline() && !player.isDead() && player.getGameMode() == GameMode.SURVIVAL
                && !player.getPersistentDataContainer().has(SITTING)
                && pet.base != null && pet.base.isValid() && !pet.base.isDead()
                && player.getWorld() == pet.base.getWorld()
                && player.getLocation().distanceSquared(pet.base.getLocation()) <= 16 * 16
                && pvpUntil.getOrDefault(player.getUniqueId(), 0L) <= Bukkit.getCurrentTick()
                && !dk.ondskabensherre.eventyr.util.DuelOverrides.active(player.getUniqueId())
                && !"eventyr_duels".equals(player.getWorld().getName())
                && !dk.ondskabensherre.eventyr.testing.PracticeRules.inside(player)
                && !ColosseumModule.inRun(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || event.getFinalDamage() <= 0) return;
        Player source = attacker(event);
        if (source == null || source.equals(victim)) return;
        long until = (long) Bukkit.getCurrentTick() + 300;
        pvpUntil.put(victim.getUniqueId(), until);
        pvpUntil.put(source.getUniqueId(), until);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMine(org.bukkit.event.block.BlockBreakEvent event) {
        Player owner = event.getPlayer();
        Pet p = pets.get(owner.getUniqueId());
        GangConfig.PetDef d = p == null ? null : def(p.kind);
        if (d != null && "mining_sparkle".equals(d.perk) && utility(p, owner) && ticks >= p.perkAt) {
            p.perkAt = ticks + 10;
            owner.spawnParticle(Particle.WAX_OFF, event.getBlock().getLocation().add(.5, .5, .5), 3, .2, .2, .2, 0);
        }
    }

    // ------------------------------------------------------------------ granting and bonding

    /**
     * A gang reward: gives {@code p} an unbonded charm of pet {@code kind} unless they already have that pet (alive)
     * or already carry an unclaimed charm of it. True if a charm was given.
     */
    public boolean grant(Player p, String kind) {
        GangConfig.PetDef d = def(kind);
        if (d == null) return false;
        if (pending(p).contains(kind)) return false;
        String[] b = bond(p);
        if (b != null && b[0].equals(kind)) {
            p.sendMessage(Component.text("Your " + d.name + " already follows you, so you take no second one.", NamedTextColor.GRAY));
            return false;
        }
        for (ItemStack s : p.getInventory().getContents()) {
            if (PetItems.isCharm(s) && kind.equals(PetItems.kind(s)) && p.getUniqueId().equals(PetItems.owner(s))
                    && !retired(p, PetItems.bond(s)) && (b == null || !b[1].equals(PetItems.bond(s)))) {
                p.sendMessage(Component.text("You already carry an unclaimed " + d.name + " charm.", NamedTextColor.GRAY));
                return false;
            }
        }
        if (d.companion && p.getInventory().firstEmpty() < 0) {
            Set<String> queue = pending(p);
            queue.add(kind);
            p.getPersistentDataContainer().set(PENDING, PersistentDataType.STRING, String.join(",", queue));
            p.sendMessage(Component.text(d.name + " is waiting safely. Make room, then use /pet info for its charm.", NamedTextColor.GOLD));
            return true;
        }
        ItemStack charm = PetItems.charm(d, p.getUniqueId(), p.getName());
        give(p, charm);
        p.sendMessage(Component.text("✦ You received ", NamedTextColor.GOLD).append(Component.text(d.name, d.textColor()))
                .append(Component.text(b == null ? "! Right-click the charm to call your new pet."
                        : "! You already have a pet: using the charm offers to swap.", NamedTextColor.GOLD)));
        p.playSound(p.getLocation(), "entity.player.levelup", SoundCategory.PLAYERS, 0.7f, 1.6f);
        return true;
    }

    private static Set<String> pending(Player p) {
        String raw = p.getPersistentDataContainer().get(PENDING, PersistentDataType.STRING);
        return new LinkedHashSet<>(raw == null || raw.isEmpty() ? List.of() : Arrays.asList(raw.split(",")));
    }

    private void deliverPending(Player owner) {
        if (stopping || !owner.isOnline() || owner.isDead() || dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(owner)) return;
        Set<String> queue = pending(owner);
        for (String kind : List.copyOf(queue)) {
            if (owner.getInventory().firstEmpty() < 0) break;
            queue.remove(kind);
            if (queue.isEmpty()) owner.getPersistentDataContainer().remove(PENDING);
            else owner.getPersistentDataContainer().set(PENDING, PersistentDataType.STRING, String.join(",", queue));
            grant(owner, kind);
        }
    }

    private static void give(Player p, ItemStack s) {
        for (ItemStack left : p.getInventory().addItem(s).values()) {
            Item it = p.getWorld().dropItem(p.getLocation(), left);
            it.setOwner(p.getUniqueId());
            it.setPickupDelay(0);
        }
    }

    /** Right-click with a charm. */
    private void use(Player p, ItemStack charm) {
        long now = Bukkit.getCurrentTick();
        if (useCooldown.getOrDefault(p.getUniqueId(), 0L) > now) return;
        useCooldown.put(p.getUniqueId(), now + 10);
        String kind = PetItems.kind(charm), bondId = PetItems.bond(charm);
        GangConfig.PetDef d = def(kind);
        if (d == null) {
            p.sendMessage(Component.text("This pet no longer exists.", NamedTextColor.GRAY));
            return;
        }
        Use u = decide(p, PetItems.owner(charm), bondId);
        if (u == Use.FOREIGN) {
            p.sendMessage(Component.text("This " + d.name + " is bonded to " + PetItems.ownerName(charm) + " and ignores you.", NamedTextColor.GRAY));
            return;
        }
        if (u == Use.RETIRED) {
            convertRetired(p);
            return;
        }
        if (u == Use.TOGGLE) {
            Pet live = pets.get(p.getUniqueId());
            if (live != null) {
                despawn(live, true, false);
                p.sendActionBar(Component.text(d.name + " hops into the charm to rest.", d.textColor()));
            } else if (ColosseumModule.inRun(p)) {
                p.sendActionBar(Component.text(d.name + " waits outside the Colosseum.", NamedTextColor.GRAY));
            } else if (p.getGameMode() == GameMode.SPECTATOR) {
                p.sendActionBar(Component.text("Not while spectating.", NamedTextColor.GRAY));
            } else {
                summon(p, true);
            }
            return;
        }
        if (u == Use.REPLACE) {
            String[] b = bond(p);
            Long until = confirm.get(p.getUniqueId());
            ItemStack pending = confirmItem.get(p.getUniqueId());
            if (until == null || until < now || pending == null || !bondId.equals(PetItems.bond(pending))) {
                GangConfig.PetDef old = def(b[0]);
                String oldName = old != null ? old.name : b[0];
                confirm.put(p.getUniqueId(), now + 200);
                confirmItem.put(p.getUniqueId(), charm.clone());
                p.sendMessage(Component.text("You already have " + oldName + ". Only one pet can follow you. Right-click this charm "
                        + "again within 10 s to " + (old != null && old.companion ? "put away " + oldName + " (keep its charm)"
                        : "release " + oldName + " (you keep a keepsake)") + " and bond with " + d.name + ".", NamedTextColor.YELLOW));
                return;
            }
            confirm.remove(p.getUniqueId());
            confirmItem.remove(p.getUniqueId());
            putAwayForSwap(p);
        }
        bondWith(p, kind, bondId);
        summon(p, true);
    }

    /** What using a charm does. */
    enum Use { TOGGLE, BOND, REPLACE, RETIRED, FOREIGN }

    /** Rare companions keep their earned charm when another pet takes the active slot. */
    void putAwayForSwap(Entity owner) {
        String[] current = bond(owner);
        GangConfig.PetDef old = current == null ? null : def(current[0]);
        if (old == null || !old.companion) { release(owner); return; }
        Pet live = pets.get(owner.getUniqueId());
        if (live != null) despawn(live, true, false);
    }

    /**
     * The one-pet rule: a charm of the owner's current bond toggles the pet; a new charm bonds when the owner has no
     * pet and asks to replace the current one otherwise; a dead or released bond's charm is only a keepsake.
     */
    static Use decide(Entity owner, UUID charmOwner, String bondId) {
        if (!owner.getUniqueId().equals(charmOwner)) return Use.FOREIGN;
        if (retired(owner, bondId)) return Use.RETIRED;
        String[] b = bond(owner);
        if (b == null) return Use.BOND;
        return b[1].equals(bondId) ? Use.TOGGLE : Use.REPLACE;
    }

    /** Makes {@code bondId} the owner's pet. */
    void bondWith(Entity owner, String kind, String bondId) {
        GangConfig.PetDef d = def(kind);
        PersistentDataContainer pdc = owner.getPersistentDataContainer();
        pdc.set(BOND, PersistentDataType.STRING, kind + "|" + bondId);
        pdc.remove(HP);
        pdc.remove(SITTING);
        String known = pdc.get(KNOWN, PersistentDataType.STRING);
        Set<String> k = new LinkedHashSet<>(known == null || known.isEmpty() ? List.of() : Arrays.asList(known.split(",")));
        k.add(kind);
        pdc.set(KNOWN, PersistentDataType.STRING, String.join(",", k));
        if (owner instanceof Player p) {
            AdvancementModule.event(p, "pet_bond");
            AdvancementModule.addUnique(p, "unique_pets", kind);
            p.sendMessage(Component.text("♥ ", NamedTextColor.RED).append(Component.text(d != null ? d.name : kind, d != null ? d.textColor() : NamedTextColor.WHITE))
                    .append(Component.text(d != null && d.companion
                            ? " is your companion. /pet dismisses it; /pet sit and /pet follow give orders."
                            : " is your pet now. Keep it safe: a summoned pet can be hurt, and if it dies it is gone for good.", NamedTextColor.GRAY)));
        }
    }

    /** Releases the owner's current pet: it leaves, its charms become keepsakes and the slot is free. */
    void release(Entity owner) {
        String[] b = bond(owner);
        if (b == null) return;
        Pet live = pets.get(owner.getUniqueId());
        if (live != null) despawn(live, true, false);
        retire(owner, b[1]);
        PersistentDataContainer pdc = owner.getPersistentDataContainer();
        pdc.remove(BOND);
        pdc.remove(OUT);
        pdc.remove(HP);
        pdc.remove(SITTING);
        if (owner instanceof Player p) {
            convertRetired(p);
            GangConfig.PetDef d = def(b[0]);
            p.sendMessage(Component.text((d != null ? d.name : b[0]) + " waves goodbye and wanders off into the wild.", NamedTextColor.GRAY));
        }
    }

    /** Turns every charm of a dead or released bond in the player's inventory into a keepsake. */
    private void convertRetired(Player p) {
        PlayerInventory inv = p.getInventory();
        String[] b = bond(p);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!PetItems.isCharm(s) || !p.getUniqueId().equals(PetItems.owner(s))) continue;
            String bondId = PetItems.bond(s);
            if (!retired(p, bondId) || (b != null && b[1].equals(bondId))) continue;
            String kind = PetItems.kind(s);
            inv.setItem(i, PetItems.keepsake(def(kind), kind, p.getName(), deadBonds(p).contains(bondId)));
        }
    }

    private static final NamespacedKey DEAD = Keys.key("pet_dead");

    private static List<String> deadBonds(Entity owner) {
        String v = owner.getPersistentDataContainer().get(DEAD, PersistentDataType.STRING);
        return v == null || v.isEmpty() ? List.of() : Arrays.asList(v.split(","));
    }

    // ------------------------------------------------------------------ summon / dismiss

    /** Summons the owner's bonded pet next to them. True if it is out now. */
    public boolean summon(Entity owner, boolean greet) {
        if (stopping) return false;
        if (owner instanceof Player op && (op.isDead() || !op.isOnline() || op.getGameMode() == GameMode.SPECTATOR
                || ColosseumModule.inRun(op) || dk.ondskabensherre.eventyr.minigame.MinigameModule.inventoryProtected(op))) return false;
        String[] b = bond(owner);
        if (b == null || pets.containsKey(owner.getUniqueId()) || !owner.isValid()) return pets.containsKey(owner.getUniqueId());
        GangConfig.PetDef d = def(b[0]);
        if (d == null) return false;
        Location at = spot(owner.getLocation());
        double hp = storedHp(owner, d);
        Pig pig = at.getWorld().spawn(at, Pig.class, CreatureSpawnEvent.SpawnReason.CUSTOM, e -> {
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.setAdult();
            e.setBreed(false);
            e.setSilent(true);
            e.setInvisible(true);
            e.setCollidable(false);
            e.setCanPickupItems(false);
            e.setInvulnerable(d.companion);
            e.addScoreboardTag(TAG);
            e.getPersistentDataContainer().set(BASE, PersistentDataType.STRING, owner.getUniqueId().toString());
            MobModule.base(e, Attribute.MAX_HEALTH, d.health);
            e.setHealth(Math.max(1, Math.min(d.health, hp)));
            MobModule.base(e, Attribute.SCALE, d.hitbox);
            MobModule.base(e, Attribute.MOVEMENT_SPEED, d.speed);
            MobModule.base(e, Attribute.SAFE_FALL_DISTANCE, 4);
            e.customName(Component.text(owner.getName() + "'s " + d.name, d.textColor()));
            e.setCustomNameVisible(false);
        });
        if (!pig.isValid()) return false;
        Bukkit.getMobGoals().removeAllGoals(pig);
        pig.getPathfinder().setCanFloat(true);
        Pet p = new Pet(owner.getUniqueId(), b[0], b[1]);
        p.base = pig;
        p.born = ticks;
        p.nextHappy = ticks + 600 + ThreadLocalRandom.current().nextInt(1200);
        p.nextAmbient = ticks + 300 + ThreadLocalRandom.current().nextInt(600);
        p.nextRegen = ticks + REGEN_MS / 50;
        p.perkAt = ticks + 40;
        RigModule rigs = RigModule.get();
        p.rig = rigs == null ? null : rigs.spawn(d.rig, pig);
        if (p.rig == null && d.companion) { pig.remove(); return false; }
        if (p.rig == null) pig.setInvisible(false);
        else p.rig.look(owner);
        pets.put(owner.getUniqueId(), p);
        ownerOfBase.put(pig.getUniqueId(), owner.getUniqueId());
        owner.getPersistentDataContainer().set(OUT, PersistentDataType.BYTE, (byte) 1);
        if (owner.getPersistentDataContainer().has(SITTING) && p.rig != null) {
            pig.setAI(false);
            p.rig.setWalking(false);
            p.rig.play("sit");
        }
        Location c = pig.getLocation().add(0, 0.4, 0);
        pig.getWorld().spawnParticle(Particle.POOF, c, 8, 0.2, 0.2, 0.2, 0.02);
        if (greet) {
            pig.getWorld().spawnParticle(Particle.HEART, c.add(0, 0.5, 0), 2, 0.2, 0.1, 0.2, 0);
            happy(p, d);
        }
        return true;
    }

    /**
     * Puts a pet away. {@code effects}: poof + sound. {@code keepOut}: the owner still wants it out (logout, death,
     * Colosseum, reload) so it comes back by itself.
     */
    void despawn(Pet p, boolean effects, boolean keepOut) {
        pets.remove(p.owner, p);
        Pig pig = p.base;
        if (pig != null) {
            ownerOfBase.remove(pig.getUniqueId());
            Entity owner = Bukkit.getEntity(p.owner);
            if (owner != null && !pig.isDead() && bond(owner) != null) storeHp(owner, pig.getHealth());
            if (owner != null && !keepOut) owner.getPersistentDataContainer().remove(OUT);
            if (effects && pig.isValid()) {
                pig.getWorld().spawnParticle(Particle.POOF, pig.getLocation().add(0, 0.4, 0), 10, 0.2, 0.2, 0.2, 0.02);
                pig.getWorld().playSound(pig.getLocation(), "entity.chicken.egg", SoundCategory.NEUTRAL, 0.6f, 1.6f);
            }
        }
        releaseForced(p);
        if (p.rig != null) p.rig.remove();
        if (pig != null && pig.isValid() && !pig.isDead()) pig.remove();
    }

    /** Brings back a pet that was out when its owner left (join, respawn, code reload). */
    private void restore(Player p) {
        if (stopping || !p.isOnline() || pets.containsKey(p.getUniqueId())) return;
        deliverPending(p);
        convertRetired(p);
        if (p.getPersistentDataContainer().has(OUT) && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR && !ColosseumModule.inRun(p)) {
            summon(p, false);
        }
    }

    /** A safe standing spot 1-2 blocks behind {@code at} (falls back to {@code at}). */
    private static Location spot(Location at) {
        World w = at.getWorld();
        Vector back = at.getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) back = new Vector(0, 0, 1);
        back.normalize().multiply(-1.4);
        for (int tryN = 0; tryN < 3; tryN++) {
            Vector off = back.clone().rotateAroundY(tryN == 0 ? 0 : tryN == 1 ? 0.9 : -0.9);
            int x = at.getBlockX() + (int) Math.round(off.getX()), z = at.getBlockZ() + (int) Math.round(off.getZ());
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            for (int dy = 1; dy >= -3; dy--) {
                int y = at.getBlockY() + dy;
                Block feet = w.getBlockAt(x, y, z);
                if (feet.isPassable() && !feet.isLiquid() && w.getBlockAt(x, y + 1, z).isPassable() && w.getBlockAt(x, y - 1, z).getType().isSolid()) {
                    return new Location(w, x + 0.5, y, z + 0.5, at.getYaw(), 0);
                }
            }
        }
        return at.clone();
    }

    // ------------------------------------------------------------------ ticking

    private void tick() {
        ticks += PERIOD;
        if (ticks % 200 == 0) pvpUntil.values().removeIf(t -> t <= Bukkit.getCurrentTick());
        if (!allowed.isEmpty()) allowed.values().removeIf(t -> t < ticks);
        for (Pet p : new ArrayList<>(pets.values())) {
            try {
                tickPet(p);
            } catch (Throwable t) {
                Eventyr.get().getLogger().warning("Pet " + p.kind + " tick failed: " + t);
                despawn(p, false, true);
            }
        }
    }

    private void tickPet(Pet p) {
        Entity owner = Bukkit.getEntity(p.owner);
        Pig pig = p.base;
        if (owner == null || !owner.isValid() || owner instanceof Player op && (op.isDead() || !op.isOnline())) {
            despawn(p, false, true);
            return;
        }
        if (pig == null || pig.isDead()) return; // death handler cleans up
        GangConfig.PetDef d = def(p.kind);
        if (d == null || bond(owner) == null || !p.bond.equals(bond(owner)[1])) {
            despawn(p, true, false);
            return;
        }
        if (!pig.isValid()) { // unloaded with its chunk (owner teleported): come back next to them
            despawn(p, false, true);
            summon(owner, false);
            return;
        }
        if (owner instanceof Player op && (ColosseumModule.inRun(op) || op.getGameMode() == GameMode.SPECTATOR)) {
            despawn(p, true, true);
            op.sendActionBar(Component.text(d.name + " waits for you outside.", NamedTextColor.GRAY));
            return;
        }
        boolean sitting = owner.getPersistentDataContainer().has(SITTING);
        if (!sitting) follow(p, owner, pig);
        else pig.getPathfinder().stopPathfinding();
        if (owner.getWorld() != pig.getWorld()) { despawn(p, false, true); return; }
        if (pig.isInWater()) {
            Vector v = pig.getVelocity();
            if (v.getY() < 0.1) pig.setVelocity(v.setY(0.12));
        }
        if (ticks >= p.nextRegen) {
            p.nextRegen = ticks + REGEN_MS / 50;
            double max = d.health;
            if (pig.getHealth() < max) pig.setHealth(Math.min(max, pig.getHealth() + 1));
        }
        if (owner instanceof Player op) perk(p, d, op, pig);
        if (!d.companion && !sitting && ticks % 40 == 0) aggro(p, owner, pig);
        double dist = pig.getLocation().distanceSquared(owner.getLocation());
        if (!sitting && ticks >= p.nextHappy && dist < 16) {
            p.nextHappy = ticks + 1200 + ThreadLocalRandom.current().nextInt(1200);
            happy(p, d);
        }
        if (ticks >= p.nextAmbient) {
            p.nextAmbient = ticks + 600 + ThreadLocalRandom.current().nextInt(900);
            GangConfig.play(d.ambient_sounds, pig.getLocation(), SoundCategory.NEUTRAL);
        }
    }

    private void follow(Pet p, Entity owner, Pig pig) {
        Location o = owner.getLocation(), l = pig.getLocation();
        if (o.getWorld() != l.getWorld() || l.distanceSquared(o) > TELEPORT * TELEPORT) {
            pig.getPathfinder().stopPathfinding();
            pig.teleport(spot(o));
            pig.getWorld().spawnParticle(Particle.POOF, pig.getLocation().add(0, 0.3, 0), 6, 0.2, 0.2, 0.2, 0.02);
            return;
        }
        double dd = l.distanceSquared(o);
        if (p.forced != null) return; // being chased: let it flee along its own momentum
        if (dd > FOLLOW * FOLLOW) {
            if (ticks % 10 == 0 || !pig.getPathfinder().hasPath()) pig.getPathfinder().moveTo(o, dd > RUN * RUN ? 2.2 : 1.5);
        } else if (pig.getPathfinder().hasPath() && dd < 2.2 * 2.2) {
            pig.getPathfinder().stopPathfinding();
        }
    }

    private void happy(Pet p, GangConfig.PetDef d) {
        Entity owner = Bukkit.getEntity(p.owner);
        if (owner != null && owner.getPersistentDataContainer().has(SITTING)) return;
        if (p.rig != null && p.rig.valid() && !p.rig.busy()) p.rig.playOnce("happy");
        if (p.base != null) {
            GangConfig.play(d.happy_sounds, p.base.getLocation(), SoundCategory.NEUTRAL);
            p.base.getWorld().spawnParticle(Particle.HEART, p.base.getLocation().add(0, 0.9, 0), 1, 0.15, 0.05, 0.15, 0);
        }
    }

    // ------------------------------------------------------------------ perks (small, never combat)

    private static final Map<Material, Material> COOK = Map.ofEntries(Map.entry(Material.BEEF, Material.COOKED_BEEF),
            Map.entry(Material.PORKCHOP, Material.COOKED_PORKCHOP), Map.entry(Material.CHICKEN, Material.COOKED_CHICKEN),
            Map.entry(Material.MUTTON, Material.COOKED_MUTTON), Map.entry(Material.RABBIT, Material.COOKED_RABBIT),
            Map.entry(Material.POTATO, Material.BAKED_POTATO), Map.entry(Material.KELP, Material.DRIED_KELP));

    private void perk(Pet p, GangConfig.PetDef d, Player owner, Pig pig) {
        if (d.perk == null || owner.getWorld() != pig.getWorld()) return;
        if (d.companion && !utility(p, owner)) return;
        if (pig.getLocation().distanceSquared(owner.getLocation()) > 16 * 16) return;
        switch (d.perk) {
            case "light_glow" -> {
                if (ticks % 20 == 0) owner.spawnParticle(Particle.DUST, pig.getLocation().add(0, .5, 0),
                        2, .15, .15, .15, 0, new Particle.DustOptions(org.bukkit.Color.fromRGB(d.textColor().value()), .7f));
            }
            case "magpie" -> {
                if (ticks % 20 != 0) return;
                double r = d.num("radius", 6);
                int left = (int) d.num("per_second", 3);
                for (Item it : owner.getWorld().getNearbyEntitiesByType(Item.class, owner.getLocation(), r)) {
                    if (left <= 0) break;
                    if (it.getThrower() != null || (it.getOwner() != null && !it.getOwner().equals(owner.getUniqueId()))
                            || it.getTicksLived() < 20 || it.getLocation().distanceSquared(owner.getLocation()) < 2.5) continue;
                    it.getWorld().spawnParticle(Particle.WAX_OFF, it.getLocation().add(0, 0.2, 0), 3, 0.1, 0.1, 0.1, 0);
                    it.teleport(owner.getLocation().add(0, 0.3, 0));
                    it.setPickupDelay(0);
                    left--;
                }
                if (left < (int) d.num("per_second", 3)) owner.getWorld().playSound(pig.getLocation(), "entity.item.pickup", SoundCategory.NEUTRAL, 0.4f, 1.8f);
            }
            case "snowpuff" -> {
                if (ticks < p.puffReady || owner.isOnGround() || owner.isGliding() || owner.isFlying() || owner.isInWater()) return;
                if (owner.getFallDistance() < d.num("fall", 5) || owner.getVelocity().getY() > -0.5) return;
                owner.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, (int) d.num("ticks", 30), 0, false, false, true));
                owner.getWorld().spawnParticle(Particle.SNOWFLAKE, owner.getLocation().add(0, -0.3, 0), 24, 0.5, 0.15, 0.5, 0.02);
                owner.getWorld().playSound(owner.getLocation(), "block.powder_snow.place", SoundCategory.NEUTRAL, 0.8f, 1.3f);
                p.puffReady = ticks + (long) d.num("cooldown", 600);
            }
            case "green_thumb" -> {
                if (ticks < p.perkAt) return;
                p.perkAt = ticks + (long) d.num("every", 200);
                int r = (int) d.num("radius", 4), grow = (int) d.num("crops", 2);
                Location o = owner.getLocation();
                List<Block> crops = new ArrayList<>();
                for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) for (int y = -1; y <= 1; y++) {
                    Block b = o.getWorld().getBlockAt(o.getBlockX() + x, o.getBlockY() + y, o.getBlockZ() + z);
                    if (b.getBlockData() instanceof Ageable a && a.getAge() < a.getMaximumAge() && isCrop(b.getType())) crops.add(b);
                }
                java.util.Collections.shuffle(crops);
                for (int i = 0; i < Math.min(grow, crops.size()); i++) {
                    Block b = crops.get(i);
                    Ageable a = (Ageable) b.getBlockData();
                    a.setAge(a.getAge() + 1);
                    b.setBlockData(a);
                    b.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 3, 0.25, 0.2, 0.25, 0);
                }
            }
            case "hearth" -> {
                if (ticks < p.perkAt) return;
                p.perkAt = ticks + (long) d.num("every", 2400);
                PlayerInventory inv = owner.getInventory();
                int left = (int) d.num("amount", 4), done = 0;
                for (int i = 0; i < 36 && left > 0; i++) {
                    ItemStack s = inv.getItem(i);
                    if (s == null || s.isEmpty() || ItemModule.isCustom(s)) continue;
                    Material cooked = COOK.get(s.getType());
                    if (cooked == null) continue;
                    int n = Math.min(left, s.getAmount());
                    s.setAmount(s.getAmount() - n);
                    inv.setItem(i, s.getAmount() <= 0 ? null : s);
                    give(owner, new ItemStack(cooked, n));
                    left -= n;
                    done += n;
                }
                if (done > 0) {
                    owner.getWorld().spawnParticle(Particle.FLAME, pig.getLocation().add(0, 0.6, 0), 10, 0.2, 0.2, 0.2, 0.01);
                    owner.playSound(owner.getLocation(), org.bukkit.Sound.BLOCK_FURNACE_FIRE_CRACKLE, 0.8f, 1.2f);
                    owner.sendActionBar(Component.text(d.name + " cooked " + done + " food for you.", d.textColor()));
                }
            }
            default -> { }
        }
    }

    private static boolean isCrop(Material m) {
        return m == Material.WHEAT || m == Material.CARROTS || m == Material.POTATOES || m == Material.BEETROOTS
                || m == Material.NETHER_WART || m == Material.SWEET_BERRY_BUSH || m == Material.PUMPKIN_STEM
                || m == Material.MELON_STEM || m == Material.TORCHFLOWER_CROP || m == Material.PITCHER_CROP;
    }

    // ------------------------------------------------------------------ mobs sometimes go for the pet

    private void aggro(Pet p, Entity owner, Pig pig) {
        if (p.forced != null) {
            if (ticks < p.forcedUntil && p.forced.isValid() && !p.forced.isDead()) return;
            releaseForced(p);
            return;
        }
        if (ticks - p.born < 100 || !(owner instanceof LivingEntity lo)) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextDouble() >= RETARGET_CHANCE) return;
        for (Mob m : pig.getWorld().getNearbyEntitiesByType(Mob.class, pig.getLocation(), 10)) {
            if (m.getTarget() != lo || m.getScoreboardTags().contains(TAG) || !m.hasLineOfSight(pig)) continue;
            p.forced = m;
            p.forcedUntil = ticks + 60 + r.nextInt(40);
            allowed.put(m.getUniqueId(), p.forcedUntil + 5);
            m.setTarget(pig);
            pig.getWorld().playSound(pig.getLocation(), "entity.fox.screech", SoundCategory.NEUTRAL, 0.5f, 1.9f);
            return;
        }
    }

    private void releaseForced(Pet p) {
        Mob m = p.forced;
        p.forced = null;
        if (m == null) return;
        allowed.remove(m.getUniqueId());
        if (m.isValid() && m.getTarget() == p.base) {
            Entity owner = Bukkit.getEntity(p.owner);
            m.setTarget(owner instanceof LivingEntity lo && lo.isValid() && MobModule.huntable(lo) ? lo : null);
        }
    }

    /** Test hook: makes {@code m} go for the owner's pet now (as the occasional retarget does). */
    boolean forceTarget(Mob m, UUID owner) {
        Pet p = pets.get(owner);
        if (p == null || p.base == null) return false;
        p.forced = m;
        p.forcedUntil = ticks + 400;
        allowed.put(m.getUniqueId(), p.forcedUntil + 5);
        m.setTarget(p.base);
        return m.getTarget() == p.base;
    }

    /** Our own retargets pass (MobModule only lets mobs hunt players and their pets/summons). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTarget(EntityTargetEvent e) {
        if (e.getTarget() == null || !e.getTarget().getScoreboardTags().contains(TAG)) return;
        Long until = allowed.get(e.getEntity().getUniqueId());
        e.setCancelled(until == null || until < ticks);
    }

    // ------------------------------------------------------------------ damage and death

    /** Who is behind a hit: a player, or the player owning the summon/pet/projectile that hit. */
    private static Player attacker(EntityDamageByEntityEvent e) {
        Entity src = e.getDamageSource().getCausingEntity();
        if (src == null) src = e.getDamager();
        if (src instanceof Projectile pr && pr.getShooter() instanceof Entity sh) src = sh;
        if (src instanceof Player p) return p;
        if (src == null) return null;
        String owner = src.getPersistentDataContainer().get(MobModule.OWNER, PersistentDataType.STRING);
        if (owner == null && src.getPersistentDataContainer().has(BASE)) owner = src.getPersistentDataContainer().get(BASE, PersistentDataType.STRING);
        UUID id = null;
        try {
            if (owner != null) id = UUID.fromString(owner);
        } catch (IllegalArgumentException ignored) { }
        if (id == null && src instanceof Tameable t && t.isTamed()) id = t.getOwnerUniqueId();
        return id == null ? null : Bukkit.getPlayer(id);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPetDamage(EntityDamageEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        UUID ownerId = ownerOfBase.get(e.getEntity().getUniqueId());
        Pet p = ownerId == null ? null : pets.get(ownerId);
        if (p == null) {
            e.setCancelled(true);
            return;
        }
        GangConfig.PetDef definition = def(p.kind);
        if (definition != null && definition.companion) { e.setCancelled(true); return; }
        switch (e.getCause()) {
            case SUFFOCATION, CRAMMING, DROWNING, FLY_INTO_WALL -> {
                e.setCancelled(true);
                return;
            }
            case VOID -> {
                e.setCancelled(true);
                Entity owner = Bukkit.getEntity(ownerId);
                if (owner != null) e.getEntity().teleport(spot(owner.getLocation()));
                return;
            }
            default -> { }
        }
        if (e instanceof EntityDamageByEntityEvent be) {
            Player a = attacker(be);
            if (a != null) {
                Player owner = Bukkit.getPlayer(ownerId);
                if (a.getUniqueId().equals(ownerId) || (owner != null && Targets.teammates(a, owner)) || !e.getEntity().getWorld().getPVP()) {
                    e.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPetHurt(EntityDamageEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG) || e.getFinalDamage() <= 0) return;
        UUID ownerId = ownerOfBase.get(e.getEntity().getUniqueId());
        Pet p = ownerId == null ? null : pets.get(ownerId);
        GangConfig.PetDef d = p == null ? null : def(p.kind);
        if (d == null) return;
        LivingEntity pig = (LivingEntity) e.getEntity();
        GangConfig.play(d.hurt_sounds, pig.getLocation(), SoundCategory.NEUTRAL);
        pig.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, pig.getLocation().add(0, 0.6, 0), 2, 0.15, 0.1, 0.15, 0.05);
        double left = Math.max(0, pig.getHealth() - e.getFinalDamage());
        Player owner = Bukkit.getPlayer(ownerId);
        if (owner != null && left > 0 && ticks >= p.nextHurtMsg) {
            p.nextHurtMsg = ticks + 20;
            owner.sendActionBar(Component.text(d.name + " is hurt! ", NamedTextColor.RED)
                    .append(Component.text(hearts(left) + " / " + hearts(d.health) + " ❤", NamedTextColor.WHITE))
                    .append(Component.text("  (right-click the charm to put it away)", NamedTextColor.GRAY)));
        }
    }

    private static String hearts(double halfHearts) {
        double h = Math.ceil(halfHearts) / 2.0;
        return h == Math.floor(h) ? String.valueOf((int) h) : String.valueOf(h);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPetDeath(EntityDeathEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        UUID ownerId = ownerOfBase.remove(e.getEntity().getUniqueId());
        Pet p = ownerId == null ? null : pets.get(ownerId);
        if (p == null || p.base != e.getEntity()) return;
        GangConfig.PetDef definition = def(p.kind);
        if (definition != null && definition.companion) { despawn(p, false, true); return; }
        pets.remove(ownerId, p);
        releaseForced(p);
        GangConfig.PetDef d = def(p.kind);
        String name = d != null ? d.name : p.kind;
        if (d != null) GangConfig.play(d.death_sounds, e.getEntity().getLocation(), SoundCategory.NEUTRAL);
        e.getEntity().getWorld().spawnParticle(Particle.SOUL, e.getEntity().getLocation().add(0, 0.5, 0), 6, 0.2, 0.3, 0.2, 0.02);
        Entity owner = Bukkit.getEntity(ownerId);
        if (owner == null) owner = Bukkit.getPlayer(ownerId);
        if (owner != null) died(owner, p.bond, name);
        Eventyr.get().getLogger().info("Pet " + p.kind + " of " + (owner != null ? owner.getName() : ownerId) + " died (" + cause(e) + ")");
    }

    private static String cause(EntityDeathEvent e) {
        EntityDamageEvent last = e.getEntity().getLastDamageCause();
        return last == null ? "unknown" : last.getCause().name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The pet is gone for good: its bond retires, charms turn to remains, the one-pet slot is free again. */
    private void died(Entity owner, String bondId, String name) {
        String[] b = bond(owner);
        PersistentDataContainer pdc = owner.getPersistentDataContainer();
        retire(owner, bondId);
        List<String> dead = new ArrayList<>(deadBonds(owner));
        dead.add(bondId);
        while (dead.size() > 40) dead.removeFirst();
        pdc.set(DEAD, PersistentDataType.STRING, String.join(",", dead));
        if (b != null && b[1].equals(bondId)) {
            pdc.remove(BOND);
            pdc.remove(OUT);
            pdc.remove(HP);
        }
        if (owner instanceof Player op) {
            convertRetired(op);
            op.sendMessage(Component.text("✝ ", NamedTextColor.DARK_RED).append(Component.text(name + " has died. It is gone for good. "
                    + "Its charm is now a keepsake; defeat a gang again to earn a new companion.", NamedTextColor.RED)));
            op.playSound(op.getLocation(), "entity.allay.death", SoundCategory.PLAYERS, 0.6f, 0.7f);
            AdvancementModule.event(op, "pet_died");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTransform(EntityTransformEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMount(EntityMountEvent e) {
        if (e.getMount().getScoreboardTags().contains(TAG) || e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onLeash(PlayerLeashEntityEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true);
    }

    /** Clicking a pet never saddles/feeds/leashes it; its owner gets a happy hop. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPetClick(PlayerInteractEntityEvent e) {
        if (!e.getRightClicked().getScoreboardTags().contains(TAG)) {
            if (e.getHand() == EquipmentSlot.HAND && PetItems.isCharm(e.getPlayer().getInventory().getItemInMainHand())
                    && e.getRightClicked() instanceof org.bukkit.entity.ItemFrame) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Pet p = pets.get(e.getPlayer().getUniqueId());
        if (p != null && p.base == e.getRightClicked() && ticks >= p.clickReady) {
            p.clickReady = ticks + 40;
            GangConfig.PetDef d = def(p.kind);
            if (d != null) happy(p, d);
        }
    }

    // ------------------------------------------------------------------ the charm: use + soulbound

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack s = e.getItem();
        if (!PetItems.isCharm(s)) return;
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        use(e.getPlayer(), s);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        Pet live = pets.get(p.getUniqueId());
        if (live != null) despawn(live, true, true);
        for (ItemStack s : p.getInventory().getContents()) {
            if (PetItems.isCharm(s) && p.getUniqueId().equals(PetItems.owner(s))) {
                e.getItemsToKeep().add(s.clone());
                e.getDrops().removeIf(d -> d.isSimilar(s));
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (!PetItems.isCharm(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(Component.text("A pet charm is soulbound: it cannot be dropped.", NamedTextColor.GRAY));
    }

    /** Charms stay in their owner's own inventory: no chests, backpacks, ender chests, bundles or other windows. */
    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        ItemStack cursor = e.getCursor(), current = e.getCurrentItem();
        boolean top = e.getView().getTopInventory().getType() != InventoryType.CRAFTING
                && e.getView().getTopInventory().getType() != InventoryType.CREATIVE;
        boolean cursorCharm = PetItems.isCharm(cursor), currentCharm = PetItems.isCharm(current);
        ItemStack hotbar = e.getClick() == org.bukkit.event.inventory.ClickType.NUMBER_KEY && e.getHotbarButton() >= 0
                ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton())
                : e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND ? e.getWhoClicked().getInventory().getItemInOffHand() : null;
        boolean block = false;
        if (top) {
            boolean inTop = e.getClickedInventory() != null && e.getClickedInventory().equals(e.getView().getTopInventory());
            if (inTop && (cursorCharm || PetItems.isCharm(hotbar))) block = true;
            if (!inTop && currentCharm && (e.isShiftClick() || e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY)) block = true;
            if (currentCharm && e.getAction() == InventoryAction.COLLECT_TO_CURSOR) block = true;
        }
        if ((cursorCharm && isBundle(current)) || (currentCharm && isBundle(cursor))) block = true;
        if (block) {
            e.setCancelled(true);
            e.getWhoClicked().sendActionBar(Component.text("A pet charm is soulbound: it stays with you.", NamedTextColor.GRAY));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!PetItems.isCharm(e.getOldCursor())) return;
        int topSize = e.getView().getTopInventory().getSize();
        boolean top = e.getView().getTopInventory().getType() != InventoryType.CRAFTING
                && e.getView().getTopInventory().getType() != InventoryType.CREATIVE;
        if (top && e.getRawSlots().stream().anyMatch(s -> s < topSize)) e.setCancelled(true);
    }

    private static boolean isBundle(ItemStack s) {
        return s != null && !s.isEmpty() && s.getType().name().endsWith("BUNDLE");
    }

    // ------------------------------------------------------------------ login, logout, respawn

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.PetModule").runTaskLater(Eventyr.get(), () -> restore(p), 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Pet p = pets.get(e.getPlayer().getUniqueId());
        if (p != null) despawn(p, true, true);
        confirm.remove(e.getPlayer().getUniqueId());
        confirmItem.remove(e.getPlayer().getUniqueId());
        useCooldown.remove(e.getPlayer().getUniqueId());
    }

    /** Remove displays immediately when the invisible body leaves its chunk/world. */
    @EventHandler
    public void onRemove(com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent event) {
        UUID id = ownerOfBase.get(event.getEntity().getUniqueId());
        Pet p = id == null ? null : pets.get(id);
        if (p != null && p.base == event.getEntity()) despawn(p, false, true);
    }

    @EventHandler
    public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        Player owner = event.getPlayer();
        Pet p = pets.get(owner.getUniqueId());
        if (p != null) despawn(p, false, true);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.PetModule").runTask(Eventyr.get(), () -> restore(owner));
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.gang.PetModule").runTaskLater(Eventyr.get(), () -> restore(p), 40L);
    }

    // ------------------------------------------------------------------ commands

    private LiteralArgumentBuilder<CommandSourceStack> command() {
        SuggestionProvider<CommandSourceStack> kinds = (ctx, b) -> {
            GangConfig c = cfg();
            if (c != null) c.petMap().keySet().forEach(b::suggest);
            return b.buildFuture();
        };
        SuggestionProvider<CommandSourceStack> players = (ctx, b) -> {
            Bukkit.getOnlinePlayers().forEach(pl -> b.suggest(pl.getName()));
            return b.buildFuture();
        };
        return Commands.literal("pet")
                .executes(ctx -> dismiss(ctx.getSource().getSender()))
                .then(Commands.literal("dismiss").executes(ctx -> dismiss(ctx.getSource().getSender())))
                .then(Commands.literal("info").executes(ctx -> info(ctx.getSource().getSender())))
                .then(Commands.literal("sit").executes(ctx -> sit(ctx.getSource().getSender(), true)))
                .then(Commands.literal("follow").executes(ctx -> sit(ctx.getSource().getSender(), false)))
                .then(Commands.literal("give").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("pet", StringArgumentType.word()).suggests(kinds)
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(players).executes(ctx -> {
                                    Player p = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
                                    String kind = StringArgumentType.getString(ctx, "pet");
                                    CommandSender s = ctx.getSource().getSender();
                                    if (p == null || def(kind) == null) {
                                        s.sendMessage(Component.text("Unknown player or pet.", NamedTextColor.RED));
                                        return 0;
                                    }
                                    boolean ok = grant(p, kind);
                                    s.sendMessage(Component.text(ok ? "Gave " + p.getName() + " a " + kind + " charm." : p.getName() + " already has that pet or charm.",
                                            ok ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
                                    return ok ? 1 : 0;
                                }))))
                .then(Commands.literal("kill").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(players).executes(ctx -> {
                            Player p = Bukkit.getPlayerExact(StringArgumentType.getString(ctx, "player"));
                            Pet pet = p == null ? null : pets.get(p.getUniqueId());
                            if (pet == null || pet.base == null) {
                                ctx.getSource().getSender().sendMessage(Component.text("That player has no summoned pet.", NamedTextColor.RED));
                                return 0;
                            }
                            pet.base.damage(1000);
                            return 1;
                        })))
                .then(Commands.literal("list").requires(s -> s.getSender().hasPermission("eventyr.admin")).executes(ctx -> {
                    CommandSender s = ctx.getSource().getSender();
                    s.sendMessage(Component.text(pets.size() + " pet(s) out:", NamedTextColor.GOLD));
                    for (Pet p : pets.values()) {
                        Entity o = Bukkit.getEntity(p.owner);
                        s.sendMessage(Component.text(" " + p.kind + " of " + (o != null ? o.getName() : p.owner) + " hp "
                                + (p.base != null ? String.format("%.1f", p.base.getHealth()) : "?") + " rig " + (p.rig != null && p.rig.valid()), NamedTextColor.GRAY));
                    }
                    return 1;
                }));
    }

    private int dismiss(CommandSender sender) {
        if (!(sender instanceof Player player)) return info(sender);
        deliverPending(player);
        Pet p = pets.get(player.getUniqueId());
        if (p == null) {
            player.getPersistentDataContainer().remove(OUT);
            return info(sender);
        }
        despawn(p, true, false);
        player.sendMessage(Component.text("Pet dismissed. Right-click its charm to call it again.", NamedTextColor.GRAY));
        return 1;
    }

    private int sit(CommandSender sender, boolean sitting) {
        if (!(sender instanceof Player owner)) return 0;
        Pet p = pets.get(owner.getUniqueId());
        if (p == null) { owner.sendMessage(Component.text("Call your pet with its charm first.", NamedTextColor.GRAY)); return 0; }
        if (sitting) owner.getPersistentDataContainer().set(SITTING, PersistentDataType.BYTE, (byte) 1);
        else owner.getPersistentDataContainer().remove(SITTING);
        releaseForced(p);
        p.base.getPathfinder().stopPathfinding();
        p.base.setAI(!sitting);
        p.base.setVelocity(new Vector());
        if (p.rig != null) {
            if (sitting) { p.rig.setWalking(false); p.rig.play("sit"); }
            else { p.rig.stop(); p.rig.autoWalk(); }
        }
        owner.sendMessage(Component.text(sitting ? "Your pet sits and waits here." : "Your pet follows again.", NamedTextColor.GRAY));
        return 1;
    }

    private int info(CommandSender s) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return 0;
        }
        deliverPending(p);
        String[] b = bond(p);
        if (b == null) {
            p.sendMessage(Component.text("You have no pet. See the journal: Gangs & Pets for gangs, rare companions and their sources.", NamedTextColor.GRAY));
            return 1;
        }
        GangConfig.PetDef d = def(b[0]);
        Pet live = pets.get(p.getUniqueId());
        double hp = live != null && live.base != null ? live.base.getHealth() : d != null ? storedHp(p, d) : 0;
        TextColor c = d != null ? d.textColor() : NamedTextColor.WHITE;
        p.sendMessage(Component.text("Your pet: ", NamedTextColor.GOLD).append(Component.text(d != null ? d.name : b[0], c))
                .append(Component.text(" - " + (live != null ? "summoned" : "resting in its charm") + ", " + hearts(hp) + " / "
                        + hearts(d != null ? d.health : hp) + " ❤", NamedTextColor.GRAY)));
        if (d != null && d.perk_text != null) p.sendMessage(Component.text("Perk: " + d.perk_text, TextColor.color(0x7FD8A0)));
        return 1;
    }
}
