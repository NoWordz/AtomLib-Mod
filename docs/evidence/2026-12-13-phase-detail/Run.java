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
        if (stopped || mc.field_1724==null || mc.field_1687==null) return;
        if (time==0) {
            if (mc.field_1755!=null) return;
            List<String> keys = new ArrayList<>();
            for (var binding:mc.field_1690.field_1839) {
                String entry=binding.method_1431()+" "+binding.method_1423()+" "+binding.method_1428();
                keys.add(entry);
                if(entry.contains("atomlib")||entry.endsWith("key.keyboard.o")) throw new AssertionError(entry);
            }
            if(keys.size()!=25+9) throw new AssertionError("Unexpected key map "+keys);
            Files.write(out.resolve("keys.txt"),keys);
            class_304.method_1420(class_3675.method_15985(79,0));
            time=System.nanoTime();
            return;
        }
        if (mc.field_1755!=null) throw new AssertionError(mc.field_1755);
        if (System.nanoTime()-time<2_000_000_000L) return;
        boolean recording=FlightRecorder.isInitialized() && FlightRecorder.getFlightRecorder().getRecordings().stream()
            .anyMatch(r->r.getState()==jdk.jfr.RecordingState.RUNNING);
        Files.writeString(out.resolve("observed.txt"),"O dispatched, no screen for two seconds. JFR running="+recording);
        Files.writeString(out.resolve("pass"),"done");
        stopped=true;
        mc.method_1592();
    }
}
