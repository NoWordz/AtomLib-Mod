package ffprobe;

import com.atom.example.b.fabric.ExampleClient;
import java.nio.file.Files;
import static ffprobe.Run.*;

public class Regression {
    private static int step;
    private static long next;
    private static void toggle() {
        var screen=mc.field_1755;
        if (!screen.getClass().getSimpleName().equals("TrailScreen"))
            throw new AssertionError("Missing trail screen");
        // 1440x900 at GUI scale 2. Click the map first to verify hit test boundaries.
        if (screen.method_25402(360,200,0)) throw new AssertionError("Map intercepted switch input");
        if (!screen.method_25402(360,300,0)) throw new AssertionError("Toggle missed");
        screen.method_25406(360,300,0);
    }
    static void tick() throws Exception {
        if (step==0 && mc.field_1755!=null) return;
        if (step==0 && next==0) next=System.nanoTime()+7_000_000_000L;
        if (System.nanoTime()<next || ++frames<20) return;
        switch(step++) {
            case 0 -> mc.method_1507(ExampleClient.pipelineScreen(8L<<20));
            case 1 -> { shot("cached-off"); toggle(); }
            case 2 -> { shot("cached-on"); toggle(); }
            case 3 -> { shot("cached-off-again"); mc.method_1507(ExampleClient.pipelineScreen(0)); }
            case 4 -> { shot("direct-off"); toggle(); }
            case 5 -> { shot("direct-on"); mc.method_1507(ExampleClient.pipelineScreen(8L<<20)); }
            case 6 -> { shot("reopened"); mc.method_1507(ExampleClient.pipelineScreen(304L*144*2*2*4)); }
            case 7 -> { shot("partial-off"); toggle(); }
            case 8 -> { shot("partial-on"); mc.method_1507(ExampleClient.screen(8L<<20)); }
            case 9 -> { shot("manual"); mc.method_1507(null); }
            case 10 -> {
                if (mc.field_1755!=null) throw new AssertionError("not closed");
                Files.writeString(report.resolve("observed.txt"),"map rejected and switch consumed four clicks; page reopened; manual path opened and closed");
                done();
            }
        }
        frames=0;
        next=System.nanoTime()+850_000_000;
    }
}
