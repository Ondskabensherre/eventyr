package dk.ondskabensherre.eventyr.eshop;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Firework;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The Emerald Exclusives: items that exist only in /eshop. They are not in items.json (so no loot table, crate,
 * mage or recipe can ever roll them), carry {@link #TAG} and cannot be used as a crafting or smithing ingredient.
 * Their behaviour is small and local: a grappling rod, a firework popper, an off-hand luck charm, the emerald
 * satchel key, a parrot whistle and a mid-tier emerald tool set.
 */
final class Exclusives implements Listener {

    static final NamespacedKey TAG = Keys.key("eshop_exclusive");
    private static final NamespacedKey POPPER = Keys.key("eshop_popper");
    static final TextColor EMERALD = TextColor.color(0x3DDC84);

    private final EshopModule mod;
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<UUID, Long> grappled = new HashMap<>();

    Exclusives(EshopModule mod) {
        this.mod = mod;
    }

    static String idOf(ItemStack s) {
        if (s == null || s.getType().isAir() || !s.hasItemMeta()) return null;
        return s.getPersistentDataContainer().get(TAG, PersistentDataType.STRING);
    }

    /** Builds one exclusive, or null if the id or its base material is unknown. */
    static ItemStack create(EshopDef.Exclusive x, int amount) {
        Material base = x == null || x.base == null ? null : Material.matchMaterial(x.base);
        if (base == null || !base.isItem()) return null;
        ItemStack s = ItemStack.of(base, Math.max(1, amount));
        s.setData(DataComponentTypes.ITEM_NAME, Component.text(x.name, EMERALD));
        s.setData(DataComponentTypes.ITEM_MODEL, Key.key(Keys.NS, "eshop_" + x.id));
        if (base == Material.PAPER) s.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        List<Component> lore = new ArrayList<>();
        lore.add(line("Emerald Exclusive", EMERALD).decorate(TextDecoration.BOLD));
        for (String l : x.lore) lore.add(line(l, NamedTextColor.GRAY));
        lore.add(line("Sold only at /eshop. Cannot be crafted with.", NamedTextColor.DARK_GRAY));
        s.lore(lore);
        s.editPersistentDataContainer(c -> c.set(TAG, PersistentDataType.STRING, x.id));
        switch (x.kind == null ? "" : x.kind) {
            case "tool" -> {
                s.addUnsafeEnchantment(Enchantment.EFFICIENCY, (int) val(x, "efficiency", 3));
                s.addUnsafeEnchantment(Enchantment.UNBREAKING, (int) val(x, "unbreaking", 3));
            }
            case "charm" -> s.editMeta(m -> m.addAttributeModifier(Attribute.LUCK,
                    new AttributeModifier(Keys.key("eshop_clover_luck"), val(x, "luck", 1), AttributeModifier.Operation.ADD_NUMBER,
                            EquipmentSlotGroup.OFFHAND)));
            default -> { }
        }
        return s;
    }

    private static double val(EshopDef.Exclusive x, String k, double fallback) {
        Double v = x.values == null ? null : x.values.get(k);
        return v == null ? fallback : v;
    }

    static Component line(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private EshopDef.Exclusive def(ItemStack s) {
        String id = idOf(s);
        return id == null ? null : mod.exclusive(id);
    }

    private boolean ready(Player p, long ms) {
        long now = System.currentTimeMillis();
        Long until = cooldown.get(p.getUniqueId());
        if (until != null && until > now) return false;
        cooldown.put(p.getUniqueId(), now + ms);
        return true;
    }

    // ------------------------------------------------------------------ right-click items

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        EshopDef.Exclusive x = def(e.getItem());
        if (x == null || x.kind == null) return;
        Player p = e.getPlayer();
        if (dk.ondskabensherre.eventyr.util.Input.skip(p)) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && dk.ondskabensherre.eventyr.util.Input.blockFirst(e)) return;
        switch (x.kind) {
            case "popper" -> {
                e.setCancelled(true);
                dk.ondskabensherre.eventyr.util.Input.claim(p);
                if (ready(p, (long) val(x, "cooldown_ms", 1200))) popper(p);
            }
            case "satchel" -> {
                e.setCancelled(true);
                dk.ondskabensherre.eventyr.util.Input.claim(p);
                mod.openSatchel(p);
            }
            case "parrot" -> {
                e.setCancelled(true);
                dk.ondskabensherre.eventyr.util.Input.claim(p);
                parrot(p, e.getItem());
            }
            default -> { }
        }
    }

    private void popper(Player p) {
        Location at = p.getEyeLocation().add(p.getLocation().getDirection().multiply(0.6));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Color[] palette = {Color.fromRGB(0x3DDC84), Color.fromRGB(0x9CFFB5), Color.fromRGB(0xFFD24A), Color.fromRGB(0x2FB5FF),
                Color.fromRGB(0xFF6FAE), Color.WHITE};
        FireworkEffect.Type[] types = {FireworkEffect.Type.BALL, FireworkEffect.Type.BALL_LARGE, FireworkEffect.Type.STAR,
                FireworkEffect.Type.BURST};
        p.getWorld().spawn(at, Firework.class, fw -> {
            var meta = fw.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder().with(types[r.nextInt(types.length)])
                    .withColor(palette[r.nextInt(palette.length)], palette[r.nextInt(palette.length)])
                    .withFade(palette[r.nextInt(palette.length)]).flicker(r.nextBoolean()).trail(true).build());
            meta.setPower(1);
            fw.setFireworkMeta(meta);
            fw.setShooter(p);
            fw.setVelocity(p.getLocation().getDirection().multiply(0.9).add(new Vector(0, 0.35, 0)));
            fw.getPersistentDataContainer().set(POPPER, PersistentDataType.BYTE, (byte) 1);
        });
        p.playSound(p.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1f, 1.2f);
    }

    /** Popper fireworks are confetti: they never hurt anyone. */
    @EventHandler(ignoreCancelled = true)
    public void onPopperHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Firework fw && fw.getPersistentDataContainer().has(POPPER)) e.setCancelled(true);
    }

    private void parrot(Player p, ItemStack whistle) {
        dk.ondskabensherre.eventyr.gang.PetModule pets = dk.ondskabensherre.eventyr.gang.PetModule.get();
        if (pets == null || whistle == null || whistle.getAmount() < 1) return;
        // Free the consumed slot for its soulbound charm. Restore it if no charm was granted.
        whistle.setAmount(whistle.getAmount() - 1);
        if (!pets.grant(p, "emerald_parrot")) {
            whistle.setAmount(whistle.getAmount() + 1);
            return;
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PARROT_AMBIENT, 1f, 1.3f);
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1.8, 0), 12, 0.4, 0.3, 0.4, 0);
    }

    // ------------------------------------------------------------------ grappling hook

    @EventHandler(ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        ItemStack rod = p.getInventory().getItemInMainHand();
        EshopDef.Exclusive x = def(rod);
        if (x == null || !"grapple".equals(x.kind)) {
            rod = p.getInventory().getItemInOffHand();
            x = def(rod);
            if (x == null || !"grapple".equals(x.kind)) return;
        }
        if (e.getState() != PlayerFishEvent.State.IN_GROUND) return;
        FishHook hook = e.getHook();
        if (!p.getWorld().equals(hook.getWorld())) return;
        if (!ready(p, (long) val(x, "cooldown_ms", 1500))) { p.sendActionBar(line("The hook is still winding back.", NamedTextColor.YELLOW)); return; }
        Vector to = hook.getLocation().toVector().subtract(p.getLocation().toVector());
        double dist = to.length();
        double max = val(x, "range", 24);
        if (dist < 1.5 || dist > max) return;
        double speed = Math.min(val(x, "max_speed", 2.1), 0.45 + dist * 0.12);
        p.setVelocity(to.normalize().multiply(speed).add(new Vector(0, 0.42, 0)));
        p.setFallDistance(0);
        grappled.put(p.getUniqueId(), System.currentTimeMillis() + 3000);
        p.playSound(p.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 1f, 1.4f);
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, hook.getLocation(), 8, 0.2, 0.2, 0.2, 0);
    }

    /** A grapple swing never ends in fall damage within 3 seconds of the pull. */
    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL || !(e.getEntity() instanceof Player p)) return;
        Long until = grappled.get(p.getUniqueId());
        if (until != null && until > System.currentTimeMillis()) {
            e.setCancelled(true);
            grappled.remove(p.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ never an ingredient

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack s : e.getInventory().getMatrix()) {
            if (idOf(s) != null) { e.getInventory().setResult(null); return; }
        }
    }

    @EventHandler
    public void onSmith(PrepareSmithingEvent e) {
        for (ItemStack s : e.getInventory().getContents()) {
            if (idOf(s) != null) { e.setResult(null); return; }
        }
    }

    void forget(UUID id) {
        cooldown.remove(id);
        grappled.remove(id);
    }

    static Eventyr plugin() {
        return Eventyr.get();
    }
}
