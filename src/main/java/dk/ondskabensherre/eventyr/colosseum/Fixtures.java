package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.Keys;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;

/**
 * The clickable and floating-text parts of the Colosseum: the Herald's Brazier and the Descend sigil on the arena,
 * the gate on the ground with its title and the leaderboard. Non-persistent; re-created when their chunk is loaded.
 */
final class Fixtures {

    static final NamespacedKey ROLE = Keys.key("colosseum_fixture");

    private final ArenaShape shape;
    private Interaction brazier, descend, standsDescend, gate, shrine;
    private TextDisplay brazierText, descendText, standsText, gateTitle, board, shrineText;

    Fixtures(ArenaShape shape) {
        this.shape = shape;
    }

    static String role(Entity e) {
        return e.getPersistentDataContainer().get(ROLE, PersistentDataType.STRING);
    }

    /** Spawns whatever is missing in loaded chunks and refreshes the texts. */
    void ensure(Component brazierLine, Component boardText) {
        Location c = shape.center();
        if (loaded(c)) {
            if (!valid(brazier)) brazier = interaction(c.clone().add(0, -0.05, 0), 2.6f, 4.4f, "brazier");
            if (!valid(brazierText)) brazierText = text(c.clone().add(0, 5.2, 0), 1.2f);
            brazierText.text(brazierLine);
            Location pad = shape.descendPad();
            if (!valid(descend)) descend = interaction(pad.clone().add(0, -0.05, 0), 2.2f, 1.2f, "descend");
            if (!valid(descendText)) {
                descendText = text(pad.clone().add(0, 1.4, 0), 0.9f);
                descendText.text(Component.text("Descend to the Gate", net.kyori.adventure.text.format.TextColor.color(0xFFD45A))
                        .append(Component.newline()).append(Component.text("right-click", net.kyori.adventure.text.format.TextColor.color(0xA0A0A0))));
            }
        }
        Location stand = shape.spectatorSpot();
        if (loaded(stand)) {
            if (!valid(standsDescend)) standsDescend = interaction(stand.clone().add(0, -0.05, 2), 1.6f, 1.2f, "descend");
            if (!valid(standsText)) {
                standsText = text(stand.clone().add(0, 1.4, 2), 0.8f);
                standsText.text(Component.text("Descend to the Gate", net.kyori.adventure.text.format.TextColor.color(0xFFD45A)));
            }
        }
        Location g = shape.gateBlock();
        if (loaded(g)) {
            if (!valid(gate)) gate = interaction(g.clone().add(0, -0.05, 0), 2.4f, 3.2f, "gate");
            if (!valid(gateTitle)) {
                gateTitle = text(g.clone().add(0, 3.6, 0), 1.6f);
                gateTitle.text(Component.text("THE COLOSSEUM", net.kyori.adventure.text.format.TextColor.color(0xFFC94A))
                        .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                        .append(Component.newline())
                        .append(Component.text("Right-click the gate to ascend", net.kyori.adventure.text.format.TextColor.color(0xD0D0D0))));
            }
            if (!valid(board)) board = text(new Location(g.getWorld(), shape.gx - 3.5, shape.gy + 3.4, shape.gz + 0.5), 1.0f);
            board.text(boardText);
            // task 67: the Laurel Shrine (shop) on the gate platform
            Location sh = new Location(g.getWorld(), shape.gx + 0.5, shape.gy + 1, shape.gz + 3.5);
            if (!valid(shrine)) shrine = interaction(sh, 1.4f, 2.2f, "shrine");
            if (!valid(shrineText)) {
                shrineText = text(sh.clone().add(0, 2.5, 0), 1.0f);
                shrineText.text(Component.text("Laurel Shrine", net.kyori.adventure.text.format.TextColor.color(0x9FE07A))
                        .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD).append(Component.newline())
                        .append(Component.text("spend Laurel Tokens - right-click", net.kyori.adventure.text.format.TextColor.color(0xD0D0D0))));
            }
        }
    }

    void setBrazierText(Component line) {
        if (valid(brazierText)) brazierText.text(line);
    }

    void remove() {
        for (Entity e : new Entity[]{brazier, descend, standsDescend, gate, shrine, brazierText, descendText, standsText, gateTitle, board, shrineText}) if (valid(e)) e.remove();
        brazier = descend = standsDescend = gate = shrine = null;
        brazierText = descendText = standsText = gateTitle = board = shrineText = null;
    }

    private static boolean loaded(Location l) {
        return l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4);
    }

    private static boolean valid(Entity e) {
        return e != null && e.isValid();
    }

    private Interaction interaction(Location at, float width, float height, String role) {
        return at.getWorld().spawn(at, Interaction.class, i -> {
            i.setPersistent(false);
            i.setInteractionWidth(width);
            i.setInteractionHeight(height);
            i.setResponsive(true);
            i.getPersistentDataContainer().set(ROLE, PersistentDataType.STRING, role);
        });
    }

    private TextDisplay text(Location at, float scale) {
        return at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setBillboard(Display.Billboard.CENTER);
            d.setBackgroundColor(Color.fromARGB(110, 0, 0, 0));
            d.setShadowed(true);
            d.setViewRange(1.5f);
            d.setLineWidth(260);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.Quaternionf(),
                    new org.joml.Vector3f(scale, scale, scale), new org.joml.Quaternionf()));
            d.getPersistentDataContainer().set(ROLE, PersistentDataType.STRING, "text");
        });
    }
}
