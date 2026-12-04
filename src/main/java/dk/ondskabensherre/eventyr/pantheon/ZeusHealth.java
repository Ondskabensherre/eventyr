package dk.ondskabensherre.eventyr.pantheon;

public final class ZeusHealth {
   public static final double BASE = PantheonBalance.ZEUS;
   public static final String[] PHASES = new String[]{
      "I · Crown of the Broken Sky", "II · The Eagle's Judgement", "III · King Above the Ruins", "IV · No Heaven Remains"
   };
   public double hp = BASE;
   public double max = BASE;
   public int participants = 1;
   public int phase;
   double gear = 1.0;
   boolean calibrated;

   public void calibrate(double value) {
      if (!this.calibrated) {
         this.calibrated = true;
         this.gear = Math.clamp(value, 0.85, 1.1);
         this.hp = this.hp * this.gear;
         this.max = this.max * this.gear;
      }
   }

   public void grow(int count) {
      if (count > this.participants) {
         double f = this.hp / this.max;
         this.participants = count;
         this.max = BASE * this.gear * PantheonBalance.party(count);
         this.hp = this.max * f;
      }
   }

   public void hit(double amount) {
      if (Double.isFinite(amount) && !(amount <= 0.0)) {
         this.hp = Math.max(0.0, this.hp - amount);
         double f = this.hp / this.max;
         this.phase = Math.max(this.phase, f <= 0.2 ? 3 : (f <= 0.45 ? 2 : (f <= 0.72 ? 1 : 0)));
      }
   }

   public double damageScale() {
      return 1.0;
   }
}
