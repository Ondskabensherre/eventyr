package dk.ondskabensherre.eventyr.event;

import dk.ondskabensherre.eventyr.mythic.WorldEventFx;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapCursor;
import org.bukkit.map.MapCursorCollection;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.map.MinecraftFont;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** A shared, contextual treasure map; digging the marked surface pays exactly one winner without breaking terrain. */
final class TreasureEvent extends EventRun {
    private Location treasure;
    private MapView view;
    private MapRenderer renderer;
    private boolean claimed;
    private int revealUntil;

    TreasureEvent(WorldEventsModule owner, World world) { super(owner, world, "treasure_hunt"); }
    @Override boolean start() {
        for (Player p : owner.players(world)) { treasure = owner.site(p, 48, 100); if (treasure != null) break; }
        if (treasure == null) return false;
        view = org.bukkit.Bukkit.createMap(world);
        for (MapRenderer old : view.getRenderers()) view.removeRenderer(old);
        view.setScale(MapView.Scale.CLOSE); view.setCenterX(treasure.getBlockX()); view.setCenterZ(treasure.getBlockZ());
        view.setTrackingPosition(false); view.setUnlimitedTracking(false); view.setLocked(true);
        renderer = new MapRenderer(true) {
            private final java.util.Set<java.util.UUID> painted = new java.util.HashSet<>();
            @Override public void render(MapView map, MapCanvas canvas, Player player) {
                // A parchment chart with a north arrow, world coordinates, X and a contextual bearer cursor.
                if (painted.add(player.getUniqueId())) {
                for (int x = 0; x < 128; x++) for (int y = 0; y < 128; y++) canvas.setPixel(x, y, (byte) (x < 4 || y < 4 || x > 123 || y > 123 ? 34 : 10));
                canvas.drawText(10, 9, MinecraftFont.Font, "N ^   TREASURE");
                canvas.drawText(10, 105, MinecraftFont.Font, "X " + treasure.getBlockX());
                canvas.drawText(10, 115, MinecraftFont.Font, "Z " + treasure.getBlockZ());
                }
                MapCursorCollection cursors = new MapCursorCollection();
                cursors.addCursor(new MapCursor((byte) 0, (byte) 0, (byte) 0, MapCursor.Type.RED_X, true));
                if (player.getWorld().equals(world)) {
                    int x = Math.clamp(Math.round((float) (player.getX() - treasure.getX())), -120, 120);
                    int z = Math.clamp(Math.round((float) (player.getZ() - treasure.getZ())), -120, 120);
                    int direction = Math.floorMod(Math.round(player.getYaw() * 16 / 360), 16);
                    cursors.addCursor(new MapCursor((byte) x, (byte) z, (byte) direction, MapCursor.Type.PLAYER, true));
                }
                canvas.setCursors(cursors);
            }
        };
        view.addRenderer(renderer);
        for (Player p : owner.players(world)) giveMap(p);
        announce("A shared treasure chart is available to everyone: /events map. Dig the surface at X to uncover it!");
        return true;
    }

    void giveMap(Player p) {
        if (!participant(p) || done) return;
        for (ItemStack item : p.getInventory().getContents()) if (item != null && token.toString().equals(item.getPersistentDataContainer().get(WorldEventsModule.MAP, PersistentDataType.STRING))) {
            p.sendMessage("You already carry this hunt's treasure map."); return;
        }
        if (p.getInventory().firstEmpty() < 0) { p.sendMessage("Free an inventory slot, then use /events map."); return; }
        ItemStack map = new ItemStack(Material.FILLED_MAP);
        map.editMeta(MapMeta.class, meta -> {
            meta.setMapView(view); meta.displayName(Component.text("Treasure Hunt • Shared Chart"));
            meta.lore(List.of(Component.text("Same X for everyone. First to dig the surface wins."), Component.text("World: " + world.getName())));
            meta.getPersistentDataContainer().set(WorldEventsModule.MAP, PersistentDataType.STRING, token.toString());
        });
        p.getInventory().addItem(map);
    }
    boolean at(Block block) {
        return !done && block.getWorld().equals(world) && block.getX() == treasure.getBlockX() && block.getZ() == treasure.getBlockZ()
                && block.getY() == treasure.getBlockY() - 1;
    }
    @Override void dig(Player p, Block block) {
        if (claimed || !at(block) || !near(p, treasure, 5)) return;
        claimed = true;
        revealUntil = seconds + 4;
        reward(p);
        block(treasure.clone().add(0, 0.6, 0), Material.GOLD_BLOCK, 1.3f, 0.9f, 1.3f, 0xFFD45C);
        WorldEventFx.impact(treasure, 0xFFD45C);
        world.playSound(treasure, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 1);
        announce(p.getName() + " unearthed the treasure and won the Treasure Hunt Event Crate!");
    }
    @Override void second() {
        if (claimed) { if (seconds >= revealUntil) finish("The Treasure Hunt is complete."); return; }
        if (!treasure.isChunkLoaded()) { finish("The treasure hunt ended as its site unloaded."); return; }
        if (seconds >= owner.duration(id, 600)) { finish("The treasure slipped beyond reach. No one claimed it this time."); return; }
        if (seconds % 60 == 0) announce("Treasure Hunt is still open! /events map — first to dig at X wins.");
        // A local shimmer identifies the exact block when a hunter gets close.
        if (owner.players(world).stream().anyMatch(p -> near(p, treasure, 12))) WorldEventFx.ring(treasure.clone().add(0, 0.1, 0), 0.7, 8, 0xFFD45C);
    }
    @Override void close() {
        if (view != null && renderer != null) view.removeRenderer(renderer);
        super.close();
    }
}
