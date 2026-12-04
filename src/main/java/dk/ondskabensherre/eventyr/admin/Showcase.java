package dk.ondskabensherre.eventyr.admin;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.rig.Rig;
import dk.ondskabensherre.eventyr.rig.RigModule;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * /showcase build: a sky island (admin preview) with every animated rig cycling its clips, every item and material
 * on display, and barrels holding one of each item to take. /showcase clear removes it. Nothing is persistent.
 */
public final class Showcase implements Module {

    static final String TAG = "eventyr_showcase";
    static final int X0 = -520, Y = 200, Z0 = -460;
    private final List<Rig> rigs = new ArrayList<>();
    private final List<Entity> spawned = new ArrayList<>();
    private BukkitTask cycler;

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("showcase")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .then(Commands.literal("build").executes(ctx -> {
                    int n = build(Bukkit.getWorlds().getFirst());
                    ctx.getSource().getSender().sendMessage(Component.text("Showcase built at " + X0 + " " + (Y + 1) + " " + Z0
                            + " (" + n + " things). /tp @s " + X0 + " " + (Y + 2) + " " + (Z0 - 4), NamedTextColor.GREEN));
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    clear();
                    ctx.getSource().getSender().sendMessage(Component.text("Showcase cleared.", NamedTextColor.GREEN));
                    return 1;
                })), "Admin preview island with every rig, item and material");
    }

    @Override
    public void disable() {
        clear();
    }

    private void clear() {
        if (cycler != null) cycler.cancel();
        cycler = null;
        for (Entity e : spawned) if (e.isValid()) e.remove();
        spawned.clear();
        rigs.clear();
    }

    private <T extends Entity> T keep(T e) {
        e.setPersistent(false);
        e.addScoreboardTag(TAG);
        spawned.add(e);
        return e;
    }

    private TextDisplay label(Location at, String text, NamedTextColor color, float scale) {
        return keep(at.getWorld().spawn(at, TextDisplay.class, t -> {
            t.text(Component.text(text, color));
            t.setBillboard(Display.Billboard.CENTER);
            t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(scale), new Quaternionf()));
        }));
    }

    int build(World w) {
        clear();
        RigModule rm = RigModule.get();
        List<String> rigIds = rm == null ? List.of() : new ArrayList<>(rm.ids());
        java.util.Collections.sort(rigIds);
        List<ItemDef> items = new ArrayList<>(Eventyr.get().content().items.values());
        items.sort(java.util.Comparator.comparing((ItemDef d) -> d.type == null ? "" : d.type).thenComparing(d -> d.id));
        List<MaterialDef> mats = new ArrayList<>(Eventyr.get().content().materials.values());
        int rigCols = 10, rigGap = 9;
        int rigRows = (rigIds.size() + rigCols - 1) / rigCols;
        int itemCols = 24;
        int itemRows = (items.size() + mats.size() + itemCols - 1) / itemCols;
        int width = rigCols * rigGap + 8;
        int depth = rigRows * rigGap + 10 + itemRows * 2 + 12;
        // floor
        for (int x = -4; x < width; x++)
            for (int z = -6; z < depth; z++) {
                for (int cx = (X0 + x) >> 4, cz = (Z0 + z) >> 4, i = 0; i < 1; i++) w.getChunkAt(cx, cz).load(true);
                Block b = w.getBlockAt(X0 + x, Y, Z0 + z);
                boolean line = x % rigGap == 0 || z % 2 == 0 && z > rigRows * rigGap + 8;
                b.setType(x == -4 || z == -6 || x == width - 1 || z == depth - 1 ? Material.POLISHED_BLACKSTONE_BRICKS
                        : line ? Material.SMOOTH_QUARTZ : Material.CALCITE, false);
                if ((x + z) % 12 == 0) w.getBlockAt(X0 + x, Y - 1, Z0 + z).setType(Material.SHROOMLIGHT, false);
            }
        label(new Location(w, X0 + width / 2.0, Y + 6, Z0 - 3), "EVENTYR SHOWCASE", NamedTextColor.GOLD, 4f);
        // rigs: every model, cycling through its animations
        for (int i = 0; i < rigIds.size(); i++) {
            String id = rigIds.get(i);
            Location at = new Location(w, X0 + 4.5 + (i % rigCols) * rigGap, Y + 1, Z0 + 3.5 + (i / rigCols) * rigGap, 180, 0);
            ArmorStand stand = keep(w.spawn(at, ArmorStand.class, a -> {
                a.setGravity(false);
                a.setInvisible(true);
                a.setInvulnerable(true);
                a.setAI(false);
            }));
            Rig r = rm.spawn(id, stand, 1f);
            if (r != null) rigs.add(r);
            label(at.clone().add(0, 5.2, 0), id.replace('_', ' '), NamedTextColor.YELLOW, 1.2f);
        }
        // items and materials on display, labelled
        int zItems = rigRows * rigGap + 10;
        label(new Location(w, X0 + width / 2.0, Y + 4, Z0 + zItems - 2), "ITEMS & MATERIALS (barrels at the end hold one of each)", NamedTextColor.AQUA, 2f);
        List<ItemStack> all = new ArrayList<>();
        int k = 0;
        for (ItemDef d : items) all.add(show(w, k++, itemCols, zItems, d.id, d.name, color(d.rarity)));
        for (MaterialDef m : mats) all.add(show(w, k++, itemCols, zItems, m.id, m.id.replace('_', ' '), NamedTextColor.GRAY));
        // barrels with one of each
        int zb = zItems + itemRows * 2 + 4;
        for (int b = 0; b * 27 < all.size(); b++) {
            Block blk = w.getBlockAt(X0 + 2 + b, Y + 1, Z0 + zb);
            blk.setType(Material.BARREL, false);
            if (blk.getState() instanceof Barrel barrel) {
                barrel.customName(Component.text("Showcase " + (b + 1)));
                barrel.update(true, false);
                barrel = (Barrel) blk.getState();
                for (int s = 0; s < 27 && b * 27 + s < all.size(); s++) {
                    ItemStack it = all.get(b * 27 + s);
                    if (it != null) barrel.getInventory().setItem(s, it.clone());
                }
            }
        }
        startCycler();
        return rigIds.size() + all.size();
    }

    private ItemStack show(World w, int k, int cols, int zItems, String id, String name, NamedTextColor color) {
        ItemStack stack;
        try {
            stack = ItemModule.get().template(id, 1);
        } catch (Exception e) {
            stack = null;
        }
        if (stack == null) return null;
        if (Eventyr.get().content().mythics.containsKey(id)) stack = ItemModule.preview(stack);
        Location at = new Location(w, X0 + 1.5 + (k % cols) * 3.5, Y + 1.6, Z0 + zItems + (k / cols) * 2.0 + 0.5);
        ItemStack s = stack;
        keep(w.spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(s);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
            d.setBillboard(Display.Billboard.VERTICAL);
            d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1.6f), new Quaternionf()));
        }));
        label(at.clone().add(0, 0.75, 0), name == null ? id : name, color, 0.55f);
        return stack;
    }

    private static NamedTextColor color(String rarity) {
        return switch (rarity == null ? "" : rarity) {
            case "uncommon" -> NamedTextColor.GREEN;
            case "rare" -> NamedTextColor.BLUE;
            case "epic" -> NamedTextColor.LIGHT_PURPLE;
            case "legendary" -> NamedTextColor.GOLD;
            case "mythic" -> NamedTextColor.RED;
            case "secret" -> NamedTextColor.DARK_RED;
            default -> NamedTextColor.WHITE;
        };
    }

    /** Every 4 s each rig plays its next clip, so every animation can be seen. */
    private void startCycler() {
        int[] step = {0};
        cycler = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.admin.Showcase").runTaskTimer(Eventyr.get(), () -> {
            step[0]++;
            for (Rig r : rigs) {
                if (!r.valid()) continue;
                List<String> clips = new ArrayList<>(r.clips());
                java.util.Collections.sort(clips);
                clips.removeIf(c -> c.equals("death") || c.equals("vanish"));
                if (clips.isEmpty()) continue;
                r.playFor(clips.get(step[0] % clips.size()), 70);
            }
        }, 20, 80);
    }
}
