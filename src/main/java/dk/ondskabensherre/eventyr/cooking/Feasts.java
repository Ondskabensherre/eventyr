package dk.ondskabensherre.eventyr.cooking;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Shared tables: a legendary meal set down on a surface becomes a platter (ItemDisplay) with a caption and a hitbox;
 * every player can take one serving each, with the full meal buff. Feasts are kept in cooking_feasts.yml so they
 * outlive restarts; their entities are not persistent and are rebuilt for loaded chunks every second.
 */
final class Feasts {

    private static final NamespacedKey TAG = Keys.key("feast");
    private static final int MAX_TOTAL = 8;
    private static final float PLATE = 1.9f;

    private static final class Feast {
        UUID id = UUID.randomUUID();
        UUID world;
        double x, y, z;
        float yaw;
        String meal;
        double quality;
        int total;
        int left;
        UUID owner;
        String ownerName;
        long expires;
        Set<UUID> eaten = new HashSet<>();
        UUID plate, text, hit;
    }

    private final CookingModule module;
    private final Map<UUID, Feast> feasts = new LinkedHashMap<>();

    Feasts(CookingModule module) {
        this.module = module;
    }

    // ------------------------------------------------------------------ placing

    /** Sets the table where the player clicked. Returns true if one was set (the caller takes the item). */
    boolean place(Player p, Block on, MealDef def, double quality) {
        Meals meals = module.meals();
        Block above = on.getRelative(0, 1, 0);
        if (!on.getType().isSolid() || !above.isPassable() || !above.getRelative(0, 1, 0).isPassable()) {
            p.sendActionBar(Component.text("Not enough room to set a table here.", NamedTextColor.RED));
            return false;
        }
        Location at = on.getLocation().add(0.5, 1.0, 0.5);
        for (Feast f : feasts.values()) {
            if (f.world.equals(on.getWorld().getUID()) && at.distanceSquared(new Location(on.getWorld(), f.x, f.y, f.z)) < 4) {
                p.sendActionBar(Component.text("There is already a table set here.", NamedTextColor.RED));
                return false;
            }
            if (f.owner.equals(p.getUniqueId())) {
                p.sendActionBar(Component.text("You can only host one feast at a time.", NamedTextColor.RED));
                return false;
            }
        }
        if (feasts.size() >= MAX_TOTAL) {
            p.sendActionBar(Component.text("The server is already full of feasts. Wait for one to be eaten.", NamedTextColor.RED));
            return false;
        }
        Feast f = new Feast();
        f.world = on.getWorld().getUID();
        f.x = at.getX();
        f.y = at.getY();
        f.z = at.getZ();
        f.yaw = (float) (Math.random() * 360);
        f.meal = def.id;
        f.quality = quality;
        f.total = meals.settings.feast_servings;
        f.left = f.total;
        f.owner = p.getUniqueId();
        f.ownerName = p.getName();
        f.expires = System.currentTimeMillis() + meals.settings.feast_minutes * 60_000L;
        feasts.put(f.id, f);
        spawn(f);
        World w = on.getWorld();
        w.playSound(at, Sound.BLOCK_WOOD_PLACE, 1f, 0.8f);
        w.playSound(at, Sound.ENTITY_VILLAGER_CELEBRATE, 0.6f, 1.1f);
        w.spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 0.5, 0), 14, 0.5, 0.3, 0.5, 0);
        Bukkit.broadcast(Component.text(p.getName() + " has set a table: ", NamedTextColor.GOLD)
                .append(Component.text(def.name, Meals.color(def.rarity)))
                .append(Component.text(" (" + f.total + " servings)", NamedTextColor.GRAY)));
        AdvancementModule.event(p, "feast_hosted");
        save();
        return true;
    }

    // ------------------------------------------------------------------ eating

    /** Right-click on a feast hitbox. Returns true if the entity belonged to a feast. */
    boolean interact(Player p, Entity e) {
        String raw = e.getPersistentDataContainer().get(TAG, PersistentDataType.STRING);
        if (raw == null) return false;
        Feast f = feasts.get(UUID.fromString(raw));
        if (f == null) return true;
        MealDef def = module.meals().byId.get(f.meal);
        if (def == null) return true;
        if (f.eaten.contains(p.getUniqueId())) {
            p.sendActionBar(Component.text("You have had your share.", NamedTextColor.GRAY));
            return true;
        }
        if (f.left <= 0) return true;
        f.eaten.add(p.getUniqueId());
        f.left--;
        p.setFoodLevel(Math.min(20, p.getFoodLevel() + def.nutrition));
        p.setSaturation(Math.min(p.getFoodLevel(), p.getSaturation() + def.saturation));
        module.buffs().activate(p, def, f.quality);
        module.noteEaten(p, def);
        Location at = new Location(Bukkit.getWorld(f.world), f.x, f.y + 0.3, f.z);
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EAT, 1f, 0.9f);
        at.getWorld().playSound(at, Sound.ENTITY_PLAYER_BURP, 0.6f, 1f);
        at.getWorld().spawnParticle(Particle.ITEM, at, 10, 0.3, 0.1, 0.3, 0.05, module.meals().build(def, 0, 1));
        if (!p.getUniqueId().equals(f.owner)) {
            AdvancementModule.event(p, "feast_guest");
            Player host = Bukkit.getPlayer(f.owner);
            if (host != null) {
                AdvancementModule.addUnique(host, "feast_guests", p.getUniqueId().toString());
                host.sendActionBar(Component.text(p.getName() + " is enjoying your feast.", NamedTextColor.GOLD));
            }
        }
        if (f.left <= 0) {
            end(f, "The feast has been eaten.");
        } else {
            refresh(f, def);
            save();
        }
        return true;
    }

    // ------------------------------------------------------------------ entities

    private void spawn(Feast f) {
        World w = Bukkit.getWorld(f.world);
        MealDef def = module.meals().byId.get(f.meal);
        if (w == null || def == null) return;
        Location base = new Location(w, f.x, f.y, f.z);
        ItemDisplay plate = w.spawn(base.clone().add(0, 0.04, 0), ItemDisplay.class, d -> {
            d.setItemStack(module.meals().build(def, 0, 1));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setRotation(f.yaw, 0);
            d.setPersistent(false);
            d.setInvulnerable(true);
            d.setViewRange(0.7f);
            d.setTransformation(plateTransform(f));
        });
        TextDisplay text = w.spawn(base.clone().add(0, 0.95, 0), TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.CENTER);
            d.setPersistent(false);
            d.setInvulnerable(true);
            d.setViewRange(0.4f);
            d.setLineWidth(220);
            d.text(caption(f, def));
        });
        Interaction hit = w.spawn(base.clone().add(0, 0.0, 0), Interaction.class, d -> {
            d.setInteractionWidth(1.7f);
            d.setInteractionHeight(0.6f);
            d.setResponsive(true);
            d.setPersistent(false);
            d.getPersistentDataContainer().set(TAG, PersistentDataType.STRING, f.id.toString());
        });
        f.plate = plate.getUniqueId();
        f.text = text.getUniqueId();
        f.hit = hit.getUniqueId();
    }

    private Transformation plateTransform(Feast f) {
        float s = PLATE * (0.6f + 0.4f * f.left / Math.max(1, f.total));
        return new Transformation(new Vector3f(), new Quaternionf().rotateX((float) (-Math.PI / 2)),
                new Vector3f(s, s, s), new Quaternionf());
    }

    private Component caption(Feast f, MealDef def) {
        return Component.text(def.name, Meals.color(def.rarity))
                .append(Component.newline())
                .append(Component.text(f.left + " / " + f.total + " servings", NamedTextColor.WHITE))
                .append(Component.newline())
                .append(Component.text("Right-click to eat · hosted by " + f.ownerName, NamedTextColor.GRAY));
    }

    private void refresh(Feast f, MealDef def) {
        if (Bukkit.getEntity(f.plate) instanceof ItemDisplay d) {
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(10);
            d.setTransformation(plateTransform(f));
        }
        if (Bukkit.getEntity(f.text) instanceof TextDisplay t) t.text(caption(f, def));
    }

    private void remove(Feast f) {
        for (UUID id : new UUID[]{f.plate, f.text, f.hit}) {
            Entity e = id == null ? null : Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        f.plate = f.text = f.hit = null;
    }

    private void end(Feast f, String why) {
        World w = Bukkit.getWorld(f.world);
        if (w != null) {
            Location at = new Location(w, f.x, f.y + 0.3, f.z);
            w.spawnParticle(Particle.POOF, at, 8, 0.4, 0.1, 0.4, 0.02);
            w.playSound(at, Sound.ENTITY_ITEM_PICKUP, 0.6f, 0.7f);
        }
        remove(f);
        feasts.remove(f.id);
        Player host = Bukkit.getPlayer(f.owner);
        if (host != null) host.sendActionBar(Component.text(why, NamedTextColor.GRAY));
        save();
    }

    /** Once a second: expire old feasts and bring back entities in loaded chunks. */
    void maintain() {
        long now = System.currentTimeMillis();
        for (Feast f : new ArrayList<>(feasts.values())) {
            if (now >= f.expires) {
                end(f, "Your feast has gone cold.");
                continue;
            }
            World w = Bukkit.getWorld(f.world);
            if (w == null || !w.isChunkLoaded((int) Math.floor(f.x) >> 4, (int) Math.floor(f.z) >> 4)) continue;
            boolean ok = f.hit != null && Bukkit.getEntity(f.hit) != null && Bukkit.getEntity(f.plate) != null && Bukkit.getEntity(f.text) != null;
            if (!ok) {
                remove(f);
                spawn(f);
            }
        }
    }

    boolean any() {
        return !feasts.isEmpty();
    }

    // ------------------------------------------------------------------ persistence

    private File file() {
        return module.plugin().getDataPath().resolve("cooking_feasts.yml").toFile();
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> list = new ArrayList<>();
        for (Feast f : feasts.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("world", f.world.toString());
            m.put("x", f.x);
            m.put("y", f.y);
            m.put("z", f.z);
            m.put("yaw", (double) f.yaw);
            m.put("meal", f.meal);
            m.put("quality", f.quality);
            m.put("total", f.total);
            m.put("left", f.left);
            m.put("owner", f.owner.toString());
            m.put("owner_name", f.ownerName);
            m.put("expires", f.expires);
            List<String> eaten = new ArrayList<>();
            for (UUID u : f.eaten) eaten.add(u.toString());
            m.put("eaten", eaten);
            list.add(m);
        }
        y.set("feasts", list);
        try {
            y.save(file());
        } catch (IOException ex) {
            module.plugin().getLogger().log(Level.WARNING, "Could not save cooking_feasts.yml", ex);
        }
    }

    void restore() {
        File file = file();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> m : y.getMapList("feasts")) {
            try {
                Feast f = new Feast();
                f.world = UUID.fromString((String) m.get("world"));
                f.x = ((Number) m.get("x")).doubleValue();
                f.y = ((Number) m.get("y")).doubleValue();
                f.z = ((Number) m.get("z")).doubleValue();
                f.yaw = ((Number) m.get("yaw")).floatValue();
                f.meal = (String) m.get("meal");
                f.quality = ((Number) m.get("quality")).doubleValue();
                f.total = ((Number) m.get("total")).intValue();
                f.left = ((Number) m.get("left")).intValue();
                f.owner = UUID.fromString((String) m.get("owner"));
                f.ownerName = (String) m.get("owner_name");
                f.expires = ((Number) m.get("expires")).longValue();
                for (Object o : (List<?>) m.get("eaten")) f.eaten.add(UUID.fromString((String) o));
                if (f.left > 0 && f.expires > System.currentTimeMillis()) feasts.put(f.id, f);
            } catch (RuntimeException ex) {
                module.plugin().getLogger().warning("Skipped a broken feast entry in cooking_feasts.yml");
            }
        }
    }

    /** Shutdown / code reload: write the state and take the entities down. */
    void shutdown() {
        if (!feasts.isEmpty()) save();
        Iterator<Feast> it = feasts.values().iterator();
        while (it.hasNext()) {
            remove(it.next());
            it.remove();
        }
    }
}
