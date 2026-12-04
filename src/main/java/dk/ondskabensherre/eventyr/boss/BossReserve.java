package dk.ondskabensherre.eventyr.boss;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;

/** Content defaults also protect installations with an older config. Explicit overrides persist across reloads. */
public final class BossReserve {
    private BossReserve() {}
    public static final NamespacedKey PRACTICE = Keys.key("boss_practice");

    public static boolean enabled(String id, boolean contentDefault, boolean world) {
        return enabled(Eventyr.get().getConfig(), id, contentDefault, world);
    }

    public static boolean enabled(ConfigurationSection config, String id, boolean contentDefault, boolean world) {
        String root = world ? "worldbosses" : "bosses";
        return !config.getStringList(root + ".reserve").contains(id)
                && config.getBoolean(root + ".enabled." + id, contentDefault);
    }

    public static void set(String id, boolean enabled, boolean world) {
        String root = world ? "worldbosses" : "bosses";
        var plugin = Eventyr.get();
        var reserve = new ArrayList<>(plugin.getConfig().getStringList(root + ".reserve"));
        reserve.removeIf(id::equals);
        if (!enabled) reserve.add(id);
        plugin.getConfig().set(root + ".reserve", reserve);
        plugin.getConfig().set(root + ".enabled." + id, enabled);
        plugin.saveConfig();
        var titles = plugin.module(dk.ondskabensherre.eventyr.title.TitleModule.class);
        if (titles != null) titles.reload();
    }
}
