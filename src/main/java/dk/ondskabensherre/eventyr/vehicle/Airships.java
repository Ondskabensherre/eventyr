package dk.ondskabensherre.eventyr.vehicle;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Targets;
import dk.ondskabensherre.eventyr.util.Travel;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Every Small Airship on the server: placing and packing up, boarding, refuelling, the rules for stepping off, and
 * persistence (plugins/Eventyr/airships.json). A keeper timer every 2 seconds spawns the model of ships whose chunk
 * is loaded and drops it when the chunk unloads: ships never load chunks themselves.
 */
final class Airships {
    private Airships() {}

    static final int MAX_PER_PLAYER = 2;
    static final int MAX_TOTAL = 16;
    /** Fuel stored in a packed-up airship item (fuel units). */
    static final NamespacedKey FUEL = Keys.key("airship_fuel");
    /** Fuel units per item: 1 unit = one tick at full throttle (coal = 80 s at full throttle). */
    private static final Map<Material, Integer> FUELS = Map.of(
            Material.COAL, 1600, Material.CHARCOAL, 1600, Material.BLAZE_POWDER, 2400,
            Material.BLAZE_ROD, 4800, Material.COAL_BLOCK, 14400);

    static final Map<UUID, Airship> SHIPS = new LinkedHashMap<>();
    /** True while the plugin itself takes riders off (despawn, seat swap): the dismount rules stay quiet. */
    static boolean removing;
    private static boolean enabled;
    /** airships.json could not be read: saving is off so the file is not replaced by an empty list. */
    private static boolean broken;
    private static final Set<UUID> TOLD = new HashSet<>();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // ------------------------------------------------------------------ lifecycle

    static void enable() {
        load();
        enabled = true;
        VFx.loop(20, 40, i -> {
            keep(i);
            if (i % 30 == 29) saveIfDirty();
            return true;
        }, null);
    }

    static void disable() {
        for (Airship a : SHIPS.values()) a.despawn();
        save();
        enabled = false;                 // nothing may overwrite the file with the emptied list below
        SHIPS.clear();
        TOLD.clear();
    }

    /** Spawns ships whose chunk is loaded, drops the model of ships whose chunk unloaded, flutters flags. */
    private static void keep(int round) {
        for (Airship a : SHIPS.values()) {
            if (a.active) continue;
            World w = a.world();
            if (w == null) continue;
            boolean loaded = w.isChunkLoaded((int) Math.floor(a.x) >> 4, (int) Math.floor(a.z) >> 4);
            if (!loaded) {
                if (a.spawned) a.despawn();
                continue;
            }
            if (!a.spawned) a.spawn(false);
            else if (!a.intact()) respawn(a);
            else if (!a.riders().isEmpty()) a.start();
            else if (round % 2 == 0 && near(a, 40)) a.idleFlutter();
        }
    }

    static void respawn(Airship a) {
        a.despawn();
        a.spawn(false);
    }

    private static boolean near(Airship a, double r) {
        Location c = a.center();
        if (c == null) return false;
        for (Player p : c.getWorld().getPlayers()) if (p.getLocation().distanceSquared(c) < r * r) return true;
        return false;
    }

    static Airship of(Entity e) {
        String tag = VFx.tagOf(e);
        if (tag == null || tag.equals("glider")) return null;
        try {
            return SHIPS.get(UUID.fromString(tag));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /**
     * Someone steps off (or is dropped off) a ship in the air: a hang glider in hand opens a moment later, everyone
     * else gets Slow Falling.
     */
    static void softFall(Player p) {
        if (Glider.holding(p) && !removing) {
            VFx.later(3, () -> {
                if (p.isOnline() && !Glider.launch(p) && !p.isOnGround()) Travel.guardFall(p);
            });
            return;
        }
        // slow falling alone runs out long before the ground from cruising height: no fall damage until they land
        Travel.guardFall(p);
    }

    // ------------------------------------------------------------------ placing and packing up

    /** Right-click on a block with the airship item. Returns true if the click was used. */
    static boolean place(Player p, Block clicked, BlockFace face, ItemStack hand) {
        if (broken) {   // it could not be saved: the item would be lost at the next restart
            VFx.bar(p, "Airships are resting right now. Ask an admin to look at the server log.", 0xFF8A5A);
            return true;
        }
        World w = p.getWorld();
        Block base = clicked.isPassable() && !clicked.isLiquid() ? clicked : clicked.getRelative(face);
        if (!Travel.canBuild(p, base, clicked)) {
            VFx.bar(p, "You cannot build here", 0xFF8A5A);
            return true;
        }
        float yaw = Math.round(p.getLocation().getYaw() / 15f) * 15f;
        double x = base.getX() + 0.5, z = base.getZ() + 0.5;
        Double y = null;
        for (int up = 0; up <= 3 && y == null; up++) {
            double ty = base.getY() + up + 0.02;
            if (!Airship.collides(w, x, ty, z, yaw)) y = ty;
        }
        if (y == null) {
            VFx.bar(p, "Not enough room: the airship needs about 4 x 8 blocks of open air", 0xFF8A5A);
            return true;
        }
        if (!w.getWorldBorder().isInside(new Location(w, x, y, z))) {
            VFx.bar(p, "Too close to the world border", 0xFF8A5A);
            return true;
        }
        int mine = 0;
        for (Airship a : SHIPS.values()) if (a.owner.equals(p.getUniqueId())) mine++;
        if (mine >= MAX_PER_PLAYER) {
            VFx.bar(p, "You already have " + MAX_PER_PLAYER + " airships out. Pack one up first (/airship shows where)", 0xFF8A5A);
            return true;
        }
        if (SHIPS.size() >= MAX_TOTAL) {
            VFx.bar(p, "The sky is full: the server has too many airships", 0xFF8A5A);
            return true;
        }
        Airship a = new Airship(UUID.randomUUID());
        a.owner = p.getUniqueId();
        a.ownerName = p.getName();
        a.worldId = w.getUID();
        a.x = x;
        a.y = y;
        a.z = z;
        a.yaw = yaw;
        Integer stored = hand.getPersistentDataContainer().get(FUEL, PersistentDataType.INTEGER);
        a.fuel = stored == null ? 0 : Math.max(0, Math.min(Airship.TANK, stored));
        if (p.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
        SHIPS.put(a.id, a);
        a.spawn(true);
        Location c = new Location(w, x, y + 1, z);
        VFx.sound(c, Sound.BLOCK_WOOD_PLACE, 1f, 0.7f);
        VFx.sound(c, Sound.BLOCK_WOOL_PLACE, 1f, 0.6f);
        VFx.sound(c, Sound.ENTITY_HORSE_SADDLE, 0.8f, 0.8f);
        w.spawnParticle(Particle.CLOUD, c, 20, 1.5, 0.8, 2.5, 0.03);
        VFx.tell(p, "Airship set down. Right-click it to board, right-click it with coal, charcoal or blaze powder "
                + "to fuel it, sneak + punch it to pack it up. Fuel: " + pct(a.fuel) + ".", 0x9FD8FF);
        save();
        return true;
    }

    private static void pickUp(Player p, Airship a) {
        Location c = a.center();
        a.despawn();
        SHIPS.remove(a.id);
        save();
        ItemStack item = ItemModule.get() == null ? null : ItemModule.get().create(Airship.ITEM, 1);
        if (item != null) {
            int f = (int) Math.round(a.fuel);
            item.editPersistentDataContainer(pdc -> pdc.set(FUEL, PersistentDataType.INTEGER, f));
            for (ItemStack left : p.getInventory().addItem(item).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        if (c != null) {
            VFx.sound(c, Sound.BLOCK_WOOL_BREAK, 1f, 0.7f);
            VFx.sound(c, Sound.ITEM_BUNDLE_INSERT, 1f, 0.6f);
            c.getWorld().spawnParticle(Particle.CLOUD, c.clone().add(0, 2, 0), 24, 1.4, 1.6, 2.5, 0.03);
        }
        VFx.bar(p, "Airship packed up (fuel " + pct(a.fuel) + " kept)", 0x9FD8FF);
    }

    // ------------------------------------------------------------------ clicking a ship

    /** Right-click on one of a ship's hitboxes: refuel with fuel in hand, otherwise board. */
    static boolean click(Player p, Entity clicked) {
        Airship a = of(clicked);
        if (a == null || !a.spawned) return false;
        ItemStack hand = p.getInventory().getItemInMainHand();
        Integer per = hand.isEmpty() || ItemModule.isCustom(hand) ? null : FUELS.get(hand.getType());
        if (per != null) {
            refuel(p, a, hand, per);
            return true;
        }
        int now = a.seatOfRider(p);
        boolean helm = canPilot(p, a);
        if (now > 0 && helm && a.rider(0) == null) {
            if (a.seatPlayer(p, true) == 0) VFx.bar(p, "You take the helm", 0x9FD8FF);
            return true;
        }
        if (now >= 0) {
            if (now == 0) VFx.bar(p, "Right-click with coal, charcoal or blaze powder to add fuel", 0xC8C8C8);
            return true;
        }
        if (p.isInsideVehicle()) return true;
        int seat = helm ? a.seatPlayer(p, true) : -1;
        if (seat < 0) seat = a.seatPlayer(p, false);
        if (seat < 0) {
            VFx.bar(p, "The airship is full", 0xFF8A5A);
            return true;
        }
        Location c = a.center();
        if (c != null) VFx.sound(c, Sound.BLOCK_LADDER_STEP, 0.8f, 0.9f);
        if (seat == 0) {
            if (TOLD.add(p.getUniqueId())) {
                VFx.tell(p, "At the helm: W/S move the throttle lever (it stays where you put it), A/D turn, "
                        + "jump climbs, sneak sinks. Keep holding sneak after you land to step off. Ships only fly "
                        + "as fast as the land ahead can load.", 0x9FD8FF);
            }
            if (a.fuel <= 0) VFx.bar(p, "The tank is empty: right-click the airship with coal, charcoal or blaze powder", 0xFF8A5A);
            else {
                VFx.sound(c, Sound.BLOCK_PISTON_CONTRACT, 0.7f, 0.6f);
                VFx.sound(c, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.6f, 0.5f);
                VFx.bar(p, "The engine coughs to life", 0x9FE89F);
            }
        } else {
            VFx.bar(p, "You climb aboard " + a.ownerName + "'s airship. Sneak to jump off.", 0x9FD8FF);
        }
        return true;
    }

    private static void refuel(Player p, Airship a, ItemStack hand, int per) {
        double room = Airship.TANK - a.fuel;
        int take = (int) Math.min(hand.getAmount(), Math.floor(room / per));
        if (take <= 0) {
            VFx.bar(p, "The tank is full", 0xC8C8C8);
            return;
        }
        a.fuel += (double) take * per;
        a.dirty = true;
        if (p.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - take);
        Location c = a.center();
        if (c != null) {
            Location tank = c.clone().add(0, 1.2, 0);
            VFx.sound(tank, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 1f, 1.0f);
            VFx.sound(tank, Sound.ITEM_BUNDLE_INSERT, 0.8f, 0.8f);
            tank.getWorld().spawnParticle(Particle.FLAME, tank, 6, 0.3, 0.2, 0.3, 0.02);
        }
        VFx.bar(p, "Fuel " + pct(a.fuel) + " (+" + take + ")", 0xFFB347);
    }

    /** The owner, and the owner's scoreboard teammates, may fly the ship; everyone may ride along. */
    static boolean canPilot(Player p, Airship a) {
        if (p.getUniqueId().equals(a.owner)) return true;
        Player o = Bukkit.getPlayer(a.owner);
        if (o != null) return Targets.teammates(p, o);
        Team t = Targets.team(p);
        return t != null && a.ownerName != null && t.hasEntry(a.ownerName);
    }

    /** Left-click on a ship: the owner packs it up with sneak + punch. Always cancels the hit. */
    static boolean punch(Player p, Entity attacked) {
        Airship a = of(attacked);
        if (a == null) return false;
        if (!p.getUniqueId().equals(a.owner)) {
            VFx.sound(attacked.getLocation(), Sound.BLOCK_WOOL_STEP, 0.6f, 0.8f);
            return true;
        }
        if (!p.isSneaking()) {
            VFx.bar(p, "Sneak + punch to pack up your airship", 0xC8C8C8);
            return true;
        }
        if (!a.riders().isEmpty()) {
            VFx.bar(p, "Everyone has to get off first", 0xFF8A5A);
            return true;
        }
        pickUp(p, a);
        return true;
    }

    // ------------------------------------------------------------------ stepping off

    /**
     * A rider wants off. Passengers always may (with a slow fall in the air). The pilot's sneak also means "sink",
     * so the pilot only leaves on the ground or after holding sneak for a moment. Returns true to cancel.
     */
    static boolean dismount(Player p, Entity seat, boolean cancellable) {
        if (removing) return false;
        Airship a = of(seat);
        if (a == null) return false;
        int i = a.seatOf(seat);
        boolean bySneak = p.isOnline() && !p.isDead() && p.getCurrentInput().isSneak();
        if (i == 0 && bySneak && cancellable && !a.pilotMayLeave()) {
            // the server asks every tick while sneak is held: one hint per press is enough
            if (a.sneakHintDue()) VFx.bar(p,"Sinking. Keep holding sneak: you step off once you land (or after a moment in the air)", 0xC8C8C8);
            return true;
        }
        if (!a.landed) {
            softFall(p);
            if (bySneak) VFx.bar(p, "You jump off the airship", 0x9FD8FF);
        }
        return false;
    }

    /**
     * A rider is logging out: they are taken off their seat first (the server removes a vehicle that carries exactly
     * one quitting player, which would wreck the ship and throw everyone else off), and in the air they keep the fall
     * guard so they do not land hard when they come back.
     */
    static void quit(Player p) {
        Entity v = p.getVehicle();
        Airship a = v == null ? null : of(v);
        if (a == null) return;
        removing = true;
        try { p.leaveVehicle(); } finally { removing = false; }
        if (!a.landed) Travel.guardFall(p);
    }

    // ------------------------------------------------------------------ fuel and lists

    static String pct(double fuel) {
        return (int) Math.ceil(fuel / Airship.TANK * 100) + "%";
    }

    static List<Airship> ownedBy(UUID owner) {
        List<Airship> out = new ArrayList<>();
        for (Airship a : SHIPS.values()) if (a.owner.equals(owner)) out.add(a);
        return out;
    }

    /** Admin: removes the nearest ship within 24 blocks and drops it as an item there. */
    static String removeNearest(Player p) {
        Airship best = null;
        double bd = 24 * 24;
        for (Airship a : SHIPS.values()) {
            Location c = a.center();
            if (c == null || !c.getWorld().equals(p.getWorld())) continue;
            double d = c.distanceSquared(p.getLocation());
            if (d < bd) { bd = d; best = a; }
        }
        if (best == null) return "No airship within 24 blocks";
        Location c = best.center();
        best.despawn();
        SHIPS.remove(best.id);
        save();
        ItemStack item = ItemModule.get() == null ? null : ItemModule.get().create(Airship.ITEM, 1);
        if (item != null && c != null) {
            int f = (int) Math.round(best.fuel);
            item.editPersistentDataContainer(pdc -> pdc.set(FUEL, PersistentDataType.INTEGER, f));
            c.getWorld().dropItemNaturally(c.clone().add(0, 1, 0), item);
        }
        return "Removed " + best.ownerName + "'s airship (dropped as an item)";
    }

    // ------------------------------------------------------------------ save file

    private static File file() {
        return new File(Eventyr.get().getDataFolder(), "airships.json");
    }

    private static void load() {
        SHIPS.clear();
        broken = false;
        File f = file();
        if (!f.isFile()) return;
        try {
            JsonElement root = JsonParser.parseString(Files.readString(f.toPath(), StandardCharsets.UTF_8));
            JsonArray arr = root.isJsonArray() ? root.getAsJsonArray() : root.getAsJsonObject().getAsJsonArray("airships");
            for (JsonElement e : arr) {
                try {
                    Airship a = Airship.fromJson(e.getAsJsonObject());
                    SHIPS.put(a.id, a);
                } catch (RuntimeException bad) {
                    Eventyr.get().getLogger().warning("airships.json: skipped a broken entry: " + bad);
                }
            }
        } catch (IOException | RuntimeException ex) {
            // never overwrite the unreadable file with an empty list: keep a copy aside and stop saving until fixed
            broken = true;
            Eventyr.get().getLogger().log(Level.SEVERE, "Could not read airships.json; airships will not be saved until it is fixed (copy in airships.json.bad)", ex);
            try {
                Files.copy(f.toPath(), new File(f.getParentFile(), "airships.json.bad").toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
                // the original is still there
            }
        }
    }

    private static void saveIfDirty() {
        boolean d = false;
        for (Airship a : SHIPS.values()) if (a.dirty) d = true;
        if (d) save();
    }

    static void save() {
        if (!enabled || broken) return;
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        for (Airship a : SHIPS.values()) {
            arr.add(a.toJson());
            a.dirty = false;
        }
        root.add("airships", arr);
        File f = file();
        try {
            Files.createDirectories(f.getParentFile().toPath());
            File tmp = new File(f.getParentFile(), "airships.json.tmp");
            Files.writeString(tmp.toPath(), GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException noAtomic) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException ex) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not save airships.json", ex);
        }
    }
}
