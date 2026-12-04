package dk.ondskabensherre.eventyr.mythic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

final class DuelReturns {
   final Map<UUID, DuelReturns.Back> pending = new HashMap<>();
   private final Path path;

   DuelReturns(Path path) {
      this.path = path;
   }

   void load() throws Exception {
      if (Files.exists(this.path)) {
         YamlConfiguration y = new YamlConfiguration();
         y.load(this.path.toFile());
         Map<UUID, DuelReturns.Back> loaded = new HashMap<>();

         for (String id : y.getKeys(false)) {
            String k = id + ".";
            loaded.put(
               UUID.fromString(id),
               new DuelReturns.Back(
                  y.getString(k + "world"),
                  y.getDouble(k + "x"),
                  y.getDouble(k + "y"),
                  y.getDouble(k + "z"),
                  (float)y.getDouble(k + "yaw"),
                  (float)y.getDouble(k + "pitch"),
                  GameMode.valueOf(y.getString(k + "mode")),
                  y.getDouble(k + "health"),
                  y.getInt(k + "food"),
                  (float)y.getDouble(k + "saturation"),
                  y.getBoolean(k + "flight"),
                  y.getBoolean(k + "flying"),
                  y.getList(k + "effects", List.of()).stream().map(PotionEffect.class::cast).toList()
               )
            );
         }

         this.pending.putAll(loaded);
      }
   }

   void save() throws IOException {
      YamlConfiguration y = new YamlConfiguration();
      this.pending.forEach((id, b) -> {
         String k = id + ".";
         y.set(k + "world", b.world);
         y.set(k + "x", b.x);
         y.set(k + "y", b.y);
         y.set(k + "z", b.z);
         y.set(k + "yaw", b.yaw);
         y.set(k + "pitch", b.pitch);
         y.set(k + "mode", b.mode.name());
         y.set(k + "health", b.health);
         y.set(k + "food", b.food);
         y.set(k + "saturation", b.saturation);
         y.set(k + "flight", b.flight);
         y.set(k + "flying", b.flying);
         y.set(k + "effects", b.effects);
      });
      Files.createDirectories(this.path.getParent());
      Path temp = this.path.resolveSibling(this.path.getFileName() + ".tmp");
      Files.writeString(temp, y.saveToString(), StandardCharsets.UTF_8);
      Files.move(temp, this.path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
   }

   record Back(
      String world,
      double x,
      double y,
      double z,
      float yaw,
      float pitch,
      GameMode mode,
      double health,
      int food,
      float saturation,
      boolean flight,
      boolean flying,
      List<PotionEffect> effects
   ) {
      static DuelReturns.Back capture(Player p) {
         Location l = p.getLocation();
         return new DuelReturns.Back(
            l.getWorld().getName(),
            l.getX(),
            l.getY(),
            l.getZ(),
            l.getYaw(),
            l.getPitch(),
            p.getGameMode(),
            p.getHealth(),
            p.getFoodLevel(),
            p.getSaturation(),
            p.getAllowFlight(),
            p.isFlying(),
            List.copyOf(p.getActivePotionEffects())
         );
      }

      Location location() {
         World w = Bukkit.getWorld(this.world);
         return w == null ? null : new Location(w, this.x, this.y, this.z, this.yaw, this.pitch);
      }

      void restore(Player p) {
         p.setGameMode(this.mode);
         boolean keep = this.flight && (this.mode == GameMode.CREATIVE || this.mode == GameMode.SPECTATOR);
         p.setAllowFlight(keep);
         p.setFlying(keep && this.flying);

         for (PotionEffect effect : p.getActivePotionEffects()) {
            p.removePotionEffect(effect.getType());
         }

         p.addPotionEffects(this.effects);
         AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
         p.setHealth(Math.max(1.0, Math.min(this.health, max == null ? 20.0 : max.getValue())));
         p.setFoodLevel(this.food);
         p.setSaturation(this.saturation);
         p.setFireTicks(0);
         p.setFreezeTicks(0);
         p.setFallDistance(0.0F);
         p.setNoDamageTicks(40);
      }
   }
}
