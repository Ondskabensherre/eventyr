package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Targets;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** A visible three-card hand, eight tarot effects, reversed fortunes and an eight-second World procession. */
final class FoolsDeck implements Moveset {
    static final String ID = "the_fools_deck";
    private static final int GOLD = 0xFFD98A;
    enum Tarot {
        TOWER("The Tower", 0x91BEFF), DEATH("Death", 0xAE8BCC), SUN("The Sun", 0xFFC857),
        MOON("The Moon", 0xA6ACFF), STAR("The Star", 0x87F5E1), JUSTICE("Justice", 0xF2A6AD),
        WHEEL("Wheel of Fortune", 0xDB9CFF), HANGED("The Hanged Man", 0x92CBA6);
        final String title;
        final int color;
        Tarot(String title, int color) { this.title = title; this.color = color; }
    }
    record Card(Tarot tarot, boolean reversed) {
        String title() { return tarot.title + (reversed ? " (reversed)" : ""); }
    }
    private static final class Hand {
        final List<Card> cards = new ArrayList<>();
        final List<ItemDisplay> fan = new ArrayList<>();
        long drawAt, deathUntil, moonUntil;
        double deathPower = 1, moonPower = 1;
        boolean busy;
        Cine.Cast deathCast, moonCast;
    }
    private final Map<UUID, Hand> hands = new HashMap<>();
    private final Map<Cine.Cast, CastBudget> fortunes = new java.util.WeakHashMap<>();

    private static double pw() { return Power.of(ID); }
    @Override public boolean melee() { return false; }
    @Override public int color() { return GOLD; }
    @Override public String glyph() { return "✧"; }

    static ItemStack art(Card card) {
        return art(card.tarot.name().toLowerCase(java.util.Locale.ROOT));
    }

    static ItemStack art(String face) {
        ItemStack stack = new ItemStack(Material.PAPER);
        stack.setData(DataComponentTypes.ITEM_MODEL, Key.key("eventyr:tarot_" + face));
        return stack;
    }

    private static ItemDisplay cardDisplay(Player p, Location at, ItemStack stack, float scale) {
        ItemDisplay display = MFx.own(p, MFx.item(at, stack, scale));
        display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
        return display;
    }

    private static Card random() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return new Card(Tarot.values()[r.nextInt(Tarot.values().length)], r.nextDouble() < 0.25);
    }

    private Hand hand(Player p) { return hands.computeIfAbsent(p.getUniqueId(), id -> new Hand()); }

    private void draw(Player p, Hand h) {
        if (h.cards.size() >= 3) return;
        Card card = random(); h.cards.add(card);
        p.sendMessage(Component.text("Fated Draw: " + card.title(), TextColor.color(card.tarot.color)));
        MFx.flash(MFx.hand(p), card.tarot.color);
        MFx.sound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.7f, 1.8f);
        Cine.Cast draw = new Cine.Cast(p, false);
        MythicVisuals.cue(draw, MFx.hand(p), 0.7, 4, MythicVisuals.Theme.FATE);
        MythicVisuals.contact(draw, MFx.hand(p), 0.65, MythicVisuals.Theme.FATE, false);
        rebuild(p, h);
        for (int i = 0; i < h.fan.size(); i++) MFx.shape(h.fan.get(i), new Vector3f(),
                new Quaternionf().rotateZ(h.cards.get(i).reversed ? (float) Math.PI : 0), new Vector3f(0.45f), 5);
    }

    private static void clearFan(Hand h) { h.fan.forEach(MFx::remove); h.fan.clear(); }

    private void rebuild(Player p, Hand h) {
        clearFan(h);
        for (Card c : h.cards) h.fan.add(cardDisplay(p, MFx.hand(p), art(c), 0.45f));
    }

    @Override public void held(Player p, PState s, long now) {
        Hand h = hand(p);
        if (h.drawAt <= now) { h.drawAt = now + 300; if (!MythicLocks.locked(p)) draw(p, h); }
        if (h.fan.size() != h.cards.size() || h.fan.stream().anyMatch(d -> !d.isValid())) rebuild(p, h);
        if (now % 2 == 0) {
            for (int i = 0; i < h.fan.size(); i++) {
                double offset = i - (h.fan.size() - 1) / 2.0;
                Location at = MFx.hand(p).add(MFx.right(p.getLocation()).multiply(offset * 0.28)).add(0, 0.12 + Math.sin(now * 0.08 + i) * 0.04, 0);
                at.setYaw(p.getLocation().getYaw()); at.setPitch(0);
                ItemDisplay d = h.fan.get(i); d.teleport(at);
                MFx.shape(d, new Vector3f(), new Quaternionf().rotateZ((float) (-offset * 0.3 + (h.cards.get(i).reversed ? Math.PI : 0))), new Vector3f(0.45f), 2);
            }
        }
        if (now % 8 == 0) MFx.dust(MFx.hand(p), h.cards.isEmpty() ? GOLD : h.cards.getFirst().tarot.color,
                s.meter >= 100 ? 1.1f : 0.6f, 2, 0.08);
    }

    @Override public void unheld(Player p, PState s) { Hand h = hands.get(p.getUniqueId()); if (h != null) clearFan(h); }
    @Override public void killed(Player p, PState s, LivingEntity dead) { Hand h = hand(p); draw(p, h); }
    @Override public String hud(Player p, PState s, long now) {
        Hand h = hand(p);
        return h.cards.isEmpty() ? "Empty hand · next draw " + Math.max(0, (h.drawAt - now + 19) / 20) + "s"
                : "Next: " + h.cards.getFirst().title() + " · " + h.cards.size() + "/3 cards"
                    + (h.moonUntil > now ? " · Moon ready" : h.deathUntil > now ? " · Death ready" : "");
    }

    @Override public void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit) {
        Cine.Cast c = new Cine.Cast(p, false);
        Cine.windup(c, () -> MFx.hand(p), step == 3 ? 6 : 3, GOLD, Particle.ENCHANT, Sound.ITEM_BOOK_PAGE_TURN,
                1.2f, 1.9f, 1, null, false, () -> {
                    for (int i = -1; i <= 1; i++) throwCard(p, c, new Card(Tarot.values()[(step + i + 8) % 8], false),
                            i < 0 ? "fool" : i == 0 ? "magician" : null,
                            p.getEyeLocation().getDirection().rotateAroundY(i * 0.12), direct, step, 1);
                });
    }

    private void hit(Player p, Cine.Cast c, LivingEntity target, double damage) {
        if (!Targets.canHit(p, target)) return;
        Hand h = hand(p);
        long now = Bukkit.getCurrentTick();
        if (h.moonUntil > now) {
            Cine.Cast moon = h.moonCast;
            MythicVisuals.contact(moon == null ? c : moon, MFx.center(target), 1.5, MythicVisuals.Theme.MONARCH, true);
            h.moonUntil = 0; p.removePotionEffect(PotionEffectType.INVISIBILITY);
            double bonus = damage * (3 * h.moonPower - 1);
            if (moon != null) fortuneHit(moon, target, Math.min(bonus, pw() * 100));
        }
        if (h.deathUntil > now) {
            MythicVisuals.contact(h.deathCast == null ? c : h.deathCast, MFx.center(target), 1.5, MythicVisuals.Theme.FATE, true);
            h.deathUntil = 0;
            if (Moves.isBoss(target)) {
                // A bounded hit uses the real boss damage pipeline, including armor and vulnerability phases.
                Cine.Cast death = h.deathCast == null ? c : h.deathCast;
                fortuneHit(death, target, Math.min(MythicControl.maxHealth(target) * (death.ult ? 0.04 : 0.01) * h.deathPower, pw() * (death.ult ? 100 : 70)));
            }
            else if (target.getHealth() <= Cine.maxHp(target) * 0.4) { (h.deathCast == null ? c : h.deathCast).trueHit(target, target.getHealth() + 0.01); return; }
        }
        fortuneHit(c, target, damage);
    }

    /** Reserve part of The World's damage for convergence; random Wheels cannot spend its entire finale. */
    private void fortuneHit(Cine.Cast cast, LivingEntity target, double damage) {
        if (cast.ult) damage = fortunes.computeIfAbsent(cast, key -> new CastBudget())
                .take(target.getUniqueId(), pw() * 300, damage);
        cast.hit(target, damage);
    }

    private void throwCard(Player p, Cine.Cast c, Card card, String face, Vector direction, LivingEntity seek, int step, double power) {
        ItemStack artwork = face == null ? art(card) : art(face);
        ItemDisplay display = c.room(1) ? cardDisplay(p, MFx.hand(p), artwork, 0.6f) : null;
        Bolt bolt = new Bolt(p, p.getEyeLocation().add(direction.clone().multiply(0.5)), direction.clone().multiply(1.6));
        bolt.range = 28;
        bolt.seek = seek; bolt.turn = seek == null ? 0 : 0.08;
        bolt.each = b -> {
            if (display != null && display.isValid()) {
                display.teleport(b.pos);
                MFx.shape(display, new Vector3f(), new Quaternionf().rotateZ((float) Bukkit.getCurrentTick() * 0.5f), new Vector3f(0.6f), 1);
            }
        };
        bolt.trail = l -> {
            MFx.dust(l, 0x191123, 0.85f, 1, 0);
            MFx.dust(l.clone().add(0, 0.04, 0), card.tarot.color, 0.45f, 1, 0);
        };
        bolt.onHit = (victim, at) -> {
            hit(p, c, victim, pw() * (step == 3 ? 11 : 10) * power);   // owner 2026-11-04: M1 cards +25%
            MFx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.6f, 1.7f);
            MFx.quake(at, 5, 1);
            MythicVisuals.contact(c, at, 1.0, MythicVisuals.Theme.FATE, false);
            JudgementFx.seal(c, at, 1.1, card.tarot.color, false);
            if (step == 3) {
                ItemDisplay stuck = c.room(1) ? cardDisplay(p, at, artwork, 0.65f) : null;
                MFx.start(p, new MFx.Effect() {
                    @Override public boolean tick(int age) {
                        if (!victim.isValid() || victim.isDead() || !p.isOnline() || p.isDead() || victim.getWorld() != p.getWorld()) return false;
                        if (stuck != null) stuck.teleport(MFx.center(victim));
                        if (age < 12) { if (age % 3 == 0) MFx.dust(MFx.center(victim), card.tarot.color, 0.9f, 3, 0.1); return true; }
                        c.blast(Targets.near(p, MFx.center(victim), 2.5), MFx.center(victim), pw() * 16 * power, 0.5, 0.15);
                        MFx.flash(MFx.center(victim), card.tarot.color);
                        MFx.sound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.7f, 1.4f);
                        MythicVisuals.contact(c, MFx.center(victim), 2.5, MythicVisuals.Theme.FATE, true);
                        return false;
                    }
                    @Override public void end() { MFx.remove(stuck); }
                });
            }
        };
        bolt.onEnd = (at, any) -> {
            if (display == null) return;
            MFx.start(p, MFx.projectile(p.getUniqueId(), () -> display.getLocation(), new MFx.Effect() {
                @Override public boolean tick(int age) {
                    if (age >= 8 || !p.isOnline() || !p.getWorld().equals(at.getWorld()) || !display.isValid()) return false;
                    display.teleport(at.clone().add(MFx.hand(p).toVector().subtract(at.toVector()).multiply((age + 1) / 8.0)));
                    return true;
                }
                @Override public void end() { MFx.remove(display); }
            }));
        };
        bolt.fire();
    }

    boolean play(Player p) {
        Hand h = hand(p);
        if (h.cards.isEmpty() || h.busy) return false;
        Card card = h.cards.removeFirst(); h.busy = true; rebuild(p, h);
        Cine.Cast c = new Cine.Cast(p, false);
        Location aim = Targets.aim(p, 25);
        MFx.sound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1.7f);
        p.sendActionBar(Component.text("Playing · " + card.title(), TextColor.color(card.tarot.color)));
        MythicModule.pauseHud(p, 16);
        showCard(c, card, 12);
        Cine.windup(c, () -> MFx.hand(p).add(0, 1, 0), 10, card.tarot.color, Particle.ENCHANT,
                Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.6f, 1.6f, 2, null, false, () -> {
                    h.busy = false;
                    effect(p, c, card, aim, 1, 0);
                });
        MFx.later(p, 15, () -> h.busy = false);
        return true;
    }

    private static void showCard(Cine.Cast c, Card card, int life) {
        showCard(c, card, life, 0);
    }

    private static void showCard(Cine.Cast c, Card card, int life, double offset) {
        if (!c.room(1)) return;
        Player p = c.p;
        ItemDisplay d = MFx.own(p, cardDisplay(p, MFx.hand(p).add(MFx.right(p.getLocation()).multiply(offset)).add(p.getLocation().getDirection().setY(0).multiply(0.8)).add(0, 0.12, 0), art(card), 0.65f));
        MFx.shape(d, new Vector3f(), new Quaternionf().rotateZ(card.reversed ? (float) Math.PI : 0), new Vector3f(0.8f), 6);
        MFx.later(p, life, () -> MFx.remove(d));
    }

    private void effect(Player p, Cine.Cast c, Card card, Location aim, double base, int depth) {
        if (!p.isOnline() || p.isDead() || !p.getWorld().equals(aim.getWorld())) return;
        Hand h = hand(p);
        double power = base * (card.reversed ? 2 : 1);
        List<LivingEntity> victims = Targets.near(p, aim, 7);
        LivingEntity target = victims.stream().max(java.util.Comparator.comparingDouble(MythicControl::maxHealth)).orElse(null);
        MFx.flash(aim, card.tarot.color);
        MFx.sound(aim, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.9f, 0.8f);
        MFx.quake(aim, 10, 1);
        tarotStage(c, card, aim);
        MythicVisuals.contact(c, aim, 2.5, MythicVisuals.Theme.FATE, false);
        switch (card.tarot) {
            case TOWER -> {
                Cine.telegraph(aim, 4.5, 8, card.tarot.color, Particle.ELECTRIC_SPARK);
                MFx.later(p, 8, () -> {
                    if (!p.isOnline() || p.isDead()) return;
                    Mythic77Fx.pillar("fate", c, aim, 1.4f, 14, card.tarot.color, 2, 6);
                    for (LivingEntity victim : Targets.near(p, aim, 4.5)) {
                        fortuneHit(c, victim, pw() * 55 * power);
                        Cine.knock(victim, aim, 1, 0.3);
                    }
                    MFx.sound(aim, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.3f, 0.7f);
                    Cine.shake(aim, 16, 2);
                    MythicVisuals.contact(c, aim, 4.5, MythicVisuals.Theme.FATE, true);
                });
            }
            case DEATH -> {
                h.deathUntil = Bukkit.getCurrentTick() + (int) (200 * power); h.deathPower = power; h.deathCast = c;
                // During The World the card attacks immediately as well, keeping its automatic play meaningful.
                if (c.ult && target != null) hit(p, c, target, pw() * 35 * power);
            }
            case SUN -> {
                List<Player> team = new ArrayList<>(Moves.allies(p, 18)); if (!team.contains(p)) team.add(p);
                for (Player ally : team) {
                    if (ally.isDead()) continue;
                    ally.setHealth(Math.min(Cine.maxHp(ally), ally.getHealth() + pw() * 10 * power));
                    ally.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, (int) (120 * power), 0, false, true));
                    MFx.fx(Particle.HEART, MFx.center(ally), 6, 0.5, 0);
                }
            }
            case MOON -> {
                h.moonUntil = Bukkit.getCurrentTick() + 160; h.moonPower = power; h.moonCast = c;
                p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, (int) (100 * power), 0, false, false));
                if (c.ult && target != null) hit(p, c, target, pw() * 22 * power);
            }
            case STAR -> {
                for (int i = 0; i < 8; i++) {
                    LivingEntity seek = victims.isEmpty() ? null : victims.get(i % victims.size());
                    Vector direction = new Vector(Math.cos(i * Math.PI / 4), 0.3, Math.sin(i * Math.PI / 4)).normalize();
                    star(p, c, seek, direction, power);
                }
            }
            case JUSTICE -> {
                MythicLocks.reflect(p, (int) (40 * power), c);
                Cine.shock(c, p.getLocation(), 2.5f, Material.PINK_STAINED_GLASS, card.tarot.color, 5);
            }
            case WHEEL -> {
                // No recursive Wheels: one Wheel always resolves to exactly two non-Wheel cards.
                if (depth == 0) for (int i = 0; i < 2; i++) {
                    Tarot next; do { next = random().tarot; } while (next == Tarot.WHEEL);
                    Card extra = new Card(next, false);
                    showCard(c, extra, 10);
                    effect(p, c, extra, aim, power, 1);
                }
            }
            case HANGED -> {
                if (target != null) { MythicControl.freeze(target, (int) Math.min(Moves.isBoss(target) ? 30 : 80, 40 * power));
                    Mythic77Fx.beam("fate", c, MFx.center(target), MFx.center(target).add(0, 5, 0), 0.12f, Material.IRON_BARS, card.tarot.color, (int) (60 * power)); }
            }
        }
        if (card.reversed) twist(p, card.tarot);
    }

    /** A readable face for every fate: each card keeps its own color and orbit, including reversed fortunes. */
    private static void tarotStage(Cine.Cast c, Card card, Location at) {
        ItemDisplay face = c.room(1) ? MFx.own(c.p, cardDisplay(c.p, MFx.flat0(at).add(0, 2.5, 0), art(card), c.ult ? 2.6f : 1.6f)) : null;
        MFx.start(c.p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age >= 24) return false;
                double a = age * 0.1;
                if (face != null && face.isValid()) {
                    face.teleport(MFx.flat0(at).add(0, 2.5 + age * 0.035, 0));
                    MFx.shape(face, new Vector3f(), new Quaternionf().rotateY((float) a * 0.3f)
                            .rotateZ(card.reversed ? (float) Math.PI : 0), new Vector3f((c.ult ? 2.6f : 1.6f) * (1 - age / 28f)), 2);
                }
                if (age % 3 == 0) {
                    MFx.ring(at.clone().add(0, 0.15, 0), 1.5 + age * 0.08, 16, l -> MFx.dust(l, card.tarot.color, 0.9f, 1, 0));
                    Particle accent = switch (card.tarot) {
                        case TOWER -> Particle.ELECTRIC_SPARK;
                        case DEATH, MOON -> Particle.SOUL_FIRE_FLAME;
                        case SUN, STAR -> Particle.END_ROD;
                        case JUSTICE, HANGED -> Particle.ENCHANT;
                        case WHEEL -> Particle.FIREWORK;
                    };
                    MFx.fx(accent, at.clone().add(Math.cos(a) * 1.7, 1.5, Math.sin(a) * 1.7), 3, 0.2, 0.02);
                }
                return true;
            }
            @Override public void end() { MFx.remove(face); }
        });
    }

    private void star(Player p, Cine.Cast c, LivingEntity seek, Vector direction, double power) {
        Bolt b = new Bolt(p, MFx.hand(p), direction.multiply(1.2));
        b.seek = seek; b.turn = 0.24; b.range = 40;
        b.trail = l -> MFx.fx(Particle.END_ROD, l, 1, 0.02, 0);
        b.onHit = (v, at) -> { hit(p, c, v, pw() * 8 * power); MythicVisuals.contact(c, at, 0.7, MythicVisuals.Theme.FATE, false); };
        b.fire();
    }

    private static void twist(Player p, Tarot tarot) {
        String risk;
        switch (tarot) {
            case TOWER -> { p.setFireTicks(Math.max(p.getFireTicks(), 40)); risk = "The lightning burns your hand."; }
            case DEATH -> { p.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, false, true)); risk = "Death weakens its dealer."; }
            case SUN -> { p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 160, 0, false, true)); risk = "Everyone can see your radiance."; }
            case MOON -> { p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, false, false)); risk = "You lose the light too."; }
            case STAR -> { p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 2, false, true)); risk = "The stars weigh on your feet."; }
            case JUSTICE -> { p.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 100, 1, false, true)); risk = "The scales weaken your own strikes."; }
            case WHEEL -> { p.addPotionEffect(new PotionEffect(PotionEffectType.HUNGER, 120, 2, false, true)); risk = "Fortune takes your strength as food."; }
            case HANGED -> { MythicControl.freeze(p, 20); risk = "For one second, you hang too."; }
            default -> risk = "";
        }
        p.sendMessage(Component.text("Reversed: " + risk, TextColor.color(0xDA91FF)));
    }

    @Override public void sneakUse(Player p, PState s) {
        Hand h = hand(p);
        if (h.cards.isEmpty() || h.busy || !Moves.ready(p, "spread", "Spread")) return;
        Moves.cooldown(p, "spread", 240);
        List<Card> cards = List.copyOf(h.cards); h.cards.clear(); rebuild(p, h);
        EnumMap<Tarot, Integer> counts = new EnumMap<>(Tarot.class);
        for (Card card : cards) counts.merge(card.tarot, 1, Integer::sum);
        int matching = counts.values().stream().mapToInt(n -> n - 1).sum();
        double power = cards.stream().mapToDouble(card -> card.reversed ? 2 : 1).sum();
        Location aim = Targets.aim(p, 28);
        Cine.Cast c = new Cine.Cast(p, false);
        for (int i = 0; i < cards.size(); i++) showCard(c, cards.get(i), 14, (i - (cards.size() - 1) / 2.0) * 0.6);
        Cine.telegraph(aim, 3 + cards.size(), 14, GOLD, Particle.ENCHANT);
        Cine.windup(c, () -> MFx.hand(p), 14, GOLD, Particle.ENCHANT, Sound.BLOCK_BEACON_POWER_SELECT,
                0.7f, 1.8f, 3, null, false, () -> {
                    c.blast(Targets.near(p, aim, 3 + cards.size()), aim, pw() * (32 * power + 24 * matching), 1.5, 0.4);
                    Mythic77Fx.impact("fate", c, aim, 3 + cards.size(), GOLD, Particle.FIREWORK, Material.AMETHYST_BLOCK, 5,
                            Sound.ENTITY_GENERIC_EXPLODE, 0.8f, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 0.6f, Sound.ITEM_BOOK_PAGE_TURN, 1.6f);
                    MythicVisuals.aftermath(c, aim, 5, 32, MythicVisuals.Theme.FATE, 6);
                    JudgementFx.seal(c, aim, 3 + cards.size(), GOLD, false);
                    for (Card card : cards) if (card.reversed) twist(p, card.tarot);
                });
    }

    @Override public void skill3(Player p, PState s, ItemDef def) {
        if (!Moves.ready(p, "card_armor", "Card Armor")) return;
        Moves.cooldown(p, "card_armor", 400);
        MythicLocks.reflect(p, 60);
        Cine.Cast armorCast = new Cine.Cast(p, false);
        List<ItemDisplay> armor = new ArrayList<>();
        for (Tarot tarot : Tarot.values()) if (armorCast.room(1)) armor.add(MFx.own(p, cardDisplay(p, p.getLocation(), art(new Card(tarot, false)), 0.7f)));
        MythicVisuals.awaken(armorCast, p.getLocation(), 2.5, 5, MythicVisuals.Theme.FATE);
        MFx.sound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.6f);
        MFx.quake(p.getLocation(), 6, 1);
        MFx.start(p, new MFx.Effect() {
            @Override public boolean tick(int age) {
                if (age >= 60 || !p.isOnline() || p.isDead()) return false;
                if (age % 20 == 0) {
                    p.sendActionBar(Component.text("Card Armor · reflecting · " + ((60-age+19)/20) + "s", TextColor.color(GOLD)));
                    MythicModule.pauseHud(p, 22);
                }
                if (age % 2 == 0) for (int i = 0; i < armor.size(); i++) {
                    double a = age * 0.25 + i * Math.PI / 4;
                    armor.get(i).teleport(p.getLocation().add(Math.cos(a) * 1.1, 1 + Math.sin(a * 2) * 0.35, Math.sin(a) * 1.1));
                }
                return true;
            }
            @Override public void end() { armor.forEach(MFx::remove); MythicVisuals.aftermath(armorCast, p.getLocation(), 2, 18, MythicVisuals.Theme.FATE, 0); }
        });
    }

    @Override public boolean ultimate(Player p, PState s, ItemDef def) {
        if (s.ulting(Bukkit.getCurrentTick())) return false;
        Cine.Cast c = new Cine.Cast(p, true);
        s.ultUntil = Bukkit.getCurrentTick() + 180;
        Cine.ultFlash(p, GOLD, "✧");
        Location aim = Targets.aim(p, 22);
        Mythic77Fx.halo("fate", c, aim.clone().add(0, 11, 0), 10, 185, MythicVisuals.Theme.FATE, 6);
        MythicVisuals.cue(c, aim.clone().add(0, 3, 0), 8, 20, MythicVisuals.Theme.FATE);
        List<ItemDisplay> ring = new ArrayList<>();
        for (Tarot tarot : Tarot.values()) for (int i = 0; i < 2; i++) {
            if (c.room(1)) ring.add(MFx.own(p, cardDisplay(p, MFx.hand(p), art(new Card(tarot, false)), 1.3f)));
        }
        if (c.room(1)) ring.add(MFx.own(p, cardDisplay(p, MFx.hand(p), art("world"), 4.5f)));
        Cine.telegraph(aim, 10, 20, GOLD, Particle.ENCHANT);
        MFx.start(p, new MFx.Effect() {
            boolean finishing;
            @Override public boolean tick(int age) {
                if (!p.isOnline() || p.isDead() || !p.getWorld().equals(aim.getWorld())) return false;
                JudgementFx.world(c, aim, age);
                if (age % 2 == 0) for (int i = 0; i < ring.size(); i++) {
                    double a = age * (age < 20 ? 0.008 : 0.045) + i * Math.PI * 2 / ring.size();
                    double r = age >= 168 ? Math.max(.4, 8 * (180-age)/12.0) : Math.min(8, 1 + age * 0.4);
                    boolean world = i == ring.size() - 1;
                    Location at = world ? aim.clone().add(0, 7, 0) : aim.clone().add(Math.cos(a) * r, 3 + Math.sin(a * 2) * 1.5, Math.sin(a) * r);
                    ring.get(i).teleport(at);
                    MFx.shape(ring.get(i), new Vector3f(), new Quaternionf().rotateY((float) -a).rotateZ((float) Math.sin(age * 0.1)), new Vector3f(world ? 4.5f : 2.2f), 2);
                }
                if (age >= 20 && age < 180 && (age - 20) % 20 == 0) {
                    Tarot tarot = Tarot.values()[(age - 20) / 20];
                    effect(p, c, new Card(tarot, false), aim, 2, 0);
                    // Each card in The World also cuts the area: healing/defence cards still deal real damage.
                    for (LivingEntity v : Targets.near(p, aim, 12)) hit(p, c, v, pw() * 22);   // owner 2026-11-04: The World did nothing
                    p.sendActionBar(Component.text("The World · " + ((age-20)/20+1) + "/8 · " + tarot.title, TextColor.color(tarot.color)));
                    MythicModule.pauseHud(p, 22);
                    MFx.sound(aim, Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.7f + age / 200f);
                }
                if (age >= 180) {
                    JudgementFx.seal(c, aim, 14, GOLD, false);
                    MFx.sound(aim, Sound.ITEM_TRIDENT_THUNDER, 1.1f, .65f);
                    p.sendActionBar(Component.text("The World · CONVERGENCE", TextColor.color(GOLD)));
                    MythicModule.pauseHud(p, 28);
                    MythicVisuals.contact(c, aim, 10, MythicVisuals.Theme.FATE, false);
                    MythicVisuals.aftermath(c, aim, 10, 35, MythicVisuals.Theme.FATE, 0);
                    LivingEntity biggest = Targets.near(p, aim, 14).stream().max(java.util.Comparator.comparingDouble(MythicControl::maxHealth)).orElse(null);
                    // The finale always lands now (it used to wait for every flying card and was lost if one display was gone):
                    // every enemy in the circle takes the World's judgement, the biggest takes the full weight.
                    for (LivingEntity v : Targets.near(p, aim, 14)) c.hit(v, pw() * (v.equals(biggest) ? 220 : 110));
                    if (biggest != null) Mythic77Fx.impact("fate", c, MFx.center(biggest), 9, GOLD, Particle.FIREWORK, Material.AMETHYST_BLOCK, 6,
                            Sound.ENTITY_GENERIC_EXPLODE, 0.6f, Sound.BLOCK_END_PORTAL_SPAWN, 0.8f, Sound.BLOCK_BELL_USE, 0.7f);
                    Cine.shake(aim, 30, 3);
                    if (biggest != null) {
                        Location end = MFx.center(biggest);
                        finishing = true;
                        int[] pending = {Math.max(1, ring.size())};
                        for (ItemDisplay d : ring.isEmpty() ? java.util.Collections.<ItemDisplay>singletonList(null) : ring) {
                            Location from = d == null ? MFx.hand(p) : d.getLocation();
                            Location[] pos = {from};
                            if (d != null) d.setTeleportDuration(1);
                            MFx.start(p, MFx.projectile(p.getUniqueId(), () -> pos[0], new MFx.Effect() {
                                @Override public boolean tick(int flight) {
                                    if (d != null && !d.isValid() || !biggest.isValid() || !Targets.canHit(p, biggest)) return false;
                                    if (flight < 5) {
                                        pos[0] = from.clone().add(end.toVector().subtract(from.toVector()).multiply((flight + 1) / 5.0));
                                        if (d != null) d.teleport(pos[0]);
                                        return true;
                                    }
                                    if (--pending[0] == 0) {
                                        Mythic77Fx.impact("fate", c, end, 7, GOLD, Particle.FIREWORK, Material.AMETHYST_BLOCK, 4,
                                                Sound.ENTITY_GENERIC_EXPLODE, 0.5f, Sound.BLOCK_END_PORTAL_SPAWN, 0.7f, Sound.BLOCK_BELL_USE, 0.6f);
                                    }
                                    return false;
                                }
                                @Override public void end() { Cine.fadeOut(d, 6); }
                            }));
                        }
                    }
                    return false;
                }
                return true;
            }
            @Override public void end() { if (!finishing) for (ItemDisplay d : ring) Cine.fadeOut(d, 6); }
        });
        return true;
    }

    void quit(Player p) { Hand h = hands.remove(p.getUniqueId()); if (h != null) clearFan(h); }
    void cancelVisuals(Player p) { Hand h = hands.get(p.getUniqueId()); if (h != null) h.busy = false; }
    void clear() { hands.values().forEach(FoolsDeck::clearFan); hands.clear(); fortunes.clear(); }
}
