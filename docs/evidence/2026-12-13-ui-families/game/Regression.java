package ffprobe;
import com.atom.lib.design.HostDesign;
import com.atom.example.a.FamilyRecipe;
import com.atom.example.a.fabric.ExampleClient;
import static ffprobe.Run.*;
import java.nio.file.Files;

public class Regression {
    private static final HostDesign first=new HostDesign(FamilyRecipe.theme(false));
    private static final HostDesign second=new HostDesign(FamilyRecipe.theme(false));
    private static int index;
    private static long next;
    private static void activate(double y){
        var s=mc.field_1755;
        if(!(s instanceof com.atom.example.a.ControlsRecipe))throw new AssertionError("Expected a family screen");
        if(!s.method_25402(50,y,0)||!s.method_25406(50,y,0))throw new AssertionError("Unconsumed click "+y);
    }
    static void tick() throws Exception {
        if(index==0 && mc.field_1755!=null)return;
        if(System.nanoTime()<next||++frames<10)return;
        switch(index++){
            case 0 -> mc.method_1507(ExampleClient.familyScreen(first));
            case 1 -> {shot("light");activate(48);}
            case 2 -> {
                if(first.snapshot().revision()!=2 || second.snapshot().revision()!=1)throw new AssertionError("Scope leak");
                shot("dark");activate(116);
            }
            case 3 -> {shot("dark-on");mc.method_1507(ExampleClient.familyScreen(second));}
            case 4 -> {
                if(second.snapshot().revision()!=1)throw new AssertionError("Sibling changed");
                shot("sibling");mc.method_1507(ExampleClient.familyScreen(first));
            }
            case 5 -> {shot("reopened");mc.method_1507(null);}
            case 6 -> {
                if(mc.field_1755!=null)throw new AssertionError("Not closed");
                Files.writeString(report.resolve("observed.txt"),"first revision 2; second revision 1; both screens closed");
                done();
            }
        }
        frames=0;next=System.nanoTime()+900_000_000;
    }
}
