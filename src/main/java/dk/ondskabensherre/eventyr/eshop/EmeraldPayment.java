package dk.ondskabensherre.eventyr.eshop;

/** Pure planning for an emerald purchase. The caller must apply the result only to the same inventory snapshot. */
public final class EmeraldPayment {
    private EmeraldPayment() {}

    public enum Kind { EMPTY, OTHER, EMERALD, BLOCK }
    public record Slot(Kind kind, int amount) {
        public Slot {
            if (kind == null || (kind == Kind.EMPTY ? amount != 0 : amount < 1 || amount > 64))
                throw new IllegalArgumentException("invalid slot");
        }
    }

    public static int balance(Slot[] slots) {
        int total = 0;
        for (Slot slot : slots) {
            if (slot.kind() == Kind.EMERALD) total = Math.addExact(total, slot.amount());
            if (slot.kind() == Kind.BLOCK) total = Math.addExact(total, Math.multiplyExact(slot.amount(), 9));
        }
        return total;
    }

    /** Returns a new slot array with payment and exact change, or null if funds or change space are insufficient. */
    public static Slot[] plan(Slot[] original, int price) {
        if (price <= 0) throw new IllegalArgumentException("price must be positive");
        if (balance(original) < price) return null;
        Slot[] result = original.clone();
        int remaining = price;
        for (int i = 0; i < result.length && remaining > 0; i++) {
            Slot slot = result[i];
            if (slot.kind() != Kind.EMERALD) continue;
            int take = Math.min(remaining, slot.amount());
            result[i] = slot.amount() == take ? new Slot(Kind.EMPTY, 0) : new Slot(Kind.EMERALD, slot.amount() - take);
            remaining -= take;
        }
        int change = 0;
        for (int i = 0; i < result.length && remaining > 0; i++) {
            Slot slot = result[i];
            if (slot.kind() != Kind.BLOCK) continue;
            int take = Math.min(1 + (remaining - 1) / 9, slot.amount());
            result[i] = slot.amount() == take ? new Slot(Kind.EMPTY, 0) : new Slot(Kind.BLOCK, slot.amount() - take);
            int paid = take * 9;
            if (paid >= remaining) { change = paid - remaining; remaining = 0; }
            else remaining -= paid;
        }
        for (int i = 0; i < result.length && change > 0; i++) {
            Slot slot = result[i];
            if (slot.kind() != Kind.EMERALD || slot.amount() == 64) continue;
            int add = Math.min(change, 64 - slot.amount());
            result[i] = new Slot(Kind.EMERALD, slot.amount() + add);
            change -= add;
        }
        for (int i = 0; i < result.length && change > 0; i++) {
            if (result[i].kind() != Kind.EMPTY) continue;
            int add = Math.min(change, 64);
            result[i] = new Slot(Kind.EMERALD, add);
            change -= add;
        }
        return change == 0 ? result : null;
    }
}
