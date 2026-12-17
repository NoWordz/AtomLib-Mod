// SPDX-License-Identifier: Apache-2.0
import java.nio.file.Path;
import java.util.*;
import jdk.jfr.consumer.*;

/** Run with java RenderReport.java recording.jfr using JDK 17 or later. */
public final class RenderReport {
    static final class Pass {
        long total, painter, state, rebuild, submit, submissions;
        int count, failures, rebuilt, callbacks, created;
        final List<Long> times = new ArrayList<>();

        void add(RecordedEvent event) {
            long nanos = event.getDuration().toNanos();
            times.add(nanos);
            count++;
            total += nanos;
            if (!event.getBoolean("success")) failures++;
            if (event.getBoolean("contextCreated")) created++;
            if (event.getBoolean("targetRebuilt")) rebuilt++;
            if (event.getBoolean("painterCalled")) callbacks++;
            painter += event.getLong("painterNanos");
            rebuild += event.getLong("rebuildNanos");
            submit += event.getLong("submitNanos");
            submissions += event.getInt("submissions");
            for (var key : List.of("captureNanos","normalizeNanos","resetNanos","restoreNanos"))
                state += event.getLong(key);
        }

        void print(String key) {
            times.sort(null);
            System.out.printf(Locale.ROOT,
                "%s passes=%d failed=%d contextAttempts=%d rebuildAttempts=%d callbacks=%d submitAttempts=%d p50=%.3f p95=%.3f total=%.3f painter=%.3f state=%.3f rebuild=%.3f submit=%.3f%n",
                key,count,failures,created,rebuilt,callbacks,submissions,times.get((count-1)/2)/1e6,
                times.get((int)Math.ceil(count*.95)-1)/1e6,total/1e6,painter/1e6,state/1e6,rebuild/1e6,submit/1e6);
        }
    }

    static String caller(RecordedEvent e) {
        if (e.getStackTrace() != null) for (var f : e.getStackTrace().getFrames()) {
            if (!f.isJavaFrame()) continue;
            var m = f.getMethod();
            String name = m.getType().getName();
            if (!name.startsWith("com.atom.lib.") && !name.startsWith("java.") && !name.startsWith("jdk."))
                return name+"."+m.getName();
        }
        return "unknown";
    }

    static String host(RecordedEvent e) {
        return e.getString("host")+"#"+Integer.toHexString(e.getInt("hostIdentity"));
    }

    public static void main(String[] args) throws Exception {
        if (args.length!=1) throw new IllegalArgumentException("Expected one AtomLib JFR recording");
        var passes = new TreeMap<String,Pass>();
        var layers = new TreeMap<String,Integer>();
        long vkBatches=0, vkFailures=0, vkSubmits=0, vkUnresolved=0;
        try (var file = new RecordingFile(Path.of(args[0]))) {
            while (file.hasMoreEvents()) {
                var e = file.readEvent();
                switch (e.getEventType().getName()) {
                    case "com.atomlib.GlBridgePass" -> {
                        if (!e.hasField("painterNanos")) throw new IllegalArgumentException("Need 0.11.0 with painter timings");
                        String path = e.getString("path");
                        String key = host(e)+" "+path;
                        if (path.equals("legacy") || path.equals("record")) key += " caller~"+caller(e);
                        if (e.getString("layer")!=null) key += " "+e.getString("layer");
                        passes.computeIfAbsent(key,k -> new Pass()).add(e);
                    }
                    case "com.atomlib.GpuLayer" -> {
                        var key = host(e)+" "+e.getString("layer")+"#"+Integer.toHexString(e.getInt("layerIdentity"))
                                +" "+e.getString("operation")+" "+e.getString("reason");
                        layers.merge(key,1,Integer::sum);
                    }
                    case "com.atomlib.VulkanGuiBatch" -> {
                        vkBatches++;
                        if (!e.getBoolean("completed")) vkFailures++;
                        if (e.getBoolean("ownershipUnresolved")) vkUnresolved++;
                        vkSubmits+=e.getInt("skijaSubmitCalls");
                    }
                }
            }
        }
        if (passes.isEmpty() && layers.isEmpty() && vkBatches==0)
            throw new IllegalArgumentException("No AtomLib render events. Check settings and exercise a screen.");
        if (!passes.isEmpty())
            System.out.println("GL wall ms per pass (p50/p95) and sums. Includes cold and failed passes. Painter includes nested library work. caller~ is a stack hint. No GPU timings.");
        passes.forEach((k,v)->v.print(k));
        layers.forEach((k,n)->System.out.println("layer "+k+" count="+n));
        if (vkBatches!=0) System.out.printf("Vulkan batches=%d incomplete=%d unresolved=%d submits=%d%n",vkBatches,vkFailures,vkUnresolved,vkSubmits);
    }
}
