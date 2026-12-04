package dk.ondskabensherre.eventyr.artifact;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Where artifacts come from (mob kills, elites, bosses, chests, fishing) and the merge recipe: two identical artifacts
 * of the same level in a crafting grid become one of the next level. Also the kill-time artifact powers (emeralds,
 * double drops).
 */
final class Drops implements Listener {

    private static final String[] RARITY = {"common", "uncommon", "rare", "epic", "legendary", "mythic"};
    private final ArtifactModule m;

    Drops(ArtifactModule m) {
        this.m = m;
    }

    /** Every new-style artifact id (type "artifact"). */
    List<String> pool() {
        List<String> out = new ArrayList<>();
        for (ItemDef d : Eventyr.get().content().items.values()) if ("artifact".equals(d.type)) out.add(d.id);
        out.sort(String::compareTo);
        return out;
    }

    /** A random artifact; {@code shift} moves the rarity weights toward the rare end (bosses). */
    ItemStack roll(int shift) {
        double[] w = {40, 28, 18, 9, 4, 1};
        double total = 0;
        double[] ww = new double[w.length];
        for (int i = 0; i < w.length; i++) {
            ww[i] = w[Math.max(0, Math.min(w.length - 1, i - shift))] * (i < shift ? 0.25 : 1);
            total += ww[i];
        }
        double r = ThreadLocalRandom.current().nextDouble() * total;
        int rar = 0;
        for (; rar < ww.length - 1; rar++) { r -= ww[rar]; if (r <= 0) break; }
        List<String> pick = new ArrayList<>();
        for (int k = 0; k < RARITY.length && pick.isEmpty(); k++) {
            int want = Math.max(0, rar - k);
            for (ItemDef d : Eventyr.get().content().items.values()) {
                if ("artifact".equals(d.type) && !dk.ondskabensherre.eventyr.loot.LootPolicy.dedicated(d)
                        && RARITY[want].equals(d.rarity)) pick.add(d.id);
            }
        }
        if (pick.isEmpty()) return null;
        return ItemModule.get().create(pick.get(ThreadLocalRandom.current().nextInt(pick.size())), 1);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        if (dk.ondskabensherre.eventyr.testing.PracticeRules.inside(dead)) return;
        Player killer = dead.getKiller();
        if (killer == null || dead instanceof Player) return;
        var pdc = dead.getPersistentDataContainer();
        boolean boss = pdc.has(dk.ondskabensherre.eventyr.boss.BossModule.BOSS) || pdc.has(dk.ondskabensherre.eventyr.worldboss.WorldBossModule.BOSS_KEY);
        boolean elite = pdc.has(dk.ondskabensherre.eventyr.mob.MobModule.ELITE);
        boolean custom = pdc.has(Keys.MOB_ID);
        if (pdc.has(dk.ondskabensherre.eventyr.mob.MobModule.SUMMONED) || pdc.has(dk.ondskabensherre.eventyr.mob.MobModule.DUMMY)) return;
        double luck = 1 + 0.08 * Math.max(0, ArtifactModule.value(killer, "luck"));
        double chance = boss ? m.num("drops.boss", 0.45) : elite ? m.num("drops.elite", 0.07)
                : custom ? m.num("drops.custom_mob", 0.012) : dead instanceof Enemy ? m.num("drops.mob", 0.004) : 0;
        if (ThreadLocalRandom.current().nextDouble() < chance * luck) {
            ItemStack a = roll(boss ? 2 : elite ? 1 : 0);
            if (a != null) {
                e.getDrops().add(a);
                announce(killer, a);
            }
        }
        // double drops and emeralds (Ring of Fortune, Midas Grips, Fortune set)
        if (!boss && ThreadLocalRandom.current().nextDouble() < ArtifactModule.value(killer, "double_drops")) {
            List<ItemStack> copy = new ArrayList<>();
            for (ItemStack s : e.getDrops()) if (s != null && !ArtifactModule.isArtifact(s)) copy.add(s.clone());
            e.getDrops().addAll(copy);
            killer.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, dead.getLocation().add(0, 1, 0), 12, 0.4, 0.4, 0.4, 0);
        }
        if (dead instanceof Enemy && ThreadLocalRandom.current().nextDouble() < ArtifactModule.value(killer, "emerald_drop")) {
            e.getDrops().add(new ItemStack(Material.EMERALD, 1 + ThreadLocalRandom.current().nextInt(3)));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLoot(LootGenerateEvent e) {
        if (!(e.getInventoryHolder() instanceof org.bukkit.block.Container)) return;
        double luck = e.getEntity() instanceof Player p ? 1 + 0.08 * Math.max(0, ArtifactModule.value(p, "luck")) : 1;
        if (ThreadLocalRandom.current().nextDouble() >= m.num("drops.chest", 0.08) * luck) return;
        ItemStack a = roll(e.getLootTable().getKey().getKey().contains("end_city") || e.getLootTable().getKey().getKey().contains("ancient") ? 1 : 0);
        if (a != null) e.getLoot().add(a);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFish(dk.ondskabensherre.eventyr.fishing.FishCaughtEvent e) {
        double chance = m.num("drops.fishing", 0.03) * (1 + ArtifactModule.value(e.getPlayer(), "fish_luck"));
        if (ThreadLocalRandom.current().nextDouble() >= chance) return;
        ItemStack a = roll(0);
        if (a == null) return;
        e.getPlayer().getInventory().addItem(a).values().forEach(x -> e.getPlayer().getWorld().dropItem(e.getPlayer().getLocation(), x));
        announce(e.getPlayer(), a);
    }

    private static void announce(Player p, ItemStack a) {
        ItemDef d = ItemModule.defOf(a);
        if (d == null) return;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.6f);
        p.sendMessage(Component.text("✦ Artifact found: ", TextColor.color(0xE8C547)).append(a.effectiveName()));
        if ("legendary".equals(d.rarity) || "mythic".equals(d.rarity)) {
            Bukkit.broadcast(Component.text("✦ " + p.getName() + " found ", TextColor.color(0xE8C547)).append(a.effectiveName()));
        }
    }

    // ------------------------------------------------------------------ merging

    private ItemStack merged(ItemStack[] matrix) {
        ItemStack a = null, b = null;
        for (ItemStack s : matrix) {
            if (s == null || s.isEmpty()) continue;
            if (a == null) a = s;
            else if (b == null) b = s;
            else return null;
        }
        if (a == null || b == null || a.getAmount() != 1 || b.getAmount() != 1) return null;
        ItemDef da = ItemModule.defOf(a), db = ItemModule.defOf(b);
          if (da != null && dk.ondskabensherre.eventyr.mythic.WatcherRewards.unique(da.id)) return null;
        if (da == null || db == null || !da.id.equals(db.id) || !ArtifactModule.isArtifact(a)) return null;
        int la = ArtifactModule.level(a), lb = ArtifactModule.level(b);
        if (la != lb || la >= ArtifactModule.MAX_LEVEL) return null;
        ItemStack out = a.clone();
        out.editPersistentDataContainer(pdc -> {
            pdc.set(ArtifactModule.LEVEL, PersistentDataType.INTEGER, la + 1);
            pdc.remove(ArtifactModule.WORN_AT);
        });
        ArtifactModule.decorate(out);
        return out;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareItemCraftEvent e) {
        ItemStack r = merged(e.getInventory().getMatrix());
        if (r != null) e.getInventory().setResult(r);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTake(InventoryClickEvent e) {
        if (!(e.getInventory() instanceof CraftingInventory inv) || e.getSlotType() != InventoryType.SlotType.RESULT) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        ItemStack r = merged(inv.getMatrix());
        if (r == null) return;
        e.setCancelled(true);
        inv.setMatrix(new ItemStack[inv.getMatrix().length]);
        inv.setResult(null);
        p.getInventory().addItem(r).values().forEach(x -> p.getWorld().dropItem(p.getLocation(), x));
        p.playSound(p.getLocation(), Sound.BLOCK_SMITHING_TABLE_USE, 1f, 1.2f);
        p.sendMessage(Component.text("Merged! ", TextColor.color(0xFFD34D)).append(r.effectiveName())
                .append(Component.text(" is now level " + ArtifactModule.level(r) + ".", TextColor.color(0xFFD34D))));
    }
}
