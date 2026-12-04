package dk.ondskabensherre.eventyr.mastery;

import dk.ondskabensherre.eventyr.*;
import dk.ondskabensherre.eventyr.Module;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.boss.BossModule;
import dk.ondskabensherre.eventyr.boss.BossReserve;
import dk.ondskabensherre.eventyr.mob.MobModule;
import dk.ondskabensherre.eventyr.worldboss.WorldBossModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import java.util.*;
import java.util.function.Consumer;

/** Progress mutates the one physical item in its owner's inventory; projectiles carry identity, never an item copy. */
public final class WeaponMastery implements Module, Listener {
    private static final NamespacedKey XP = Keys.key("mastery_xp"), ID = Keys.key("mastery_identity"),
            SHOT = Keys.key("mastery_shot"), PERK = Keys.key("mastery_perk");
    private record Hit(UUID player, String item, UUID projectile, long tick) {}
    private final Map<UUID, Hit> hits = new HashMap<>();
    private BukkitTask task;
    private Consumer<ItemStack> previous, hook;
    private int beat;

    @Override public void enable() {
        previous = ItemModule.DECORATE;
        Consumer<ItemStack> prev = previous;
        hook = item -> { if (prev != null) prev.accept(item); decorate(item); };
        ItemModule.DECORATE = hook;
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.mastery.WeaponMastery").runTaskTimer(Eventyr.get(), this::tick, 20, 20);
    }
    @Override public void disable() {
        if (task != null) task.cancel();
        hits.clear();
        if (ItemModule.DECORATE == hook) ItemModule.DECORATE = previous;
    }
    /** Private definitions and tools are outside the public weapon progression system. */
    private static String type(ItemStack item) {
        if (item == null || item.isEmpty() || item.getAmount() != 1) return null;
        String id = ItemModule.idOf(item);
        if (id != null) {
            var def = Eventyr.get().content().items.get(id);
            return def != null && def.isWeapon() ? def.type : null;
        }
        String name = item.getType().name();
        if (name.endsWith("_SWORD")) return "sword";
        if (name.endsWith("_AXE")) return "axe";
        if (name.endsWith("_SPEAR")) return "spear";
        return switch (name) {
            case "BOW" -> "bow";
            case "CROSSBOW" -> "crossbow";
            case "TRIDENT" -> "spear";
            case "MACE" -> "mace";
            default -> null;
        };
    }
    private static double xp(ItemStack item) { return item.getPersistentDataContainer().getOrDefault(XP, PersistentDataType.DOUBLE, 0d); }
    private static String identity(ItemStack item) {
        if (type(item) == null) return null;
        String id = item.getPersistentDataContainer().get(ID, PersistentDataType.STRING);
        if (id == null) {
            id = UUID.randomUUID().toString();
            String fresh = id;
            item.editPersistentDataContainer(pdc -> pdc.set(ID, PersistentDataType.STRING, fresh));
        }
        return id;
    }
    private static ItemStack find(Player p, String identity) {
        if (identity == null) return null;
        ItemStack found = null;
        for (ItemStack item : p.getInventory().getContents()) if (type(item) != null
                && identity.equals(item.getPersistentDataContainer().get(ID, PersistentDataType.STRING))) {
            if (found != null) return null; // ambiguous/cloned identities never fan XP out to multiple copies
            found = item;
        }
        return found;
    }
    private static ItemStack weapon(Player p, Entity direct) {
        if (direct instanceof Trident trident && trident.getShooter() == p) return trident.getItemStack();
        if (direct instanceof Projectile projectile) {
            return find(p, projectile.getPersistentDataContainer().get(SHOT, PersistentDataType.STRING));
        }
        return direct == p ? p.getInventory().getItemInMainHand() : null;
    }
    private static Player attacker(Entity direct) {
        if (direct instanceof Player p) return p;
        return direct instanceof Projectile shot && shot.getShooter() instanceof Player p ? p : null;
    }
    private static boolean survival(Player p) { return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE; }
    private static boolean real(LivingEntity entity) {
        return !(entity instanceof Player || entity instanceof ArmorStand || entity instanceof Villager)
                && entity.getEntitySpawnReason() != CreatureSpawnEvent.SpawnReason.COMMAND
                && !entity.getPersistentDataContainer().has(MobModule.DUMMY)
                && !entity.getPersistentDataContainer().has(MobModule.OWNER)
                && !entity.getPersistentDataContainer().has(BossReserve.PRACTICE)
                && !dk.ondskabensherre.eventyr.mythic.ShadowArmy.noRewards(entity);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player p && survival(p)) tag(e.getProjectile(), p.getInventory().getItem(e.getHand()));
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && survival(p)
                && !e.getEntity().getPersistentDataContainer().has(SHOT)) {
            // Bow events know the actual hand. Other thrown projectiles use the weapon held at launch.
            if (e.getEntity() instanceof Trident trident) {
                ItemStack item = trident.getItemStack();
                tag(trident, item);
                trident.setItemStack(item);
            } else tag(e.getEntity(), p.getInventory().getItemInMainHand());
        }
    }
    private static void tag(Entity shot, ItemStack item) {
        String id = identity(item);
        if (id != null) shot.getPersistentDataContainer().set(SHOT, PersistentDataType.STRING, id);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void perk(EntityDamageEvent e) {
        Entity direct = e.getDamageSource().getDirectEntity();
        Player p = attacker(direct);
        if (p == null || !survival(p)) return;
        ItemStack item = weapon(p, direct);
        String type = type(item);
        if (type != null && MasteryRules.level(xp(item)) == 10 && MasteryRules.perk(type).contains("damage")) {
            e.setDamage(e.getDamage() * 1.05);
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim) || !real(victim) || e.getFinalDamage() <= 0) return;
        Entity direct = e.getDamageSource().getDirectEntity();
        Player p = attacker(direct);
        if (p == null || !survival(p)) return;
        ItemStack item = weapon(p, direct);
        String id = identity(item);
        if (victim instanceof Boss && !(victim instanceof EnderDragon && victim.getWorld().getEnvironment() == World.Environment.THE_END))
            bossDamage(p, direct, Math.min(e.getFinalDamage(), victim.getHealth()));
        if (id != null) hits.put(victim.getUniqueId(), new Hit(p.getUniqueId(), id,
                direct instanceof Trident ? direct.getUniqueId() : null, Bukkit.getCurrentTick()));
    }
    @EventHandler(priority = EventPriority.MONITOR)
    public void death(EntityDeathEvent e) {
        Hit hit = hits.remove(e.getEntity().getUniqueId());
        if (hit == null || !real(e.getEntity()) || Bukkit.getCurrentTick() - hit.tick > 200) return;
        Player p = Bukkit.getPlayer(hit.player);
        if (p != null && survival(p) && e.getEntity().getKiller() == p) {
            Entity projectile = hit.projectile == null ? null : Bukkit.getEntity(hit.projectile);
            ItemStack item = projectile instanceof Trident ? weapon(p, projectile) : find(p, hit.item);
            gain(p, item, 20);
            if (projectile instanceof Trident trident && item != null) trident.setItemStack(item);
        }
    }
    /** Called with actual accepted boss damage, since world-boss virtual HP cancels the Bukkit damage event. */
    public static void bossDamage(Player p, Entity direct, double damage) {
        if (p != null && survival(p) && Double.isFinite(damage) && damage > 0) {
            ItemStack item = weapon(p, direct);
            gain(p, item, damage / 100.0);
            if (direct instanceof Trident trident && item != null) trident.setItemStack(item);
        }
    }
    /** Virtual-HP creatures do not emit an EntityDeathEvent. Credit only after their real kill is accepted. */
    public static void kill(Player p, Entity direct) {
        if (p == null || !survival(p)) return;
        ItemStack item = weapon(p, direct);
        gain(p, item, 20);
        if (direct instanceof Trident trident && item != null) trident.setItemStack(item);
    }
    private static void gain(Player p, ItemStack item, double gain) {
        if (type(item) == null || identity(item) == null) return;
        int before = MasteryRules.level(xp(item));
        double next = MasteryRules.add(xp(item), gain);
        item.editPersistentDataContainer(pdc -> pdc.set(XP, PersistentDataType.DOUBLE, next));
        decorate(item);
        int level = MasteryRules.level(next);
        if (before < 5 && level >= 5) dk.ondskabensherre.eventyr.weekly.WeeklyModule.event(p, "mastery", level);
        if (level > before) {
            p.sendMessage(Component.text("Weapon mastery " + level + "/10", NamedTextColor.GOLD).append(Component.text(" - ")).append(item.effectiveName()));
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, .6f, 1.4f);
        }
    }
    public static void decorate(ItemStack item) {
        String type = type(item);
        if (type == null) return;
        int level = MasteryRules.level(xp(item));
        List<Component> lines = new ArrayList<>();
        var lore = item.getData(DataComponentTypes.LORE);
        if (lore != null) for (Component line : lore.lines()) {
            String text = PlainTextComponentSerializer.plainText().serialize(line);
            if (!text.startsWith("Mastery: ") && !text.startsWith("Mastery perk: ")) lines.add(line);
        }
        lines.add(Component.text("Mastery: " + level + "/10" + (level == 10 ? " - Mastered" : " | " + (int) xp(item) + "/" + (int) MasteryRules.threshold(level + 1) + " XP"), NamedTextColor.GOLD));
        lines.add(Component.text("Mastery perk: " + (level >= 5 ? "gold trail" : "gold trail at level 5") + "; "
                + MasteryRules.perk(type) + (level < 10 ? " at level 10" : ""), NamedTextColor.GRAY));
        item.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
        var attrs = ItemAttributeModifiers.itemAttributes();
        var old = item.getData(DataComponentTypes.ATTRIBUTE_MODIFIERS);
        if (old != null) for (var attr : old.modifiers()) if (!attr.modifier().getKey().equals(PERK))
            attrs.addModifier(attr.attribute(), attr.modifier(), attr.getGroup(), attr.display());
        if (level == 10 && !MasteryRules.perk(type).contains("damage")) {
            boolean reach = type.equals("spear") || type.equals("whip");
            attrs.addModifier(reach ? Attribute.ENTITY_INTERACTION_RANGE : Attribute.ATTACK_SPEED,
                    new AttributeModifier(PERK, reach ? 1 : .05, reach ? AttributeModifier.Operation.ADD_NUMBER
                            : AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.MAINHAND), EquipmentSlotGroup.MAINHAND);
        }
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, attrs.build());
        if (level == 10) {
            Component name = item.getData(DataComponentTypes.ITEM_NAME);
            if (name == null) name = Component.translatable(item.getType().translationKey());
            item.setData(DataComponentTypes.ITEM_NAME, name.color(NamedTextColor.GOLD));
            Component custom = item.getData(DataComponentTypes.CUSTOM_NAME);
            if (custom != null) item.setData(DataComponentTypes.CUSTOM_NAME, custom.color(NamedTextColor.GOLD));
        }
    }
    private void tick() {
        long now = Bukkit.getCurrentTick();
        hits.values().removeIf(h -> now - h.tick > 200);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!survival(p)) continue;
            ItemStack item = p.getInventory().getItemInMainHand();
            if (type(item) == null) continue;
            if (beat % 5 == 0) decorate(item); // existing items and vanilla weapons get lore without a content-version bump
            if (MasteryRules.level(xp(item)) >= 5) p.getWorld().spawnParticle(Particle.END_ROD,
                    p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(.6)), 2, .06, .06, .06, 0);
        }
        beat++;
    }
}
