package dk.ondskabensherre.eventyr.forge;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.pantheon.PantheonArmor;
import dk.ondskabensherre.eventyr.pantheon.PantheonGod;
import dk.ondskabensherre.eventyr.pantheon.PantheonModule;
import dk.ondskabensherre.eventyr.structure.StructureModule;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

public final class ArmorForge implements Module, Listener {
   /** One material substitution; all ordinary progression limits still apply, with no T9 transition. */
   public static ItemStack tokenUpgrade(Player player, ItemStack input) {
      ItemDef def=ItemModule.defOf(input);
      if(def==null || !def.isArmor() || input.getAmount()!=1
            || ArmorStats.tier(input)>=Math.min(8,PantheonModule.forgeLimit(player)))return null;
      ItemStack result=input.clone();ArmorStats.forge(result,ArmorStats.tier(input)+1);return result;
   }

   private static final EquipmentSlot[] SLOTS = new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
   private static final String[] GODS = new String[]{"thor", "zeus", "hel", "poseidon", "anubis", "ra", "steve"};

   @Override
   public void enable() {
      AbilityModule.get().register("ascended_convergence", ctx -> {
         LivingEntity caster = ctx.caster();
         Location center = caster.getLocation();

         for (LivingEntity target : Targets.near(caster, center, 10.0)) {
            double distance = target.getLocation().distanceSquared(center);
            if (!(distance < 36.0)) {
               Damage.deal(caster, target, ctx.num("damage", 48.0));
               Damage.knock(target, center, 0.8, 0.25);
            }
         }

         center.getWorld().spawnParticle(Particle.ENCHANT, center.clone().add(0.0, 1.0, 0.0), 60, 7.0, 0.5, 7.0, 0.1);
         center.getWorld().playSound(center, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.3F, 0.7F);
         return true;
      });
      this.seedHub();
   }

   @Override
   public void disable() {
      for (Player p : Bukkit.getOnlinePlayers()) {
         if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof ArmorForge.Menu) {
            p.closeInventory();
         }
      }
   }

   private static boolean forge(Block b) {
      return b != null && b.getState() instanceof TileState t && t.getPersistentDataContainer().has(Keys.key("armor_forge"));
   }

   private static void mark(Block b) {
      if (b.getState() instanceof TileState t) {
         t.getPersistentDataContainer().set(Keys.key("armor_forge"), PersistentDataType.BYTE, (byte)1);
         t.update();
      }
   }

   private void seedHub() {
      StructureModule structures = StructureModule.get();
      if (structures != null) {
         for (Entry<String, Location> e : structures.allPlaced()) {
            if (e.getKey().matches(".*(spawn|hub|station).*")) {
               Location at = e.getValue();
               World w = at.getWorld();
               if (w != null && w.getEnvironment() == Environment.NORMAL && !(at.distanceSquared(w.getSpawnLocation()) > 16384.0)) {
                  if (w.getPersistentDataContainer().has(Keys.key("spawn_armor_forge"))) {
                     return;
                  }

                  for (int dx = 2; dx <= 6; dx++) {
                     Block b = at.clone().add(dx, 1.0, 2.0).getBlock();
                     if (b.getType().isAir() && b.getRelative(0, -1, 0).isSolid()) {
                        b.setType(Material.BLAST_FURNACE);
                        mark(b);
                        w.getPersistentDataContainer()
                           .set(Keys.key("spawn_armor_forge"), PersistentDataType.STRING, dx + ":" + at.getBlockX() + ":" + at.getBlockZ());
                        return;
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void place(BlockPlaceEvent e) {
      if ("armor_forge".equals(ItemModule.idOf(e.getItemInHand()))) {
         mark(e.getBlockPlaced());
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void use(PlayerInteractEvent e) {
      if (e.getHand() == EquipmentSlot.HAND && e.getAction() == Action.RIGHT_CLICK_BLOCK && forge(e.getClickedBlock())) {
         e.setCancelled(true);
         new ArmorForge.Menu(e.getPlayer(), e.getClickedBlock()).open();
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void breakBlock(BlockBreakEvent e) {
      if (forge(e.getBlock())) {
         e.setDropItems(false);
         if (e.getPlayer().getGameMode() != GameMode.CREATIVE) {
            e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation(), ItemModule.get().create("armor_forge", 1));
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void explode(EntityExplodeEvent e) {
      e.blockList().removeIf(ArmorForge::forge);
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void explode(BlockExplodeEvent e) {
      e.blockList().removeIf(ArmorForge::forge);
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void click(InventoryClickEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof ArmorForge.Menu m) {
         e.setCancelled(true);
         if (e.getWhoClicked().getUniqueId().equals(m.player.getUniqueId())) {
            int slot = e.getRawSlot();
            if (slot >= 10 && slot <= 13) {
               m.selected = slot - 10;
               m.open();
            } else if (slot >= 15 && slot <= 21 && PantheonModule.forgeLimit(m.player) == 9) {
               m.god = GODS[slot - 15];
               m.open();
            } else if (slot == 22) {
               m.upgrade();
            } else if (slot == 23) {
               m.upgradeTokens();
            }
         }
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof ArmorForge.Menu) {
         e.setCancelled(true);
      }
   }

   private static boolean matches(ItemStack s, ItemStack mat) {
      if (s != null && !s.isEmpty()) {
         String id = ItemModule.idOf(mat);
         return id == null ? ItemModule.idOf(s) == null && s.getType() == mat.getType() : id.equals(ItemModule.idOf(s));
      } else {
         return false;
      }
   }

   private static ItemStack material(String id) {
      if ("godmetal".equals(id)) {
         return ItemModule.get().template(id, 1);
      } else {
         Content c = Eventyr.get().content();
         return ItemModule.get().resolve((c.materials.containsKey(id) ? "eventyr:" : "minecraft:") + id, 1);
      }
   }

   private static ItemStack icon(Material type, String name, List<Component> lore) {
      ItemStack s = new ItemStack(type);
      s.editMeta(m -> {
         m.displayName(Component.text(name, NamedTextColor.GOLD));
         m.lore(lore);
      });
      return s;
   }

   static final class Menu implements InventoryHolder {
      final Player player;
      final Block block;
      Inventory inventory;
      int selected;
      String god = "thor";
      ItemStack quoted;

      Menu(Player player, Block block) {
         this.player = player;
         this.block = block;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }

      void open() {
         boolean first = this.inventory == null;
         if (first) {
            this.inventory = Bukkit.createInventory(this, 27, Component.text("Armor Forge"));
         }

         this.inventory.clear();

         for (int i = 0; i < 4; i++) {
            ItemStack s = this.player.getInventory().getItem(ArmorForge.SLOTS[i]);
            this.inventory
               .setItem(
                  10 + i, s != null && !s.isEmpty() ? ItemModule.preview(s) : ArmorForge.icon(Material.BARRIER, "Wear a " + ArmorStats.SLOTS.get(i), List.of())
               );
         }

         ItemStack s = this.player.getInventory().getItem(ArmorForge.SLOTS[this.selected]);
         ItemDef d = ItemModule.defOf(s);
         this.quoted = s == null ? null : s.clone();
         List<Component> lines = new ArrayList<>();
         if (d != null && d.isArmor()) {
            if (ArmorStats.tier(s) >= PantheonModule.forgeLimit(this.player)) {
               lines.add(Component.text("Maximum forge strength reached."));
            } else {
               int t = ArmorStats.tier(s);
               int next = t + 1;
               double[] current = ArmorStats.values(s);
               lines.add(Component.text("Selected: ", NamedTextColor.GRAY).append(s.effectiveName()));
               lines.add(Component.text(ItemModule.tierName(t) + " -> " + ItemModule.tierName(next), NamedTextColor.GOLD));
               lines.add(
                  Component.text(
                     String.format(
                        Locale.ROOT, "+%.1f armor, +%.1f toughness", ArmorStats.armor(next, d.type) - current[0], ArmorStats.toughness(next) - current[1]
                     )
                  )
               );
               lines.add(
                  Component.text(
                     String.format(
                        Locale.ROOT, "+%.0f HP, +%.2f%% Ward", ArmorStats.health(next) - current[2], 100.0 * (ArmorStats.ward(next) - ArmorStats.ward(t))
                     ),
                     NamedTextColor.AQUA
                  )
               );
               ArmorStats.cost(next).forEach((id, n) -> {
                  ItemStack mat = ArmorForge.material(id);
                  lines.add(Component.text(n + " x ").append(mat.effectiveName()));
               });
               lines.add(Component.text("Click to forge the selected worn piece.", NamedTextColor.YELLOW));
            }
         } else {
            lines.add(Component.text("Select worn Eventyr armor above."));
         }

         this.inventory.setItem(22, ArmorForge.icon(Material.ANVIL, "Forge selected armor", lines));
         List<Component> tokenLines = new ArrayList<>();
         tokenLines.add(Component.text("Armor Tokens: " + dk.ondskabensherre.eventyr.bounty.BossBounties.tokens(this.player), NamedTextColor.GOLD));
         tokenLines.add(Component.text("3 tokens: upgrade this worn piece by one tier.", NamedTextColor.YELLOW));
         tokenLines.add(Component.text("Keeps its family, enchants, gems and reforges. T8 cap.", NamedTextColor.GRAY));
         if (d != null && d.isArmor()) tokenLines.add(Component.text("Selected: T" + ArmorStats.tier(s) + " -> T" + Math.min(8, ArmorStats.tier(s) + 1)));
         this.inventory.setItem(23, ArmorForge.icon(Material.SUNFLOWER, "Guaranteed token upgrade", tokenLines));
         if (PantheonModule.forgeLimit(this.player) == 9) {
            for (int i = 0; i < ArmorForge.GODS.length; i++) {
               String choice = ArmorForge.GODS[i];
               this.inventory
                  .setItem(
                     15 + i,
                     ArmorForge.icon(
                        Material.IRON_CHESTPLATE,
                        PantheonGod.find(choice).display + " · " + PantheonArmor.theme(choice) + (this.god.equals(choice) ? " [selected]" : ""),
                        List.of(Component.text("T9: " + PantheonArmor.description(choice)))
                     )
                  );
            }
         }

         if (first) {
            this.player.openInventory(this.inventory);
         }
      }

      void upgradeTokens() {
         if (this.player.getWorld() != this.block.getWorld()
                 || this.player.getLocation().distanceSquared(this.block.getLocation()) > 36 || !ArmorForge.forge(this.block)) {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.forge.ArmorForge").runTask(Eventyr.get(), () -> this.player.closeInventory());
            return;
         }
         ItemStack current = this.player.getInventory().getItem(ArmorForge.SLOTS[this.selected]);
         ItemDef def = ItemModule.defOf(current);
         if (def == null || !def.isArmor() || current.getAmount() != 1 || this.quoted == null || !this.quoted.equals(current)
                 || ArmorStats.tier(current) >= Math.min(8, PantheonModule.forgeLimit(this.player))) { this.open(); return; }
         ItemStack result = current.clone();
         ArmorStats.forge(result, ArmorStats.tier(current) + 1);
         if (!dk.ondskabensherre.eventyr.bounty.BossBounties.spend(this.player)) {
            this.player.sendMessage(Component.text("You need 3 Armor Tokens from daily boss bounties.", NamedTextColor.RED));
            return;
         }
         this.player.getInventory().setItem(ArmorForge.SLOTS[this.selected], result);
         this.player.playSound(this.block.getLocation(), Sound.BLOCK_ANVIL_USE, 1f, 1.2f);
         this.open();
      }

      void upgrade() {
         if (this.player.getWorld() == this.block.getWorld()
            && !(this.player.getLocation().distanceSquared(this.block.getLocation()) > 36.0)
            && ArmorForge.forge(this.block)) {
            ItemStack current = this.player.getInventory().getItem(ArmorForge.SLOTS[this.selected]);
            ItemDef d = ItemModule.defOf(current);
            if (d != null
               && d.isArmor()
               && this.quoted != null
               && this.quoted.equals(current)
               && ArmorStats.tier(current) < PantheonModule.forgeLimit(this.player)) {
               int next = ArmorStats.tier(current) + 1;
               ItemStack[] storage = this.player.getInventory().getStorageContents();

               for (Entry<String, Integer> e : ArmorStats.cost(next).entrySet()) {
                  ItemStack mat = ArmorForge.material(e.getKey());
                  int count = 0;

                  for (ItemStack s : storage) {
                     if (ArmorForge.matches(s, mat)) {
                        count += s.getAmount();
                     }
                  }

                  if (count < e.getValue()) {
                     this.player.sendMessage(Component.text("More materials needed.", NamedTextColor.RED));
                     return;
                  }
               }

               ItemStack result = current.clone();
               ArmorStats.forge(result, next);
               if (next == 9) {
                  PantheonArmor.attune(result, this.god);
               }

               for (int i = 0; i < storage.length; i++) {
                  if (storage[i] != null) {
                     storage[i] = storage[i].clone();
                  }
               }

               for (Entry<String, Integer> e : ArmorStats.cost(next).entrySet()) {
                  ItemStack mat = ArmorForge.material(e.getKey());
                  int left = e.getValue();

                  for (int ix = 0; ix < storage.length && left > 0; ix++) {
                     if (ArmorForge.matches(storage[ix], mat)) {
                        int used = Math.min(left, storage[ix].getAmount());
                        left -= used;
                        storage[ix].setAmount(storage[ix].getAmount() - used);
                     }
                  }
               }

               this.player.getInventory().setStorageContents(storage);
               this.player.getInventory().setItem(ArmorForge.SLOTS[this.selected], result);
               this.player.playSound(this.block.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0F, 1.2F);
               this.open();
            } else {
               this.open();
            }
         } else {
            dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.forge.ArmorForge").runTask(Eventyr.get(), () -> this.player.closeInventory());
         }
      }
   }
}
