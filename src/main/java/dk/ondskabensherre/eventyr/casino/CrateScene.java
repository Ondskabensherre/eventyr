package dk.ondskabensherre.eventyr.casino;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Three shared item reels and one label per opening; at most six simultaneous openings in CrateModule. */
final class CrateScene {
    private static final Sound[] OPEN = {Sound.BLOCK_CHEST_OPEN, Sound.BLOCK_AMETHYST_BLOCK_RESONATE,
            Sound.BLOCK_ENCHANTMENT_TABLE_USE, Sound.BLOCK_BEACON_ACTIVATE, Sound.ENTITY_WITHER_SPAWN};
    private static final Sound[] REVEAL = {Sound.ENTITY_EXPERIENCE_ORB_PICKUP, Sound.ENTITY_PLAYER_LEVELUP,
            Sound.UI_TOAST_CHALLENGE_COMPLETE, Sound.ITEM_TOTEM_USE, Sound.BLOCK_END_PORTAL_SPAWN};
    private final Location at;
    private final CrateModule.Look look;
    private final ItemStack winner;
    private final Inventory inv;
    private final List<Entity> entities = new ArrayList<>();
    private final List<ItemDisplay> reels = new ArrayList<>();
    final Runnable done;
    UUID payment;
    UUID owner;
    boolean external;
    private int age, next;
    private TextDisplay label;

    CrateScene(Location at, CrateModule.Look look, ItemStack winner, Inventory inv, Runnable done) {
        this.at = at; this.look = look; this.winner = winner.clone(); this.inv = inv; this.done = done;
    }

    boolean inChunk(org.bukkit.Chunk chunk) {
        return at.getWorld().equals(chunk.getWorld()) && at.getBlockX() >> 4 == chunk.getX() && at.getBlockZ() >> 4 == chunk.getZ();
    }

    boolean tick() {
        // Never force a chunk to load for an animation; its journaled reward can still be delivered.
        if (!at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return false;
        int duration = external ? 220 : look.tier().ticks;
        if (age == 0) {
            if (!external) for (int i = 0; i < 9; i++) inv.setItem(9 + i, preview(look.pool().get(i % look.pool().size())));
            for (int i = 0; i < 3; i++) {
                final int column = i;
                ItemDisplay reel = at.getWorld().spawn(at.clone().add((i - 1) * 0.9, 1.3, 0), ItemDisplay.class, d -> {
                    d.setPersistent(false); d.setBillboard(Display.Billboard.CENTER);
                    d.setBrightness(new Display.Brightness(15, 15)); d.setViewRange(0.7f);
                    d.setItemStack(preview(look.pool().get(column % look.pool().size())));
                });
                reels.add(reel); entities.add(reel);
            }
            label = at.getWorld().spawn(at.clone().add(0, 2.2, 0), TextDisplay.class, d -> {
                d.setPersistent(false); d.setBillboard(Display.Billboard.CENTER); d.setViewRange(0.7f);
                d.text(Component.text(look.name() + " | " + look.tier().label(), TextColor.color(look.color())));
            });
            entities.add(label);
            sound(OPEN[look.tier().ordinal()], 0.8f, 0.85f);
        }
        if (age < duration && age >= next) {
            if (!external) {
                for (int i = 0; i < 8; i++) inv.setItem(9 + i, inv.getItem(10 + i));
                ItemStack icon = look.pool().get(ThreadLocalRandom.current().nextInt(look.pool().size()));
                inv.setItem(17, preview(icon));
            }
            for (int i = 0; i < reels.size(); i++) {
                ItemStack icon = inv.getItem(12 + i);
                if (icon != null) reels.get(i).setItemStack(preview(icon));
            }
            sound(Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 1.9f - 1.1f * age / duration);
            next = age + 1 + (age * age / Math.max(1, duration * 5));
        }
        if (age < duration && age % 4 == 0) particles();
        if (age == duration) {
            if (!external) inv.setItem(13, preview(winner));
            reels.get(1).setItemStack(preview(winner));
            reels.get(1).setGlowing(true); reels.get(1).setGlowColorOverride(Color.fromRGB(look.color()));
            label.text(Component.text(look.name() + "\n", TextColor.color(look.color())).append(winner.effectiveName()));
            sound(REVEAL[look.tier().ordinal()], 0.9f, 1.0f);
            for (Player p : viewers()) p.spawnParticle(Particle.FIREWORK, at.clone().add(0, 1.3, 0), 12 + look.tier().ordinal() * 8, 0.6, 0.7, 0.6, 0.05);
        }
        return ++age < duration + 30;
    }

    private void particles() {
        int tier = look.tier().ordinal();
        List<Player> viewers = viewers();
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(look.color()), 0.9f + tier * 0.15f);
        // Common: a low ring. Rare: a rising helix. Epic: counter-rotating rings.
        // Legendary: a golden crown. Mythic: five orbiting planes and a vertical beacon.
        for (int ring = 0; ring < look.tier().rings; ring++) for (int point = 0; point < 8; point++) {
            double a = point * Math.PI / 4 + age * 0.09 * (ring % 2 == 0 ? 1 : -1);
            double radius = 0.65 + ring * 0.2;
            double y = switch (look.tier()) {
                case COMMON -> 0.2;
                case RARE -> (age * 0.035 + point * 0.15) % 2;
                case EPIC -> 0.4 + ring * 0.5;
                case LEGENDARY -> 1.2 + Math.abs(Math.sin(a * 3)) * 0.6 + ring * 0.1;
                case MYTHIC -> 1.2 + Math.sin(a + ring) * radius;
            };
            Location dot = at.clone().add(Math.cos(a) * radius, y, Math.sin(a) * radius);
            for (Player p : viewers) p.spawnParticle(Particle.DUST, dot, 1, 0, 0, 0, 0, dust);
        }
        if (look.tier() == CrateLoot.Tier.MYTHIC) for (Player p : viewers)
            p.spawnParticle(Particle.END_ROD, at.clone().add(0, 2, 0), 4, 0.05, 1.8, 0.05, 0.02);
    }

    private List<Player> viewers() {
        return at.getWorld().getPlayers().stream().filter(p -> p.getLocation().distanceSquared(at) <= 24 * 24).toList();
    }
    private void sound(Sound sound, float volume, float pitch) {
        for (Player p : viewers()) p.playSound(at, sound, volume, pitch);
    }
    static ItemStack preview(ItemStack stack) {
        ItemStack icon = stack.clone();
        icon.editPersistentDataContainer(pdc -> pdc.remove(Keys.ITEM_ID));
        return icon;
    }
    void clear() { entities.forEach(Entity::remove); entities.clear(); reels.clear(); }
}
