package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataType;

public final class ShadowStyle {
   static final NamespacedKey SIZE = Keys.key("shadow_size");
   static final NamespacedKey TINT = Keys.key("shadow_tint");
   static final NamespacedKey ORDER = Keys.key("shadow_ordered");
   private static final NamespacedKey COMBAT = Keys.key("shadow_combat");
   private static final NamespacedKey REVEAL = Keys.key("shadow_reveal_until");
   ShadowStyle.Behaviour behaviour = ShadowStyle.Behaviour.AGGRESSIVE;
   ShadowStyle.Priority priority = ShadowStyle.Priority.NEAREST;
   ShadowStyle.Formation formation = ShadowStyle.Formation.CIRCLE;
   double size = 1.0;
   ShadowStyle.Tint tint = ShadowStyle.Tint.VOID_VIOLET;
   boolean cinematic = true;
   String name;
   private static final NamespacedKey NATIVE_SCALE = Keys.key("shadow_native_scale");

   static void combat(Entity entity, boolean active) {
      entity.getPersistentDataContainer().set(COMBAT, PersistentDataType.BYTE, (byte)(active ? 1 : 0));
   }

   public static boolean fighting(Entity entity) {
      return entity.getPersistentDataContainer().getOrDefault(COMBAT, PersistentDataType.BYTE, (byte)1) == 1;
   }

   ShadowStyle copy() {
      ShadowStyle s = new ShadowStyle();
      s.behaviour = this.behaviour;
      s.priority = this.priority;
      s.formation = this.formation;
      s.size = this.size;
      s.tint = this.tint;
      s.cinematic = this.cinematic;
      s.name = this.name;
      return s;
   }

   void apply(Entity entity) {
      entity.getPersistentDataContainer().set(ORDER, PersistentDataType.BYTE, (byte)1);
      entity.getPersistentDataContainer().set(SIZE, PersistentDataType.DOUBLE, safeSize(this.size));
      entity.getPersistentDataContainer().set(TINT, PersistentDataType.STRING, this.tint.name());
   }

   static int armorColor(Entity entity) {
      ShadowStyle.Tint tint = tint(entity);
      return tint == ShadowStyle.Tint.VOID_VIOLET ? 525582 : Color.fromRGB(tint.rgb).mixColors(Color.BLACK, Color.BLACK).asRGB();
   }

   /** Owner 2026-11-06 "more scale customizable": up to 4x; ShadowSoldier still clamps the final SCALE to 0.0625-4. */
   static double maxSize() { return ShadowConfig.get("max_scale"); }

   static double safeSize(double value) {
      return Double.isFinite(value) ? Math.max(0.1, Math.min(maxSize(), value)) : 1.0;
   }

   public static double originalScale(LivingEntity entity) {
      Double saved = entity.getPersistentDataContainer().get(NATIVE_SCALE, PersistentDataType.DOUBLE);
      if (saved != null) {
         return saved;
      } else {
         AttributeInstance attribute = entity.getAttribute(Attribute.SCALE);
         double value = attribute == null ? 1.0 : attribute.getValue();
         if (!Double.isFinite(value) || value <= 0.0) {
            value = 1.0;
         }

         entity.getPersistentDataContainer().set(NATIVE_SCALE, PersistentDataType.DOUBLE, value);
         return value;
      }
   }

   public static double size(Entity entity) {
      Double value = entity.getPersistentDataContainer().get(SIZE, PersistentDataType.DOUBLE);
      return value == null ? 1.0 : safeSize(value);
   }

   public static ShadowStyle.Tint tint(Entity entity) {
      String value = entity.getPersistentDataContainer().get(TINT, PersistentDataType.STRING);

      try {
         return value == null ? ShadowStyle.Tint.VOID_VIOLET : ShadowStyle.Tint.valueOf(value);
      } catch (IllegalArgumentException var3) {
         return ShadowStyle.Tint.VOID_VIOLET;
      }
   }

   public static String model(Entity entity, String model) {
      return model;
   }

   public static boolean controlled(Entity entity) {
      return entity.getPersistentDataContainer().has(ORDER);
   }

   static void summon(Entity entity, boolean cinematic) {
      if (cinematic) {
         entity.getPersistentDataContainer().set(REVEAL, PersistentDataType.LONG, Bukkit.getCurrentTick() + 18L);
      }
   }

   public static float reveal(Entity entity) {
      Long until = entity.getPersistentDataContainer().get(REVEAL, PersistentDataType.LONG);
      return until == null ? 1.0F : (float)Math.max(0.0, Math.min(1.0, 1.0 - (until - Bukkit.getCurrentTick()) / 18.0));
   }

   static void link(Entity part, Entity root) {
      if (controlled(root)) {
         part.getPersistentDataContainer().set(ORDER, PersistentDataType.BYTE, (byte)1);
      }

      part.getPersistentDataContainer().set(SIZE, PersistentDataType.DOUBLE, size(root));
      part.getPersistentDataContainer().set(TINT, PersistentDataType.STRING, tint(root).name());
      Long reveal = root.getPersistentDataContainer().get(REVEAL, PersistentDataType.LONG);
      if (reveal != null) {
         part.getPersistentDataContainer().set(REVEAL, PersistentDataType.LONG, reveal);
      }
   }

   public static enum Behaviour {
      AGGRESSIVE,
      DEFEND_ME,
      HOLD_POSITION,
      FOLLOW;
   }

   public static enum Formation {
      CIRCLE,
      LINE,
      WEDGE;
   }

   public static enum Priority {
      NEAREST,
      WEAKEST,
      MY_TARGET,
      BOSSES_FIRST;
   }

   public static enum Tint {
      VOID_VIOLET("", 5512064),
      ABYSS_BLACK("abyss", 1579040),
      BLOOD_RED("blood", 10819890),
      GHOST_BLUE("ghost", 5803739),
      GOLD_MONARCH("gold", 14265923);

      public final String path;
      public final int rgb;

      private Tint(String path, int rgb) {
         this.path = path;
         this.rgb = rgb;
      }
   }
}
