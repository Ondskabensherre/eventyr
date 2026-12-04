package dk.ondskabensherre.eventyr.pantheon;

/** Immutable cast-space collision is also the source of every ground-warning sample. */
public record ThorShape(int kind,double x,double z,double dx,double dz) {
    public boolean contains(double px,double py,double pz) {
        if(py<98||py>104)return false;
        double a=px-x,b=pz-z,along=a*dx+b*dz,side=a*dz-b*dx,r=Math.hypot(a,b);
        return switch(kind) {
            case 0->r<=6;
            case 1->along>=0&&along<=30&&Math.abs(side)<=2;
            case 2->r>=8&&r<=15&&py<100.2;
            default->Math.abs(side)<=2&&Math.abs(along)<=28||Math.abs(along)<=2&&Math.abs(side)<=28;
        };
    }
}
