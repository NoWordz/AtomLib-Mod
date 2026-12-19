// SPDX-License-Identifier: Apache-2.0
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import jdk.jfr.consumer.*;

/** JDK 17+, offline. No mod or game classes on the class path. */
public final class RenderPanel {
    private static final String PREFIX = "com.atomlib.";

    // JSON for an inert script element. Never interpolate recording strings into executable markup.
    static String quote(String value) {
        if (value == null) return "null";
        var out = new StringBuilder("\"");
        for (int i=0; i<value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32 || c == '<' || c == '>' || c == '&' || Character.isSurrogate(c))
                out.append(String.format(Locale.ROOT, "\\u%04x",(int)c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    static String caller(RecordedEvent event) {
        var stack = event.getStackTrace();
        if (stack != null) for (var frame : stack.getFrames()) {
            if (!frame.isJavaFrame()) continue;
            var method = frame.getMethod();
            String name = method.getType().getName();
            if (!name.startsWith("com.atom.lib.") && !name.startsWith("java.") && !name.startsWith("jdk."))
                return name+"."+method.getName();
        }
        return null;
    }

    static void row(Writer out, Object... values) throws IOException {
        out.write('[');
        boolean first = true;
        for (var v : values) {
            if (!first) out.write(',');
            first = false;
            out.write(v==null || v instanceof String ? quote((String)v) : v.toString());
        }
        out.write(']');
    }

    // Older captures do not distinguish missing instrumentation from measured zero.
    private static Long optional(RecordedEvent event, String field) {
        return event.hasField(field) ? event.getLong(field) : null;
    }

    static void extract(Path file, Writer out) throws IOException {
        int count = 0;
        out.write("{\"file\":"+quote(file.getFileName().toString())+",\"rows\":[");
        try (var recording = new RecordingFile(file)) {
            while (recording.hasMoreEvents()) {
                RecordedEvent e = recording.readEvent();
                var name = e.getEventType().getName();
                if (!name.startsWith(PREFIX)) continue;
                String type = name.substring(PREFIX.length());
                if (!Set.of("PagePhase","GlBridgePass","GpuLayer","VulkanGuiBatch").contains(type)) continue;
                if (count++ != 0) out.write(",\n");
                var start = e.getStartTime();
                double t = start.getEpochSecond()*1000d + start.getNano()/1e6;
                var host = e.hasField("host") ? e.getString("host") : null;
                var id = e.hasField("hostIdentity") ? Integer.toHexString(e.getInt("hostIdentity")) : null;
                long duration = type.equals("PagePhase") && e.hasField("elapsedNanos")
                        ? e.getLong("elapsedNanos") : e.getDuration().toNanos();
                switch (type) {
                    case "PagePhase" -> row(out,t,"P",host,id,duration,e.getString("phase"),e.getBoolean("success"),
                        e.getString("page"),Integer.toHexString(e.getInt("pageIdentity")),
                        e.getLong("layoutNanos"),e.getLong("buildNanos"),e.getLong("dynamicNanos"),e.getLong("regionNanos"),
                        e.getInt("dynamicCalls"),e.getInt("regionCalls"),e.getInt("cacheDraws"),e.getInt("replays"),e.getInt("directDraws"),
                        optional(e,"cacheNanos"),optional(e,"rasterNanos"),optional(e,"borrowNanos"),optional(e,"compositeNanos"));
                    case "GlBridgePass" -> {
                        if (!e.hasField("painterNanos")) throw new IOException("Requires GlBridgePass with painter timings (0.11.0)");
                        String path = e.getString("path");
                        boolean legacy = "legacy".equals(path)||"record".equals(path);
                        row(out,t,"G",host,id,duration,path,e.getBoolean("success"),e.getString("layer"),legacy?caller(e):null,
                            e.getLong("captureNanos")+e.getLong("normalizeNanos")+e.getLong("resetNanos")+e.getLong("restoreNanos"),
                            e.getLong("rebuildNanos"),e.getLong("painterNanos"),e.getLong("submitNanos"),
                            e.getInt("submissions"),e.getBoolean("targetRebuilt"),e.getBoolean("contextCreated"),
                            e.getLong("captureNanos"),e.getLong("normalizeNanos"),e.getLong("resetNanos"),e.getLong("restoreNanos"));
                    }
                    case "GpuLayer" -> row(out,t,"L",host,id,0,e.getString("operation"),e.getString("reason"),
                        e.getString("layer"),Integer.toHexString(e.getInt("layerIdentity")),
                        e.getLong("allocatedBytes"),e.getLong("releasedBytes"));
                    case "VulkanGuiBatch" -> row(out,t,"V",null,null,duration,"batch",e.getBoolean("completed"),
                        e.getString("layer"),null,e.getInt("skijaSubmitCalls"),e.getInt("successfulSkijaSubmits"),
                        e.getBoolean("ownershipUnresolved"),e.getInt("hostHandoffSubmits"));
                }
            }
        }
        if (count==0) throw new IOException("No AtomLib events. Use atomlib.jfc and exercise the relevant page.");
        out.write("]}");
    }

    public static void main(String[] args) throws IOException {
        if (args.length!=3 || !Set.of("zh","en").contains(args[2]) || !args[1].endsWith(".html"))
            throw new IllegalArgumentException("java tools/render/RenderPanel.java input.jfr output.html zh|en");
        Path source = Path.of(args[0]), dest = Path.of(args[1]).toAbsolutePath();
        if (!Files.isRegularFile(source) || Files.exists(dest))
            throw new IOException("Expected an existing recording and a new output path: "+source+" -> "+dest);
        Path folder = Path.of(Objects.requireNonNull(System.getProperty("jdk.launcher.sourcefile"),
                "Run RenderPanel.java in source-file mode")).toAbsolutePath().getParent();
        String template = Files.readString(folder.resolve("panel.html")).replace("@@LOCALE@@",args[2]);
        int pos = template.indexOf("@@DATA@@");
        if (pos < 0) throw new IOException("Invalid panel template");
        Path tmp = Files.createTempFile(dest.getParent(),"atomlib-",".tmp");
        try {
            try (var out = Files.newBufferedWriter(tmp,StandardCharsets.UTF_8)) {
                out.write(template.substring(0,pos));
                extract(source,out);
                out.write(template.substring(pos+"@@DATA@@".length()));
            }
            Files.move(tmp,dest);
        } finally {
            Files.deleteIfExists(tmp);
        }
        System.out.println(dest);
    }
}
