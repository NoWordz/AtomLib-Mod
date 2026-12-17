package ffprobe;

import static ffprobe.Run.*;
import java.nio.file.Files;
import net.minecraft.class_304;
import net.minecraft.class_3675;
import jdk.jfr.FlightRecorder;

public class Regression {
    private static int step;
    private static long next;
    private static boolean recording() {
        return FlightRecorder.isInitialized() && FlightRecorder.getFlightRecorder().getRecordings().stream()
              .anyMatch(r -> r.getState()==jdk.jfr.RecordingState.RUNNING);
    }
    private static void orbit(String shotName) throws Exception {
        if (mc.field_1755 == null || !mc.field_1755.getClass().getName().equals("com.niuqu.atomlibstarter.OrbitScreen"))
            throw new AssertionError("Expected starter after bound O key, got "+mc.field_1755);
        shot(shotName);
    }
    private static void open() {
        if (mc.field_1755!=null) throw new AssertionError("Expected a closed screen");
        class_304.method_1420(class_3675.method_15985(79,0));
    }
    private static void press(int key) {
        if (!mc.field_1755.method_25404(key,0,0)) throw new AssertionError("Key ignored: "+key);
        if (mc.field_1755!=null) mc.field_1755.method_16803(key,0,0);
    }
    static void tick() throws Exception {
        if (step==0 && mc.field_1755!=null) return;
        if (step==0 && next==0) next=System.nanoTime()+7_000_000_000L;
        if (System.nanoTime()<next || ++frames<15) return;
        switch(step++) {
            case 0 -> open();
            case 1 -> orbit("playing1");
            case 2 -> { orbit("playing2"); press(32); }
            case 3 -> orbit("paused1");
            case 4 -> { orbit("paused2"); press(32); }
            case 5 -> orbit("resumed1");
            case 6 -> { orbit("resumed2"); press(256); }
            case 7 -> open();
            case 8 -> orbit("again1");
            case 9 -> { orbit("again2"); press(256); }
            case 10 -> mc.method_1507(com.atom.example.b.fabric.ExampleClient.pipelineScreen(0));
            case 11 -> { shot("uncached");mc.method_1507(null); }
            case 12 -> {
                if (mc.field_1755!=null) throw new AssertionError("still open");
                Files.writeString(report.resolve("observed.txt"),"O, pause, resume, Escape, reopen, Escape, direct page, close. JFR running="+recording());
                done();
            }
        }
        // Wait for Minecraft to fade the save indicator after pausing the integrated server.
        frames=0;next=System.nanoTime() + (step==1 || step==8 ? 3_200_000_000L : 620_000_000L);
    }
}
