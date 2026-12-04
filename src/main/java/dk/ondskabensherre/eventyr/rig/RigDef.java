package dk.ondskabensherre.eventyr.rig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A parsed rig file (src/main/resources/rigs/&lt;id&gt;.json, format in tasks/rig_format.md): bones sorted parents
 * first, their rest offsets, the animation clips and the rig options. Immutable; shared by every live {@link Rig}.
 */
final class RigDef {

    /**
     * One bone. {@code pivot} is absolute (blocks from the feet in rest pose), {@code offset} = pivot - parent pivot.
     * {@code outline} is an RGB glow color or -1.
     */
    record Bone(int index, String name, int parent, float[] pivot, float[] offset, String model, float size,
                boolean glow, int outline, boolean look, boolean chain) {}

    static final int MAX_DISPLAYS = 24;

    final String id;
    final float scale;
    /** Authored rest height in model units; shadows use this rather than the invisible carrier's height. */
    final float height;
    final List<Bone> bones;
    final Map<String, Integer> index;
    final Map<String, RigAnim> anims;
    final float walkSpeed, viewRange;
    final boolean pitch, scaleWithEntity, hideBase;
    /** True if the bone models face model north (-Z) and are mirrored (the ItemDisplay's own 180° turn is kept). */
    final boolean northFront;
    /** Socket-bound chains retain their authored curve instead of trailing freely (multipart necks). */
    final boolean fixedChains;
    final String idleAnim, moveAnim;
    /** True if "locomotion" names the move clip; otherwise an airborne base switches to "fly" when the rig has one. */
    final boolean moveExplicit;
    final int hurtTint;
    final int lookBones;
    /** Bones that get a display (have a model and are not hidden). */
    final int displayCount;
    /**
     * How far (blocks at scale 1, from the base entity's feet) any bone model can reach: the longest chain of bone
     * offsets to a bone, the model's own half-reach (24 px = 1.5 blocks x the bone's size) and the position
     * excursions its clips add. Culling and the displays' view range add it to the rig's view range, so the near
     * end of a 26-block dragon or a 15-block wingspan is still drawn when the creature's origin is out of range.
     */
    final float extent;

    private RigDef(String id, float scale, List<Bone> bones, Map<String, Integer> index, Map<String, RigAnim> anims,
                   float walkSpeed, float viewRange, boolean pitch, boolean scaleWithEntity, boolean hideBase,
                   String idleAnim, String moveAnim, boolean moveExplicit, int hurtTint, boolean northFront, float height, boolean fixedChains) {
        this.id = id;
        this.scale = scale;
        this.height = height;
        this.fixedChains = fixedChains;
        this.bones = bones;
        this.index = index;
        this.anims = anims;
        this.walkSpeed = walkSpeed;
        this.viewRange = viewRange;
        this.pitch = pitch;
        this.scaleWithEntity = scaleWithEntity;
        this.hideBase = hideBase;
        this.idleAnim = idleAnim;
        this.moveAnim = moveAnim;
        this.hurtTint = hurtTint;
        this.northFront = northFront;
        this.moveExplicit = moveExplicit;
        int looks = 0, displays = 0;
        for (Bone b : bones) {
            if (b.look) looks++;
            if (b.model != null) displays++;
        }
        this.lookBones = looks;
        this.displayCount = displays;
        this.extent = extent(bones, anims);
    }

    private static float extent(List<Bone> bones, Map<String, RigAnim> anims) {
        int n = bones.size();
        // sum of the offsets down to each bone = the farthest its pivot can get from the feet under any rotation
        float[] reach = new float[n], slack = new float[n];
        for (Bone b : bones) {
            int i = b.index();
            reach[i] = b.parent() < 0 ? len(b.pivot()) : reach[b.parent()] + len(b.offset());
        }
        for (RigAnim a : anims.values()) {
            if (a.additive) continue;
            float[] drift = new float[n];
            for (Bone b : bones) {
                int i = b.index();
                float own = 0;
                if (a.pos[i] != null) for (float[] v : a.pos[i].values) own = Math.max(own, len(v));
                drift[i] = (b.parent() < 0 ? 0 : drift[b.parent()]) + own;
                slack[i] = Math.max(slack[i], drift[i]);
            }
        }
        float out = 0;
        for (Bone b : bones) {
            if (b.model() == null) continue;
            out = Math.max(out, reach[b.index()] + slack[b.index()] + 1.5f * b.size());
        }
        return out;
    }

    RigAnim anim(String name) {
        return name == null ? null : anims.get(name);
    }

    /** The first of {@code names} this rig has, or null. */
    String find(String... names) {
        for (String n : names) if (n != null && anims.containsKey(n)) return n;
        return null;
    }

    /** Parses a rig file. Throws IllegalArgumentException (with a readable reason) if it is malformed. */
    static RigDef parse(String fileId, JsonObject o) {
        String id = o.has("id") ? o.get("id").getAsString() : fileId;
        float scale = o.has("scale") ? o.get("scale").getAsFloat() : 1f;
        if (!(scale > 0)) throw new IllegalArgumentException("scale must be > 0");
        if (!o.has("bones") || !o.get("bones").isJsonArray()) throw new IllegalArgumentException("missing bones");

        // raw bones, then sort parents first
        record Raw(String name, String parent, float[] pivot, String model, float size, boolean glow, int outline,
                   Boolean look, boolean chain) {}
        Map<String, Raw> raw = new LinkedHashMap<>();
        for (JsonElement e : o.getAsJsonArray("bones")) {
            JsonObject b = e.getAsJsonObject();
            String name = b.get("name").getAsString();
            if (raw.containsKey(name)) throw new IllegalArgumentException("duplicate bone " + name);
            String parent = b.has("parent") && !b.get("parent").isJsonNull() ? b.get("parent").getAsString() : null;
            float[] pivot = b.has("pivot") ? vec(b.getAsJsonArray("pivot"), "bone " + name + " pivot") : new float[3];
            boolean hidden = b.has("hidden") && b.get("hidden").getAsBoolean();
            String model = !hidden && b.has("model") && !b.get("model").isJsonNull() ? b.get("model").getAsString() : null;
            if (model != null && !model.contains(":")) model = "eventyr:" + model;
            float size = b.has("size") ? b.get("size").getAsFloat() : 1f;
            if (!(size > 0)) throw new IllegalArgumentException("bone " + name + ": size must be > 0");
            boolean glow = b.has("glow") && b.get("glow").getAsBoolean();
            int outline = b.has("outline") && !b.get("outline").isJsonNull() ? color(b.get("outline").getAsString(), "bone " + name + " outline") : -1;
            Boolean look = b.has("look") ? b.get("look").getAsBoolean() : null;
            boolean chain = b.has("chain") && b.get("chain").getAsBoolean();
            raw.put(name, new Raw(name, parent, pivot, model, size, glow, outline, look, chain));
        }
        if (raw.isEmpty()) throw new IllegalArgumentException("no bones");
        boolean anyLook = false;
        for (Raw r : raw.values()) if (Boolean.TRUE.equals(r.look)) anyLook = true;
        List<Raw> ordered = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        while (ordered.size() < raw.size()) {
            boolean progressed = false;
            for (Raw r : raw.values()) {
                if (index.containsKey(r.name)) continue;
                if (r.parent != null && !raw.containsKey(r.parent))
                    throw new IllegalArgumentException("bone " + r.name + ": unknown parent " + r.parent);
                if (r.parent == null || index.containsKey(r.parent)) {
                    index.put(r.name, ordered.size());
                    ordered.add(r);
                    progressed = true;
                }
            }
            if (!progressed) throw new IllegalArgumentException("bone parents form a cycle");
        }
        List<Bone> bones = new ArrayList<>();
        int displays = 0;
        for (Raw r : ordered) {
            int parent = r.parent == null ? -1 : index.get(r.parent);
            float[] offset = r.pivot.clone();
            if (parent >= 0) {
                float[] pp = ordered.get(parent).pivot;
                for (int k = 0; k < 3; k++) offset[k] -= pp[k];
            }
            if (r.chain && parent < 0) throw new IllegalArgumentException("chain bone " + r.name + " needs a parent");
            if (r.chain && len(offset) < 1e-3) throw new IllegalArgumentException("chain bone " + r.name + " sits on its parent's pivot");
            boolean look = r.look != null ? r.look : !anyLook && r.name.equals("head") && !r.chain;
            if (r.model != null) displays++;
            bones.add(new Bone(bones.size(), r.name, parent, r.pivot, offset, r.model, r.size, r.glow, r.outline, look && !r.chain, r.chain));
        }
        if (displays > MAX_DISPLAYS) throw new IllegalArgumentException(displays + " displays (max " + MAX_DISPLAYS + ")");

        Map<String, RigAnim> anims = new LinkedHashMap<>();
        if (o.has("animations")) {
            for (Map.Entry<String, JsonElement> a : o.getAsJsonObject("animations").entrySet()) {
                anims.put(a.getKey(), RigAnim.parse(a.getKey(), a.getValue().getAsJsonObject(), index));
            }
        }
        if (!anims.containsKey("death")) anims.put("death", fallbackDeath(bones.size()));
        for (RigAnim a : anims.values()) a.findVanish(bones);

        float walk = o.has("walk_speed") ? o.get("walk_speed").getAsFloat() : 0.11f * scale;
        if (!(walk > 0)) throw new IllegalArgumentException("walk_speed must be > 0");
        float view = o.has("view_range") ? o.get("view_range").getAsFloat() : 0;
        boolean pitch = o.has("pitch") && o.get("pitch").getAsBoolean();
        boolean withEntity = o.has("scale_with_entity") && o.get("scale_with_entity").getAsBoolean();
        boolean hideBase = !o.has("hide_base") || o.get("hide_base").getAsBoolean();
        String idle = "idle", move = null;
        boolean explicitMove = o.has("locomotion") && o.getAsJsonObject("locomotion").has("move");
        if (o.has("locomotion")) {
            JsonObject l = o.getAsJsonObject("locomotion");
            if (l.has("idle")) idle = l.get("idle").getAsString();
            if (l.has("move")) move = l.get("move").getAsString();
        }
        for (String m : new String[]{"walk", "fly", "slither"}) {
            if (move == null && anims.containsKey(m)) move = m;
        }
        if (!anims.containsKey(idle)) idle = move;
        if (move == null || !anims.containsKey(move)) move = idle;
        int tint = o.has("hurt_tint") ? color(o.get("hurt_tint").getAsString(), "hurt_tint") : 0xFF6060;
        float height = o.has("height") ? o.get("height").getAsFloat() : 0;
        if (!Float.isFinite(height) || height <= 0) {
            float low = 0, high = 0.1f;
            for (Bone bone : bones) if (bone.model() != null) {
                low = Math.min(low, bone.pivot()[1] - bone.size() * 0.5f);
                high = Math.max(high, bone.pivot()[1] + bone.size() * 0.5f);
            }
            height = high - low;
        }
        RigDef result = new RigDef(id, scale, List.copyOf(bones), Map.copyOf(index), Map.copyOf(anims), walk, view, pitch,
                withEntity, hideBase, idle, move, explicitMove, tint, northFront(o), height,
                o.has("fixed_chains") && o.get("fixed_chains").getAsBoolean());
        return result;
    }

    /**
     * {@code "model_front": "north"} (or a "conventions" note saying the model front is model north) marks models
     * authored facing -Z in the vanilla item frame; the default is "south" (+Z = front, the engine frame).
     */
    private static boolean northFront(JsonObject o) {
        if (o.has("model_front")) {
            String f = o.get("model_front").getAsString().toLowerCase(Locale.ROOT);
            if (!f.equals("north") && !f.equals("south")) throw new IllegalArgumentException("model_front must be north or south");
            return f.equals("north");
        }
        if (!o.has("conventions") || !o.get("conventions").isJsonPrimitive()) return false;
        String c = o.get("conventions").getAsString().toLowerCase(Locale.ROOT).replace(" ", "");
        return c.contains("front=modelnorth") || c.contains("front=north") || c.contains("modelfront=-z");
    }

    /** Contract problems that do not stop the rig from working (missing clips, bones a clip never moves...). */
    List<String> warnings() {
        List<String> out = new ArrayList<>();
        if (!anims.containsKey("idle") && !anims.containsKey(idleAnim == null ? "idle" : idleAnim)) out.add("no idle clip");
        // Flyers may deliberately use the same looping flight clip while idle and moving.
        if (moveAnim == null || !anims.containsKey(moveAnim)) out.add("no walk/fly/slither clip");
        if (!anims.containsKey("hurt")) out.add("no hurt clip (only the red flash plays)");
        if (displayCount == 0) out.add("no bone has a model");
        RigAnim idle = anim(idleAnim);
        if (idle != null && !idle.loop) out.add("idle clip " + idleAnim + " does not loop");
        RigAnim move = anim(moveAnim);
        if (move != null && !move.loop) out.add("move clip " + moveAnim + " does not loop");
        for (RigAnim a : anims.values()) {
            for (RigAnim.Event e : a.events) {
                if (e.tick() < 0 || e.tick() > a.length + 1e-3) out.add(a.name + ": event " + e.name() + " at " + e.tick() + " is outside 0.." + a.length);
            }
        }
        return out;
    }

    /** Topples the creature onto its side around the first root's pivot when the rig has no "death" clip. */
    private static RigAnim fallbackDeath(int n) {
        RigAnim.Channel[] rot = new RigAnim.Channel[n], pos = new RigAnim.Channel[n], scl = new RigAnim.Channel[n];
        rot[0] = new RigAnim.Channel(new float[]{0, 4, 16}, new float[][]{{0, 0, 0}, {-8, 0, 6}, {0, 0, 88}},
                new Ease[]{Ease.LINEAR, Ease.OUT, Ease.BOUNCE}, false);
        pos[0] = new RigAnim.Channel(new float[]{0, 16, 30}, new float[][]{{0, 0, 0}, {0, 0, 0}, {0, -0.25f, 0}},
                new Ease[]{Ease.LINEAR, Ease.LINEAR, Ease.IN}, false);
        return new RigAnim("death", 30, false, false, true, 1f, 2, 0, List.of(), rot, pos, scl);
    }

    private static float[] vec(JsonArray a, String where) {
        if (a.size() != 3) throw new IllegalArgumentException(where + " needs 3 numbers");
        float[] v = {a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
        for (float f : v) if (!Float.isFinite(f)) throw new IllegalArgumentException(where + " is not finite");
        return v;
    }

    private static float len(float[] v) {
        return (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
    }

    static int color(String hex, String where) {
        try {
            String h = hex.toLowerCase(Locale.ROOT);
            return Integer.parseInt(h.startsWith("#") ? h.substring(1) : h, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(where + ": bad color " + hex);
        }
    }
}
