package dk.ondskabensherre.eventyr.backpack;

import dk.ondskabensherre.eventyr.Eventyr;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.ItemDisplay.ItemDisplayTransform;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class WornBackpacks implements Listener {
   private static final String TAG = "eventyr_backpack_worn";
   private static final float SCALE = 0.9375F;
   private static final float ANCHOR_STAND = 1.8F;
   private static final float ANCHOR_SNEAK = 1.5F;
   private static final float TORSO_STAND = 1.0125F;
   private static final float TORSO_SNEAK = 0.9F;
   private static final float TORSO_FORWARD_SNEAK = 0.16F;
   private static final float BACK = 0.252F;
   private static final float LEAN = 0.5F;
   private static final float YAW_STEP = 0.75F;
   private static final int INTERPOLATION = 2;
   private static final Set<String> BUILT_IN = Set.of("satchel", "copper", "iron", "amethyst", "deepsteel", "hellforged", "starforged");
   private final BackpackModule module;
   private final Map<UUID, WornBackpacks.Worn> shown = new HashMap<>();
   private BukkitTask task;
   private int age;

   WornBackpacks(BackpackModule module) {
      this.module = module;
   }

   void start() {
      this.task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.backpack.WornBackpacks").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
   }

   void stop() {
      if (this.task != null) {
         this.task.cancel();
      }

      this.task = null;

      for (UUID id : Set.copyOf(this.shown.keySet())) {
         this.drop(id);
      }
   }

   void refresh(Player p) {
      this.update(p);
   }

   private void tick() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         this.update(p);
      }

      if (!this.shown.isEmpty()) {
         if (++this.age % 4 == 0) {
            this.nearby();
         }

         for (UUID id : Set.copyOf(this.shown.keySet())) {
            if (Bukkit.getPlayer(id) == null) {
               this.drop(id);
            }
         }
      }
   }

   private void update(Player p) {
      UUID id = p.getUniqueId();
      WornBackpacks.Worn w = this.shown.get(id);
      String model = hidden(p) ? null : this.modelOf(p);
      if (model == null) {
         if (w != null) {
            this.drop(id);
         }
      } else {
         if (w != null && (!w.display.isValid() || !p.equals(w.display.getVehicle()))) {
            this.drop(id);
            w = null;
         }

         if (w == null) {
            w = this.spawn(p, model);
            if (w == null) {
               return;
            }

            this.shown.put(id, w);
         } else if (!w.model.equals(model)) {
            w.display.setItemStack(item(model));
            w.model = model;
         }

         float yaw = p.getBodyYaw();
         boolean sneak = p.isSneaking();
         if (sneak != w.sneak || Float.isNaN(w.yaw) || !(Math.abs(wrap(yaw - w.yaw)) < 0.75F)) {
            w.yaw = yaw;
            w.sneak = sneak;
            w.display.setInterpolationDelay(0);
            w.display.setInterpolationDuration(2);
            w.display.setTransformation(pose(yaw, sneak));
         }
      }
   }

   private void nearby() {
      Eventyr plugin = Eventyr.get();

      for (Entry<UUID, WornBackpacks.Worn> entry : this.shown.entrySet()) {
         Player wearer = Bukkit.getPlayer(entry.getKey());
         WornBackpacks.Worn w = entry.getValue();
         if (wearer != null && w.display.isValid()) {
            wearer.hideEntity(plugin, w.display);

            for (Player v : wearer.getWorld().getPlayers()) {
               if (!v.equals(wearer)) {
                  double d = v.getEyeLocation().distanceSquared(wearer.getLocation().add(0.0, 1.2, 0.0));
                  if (d < 4.0) {
                     if (w.closeHidden.add(v.getUniqueId())) {
                        v.hideEntity(plugin, w.display);
                     }
                  } else if (d > 9.0 && w.closeHidden.remove(v.getUniqueId())) {
                     v.showEntity(plugin, w.display);
                  }
               }
            }
         }
      }
   }

   private WornBackpacks.Worn spawn(Player p, String model) {
      float yaw = p.getBodyYaw();
      boolean sneak = p.isSneaking();
      ItemDisplay d = p.getWorld().spawn(p.getLocation(), ItemDisplay.class, e -> {
         e.setPersistent(false);
         e.addScoreboardTag("eventyr_backpack_worn");
         e.setItemStack(item(model));
         e.setItemDisplayTransform(ItemDisplayTransform.FIXED);
         e.setViewRange(0.7F);
         e.setInterpolationDuration(2);
         e.setTransformation(pose(yaw, sneak));
      });
      if (d.isValid() && p.addPassenger(d)) {
         p.hideEntity(Eventyr.get(), d);
         WornBackpacks.Worn w = new WornBackpacks.Worn(d, model);
         w.yaw = yaw;
         w.sneak = sneak;
         return w;
      } else {
         d.remove();
         return null;
      }
   }

   private void drop(UUID id) {
      WornBackpacks.Worn w = this.shown.remove(id);
      if (w != null && w.display.isValid()) {
         w.display.remove();
      }
   }

   private String modelOf(Player p) {
      if (!Backpacks.showOnBack(p)) {
         return null;
      } else {
         String tier = p.getPersistentDataContainer().get(Backpacks.BACK_TIER, PersistentDataType.STRING);
         if (tier != null && !tier.isEmpty()) {
            if (!BUILT_IN.contains(tier)) {
               BackpackConfig.Tier t = this.module.config().tier(tier);
               String rarity = t == null ? "common" : t.rarity;

               tier = switch (rarity) {
                  case "uncommon" -> "iron";
                  case "rare" -> "amethyst";
                  case "epic" -> "deepsteel";
                  case "legendary" -> "hellforged";
                  case "mythic" -> "starforged";
                  default -> "satchel";
               };
            }

            return "backpack_" + tier + "_worn";
         } else {
            return null;
         }
      }
   }

   private static ItemStack item(String model) {
      ItemStack s = ItemStack.of(Backpacks.BASE);
      s.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr", model));
      return s;
   }

   private static boolean hidden(Player p) {
      if (p.isDead() || p.isInvisible() || p.isInsideVehicle() || p.getGameMode() == GameMode.SPECTATOR) {
         return true;
      } else if (!p.isSwimming() && !p.isGliding() && !p.isSleeping() && !p.isRiptiding()) {
         Pose pose = p.getPose();
         return pose == Pose.SWIMMING || pose == Pose.FALL_FLYING || pose == Pose.SLEEPING || pose == Pose.SPIN_ATTACK || pose == Pose.DYING;
      } else {
         return true;
      }
   }

   private static float wrap(float degrees) {
      float d = degrees % 360.0F;
      if (d > 180.0F) {
         d -= 360.0F;
      }

      if (d < -180.0F) {
         d += 360.0F;
      }

      return d;
   }

   static Transformation pose(float bodyYawDegrees, boolean sneak) {
      float lean = sneak ? 0.5F : 0.0F;
      Vector3f at = new Vector3f(0.0F, 0.0F, -0.252F).rotateX(lean);
      at.add(0.0F, sneak ? 0.9F : 1.0125F, sneak ? 0.16F : 0.0F);
      at.y -= sneak ? 1.5F : 1.8F;
      float yaw = (float)Math.toRadians(-bodyYawDegrees);
      at.rotateY(yaw);
      Quaternionf rotation = new Quaternionf().rotateY(yaw).rotateX(lean).rotateY((float) Math.PI);
      return new Transformation(at, rotation, new Vector3f(0.9375F, 0.9375F, 0.9375F), new Quaternionf());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent e) {
      this.drop(e.getPlayer().getUniqueId());
   }

   @EventHandler(
      priority = EventPriority.MONITOR
   )
   public void onDeath(PlayerDeathEvent e) {
      this.drop(e.getEntity().getUniqueId());
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void onTeleport(PlayerTeleportEvent e) {
      Location to = e.getTo();
      if (to.getWorld() != e.getFrom().getWorld() || to.distanceSquared(e.getFrom()) > 4096.0) {
         this.drop(e.getPlayer().getUniqueId());
      }
   }

   private static final class Worn {
      final ItemDisplay display;
      String model;
      float yaw = Float.NaN;
      boolean sneak;
      final Set<UUID> closeHidden = new HashSet<>();

      Worn(ItemDisplay display, String model) {
         this.display = display;
         this.model = model;
      }
   }
}
