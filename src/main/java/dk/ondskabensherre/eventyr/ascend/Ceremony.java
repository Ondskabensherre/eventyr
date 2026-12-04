package dk.ondskabensherre.eventyr.ascend;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The two altar ceremonies. Both are cosmetic: every durable change (the pact, the delivery) is committed by
 * AscendForge before or at the exact tick the item changes hands, and {@link #finish(boolean)} completes the hand-over
 * early if the player leaves, the forge is removed or the plugin disables.
 */
abstract class Ceremony {
    final Shrine shrine;
    final Player player;
    final World world;
    int t;
    boolean done;
    final List<org.bukkit.entity.Entity> owned = new ArrayList<>();
    final Random random = new Random();

    Ceremony(Shrine shrine, Player player) {
        this.shrine = shrine;
        this.player = player;
        this.world = shrine.world;
    }

    abstract int length();

    abstract void step();

    /** Runs the pending hand-over (receipt or weapon) if it has not happened yet. */
    abstract void handOver();

    /** Returns true when finished. */
    final boolean tick() {
        if (done) return true;
        if (!player.isOnline() || player.isDead() || !shrine.near(player.getLocation(), 64)) {
            finish(true);
            return true;
        }
        step();
        t++;
        if (t >= length()) finish(false);
        return done;
    }

    final void finish(boolean early) {
        if (done) return;
        done = true;
        handOver();
        for (var e : owned) {
            if (e.isValid()) e.remove();
            shrine.untrack(e);
        }
        owned.clear();
        shrine.boost = 1;
        shrine.lift = 0;
        shrine.gyroScale = 1;
        shrine.haloDrop = 0;
        shrine.shaftWidth = 1;
        shrine.lock = 0;
        if (early) for (Player p : world.getPlayers()) for (String cue : CUES)
            p.stopSound("eventyr:ascend." + cue, SoundCategory.BLOCKS);
    }

    <T extends org.bukkit.entity.Entity> T own(T e) {
        owned.add(e);
        return shrine.track(e);
    }

    void sound(Sound s, float vol, float pitch) {
        world.playSound(shrine.altarTop(), s, SoundCategory.BLOCKS, vol, pitch);
    }

    private static final List<String> CUES = List.of("choir_swell", "page_burn", "forge_strike", "radiant_release");

    void cue(String name, float volume) {
        world.playSound(shrine.altarTop(), "eventyr:ascend." + name, SoundCategory.BLOCKS, volume, 1f);
    }

    static double ease(double x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }

    static void move(Display d, Vector3f translation, Quaternionf rot, float scale, int interp) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(interp);
        d.setTransformation(new Transformation(translation, rot, new Vector3f(scale), new Quaternionf()));
    }

    /** A translucent sky beam rising from {@code foot}. Width/length are animated through the transformation. */
    ItemDisplay beam(Location foot) {
        return own(shrine.display(foot, "ascend_beam", 8f, d -> {
            d.setGlowing(true);
            d.setGlowColorOverride(Color.fromRGB(0xFFE79A));
            d.setTransformation(new Transformation(new Vector3f(0, 0, 0), new Quaternionf(), new Vector3f(0.01f, 0.01f, 0.01f), new Quaternionf()));
        }));
    }

    static void beamShape(ItemDisplay d, float width, float length, int interp) {
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(interp);
        d.setTransformation(new Transformation(new Vector3f(0, length / 2f, 0), new Quaternionf(), new Vector3f(width, length, width), new Quaternionf()));
    }

    /** Expanding floor shockwave of white-gold dust (one ring per call, about 40 particles). */
    void shock(double radius) {
        Location c = shrine.at(shrine.plan.altar).subtract(0, 2.85, 0);
        Particle.DustTransition dust = new Particle.DustTransition(Color.fromRGB(0xFFF6D8), Color.fromRGB(0xFFB938), 1.4f);
        int n = (int) Math.max(16, Math.min(44, radius * 4));
        for (int i = 0; i < n; i++) {
            double a = i * Math.PI * 2 / n;
            world.spawnParticle(Particle.DUST_COLOR_TRANSITION, c.clone().add(Math.cos(a) * radius, 0, Math.sin(a) * radius), 1, 0, 0.05, 0, 0, dust);
        }
    }

    // ================================================================================================ submission

    /**
     * ~7.5 s. The book rises out of the player's hands into the rings; its own words peel off as glowing lines,
     * spiral outward and burn into forge runes; the rings spin up; a beam of light goes to the sky through the
     * oculus; the receipt comes down. The pact is already durable when this starts.
     */
    static final class Submit extends Ceremony {
        final ItemStack book;
        final List<String> words;
        final Runnable giveReceipt;
        final Component sealedTitle, sealedSub;
        private boolean given;
        private ItemDisplay bookDisplay, beam;
        private final List<TextDisplay> lines = new ArrayList<>();
        private final List<Integer> born = new ArrayList<>();

        Submit(Shrine shrine, Player player, ItemStack book, List<String> words, Runnable giveReceipt, Component title, Component sub) {
            super(shrine, player);
            this.book = book.clone();
            this.book.setAmount(1);
            this.words = words;
            this.giveReceipt = giveReceipt;
            this.sealedTitle = title;
            this.sealedSub = sub;
        }

        int length() {
            return 155;
        }

        void step() {
            Location top = shrine.altarTop();
            Location ringCentre = shrine.at(shrine.plan.gyro);
            float bookStart = 0.15f, bookPeak = (float) (ringCentre.getY() - top.getY());
            if (t == 0) {
                bookDisplay = own(shrine.display(top, "ascend_book", 1.5f, d -> {
                    d.setTransformation(new Transformation(new Vector3f(0, bookStart, 0), new Quaternionf().rotateX((float) Math.toRadians(12)), new Vector3f(1.5f), new Quaternionf()));
                }));
                cue("choir_swell", 1f);
                sound(Sound.ITEM_BOOK_PAGE_TURN, 1f, 0.8f);
                sound(Sound.BLOCK_ENCHANTMENT_TABLE_USE, 1f, 0.7f);
                sound(Sound.BLOCK_BEACON_POWER_SELECT, 0.7f, 0.6f);
            }
            // 0-40: the book lifts into the rings, turning slowly, while light is drawn in from the pylons
            if (t <= 40 && t % 4 == 0) {
                double k = ease(t / 40.0);
                float h = (float) (bookStart + (bookPeak - bookStart) * k);
                move(bookDisplay, new Vector3f(0, h, 0), new Quaternionf().rotateY((float) (t * 0.055)).rotateX((float) Math.toRadians(12)), 1.5f, 4);
                shrine.boost = 1 + 2.5 * k;
                for (var p : shrine.plan.pylons) {
                    Location from = shrine.at(p);
                    Location to = top.clone().add(0, h, 0);
                    world.spawnParticle(Particle.ENCHANT, to, 0, from.getX() - to.getX(), from.getY() - to.getY(), from.getZ() - to.getZ(), 1);
                    world.spawnParticle(Particle.ENCHANT, to, 0, from.getX() - to.getX(), from.getY() - to.getY() + 1, from.getZ() - to.getZ(), 1);
                }
            }
            if (t == 12 || t == 26) sound(Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, t == 12 ? 0.7f : 0.9f);
            if (t == 38) sound(Sound.ITEM_BOOK_PAGE_TURN, 1f, 1.2f);
            if (t == 40) cue("page_burn", .9f);
            if (t == 98) cue("forge_strike", 1f);
            // 40-100: pages burn into runes. Each of the player's own phrases peels off, spirals out, becomes runes, fades
            for (int j = 0; j < lines.size(); j++) lineStep(lines.get(j), t - born.get(j), j, ringCentre);
            if (t >= 40 && t < 100 && (t - 40) % 4 == 0) {
                int i = (t - 40) / 4;
                if (i < words.size()) spawnLine(words.get(i), ringCentre, i);
            }
            if (t >= 40 && t < 100) {
                double k = (t - 40) / 60.0;
                shrine.boost = 3.5 + 4 * k;
                if (t % 3 == 0) {
                    Location b = ringCentre.clone();
                    world.spawnParticle(Particle.SMALL_FLAME, b, 2, 0.18, 0.12, 0.18, 0.01);
                    world.spawnParticle(Particle.WAX_ON, b, 1, 0.25, 0.2, 0.25, 0);
                }
                if (t % 4 == 0) move(bookDisplay, new Vector3f(0, bookPeak, 0), new Quaternionf().rotateY((float) (t * 0.1)).rotateX((float) Math.toRadians(12)), (float) (1.5 * (1 - 0.85 * k)), 4);
                if (t % 10 == 0) sound(Sound.ITEM_FIRECHARGE_USE, 0.25f, 1.5f + (float) k * 0.4f);
                if (t % 10 == 5) sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.8f + (float) k * 0.8f);
            }
            if (t == 92) sound(Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.4f);
            // 100: the book is gone; a beam of light goes up through the oculus to the sky
            if (t == 100) {
                cue("radiant_release", 1f);
                if (bookDisplay != null) bookDisplay.remove();
                world.spawnParticle(Particle.END_ROD, ringCentre, 40, 0.1, 0.1, 0.1, 0.25);
                world.spawnParticle(Particle.FIREWORK, ringCentre, 30, 0.2, 0.2, 0.2, 0.18);
                beam = beam(ringCentre);
                beamShape(beam, 1.6f, 140f, 8);
                shrine.gyroScale = 1.15;
                shrine.shaftWidth = 2.2;
                sound(Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.8f);
            }
            if (t >= 100 && t < 112) shock(7 + (t - 100) * 0.45);   // from the dais edge out to the rim
            if (t >= 100 && t < 128 && t % 2 == 0) {
                for (int i = 0; i < 6; i++) world.spawnParticle(Particle.END_ROD, ringCentre.clone().add(0, 2 + random.nextDouble() * 40, 0), 0, 0, 0.6, 0, 1);
            }
            if (t == 104) beamShape(beam, 1.1f, 150f, 10);
            // 125-150: beam thins, receipt arrives, title
            if (t == 125) {
                beamShape(beam, 0.02f, 150f, 22);
                shrine.gyroScale = 1;
                shrine.shaftWidth = 1;
            }
            if (t >= 112 && t < 140) shrine.boost = Math.max(1, shrine.boost * 0.92);
            if (t == 132) handOver();
        }

        private void spawnLine(String text, Location centre, int i) {
            Location at = centre.clone();
            TextDisplay d = own(world.spawn(at, TextDisplay.class, x -> {
                Shrine.tag(x);
                x.setViewRange(1.5f);
                x.setTeleportDuration(3);
                x.text(Component.text(text, AscendLook.PALE));
                x.setBillboard(Display.Billboard.CENTER);
                x.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                x.setShadowed(true);
                x.setBrightness(new Display.Brightness(15, 15));
                x.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.1f), new Quaternionf()));
            }));
            lines.add(d);
            born.add(t);
        }

        /** Life of one phrase: 0-14 spiral out, 14 turn into runes with a spark, 14-30 rise and fade, 32 removed. */
        private void lineStep(TextDisplay d, int age, int j, Location centre) {
            if (d == null || !d.isValid()) return;
            double a = j * 2.39996;   // golden angle: phrases never stack on top of each other
            if (age == 1) {
                float r = 2.4f + (j % 3) * 0.6f;
                move(d, new Vector3f((float) (Math.cos(a) * r), (float) (0.4 + (j % 4) * 0.35), (float) (Math.sin(a) * r)), new Quaternionf(), 0.75f, 13);
            } else if (age == 14) {
                d.text(Component.text(d.text() instanceof net.kyori.adventure.text.TextComponent tc ? tc.content() : "*", TextColor.color(0xFFE08A)).font(Key.key("minecraft", "alt")));
                Location spark = centre.clone().add(Math.cos(a) * 2.6, 0.6 + (j % 4) * 0.35, Math.sin(a) * 2.6);
                world.spawnParticle(Particle.ELECTRIC_SPARK, spark, 6, 0.4, 0.1, 0.4, 0.05);
                world.spawnParticle(Particle.SMALL_FLAME, spark, 2, 0.3, 0.05, 0.3, 0.01);
            } else if (age == 16) {
                float r = 3.4f + (j % 3) * 0.7f;
                move(d, new Vector3f((float) (Math.cos(a + 0.6) * r), (float) (2.2 + (j % 4) * 0.5), (float) (Math.sin(a + 0.6) * r)), new Quaternionf(), 0.05f, 15);
            } else if (age == 32) {
                d.remove();
                shrine.untrack(d);
            }
        }

        void handOver() {
            if (given) return;
            given = true;
            giveReceipt.run();
            if (player.isOnline()) {
                player.showTitle(Title.title(sealedTitle, sealedSub, Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(3500), java.time.Duration.ofMillis(900))));
                player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, SoundCategory.PLAYERS, 0.55f, 1.25f);
                player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1, 0), 50, 0.5, 0.8, 0.5, 0.35);
            }
        }
    }

    // ================================================================================================ delivery

    /**
     * ~10 s. Light comes down from the sky into the altar, the rings lock around a rising silhouette, the
     * finished weapon turns in the light, then a flash and the fanfare. The delivery is committed in {@code deliver}
     * at the hand-over tick, immediately before the item is given.
     */
    static final class Deliver extends Ceremony {
        final ItemStack weapon;
        final java.util.function.BooleanSupplier deliver;
        final Component title, sub;
        private boolean given;
        private ItemDisplay beam, blade;

        Deliver(Shrine shrine, Player player, ItemStack weapon, java.util.function.BooleanSupplier deliver, Component title, Component sub) {
            super(shrine, player);
            this.weapon = weapon;
            this.deliver = deliver;
            this.title = title;
            this.sub = sub;
        }

        int length() {
            return 204;
        }

        void step() {
            Location centre = shrine.at(shrine.plan.gyro);
            Location foot = shrine.altarTop();
            float rise = (float) (centre.getY() - foot.getY());
            if (t == 0) {
                cue("choir_swell", 1f);
                beam = beam(foot);
                beamShape(beam, .03f, 150f, 1);
            }
            if (t == 4) beamShape(beam, .8f, 150f, 28);
            // 0-36: light descends before the silhouette appears. Leave room for anticipation.
            if (t < 36 && t % 3 == 0) {
                for (int i = 0; i < 5; i++) world.spawnParticle(Particle.END_ROD,
                    centre.clone().add((random.nextDouble() - .5) * .8, 4 + random.nextDouble() * 32, (random.nextDouble() - .5) * .8),
                    0, 0, -.7, 0, 1);
                shrine.shaftWidth = 1 + ease(t / 36.0);
            }
            if (t == 36) {
                blade = own(shrine.display(foot, "ascend_beam", 2f, d -> {
                    d.setItemStack(weapon);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                    d.setGlowing(true);
                    d.setGlowColorOverride(Color.fromRGB(0xFFF1B8));
                    d.setDisplayHeight(12f);
                    d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(.01f), new Quaternionf()));
                }));
                sound(Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, .5f, .8f);
            }
            // 36-96: the actual weapon grows out of the altar and rises into the armillary.
            if (t >= 36 && t <= 96) {
                double k = ease((t - 36) / 60.0);
                shrine.boost = 1 + 5 * Math.sin(k * Math.PI);
                shrine.gyroScale = 1 - .45 * k;
                shrine.haloDrop = 3.5 * k;
                shrine.lock = ease((t - 76) / 20.0);
                if (t % 3 == 0) {
                    move(blade, new Vector3f(0, (float) (rise * k), 0),
                        new Quaternionf().rotateY((float) ((1 - k) * Math.PI * 3)), (float) (.05 + 1.75 * k), 3);
                    for (var p : shrine.plan.obelisks) {
                        Location from = shrine.at(p).add(0, 3, 0);
                        Location to = foot.clone().add(0, rise * k, 0);
                        double u = (t % 24) / 24.0;
                        world.spawnParticle(Particle.DUST, from.clone().add(to.toVector().subtract(from.toVector()).multiply(u)),
                            1, 0, 0, 0, 0, Shrine.GOLD_DUST);
                    }
                }
            }
            // 96-116: both rings stop in level, vertically separated planes around the revealed weapon.
            if (t == 96) {
                shrine.boost = 0;
                shrine.lock = 1;
                beamShape(beam, .28f, 150f, 8);
            }
            if (t == 98) {
                cue("forge_strike", 1f);
                world.spawnParticle(Particle.ELECTRIC_SPARK, centre, 24, 1, .2, 1, .1);
            }
            if (t == 116) {
                cue("radiant_release", 1f);
                beamShape(beam, 3.2f, 150f, 3);
                world.spawnParticle(Particle.END_ROD, centre, 60, .2, .2, .2, .3);
                world.spawnParticle(Particle.FIREWORK, centre, 28, .3, .3, .3, .2);
            }
            if (t >= 116 && t < 128) shock(7 + (t - 116) * .85);
            if (t == 120) beamShape(beam, .02f, 150f, 28);
            if (t == 124) handOver();
            // 132-192: the temple exhales and returns to its quiet, asynchronous orbit.
            if (t >= 132) {
                double k = ease((t - 132) / 60.0);
                shrine.boost = k;
                shrine.lock = 1 - k;
                shrine.gyroScale = .55 + .45 * k;
                shrine.haloDrop = 3.5 * (1 - k);
                shrine.shaftWidth = 2 - k;
            }
        }

        void handOver() {
            if (given) return;
            given = true;
            if (blade != null && blade.isValid()) blade.remove();
            if (!player.isOnline()) return;          // still "ready": collected on the next visit
            if (!deliver.getAsBoolean()) return;     // the ledger refused; nothing changes hands
            player.showTitle(Title.title(title, sub, Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(4000), java.time.Duration.ofMillis(1000))));
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.9f, 1f);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 0.7f);
            player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1, 0), 60, 0.5, 0.9, 0.5, 0.4);
        }
    }

    /** Short phrases from the player's own text, evenly spread across it (at most 14, each at most 3 words). */
    static List<String> phrases(String text) {
        String[] w = text.replaceAll("[\\r\\n]+", " ").trim().split("\\s+");
        List<String> chunks = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int n = 0;
        for (String s : w) {
            if (s.isBlank()) continue;
            if (s.length() > 18) s = s.substring(0, 18);
            if (n == 3 || cur.length() + s.length() > 20) {
                chunks.add(cur.toString());
                cur.setLength(0);
                n = 0;
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(s);
            n++;
        }
        if (cur.length() > 0) chunks.add(cur.toString());
        if (chunks.size() <= 14) return chunks;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 14; i++) out.add(chunks.get(i * chunks.size() / 14));
        return out;
    }
}
