// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class AcousticObjectsCheck {
    private static final double[][] FLANKS = {{-2,0,-.45,0},{2,0,.45,0}};
    private static final double[][] BOX = {{0,0,1.5,0},{1.5,.9,0,.9},{0,.9,0,0},{1.5,0,1.5,.9}};
    private static final double[] CROSS_X = {0,0,0}, CROSS_Y = {-.6,0,.6};
    private static final double[] OUT_X = {-2,-1.6,-.8}, OUT_Y = {-1,-1,-1};

    private static final class Scan {
        final List<double[]> samples = new ArrayList<>();
        void add(double x,double y,double range) { samples.add(new double[]{x,y,range}); }
        double[] col(int c) { return samples.stream().mapToDouble(p -> p[c]).toArray(); }
        AcousticObjects.Candidate[] detect(double[][] w,double[] px,double[] py) {
            return AcousticObjects.detect(w,col(0),col(1),col(2),px,py);
        }
        double[][] fit() { return EchoSurvey.fitWalkingWalls(col(0),col(1),col(2)); }
        void side(double[] edge,double outside) {
            double dx=edge[2]-edge[0], dy=edge[3]-edge[1], length=Math.hypot(dx,dy);
            double[] along={0,.33,.66,1,1,.66,.33,0,.5};
            double[] range={.55,.56,.57,.61,.96,1.32,1.33,1.25,.95};
            for(int i=0;i<along.length;i++) add(edge[0]+along[i]*dx-outside*dy/length*range[i],
                    edge[1]+along[i]*dy+outside*dx/length*range[i],range[i]);
        }
    }

    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
    private static void one(AcousticObjects.Candidate[] objects,int kind) {
        check(objects.length==1 && objects[0].kind==kind,"expected one marker of kind "+kind+", got "+objects.length);
    }
    public static void main(String[] args) {
        Scan door=new Scan();
        door.side(FLANKS[0],-1);
        door.side(FLANKS[1],1);
        check(door.detect(FLANKS,CROSS_X,CROSS_Y).length==0,"an unobserved gap is insufficient");
        door.add(-.20,-.8,1.5);door.add(.19,-.85,1.7);
        one(door.detect(door.fit(),CROSS_X,CROSS_Y),AcousticObjects.DOORWAY);
        double[][] open=AcousticObjects.openDoorways(door.fit(),door.detect(door.fit(),CROSS_X,CROSS_Y));
        check(open.length==2 && LiveWallMap.reflection(0,-1,1,open)==null,"a confirmed opening also splits the echo prediction surface");
        check(door.detect(FLANKS,CROSS_X,new double[]{-.6,0,-.6}).length==0,"turning at the opening");
        check(door.detect(FLANKS,CROSS_X,new double[]{-2,2,2}).length==0,"untracked jump");
        double[][] bridged={FLANKS[0],FLANKS[1],{-.46,0,.46,0}};
        check(door.detect(bridged,CROSS_X,CROSS_Y).length==0,"closed wall across gap");
        door.add(0,.7,.7);
        check(door.detect(FLANKS,CROSS_X,CROSS_Y).length==0,"contradictory near return");

        Scan table=new Scan();
        for(double[] edge:BOX) table.side(edge,-1);
        one(table.detect(BOX,OUT_X,OUT_Y),AcousticObjects.DESK_OR_TABLE);
        one(table.detect(table.fit(),OUT_X,OUT_Y),AcousticObjects.DESK_OR_TABLE);
        AcousticObjects.Candidate top=table.detect(table.fit(),OUT_X,OUT_Y)[0];
        for(double[] edge:BOX) check(top.ownsEdge(edge[2],edge[3],edge[0],edge[1]),"footprint sides do not draw as walls");
        check(!top.ownsEdge(-2,0,2,0),"retain the longer wall");
        check(table.detect(Arrays.copyOf(BOX,3),OUT_X,OUT_Y).length==0,"three sides cannot close a footprint");
        check(table.detect(BOX,new double[]{-.1,1.6},new double[]{.45,.45}).length==0,"path crosses the interior");
        Scan repeat=new Scan(); for(int i=0;i<16;i++) repeat.add(.25,-1,1);
        check(repeat.detect(BOX,OUT_X,OUT_Y).length==0,"one repeated pose cannot support furniture");
        System.out.println("PASS raw echo to doorway and furniture fits, independent sides, gap contradictions, crossings and missing evidence.");
    }
}
