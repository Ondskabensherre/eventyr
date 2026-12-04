package dk.ondskabensherre.eventyr.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.packs.ResourcePack;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/**
 * Gets the Eventyr resource pack onto every client.
 *
 * <p>Server mode (config resource_pack.url empty, the default): the server's own pack from server.properties is used
 * (exaroton hosts it). The server sends it on join; {@code /eventyr reload pack} re-reads server.properties and makes
 * every online player reload it under a new pack id. If the file changed since startup, joining players get the
 * fresh pack too until the next restart.
 *
 * <p>Hosted mode (resource_pack.url set): the plugin sends that pack on join with a stable id per sha1;
 * {@code /eventyr reload pack} hashes resource_pack.local_zip, uploads it as a GitHub release asset when
 * resource_pack.github.token and repo are set, stores url/sha1 in the config and pushes it with a new id.
 */
public final class ResourcePackModule implements Module, Listener {

    private static final TextColor GOLD = TextColor.color(0xFFC94A);
    private static final String STATE_FILE = "pack-state.properties";

    /** The pack the plugin itself sends (hosted mode, or a refreshed server pack); null = leave it to the server. */
    private volatile Pack active;
    /** Ids this plugin (or the server) may have given clients, removed before pushing a new one. */
    private final java.util.Set<UUID> sent = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile boolean busy;

    record Pack(UUID id, String url, String sha1, boolean required, String prompt) {}

    public static ResourcePackModule get() {
        return Eventyr.get().module(ResourcePackModule.class);
    }

    @Override
    public void enable() {
        FileConfiguration cfg = Eventyr.get().getConfig();
        String url = cfg.getString("resource_pack.url", "");
        if (url != null && !url.isBlank()) {
            String sha1 = cfg.getString("resource_pack.sha1", "");
            active = new Pack(stableId(url, sha1), url, sha1, cfg.getBoolean("resource_pack.required", true),
                    cfg.getString("resource_pack.prompt", ""));
            ResourcePack server = Bukkit.getServer().getServerResourcePack();
            if (server != null) {
                Eventyr.get().getLogger().warning("Both server.properties and config resource_pack.url set a resource pack; "
                        + "clients get both. Clear one of them.");
            }
        } else {
            active = loadRefreshedServerPack();
            if (Bukkit.getServer().getServerResourcePack() == null && active == null) {
                Eventyr.get().getLogger().warning("No resource pack is configured: set resource-pack (and resource-pack-sha1) in "
                        + "server.properties (exaroton: Options > Resource pack) or resource_pack.url in plugins/Eventyr/config.yml.");
            }
        }
        if (active != null) sent.add(active.id());
        ResourcePack server = Bukkit.getServer().getServerResourcePack();
        if (server != null) sent.add(server.getId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Pack p = active;
        if (p == null) return;
        Player player = e.getPlayer();
        ResourcePack server = Bukkit.getServer().getServerResourcePack();
        boolean hosted = !Eventyr.get().getConfig().getString("resource_pack.url", "").isBlank();
        if (!hosted && server != null) player.removeResourcePacks(server.getId());
        send(player, p);
    }

    /** One line for /eventyr status. */
    public String describe() {
        Pack p = active;
        ResourcePack server = Bukkit.getServer().getServerResourcePack();
        if (p != null) return p.url() + " (sha1 " + (p.sha1().isEmpty() ? "none" : p.sha1()) + ", sent by Eventyr)";
        if (server != null) return server.getUrl() + " (sha1 " + (server.getHash() == null || server.getHash().isEmpty() ? "none" : server.getHash()) + ", server.properties)";
        return "none configured";
    }

    // ------------------------------------------------------------------ reload

    /** /eventyr reload pack. Network and file work run off the main thread; players are updated on it. */
    public void reload(CommandSender sender) {
        if (busy) {
            sender.sendMessage(Component.text("A pack reload is already running.", NamedTextColor.YELLOW));
            return;
        }
        FileConfiguration cfg = Eventyr.get().getConfig();
        String url = cfg.getString("resource_pack.url", "");
        String token = cfg.getString("resource_pack.github.token", "");
        String repo = cfg.getString("resource_pack.github.repo", "");
        boolean github = !token.isBlank() && !repo.isBlank();
        if (url.isBlank() && !github) {
            reloadServerPack(sender);
            return;
        }
        busy = true;
        Path zip = Path.of(cfg.getString("resource_pack.local_zip", "plugins/Eventyr/Eventyr-pack.zip"));
        String tag = cfg.getString("resource_pack.github.tag", "eventyr-pack");
        boolean required = cfg.getBoolean("resource_pack.required", true);
        String prompt = cfg.getString("resource_pack.prompt", "");
        String oldSha = cfg.getString("resource_pack.sha1", "");
        CompletableFuture.supplyAsync(() -> {
            String sha1;
            if (Files.isRegularFile(zip)) {
                sha1 = sha1(zip);
            } else if (!github) {
                log(sender, "No zip at " + zip.toAbsolutePath() + "; re-sending " + url + " with the stored sha1.");
                sha1 = oldSha;
            } else {
                throw new IllegalStateException("No zip at " + zip.toAbsolutePath() + " to upload");
            }
            String finalUrl = github ? upload(zip, sha1, token, repo, tag) : url;
            return new Pack(stableId(finalUrl, sha1 + ":" + System.currentTimeMillis()), finalUrl, sha1, required, prompt);
        }).whenComplete((pack, error) -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.pack.ResourcePackModule").runTask(Eventyr.get(), () -> {
            busy = false;
            if (error != null) {
                Throwable cause = error.getCause() != null ? error.getCause() : error;
                Eventyr.get().getLogger().log(Level.WARNING, "Resource pack reload failed", cause);
                sender.sendMessage(Component.text("Pack reload failed: " + cause.getMessage(), NamedTextColor.RED));
                return;
            }
            cfg.set("resource_pack.url", pack.url());
            cfg.set("resource_pack.sha1", pack.sha1());
            Eventyr.get().saveConfig();
            push(pack);
            sender.sendMessage(Component.text("Pack " + pack.sha1() + " pushed to " + Bukkit.getOnlinePlayers().size()
                    + " players from " + pack.url(), NamedTextColor.GREEN));
        }));
    }

    /** Server mode: re-read server.properties and make every client fetch the server's pack again. */
    private void reloadServerPack(CommandSender sender) {
        Pack fresh = readServerProperties();
        ResourcePack server = Bukkit.getServer().getServerResourcePack();
        if (fresh == null && server != null) {
            fresh = new Pack(UUID.randomUUID(), server.getUrl(), nullToEmpty(server.getHash()), server.isRequired(),
                    server.getPrompt() == null ? "" : server.getPrompt());
        }
        if (fresh == null) {
            String msg = "No resource pack to reload: server.properties has no resource-pack and config resource_pack.url "
                    + "is empty (set the pack in exaroton's options, or set resource_pack.url / resource_pack.github.*).";
            Eventyr.get().getLogger().warning(msg);
            sender.sendMessage(Component.text(msg, NamedTextColor.RED));
            return;
        }
        boolean changed = server == null || !fresh.url().equals(server.getUrl()) || !fresh.sha1().equalsIgnoreCase(nullToEmpty(server.getHash()));
        // joiners need the plugin to send it only if server.properties changed since the server read it at startup
        active = changed ? fresh : null;
        saveState(changed ? fresh : null);
        push(fresh);
        sender.sendMessage(Component.text("Server pack " + fresh.url() + (fresh.sha1().isEmpty() ? "" : " (" + fresh.sha1() + ")")
                + " re-sent to " + Bukkit.getOnlinePlayers().size() + " players.", NamedTextColor.GREEN));
        if (fresh.sha1().isEmpty()) {
            sender.sendMessage(Component.text("server.properties has no resource-pack-sha1, so clients may keep a cached copy.",
                    NamedTextColor.YELLOW));
        }
    }

    /** Replaces the pack on every online client with {@code pack} under its (new) id. */
    private void push(Pack pack) {
        Title title = Title.title(Component.text("Eventyr updated", GOLD), Component.text("New textures are loading.", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(2500), Duration.ofMillis(700)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (UUID old : sent) if (!old.equals(pack.id())) p.removeResourcePacks(old);
            send(p, pack);
            p.showTitle(title);
        }
        sent.add(pack.id());
        if (!Eventyr.get().getConfig().getString("resource_pack.url", "").isBlank()) active = pack;
    }

    private static void send(Player p, Pack pack) {
        URI uri;
        try {
            uri = URI.create(pack.url());
        } catch (IllegalArgumentException e) {
            Eventyr.get().getLogger().warning("Resource pack url is not valid: " + pack.url());
            return;
        }
        ResourcePackInfo info = ResourcePackInfo.resourcePackInfo(pack.id(), uri, pack.sha1().toLowerCase(java.util.Locale.ROOT));
        ResourcePackRequest.Builder request = ResourcePackRequest.resourcePackRequest().packs(info).replace(false)
                .required(pack.required());
        if (!pack.prompt().isBlank()) request.prompt(Component.text(pack.prompt()));
        p.sendResourcePacks(request.build());
    }

    // ------------------------------------------------------------------ server.properties

    private static Pack readServerProperties() {
        Path file = Path.of("server.properties");
        if (!Files.isRegularFile(file)) return null;
        Properties props = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(in);
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not read server.properties", e);
            return null;
        }
        String url = props.getProperty("resource-pack", "").trim();
        if (url.isEmpty()) return null;
        String sha1 = props.getProperty("resource-pack-sha1", "").trim();
        boolean required = Boolean.parseBoolean(props.getProperty("require-resource-pack", "false"));
        String prompt = props.getProperty("resource-pack-prompt", "");
        if (prompt.startsWith("{") || prompt.startsWith("\"")) prompt = ""; // JSON text component: leave it to the server
        return new Pack(UUID.randomUUID(), url, sha1, required, prompt);
    }

    /** A pack refreshed by an earlier reload this server run, kept across code reloads; dropped after a restart. */
    private Pack loadRefreshedServerPack() {
        Path file = Eventyr.get().getDataPath().resolve(STATE_FILE);
        if (!Files.isRegularFile(file)) return null;
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
        } catch (IOException e) {
            return null;
        }
        ResourcePack server = Bukkit.getServer().getServerResourcePack();
        String url = props.getProperty("url", ""), sha1 = props.getProperty("sha1", "");
        if (url.isEmpty() || server != null && url.equals(server.getUrl()) && sha1.equalsIgnoreCase(nullToEmpty(server.getHash()))) {
            saveState(null); // the server picked the change up at startup
            return null;
        }
        UUID id;
        try {
            id = UUID.fromString(props.getProperty("id", ""));
        } catch (IllegalArgumentException e) {
            id = UUID.randomUUID();
        }
        return new Pack(id, url, sha1, Boolean.parseBoolean(props.getProperty("required", "true")), props.getProperty("prompt", ""));
    }

    private static void saveState(Pack p) {
        Path file = Eventyr.get().getDataPath().resolve(STATE_FILE);
        try {
            if (p == null) {
                Files.deleteIfExists(file);
                return;
            }
            Properties props = new Properties();
            props.setProperty("id", p.id().toString());
            props.setProperty("url", p.url());
            props.setProperty("sha1", p.sha1());
            props.setProperty("required", String.valueOf(p.required()));
            props.setProperty("prompt", p.prompt());
            Files.createDirectories(file.getParent());
            try (var out = Files.newOutputStream(file)) {
                props.store(out, "Eventyr: resource pack refreshed by /eventyr reload pack");
            }
        } catch (IOException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Could not write " + file, e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static UUID stableId(String url, String salt) {
        return UUID.nameUUIDFromBytes(("eventyr-pack:" + url + ":" + salt).getBytes(StandardCharsets.UTF_8));
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private static String sha1(Path zip) {
        try (InputStream in = Files.newInputStream(zip)) {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Could not hash " + zip + ": " + e.getMessage(), e);
        }
    }

    private static void log(CommandSender sender, String msg) {
        Eventyr.get().getLogger().info(msg);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.pack.ResourcePackModule").runTask(Eventyr.get(), () -> sender.sendMessage(Component.text(msg, NamedTextColor.YELLOW)));
    }

    /**
     * Uploads the zip as asset "Eventyr-pack-&lt;sha1&gt;.zip" of the release {@code tag} (created if missing), removes
     * older Eventyr-pack assets of that release and returns the new download url. Runs off the main thread.
     */
    private static String upload(Path zip, String sha1, String token, String repo, String tag) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
        String api = "https://api.github.com/repos/" + repo;
        try {
            JsonObject release;
            HttpResponse<String> got = http.send(github(api + "/releases/tags/" + enc(tag), token).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (got.statusCode() == 404) {
                JsonObject body = new JsonObject();
                body.addProperty("tag_name", tag);
                body.addProperty("name", "Eventyr resource pack");
                body.addProperty("body", "Uploaded automatically by /eventyr reload pack.");
                HttpResponse<String> made = http.send(github(api + "/releases", token)
                        .POST(HttpRequest.BodyPublishers.ofString(body.toString())).header("Content-Type", "application/json").build(),
                        HttpResponse.BodyHandlers.ofString());
                check(made, "create release " + tag);
                release = JsonParser.parseString(made.body()).getAsJsonObject();
            } else {
                check(got, "read release " + tag);
                release = JsonParser.parseString(got.body()).getAsJsonObject();
            }
            String name = "Eventyr-pack-" + sha1 + ".zip";
            JsonArray assets = release.has("assets") ? release.getAsJsonArray("assets") : new JsonArray();
            for (JsonElement a : assets) {
                JsonObject asset = a.getAsJsonObject();
                if (name.equals(asset.get("name").getAsString())) return asset.get("browser_download_url").getAsString();
            }
            long id = release.get("id").getAsLong();
            String uploadUrl = "https://uploads.github.com/repos/" + repo + "/releases/" + id + "/assets?name=" + enc(name);
            HttpResponse<String> up = http.send(github(uploadUrl, token).timeout(Duration.ofMinutes(5))
                    .POST(HttpRequest.BodyPublishers.ofFile(zip)).header("Content-Type", "application/zip").build(),
                    HttpResponse.BodyHandlers.ofString());
            check(up, "upload " + name);
            String download = JsonParser.parseString(up.body()).getAsJsonObject().get("browser_download_url").getAsString();
            for (JsonElement a : assets) {
                JsonObject asset = a.getAsJsonObject();
                if (!asset.get("name").getAsString().startsWith("Eventyr-pack-")) continue;
                http.send(github(api + "/releases/assets/" + asset.get("id").getAsLong(), token).DELETE().build(),
                        HttpResponse.BodyHandlers.discarding());
            }
            return download;
        } catch (IOException e) {
            throw new IllegalStateException("GitHub upload failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("GitHub upload interrupted", e);
        }
    }

    private static HttpRequest.Builder github(String url, String token) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28");
    }

    private static void check(HttpResponse<String> r, String what) {
        if (r.statusCode() / 100 != 2) {
            String body = r.body() == null ? "" : r.body();
            throw new IllegalStateException(what + ": HTTP " + r.statusCode() + " " + body.substring(0, Math.min(200, body.length())));
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
