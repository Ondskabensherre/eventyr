package dk.ondskabensherre.eventyr.mythic;

import com.google.gson.Gson;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.mob.Glow;
import dk.ondskabensherre.eventyr.mob.MobAbility;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.SlimeSplitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A durable army: original entity/equipment/attacks, finite slots, recoverable casualties and no farming credit. */
public final class ShadowArmy implements Listener {
    /** Every number below is owner-configurable in game: /shadows set (ShadowConfig, saved in shadows.yml). */
    static int storageLimit() { return ShadowConfig.getInt("storage_limit"); }
    static int fieldLimit() { return ShadowConfig.getInt("field_limit"); }
    public static double strength() { return ShadowConfig.get("strength"); }
    /** Owner 2026-11-06 "huge damage buff": +85% on every soldier hit AND on the per-target army allowance. */
    static double damageBuff() { return ShadowConfig.get("damage_buff"); }
    /** Owner-only personal multiplier on top of damageBuff() (/shadows damage); default 1.0. */
    private static final NamespacedKey DAMAGE_MULT = Keys.key("shadow_damage_mult");
    static double damageMult(Player p) {
        Double v = p == null ? null : p.getPersistentDataContainer().get(DAMAGE_MULT, PersistentDataType.DOUBLE);
        return v == null || !Double.isFinite(v) || v <= 0 ? 1.0 : v;
    }
    /** Buff times the owner's personal multiplier: scales both the hit and the per-target allowance. */
    static double damageScale(Player p) { return damageBuff() * damageMult(p); }
    static boolean hasStorage(int used, int cost) { return used >= 0 && cost > 0 && (long) used + cost <= storageLimit(); }
    public static final NamespacedKey SHADOW = Keys.key("monarch_shadow");
    private static final NamespacedKey ROOT = Keys.key("monarch_shadow_root");
    private static final NamespacedKey SHADOW_KILL = Keys.key("monarch_shadow_kill");
    private static final Gson JSON = new Gson();
    private final Map<UUID, List<Stored>> armies = new LinkedHashMap<>();
    private final Map<UUID, Vaults> vaults = new HashMap<>();
    private final Map<UUID, Long> combatUntil = new HashMap<>();
    private final Map<UUID, Map<UUID, Long>> contributions = new HashMap<>();
    private final Map<UUID, Long> collected = new HashMap<>();
    private final Map<UUID, UUID> hydras = new HashMap<>();
    private final Map<EntityDamageEvent, dk.ondskabensherre.eventyr.end.ShadowHydraAccess.State> hydraHits = new java.util.IdentityHashMap<>();
    private static final class Vaults {
        List<String> names = new ArrayList<>();
        int selected;
        long switchAt;
        Map<Integer, ShadowStyle> defaults = new HashMap<>();
        Map<Integer, List<List<String>>> squads = new HashMap<>();
        Map<Integer, List<ShadowStyle>> squadStyles = new HashMap<>();
    }
    /** Sustained single-target estimate bounded by the existing empowered owner volley allowance. */
    double hydraPower(Player p) {
        double raw=army(p).stream()
                .mapToDouble(s->Math.max(0,s.damage*s.damageMultiplier*strength())).sum();
        double scale = damageScale(p);
        return Math.min(raw * scale, 24 * Power.of(Shadowblade.ID) * scale);
    }
    int hydraSize(Player p) {return armies.getOrDefault(p.getUniqueId(),List.of()).size();}
    private final Map<UUID, Soldier> field = new LinkedHashMap<>();
    private record DeathCast(Soldier soldier, long until) {}
    private final Map<UUID, DeathCast> deathCasts = new HashMap<>();
    private final Map<UUID, Remnant> remnants = new LinkedHashMap<>();
    private final Map<UUID, Domain> domains = new HashMap<>();
    private final Path file = Eventyr.get().getDataPath().resolve("monarch-armies.json");
    private boolean dispatching;
    private boolean recoveryDirty;
    private final Map<UUID, List<List<String>>> squads = new HashMap<>();
    private final Map<UUID, List<ShadowStyle>> squadStyles = new HashMap<>();
    private final Map<UUID, Release> releases = new HashMap<>();
    private static final class Release {
        List<Stored> shadows;
        List<List<String>> squads;
        int vault;
        long until;
    }
    private record ArmyCast(long tick, Cine.Cast cast, CastBudget damage) {}
    private final Map<UUID, ArmyCast> volleys = new HashMap<>();

    static final class Stored {
        String key = UUID.randomUUID().toString();
        String name, type, mob, worldBoss, worldBossData, bossData, snapshot;
        int vault;
        int slots;
        double health, damage;
        double damageMultiplier = 1;
        long readyAt;
        boolean favourite;
        boolean crest, elite;
        ShadowStyle style;
        List<MobAbility> attacks = new ArrayList<>();
    }
    private record Remnant(Stored shadow, Location at, long until, UUID owner) {}
    private record Domain(Cine.Cast cast, long until) {}
    private static final class Soldier {
        final Player owner;
        final Stored stored;
        final LivingEntity entity;
        final boolean extra;
        final UUID duel;
        long until;
        ShadowStyle style;
        Location anchor;
        long nextAttack;
        long nextMelee;
        LivingEntity orderedTarget;
        Soldier parent;
        ShadowHydraSoldier hydra;
        dk.ondskabensherre.eventyr.worldboss.ShadowBoss attacks;
        dk.ondskabensherre.eventyr.boss.ShadowStructure structure;
        dk.ondskabensherre.eventyr.rig.Rig rig;
        CombatFx.Crest crest;
        boolean empowered;
        ShadowSoldier visual;
        final long born = Bukkit.getCurrentTick();
        Soldier(Player p, Stored stored, LivingEntity e, boolean extra) {
            owner = p; this.stored = stored; entity = e; this.extra = extra;
            duel = MythicModule.armyMatch(p);
            until = Bukkit.getCurrentTick() + (extra ? 300L : stored.slots >= 50 ? 600L : Long.MAX_VALUE / 2);
        }
    }
    private static final class Save {
        Map<UUID, List<List<String>>> squads = new HashMap<>();
        Map<UUID, List<Stored>> armies = new LinkedHashMap<>();
        Map<UUID, List<ShadowStyle>> squadStyles = new HashMap<>();
        Map<UUID, Release> releases = new HashMap<>();
        Map<UUID, Vaults> vaults = new HashMap<>();
    }

    /** Marker follows projectiles, so both scripted and vanilla ranged attacks obey the same rules. */
    private static Entity origin(Entity e) {
        if (e instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) return shooter;
        if (e instanceof org.bukkit.entity.AreaEffectCloud cloud && cloud.getSource() instanceof Entity source) return source;
        if (e instanceof org.bukkit.entity.EvokerFangs fangs && fangs.getOwner() != null) return fangs.getOwner();
        if (e instanceof org.bukkit.entity.ComplexEntityPart part) return part.getParent();
        return e;
    }
    public static boolean isShadow(Entity e) {
        Entity source = origin(e); if (source != e) return isShadow(source);
        return e != null && e.getPersistentDataContainer().has(SHADOW);
    }

    public static boolean shadowSource(EntityDamageEvent e) {
        return isShadow(e.getDamageSource().getCausingEntity()) || isShadow(e.getDamageSource().getDirectEntity());
    }

    public static Player owner(Entity entity) {
        if (entity == null) return null;
        Entity source = origin(entity); if (source != entity) return owner(source);
        String id = entity.getPersistentDataContainer().get(SHADOW, PersistentDataType.STRING);
        try { return id == null ? null : Bukkit.getPlayer(UUID.fromString(id)); }
        catch (IllegalArgumentException e) { return null; }
    }

    /** Multipart shadows remain one soldier, with one damage budget and one owner. */
    public static void link(Entity part, LivingEntity root) {
        Player owner = owner(root);
        if (owner == null) return;
        part.getPersistentDataContainer().set(SHADOW, PersistentDataType.STRING, owner.getUniqueId().toString());
        part.getPersistentDataContainer().set(ROOT, PersistentDataType.STRING, root.getUniqueId().toString());
        ShadowStyle.link(part, root);
    }

    public static boolean allowedPosition(Player p, Location at) {
        UUID match = MythicModule.armyMatch(p);
        return match == null ? !DuelArena.owns(at) : MythicModule.armyInside(p, match, at);
    }

    private Soldier soldier(Entity entity) {
        if (entity == null) return null;
        Entity source = origin(entity); if (source != entity) return soldier(source);
        Soldier found = field.get(entity.getUniqueId());
        if (found != null) return found;
        DeathCast death = deathCasts.get(entity.getUniqueId());
        if (death != null && death.until > Bukkit.getCurrentTick() && death.soldier.owner.isOnline()
                && !death.soldier.owner.isDead() && death.soldier.owner.getWorld() == entity.getWorld()) return death.soldier;
        String root = entity.getPersistentDataContainer().get(ROOT, PersistentDataType.STRING);
        try { return root == null ? null : field.get(UUID.fromString(root)); }
        catch (IllegalArgumentException ex) { return null; }
    }

    boolean activeSource(Entity source) {
        Soldier s = soldier(source);
        return s != null && s.owner.isOnline() && !s.owner.isDead() && s.owner.getWorld() == source.getWorld()
                && allowedPosition(s.owner, source.getLocation()) && MythicModule.owns(s.owner, Shadowblade.ID);
    }

    public static boolean noRewards(LivingEntity e) {
        return dk.ondskabensherre.eventyr.testing.PracticeRules.inside(e)
                || e.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossReserve.PRACTICE)
                || isShadow(e) || e.getPersistentDataContainer().has(SHADOW_KILL)
                || e.getLastDamageCause() != null && shadowSource(e.getLastDamageCause());
    }

    void load() {
        if (Files.exists(file)) try {
            Save saved = JSON.fromJson(Files.readString(file), Save.class);
            if (saved != null && saved.armies != null) armies.putAll(saved.armies);
            if (saved != null && saved.squads != null) squads.putAll(saved.squads);
            if (saved != null && saved.squadStyles != null) squadStyles.putAll(saved.squadStyles);
            if (saved != null && saved.releases != null) releases.putAll(saved.releases);
            if (saved != null && saved.vaults != null) vaults.putAll(saved.vaults);
        } catch (IOException | RuntimeException e) {
            // Do not overwrite an unreadable army with an empty one.
            throw new IllegalStateException("Cannot load " + file + "; repair it before enabling mythics", e);
        }
        armies.values().forEach(list -> list.forEach(ShadowArmy::recost));
        releases.values().forEach(r -> r.shadows.forEach(ShadowArmy::recost));
        save(); // Persist migration without deleting records, including over-capacity vaults.
        for (var world : Bukkit.getWorlds()) for (Entity e : world.getEntities()) if (isShadow(e)) { Glow.clear(e); e.remove(); }
    }

    private void save() {
        Save saved = new Save(); saved.armies.putAll(armies); saved.squads.putAll(squads); saved.squadStyles.putAll(squadStyles);
        saved.vaults.putAll(vaults);
        releases.values().removeIf(r -> r.until <= System.currentTimeMillis());
        saved.releases.putAll(releases);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling("monarch-armies.json.tmp");
            Files.writeString(tmp, JSON.toJson(saved));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) { throw new IllegalStateException("Cannot save the Monarch's army", e); }
    }

    private Vaults vaults(Player p) {
        Vaults v = vaults.computeIfAbsent(p.getUniqueId(), id -> new Vaults());
        int count = Math.max(3, Math.min(100, Eventyr.get().getConfig().getInt("shadow_army.vaults", 3)));
        while (v.names.size() < count) v.names.add("Vault" + (v.names.size() + 1));
        for (Stored s : armies.getOrDefault(p.getUniqueId(), List.of())) while (v.names.size() <= s.vault) v.names.add("Vault" + (v.names.size() + 1));
        if (v.selected < 0 || v.selected >= v.names.size()) v.selected = 0;
        return v;
    }
    /** Mutable view of one vault. The journal retains every vault, including legacy overflow. */
    private List<Stored> army(Player p) {
        List<Stored> all = armies.computeIfAbsent(p.getUniqueId(), id -> new ArrayList<>());
        int selected = vaults(p).selected;
        return new java.util.AbstractList<>() {
            private List<Stored> rows() { return all.stream().filter(s -> s.vault == selected).toList(); }
            @Override public Stored get(int i) { return rows().get(i); }
            @Override public int size() { return (int) all.stream().filter(s -> s.vault == selected).count(); }
            @Override public void add(int i, Stored s) { s.vault = selected; all.add(s); }
            @Override public Stored remove(int i) { Stored s = get(i); all.remove(s); return s; }
            @Override public Stored set(int i, Stored s) { Stored old = get(i); s.vault = selected; all.set(all.indexOf(old), s); return old; }
        };
    }
    private ShadowStyle vaultStyle(Player p) { return vaults(p).defaults.computeIfAbsent(vaults(p).selected, k -> new ShadowStyle()); }
    private static void recost(Stored s) {
        if (s.worldBoss != null || "hydra".equals(s.mob)) s.slots = 100;
        else if (s.bossData != null || s.slots >= 50 || "ENDER_DRAGON".equals(s.type) || "WITHER".equals(s.type) || "WARDEN".equals(s.type)) s.slots = 50;
        else s.slots = s.crest || s.slots == 5 ? 5 : 1;
    }
    private static boolean bladeOwner(Player p) { return MythicModule.owns(p, Shadowblade.ID); }
    String vaultName(Player p) { return vaults(p).names.get(vaults(p).selected); }
    int fieldCount(Player p) { return (int)field.values().stream().filter(s->s.owner.equals(p)).count(); }
    int storedSlots(Player p) { return army(p).stream().mapToInt(s -> s.slots).sum(); }

    /** /shadows [release <number|type|all [confirm]>] (owner 2026-11-04: manage harvested shadows). */
    com.mojang.brigadier.builder.LiteralArgumentBuilder<io.papermc.paper.command.brigadier.CommandSourceStack> command() {
        return io.papermc.paper.command.brigadier.Commands.literal("shadows")
                .executes(ctx -> execute(ctx.getSource().getSender(), ""))
                .then(io.papermc.paper.command.brigadier.Commands.argument("args", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                        .suggests((ctx, builder) -> {
                            if (ctx.getSource().getSender() instanceof Player p && bladeOwner(p)) {
                                String input = builder.getRemaining(); int start = input.lastIndexOf(' ') + 1;
                                var next = builder.createOffset(builder.getStart() + start);
                                String partial = input.substring(start).toLowerCase(java.util.Locale.ROOT);
                                for (String value : completions(p, input.substring(0, start).trim())) if (value.toLowerCase(java.util.Locale.ROOT).startsWith(partial)) next.suggest(value);
                                return next.buildFuture();
                            }
                            return builder.buildFuture();
                        })
                        .executes(ctx -> execute(ctx.getSource().getSender(), com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "args"))));
    }

    private void tell(Player p, String text) { p.sendMessage(Component.text(text, NamedTextColor.LIGHT_PURPLE)); }
    private List<String> completions(Player p, String prefix) {
        String[] words = prefix.isBlank() ? new String[0] : prefix.toLowerCase(java.util.Locale.ROOT).split("\\s+");
        if (words.length == 0) return List.of("help", "travel", "vault", "summon", "dismiss", "mode", "target", "formation", "size", "scale", "damage", "tint", "name", "cinematic", "squad", "release", "undo", "info", "list", "set", "reset");
        if (words[0].equals("vault")) {
            if (words.length == 1) return List.of("list", "select", "rename", "move");
            if (words[1].equals("move") && words.length == 2) return shadowSuggestions(p);
            return vaults(p).names;
        }
        return switch (words[0]) {
            case "mode" -> List.of("aggressive", "defend", "hold", "follow");
            case "target" -> List.of("nearest", "weakest", "mine", "bosses");
            case "formation" -> List.of("circle", "line", "wedge");
            case "size" -> List.of("0.1", "0.5", "1.0", "1.5", "2", "4");
            case "scale" -> List.of("0.5", "1", "2", "4", "8", "16", "150%");
            case "set" -> words.length == 1 ? new ArrayList<>(ShadowConfig.KEYS.keySet())
                    : List.of(ShadowConfig.fmt(ShadowConfig.get(words[1])), ShadowConfig.fmt(ShadowConfig.KEYS.containsKey(words[1]) ? ShadowConfig.KEYS.get(words[1]).def() : 1));
            case "reset" -> { List<String> r = new ArrayList<>(ShadowConfig.KEYS.keySet()); r.add(0, "all"); yield r; }
            case "damage" -> List.of("1", "2", "3", "10", "0.5");
            case "tint" -> List.of("violet", "abyss", "blood", "ghost", "gold");
            case "cinematic" -> List.of("on", "off");
            case "squad" -> words.length == 1 ? List.of("save", "load", "clear") : List.of("1", "2", "3");
            case "summon" -> words.length > 1 && words[1].equals("squad") ? List.of("1", "2", "3") : shadowSuggestions(p);
            case "dismiss", "release", "name" -> shadowSuggestions(p);
            default -> List.of();
        };
    }
    private List<String> shadowSuggestions(Player p) {
        List<String> values = new ArrayList<>(List.of("all", "squad"));
        for (int i = 0; i < army(p).size(); i++) {
            Stored s = army(p).get(i); values.add(String.valueOf(i + 1)); values.add(s.type.toLowerCase(java.util.Locale.ROOT));
            values.add(label(s).replace(' ', '_')); values.add(s.key);
        }
        return values.stream().distinct().toList();
    }
    private static String label(Stored s) { return s.style != null && s.style.name != null ? s.style.name : s.name; }
    private List<Stored> match(Player p, String selector) {
        String key = selector.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        if (key.equals("all")) return new ArrayList<>(army(p));
        if (key.matches("[0-9]+")) {
            try { int i = Integer.parseInt(key) - 1; return i >= 0 && i < army(p).size() ? List.of(army(p).get(i)) : List.of(); }
            catch (NumberFormatException ex) { return List.of(); }
        }
        return army(p).stream().filter(s -> java.util.stream.Stream.of(label(s), s.name, s.type, s.mob, s.worldBoss, s.key)
                .anyMatch(v -> v != null && v.replace('_', ' ').equalsIgnoreCase(key))).toList();
    }
    private int vaultIndex(Player p, String name) {
        for (int i = 0; i < vaults(p).names.size(); i++) if (vaults(p).names.get(i).equalsIgnoreCase(name)) return i;
        throw new IllegalArgumentException("Unknown vault: " + name + ". Use /shadows vault list.");
    }
    private boolean switching(Player p) {
        long now = System.currentTimeMillis();
        if (combatUntil.getOrDefault(p.getUniqueId(), 0L) > now) { tell(p, "Wait 10 seconds after combat before switching vaults or moving shadows."); return false; }
        if (vaults(p).switchAt > now) { tell(p, "Vault switch cooldown: " + ((vaults(p).switchAt - now + 999) / 1000) + "s."); return false; }
        return true;
    }
    com.mojang.brigadier.builder.LiteralArgumentBuilder<io.papermc.paper.command.brigadier.CommandSourceStack> scaleCommand() {
        return io.papermc.paper.command.brigadier.Commands.literal("ss")
                .then(io.papermc.paper.command.brigadier.Commands.argument("percent", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                        .suggests((ctx, builder) -> { for (String v : List.of("0.5", "1", "2", "4", "150%")) builder.suggest(v); return builder.buildFuture(); })
                        .executes(ctx -> execute(ctx.getSource().getSender(), "scale " + com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "percent"))));
    }

    /** /shadows damage [multiplier]: anyone may view their own value; only the server owner may change it (own shadows only). */
    private int damageCommand(Player p, String[] a) {
        double mult = damageMult(p);
        if (a.length == 1) {
            tell(p, "Shadow damage: x" + fmt(mult) + " on top of the built-in +" + Math.round((damageBuff() - 1) * 100)
                    + "% buff (soldiers deal " + fmt(mult * damageBuff() * strength()) + "x their creature's base outside the Domain).");
            return 1;
        }
        if (!dk.ondskabensherre.eventyr.admin.OwnerControl.owner(p)) { tell(p, "Only the owner can change this. /shadows damage shows your value."); return 0; }
        if (a.length != 2) { tell(p, "Use /shadows damage <multiplier>, e.g. 3 or 0.1."); return 0; }
        double next;
        try { next = Double.parseDouble(a[1].replaceFirst("^[xX]", "")); } catch (NumberFormatException ex) { tell(p, "Not a number: " + a[1]); return 0; }
        if (!Double.isFinite(next) || next <= 0 || next > 1e9) { tell(p, "Multiplier must be a number above 0 (up to 1,000,000,000)."); return 0; }
        p.getPersistentDataContainer().set(DAMAGE_MULT, PersistentDataType.DOUBLE, next);
        tell(p, "Shadow damage set to x" + fmt(next) + " (was x" + fmt(mult) + "). Applies to your shadows' next hits; PvP and boss caps still apply.");
        return 1;
    }
    /** Owner-only: /shadows set [key] [value] lists, shows or changes any Shadowblade number; /shadows reset <key|all>. */
    private int settingsCommand(Player p, String[] a) {
        boolean owner = dk.ondskabensherre.eventyr.admin.OwnerControl.owner(p);
        if (a[0].equalsIgnoreCase("reset")) {
            if (!owner) { tell(p, "Only the owner can change Shadowblade settings."); return 0; }
            if (a.length != 2 || !(a[1].equalsIgnoreCase("all") || ShadowConfig.KEYS.containsKey(a[1].toLowerCase(java.util.Locale.ROOT)))) { tell(p, "Use /shadows reset <setting|all>."); return 0; }
            ShadowConfig.reset(a[1]);
            tell(p, a[1].equalsIgnoreCase("all") ? "Every Shadowblade setting is back to default." : a[1] + " is back to " + ShadowConfig.fmt(ShadowConfig.get(a[1].toLowerCase(java.util.Locale.ROOT))) + ".");
            return 1;
        }
        if (a.length == 1) {
            tell(p, "Shadowblade settings (" + (owner ? "/shadows set <key> <value>, /shadows reset <key|all>" : "owner changes these") + "):");
            for (var k : ShadowConfig.KEYS.values()) {
                double v = ShadowConfig.get(k.id());
                p.sendMessage(Component.text(" " + k.id() + " = " + ShadowConfig.fmt(v) + (v != k.def() ? "  (default " + ShadowConfig.fmt(k.def()) + ")" : ""), v != k.def() ? NamedTextColor.LIGHT_PURPLE : NamedTextColor.GRAY)
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Component.text(k.help())))
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/shadows set " + k.id() + " ")));
            }
            return 1;
        }
        String key = a[1].toLowerCase(java.util.Locale.ROOT);
        if (!ShadowConfig.KEYS.containsKey(key)) { tell(p, "Unknown setting " + a[1] + ". /shadows set lists them all."); return 0; }
        if (a.length == 2) { tell(p, key + " = " + ShadowConfig.fmt(ShadowConfig.get(key)) + " (default " + ShadowConfig.fmt(ShadowConfig.KEYS.get(key).def()) + "): " + ShadowConfig.KEYS.get(key).help()); return 1; }
        if (!owner) { tell(p, "Only the owner can change Shadowblade settings."); return 0; }
        double before = ShadowConfig.get(key);
        String err = ShadowConfig.set(key, a[2]);
        if (err != null) { tell(p, err); return 0; }
        tell(p, key + ": " + ShadowConfig.fmt(before) + " -> " + ShadowConfig.fmt(ShadowConfig.get(key)) + ". Saved; new summons and the next hits use it.");
        return 1;
    }
    private static String fmt(double v) {
        return v >= 1000 || v < 0.01 ? String.format(java.util.Locale.ROOT, "%.4g", v) : String.format(java.util.Locale.ROOT, "%.3f", v).replaceFirst("\\.?0+$", "");
    }

    private int execute(org.bukkit.command.CommandSender sender, String text) {
        if (!(sender instanceof Player p)) { sender.sendMessage(Component.text("Only the Shadowblade's player owner can use /shadows.")); return 0; }
        String[] a = text.trim().split("\\s+"); String cmd = a[0].toLowerCase(java.util.Locale.ROOT);
        if (cmd.equals("damage")) return damageCommand(p, a);
        if (cmd.equals("set") || cmd.equals("reset")) return settingsCommand(p, a);
        if (!bladeOwner(p)) { tell(p, "You must own the Shadowblade to manage its army."); return 0; }
        if (cmd.equals("scale") && a.length == 1) {
            tell(p, "Shadow scale for this vault: " + Math.round(vaultStyle(p).size * 100) + "% of the real creature.");
            return 1;
        }
        if (cmd.equals("scale") && !dk.ondskabensherre.eventyr.admin.OwnerControl.owner(p)) { tell(p, "Only the owner can change this. /shadows scale shows the current value."); return 0; }
        try {
            switch (cmd) {
                case "" -> menu(p);
                case "list" -> listShadows(p);
                case "help" -> help(p);
                case "travel" -> MythicModule.monarchTravel(p);
                case "capture" -> arise(p);
                case "info" -> {
                    tell(p, "Vault " + vaults(p).names.get(vaults(p).selected) + ": " + storedSlots(p) + "/200 slots" + (storedSlots(p) > 200 ? " (OVER CAPACITY; all captures retained)" : "") + "; field " + fieldSlots(p) + "/200.");
                    ShadowStyle s = vaultStyle(p); tell(p, s.behaviour + " / " + s.priority + " / " + s.formation + "; size " + s.size + "; " + s.tint + "; cinematic " + s.cinematic);
                    tell(p, "Costs: normal 1, elite/champion 5, structure/End boss 50, world boss/Hydra/god 100. Boss field 30s; recovery 5m. Fallen recovery 60s.");
                }
                case "vault" -> {
                    if (a.length < 2) throw new IllegalArgumentException("Use /shadows vault list|select <name>|rename <name> <new>|move <shadow> <vault>.");
                    Vaults v = vaults(p);
                    switch (a[1].toLowerCase(java.util.Locale.ROOT)) {
                        case "list" -> {
                            for (int i = 0; i < v.names.size(); i++) {
                                int index = i, used = armies.getOrDefault(p.getUniqueId(), List.of()).stream().filter(s -> s.vault == index).mapToInt(s -> s.slots).sum();
                                p.sendMessage(Component.text((i == v.selected ? "* " : "  ") + v.names.get(i) + " " + used + "/200" + (used > 200 ? " OVER CAPACITY" : ""), NamedTextColor.LIGHT_PURPLE)
                                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/shadows vault select " + v.names.get(i))));
                            }
                        }
                        case "select" -> {
                            if (a.length != 3) throw new IllegalArgumentException("Use /shadows vault select <name>.");
                            int index = vaultIndex(p, a[2]); if (index == v.selected) { tell(p, "That vault is already selected."); break; }
                            if (!switching(p)) return 0;
                            int old = v.selected; long cooldown = v.switchAt; v.selected = index; v.switchAt = System.currentTimeMillis() + 3000;
                            try { save(); } catch (RuntimeException ex) { v.selected = old; v.switchAt = cooldown; throw ex; }
                            quit(p); tell(p, "Army dismissed. Selected " + v.names.get(index) + ".");
                        }
                        case "rename" -> {
                            if (a.length != 4 || !a[3].matches("[A-Za-z0-9_-]{1,24}")) throw new IllegalArgumentException("Use /shadows vault rename <name> <new>; new name: 1-24 letters, digits, _ or -.");
                            int i = vaultIndex(p, a[2]);
                            if (v.names.stream().anyMatch(n -> n.equalsIgnoreCase(a[3]))) throw new IllegalArgumentException("That vault name is already used.");
                            String old = v.names.set(i, a[3]); try { save(); } catch (RuntimeException ex) { v.names.set(i, old); throw ex; }
                            tell(p, "Vault renamed to " + a[3] + ".");
                        }
                        case "move" -> {
                            if (a.length != 4) throw new IllegalArgumentException("Use /shadows vault move <number|name_with_underscores> <vault>.");
                            List<Stored> rows = match(p, a[2]); if (rows.size() != 1) throw new IllegalArgumentException("Choose one shadow by its number or unique name.");
                            int dest = vaultIndex(p, a[3]); Stored s = rows.getFirst();
                            if (dest == s.vault) throw new IllegalArgumentException("That shadow is already in that vault.");
                            int used = armies.get(p.getUniqueId()).stream().filter(st -> st.vault == dest).mapToInt(st -> st.slots).sum();
                            if (!hasStorage(used, s.slots)) throw new IllegalArgumentException("Destination vault is full.");
                            if (!switching(p)) return 0;
                            int old = s.vault; s.vault = dest; try { save(); } catch (RuntimeException ex) { s.vault = old; throw ex; }
                            for (Soldier soldier : List.copyOf(field.values())) if (soldier.owner.equals(p) && soldier.stored == s) dismiss(soldier, false);
                            tell(p, "Moved " + label(s) + " to " + a[3] + ".");
                        }
                        default -> throw new IllegalArgumentException("Unknown vault action. Use list, select, rename or move.");
                    }
                }
                case "summon" -> {
                    if (a.length < 2) throw new IllegalArgumentException("Use /shadows summon <name|type|squad N|all>.");
                    if (a[1].equalsIgnoreCase("squad")) { if (a.length != 3) throw new IllegalArgumentException("Use /shadows summon squad <1-3>."); squad(p, "load", Integer.parseInt(a[2]) - 1); }
                    else { List<Stored> rows = match(p, text.substring(text.indexOf(' ') + 1).trim()); if (rows.isEmpty()) throw new IllegalArgumentException("No matching shadow in this vault."); int before = fieldSlots(p); for (Stored s : rows) summon(p, s, false); tell(p,"Summoned " + (fieldSlots(p)-before) + " slots; field " + fieldSlots(p) + "/200."); }
                }
                case "dismiss" -> {
                    List<Stored> rows = a.length == 1 ? new ArrayList<>(army(p)) : match(p, text.substring(text.indexOf(' ') + 1).trim());
                    int count = 0; for (Soldier s : List.copyOf(field.values())) if (s.owner.equals(p) && (a.length == 1 || a[1].equalsIgnoreCase("all") || rows.contains(s.stored))) { dismiss(s, false); count++; }
                    tell(p, "Dismissed " + count + " shadows.");
                }
                case "squad" -> { if (a.length != 3) throw new IllegalArgumentException("Use /shadows squad save|load|clear <1-3>."); squad(p, a[1], Integer.parseInt(a[2]) - 1); }
                case "release" -> { if (a.length < 2) throw new IllegalArgumentException("Use /shadows release <number|type|all>."); releaseShadows(p, text.substring(text.indexOf(' ') + 1).trim()); }
                case "undo" -> undo(p);
                case "name" -> {
                    if (a.length < 3) throw new IllegalArgumentException("Use /shadows name <number|name_with_underscores> <new name>.");
                    List<Stored> rows = match(p, a[1]); if (rows.size() != 1) throw new IllegalArgumentException("Choose one shadow by its number or unique name.");
                    Settings m = new Settings(); m.keys = List.of(rows.getFirst().key); m.squad = -1; m.vault = vaults(p).selected;
                    ShadowStyle next = rows.getFirst().style == null ? vaultStyle(p).copy() : rows.getFirst().style.copy();
                    next.name = text.trim().split("\\s+", 3)[2]; if (next.name.length() > 40 || next.name.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Names must be 1-40 printable characters.");
                    if (saveSettings(p, m, next)) tell(p, "Shadow renamed to " + next.name + ".");
                }
                case "mode", "target", "formation", "size", "scale", "tint", "cinematic" -> {
                    if (a.length != 2) throw new IllegalArgumentException("Use /shadows " + cmd + " <value>.");
                    ShadowStyle next = vaultStyle(p).copy();
                    switch (cmd) {
                        case "mode" -> next.behaviour = switch (a[1].toLowerCase(java.util.Locale.ROOT)) { case "aggressive" -> ShadowStyle.Behaviour.AGGRESSIVE; case "defend" -> ShadowStyle.Behaviour.DEFEND_ME; case "hold" -> ShadowStyle.Behaviour.HOLD_POSITION; case "follow" -> ShadowStyle.Behaviour.FOLLOW; default -> throw new IllegalArgumentException("Mode: aggressive|defend|hold|follow."); };
                        case "target" -> next.priority = switch (a[1].toLowerCase(java.util.Locale.ROOT)) { case "nearest" -> ShadowStyle.Priority.NEAREST; case "weakest" -> ShadowStyle.Priority.WEAKEST; case "mine" -> ShadowStyle.Priority.MY_TARGET; case "bosses" -> ShadowStyle.Priority.BOSSES_FIRST; default -> throw new IllegalArgumentException("Target: nearest|weakest|mine|bosses."); };
                        case "formation" -> next.formation = ShadowStyle.Formation.valueOf(a[1].toUpperCase(java.util.Locale.ROOT));
                        case "scale" -> {
                            // Owner 2026-11-06: "3" or "0.5" is a multiplier, "300%" or "50%" a percentage; 10%-400% (0.1x-4x).
                            boolean pct = a[1].endsWith("%");
                            double value = Double.parseDouble(a[1].replaceFirst("%$", ""));
                            double percent = pct || value > ShadowStyle.maxSize() ? value : value * 100;
                            if (!Double.isFinite(percent) || percent < 10 || percent > ShadowStyle.maxSize() * 100) throw new IllegalArgumentException("Scale must be 0.1-" + ShadowConfig.fmt(ShadowStyle.maxSize()) + " of the real creature (owner: /shadows set max_scale).");
                            next.size = percent / 100;
                        }
                        case "size" -> { next.size = Double.parseDouble(a[1]); if (!Double.isFinite(next.size) || next.size < .1 || next.size > ShadowConfig.get("max_size")) throw new IllegalArgumentException("Size must be 0.1-" + ShadowConfig.fmt(ShadowConfig.get("max_size")) + "."); }
                        case "tint" -> next.tint = switch (a[1].toLowerCase(java.util.Locale.ROOT)) { case "violet" -> ShadowStyle.Tint.VOID_VIOLET; case "abyss" -> ShadowStyle.Tint.ABYSS_BLACK; case "blood" -> ShadowStyle.Tint.BLOOD_RED; case "ghost" -> ShadowStyle.Tint.GHOST_BLUE; case "gold" -> ShadowStyle.Tint.GOLD_MONARCH; default -> throw new IllegalArgumentException("Tint: violet|abyss|blood|ghost|gold."); };
                        case "cinematic" -> { if (!a[1].equalsIgnoreCase("on") && !a[1].equalsIgnoreCase("off")) throw new IllegalArgumentException("Cinematic: on|off."); next.cinematic = a[1].equalsIgnoreCase("on"); }
                    }
                    Settings m = new Settings(); m.keys = army(p).stream().map(s -> s.key).toList(); m.squad = -2; m.vault = vaults(p).selected;
                    if (saveSettings(p, m, next)) tell(p, "Saved " + cmd + " for this vault and its fielded shadows.");
                }
                default -> throw new IllegalArgumentException("Unknown shadow command. Use /shadows or /shadows info.");
            }
            return 1;
        } catch (IllegalArgumentException ex) { tell(p, ex.getMessage() == null ? "Invalid argument." : ex.getMessage()); return 0; }
        catch (RuntimeException ex) { failure(p, "command", "could not complete/save: " + ex.getMessage()); return 0; }
    }
    private void squad(Player p, String action, int index) {
        if (index < 0 || index > 2) throw new IllegalArgumentException("Squad must be 1-3.");
        List<String> old = new ArrayList<>(squads(p).get(index));
        switch (action.toLowerCase(java.util.Locale.ROOT)) {
            case "load" -> {
                List<Stored> rows = army(p).stream().filter(s -> old.contains(s.key)).toList();
                if (rows.isEmpty()) throw new IllegalArgumentException("Squad is empty in this vault. Save fielded or favourite shadows first.");
                if (MythicControl.disabled(p)) throw new IllegalArgumentException("You cannot summon while abilities are disabled.");
                quit(p); for (Stored s : rows) summon(p, s, false, squadStyle(p, index));
                tell(p,"Squad " + (index+1) + ": field " + fieldSlots(p) + "/200 slots.");return;
            }
            case "save" -> {
                List<Stored> rows = army(p).stream().filter(s -> active(p, s)).toList(); if (rows.isEmpty()) rows = army(p).stream().filter(s -> s.favourite).toList();
                if (rows.stream().mapToInt(s -> s.slots).sum() > 200) throw new IllegalArgumentException("Squads hold at most 200 slots.");
                squads(p).set(index, new ArrayList<>(rows.stream().map(s -> s.key).toList()));
            }
            case "clear" -> squads(p).set(index, new ArrayList<>());
            default -> throw new IllegalArgumentException("Squad action: save|load|clear.");
        }
        try { save(); } catch (RuntimeException ex) { squads(p).set(index, old); throw ex; }
        tell(p, "Squad " + (index + 1) + " " + action + " saved.");
    }

    private void listShadows(Player p) {
        List<Stored> list = army(p);
        p.sendMessage(Component.text("Shadow army: " + storedSlots(p) + "/200 slots, " + list.size() + " shadows", NamedTextColor.LIGHT_PURPLE));
        for (int i = 0; i < list.size(); i++) {
            Stored st = list.get(i);
            p.sendMessage(Component.text("  " + (i + 1) + ". " + st.name + " (" + st.slots + " slot" + (st.slots == 1 ? "" : "s") + ")", NamedTextColor.GRAY)
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/shadows release " + (i + 1)))
                    .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Component.text("Click to release this shadow"))));
        }
        if (!list.isEmpty()) p.sendMessage(Component.text("Release: /shadows release <number | type | all>", NamedTextColor.DARK_GRAY));
    }

    private void releaseShadows(Player p, String what) {
        List<Stored> list = army(p);
        List<Stored> gone = new ArrayList<>();
        String w = what.toLowerCase(java.util.Locale.ROOT);
        if (!w.endsWith(" confirm")) {
            tell(p,"Release removes captures. Confirm with /shadows release "+what+" confirm (or use menu Release mode).");return;
        }
        String selector=what.substring(0,what.length()-8).trim();
        gone.addAll(match(p,selector));
        if (gone.isEmpty()) { p.sendMessage(Component.text("No shadow matches '" + what + "'. Type /shadows to see the list.", NamedTextColor.RED)); return; }
        release(p, gone);
    }
    int fieldSlots(Player p) { return field.values().stream().filter(s -> s.owner.equals(p)).mapToInt(s -> s.stored.slots).sum(); }

    static boolean bossFight(Player p) {
        var bosses = dk.ondskabensherre.eventyr.boss.BossModule.get();
        var worldBosses = dk.ondskabensherre.eventyr.worldboss.WorldBossModule.get();
        for (Entity e : p.getNearbyEntities(72, 48, 72)) if (e instanceof LivingEntity le && !le.isDead() && !isShadow(e)
                && (bosses != null && bosses.isBoss(e) || worldBosses != null && worldBosses.mythicHealth(le) > 0)) return true;
        return false;
    }

    private Stored capture(LivingEntity dead) {
        Stored s = new Stored();
        s.mob = dead.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        s.worldBoss = dead.getPersistentDataContainer().get(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY, PersistentDataType.STRING);
        if (s.worldBoss != null) {
            s.worldBossData = dead.getPersistentDataContainer().get(Keys.key("shadow_boss_snapshot"), PersistentDataType.STRING);
            if (s.worldBossData == null) {
                var defs = dk.ondskabensherre.eventyr.worldboss.ShadowBoss.definitions();
                for (var def : defs.bosses) if (def.id.equals(s.worldBoss)) s.worldBossData = JSON.toJson(def);
            }
            if (s.worldBossData == null) throw new IllegalStateException("World-boss definition missing: " + s.worldBoss);
        }
        s.elite = dead.getPersistentDataContainer().has(MobModule.ELITE);
        s.type = dead.getType().name();
        s.name = dead.customName() == null ? dead.getType().name().replace('_', ' ') : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(dead.customName());
        s.health = MythicControl.maxHealth(dead);
        var bosses = dk.ondskabensherre.eventyr.boss.BossModule.get();
        if (bosses != null && bosses.mythicHealth(dead) > 0) s.health = bosses.mythicHealth(dead);
        if (bosses != null) s.damageMultiplier = bosses.shadowDamageMultiplier(dead);
        var attack = dead.getAttribute(Attribute.ATTACK_DAMAGE);
        s.damage = attack == null ? 6 : Math.max(1, attack.getBaseValue());
        s.slots = Moves.isBoss(dead) ? 50 : dead.getPersistentDataContainer().has(MobModule.ELITE) ? 5 : 1;
        s.snapshot = Base64.getEncoder().encodeToString(Bukkit.getUnsafe().serializeEntity(dead, io.papermc.paper.entity.EntitySerializationFlag.FORCE));   // the corpse is already invalid at death
        for (var def : Eventyr.get().content().parse("mobs", dk.ondskabensherre.eventyr.mob.MobDef.class)) if (def.id.equals(s.mob)) { s.attacks.addAll(def.abilities); s.crest = def.crest; }
        for (var def : Eventyr.get().content().parse("bosses", dk.ondskabensherre.eventyr.boss.BossDef.class)) if (def.id.equals(s.mob)) {
            s.bossData = JSON.toJson(def);
            for (var phase : def.phases) for (MobAbility ability : phase.abilities) {
                if ("summon_minions".equals(ability.id) && !ability.has("mob") && !def.minions.isEmpty()) {
                    if (ability.params == null) ability.params = new com.google.gson.JsonObject();
                    ability.params.addProperty("mob", def.minions.getFirst());
                }
                s.attacks.add(ability);
            }
        }
        // Save a copy of the attacks too: extraction keeps the original's moves across reloads/restarts.
        if (bosses != null && bosses.isBoss(dead)) s.bossData = bosses.shadowDefinition(dead);
        recost(s);
        s.attacks = new ArrayList<>(List.of(JSON.fromJson(JSON.toJson(s.attacks), MobAbility[].class)));
        return s;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void death(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Soldier own = field.get(dead.getUniqueId());
        if (own != null) {
            dismiss(own, true);
            deathCasts.put(dead.getUniqueId(), new DeathCast(own, Bukkit.getCurrentTick() + 16L));
            boolean deathAttack = false;
            for (MobAbility a : own.stored.attacks) if ("explode_on_death".equals(a.id) && AbilityModule.get() != null)
                deathAttack |= AbilityModule.get().fire(dead, a.ref(), "death", null, null, dead.getKiller(), e, null);
            if (!deathAttack) deathCasts.remove(dead.getUniqueId());
        }
        // A blade contribution remains valid when a soldier/environment/another player finishes it.
        if (!(dead instanceof Player) && !(dead instanceof org.bukkit.entity.ArmorStand) && !(dead instanceof org.bukkit.entity.Mannequin)
                && !isShadow(dead) && !dead.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossReserve.PRACTICE)) collect(dead, 0, 0, null);
        if (noRewards(dead) || isShadow(e.getDamageSource().getCausingEntity()) || isShadow(e.getDamageSource().getDirectEntity())) {
            dead.setKiller(null);
            if (!(dead instanceof Player)) { e.getDrops().clear(); e.setDroppedExp(0); }
            return;
        }
        if (dead.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossReserve.PRACTICE)) return;
        if (dead instanceof Player || dead instanceof org.bukkit.entity.ArmorStand || dead instanceof org.bukkit.entity.Mannequin) return;
        Player killer = credit(e.getDamageSource().getCausingEntity());
        if (eligible(killer, dead, 14)) collect(dead, 0, 0, killer);
    }

    /** Virtual-health world bosses do not fire EntityDeathEvent; called before their death scene removes the body. */
    public void worldBossFallen(LivingEntity dead, double health, double damage, boolean shadowKill, Player killer) {
        if (dead.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossReserve.PRACTICE)) return;
        collect(dead, health, damage, !shadowKill && eligible(killer, dead, 72) ? killer : null);
    }

    /** Called only after virtual HP actually decreases; uses the encounter root for multipart bosses. */
    void contribution(Player p, LivingEntity root) {
        if (p == null || !bladeOwner(p) || isShadow(root) || !usingBlade(p)) return;
        contributions.computeIfAbsent(root.getUniqueId(), k -> new HashMap<>()).put(p.getUniqueId(), System.currentTimeMillis() + 300_000);
        combatUntil.put(p.getUniqueId(), System.currentTimeMillis() + 10_000);
    }
    private static boolean usingBlade(Player p) {
        String castItem = Cine.damageItem();
        return Shadowblade.ID.equals(castItem == null ? MythicModule.mythicId(p.getInventory().getItemInMainHand()) : castItem);
    }
    private void collect(LivingEntity dead, double health, double damage, Player fallback) {
        UUID id = dead.getUniqueId();
        if (collected.containsKey(id)) return;
        Map<UUID, Long> claims = new HashMap<>(contributions.getOrDefault(id, Map.of()));
        if (fallback != null) claims.put(fallback.getUniqueId(), System.currentTimeMillis() + 300_000);
        if (claims.isEmpty()) return;
        collected.put(id, System.currentTimeMillis() + 300_000);
        contributions.remove(id);
        for (var claim : claims.entrySet()) {
            Player p = Bukkit.getPlayer(claim.getKey());
            if (claim.getValue() >= System.currentTimeMillis() && p != null && p.isOnline() && p.getWorld() == dead.getWorld()) take(p, dead, health, damage);
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bladeDamage(EntityDamageEvent e) {
        if (e.getFinalDamage() <= 0 || !(e.getEntity() instanceof LivingEntity target) || isShadow(target)) return;
        // World bosses mark accepted damage at the virtual-HP commit point instead.
        var world = dk.ondskabensherre.eventyr.worldboss.WorldBossModule.get();
        if (world != null && world.mythicHealth(target) > 0) return;
        if (target.getPersistentDataContainer().has(dk.ondskabensherre.eventyr.boss.BossReserve.PRACTICE)) return;
        Player p = credit(e.getDamageSource().getCausingEntity());
        if (p != null && !shadowSource(e)) contribution(p, target instanceof org.bukkit.entity.ComplexEntityPart part ? part.getParent() : target);
    }
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void beforeHydraDamage(EntityDamageEvent e) {
        Player p = credit(e.getDamageSource().getCausingEntity());
        if (p == null || shadowSource(e) || !usingBlade(p)) return;
        var before = dk.ondskabensherre.eventyr.end.ShadowHydraAccess.state(e.getEntity(), p);
        if (before != null && !before.practice()) hydraHits.put(e, before);
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void afterHydraDamage(EntityDamageEvent e) {
        var before = hydraHits.remove(e); if (before == null) return;
        Player p = credit(e.getDamageSource().getCausingEntity());
        var after = dk.ondskabensherre.eventyr.end.ShadowHydraAccess.state(before.id(), p);
        // Hydra deliberately cancels vanilla HP damage. Only its accepted contribution counts.
        if (after != null && after.contributed() > before.contributed()) {
            contribution(p, after.root()); hydras.put(after.id(), after.root().getUniqueId());
            if (after.victory()) collectHydra(after);
        }
    }
    private void collectHydra(dk.ondskabensherre.eventyr.end.ShadowHydraAccess.State state) {
        if (state.practice() || !state.victory() || collected.containsKey(state.root().getUniqueId())) return;
        Map<UUID, Long> claims = contributions.remove(state.root().getUniqueId());
        if (claims == null) return;
        collected.put(state.root().getUniqueId(), System.currentTimeMillis() + 300_000);
        for (var claim : claims.entrySet()) {
            Player p = Bukkit.getPlayer(claim.getKey());
            if (p == null || !p.isOnline() || p.getWorld() != state.root().getWorld() || claim.getValue() < System.currentTimeMillis()) continue;
            try {
                Stored s = capture(state.root()); s.mob = "hydra"; s.slots = 100; s.name = "Hydra"; s.health = state.health(); s.damage = 28;
                s.style = vaultStyle(p).copy();
                storeCapture(p, s, state.root().getLocation());
            } catch (RuntimeException ex) { failure(p, "Hydra", "capture failed: " + ex.getMessage()); }
        }
    }

    static Player credit(Entity source) {
        if (source instanceof Player p) return p;
        if (source instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) return credit(shooter);
        if (source instanceof org.bukkit.entity.Tameable pet && pet.getOwnerUniqueId() != null) return Bukkit.getPlayer(pet.getOwnerUniqueId());
        if (source == null || isShadow(source)) return null;
        String owner = source.getPersistentDataContainer().get(MobModule.OWNER, PersistentDataType.STRING);
        try { return owner == null ? null : Bukkit.getPlayer(UUID.fromString(owner)); }
        catch (IllegalArgumentException ex) { return null; }
    }

    static boolean eligible(Player p, LivingEntity dead, double range) {
        return p != null && p.isOnline() && p.getWorld() == dead.getWorld()
                && Shadowblade.ID.equals(MythicModule.mythicId(p.getInventory().getItemInMainHand()))
                && p.getLocation().distanceSquared(dead.getLocation()) <= range * range;
    }

    /** Failures are batched per player and tick: summon-all used to print one red line per shadow (owner 2026-11-05). */
    private final java.util.Map<java.util.UUID, Long> releaseArmed = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, String> releaseToken = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, java.util.LinkedHashMap<String, int[]>> failBatch = new java.util.HashMap<>();
    private final java.util.Map<java.util.UUID, String> failOnly = new java.util.HashMap<>();

    private void failure(Player p, String type, String why) {
        String reason = why.startsWith("recovering for ") ? "recovering" : why;
        int secs = 0;
        if (reason.equals("recovering")) try { secs = Integer.parseInt(why.replaceAll("[^0-9]", "")); } catch (NumberFormatException ignored) {}
        java.util.UUID id = p.getUniqueId();
        var batch = failBatch.get(id);
        if (batch == null) {
            batch = new java.util.LinkedHashMap<>();
            failBatch.put(id, batch);
            failOnly.put(id, "Shadow " + type + ": " + why);
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.ShadowArmy").runTask(Eventyr.get(), () -> flushFailures(p));
        }
        int[] v = batch.computeIfAbsent(reason, k -> new int[2]);
        v[0]++; v[1] = Math.max(v[1], secs);
    }

    private void flushFailures(Player p) {
        var batch = failBatch.remove(p.getUniqueId());
        String only = failOnly.remove(p.getUniqueId());
        if (batch == null || !p.isOnline()) return;
        int total = batch.values().stream().mapToInt(v -> v[0]).sum();
        if (total == 1) { p.sendMessage(Component.text(only, NamedTextColor.RED)); return; }
        StringBuilder line = new StringBuilder("Shadows: ");
        boolean first = true;
        for (var e : batch.entrySet()) {
            if (!first) line.append(" · ");
            first = false;
            int n = e.getValue()[0];
            if (e.getKey().equals("recovering")) line.append(n).append(" recovering (up to ").append(e.getValue()[1]).append("s)");
            else line.append(n).append(" ").append(e.getKey());
        }
        p.sendMessage(Component.text(line.toString(), NamedTextColor.GRAY));
    }

    private void take(Player p, LivingEntity dead, double health, double damage) {
        try {
            Stored s = capture(dead);
            if (health > 0) { s.health = health; s.damage = damage; s.slots = 100; }
            s.style = vaultStyle(p).copy();
            storeCapture(p, s, dead.getLocation());
        } catch (RuntimeException ex) { failure(p, dead.getType().name(), "capture failed: " + ex.getClass().getSimpleName() + " (" + ex.getMessage() + ")"); }
    }
    private void storeCapture(Player p, Stored s, Location at) {
            if (!hasStorage(storedSlots(p), s.slots)) {
                leave(s, at, p);
                int next = nextVault(p, s.slots);
                failure(p, s.name, "vault full; " + (next >= 0 ? "select " + vaults(p).names.get(next) + " with /shadows vault select " + vaults(p).names.get(next) : "open Q > Release mode to free space") + "; then use /shadows capture nearby within 60 seconds");
                if (next >= 0) p.sendMessage(Component.text("[Select " + vaults(p).names.get(next) + "]", NamedTextColor.GOLD)
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/shadows vault select " + vaults(p).names.get(next))));
                return;
            }
            army(p).add(s);
            try { save(); } catch (RuntimeException ex) { army(p).remove(s); throw ex; }
            ShadowSoldier.arise(new Cine.Cast(p, false), at);
            dk.ondskabensherre.eventyr.trophy.Records.shadow(p, s.name);
            tell(p,"Captured " + s.name + " into " + vaultName(p) + " (" + storedSlots(p) + "/200). F: summon all; Q: menu.");
    }

    private int nextVault(Player p, int cost) {
        Vaults v = vaults(p);
        for (int offset = 1; offset < v.names.size(); offset++) {
            int index = (v.selected + offset) % v.names.size();
            int used = armies.getOrDefault(p.getUniqueId(), List.of()).stream().filter(s -> s.vault == index).mapToInt(s -> s.slots).sum();
            if (hasStorage(used, cost)) return index;
        }
        return -1;
    }

    private void leave(Stored s, Location at, Player owner) {
        while (remnants.size() >= 24) remnants.remove(remnants.keySet().iterator().next());
        remnants.put(UUID.randomUUID(), new Remnant(s, at.clone(), Bukkit.getCurrentTick() + 1200L, owner.getUniqueId()));
    }

    boolean arise(Player p) {
        Remnant nearest = null; UUID key = null;
        for (var entry : remnants.entrySet()) {
            Remnant r = entry.getValue();
            if (!r.owner.equals(p.getUniqueId())) continue;
            if (r.until <= Bukkit.getCurrentTick() || r.at.getWorld() != p.getWorld() || r.at.distanceSquared(p.getLocation()) > ShadowConfig.get("arise_range") * ShadowConfig.get("arise_range")) continue;
            if (nearest == null || r.at.distanceSquared(p.getLocation()) < nearest.at.distanceSquared(p.getLocation())) { nearest = r; key = entry.getKey(); }
        }
        if (nearest == null) { tell(p,"No lingering shadow within 12 blocks. Kills capture automatically; select a free vault to recover a full-vault remnant."); return false; }
        if (!hasStorage(storedSlots(p), nearest.shadow.slots)) {
            p.sendMessage(Component.text("Army storage is full: " + storedSlots(p) + "/200 slots.", NamedTextColor.RED)); return false;
        }
        List<Stored> army = army(p);
        army.add(nearest.shadow);
        try { save(); } catch (RuntimeException ex) { army.remove(nearest.shadow); failure(p, nearest.shadow.name, "could not save extraction; retry before the remnant expires"); return false; }
        remnants.remove(key);
        dk.ondskabensherre.eventyr.trophy.Records.shadow(p, nearest.shadow.name);
        tell(p,"Captured " + nearest.shadow.name + " into " + vaultName(p) + " (" + storedSlots(p) + "/200).");
        MFx.fx(Particle.LARGE_SMOKE, nearest.at.clone().add(0, 1, 0), 30, 0.6, 0.04);
        MFx.fx(Particle.SOUL_FIRE_FLAME, nearest.at.clone().add(0, 0.5, 0), 18, 0.4, 0.03);
        MFx.sound(nearest.at, Sound.ENTITY_WARDEN_EMERGE, 2, 0.5f);
        Cine.Cast extraction = new Cine.Cast(p, false);
        MythicVisuals.cue(extraction, nearest.at, 4, 18, MythicVisuals.Theme.MONARCH);
        ShadowSoldier.arise(extraction, nearest.at);
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text("ARISE", NamedTextColor.DARK_PURPLE), Component.text(nearest.shadow.name, NamedTextColor.LIGHT_PURPLE)));
        return true;
    }

    private boolean active(Player p, Stored s) {
        return field.values().stream().anyMatch(soldier -> soldier.owner.equals(p) && soldier.stored.key.equals(s.key));
    }

    private void summon(Player p, Stored s, boolean extra) { summon(p, s, extra, null); }
    private void summon(Player p, Stored s, boolean extra, ShadowStyle squadStyle) {
        if (MythicModule.duelSpectator(p) || DuelArena.owns(p.getLocation()) && MythicModule.armyMatch(p) == null) { failure(p, s.name, "only active duel fighters may summon here"); return; }
        if (!bladeOwner(p) || MythicControl.disabled(p)) { failure(p, s.name, "you must own the Shadowblade and be able to use abilities"); return; }
        if (!extra && s.vault != vaults(p).selected) { failure(p, s.name, "select this shadow's vault first"); return; }
        if (!extra && s.readyAt > System.currentTimeMillis()) { failure(p, s.name, "recovering for " + ((s.readyAt - System.currentTimeMillis() + 999) / 1000) + "s"); return; }
        if (!extra && active(p, s)) { failure(p, s.name, "already summoned"); return; }
        if (fieldSlots(p) + s.slots > fieldLimit()) { failure(p, s.name, "field limit is " + fieldLimit() + " slots; dismiss some shadows first"); return; }
        // Owner 2026-11-05 "stuck circle from spawn": 80 shadows spawned inside a 2-block ring and jammed. Spread them
        // on a golden-angle spiral that grows with the field size, on the ground.
        int nth = field.size(); double spread = 2.5 + 0.9 * Math.sqrt(nth), ga = nth * 2.39996;
        Location at = p.getLocation().add(Math.cos(ga) * spread, 0, Math.sin(ga) * spread);
        if (!allowedPosition(p, at) || !at.isChunkLoaded()) at = p.getLocation().add(Math.cos(ga) * 2, 0, Math.sin(ga) * 2);
        else if (!flying(p)) { Location g = Cine.groundUnder(at); if (g != null && Math.abs(g.getY() - p.getLocation().getY()) < 6) at = g; }
        if (!at.isChunkLoaded()) { failure(p, s.name, "summon position is in an unloaded chunk; move a few blocks and retry"); return; }
        at = Cine.groundUnder(at);
        if (DuelArena.owns(at) && !DuelArena.contains(at, false)) at = p.getLocation();
        if (!allowedPosition(p, at) || !at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) {
            at = p.getLocation();
            if (!allowedPosition(p, at) || !at.getBlock().isPassable() || !at.clone().add(0, 1, 0).getBlock().isPassable()) { failure(p, s.name, "no clear summon position nearby"); return; }
        }
        Entity raw;
        try { raw = s.snapshot == null ? p.getWorld().createEntity(at, EntityType.valueOf(s.type).getEntityClass())
                : Bukkit.getUnsafe().deserializeEntity(Base64.getDecoder().decode(s.snapshot), p.getWorld(), false, false); }
        catch (RuntimeException ex) { failure(p, s.name, "cannot restore creature: " + ex.getMessage()); return; }
        if (!(raw instanceof LivingEntity e)) { if (raw != null) raw.remove(); failure(p, s.name, "snapshot is not a living creature"); return; }
        try {
        var pdc = e.getPersistentDataContainer();
        boolean capturedElite = s.elite || pdc.has(MobModule.ELITE);
        // Never re-adopt a shadow as an enemy/boss, count it as a corpse, or let copied loot tables pay out.
        for (NamespacedKey k : java.util.Set.copyOf(pdc.getKeys())) pdc.remove(k);
        for (String tag : java.util.Set.copyOf(e.getScoreboardTags())) e.removeScoreboardTag(tag);
        pdc.set(SHADOW, PersistentDataType.STRING, p.getUniqueId().toString());
        if (capturedElite) pdc.set(MobModule.ELITE,PersistentDataType.BYTE,(byte)1);
        pdc.set(MobModule.OWNER, PersistentDataType.STRING, p.getUniqueId().toString());
        pdc.set(MobModule.SUMMONED, PersistentDataType.BYTE, (byte) 1);
        e.setPersistent(false); e.setInvulnerable(false); e.setAI(true); e.setGravity(true); e.setSilent(true);
        e.setInvisible(false); e.setCollidable(false); e.setCanPickupItems(false); e.setKiller(null);
        e.setFireTicks(0); e.setFallDistance(0);
        if (e instanceof org.bukkit.entity.Tameable pet) pet.setOwner(p);
        for (var effect : e.getActivePotionEffects()) e.removePotionEffect(effect.getType());
        MobModule.base(e, Attribute.MAX_HEALTH, Math.max(1, Math.min(1024, ShadowConfig.get("health_mult") * s.health * strength())));
        e.setHealth(Cine.maxHp(e));
        MobModule.base(e, Attribute.ATTACK_DAMAGE, s.damage);
        double speedMult = ShadowConfig.get("speed_mult");
        if (speedMult != 1.0 && e.getAttribute(Attribute.MOVEMENT_SPEED) != null)
            MobModule.base(e, Attribute.MOVEMENT_SPEED, e.getAttribute(Attribute.MOVEMENT_SPEED).getDefaultValue() * speedMult);
        if (e instanceof Mob mob) { mob.setRemoveWhenFarAway(false); mob.setTarget(null); }
        if (e.getEquipment() != null) for (var slot : new org.bukkit.inventory.EquipmentSlot[]{org.bukkit.inventory.EquipmentSlot.HAND, org.bukkit.inventory.EquipmentSlot.OFF_HAND,
                org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST, org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET}) e.getEquipment().setDropChance(slot, 0);
        ShadowStyle style = squadStyle != null ? squadStyle.copy() : s.style != null ? s.style.copy() : vaultStyle(p).copy();
        if (style != null) { style.apply(e); ShadowStyle.summon(e,style.cinematic); }
        e.customName(Component.text("Shadow \u00b7 " + (style != null && style.name != null ? style.name : s.name), NamedTextColor.DARK_PURPLE));
        if (!e.spawnAt(at, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM)) { e.remove(); failure(p, s.name, "creature spawn was denied here"); return; }
        Soldier soldier = new Soldier(p, s, e, extra);
        soldier.style = style; soldier.anchor = at.clone();
        field.put(e.getUniqueId(), soldier);
        try {
            Cine.Cast summon = new Cine.Cast(p, false);
            soldier.visual = new ShadowSoldier(summon, e, s.slots > 1);
            if (s.crest) soldier.crest = new CombatFx.Crest(e, 0x713CA8);
            if (style == null || style.cinematic) {
                MythicVisuals.cue(summon, at, 1.4, 8, MythicVisuals.Theme.MONARCH);
                MythicVisuals.aftermath(summon, at, 1.5, 22, MythicVisuals.Theme.MONARCH, 0);
            }
            if (s.worldBoss != null) soldier.attacks = dk.ondskabensherre.eventyr.worldboss.ShadowBoss.attach(e, p, s.worldBoss, s.worldBossData);
            if (s.worldBoss != null && soldier.attacks == null) throw new IllegalStateException("world boss definition is unavailable");
            if (s.worldBoss == null) {
                if (s.bossData == null && s.slots >= 50 && s.mob != null) {
                    for (var def : Eventyr.get().content().parse("bosses", dk.ondskabensherre.eventyr.boss.BossDef.class)) if (s.mob.equals(def.id)) s.bossData = JSON.toJson(def);
                }
                if (s.bossData != null) soldier.structure = new dk.ondskabensherre.eventyr.boss.ShadowStructure(e, p, s.bossData);
                else if (dk.ondskabensherre.eventyr.rig.RigModule.exists(s.mob)) soldier.rig = dk.ondskabensherre.eventyr.rig.RigModule.get().spawn(s.mob, e);
                var directors = dk.ondskabensherre.eventyr.boss2.Boss2Module.get();
                if (directors != null) directors.attachShadow(e, p, s.mob);
                if ("hydra".equals(s.mob)) soldier.hydra = new ShadowHydraSoldier(p, e);
            }
            if (s.slots >= 50 && !extra) {
                long before = s.readyAt; s.readyAt = System.currentTimeMillis() + 300_000;
                try { save(); } catch (RuntimeException ex) { s.readyAt = before; throw ex; }
            }
        } catch (RuntimeException failure) {
            dismiss(soldier, false);
            failure(p, s.name, "could not attach original body/moves: " + failure.getMessage());
        }
        if (style == null || style.cinematic) MFx.fx(Particle.LARGE_SMOKE, at.clone().add(0, 0.6, 0), 12, 0.3, 0.03);
        } catch (RuntimeException ex) {
            Soldier created = field.get(e.getUniqueId());
            if (created != null) dismiss(created, false); else e.remove();
            failure(p, s.name, "restore failed: " + ex.getClass().getSimpleName() + " (" + ex.getMessage() + ")");
        }
    }

    private void dismiss(Soldier s, boolean fallen) {
        if (!field.containsKey(s.entity.getUniqueId())) return;
        for (Soldier child : List.copyOf(field.values())) if (child.parent == s) dismiss(child, false);
        dk.ondskabensherre.eventyr.ability.lib.LibraryAbilities.cancelShadow(s.entity);
        for (Entity part : s.entity.getWorld().getEntities()) if (part != s.entity && soldier(part) == s) { Glow.clear(part); part.remove(); }
        field.remove(s.entity.getUniqueId());
        if (s.visual != null) s.visual.close();
        if (s.crest != null) s.crest.close();
        if (fallen && !s.extra) {
            s.stored.readyAt = Math.max(s.stored.readyAt, System.currentTimeMillis() + 60_000);
            try { save(); } catch (RuntimeException ex) { recoveryDirty = true; failure(s.owner, s.stored.name, "could not save recovery; journal write will retry"); }
        }
        if (s.attacks != null) s.attacks.close();
        if (s.structure != null) s.structure.close();
        if (s.rig != null) s.rig.remove();
        if (s.hydra != null) s.hydra.close();
        var directors = dk.ondskabensherre.eventyr.boss2.Boss2Module.get();
        if (directors != null) directors.releaseShadow(s.entity);
        Glow.clear(s.entity); s.entity.remove();
    }

    void quit(Player p) {
        for (Soldier s : List.copyOf(field.values())) if (s.owner.equals(p)) dismiss(s, false);
        for (DeathCast d : List.copyOf(deathCasts.values())) if (d.soldier.owner.equals(p)) {
            dk.ondskabensherre.eventyr.ability.lib.LibraryAbilities.cancelShadow(d.soldier.entity);
            deathCasts.remove(d.soldier.entity.getUniqueId());
        }
        domains.remove(p.getUniqueId()); volleys.remove(p.getUniqueId()); threats.remove(p.getUniqueId());
    }

    void summonAll(Player p,boolean favourites) {
        int before=fieldCount(p);
        for(Stored st:List.copyOf(army(p))) if((!favourites||st.favourite)&&!active(p,st)&&st.readyAt<=System.currentTimeMillis())summon(p,st,false);
        tell(p,"Summoned "+(fieldCount(p)-before)+" shadows from "+vaultName(p)+"; field "+fieldCount(p)+".");
    }
    boolean recall(Player p) {int n=fieldCount(p);quit(p);tell(p,"Recalled "+n+" shadows; captures kept in "+vaultName(p)+".");return true;}
    void help(Player p) {
        tell(p,"Monarch: kills capture enemies. Right-click: arise (capture a lingering shadow). Sneak+right or Q: army menu. F: shadow form, F again: drop out. Sneak+F: ultimate.");
        tell(p,"Menu: left / Shift-left summon; right / Shift-right dismiss. Ctrl+Q twice releases. Release mode > Review > Confirm deletes captures.");
        tell(p,"/shadows summon all | /shadows dismiss | /shadows vault list");
        tell(p,"/shadows capture: recover a nearby remnant after selecting a free vault.");
        tell(p,"/shadows squad save|load <1-3> | /shadows info | /shadows undo | Settings for advanced options. /shadows travel: Shadow Travel. /shadows damage: view your damage multiplier.");
    }

    void order(Player p) {
        LivingEntity target = Targets.looking(p, 36);
        if (target == null) { tell(p, "Look at an enemy within 36 blocks to order an attack, or use /shadows summon all."); return; }
        for (Soldier s : field.values()) if (s.owner.equals(p) && s.entity instanceof Mob mob) {
            ordering = true; try { mob.setTarget(target); } finally { ordering = false; }
        }
        MythicVisuals.contact(new Cine.Cast(p, false), MFx.center(target), 2, MythicVisuals.Theme.MONARCH, true);
        p.sendMessage(Component.text("Army: attack " + target.getName() + ".", NamedTextColor.LIGHT_PURPLE));
    }

    void domain(Player p, Cine.Cast cast) {
        domains.put(p.getUniqueId(), new Domain(cast, Bukkit.getCurrentTick() + 300L));
        for (Stored s : List.copyOf(army(p))) summon(p, s, false);
        // Domain's extra wave is temporary, costs field slots too, and never creates stored duplicates.
        for (int i = 0; i < 5; i++) {
            Stored extra = new Stored(); extra.name = "Domain Knight"; extra.type = "WITHER_SKELETON";
            extra.slots = 1; extra.health = 50; extra.damage = 18;
            summon(p, extra, true);
        }
    }

    /** Adopt the existing spawn; never serialize/respawn it or put it in a vault. */
    public boolean minion(LivingEntity source, LivingEntity entity) {
        if (field.containsKey(entity.getUniqueId())) return true;
        Soldier parent = soldier(source);
        if (parent != null && parent.parent != null) parent = parent.parent;
        if (parent == null || !field.containsKey(parent.entity.getUniqueId()) || !entity.isValid()
                || !allowedPosition(parent.owner, entity.getLocation())) { entity.remove(); return false; }
        Soldier boss = parent;
        if (field.values().stream().filter(s -> s.parent == boss && s.entity.isValid() && !s.entity.isDead()).count() >= 6) { entity.remove(); return false; }
        if (field.containsKey(entity.getUniqueId())) return true;
        Stored stored = new Stored(); stored.name = entity.getName(); stored.type = entity.getType().name(); stored.slots = 0;
        stored.health = Cine.maxHp(entity); stored.damage = entity.getAttribute(Attribute.ATTACK_DAMAGE) == null ? 4 : entity.getAttribute(Attribute.ATTACK_DAMAGE).getValue();
        stored.mob = entity.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        stored.damageMultiplier = parent.stored.damageMultiplier;
        var pdc = entity.getPersistentDataContainer();
        pdc.set(SHADOW, PersistentDataType.STRING, parent.owner.getUniqueId().toString());
        pdc.set(MobModule.OWNER, PersistentDataType.STRING, parent.owner.getUniqueId().toString());
        pdc.set(MobModule.SUMMONED, PersistentDataType.BYTE, (byte) 1);
        pdc.set(dk.ondskabensherre.eventyr.boss.BossModule.MINION,PersistentDataType.STRING,parent.entity.getUniqueId().toString());
        entity.setPersistent(false); entity.setCanPickupItems(false); entity.setCollidable(false); entity.setSilent(true);
        if (entity.getEquipment() != null) for (var slot : org.bukkit.inventory.EquipmentSlot.values()) if (slot.isArmor() || slot == org.bukkit.inventory.EquipmentSlot.HAND || slot == org.bukkit.inventory.EquipmentSlot.OFF_HAND) entity.getEquipment().setDropChance(slot, 0);
        if (entity instanceof org.bukkit.entity.Tameable pet) pet.setOwner(parent.owner);
        Soldier child = new Soldier(parent.owner, stored, entity, true); child.parent = parent; child.until = parent.until;
        child.style = parent.style == null ? new ShadowStyle() : parent.style.copy(); child.style.apply(entity); child.anchor = entity.getLocation();
        MobModule.base(entity, Attribute.MAX_HEALTH, Math.max(1, Math.min(1024, ShadowConfig.get("health_mult") * stored.health * strength()))); entity.setHealth(Cine.maxHp(entity));
        field.put(entity.getUniqueId(), child);
        var rigs = dk.ondskabensherre.eventyr.rig.RigModule.get();
        if (rigs != null) child.rig = rigs.of(entity);
        boolean hidden = entity.isInvisible();
        child.visual = new ShadowSoldier(new Cine.Cast(parent.owner, false), entity, false);
        entity.setInvisible(hidden);
        if (entity instanceof Mob mob) { ordering = true; try { mob.setTarget(parent.orderedTarget); } finally { ordering = false; } }
        return true;
    }

    // Compatibility for older callers: infer the explicit summoner, never an arbitrary nearby boss.
    public void minion(Player owner, LivingEntity entity) {
        String id = entity.getPersistentDataContainer().get(Keys.key("lib_summoner"), PersistentDataType.STRING);
        Entity source = null;
        try { if (id != null) source = Bukkit.getEntity(UUID.fromString(id)); } catch (IllegalArgumentException ignored) {}
        if (source instanceof LivingEntity root && owner.equals(owner(root))) minion(root, entity); else entity.remove();
    }

    void tick(long now) {
        if (recoveryDirty && now % 100 == 0) try { save(); recoveryDirty = false; } catch (RuntimeException ignored) { /* Keep retrying without flooding the owner's chat. */ }
        for (UUID id : List.copyOf(hydras.keySet())) {
            var state = dk.ondskabensherre.eventyr.end.ShadowHydraAccess.state(id, null);
            if (state == null) hydras.remove(id);
            else if (state.victory()) { collectHydra(state); hydras.remove(id); }
        }
        contributions.values().forEach(m -> m.values().removeIf(until -> until < System.currentTimeMillis()));
        contributions.values().removeIf(Map::isEmpty);
        collected.values().removeIf(until -> until < System.currentTimeMillis());
        deathCasts.values().removeIf(d -> d.until <= now || !d.soldier.owner.isOnline() || d.soldier.owner.isDead() || d.soldier.owner.getWorld() != d.soldier.entity.getWorld());
        remnants.values().removeIf(r -> r.until <= now);
        if (now % 6 == 0) for (Remnant r : remnants.values()) { MFx.fx(Particle.SMOKE, r.at.clone().add(0, 0.4, 0), 3, 0.25, 0.01); MFx.dust(r.at.clone().add(0, 0.2, 0), 0xAD52FF, 0.8f, 2, 0.2); }
        domains.values().removeIf(d -> d.until <= now);
        for (Soldier s : List.copyOf(field.values())) {
            if (s.parent != null && !field.containsKey(s.parent.entity.getUniqueId())) { dismiss(s, false); continue; }
            if (!s.owner.isOnline() || s.owner.isDead() || s.owner.getWorld() != s.entity.getWorld()) { dismiss(s, false); continue; }
            if (s.duel != null && !MythicModule.armyInside(s.owner, s.duel, s.entity.getLocation())) { dismiss(s, false); continue; }
            if (s.duel == null && DuelArena.owns(s.entity.getLocation())) { dismiss(s, false); continue; }
            if (!s.entity.isValid() || s.entity.isDead()) { dismiss(s, true); continue; }
            if (s.parent != null && s.parent.style != null) { s.style=s.parent.style.copy(); s.style.apply(s.entity); }
            if (s.visual != null) s.visual.tick(now, s.born);
            if (s.crest != null) s.crest.tick(now);
            if (now >= s.until || !MythicModule.owns(s.owner, Shadowblade.ID)) { dismiss(s, false); continue; }
            boolean empowered = domains.containsKey(s.owner.getUniqueId());
            if (empowered != s.empowered) {
                double fraction = s.entity.getHealth() / Cine.maxHp(s.entity);
                MobModule.base(s.entity, Attribute.MAX_HEALTH, Math.max(1, Math.min(1024, ShadowConfig.get("health_mult") * s.stored.health * (empowered ? 1 : strength()))));
                s.entity.setHealth(Math.max(0.1, Cine.maxHp(s.entity) * fraction)); s.empowered = empowered;
            }
            if (MythicControl.disabled(s.entity)) continue;
            boolean fighting = s.style == null || customOrder(s,now);
            ShadowStyle.combat(s.entity,fighting);
            if (!fighting) {
                if (s.hydra != null) s.hydra.idle();
                if (s.attacks != null) s.attacks.idle();
                if (s.structure != null) s.structure.idle();
                continue;
            }
            if (s.hydra != null) { s.hydra.fight(); continue; }
            if (s.attacks != null) { s.attacks.tick(); continue; }
            if (!(s.entity instanceof Mob mob)) { if (s.structure != null) s.structure.tick(); continue; }
            LivingEntity target = mob.getTarget();
            if (target == null || !Targets.canHit(s.owner, target)) {
                List<LivingEntity> targets = Targets.near(s.owner, s.entity.getLocation(), ShadowConfig.get("aggro_range"));
                target = targets.isEmpty() ? null : targets.getFirst(); mob.setTarget(target);
            }
            if (target == null) {
                if (s.entity.getLocation().distanceSquared(s.owner.getLocation()) > ShadowConfig.get("follow_distance") * ShadowConfig.get("follow_distance")) mob.getPathfinder().moveTo(s.owner, ShadowConfig.get("follow_speed"));
                continue;
            }
            if (s.structure != null) { s.structure.tick(); continue; }
            if (now % 10 != 0) continue;
            if (now < s.nextAttack || s.stored.attacks.isEmpty()) continue;
            s.nextAttack = now + ShadowConfig.getInt("attack_delay_ticks") + java.util.concurrent.ThreadLocalRandom.current().nextInt(41);
            List<MobAbility> options = new ArrayList<>(s.stored.attacks);
            java.util.Collections.shuffle(options);
            for (MobAbility a : options) {
                if (a.id == null || a.id.equals("explode_on_death")
                        || target.getLocation().distanceSquared(s.entity.getLocation()) > a.range * a.range
                        || java.util.concurrent.ThreadLocalRandom.current().nextDouble() >= a.chance * ShadowConfig.get("ability_chance_mult")) continue;
                MobModule.face(s.entity, target.getEyeLocation());
                AbilityModule am = AbilityModule.get();
                if (am == null || am.cooldownLeft(s.entity, "_:" + a.id) > 0) continue;
                if (MobModule.shadowCast(s.rig, s.entity, a, target)) break;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim)) {
            Soldier target = soldier(e.getEntity());
            if (target != null && target.entity != e.getEntity()) { e.setCancelled(true); target.entity.damage(e.getDamage(), e.getDamageSource()); }
            return;
        }
        Entity source = e.getDamageSource().getCausingEntity();
        if (source instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) source = shooter;
        Soldier s = soldier(source);
        if (!dispatching && s == null && shadowSource(e)) { e.setCancelled(true); return; }
        if (!dispatching && s != null) {
            e.setCancelled(true);
            if (s.style != null && (s.style.behaviour == ShadowStyle.Behaviour.FOLLOW || s.style.behaviour == ShadowStyle.Behaviour.HOLD_POSITION)) return;
            if (!Targets.canHit(s.owner, victim) || MythicLocks.locked(s.owner) || MythicControl.frozen(s.owner) || !MythicModule.owns(s.owner, Shadowblade.ID)) return;
            combatUntil.put(s.owner.getUniqueId(), System.currentTimeMillis() + 10_000);
            Domain domain = domains.get(s.owner.getUniqueId());
            long now = Bukkit.getCurrentTick();
            UUID owner = s.owner.getUniqueId();
            ArmyCast volley = volleys.get(owner);
            if (volley == null || now - volley.tick >= 20) {
                volley = new ArmyCast(now, new Cine.Cast(s.owner, false), new CastBudget());
                volleys.put(owner, volley);
            }
            Cine.Cast cast = domain == null ? volley.cast : domain.cast;
            double power = Power.of(Shadowblade.ID) * damageScale(s.owner);
            double amount = volley.damage.take(victim.getUniqueId(), (domain == null ? 14 : 24) * power,
                    e.getDamage() * s.stored.damageMultiplier * (domain == null ? strength() : 1) * power);
            dispatching = true;
            try { cast.hitFrom(s.entity, victim, amount); }
            finally { dispatching = false; }
            if (amount > 0 && now % 4 == 0) MythicVisuals.contact(cast, MFx.center(victim), 0.7, MythicVisuals.Theme.MONARCH, false);
            return;
        }
        Soldier target = soldier(victim);
        if (target != null) {
            if (e.getCause() == EntityDamageEvent.DamageCause.DROWNING || e.getCause() == EntityDamageEvent.DamageCause.DRYOUT) { e.setCancelled(true); return; }
            if (source instanceof Player player && !Targets.canHit(player, victim)) { e.setCancelled(true); return; }
            if (target.hydra != null) target.hydra.hurt(e);
            if (target.entity != victim) {
                e.setCancelled(true); target.entity.damage(e.getDamage(), e.getDamageSource()); return;
            }
            if (target.attacks != null && target.attacks.defend(e)) return;
            double virtual = target.stored.health * (target.empowered ? 1 : strength());
            if (virtual > 1024) e.setDamage(e.getDamage() * 1024 / virtual);
            if (target.attacks != null) target.attacks.hurt(e.getFinalDamage() / Math.max(1, Cine.maxHp(victim)));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void killedByShadow(EntityDamageEvent e) {
        if (e.getEntity() instanceof LivingEntity le && e.getFinalDamage() >= le.getHealth() + le.getAbsorptionAmount() && shadowSource(e)) {
            le.getPersistentDataContainer().set(SHADOW_KILL, PersistentDataType.BYTE, (byte) 1);
            MFx.later(1, () -> { if (le.isValid() && !le.isDead()) le.getPersistentDataContainer().remove(SHADOW_KILL); });
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void drops(EntityDeathEvent e) {
        if (noRewards(e.getEntity())) {
            if (!(e.getEntity() instanceof Player)) { e.getDrops().clear(); e.setDroppedExp(0); }
            e.getEntity().setKiller(null);
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void target(EntityTargetLivingEntityEvent e) {
        Soldier s = soldier(e.getEntity());
        if (s != null && e.getTarget() != null && (!Targets.canHit(s.owner, e.getTarget()) || s.style != null && !ordering)) e.setCancelled(true);
    }
    @EventHandler public void split(SlimeSplitEvent e) { if (isShadow(e.getEntity())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void teleport(org.bukkit.event.entity.EntityTeleportEvent e) {
        Soldier soldier = soldier(e.getEntity());
        if (soldier != null && soldier.duel != null && !MythicModule.armyInside(soldier.owner, soldier.duel, e.getTo())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void boundary(io.papermc.paper.event.entity.EntityMoveEvent e) {
        Soldier s = soldier(e.getEntity());
        if (s != null && !allowedPosition(s.owner, e.getTo())) { e.setCancelled(true); e.getEntity().setVelocity(new org.bukkit.util.Vector()); }
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void explode(org.bukkit.event.entity.EntityExplodeEvent e) { if (isShadow(e.getEntity())) e.blockList().clear(); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void changeBlock(org.bukkit.event.entity.EntityChangeBlockEvent e) { if (isShadow(e.getEntity())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void transform(org.bukkit.event.entity.EntityTransformEvent e) { if (isShadow(e.getEntity())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(org.bukkit.event.player.PlayerInteractEntityEvent e) { if (isShadow(e.getRightClicked())) e.setCancelled(true); }
    @EventHandler public void load(EntitiesLoadEvent e) { for (Entity x : e.getEntities()) if (isShadow(x) && !field.containsKey(x.getUniqueId())) { Glow.clear(x); x.remove(); } }
    @EventHandler public void unload(EntitiesUnloadEvent e) { for (Entity x : e.getEntities()) { Soldier s = field.get(x.getUniqueId()); if (s != null) dismiss(s, false); } }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void spawn(org.bukkit.event.entity.CreatureSpawnEvent e) {
        String summoner = e.getEntity().getPersistentDataContainer().get(Keys.key("lib_summoner"), PersistentDataType.STRING);
        if (summoner == null && e.getEntity() instanceof org.bukkit.entity.Vex vex) {
            LivingEntity caster=vex.getOwner();
            if (caster != null && isShadow(caster)) {
                link(vex,caster);
                MFx.later(1,()-> { if(vex.isValid()) minion(caster,vex); });
            }
            return;
        }
        if (summoner == null) return;
        Soldier parent;
        try { parent = field.get(UUID.fromString(summoner)); } catch (IllegalArgumentException ex) { return; }
        if (parent != null) {
            // Mark before native AI/death callbacks can run. Adoption waits until Paper has added the spawn.
            link(e.getEntity(), parent.entity);
            MFx.later(1, () -> { if (e.getEntity().isValid()) minion(parent.entity,e.getEntity()); });
        }
    }

    private enum Sort { STRENGTH, SLOTS, TYPE, NEWEST }
    private enum Filter { ALL, NORMAL, ELITE, BOSS, SUMMONED }
    private enum Screen { ARMY, RELEASE, SQUADS, FILTER, HELP }
    private static final class Menu implements InventoryHolder {
        final UUID owner;
        final Map<Integer, List<Stored>> groups = new HashMap<>();
        Inventory inv;
        int page;
        Sort sort = Sort.STRENGTH;
        Filter filter = Filter.ALL;
        String detail;
        String selectedType, selectedName;
        List<Stored> confirm;
        boolean releaseMode;
        Screen screen = Screen.ARMY;
        int vault, vaultPage;
        int keep = 1;
        final java.util.Set<String> marked = new java.util.HashSet<>();
        Menu(Player p, int page) { owner = p.getUniqueId(); this.page = Math.max(0, page); }
        @Override public Inventory getInventory() { return inv; }
    }

    void menu(Player p) { if (!bladeOwner(p)) { tell(p, "You must own the Shadowblade to manage its army."); return; } menu(p, 0); }
    private void menu(Player p, int page) {
        Menu m = new Menu(p, page); m.vault = vaults(p).selected; m.vaultPage = m.vault / 7; show(p, m);
    }
    private static ItemStack button(Material material, String title, String... lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(m -> {
            m.displayName(Component.text(title, NamedTextColor.LIGHT_PURPLE));
            m.lore(java.util.Arrays.stream(lore).map(t -> Component.text(t, NamedTextColor.GRAY)).toList());
        });
        return item;
    }
    static Material mobIcon(String type) {
        try { return Material.valueOf(type + "_SPAWN_EGG"); }
        catch (IllegalArgumentException ex) {
            return switch (type == null ? "" : type) {
                case "WITHER" -> Material.WITHER_SKELETON_SKULL;
                case "ENDER_DRAGON" -> Material.DRAGON_HEAD;
                case "IRON_GOLEM" -> Material.IRON_BLOCK;
                case "SNOW_GOLEM" -> Material.CARVED_PUMPKIN;
                default -> Material.SKELETON_SKULL;
            };
        }
    }
    private static String groupKey(Stored s) { return (s.style != null && s.style.name != null ? s.style.name : s.name) + ":" + s.type + ":" + s.mob + ":" + s.slots; }
    private List<List<String>> squads(Player p) {
        Vaults v = vaults(p);
        List<List<String>> list = v.selected == 0 ? squads.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>())
                : v.squads.computeIfAbsent(v.selected, k -> new ArrayList<>());
        while (list.size() < 3) list.add(new ArrayList<>());
        return list;
    }
    private void setSquads(Player p, List<List<String>> value) {
        Vaults v = vaults(p);
        if (v.selected == 0) squads.put(p.getUniqueId(), value); else v.squads.put(v.selected, value);
    }
    private String menuTitle(Player p, String page) {
        return vaults(p).names.get(vaults(p).selected) + " | " + storedSlots(p) + "/200 | Field "
                + fieldSlots(p) + " | " + modeName(vaultStyle(p).behaviour) + (page.isEmpty() ? "" : " | " + page);
    }
    private static String modeName(ShadowStyle.Behaviour mode) {
        return switch (mode) { case DEFEND_ME -> "Defend"; case HOLD_POSITION -> "Hold"; case FOLLOW -> "Follow"; case AGGRESSIVE -> "Aggressive"; };
    }
    private static String words(Enum<?> value) {
        String text = value.name().toLowerCase(java.util.Locale.ROOT).replace('_',' ');
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
    private static String filterName(Filter value) {
        return value == Filter.SUMMONED ? "In field" : value == Filter.BOSS ? "Bosses (incl. big bosses)" : words(value);
    }
    private static String tintName(ShadowStyle.Tint value) {
        return switch (value) { case VOID_VIOLET -> "Violet"; case ABYSS_BLACK -> "Abyss"; case BLOOD_RED -> "Blood"; case GHOST_BLUE -> "Ghost"; case GOLD_MONARCH -> "Gold"; };
    }
    private static String className(Stored s) {
        return s.slots >= 100 ? "Big boss" : s.slots >= 50 ? "Boss" : s.slots >= 5 ? "Elite" : "Normal";
    }
    private static Material classBorder(Stored s) {
        return s.slots >= 100 ? Material.RED_STAINED_GLASS_PANE : s.slots >= 50 ? Material.PURPLE_STAINED_GLASS_PANE
                : s.slots >= 5 ? Material.YELLOW_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE;
    }
    private void show(Player p, Menu m) {
        m.marked.removeIf(key -> army(p).stream().noneMatch(st -> st.key.equals(key)));
        m.groups.clear();
        String pageName = m.confirm != null ? "Confirm release" : m.screen == Screen.ARMY ? (m.detail == null ? "" : "Individuals")
                : m.screen == Screen.RELEASE ? "Release mode" : m.screen == Screen.FILTER ? "Sort / Filter" : m.screen == Screen.SQUADS ? "Squads" : "Help";
        m.inv = Bukkit.createInventory(m, 54, Component.text(menuTitle(p, pageName), NamedTextColor.DARK_PURPLE));
        m.inv.setItem(8, button(Material.WRITTEN_BOOK, "Help: army & /shadows", "Click: read controls and all army commands.", "Shift never changes a click. Ctrl+Q twice releases.", "Shadow damage x" + fmt(damageMult(p)) + " (+" + Math.round((damageBuff() - 1) * 100) + "% base buff)."));
        if (m.confirm != null) {
            m.inv.setItem(8,null);
            int cost = m.confirm.stream().mapToInt(st -> st.slots).sum();
            m.inv.setItem(22, button(Material.TNT, "Release " + m.confirm.size() + " shadows / " + cost + " slots?", "Stored captures and their squad links will be removed.", "Click Confirm to release; Undo is available for 60s."));
            m.inv.setItem(49, button(Material.RED_CONCRETE, "Confirm release: " + m.confirm.size(), "Click: release exactly these reviewed shadows.", "This dismisses their field copies too."));
            m.inv.setItem(45, button(Material.ARROW, "Back: cancel release", "Click: return without releasing anything."));
        } else if (m.screen == Screen.ARMY || m.screen == Screen.RELEASE) {
            if (m.screen == Screen.ARMY) {
                Vaults v = vaults(p);
                m.vaultPage = Math.max(0, Math.min(m.vaultPage, (v.names.size() - 1) / 7));
                for (int i = m.vaultPage * 7; i < Math.min(v.names.size(), (m.vaultPage + 1) * 7); i++) {
                    int index = i;
                    int used = armies.getOrDefault(p.getUniqueId(), List.of()).stream().filter(st -> st.vault == index).mapToInt(st -> st.slots).sum();
                    boolean selected = i == v.selected;
                    ItemStack tab = button(selected ? Material.ENDER_CHEST : Material.CHEST, v.names.get(i) + " | " + used + "/200" + (selected ? " [ACTIVE]" : ""),
                            selected ? "Selected vault; click to keep browsing." : "Click: select this vault and dismiss the current field.",
                            used > 200 ? "OVER CAPACITY: captures retained; release or move to free space." : "200 slots; switching needs 10s out of combat, then 3s cooldown.");
                    tab.editMeta(meta -> meta.setEnchantmentGlintOverride(selected));
                    m.inv.setItem(i % 7, tab);
                }
                if (v.names.size() > 7) m.inv.setItem(7, button(Material.MAP, "More vaults: " + (m.vaultPage + 1) + "/" + ((v.names.size() + 6) / 7), "Left-click: next vault tabs. Right-click: previous vault tabs."));
            } else {
                m.inv.setItem(0, button(Material.TNT, "Review marked: " + m.marked.size(), "Click: review marked shadows, then confirm release."));
                m.inv.setItem(1, button(Material.CLOCK, "Undo last release (60s)", "Click: restore captures and saved squad links.", "Needs room in the original vault; does not summon."));
                m.inv.setItem(2, button(Material.SHEARS, "Release normal mobs", "Click: review every normal in this vault.", "Elites and bosses are kept; confirmation follows."));
                m.inv.setItem(3, button(Material.COMPARATOR, "Keep " + m.keep + " per type", "Click: cycle 1 / 2 / 3 / 5 / 10.", "Duplicate release keeps favourites first."));
                m.inv.setItem(4, button(Material.FLINT_AND_STEEL, "Release duplicates", "Click: review extras beyond Keep " + m.keep + " per type.", "Applies to this whole vault; confirmation follows."));
                m.inv.setItem(5, button(Material.SKELETON_SKULL, "Release selected type", "Click: review all of " + (m.selectedName == null ? "a type (select a shadow first)." : m.selectedName + "."), "Includes other names of that type; confirmation follows."));
                m.inv.setItem(6, button(Material.RED_DYE, "Release every shadow", "Click: review the entire selected vault.", "Nothing is removed until you confirm."));
            }
            List<List<Stored>> rows = menuRows(p, m);
            m.page = Math.max(0, Math.min(m.page, Math.max(0, (rows.size() - 1) / 12)));
            for (int i = m.page * 12; i < Math.min(rows.size(), (m.page + 1) * 12); i++) {
                List<Stored> group = rows.get(i); Stored st = group.getFirst();
                int pos = i % 12, slot = 9 + (pos / 3) * 9 + (pos % 3) * 3;
                long fielded = group.stream().filter(t -> active(p,t)).count();
                long recovering = group.stream().filter(t -> !active(p,t) && t.readyAt > System.currentTimeMillis()).count();
                long ready = group.size() - fielded - recovering;
                long seconds = group.stream().filter(t -> !active(p,t)).mapToLong(t -> Math.max(0, (t.readyAt - System.currentTimeMillis() + 999) / 1000)).max().orElse(0);
                int slots = group.stream().mapToInt(t -> t.slots).sum();
                boolean marked = group.stream().allMatch(t -> m.marked.contains(t.key));
                String name = (marked ? "[MARKED] " : "") + (group.stream().allMatch(t -> t.favourite) ? "[Favourite] " : "") + label(st) + " x" + group.size();
                ItemStack icon = button(mobIcon(st.type), name,
                        className(st) + " | " + st.slots + " slots each / " + slots + " total",
                        "Strength: " + Math.round(st.damage) + " damage / " + Math.round(st.health) + " HP (75% outside Domain)",
                        "In field " + fielded + " | recovering " + recovering + " | ready " + ready + (seconds > 0 ? " (up to " + seconds + "s)" : ""),
                        m.releaseMode ? "Any click: mark or unmark this group." : "Left / Shift-left: summon this group. Right / Shift-right: dismiss.",
                        "Ctrl+Q twice: release. Q: " + (m.detail == null ? "individuals" : "groups") + ". Middle: favourite. F: settings.",
                        st.slots >= 50 ? "Boss: 30s field lifetime, 5m recovery." : "Fallen: 60s recovery.");
                icon.setAmount(Math.min(64,group.size()));
                m.inv.setItem(slot + 1, icon);
                for (int border : new int[]{slot, slot + 2}) m.inv.setItem(border, button(classBorder(st), className(st) + ": " + label(st),
                        m.releaseMode ? "Click: mark/unmark this group; Ctrl+Q twice: release." : "Left / Shift-left: summon. Right / Shift-right: dismiss. Ctrl+Q twice: release.", "Same controls as the spawn egg beside this border."));
                for (int cell = slot; cell <= slot + 2; cell++) m.groups.put(cell, group);
            }
            if (rows.isEmpty()) m.inv.setItem(22, button(Material.PAPER, "No shadows in this view", "Capture creatures with Shadowblade or change Sort / Filter.", "Click: open Sort / Filter."));
            if (m.screen == Screen.ARMY) {
                m.inv.setItem(45, button(Material.NETHER_STAR, "Summon", "Left-click: summon all ready shadows in this vault.", "Right-click: summon favourites; respects the 200-slot field cap."));
                m.inv.setItem(46, button(Material.BARRIER, "Dismiss all", "Click: dismiss your whole field; keep every capture."));
                m.inv.setItem(47, button(Material.WHITE_BANNER, "Squads", "Click: open your three saved squads."));
                m.inv.setItem(48, button(Material.TNT, "Release mode", "Click: open marking, release and Undo tools.", "Every release is reviewed and confirmed."));
                m.inv.setItem(49, button(Material.REPEATER, "Settings", "Click: change this vault's orders and appearance.", "Updates its shadows and defaults for future captures."));
                m.inv.setItem(50, button(Material.HOPPER, "Sort / Filter", "Click: choose sorting and visible shadow classes.", "Current: " + words(m.sort) + " / " + filterName(m.filter)));
            } else {
                m.inv.setItem(45, button(Material.ARROW, "Back to army", "Click: exit release mode; keep captures and marked selection."));
                m.inv.setItem(46, button(Material.TNT, "Review marked: " + m.marked.size(), "Click: review marked shadows before confirming release."));
                m.inv.setItem(47, button(Material.HOPPER, "Sort / Filter", "Click: change the release list's sort or filter."));
                m.inv.setItem(48, button(Material.OAK_DOOR, "Back to groups", "Click: leave individual view; keep marked selection."));
            }
            m.inv.setItem(51, button(Material.SPECTRAL_ARROW, "Next / Prev page: " + (m.page + 1) + " / " + Math.max(1, (rows.size() + 11) / 12), "Left-click: next page. Right-click: previous page.", "At either end, stay on the first / last page."));
        } else {
            m.inv.setItem(45, button(Material.ARROW, "Back", "Click: return to " + (m.releaseMode ? "release mode." : "the army.")));
            if (m.screen == Screen.SQUADS) {
                for (int i = 0; i < 3; i++) {
                    int index = i; int cost = army(p).stream().filter(st -> squads(p).get(index).contains(st.key)).mapToInt(st -> st.slots).sum();
                    String name = "Squad " + (i + 1) + (squadStyle(p,i).name == null ? "" : ": " + squadStyle(p,i).name) + " | " + cost + "/200";
                    m.inv.setItem(19 + i * 3, button(new Material[]{Material.WHITE_BANNER, Material.BLUE_BANNER, Material.PURPLE_BANNER}[i], name,
                            "Left: replace field with squad. Right: save field (or favourites).", "Ctrl+Q: clear saved squad. F: squad settings."));
                }
            } else if (m.screen == Screen.FILTER) {
                Filter[] filters = Filter.values();
                for (int i = 0; i < filters.length; i++) m.inv.setItem(19 + i, button(m.filter == filters[i] ? Material.LIME_DYE : Material.GRAY_DYE, "Filter: " + filterName(filters[i]) + (m.filter == filters[i] ? " [ACTIVE]" : ""), "Click: show " + filterName(filters[i]).toLowerCase(java.util.Locale.ROOT) + " shadows."));
                m.inv.setItem(31, button(Material.HOPPER, "Sort: " + words(m.sort), "Click: cycle strength / slots / type / newest."));
                m.inv.setItem(32, button(Material.OAK_DOOR, "Back to groups", "Click: clear individual view and return to the list."));
            } else showHelp(m);
        }
        p.openInventory(m.inv);
    }
    private List<List<Stored>> menuRows(Player p, Menu m) {
        List<Stored> filtered = new ArrayList<>();
        for (Stored st : army(p)) {
            boolean ok = switch(m.filter) { case ALL -> true; case NORMAL -> st.slots == 1; case ELITE -> st.slots == 5; case BOSS -> st.slots >= 50; case SUMMONED -> active(p,st); };
            if (ok && (m.detail == null || m.detail.equals(groupKey(st)))) filtered.add(st);
        }
        java.util.Comparator<Stored> order = switch(m.sort) {
            case STRENGTH -> java.util.Comparator.<Stored>comparingDouble(st -> st.damage).reversed().thenComparing(java.util.Comparator.comparingDouble((Stored st)->st.health).reversed());
            case SLOTS -> java.util.Comparator.<Stored>comparingInt(st -> st.slots).reversed();
            case TYPE -> java.util.Comparator.comparing(st -> st.type == null ? "" : st.type);
            case NEWEST -> java.util.Comparator.comparingInt(st -> -army(p).indexOf(st));
        };
        filtered.sort(order);
        Map<String,List<Stored>> groups = new LinkedHashMap<>();
        for (Stored st : filtered) groups.computeIfAbsent(m.detail == null ? groupKey(st) : st.key, k -> new ArrayList<>()).add(st);
        return new ArrayList<>(groups.values());
    }
    private void showHelp(Menu m) {
        String[][] help = {
                {"Read the army", "Top: named vaults. Middle: eggs with grey / gold / purple / red class borders.", "Hover eggs for count, slots, strength and ready / recovering / field status."},
                {"Deploy & manage", "Left / Shift-left: summon. Right / Shift-right: dismiss. Q: individuals / groups.", "Middle: favourite. F: selection settings. Summon button right-click: favourites."},
                {"Safe release", "Release mode marks entries. Review marked, then Confirm releases them.", "Ctrl+Q TWICE on an egg releases it. Undo lasts 60 seconds."},
                {"/shadows", "Opens the army. /shadows info: vault stats and orders.", "/shadows list: numbered captures for use in commands."},
                {"/shadows vault list", "Lists named vaults with capacity and selection.", "/shadows vault select <name>: switch vault and dismiss field."},
                {"/shadows vault rename <name> <new>", "Renames a vault (1-24 letters, digits, _ or -).", "/shadows vault move <number|name_with_underscores> <vault>: move one capture."},
                {"/shadows summon <name|type|all>", "Summons matching ready captures in the selected vault.", "/shadows summon squad <1-3>: replace the field with a saved squad."},
                {"/shadows dismiss [all|type]", "Dismisses field copies; captured storage is kept.", "No argument dismisses your entire field."},
                {"/shadows mode aggressive|defend|hold|follow", "Changes this vault's orders and future-capture defaults.", "/shadows target nearest|weakest|mine|bosses: target priority."},
                {"/shadows formation circle|line|wedge", "Changes placement for this vault's shadows.", "/shadows cinematic on|off: toggle summon effects."},
                {"/shadows scale <10%-150%>", "100% restores original creature size; alias: /ss 100%.", "/shadows size <0.1-1.5>: same setting as a multiplier."},
                {"/shadows tint violet|abyss|blood|ghost|gold", "Changes this vault's shadow colour.", "/shadows name <number|name_with_underscores> <new name>: rename one (40 chars)."},
                {"/shadows squad save|load|clear <1-3>", "Save field (or favourites if empty), load, or clear a 200-slot squad.", "Clearing a squad keeps all captured shadows."},
                {"/shadows release <number|name|type>", "Add confirm after the selector to release captures.", "/shadows release all confirm: release the entire selected vault."},
                {"/shadows undo", "Restores the last released batch for 60 seconds in its original vault.", "Needs storage room; restores squad links without summoning."}
        };
        for (int i = 0; i < help.length; i++) m.inv.setItem(9 + i, button(Material.BOOK, help[i][0], help[i][1], help[i][2]));
    }

    private void release(Player p,List<Stored> gone) {
        gone = gone.stream().filter(army(p)::contains).distinct().toList();
        if (gone.isEmpty()) return;
        Release r = new Release(); r.shadows = new ArrayList<>(gone); r.until = System.currentTimeMillis() + 60_000; r.vault = vaults(p).selected;
        r.squads = squads(p).stream().map(ArrayList::new).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        List<Stored> before = new ArrayList<>(armies.get(p.getUniqueId()));
        Release previous = releases.put(p.getUniqueId(), r);
        army(p).removeAll(gone);
        for(List<String> squad:squads(p)) squad.removeIf(k->r.shadows.stream().anyMatch(st->st.key.equals(k)));
        try { save(); } catch (RuntimeException ex) {
            armies.put(p.getUniqueId(), before); setSquads(p, r.squads);
            if (previous == null) releases.remove(p.getUniqueId()); else releases.put(p.getUniqueId(), previous);
            failure(p, "release", "could not save; nothing released"); return;
        }
        for(Soldier s:List.copyOf(field.values())) if(s.owner.equals(p)&&r.shadows.contains(s.stored)) dismiss(s,false);
        p.sendMessage(Component.text("Released "+gone.size()+" shadows. Undo within 60s: /shadows undo",NamedTextColor.LIGHT_PURPLE));
    }

    static String typeKey(Stored s) { return (s.worldBoss != null ? "world:" + s.worldBoss : s.mob != null ? "mob:" + s.mob : s.type) + ":" + s.slots; }
    static List<Stored> duplicates(List<Stored> army, int keep) {
        if (keep < 1) throw new IllegalArgumentException("Keep at least one per type");
        Map<String, Integer> counts = new HashMap<>(); List<Stored> gone = new ArrayList<>();
        List<Stored> sorted = new ArrayList<>(army);
        sorted.sort(java.util.Comparator.comparing((Stored s) -> !s.favourite));
        for (Stored s : sorted) if (counts.merge(typeKey(s), 1, Integer::sum) > keep) gone.add(s);
        return gone;
    }

    private void undo(Player p) {
        Release r = releases.get(p.getUniqueId());
        if (r == null || r.until <= System.currentTimeMillis()) { p.sendMessage(Component.text("No release to undo (60s window).", NamedTextColor.GRAY)); return; }
        if (r.vault != vaults(p).selected) { tell(p, "Select " + vaults(p).names.get(r.vault) + " before undoing that release."); return; }
        int cost = r.shadows.stream().mapToInt(s -> s.slots).sum();
        if (!hasStorage(storedSlots(p), cost)) { p.sendMessage(Component.text("Free " + cost + " slots to undo this release before it expires.", NamedTextColor.RED)); return; }
        List<List<String>> old = squads(p).stream().map(ArrayList::new).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        army(p).addAll(r.shadows);
        for (int i = 0; i < 3; i++) {
            List<String> squad = squads(p).get(i);
            for (Stored s : r.shadows) if (r.squads.get(i).contains(s.key) && !squad.contains(s.key)
                    && army(p).stream().filter(st -> squad.contains(st.key)).mapToInt(st -> st.slots).sum() + s.slots <= 200) squad.add(s.key);
        }
        releases.remove(p.getUniqueId());
        try { save(); } catch (RuntimeException ex) {
            army(p).removeAll(r.shadows); setSquads(p, old); releases.put(p.getUniqueId(), r);
            failure(p, "undo", "could not save; retry within 60s"); return;
        }
        p.sendMessage(Component.text("Restored " + r.shadows.size() + " shadows.", NamedTextColor.LIGHT_PURPLE));
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Menu m)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.getUniqueId().equals(m.owner)) return;
        if (!bladeOwner(p)) { tell(p, "You no longer own the Shadowblade."); p.closeInventory(); return; }
        // A command may switch vaults while this view is open. Never apply old selections to another vault.
        if (m.vault != vaults(p).selected) { menu(p); return; }
        int slot = e.getRawSlot(); if (slot < 0 || slot >= 54) return;
        var click = e.getClick();
        if (click != org.bukkit.event.inventory.ClickType.CONTROL_DROP) {
            releaseArmed.remove(p.getUniqueId()); releaseToken.remove(p.getUniqueId());
        }
        boolean primary = e.isLeftClick() || e.isRightClick();
        if (m.confirm != null) {
            if (primary && slot == 49) release(p,m.confirm.stream().filter(army(p)::contains).toList());
            if (primary && (slot == 49 || slot == 45)) { m.confirm = null; show(p,m); }
            return;
        }
        if (primary && slot == 8) { m.screen = Screen.HELP; show(p,m); return; }
        if (m.screen == Screen.HELP || m.screen == Screen.FILTER || m.screen == Screen.SQUADS) {
            if (primary && slot == 45) { m.screen = m.releaseMode ? Screen.RELEASE : Screen.ARMY; show(p,m); return; }
            if (m.screen == Screen.FILTER && primary) {
                if (slot >= 19 && slot <= 23) { m.filter = Filter.values()[slot - 19]; m.page = 0; m.detail = null; }
                else if (slot == 31) { m.sort = Sort.values()[(m.sort.ordinal() + 1) % Sort.values().length]; m.page = 0; }
                else if (slot == 32) { m.detail = null; m.page = 0; m.screen = m.releaseMode ? Screen.RELEASE : Screen.ARMY; }
                show(p,m); return;
            }
            if (m.screen == Screen.SQUADS && (slot == 19 || slot == 22 || slot == 25)) {
                int index = (slot - 19) / 3;
                if (click == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND) { settings(p,List.of(),index,m); return; }
                if (click == org.bukkit.event.inventory.ClickType.CONTROL_DROP) {
                    try { squad(p,"clear",index); } catch (RuntimeException ex) { tell(p,"Squad action failed: " + ex.getMessage()); }
                    show(p,m); return;
                }
                if (primary) {
                    // Owner 2026-11-06: Shift no longer changes meaning anywhere; clearing a squad is Ctrl+Q.
                    try { squad(p,e.isRightClick() ? "save" : "load",index); }
                    catch (RuntimeException ex) { tell(p,"Squad action failed: " + ex.getMessage()); }
                    show(p,m);
                }
            }
            return;
        }
        if (primary && slot == 51) { m.page += e.isRightClick() ? -1 : 1; show(p,m); return; }
        if (m.screen == Screen.ARMY && primary && slot < 8) {
            if (slot == 7 && vaults(p).names.size() > 7) {
                int pages = (vaults(p).names.size() + 6) / 7;
                m.vaultPage = (m.vaultPage + (e.isRightClick() ? pages - 1 : 1)) % pages;
            } else if (slot < 7 && m.vaultPage * 7 + slot < vaults(p).names.size()) {
                int before = vaults(p).selected;
                execute(p,"vault select " + vaults(p).names.get(m.vaultPage * 7 + slot));
                if (before != vaults(p).selected) { menu(p); return; }
            }
            show(p,m); return;
        }
        if (m.screen == Screen.RELEASE && primary) {
            if (slot == 45) { m.releaseMode = false; m.screen = Screen.ARMY; show(p,m); return; }
            if (slot == 0 || slot == 46) m.confirm = army(p).stream().filter(st -> m.marked.contains(st.key)).toList();
            else if (slot == 1) undo(p);
            else if (slot == 2) m.confirm = army(p).stream().filter(st -> st.slots == 1).toList();
            else if (slot == 3) { int[] keeps = {1,2,3,5,10}; for (int i = 0; i < keeps.length; i++) if (keeps[i] == m.keep) { m.keep = keeps[(i + 1) % keeps.length]; break; } }
            else if (slot == 4) m.confirm = duplicates(army(p),m.keep);
            else if (slot == 5) { if (m.selectedType != null) m.confirm = army(p).stream().filter(st -> typeKey(st).equals(m.selectedType)).toList(); else tell(p,"Click a shadow to select its type first."); }
            else if (slot == 6) m.confirm = new ArrayList<>(army(p));
            else if (slot == 47) m.screen = Screen.FILTER;
            else if (slot == 48) { m.detail = null; m.page = 0; }
            else if (slot < 9) return;
            if (slot < 9 || slot >= 45) { show(p,m); return; }
        }
        List<Stored> group = m.groups.get(slot);
        if (group != null) {
            group = group.stream().filter(army(p)::contains).toList();
            if (group.isEmpty()) { show(p,m); return; }
            m.selectedType = typeKey(group.getFirst()); m.selectedName = label(group.getFirst());
            if (click == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND) { settings(p,group.stream().map(st -> st.key).toList(),-1,m); return; }
            if (click == org.bukkit.event.inventory.ClickType.DROP) { m.detail = m.detail == null ? groupKey(group.getFirst()) : null; m.page = 0; }
            else if (click == org.bukkit.event.inventory.ClickType.MIDDLE) {
                Map<Stored,Boolean> old = new HashMap<>(); boolean fav = !group.stream().allMatch(st -> st.favourite);
                for (Stored st : group) { old.put(st,st.favourite); st.favourite = fav; }
                try { save(); } catch (RuntimeException ex) { old.forEach((st,value) -> st.favourite = value); tell(p,"Could not save favourites; unchanged."); }
            } else if (click == org.bukkit.event.inventory.ClickType.CONTROL_DROP) {
                // Owner 2026-11-05: a double-tap releases (undo 60 s). Owner 2026-11-06 "shift+right has multiple things":
                // moved from Shift+right to Ctrl+Q, so Shift+right is now just right-click (dismiss) everywhere.
                long now = System.currentTimeMillis();
                Long armed = releaseArmed.get(p.getUniqueId());
                String token = slot + ":" + groupKey(group.getFirst());
                if (armed != null && token.equals(releaseToken.get(p.getUniqueId())) && now - armed <= 4000) {
                    releaseArmed.remove(p.getUniqueId()); releaseToken.remove(p.getUniqueId());
                    release(p, group);
                } else {
                    releaseArmed.put(p.getUniqueId(), now); releaseToken.put(p.getUniqueId(), token);
                    tell(p, "Ctrl+Q again within 4 s to release " + group.size() + " " + label(group.getFirst()) + ". /shadows undo restores it for 60 s.");
                    p.sendActionBar(Component.text("Ctrl+Q AGAIN to release " + label(group.getFirst()), NamedTextColor.RED));
                    // Make the armed state visible inside the menu itself (chat is hidden behind the GUI).
                    m.inv.setItem(slot, button(Material.BARRIER, "RELEASE " + group.size() + " " + label(group.getFirst()) + "?",
                            "Ctrl+Q again within 4 s to release.", "Any other click cancels. /shadows undo for 60 s."));
                    p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    return;
                }
            } else if (primary && m.releaseMode) {
                boolean mark = !group.stream().allMatch(st -> m.marked.contains(st.key));
                for (Stored st : group) if (mark) m.marked.add(st.key); else m.marked.remove(st.key);
            } else if (e.isLeftClick()) {
                // Owner rule: Shift-left deploys exactly like left. It must never release.
                int before=fieldCount(p);
                for (Stored st : group) summon(p,st,false);
                tell(p,"Summoned "+(fieldCount(p)-before)+" shadows from "+vaultName(p)+".");
            } else if (e.isRightClick()) {
                int before=fieldCount(p);
                for (Stored st : group) for (Soldier soldier : List.copyOf(field.values()))
                    if (soldier.owner.equals(p) && soldier.stored.key.equals(st.key)) dismiss(soldier,false);
                tell(p,"Recalled "+(before-fieldCount(p))+" shadows; captures kept.");
            }
            show(p,m); return;
        }
        if (!primary) return;
        if (slot == 22 && m.inv.getItem(22) != null) { m.screen = Screen.FILTER; show(p,m); return; }
        if (m.screen == Screen.ARMY) {
            switch (slot) {
                case 45 -> summonAll(p,e.isRightClick());
                case 46 -> { quit(p); tell(p,"Army dismissed; captured shadows kept."); }
                case 47 -> m.screen = Screen.SQUADS;
                case 48 -> { m.screen = Screen.RELEASE; m.releaseMode = true; }
                case 49 -> { settings(p,army(p).stream().map(st -> st.key).toList(),-2,m); return; }
                case 50 -> m.screen = Screen.FILTER;
                default -> { return; }
            }
            show(p,m);
        }
    }
    @EventHandler public void drag(InventoryDragEvent e) { if (e.getView().getTopInventory().getHolder(false) instanceof Menu) e.setCancelled(true); }

    private record Threat(LivingEntity entity, long until) {}
    private final Map<UUID, Threat> threats = new HashMap<>();
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void threat(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        Player attacker = credit(e.getDamager());
        if (e.getFinalDamage() > 0 && attacker != null) combatUntil.put(attacker.getUniqueId(), System.currentTimeMillis() + 10_000);
        Player defended = e.getEntity() instanceof Player pl ? pl : owner(e.getEntity());
        if (e.getFinalDamage() > 0 && defended != null) combatUntil.put(defended.getUniqueId(), System.currentTimeMillis() + 10_000);
        if (!(e.getEntity() instanceof Player p)) return;
        Entity source = origin(e.getDamager());
        if (source instanceof LivingEntity le && Targets.canHit(p, le)) threats.put(p.getUniqueId(), new Threat(le, Bukkit.getCurrentTick() + 200));
    }
    static org.bukkit.util.Vector formation(ShadowStyle.Formation formation, int index, int count, float yaw) {
        double x, z;
        if (formation == ShadowStyle.Formation.CIRCLE) {
            double angle = Math.PI * 2 * index / Math.max(1, count); double r = Math.min(12, Math.max(5, count * 0.6)); x = Math.cos(angle) * r; z = Math.sin(angle) * r;   // owner 2026-11-05: they crowded your face at 3 blocks
        } else if (formation == ShadowStyle.Formation.LINE) { x = (index - (count - 1) / 2d) * 1.4; z = -3; }
        else { int row = index / 2 + 1; x = (index % 2 == 0 ? -1 : 1) * row * 1.2; z = -row * 1.4; }
        return new org.bukkit.util.Vector(x, 0, z).rotateAroundY(-Math.toRadians(yaw));
    }
    private boolean customOrder(Soldier s, long now) {
        ShadowStyle style = s.style;
        s.orderedTarget = null;
        if (style.behaviour == ShadowStyle.Behaviour.HOLD_POSITION) {
            if (s.hydra != null) s.hydra.tick();
            if (s.entity instanceof Mob mob) { mob.setTarget(null); mob.getPathfinder().stopPathfinding(); }
            s.entity.setAI(false); s.entity.setVelocity(new org.bukkit.util.Vector());
            if (s.anchor != null && s.entity.getLocation().distanceSquared(s.anchor) > .16 && allowedPosition(s.owner,s.anchor)) s.entity.teleport(s.anchor);
            return false;
        }
        s.entity.setAI(s.hydra == null);
        List<LivingEntity> choices = new ArrayList<>(Targets.near(s.owner, s.entity.getLocation(), 32));   // engage from further away
        if (style.behaviour == ShadowStyle.Behaviour.FOLLOW) choices.clear();
        if (style.behaviour == ShadowStyle.Behaviour.DEFEND_ME) {
            Threat threat = threats.get(s.owner.getUniqueId());
            choices.removeIf(t -> !(t instanceof Mob mob && s.owner.equals(mob.getTarget())) &&
                    !(threat != null && threat.until > now && threat.entity.equals(t)));
        }
        LivingEntity looking = style.priority == ShadowStyle.Priority.MY_TARGET ? Targets.looking(s.owner, 36) : null;
        java.util.Comparator<LivingEntity> nearest = java.util.Comparator.comparingDouble(t -> t.getLocation().distanceSquared(s.entity.getLocation()));
        java.util.Comparator<LivingEntity> order = switch (style.priority) {
            case NEAREST -> nearest;
            case WEAKEST -> java.util.Comparator.comparingDouble(LivingEntity::getHealth).thenComparing(nearest);
            case MY_TARGET -> java.util.Comparator.<LivingEntity>comparingInt(t -> t.equals(looking) ? 0 : 1).thenComparing(nearest);
            case BOSSES_FIRST -> java.util.Comparator.<LivingEntity>comparingInt(t -> Moves.isBoss(t) ? 0 : 1).thenComparing(nearest);
        };
        choices.sort(order); LivingEntity target = choices.isEmpty() ? null : choices.getFirst();
        // Entity target events from native AI must not replace the private controller's choice.
        ordering = true;
        try { if (s.entity instanceof Mob mob) mob.setTarget(target); } finally { ordering = false; }
        if (s.hydra != null) s.hydra.tick();
        if (target != null) {
            s.orderedTarget = target;
            // Passive creatures have no native attack goals. Give them movement and one budgeted contact attack.
            if (passive(s.entity) && s.hydra == null) {
                if (now % 5 == 0) moveSoldier(s, target.getLocation(), true);
                double reach = 2.6;
                if (now >= s.nextMelee && s.entity.getLocation().distanceSquared(target.getLocation()) <= reach * reach && s.entity.hasLineOfSight(target)) {
                    s.nextMelee = now + 30;
                    target.damage(Math.max(1, s.stored.damage), s.entity);
                }
            }
            return true;
        }
        if (now % 10 == 0) {
            List<Soldier> group = field.values().stream().filter(t -> t.owner.equals(s.owner) && t.style != null && t.style.formation == style.formation).toList();
            org.bukkit.util.Vector offset = formation(style.formation, Math.max(0, group.indexOf(s)), group.size(), s.owner.getLocation().getYaw());
            if (offset.lengthSquared() > 144) offset.normalize().multiply(12);
            Location dock = s.owner.getLocation().add(offset);
            if (!flying(s.entity)) dock = Cine.groundUnder(dock);
            if (!allowedPosition(s.owner, dock)) dock = s.owner.getLocation();
            moveSoldier(s, dock, false);
        }
        return false;
    }
    private static boolean passive(LivingEntity e) {
        return e instanceof org.bukkit.entity.Animals || e instanceof org.bukkit.entity.AbstractVillager
                || e instanceof org.bukkit.entity.WaterMob || e instanceof org.bukkit.entity.Ambient
                || e instanceof org.bukkit.entity.Allay || !(e instanceof Mob);
    }
    private static boolean flying(LivingEntity e) {
        return e instanceof org.bukkit.entity.Flying || e instanceof org.bukkit.entity.Bat || e instanceof org.bukkit.entity.Allay
                || e instanceof org.bukkit.entity.EnderDragon || e instanceof org.bukkit.entity.Vex || e instanceof org.bukkit.entity.Bee;
    }
    private void moveSoldier(Soldier s, Location dock, boolean attacking) {
        if (!allowedPosition(s.owner, dock) || !dock.isChunkLoaded()) return;
        double distance = s.entity.getLocation().distanceSquared(dock);
        if (!attacking && distance > 196) { s.entity.teleport(dock); return; }   // failsafe: stuck shadows catch up (owner 2026-11-05)
        if (flying(s.entity) || s.entity instanceof org.bukkit.entity.WaterMob) {
            org.bukkit.util.Vector velocity = dock.toVector().subtract(s.entity.getLocation().toVector());
            if (velocity.lengthSquared() > 1) velocity.normalize().multiply(.32); else velocity.multiply(.15);
            Location next = s.entity.getLocation().add(velocity);
            if (allowedPosition(s.owner, next) && next.isChunkLoaded() && next.getBlock().isPassable()) s.entity.setVelocity(velocity);
            else s.entity.setVelocity(new org.bukkit.util.Vector());
        } else if (brainMob(s.entity)) {
            // Piglins, hoglins, wardens etc. run on the vanilla "brain" AI, which overrides pathfinder orders, so they
            // never followed (owner 2026-11-05). Push them along the ground and let them catch up when far behind.
            if (!attacking && distance > 24 * 24) { s.entity.teleport(dock); return; }
            if (distance > 4) {
                org.bukkit.util.Vector v = dock.toVector().subtract(s.entity.getLocation().toVector()).setY(0);
                if (v.lengthSquared() > 0.01) {
                    v.normalize().multiply(0.34);
                    v.setY(s.entity.isOnGround() && !s.entity.getLocation().add(v.clone().multiply(2)).getBlock().isPassable() ? 0.42 : s.entity.getVelocity().getY());
                    s.entity.setVelocity(v);
                }
            }
            if (s.entity instanceof Mob mob) mob.getPathfinder().moveTo(dock, 1.1);
        } else if (s.entity instanceof Mob mob) {
            if (distance > 1) mob.getPathfinder().moveTo(dock, 1.1); else mob.getPathfinder().stopPathfinding();
        }
    }
    private static boolean brainMob(LivingEntity e) {
        return e instanceof org.bukkit.entity.PiglinAbstract || e instanceof org.bukkit.entity.Hoglin || e instanceof org.bukkit.entity.Zoglin
                || e instanceof org.bukkit.entity.Warden || e instanceof org.bukkit.entity.AbstractVillager || e instanceof org.bukkit.entity.Goat
                || e instanceof org.bukkit.entity.Breeze || e instanceof org.bukkit.entity.Creaking;
    }
    private boolean ordering;
    private ShadowStyle squadStyle(Player p, int squad) {
        Vaults v = vaults(p);
        List<ShadowStyle> styles = v.selected == 0 ? squadStyles.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>())
                : v.squadStyles.computeIfAbsent(v.selected, k -> new ArrayList<>());
        while (styles.size() < 3) styles.add(new ShadowStyle());
        return styles.get(squad);
    }
    private void setSquadStyle(Player p, int index, ShadowStyle style) {
        squadStyle(p, index);
        Vaults v = vaults(p);
        (v.selected == 0 ? squadStyles.get(p.getUniqueId()) : v.squadStyles.get(v.selected)).set(index, style);
    }
    private static final class Settings implements InventoryHolder {
        UUID owner; List<String> keys; int squad, vault; Inventory inv; ShadowStyle style; Menu back;
        @Override public Inventory getInventory() { return inv; }
    }
    private void settings(Player p, List<String> keys, int squad) { settings(p,keys,squad,null); }
    private void settings(Player p, List<String> keys, int squad, Menu back) {
        if (!bladeOwner(p)) return;
        Settings m = new Settings(); m.owner = p.getUniqueId(); m.keys = List.copyOf(keys); m.squad = squad;
        m.vault = vaults(p).selected; m.back = back;
        m.style = squad == -2 ? vaultStyle(p).copy() : squad >= 0 ? squadStyle(p,squad).copy() : army(p).stream().filter(st -> keys.contains(st.key)).findFirst()
                .map(st -> st.style == null ? vaultStyle(p).copy() : st.style.copy()).orElseGet(() -> vaultStyle(p).copy());
        showSettings(p,m);
    }
    private void showSettings(Player p, Settings m) {
        String scope = m.squad >= 0 ? "Squad " + (m.squad + 1) : m.squad == -2 ? "Vault settings" : "Selection settings";
        m.inv = Bukkit.createInventory(m, 27, Component.text(menuTitle(p,scope)));
        m.inv.setItem(10,button(Material.IRON_SWORD,"Mode: " + modeName(m.style.behaviour), "Click: cycle Aggressive / Defend / Hold / Follow.", "Defend retaliates; Hold / Follow do not attack."));
        m.inv.setItem(11,button(Material.COMPASS,"Target: " + words(m.style.priority), "Click: cycle Nearest / Weakest / My target / Bosses first."));
        m.inv.setItem(12,button(Material.IRON_BARS,"Formation: " + words(m.style.formation), "Click: cycle Circle / Line / Wedge."));
        m.inv.setItem(13,button(Material.SLIME_BALL,"Size: " + Math.round(m.style.size * 100) + "%", "Left-click: next 10%. Right-click: previous 10% (10-150%, wraps).", "100% = original creature size; applies once, without compounding."));
        m.inv.setItem(14,button(Material.PURPLE_DYE,"Tint: " + tintName(m.style.tint), "Click: cycle Violet / Abyss / Blood / Ghost / Gold."));
        if (m.squad != -2) m.inv.setItem(15,button(Material.NAME_TAG,"Rename: " + (m.style.name == null ? "original name" : m.style.name), "Click: enter a name in the anvil, then click its result.", "Up to 40 characters; applies to this selection / squad."));
        m.inv.setItem(16,button(Material.ENDER_EYE,"Cinematic: " + (m.style.cinematic ? "On" : "Off"), "Click: toggle summon cinematic effects."));
        m.inv.setItem(22,button(Material.ARROW,"Back", "Click: return to the page you opened settings from."));
        m.inv.setItem(26,button(Material.WRITTEN_BOOK,"Help: settings scope", "Changes save immediately for " + (m.squad >= 0 ? "this saved squad." : m.squad == -2 ? "all captures in this vault and future defaults." : "these selected shadows."), "Click: open army help."));
        p.openInventory(m.inv);
    }
    private boolean saveSettings(Player p, Settings m, ShadowStyle next) {
        if (!bladeOwner(p)) return false;
        if (m.vault != vaults(p).selected) { tell(p, "Vault changed; reopen settings before editing."); return false; }
        Map<Stored,ShadowStyle> before = new HashMap<>();
        ShadowStyle oldVault = m.squad == -2 ? vaultStyle(p) : null;
        if (m.squad == -2) vaults(p).defaults.put(vaults(p).selected,next.copy());
        ShadowStyle oldSquad = m.squad < 0 ? null : squadStyle(p,m.squad);
        if (m.squad >= 0) setSquadStyle(p,m.squad,next);
        else for (Stored st : army(p)) if (m.keys.contains(st.key)) { before.put(st,st.style); ShadowStyle value = next.copy(); if (m.squad == -2 && st.style != null) value.name = st.style.name; st.style = value; }
        try { save(); } catch (RuntimeException ex) {
            before.forEach((st,style) -> st.style = style);
            if (oldVault != null) vaults(p).defaults.put(vaults(p).selected,oldVault);
            if (m.squad >= 0) setSquadStyle(p,m.squad,oldSquad);
            p.sendMessage(Component.text("Could not save settings; unchanged.")); return false;
        }
        m.style = next;
        List<String> keys = m.squad >= 0 ? squads(p).get(m.squad) : m.keys;
        for (Soldier soldier : field.values()) if (soldier.owner.equals(p) && keys.contains(soldier.stored.key)) {
            soldier.style = next.copy(); if (m.squad == -2) soldier.style.name = soldier.stored.style == null ? null : soldier.stored.style.name; soldier.anchor = soldier.entity.getLocation(); soldier.style.apply(soldier.entity);
            soldier.entity.customName(Component.text("Shadow Ã‚Â· " + (soldier.style.name == null ? soldier.stored.name : soldier.style.name), NamedTextColor.DARK_PURPLE));
            for (Entity part : soldier.entity.getWorld().getEntities()) if (part != soldier.entity && soldier(part) == soldier) ShadowStyle.link(part,soldier.entity);
        }
        return true;
    }
    private record Rename(Settings settings, Inventory top) {}
    private final Map<UUID,Rename> renames = new HashMap<>();
    @EventHandler(priority = EventPriority.HIGHEST)
    public void styleClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Rename rename = renames.get(p.getUniqueId());
        if (rename != null && rename.top == e.getView().getTopInventory()) {
            e.setCancelled(true);
            if (bladeOwner(p) && e.getRawSlot() == 2 && e.getView() instanceof org.bukkit.inventory.view.AnvilView av) {
                String name = av.getRenameText();
                if (name == null || name.isBlank() || name.length() > 40 || name.chars().anyMatch(Character::isISOControl)) return;
                ShadowStyle next = rename.settings.style.copy(); next.name = name.trim();
                if (saveSettings(p,rename.settings,next)) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.ShadowArmy").runTask(Eventyr.get(), () -> showSettings(p,rename.settings));
            }
            return;
        }
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Settings m)) return;
        e.setCancelled(true);
        if (!bladeOwner(p) || !p.getUniqueId().equals(m.owner)) return;
        int slot = e.getRawSlot(); ShadowStyle next = m.style.copy();
        if (slot == 22) { if (m.back != null && m.vault == vaults(p).selected) show(p,m.back); else menu(p); return; }
        if (slot == 26) { Menu help = m.back == null ? new Menu(p,0) : m.back; help.vault = vaults(p).selected; help.screen = Screen.HELP; show(p,help); return; }
        if (!e.isLeftClick() && !e.isRightClick()) return;
        if (m.vault != vaults(p).selected) { menu(p); return; }
        if (slot == 15 && m.squad != -2) {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mythic.ShadowArmy").runTask(Eventyr.get(), () -> {
                var view = p.openAnvil(null,true); if (view == null) return;
                renames.put(p.getUniqueId(),new Rename(m,view.getTopInventory()));
                view.getTopInventory().setItem(0,button(Material.PAPER,m.style.name == null ? "Shadow" : m.style.name,"Type a name above, then click the result to save."));
            }); return;
        }
        switch (slot) {
            case 10 -> next.behaviour = ShadowStyle.Behaviour.values()[(next.behaviour.ordinal()+1)%ShadowStyle.Behaviour.values().length];
            case 11 -> next.priority = ShadowStyle.Priority.values()[(next.priority.ordinal()+1)%ShadowStyle.Priority.values().length];
            case 12 -> next.formation = ShadowStyle.Formation.values()[(next.formation.ordinal()+1)%ShadowStyle.Formation.values().length];
            case 13 -> { double size = Math.round(next.size * 10) + (e.isRightClick() ? -1 : 1); next.size = size < 1 ? 1.5 : size > 15 ? .1 : size / 10; }
            case 14 -> next.tint = ShadowStyle.Tint.values()[(next.tint.ordinal()+1)%ShadowStyle.Tint.values().length];
            case 16 -> next.cinematic = !next.cinematic;
            default -> { return; }
        }
        saveSettings(p,m,next); showSettings(p,m);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void rename(org.bukkit.event.inventory.PrepareAnvilEvent e) {
        if (!(e.getView().getPlayer() instanceof Player p) || !bladeOwner(p)) return;
        Rename rename = renames.get(p.getUniqueId()); if (rename == null || rename.top != e.getInventory()) return;
        String name = e.getView().getRenameText();
        e.setResult(name != null && !name.isBlank() && name.length() <= 40 ? button(Material.NAME_TAG,name,"Click: save this name and return to settings.") : null);
        e.getView().setRepairCost(0);
    }
    @EventHandler public void closeRename(org.bukkit.event.inventory.InventoryCloseEvent e) {
        Rename rename = renames.get(e.getPlayer().getUniqueId());
        if (rename != null && rename.top == e.getInventory()) { renames.remove(e.getPlayer().getUniqueId()); rename.top.clear(); }
    }
    @EventHandler public void styleDrag(InventoryDragEvent e) {
        Rename rename = renames.get(e.getWhoClicked().getUniqueId());
        if (e.getView().getTopInventory().getHolder(false) instanceof Settings || rename != null && rename.top == e.getView().getTopInventory()) e.setCancelled(true);
    }

    void clear() {
        for (Rename rename : renames.values()) rename.top.clear();
        renames.clear(); threats.clear();
        for (Soldier s : List.copyOf(field.values())) dismiss(s, false);
        for (DeathCast d : List.copyOf(deathCasts.values())) dk.ondskabensherre.eventyr.ability.lib.LibraryAbilities.cancelShadow(d.soldier.entity);
        remnants.clear(); domains.clear(); volleys.clear(); deathCasts.clear(); save();
    }
}
