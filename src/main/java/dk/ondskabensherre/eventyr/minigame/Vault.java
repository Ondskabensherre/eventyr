package dk.ondskabensherre.eventyr.minigame;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import dk.ondskabensherre.eventyr.util.Travel;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Everything a player brings into a minigame, written to plugins/Eventyr/minigame_vault/&lt;uuid&gt;.yml BEFORE the
 * inventory is touched: location, game mode, health, food, XP, flight, potion effects and the full 41-slot inventory
 * (hotbar, backpack slots, armour, off-hand) as Paper item bytes. {@link #restore} puts all of it back exactly and only
 * then retires the file. A transaction marker saved with the inventory makes retries idempotent; unresolved
 * restores are quarantined for an explicit retry. The kit never leaves the arena: restore clears the inventory (and cursor) before writing the saved one back.
 */
final class Vault {
    private Vault() {}
    private static final NamespacedKey APPLIED = Keys.key("minigame_vault_applied");
    private static final java.util.Set<UUID> quarantined = new java.util.HashSet<>();
    private static final java.util.Set<UUID> released = new java.util.HashSet<>();

    static boolean pending(Player p) {
        UUID id = p.getUniqueId();
        return !released.contains(id) && has(id);
    }

    static Path quarantine(UUID id) { return file(id).toPath().resolveSibling(id + ".quarantine"); }

    static void write(Path path, YamlConfiguration y) throws java.io.IOException {
        long perfStart = System.nanoTime();
        try {
            Files.createDirectories(path.getParent());
            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, y.saveToString(), StandardCharsets.UTF_8);
            try (var channel = java.nio.channels.FileChannel.open(temp, java.nio.file.StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { dk.ondskabensherre.eventyr.Perf.counter("io/Vault/journal").add(System.nanoTime() - perfStart); }
    }

    private static void failed(Player p, Exception e) {
        UUID id = p.getUniqueId();
        quarantined.add(id);
        released.remove(id);
        try { Files.writeString(quarantine(id), e.toString(), StandardCharsets.UTF_8); }
        catch (Exception secondary) { e.addSuppressed(secondary); }
        Eventyr.get().getLogger().log(Level.SEVERE, "Minigame recovery quarantined for " + id + "; /minigame recover after resolving the fault", e);
    }

    static File dir() {
        return new File(Eventyr.get().getDataFolder(), "minigame_vault");
    }

    static File file(UUID id) {
        return new File(dir(), id + ".yml");
    }

    static boolean has(UUID id) {
        return quarantined.contains(id) || Files.exists(file(id).toPath()) || Files.exists(quarantine(id));
    }

    /** Saves the player to disk. False (and nothing changed) if the file could not be written. */
    static boolean save(Player p) {
        if (has(p.getUniqueId())) return false;  // an older unrestored save exists: never overwrite it, never clear items
        released.remove(p.getUniqueId());
        p.closeInventory();
        p.setItemOnCursor(null);
        try {
            Location l = p.getLocation();
            YamlConfiguration y = new YamlConfiguration();
            y.set("transaction", UUID.randomUUID().toString());
            y.set("name", p.getName());
            y.set("world", l.getWorld().getName());
            y.set("x", l.getX());
            y.set("y", l.getY());
            y.set("z", l.getZ());
            y.set("yaw", (double) l.getYaw());
            y.set("pitch", (double) l.getPitch());
            y.set("mode", p.getGameMode().name());
            y.set("health", p.getHealth());
            y.set("food", p.getFoodLevel());
            y.set("saturation", (double) p.getSaturation());
            y.set("level", p.getLevel());
            y.set("exp", (double) p.getExp());
            y.set("flight", p.getAllowFlight());
            y.set("flying", p.isFlying());
            y.set("effects", List.copyOf(p.getActivePotionEffects()));
            y.set("inventory", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(p.getInventory().getContents())));
            Path path = file(p.getUniqueId()).toPath();
            write(path, y);
            // read it straight back: the inventory is only cleared once the copy on disk is known to be good
            YamlConfiguration check = YamlConfiguration.loadConfiguration(path.toFile());
            ItemStack[] back = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(check.getString("inventory", "")));
            if (back.length != p.getInventory().getContents().length) throw new IllegalStateException("inventory copy mismatch");
            return true;
        } catch (Exception e) {
            Eventyr.get().getLogger().log(Level.SEVERE, "Minigame vault: could not save " + p.getName(), e);
            try { Files.deleteIfExists(file(p.getUniqueId()).toPath()); } catch (Exception ignored) {}
            return false;
        }
    }

    /** Where the player came from (null when no save or the world is gone). */
    static Location home(UUID id) {
        File f = file(id);
        if (!f.isFile()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        World w = Bukkit.getWorld(y.getString("world", ""));
        if (w == null || MiniWorld.owns(w)) return null;
        return new Location(w, y.getDouble("x"), y.getDouble("y"), y.getDouble("z"), (float) y.getDouble("yaw"), (float) y.getDouble("pitch"));
    }

    /**
     * Returns the player home (when {@code move}) and restores the saved state exactly. Keeps the file (and logs) if
     * anything fails; returns true only after the player has exited and the applied state has been saved.
     */
    static boolean restore(Player p, boolean move) { return restore(p, move, false); }

    /** Only an explicit recovery request retries quarantined data. The original file is never moved or replaced on failure. */
    static boolean restore(Player p, boolean move, boolean retry) {
        UUID id = p.getUniqueId();
        if (!retry && (quarantined.contains(id) || Files.exists(quarantine(id)))) return false;
        if (p.isDead()) return false;
        File f = file(id);
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.load(f); // strict: never interpret a corrupt YAML file as an empty inventory
            String transaction = y.getString("transaction");
            if (transaction == null) {
                // A pre-transaction receipt may already have been applied by an older build. It cannot be
                // distinguished safely from an outstanding restore: require operator reconciliation first.
                throw new IllegalStateException("legacy vault has no transaction ID; operator must reconcile player data before retry");
            }
            UUID.fromString(transaction);
            boolean applied = transaction.equals(p.getPersistentDataContainer().get(APPLIED, PersistentDataType.STRING));
            ItemStack[] items = applied ? null : ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(y.getString("inventory", "")));
            if (!applied && items.length != p.getInventory().getContents().length) throw new IllegalStateException("inventory slot count mismatch");
            if (move && (!applied || MiniWorld.inside(p))) {
                Location home = home(id);
                if (home == null) home = MiniWorld.fallback();
                p.setFallDistance(0);
                boolean moved = Travel.teleport(p, home);
                if (!moved || MiniWorld.inside(p)) moved = Travel.teleport(p, MiniWorld.fallback());
                if (!moved || MiniWorld.inside(p)) throw new IllegalStateException("return teleport cancelled");
            }
            if (MiniWorld.inside(p)) throw new IllegalStateException("player has not exited the arena");
            if (!applied) {
                apply(p, y, items);
                // The marker and inventory live in the SAME player-data save. Never clear this marker on retirement.
                p.getPersistentDataContainer().set(APPLIED, PersistentDataType.STRING, transaction);
            }
            dk.ondskabensherre.eventyr.admin.PlayerCommit.save(p, java.util.Map.of(APPLIED, transaction)); // verify disk before retiring
            Files.deleteIfExists(quarantine(id));
            quarantined.remove(id);
            released.add(id);
            // An undeletable receipt is harmless: the persisted marker makes every future recovery a no-op.
            try { Files.deleteIfExists(f.toPath()); }
            catch (Exception e) { Eventyr.get().getLogger().warning("Minigame receipt already applied; retirement pending: " + f); }
            return true;
        } catch (Exception e) { failed(p, e); return false; }
    }

    private static void apply(Player p, YamlConfiguration y, ItemStack[] items) {
        p.closeInventory();
        p.setItemOnCursor(null);
        p.getInventory().clear();
        ItemStack[] slots = new ItemStack[p.getInventory().getContents().length];
        System.arraycopy(items, 0, slots, 0, Math.min(items.length, slots.length));
        p.getInventory().setContents(slots);
        p.setGlowing(false);
        GameMode mode;
        try { mode = GameMode.valueOf(y.getString("mode", "SURVIVAL")); }
        catch (IllegalArgumentException e) { mode = GameMode.SURVIVAL; }
        p.setGameMode(mode);
        if (p.getGameMode() != mode) throw new IllegalStateException("restored game mode was cancelled");
        boolean flight = y.getBoolean("flight") && (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR);
        p.setAllowFlight(flight);
        p.setFlying(flight && y.getBoolean("flying"));
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        for (Object o : y.getList("effects", List.of())) if (o instanceof PotionEffect e) p.addPotionEffect(e);
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(Math.max(1.0, Math.min(y.getDouble("health", 20), max == null ? 20.0 : max.getValue())));
        p.setFoodLevel(y.getInt("food", 20));
        p.setSaturation((float) y.getDouble("saturation", 5));
        p.setLevel(y.getInt("level"));
        p.setExp((float) Math.max(0, Math.min(0.9999, y.getDouble("exp"))));
        p.setFireTicks(0);
        p.setFreezeTicks(0);
        p.setFallDistance(0);
        p.setNoDamageTicks(40);
        p.updateInventory();
    }
}
