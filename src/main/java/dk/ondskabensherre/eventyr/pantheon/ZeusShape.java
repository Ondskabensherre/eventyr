package dk.ondskabensherre.eventyr.pantheon;

import java.util.*;

/** Warning perimeter and impact both consume this immutable, normalized cast space. */
public record ZeusShape(int kind,double x,double z,double dx,double dz) {
    public ZeusShape {double n=Math.hypot(dx,dz);if(n<.001){dx=0;dz=1;}else{dx/=n;dz/=n;}}
    public boolean contains(double px,double py,double pz) {
        if(py<132||py>140)return false;
        double a=px-x,b=pz-z,along=a*dx+b*dz,side=a*dz-b*dx,r=Math.hypot(a,b);
        return switch(kind){
            case 0->r<=5;
            case 1->along>=-3&&along<=30&&(Math.abs(side)<=1.8||Math.abs(side-10)<=1.8||Math.abs(side+10)<=1.8);
            case 2->r>=9&&r<=17&&py<134.25;
            default->Math.abs(along)<=30&&Math.abs(side)<=2||Math.abs(side)<=30&&Math.abs(along)<=2;
        };
    }
    public List<double[]> outline() {
        List<double[]> points=new ArrayList<>();
        if(kind==0||kind==2)for(int i=0;i<(kind==0?48:96);i++) {
            double a=i*Math.PI/24,r=kind==0?5:i<48?9:17;
            points.add(new double[]{x+Math.cos(a)*r,z+Math.sin(a)*r});
        }else if(kind==1)for(double center:new double[]{-10,0,10})for(double edge:new double[]{-1.8,1.8})for(int i=0;i<16;i++)add(points,-3+i*33.0/15,center+edge);
        else for(int arm=0;arm<2;arm++)for(double edge:new double[]{-2,2})for(int i=0;i<24;i++) {
            double along=-30+i*60.0/23;add(points,arm==0?along:edge,arm==0?edge:along);
        }
        return points;
    }
    void add(List<double[]> points,double along,double side){points.add(new double[]{x+dx*along+dz*side,z+dz*along-dx*side});}
}
