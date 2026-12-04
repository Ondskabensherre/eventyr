package dk.ondskabensherre.eventyr.verity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verity: a floating orb that answers players' questions about Eventyr. A chat line starting with "verity" (or
 * /verity &lt;question&gt;) is written to verity/questions.jsonl together with the last chat lines; the local bridge
 * (tools/verity/verity_bridge.py) asks Claude with read-only access to the public wiki and appends the reply to
 * verity/answers.jsonl, which this module reads and posts in chat while the orb lights up.
 * The orb's entities are not persistent: they are rebuilt whenever its chunk is loaded and removed on disable.
 */
public final class VerityModule implements Module, Listener {

    static final TextColor VIOLET = TextColor.color(0xC9A2FF);
    private static final Pattern ASK = Pattern.compile("^\\s*@?(?:hey\\s+)?verity\\b[\\s,:!?.-]*(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final String TAG = "eventyr_verity";
    private static final long COOLDOWN_MS = 20_000;
    private static final int MAX_PENDING = 4, CHAT_LINES = 30, MAX_QUESTION = 240;

    private Path dir, questions, answers, chat, orbFile;
    private final Deque<String> recent = new ArrayDeque<>();
    private final Map<UUID, Long> lastAsk = new HashMap<>();
    private final Map<String, String> pending = new HashMap<>();   // question id -> asker name
    private long answerOffset;
    private Location orb;
    private ItemDisplay ball;
    private TextDisplay label;
    private Interaction hitbox;
    private BukkitTask task;
    private int age, thinkingUntil, glowUntil;

    @Override
    public void enable() {
        dir = Eventyr.get().getDataFolder().toPath().resolve("verity");
        questions = dir.resolve("questions.jsonl");
        answers = dir.resolve("answers.jsonl");
        chat = dir.resolve("chat.txt");
        orbFile = dir.resolve("orb.txt");
        try {
            Files.createDirectories(dir);
            answerOffset = Files.exists(answers) ? Files.size(answers) : 0;   // never replay old answers
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("Verity: could not prepare " + dir + ": " + e);
        }
        orb = loadOrb();
        Bukkit.getPluginManager().registerEvents(this, Eventyr.get());
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.verity.VerityModule").runTaskTimer(Eventyr.get(), this::tick, 20L, 2L);
        CommandHub.register(Commands.literal("verity")
                .executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(help());
                    return 1;
                })
                .then(Commands.literal("here").requires(s -> s.getSender().hasPermission("eventyr.admin"))
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player p) moveOrb(p);
                            return 1;
                        }))
                .then(Commands.argument("question", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            if (ctx.getSource().getSender() instanceof Player p) ask(p, StringArgumentType.getString(ctx, "question"));
                            return 1;
                        })), "Ask Verity a question about Eventyr");
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        removeOrb();
    }

    // ------------------------------------------------------------------ asking

    private static Component help() {
        return Component.text("✦ Verity ", VIOLET).decorate(TextDecoration.BOLD)
                .append(Component.text("knows the Eventyr wiki. Ask in chat: ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text("verity how do I ride the sky train?", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                .append(Component.text(" (or /verity <question>). Verity reads the last few chat lines to understand the question.",
                        NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        String name = e.getPlayer().getName();
        synchronized (recent) {
            recent.addLast(name + ": " + text);
            while (recent.size() > CHAT_LINES) recent.removeFirst();
        }
        Matcher m = ASK.matcher(text);
        if (!m.matches()) return;
        String q = m.group(1).trim();
        Player p = e.getPlayer();
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.verity.VerityModule").runTask(Eventyr.get(), () -> {
            if (q.isEmpty()) p.sendMessage(help());
            else ask(p, q);
        });
    }

    private void ask(Player p, String question) {
        long now = System.currentTimeMillis();
        Long last = lastAsk.get(p.getUniqueId());
        if (last != null && now - last < COOLDOWN_MS) {
            p.sendActionBar(Component.text("Verity is still thinking about your last question.", VIOLET));
            return;
        }
        if (pending.size() >= MAX_PENDING) {
            p.sendActionBar(Component.text("Verity has a lot of questions right now. Try again in a moment.", VIOLET));
            return;
        }
        if (question.length() > MAX_QUESTION) question = question.substring(0, MAX_QUESTION);
        lastAsk.put(p.getUniqueId(), now);
        String id = Long.toString(now, 36) + Integer.toString(p.getName().hashCode() & 0xFFF, 36);
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("name", p.getName());
        o.addProperty("question", question);
        o.addProperty("world", p.getWorld().getName());
        Location l = p.getLocation();
        o.addProperty("pos", l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ());
        o.addProperty("time", now);
        StringBuilder ctx = new StringBuilder();
        synchronized (recent) {
            for (String s : recent) ctx.append(s).append('\n');
        }
        o.addProperty("recent_chat", ctx.toString());
        try {
            Files.writeString(questions, o + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            Files.writeString(chat, ctx.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            p.sendMessage(Component.text("Verity could not hear that (" + ex.getMessage() + ").", NamedTextColor.RED));
            return;
        }
        pending.put(id, p.getName());
        thinkingUntil = age + 20 * 60;
        p.sendActionBar(Component.text("✦ Verity is thinking...", VIOLET));
    }

    // ------------------------------------------------------------------ answers

    private void readAnswers() {
        if (pending.isEmpty() && age % 40 != 0) return;
        try {
            if (!Files.exists(answers)) return;
            long size = Files.size(answers);
            if (size < answerOffset) answerOffset = 0;   // the bridge started a new file
            if (size == answerOffset) return;
            String chunk;
            try (RandomAccessFile f = new RandomAccessFile(answers.toFile(), "r")) {
                f.seek(answerOffset);
                byte[] b = new byte[(int) Math.min(size - answerOffset, 256_000)];
                f.readFully(b);
                int end = new String(b, StandardCharsets.UTF_8).lastIndexOf('\n');
                if (end < 0) return;   // half-written line: wait
                chunk = new String(b, StandardCharsets.UTF_8).substring(0, end + 1);
                answerOffset += chunk.getBytes(StandardCharsets.UTF_8).length;
            }
            for (String line : chunk.split("\n")) {
                if (line.isBlank()) continue;
                try {
                    JsonObject a = JsonParser.parseString(line).getAsJsonObject();
                    String id = a.get("id").getAsString();
                    String who = pending.remove(id);
                    if (who == null) continue;
                    say(who, a.get("answer").getAsString());
                } catch (RuntimeException bad) {
                    Eventyr.get().getLogger().warning("Verity: bad answer line: " + bad);
                }
            }
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("Verity: could not read answers: " + e);
        }
        if (pending.isEmpty()) thinkingUntil = 0;
    }

    private void say(String to, String answer) {
        answer = answer.replaceAll("[\\r\\n]+", " ").trim();
        if (answer.length() > 600) answer = answer.substring(0, 597) + "...";
        Bukkit.broadcast(Component.text("✦ Verity ", VIOLET).decorate(TextDecoration.BOLD)
                .append(Component.text("› " + to + ": ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                .append(Component.text(answer, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false)));
        glowUntil = age + 30;
        if (ball != null && ball.isValid()) {
            Location c = ball.getLocation();
            c.getWorld().spawnParticle(Particle.END_ROD, c, 24, 0.3, 0.3, 0.3, 0.06);
            c.getWorld().playSound(c, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f, 1.4f);
        }
        Player p = Bukkit.getPlayerExact(to);
        if (p != null) p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.6f);
    }

    // ------------------------------------------------------------------ the orb

    private Location loadOrb() {
        try {
            if (Files.exists(orbFile)) {
                String[] a = Files.readString(orbFile).trim().split("\\s+");
                World w = Bukkit.getWorld(a[0]);
                if (w != null) return new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]));
            }
        } catch (IOException | RuntimeException e) {
            Eventyr.get().getLogger().warning("Verity: orb.txt unreadable, using the world spawn: " + e);
        }
        World w = Bukkit.getWorlds().getFirst();
        return w.getSpawnLocation().toCenterLocation().add(2, 1.6, 0);
    }

    private void moveOrb(Player p) {
        Location l = p.getLocation().toBlockLocation().add(0.5, 2.2, 0.5);
        try {
            Files.writeString(orbFile, String.format(Locale.ROOT, "%s %.2f %.2f %.2f", l.getWorld().getName(), l.getX(), l.getY(), l.getZ()));
        } catch (IOException e) {
            p.sendMessage(Component.text("Could not save the orb's place: " + e.getMessage(), NamedTextColor.RED));
            return;
        }
        removeOrb();
        orb = l;
        p.sendMessage(Component.text("Verity's orb now floats here.", VIOLET));
    }

    private void spawnOrb() {
        World w = orb.getWorld();
        ball = w.spawn(orb, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(TAG);
            d.setItemStack(new ItemStack(Material.HEART_OF_THE_SEA));
            d.setBillboard(Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setGlowing(true);
            d.setGlowColorOverride(Color.fromRGB(0xB38CFF));
            d.setTeleportDuration(2);
            d.setInterpolationDuration(2);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.9f, 0.9f, 0.9f), new AxisAngle4f()));
        });
        label = w.spawn(orb.clone().add(0, 0.85, 0), TextDisplay.class, t -> {
            t.setPersistent(false);
            t.addScoreboardTag(TAG);
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setBackgroundColor(Color.fromARGB(90, 20, 10, 40));
            t.text(Component.text("✦ Verity ✦", VIOLET).decorate(TextDecoration.BOLD)
                    .append(Component.newline())
                    .append(Component.text("Type ", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("verity <question>", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false))
                    .append(Component.text(" in chat", NamedTextColor.GRAY).decoration(TextDecoration.BOLD, false)));
        });
        hitbox = w.spawn(orb.clone().add(0, -0.5, 0), Interaction.class, i -> {
            i.setPersistent(false);
            i.addScoreboardTag(TAG);
            i.setInteractionWidth(1.0f);
            i.setInteractionHeight(1.0f);
            i.setResponsive(true);
        });
    }

    private void removeOrb() {
        for (Entity e : new Entity[]{ball, label, hitbox}) if (e != null && e.isValid()) e.remove();
        ball = null;
        label = null;
        hitbox = null;
        if (orb != null && orb.isChunkLoaded()) {
            for (Entity e : orb.getWorld().getNearbyEntities(orb, 3, 3, 3)) if (e.getScoreboardTags().contains(TAG)) e.remove();
        }
    }

    @EventHandler
    public void onTouch(PlayerInteractEntityEvent e) {
        if (!e.getRightClicked().getScoreboardTags().contains(TAG)) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(help());
        e.getPlayer().playSound(e.getPlayer().getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, 1.5f);
    }

    private void tick() {
        age += 2;
        readAnswers();
        if (orb == null || orb.getWorld() == null) return;
        if (!orb.isChunkLoaded()) {
            ball = null;
            label = null;
            hitbox = null;
            return;
        }
        if (ball == null || !ball.isValid()) {
            if (age % 40 != 0) return;
            removeOrb();
            spawnOrb();
        }
        boolean near = false;
        for (Player p : orb.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(orb) < 48 * 48) {
                near = true;
                break;
            }
        }
        if (!near) return;
        double bob = Math.sin(age * 0.05) * 0.12;
        Location at = orb.clone().add(0, bob, 0);
        at.setYaw((age * 3) % 360);
        ball.teleport(at);
        boolean thinking = age < thinkingUntil;
        if (thinking && age % 4 == 0) {
            double a = age * 0.3;
            orb.getWorld().spawnParticle(Particle.WITCH, orb.clone().add(Math.cos(a) * 0.7, bob + 0.1, Math.sin(a) * 0.7), 1, 0, 0, 0, 0);
        } else if (age % 20 == 0) {
            orb.getWorld().spawnParticle(Particle.END_ROD, orb.clone().add(0, bob, 0), 1, 0.35, 0.35, 0.35, 0.005);
        }
        if (age < glowUntil && age % 4 == 0) {
            orb.getWorld().spawnParticle(Particle.DUST, orb.clone().add(0, bob, 0), 4, 0.4, 0.4, 0.4, 0,
                    new Particle.DustOptions(Color.fromRGB(0xC9A2FF), 1.2f));
        }
    }
}
