package dk.ondskabensherre.eventyr.pantheon;

import java.util.ArrayList;
import java.util.List;

public record GodShape(GodShape.Kind kind, double x, double z, double dx, double dz, double a, double b) {
   public boolean contains(double px, double pz) {
      double vx = px - this.x;
      double vz = pz - this.z;
      double along = vx * this.dx + vz * this.dz;
      double side = vx * this.dz - vz * this.dx;
      double r = Math.hypot(vx, vz);

      return switch (this.kind) {
         case CIRCLE -> r <= this.a;
         case RING -> r >= this.a && r <= this.b;
         case LANE -> along >= -this.b && along <= this.b && Math.abs(side) <= this.a;
         case CROSS -> Math.abs(along) <= this.b && Math.abs(side) <= this.a || Math.abs(side) <= this.b && Math.abs(along) <= this.a;
         case HALF -> along >= this.a && r <= this.b;
      };
   }

   public List<double[]> outline() {
      List<double[]> out = new ArrayList<>();
      if (this.kind != GodShape.Kind.CIRCLE && this.kind != GodShape.Kind.RING) {
         if (this.kind == GodShape.Kind.HALF) {
            double span = Math.sqrt(Math.max(0.0, this.b * this.b - this.a * this.a));

            for (int i = 0; i < 32; i++) {
               double s = -span + 2.0 * span * i / 31.0;
               out.add(new double[]{this.x + this.dx * this.a + this.dz * s, this.z + this.dz * this.a - this.dx * s});
            }

            for (int i = 0; i < 48; i++) {
               double t = i * Math.PI / 24.0;
               double ax = Math.cos(t) * this.b;
               double az = Math.sin(t) * this.b;
               if (ax * this.dx + az * this.dz >= this.a) {
                  out.add(new double[]{this.x + ax, this.z + az});
               }
            }
         } else {
            for (int line = 0; line < (this.kind == GodShape.Kind.CROSS ? 2 : 1); line++) {
               for (int edge : new int[]{-1, 1}) {
                  for (int ix = 0; ix < 32; ix++) {
                     double t = -this.b + 2.0 * this.b * ix / 31.0;
                     double u = edge * this.a;
                     double along = line == 0 ? t : u;
                     double side = line == 0 ? u : t;
                     out.add(new double[]{this.x + this.dx * along + this.dz * side, this.z + this.dz * along - this.dx * side});
                  }
               }
            }
         }
      } else {
         for (double r : this.kind == GodShape.Kind.CIRCLE ? new double[]{this.a} : new double[]{this.a, this.b}) {
            for (int ix = 0; ix < 48; ix++) {
               double t = ix * Math.PI / 24.0;
               out.add(new double[]{this.x + Math.cos(t) * r, this.z + Math.sin(t) * r});
            }
         }
      }

      return out;
   }

   public static enum Kind {
      CIRCLE,
      RING,
      LANE,
      CROSS,
      HALF;
   }
}
