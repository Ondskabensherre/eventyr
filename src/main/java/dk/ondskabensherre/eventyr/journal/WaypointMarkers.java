package dk.ondskabensherre.eventyr.journal;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.item.ItemModule;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display.Billboard;
import org.bukkit.entity.Display.Brightness;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

final class WaypointMarkers {
   private static final int MAX_LOCATOR = 8;
   private static final int MAX_LABELS = 6;
   private static final double NEAR = 128.0;
   private static final double LOCATOR_DISTANCE = 40.0;
   private static final String[] ARROWS = new String[]{"⬆", "⬈", "➡", "⬊", "⬇", "⬋", "⬅", "⬉"};
   private final Plugin plugin;
   private final Map<UUID, Map<String, UUID>> stands = new HashMap<>();
   private final Map<UUID, Map<String, UUID>> labels = new HashMap<>();

   WaypointMarkers(Plugin plugin) {
      this.plugin = plugin;
   }

   void update(Player p, JournalData data) {
      World world = p.getWorld();
      Location eye = p.getEyeLocation();
      List<JournalData.Waypoint> here = new ArrayList<>();

      for (JournalData.Waypoint w : data.waypoints) {
         if (world.getName().equals(w.world)) {
            here.add(w);
         }
      }

       dk.ondskabensherre.eventyr.bounty.BossBounties.locations(p).forEach((name, at) ->
               here.add(new JournalData.Waypoint(name, at, "#FFD34D")));
       here.sort(Comparator.comparing((JournalData.Waypoint wx) -> !wx.name.startsWith("Bounty: "))
               .thenComparingDouble(wx -> dist2(eye, wx)));
      JournalData.Waypoint tracked = data.tracked == null ? null : data.find(data.tracked);
      List<JournalData.Waypoint> locate = new ArrayList<>(here.subList(0, Math.min(8, here.size())));
      if (tracked != null && world.getName().equals(tracked.world) && !locate.contains(tracked)) {
         locate.add(tracked);
      }

      Map<String, UUID> mine = this.stands.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
      prune(mine, locate);

      for (JournalData.Waypoint wx : locate) {
         Vector to = new Vector(wx.x - eye.getX(), wx.y + 1.0 - eye.getY(), wx.z - eye.getZ());
         double d = to.length();
         Location at = d < 1.0 ? eye.clone() : eye.clone().add(to.multiply(Math.min(d, 40.0) / d));
         Entity e = get(mine.get(wx.name));
         if (e != null && e.getWorld() == world) {
            e.teleport(at);
            if (e instanceof ArmorStand s) {
               s.setWaypointColor(Color.fromRGB(wx.rgb()));
            }
         } else {
            if (e != null) {
               e.remove();
            }

            ArmorStand s = this.spawnStand(p, at, wx);
            mine.put(wx.name, s.getUniqueId());
         }
      }

      Map<String, UUID> myLabels = this.labels.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
      List<JournalData.Waypoint> near = new ArrayList<>();

      for (JournalData.Waypoint wxx : here) {
         if (near.size() == 6) {
            break;
         }

         if (dist2(eye, wxx) <= 16384.0 && world.isChunkLoaded((int)Math.floor(wxx.x) >> 4, (int)Math.floor(wxx.z) >> 4)) {
            near.add(wxx);
         }
      }

      prune(myLabels, near);

      for (JournalData.Waypoint wxx : near) {
         int dist = (int)Math.sqrt(dist2(eye, wxx));
         Component text = Component.text(wxx.name, TextColor.color(wxx.rgb())).append(Component.text("\n" + dist + "m", Tip.WHITE));
         Location at = new Location(world, wxx.x, wxx.y + 2.6, wxx.z);
         Entity e = get(myLabels.get(wxx.name));
         if (e instanceof TextDisplay td && e.getWorld() == world) {
            if (td.getLocation().distanceSquared(at) > 0.01) {
               td.teleport(at);
            }

            td.text(text);
         } else {
            if (e != null) {
               e.remove();
            }

            myLabels.put(wxx.name, this.spawnLabel(p, at, text).getUniqueId());
         }

         beam(p, wxx, dist);
      }

      String held = ItemModule.idOf(p.getInventory().getItemInMainHand());
      boolean mythicHud = held != null && Eventyr.get().content().mythics.containsKey(held);
      if (tracked != null && !mythicHud) {
         p.sendActionBar(trackLine(p, tracked));
      }
   }

   private static Component trackLine(Player p, JournalData.Waypoint w) {
      Location me = p.getLocation();
      if (!me.getWorld().getName().equals(w.world)) {
         return Component.text("◆ " + w.name + " ", TextColor.color(w.rgb())).append(Component.text(JournalBook.where(me, w), Tip.GREY));
      } else {
         double dx = w.x - me.getX();
         double dz = w.z - me.getZ();
         double bearing = Math.toDegrees(Math.atan2(-dx, dz));
         double rel = bearing - me.getYaw();
         int idx = Math.floorMod(Math.round(rel / 45.0), 8);
         int dist = (int)Math.sqrt(dx * dx + dz * dz);
         String dy = w.y - me.getY() > 6.0 ? " ↑" : (w.y - me.getY() < -6.0 ? " ↓" : "");
         return dist < 4
            ? Component.text("◆ " + w.name + " · here", TextColor.color(w.rgb()))
            : Component.text(ARROWS[idx] + " ", Tip.WHITE)
               .append(Component.text(w.name, TextColor.color(w.rgb())))
               .append(Component.text(" · " + dist + "m" + dy, Tip.GREY));
      }
   }

   private static void beam(Player p, JournalData.Waypoint w, int dist) {
      int count = dist < 24 ? 6 : 10;
      double step = dist < 24 ? 1.5 : 3.0;

      for (int i = 0; i < count; i++) {
         p.spawnParticle(Particle.END_ROD, w.x, w.y + 0.5 + i * step, w.z, 1, 0.02, 0.1, 0.02, 0.0, null, true);
      }
   }

   private ArmorStand spawnStand(Player owner, Location at, JournalData.Waypoint w) {
      return at.getWorld().spawn(at, ArmorStand.class, s -> {
         s.setVisibleByDefault(false);
         s.setPersistent(false);
         s.setInvisible(true);
         s.setMarker(true);
         s.setSilent(true);
         s.setInvulnerable(true);
         s.setGravity(false);
         s.setAI(false);
         s.setCollidable(false);
         s.setCanPickupItems(false);
         AttributeInstance range = s.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE);
         if (range != null) {
            range.setBaseValue(6.0E7);
         }

         s.setWaypointColor(Color.fromRGB(w.rgb()));
         owner.showEntity(this.plugin, s);
      });
   }

   private TextDisplay spawnLabel(Player owner, Location at, Component text) {
      return at.getWorld().spawn(at, TextDisplay.class, d -> {
         d.setVisibleByDefault(false);
         d.setPersistent(false);
         d.text(text);
         d.setBillboard(Billboard.CENTER);
         d.setSeeThrough(true);
         d.setShadowed(true);
         d.setDefaultBackground(false);
         d.setBackgroundColor(Color.fromARGB(96, 0, 0, 0));
         d.setViewRange(3.0F);
         d.setBrightness(new Brightness(15, 15));
         d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(2.2F, 2.2F, 2.2F), new AxisAngle4f()));
         owner.showEntity(this.plugin, d);
      });
   }

   private static void prune(Map<String, UUID> map, List<JournalData.Waypoint> keep) {
      Iterator<Entry<String, UUID>> it = map.entrySet().iterator();

      while (it.hasNext()) {
         Entry<String, UUID> e = it.next();
         boolean wanted = false;

         for (JournalData.Waypoint w : keep) {
            if (w.name.equals(e.getKey())) {
               wanted = true;
               break;
            }
         }

         if (!wanted) {
            Entity ent = get(e.getValue());
            if (ent != null) {
               ent.remove();
            }

            it.remove();
         }
      }
   }

   void remove(UUID player) {
      removeAll(this.stands.remove(player));
      removeAll(this.labels.remove(player));
   }

   void removeAll() {
      this.stands.values().forEach(WaypointMarkers::removeAll);
      this.labels.values().forEach(WaypointMarkers::removeAll);
      this.stands.clear();
      this.labels.clear();
   }

   private static void removeAll(Map<String, UUID> map) {
      if (map != null) {
         for (UUID id : map.values()) {
            Entity e = get(id);
            if (e != null) {
               e.remove();
            }
         }
      }
   }

   private static Entity get(UUID id) {
      if (id == null) {
         return null;
      } else {
         Entity e = Bukkit.getEntity(id);
         return e != null && e.isValid() ? e : null;
      }
   }

   private static double dist2(Location eye, JournalData.Waypoint w) {
      double dx = w.x - eye.getX();
      double dy = w.y - eye.getY();
      double dz = w.z - eye.getZ();
      return dx * dx + dy * dy + dz * dz;
   }
}
