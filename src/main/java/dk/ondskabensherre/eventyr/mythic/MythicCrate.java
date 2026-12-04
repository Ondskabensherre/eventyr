package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.advancement.AdvancementModule;
import dk.ondskabensherre.eventyr.casino.CrateModule;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.Input;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

final class MythicCrate implements Listener {
   static final String ID = "mythic_crate";
   static final NamespacedKey PRIZE = Keys.key("mythic_crate_prize");
   static final List<String> WAVE_TWO = List.of(
      "gavel_of_the_last_judge", "the_fools_deck", "world_tree_branch", "gjallar_horn_of_ending", "shadowblade_of_the_monarch"
   );
   private final Bond bond;
   private final MythicStore store;
   private final Set<UUID> spinning = new HashSet<>();

   MythicCrate(Bond bond, MythicStore store) {
      this.bond = bond;
      this.store = store;
   }

   boolean spinning(Player player) {
      return this.spinning.contains(player.getUniqueId());
   }

   List<String> available() {
      return WAVE_TWO.stream()
         .filter(id -> Eventyr.get().content().mythics.containsKey(id) && Eventyr.get().content().items.containsKey(id) && this.bond.available(id))
         .toList();
   }

   static boolean optedOut(String name) {
      for (String n : Eventyr.get().getConfig().getStringList("mythics.crate_optout")) {
         if (n.equalsIgnoreCase(name)) {
            return true;
         }
      }

      return false;
   }

   static void registerOptOut() {
      CommandHub.register(
         Commands.literal("mythiccrate")
            .executes(
               ctx -> {
                  if (ctx.getSource().getSender() instanceof Player p) {
                     p.sendMessage(
                        Component.text(
                           "Mythic Crate drops: " + (optedOut(p.getName()) ? "OFF" : "ON") + ". Use /mythiccrate on or /mythiccrate off.", NamedTextColor.GOLD
                        )
                     );
                  }

                  return 1;
               }
            )
            .then(Commands.literal("on").executes(ctx -> setOptOut(ctx.getSource().getSender(), false)))
            .then(Commands.literal("off").executes(ctx -> setOptOut(ctx.getSource().getSender(), true))),
         "Turn your own Mythic Crate drops from world bosses on or off"
      );
   }

   private static int setOptOut(CommandSender s, boolean off) {
      if (s instanceof Player p) {
         List<String> names = new ArrayList<>(Eventyr.get().getConfig().getStringList("mythics.crate_optout"));
         names.removeIf(n -> n.equalsIgnoreCase(p.getName()));
         if (off) {
            names.add(p.getName());
         }

         Eventyr.get().getConfig().set("mythics.crate_optout", names);
         Eventyr.get().saveConfig();
         p.sendMessage(
            Component.text(
               off ? "You will no longer get Mythic Crates from world bosses." : "You can get Mythic Crates from world bosses again.", NamedTextColor.GOLD
            )
         );
         return 1;
      } else {
         return 0;
      }
   }

   boolean drop(UUID player, String name) {
      if (!this.available().isEmpty() && !optedOut(name)) {
         boolean guaranteed = this.guaranteed(player, name);
         if (!guaranteed && ThreadLocalRandom.current().nextDouble() >= 0.075 * dk.ondskabensherre.eventyr.loot.MythicDropRates.poolFactor(this.available())) {
            return false;
         } else {
            ItemStack token = ItemModule.get() == null ? null : ItemModule.get().create("mythic_crate", 1);
            return token == null ? false : this.recordDrop(player, guaranteed, token);
         }
      } else {
         return false;
      }
   }

   boolean guaranteed(UUID player, String name) {
      return false;
   }

   boolean recordDrop(UUID player, boolean guaranteed, ItemStack token) {
      this.store.addPending(player, token);
      if (guaranteed) {
         this.store.crateGuarantees.add(player);
      }

      this.store.dirty();
      return this.store.save(false);
   }

   @EventHandler(
      priority = EventPriority.LOW
   )
   public void use(PlayerInteractEvent e) {
      if (Eventyr.get().module(CrateModule.class) == null) {
         if (e.getHand() == EquipmentSlot.HAND && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            Player p = e.getPlayer();
            ItemStack item = p.getInventory().getItemInMainHand();
            if ("mythic_crate".equals(ItemModule.idOf(item)) && !Input.skip(p) && !Input.blockFirst(e)) {
               e.setCancelled(true);
               Input.claim(p);
               this.open(p, item, p.getLocation());
            }
         }
      }
   }

   boolean open(Player p, ItemStack item, Location origin) {
      return this.open(p, item, origin, null);
   }

   boolean open(final Player p, ItemStack item, Location origin, UUID receipt) {
      if (!this.store.writable() || p.isDead() || !p.isOnline() || item == null || item.isEmpty() || !"mythic_crate".equals(ItemModule.idOf(item))) {
         return false;
      } else if (receipt != null && this.store.openedCrates.contains(receipt)) {
         return true;
      } else if (this.spinning.contains(p.getUniqueId())) {
         return false;
      } else {
         final List<String> pool = this.available();
         if (pool.isEmpty()) {
            if (receipt != null) {
               this.store.openedCrates.add(receipt);
            }

            this.store.addPending(p.getUniqueId(), new ItemStack(Material.EMERALD, 32));
            this.store.addPending(p.getUniqueId(), new ItemStack(Material.DIAMOND, 8));
            this.store.dirty();
            if (!this.store.save(false)) {
               return false;
            } else {
               item.setAmount(item.getAmount() - 1);
               this.bond.deliverPending(p);
               p.sendMessage(Component.text("Every wave-two mythic is claimed. Your crate held 32 emeralds and 8 diamonds.", NamedTextColor.GOLD));
               return true;
            }
         } else if (p.getInventory().firstEmpty() < 0 && item.getAmount() > 1) {
            p.sendMessage(Component.text("Make one inventory slot free for your mythic.", NamedTextColor.RED));
            return false;
         } else {
            final String winner = dk.ondskabensherre.eventyr.loot.MythicDropRates.pick(pool, ThreadLocalRandom.current());
            if (receipt != null) {
               this.store.openedCrates.add(receipt);
            }

            if (!this.bond.reserveCrate(p, winner)) {
               if (receipt != null) {
                  this.store.openedCrates.remove(receipt);
               }

               return false;
            } else {
               item.setAmount(item.getAmount() - 1);
               this.spinning.add(p.getUniqueId());
               final MythicCrate.Reel reel = new MythicCrate.Reel();
               reel.inv = Bukkit.createInventory(reel, 27, Component.text("The Mythic Crate", Bond.MYTHIC));
               ItemStack frame = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
               frame.editMeta(m -> m.displayName(Component.text(" ")));

               for (int i = 0; i < 27; i++) {
                  reel.inv.setItem(i, frame);
               }

               ItemStack marker = new ItemStack(Material.NETHER_STAR);
               marker.editMeta(m -> m.displayName(Component.text("▼ Your mythic ▼", NamedTextColor.GOLD)));
               reel.inv.setItem(4, marker);
               reel.inv.setItem(22, marker);

               for (int i = 9; i < 18; i++) {
                  reel.inv.setItem(i, preview(pool.get((i - 9) % pool.size())));
               }

               p.openInventory(reel.inv);
               CrateModule.showMythic(origin, reel.inv, pool.stream().map(MythicCrate::preview).toList(), preview(winner));
               MFx.start(new MFx.Effect() {
                  int next;
                  int steps;
                  boolean finished;

                  {
                     Objects.requireNonNull(MythicCrate.this);
                  }

                  @Override
                  public boolean tick(int age) {
                     if (!p.isOnline() || p.isDead()) {
                        return false;
                     } else if (age < this.next) {
                        return true;
                     } else {
                        for (int i = 0; i < 8; i++) {
                           reel.inv.setItem(9 + i, reel.inv.getItem(10 + i));
                        }

                        String icon = this.steps == 25 ? winner : pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                        reel.inv.setItem(17, MythicCrate.preview(icon));
                        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.7F, Math.max(0.6F, 1.9F - this.steps * 0.035F));
                        this.steps++;
                        this.next = age + 1 + this.steps * this.steps / 80;
                        if (this.steps < 30) {
                           return true;
                        } else {
                           reel.inv.setItem(13, MythicCrate.preview(winner));
                           MythicCrate.this.finish(p, winner);
                           this.finished = true;
                           return false;
                        }
                     }
                  }

                  @Override
                  public void end() {
                     MythicCrate.this.spinning.remove(p.getUniqueId());
                     if (!this.finished && p.isOnline()) {
                        MythicCrate.this.finish(p, winner);
                     }
                  }
               });
               return true;
            }
         }
      }
   }

   private void finish(Player p, String winner) {
      this.bond.deliverPending(p);
   }

   static void present(Player p, ItemStack stack) {
      if (stack.getPersistentDataContainer().has(PRIZE)) {
         stack.editPersistentDataContainer(pdc -> pdc.remove(PRIZE));
         String winner = ItemModule.idOf(stack);
         p.showTitle(Title.title(Component.text(Bond.name(winner), Bond.MYTHIC), Component.text("MYTHIC PULLED", NamedTextColor.GOLD)));
         p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 1.3F, 0.8F);
         p.getWorld().spawnParticle(Particle.FIREWORK, p.getLocation().add(0.0, 1.0, 0.0), 65, 0.8, 1.0, 0.8, 0.15);
         Bukkit.broadcast(Component.text(p.getName() + " pulled the " + Bond.name(winner) + "!", Bond.MYTHIC));
         AdvancementModule.event(p, "mythic_claim");
      }
   }

   private static ItemStack preview(String id) {
      return ItemModule.preview(ItemModule.get().template(id, 1));
   }

   private static void give(Player p, ItemStack stack) {
      p.getInventory().addItem(new ItemStack[]{stack}).values().forEach(over -> {
         Item dropped = p.getWorld().dropItem(p.getLocation(), over);
         dropped.setOwner(p.getUniqueId());
      });
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void click(InventoryClickEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof MythicCrate.Reel) {
         e.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.LOWEST
   )
   public void drag(InventoryDragEvent e) {
      if (e.getView().getTopInventory().getHolder(false) instanceof MythicCrate.Reel) {
         e.setCancelled(true);
      }
   }

   static final class Reel implements InventoryHolder {
      Inventory inv;

      @Override
      public Inventory getInventory() {
         return this.inv;
      }
   }
}
