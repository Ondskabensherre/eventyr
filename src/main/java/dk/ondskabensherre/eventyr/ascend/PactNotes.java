package dk.ondskabensherre.eventyr.ascend;

import dk.ondskabensherre.eventyr.Eventyr;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.bukkit.Bukkit;

/**
 * Mirrors each pact as markdown into plugins/Eventyr/pacts/<id>.md (config ascend_forge.notes_dir; empty turns it off)
 * so the server owner can read new requests. Written off the main thread from a
 * snapshot; a failure is only a warning, never a lost pact (the ledger is the source of truth).
 */
final class PactNotes {
    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private PactNotes() {}

    static String when(long ms) {
        return STAMP.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
    }

    static void write(AscendStore.Pact p) {
        String raw = Eventyr.get().getConfig().getString("ascend_forge.notes_dir", "pacts");
        if (raw == null || raw.isBlank()) return;
        String dir = Path.of(raw).isAbsolute() ? raw : Eventyr.get().getDataFolder().toPath().resolve(raw).toString();
        String id = p.id;
        String body = render(p);
        Bukkit.getScheduler().runTaskAsynchronously(Eventyr.get(), () -> {
            try {
                Path folder = Path.of(dir);
                Files.createDirectories(folder);
                Path target = folder.resolve(id + ".md");
                Path temp = folder.resolve(id + ".md.tmp");
                Files.writeString(temp, body, StandardCharsets.UTF_8);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                Eventyr.get().getLogger().warning("Ascend Forge: could not write the pact note for " + id + " to " + dir + ": " + e);
            }
        });
    }

    static String render(AscendStore.Pact p) {
        StringBuilder b = new StringBuilder();
        b.append("---\n")
            .append("pact: ").append(p.id).append('\n')
            .append("player: ").append(p.name).append('\n')
            .append("uuid: ").append(p.uuid).append('\n')
            .append("status: ").append(p.status).append('\n')
            .append("submitted: ").append(when(p.submittedAt)).append('\n')
            .append("due: ").append(when(p.dueAt)).append('\n')
            .append("tags: [eventyr, ascend-pact]\n")
            .append("---\n\n");
        b.append("# Ascension Pact ").append(p.id).append("\n\n");
        b.append("- **Player:** ").append(p.name).append(" (`").append(p.uuid).append("`)\n");
        b.append("- **Submitted:** ").append(when(p.submittedAt)).append(" (").append(ZoneId.systemDefault()).append(")\n");
        b.append("- **Due:** ").append(when(p.dueAt)).append(" (the 12-hour promise)\n");
        b.append("- **Status:** ").append(p.status).append('\n');
        if (p.title != null && !p.title.isBlank()) b.append("- **Book title:** ").append(p.title).append('\n');
        if (p.itemId != null) b.append("- **Item:** `").append(p.itemId).append("`\n");
        b.append("\n## The weapon, in their own words\n\n```text\n")
            .append(p.text().replace("```", "'''"))
            .append("\n```\n\n");
        b.append("## History\n\n");
        for (AscendStore.Note n : p.history) {
            b.append("- ").append(when(n.at)).append(" **").append(n.status).append("**");
            if (n.note != null && !n.note.isBlank()) b.append(": ").append(n.note);
            b.append('\n');
        }
        b.append("\n## For the developers\n\n")
            .append("1. Read the request. Keep to it; tune balance only as far as the owner wants (no admin powers, no instakill-everything, no griefing).\n")
            .append("2. Build it as an item with `\"rarity\": \"ascended\"` in content/items.json, with original 32px art in pack/ and its abilities in code.\n")
            .append("3. Get the owner's approval. `/ascend status ").append(p.id).append(" approved|building [note]` keeps the player informed.\n")
            .append("4. Deploy, then `/ascend deliver ").append(p.id).append(" <item_id>`. The player collects it at the Ascend Forge.\n");
        return b.toString();
    }
}
