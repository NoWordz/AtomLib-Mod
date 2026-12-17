package ffprobe;
import net.minecraft.class_310;
import net.minecraft.class_304;
import net.minecraft.class_3675;
import jdk.jfr.FlightRecorder;
import java.nio.file.*;
import java.util.*;
public final class Run {
    static long time;
    static boolean stopped;
    static Path out = Path.of("report");
    public static void frame(class_310 mc) throws Exception {
        if(mc.field_1755 instanceof net.minecraft.class_405 dialog && mc.method_18506()==null)
            for(var child:dialog.method_25396())
                if(child instanceof net.minecraft.class_4185 b && Set.of("创建备份并加载","Create Backup and Load").contains(b.method_25369().getString())){
                    b.method_25306();return;
                }
        if (stopped || mc.field_1724==null || mc.field_1687==null) return;

        long now=System.nanoTime();
        if(time==0){if(mc.field_1755==null)time=now;return;}
        if(previous==0){
            if(now-time<7000000000L)return;
            class_304.method_1420(class_3675.method_15985(79,0));
            previous=now;return;
        }
        if(mc.field_1755==null)return;
        if(!mc.field_1755.getClass().getName().endsWith(".OrbitScreen"))throw new AssertionError(mc.field_1755);
        intervals[count++]=now-previous;
        previous=now;
        if(count==301){
            if(!mc.field_1755.method_25404(32,0,0))throw new AssertionError("space ignored");
            mc.field_1755.method_16803(32,0,0);
        }
        if(count<601)return;
        Files.writeString(out.resolve("frames.json"),Arrays.toString(intervals));
        boolean recording=FlightRecorder.isInitialized() && FlightRecorder.getFlightRecorder().getRecordings().stream()
            .anyMatch(r->r.getState()==jdk.jfr.RecordingState.RUNNING);
        Files.writeString(out.resolve("observed.txt"),"Orbit animation then pause. JFR running="+recording);
        Files.writeString(out.resolve("pass"),"done");
        stopped=true;
        mc.method_1592();
    }

    static int count;
    static long previous;
    static long[] intervals=new long[601];
}
