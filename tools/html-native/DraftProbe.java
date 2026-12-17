// Isolated experiment. Compile against the Fabric 1.21.1 candidate, never ship in a mod.
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.natives.ClientNatives;
import com.google.gson.*;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.RRect;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

public final class DraftProbe {
    static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    private static JsonPrimitive field(JsonObject o, String key) {
        if (!(o.get(key) instanceof JsonPrimitive v)) throw new IllegalArgumentException("Expected " + key);
        return v;
    }

    static String string(JsonObject o, String key) {
        var v = field(o, key);
        if (!v.isString()) throw new IllegalArgumentException("Expected string " + key);
        return v.getAsString();
    }

    private static boolean flag(JsonObject o, String key) {
        var v = field(o, key);
        if (!v.isBoolean()) throw new IllegalArgumentException("Expected boolean " + key);
        return v.getAsBoolean();
    }

    private static int integer(JsonObject o, String key, int max) {
        var v = field(o, key);
        if (!v.isNumber()) throw new IllegalArgumentException("Expected integer " + key);
        int n = v.getAsBigDecimal().intValueExact();
        if (n < 1 || n > max) throw new IllegalArgumentException(key + " outside [1," + max + "]");
        return n;
    }

    static float number(JsonObject o, String key) {
        var v = field(o, key);
        if (!v.isNumber() || !Float.isFinite(v.getAsFloat()))
            throw new IllegalArgumentException("Expected finite " + key);
        return v.getAsFloat();
    }

    private static float length(JsonObject o, String key) {
        float n = number(o, key);
        if (n < 0) throw new IllegalArgumentException("Negative " + key);
        return n;
    }

    private static int rgba(JsonObject o, String key) {
        String s = string(o, key);
        if (!s.matches("#[0-9a-fA-F]{8}")) throw new IllegalArgumentException("Expected #RRGGBBAA for " + key);
        return Integer.rotateRight(Integer.parseUnsignedInt(s.substring(1), 16), 8);
    }

    static JsonArray array(JsonObject o, String key) {
        if (!(o.get(key) instanceof JsonArray a)) throw new IllegalArgumentException("Expected array " + key);
        return a;
    }

    private record Shadow(float dx, float dy, float blur, float spread, int color, boolean inset) {
        Shadow(JsonObject s) {
            this(number(s,"dx"), number(s,"dy"), length(s,"blur"), number(s,"spread"),
                 rgba(s,"color"), flag(s,"inset"));
        }
    }

    interface Op { void draw(Canvas c, Image tile); }
    record Fixture(int width, int height, List<Op> ops, boolean grain) {
        static Fixture parse(Path path) throws IOException {
            return parse(JSON.fromJson(Files.readString(path), JsonObject.class));
        }

        static Fixture parse(JsonObject obj) {
            if (obj == null) throw new IllegalArgumentException("Expected fixture object");
            int max = glGetInteger(GL_MAX_TEXTURE_SIZE);
            int width = integer(obj,"width",max), height = integer(obj,"height",max);
            Math.multiplyExact(Math.multiplyExact(width, height), 4);
            List<Op> ops = new ArrayList<>();
            boolean grain = false;
            int depth = 0;
            for (var value : array(obj,"ops")) {
                try {
                    var o = value.getAsJsonObject();
                    String type = string(o,"type");
                    if (type.equals("restore")) {
                        if (--depth < 0) throw new IllegalArgumentException("restore without clip");
                        ops.add((c,t) -> c.restore());
                        continue;
                    }
                    float x = number(o,"x"), y = number(o,"y"), w = length(o,"w"), h = length(o,"h");
                    var rect = Rect.makeXYWH(x,y,w,h);
                    switch (type) {
                        case "clip" -> {
                            depth++;
                            ops.add((c,t) -> { c.save(); c.clipRect(rect,true); });
                        }
                        case "box" -> {
                            var shadows = new ArrayList<Shadow>();
                            for (var s : array(o,"shadows")) shadows.add(new Shadow(s.getAsJsonObject()));
                            boolean textured = flag(o,"grain");
                            grain |= textured;
                            ops.add(new Box(x,y,w,h, Math.min(length(o,"radius"), Math.min(w,h)/2),
                                    length(o,"border"), rgba(o,"fill"), rgba(o,"stroke"), textured, shadows));
                        }
                        case "text" -> {
                            String family = string(o,"family"), text = string(o,"text");
                            float size = length(o,"size"), baseline = number(o,"baseline");
                            if (family.isBlank()) throw new IllegalArgumentException("Missing font family");
                            int weight = integer(o,"weight",1000), color = rgba(o,"color");
                            ops.add((c,t) -> label(c,x,baseline,text,family,size,weight,color));
                        }
                        case "line" -> {
                            boolean dashed = flag(o,"dashed");
                            int color = rgba(o,"color");
                            ops.add((c,t) -> line(c,rect,dashed,color));
                        }
                        case "arrow" -> {
                            int color = rgba(o,"color");
                            ops.add((c,t) -> arrow(c,x,y,w,h,color));
                        }
                        default -> throw new IllegalArgumentException("Unknown op " + type);
                    }
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException("ops[" + ops.size() + "]: " + ex.getMessage(), ex);
                }
            }
            if (depth != 0) throw new IllegalArgumentException("Unclosed clips: " + depth);
            return new Fixture(width,height,ops,grain);
        }

        void paint(Canvas c, Image tile) {
            int saved = c.save();
            try {
                for (int i = 0; i < ops.size(); i++) {
                    try { ops.get(i).draw(c,tile); }
                    catch (RuntimeException ex) { throw new IllegalStateException("Painting ops[" + i + "]", ex); }
                }
            } finally { c.restoreToCount(saved); }
        }
    }

    private static Paint ink(int argb) {
        return new Paint().setAntiAlias(true).setColor(argb);
    }

    record Box(float x, float y, float w, float h, float radius, float border,
                       int fill, int stroke, boolean grain, List<Shadow> shadows) implements Op {
        Box withFill(int color) {
            return new Box(x,y,w,h,radius,border,color,stroke,grain,shadows);
        }

        private RRect shape(float inset, float dx, float dy) {
            float width = w - 2 * inset, height = h - 2 * inset;
            if (width <= 0 || height <= 0) return null;
            float r = radius == 0 ? 0 : Math.max(0, radius - inset);
            return RRect.makeXYWH(x + inset + dx, y + inset + dy, width, height, r);
        }

        @Override public void draw(Canvas c, Image tile) {
            var outer = shape(0,0,0);
            if (outer == null) return;
            var inner = shape(border,0,0);
            shadows(c,outer,false);
            try (var p = ink(fill)) { c.drawRRect(outer,p); }
            if (grain) {
                try (var shader = tile.makeShader(FilterTileMode.REPEAT, FilterTileMode.REPEAT,
                            SamplingMode.DEFAULT, Matrix33.makeTranslate(x + border, y + border));
                     var p = ink(0xffffffff).setShader(shader)) {
                    c.drawRRect(outer,p);
                }
            }
            if (inner != null) shadows(c,inner,true);
            if (border > 0) {
                try (var p = ink(stroke)) {
                    if (inner == null) c.drawRRect(outer,p);
                    else c.drawDRRect(outer,inner,p);
                }
            }
        }

        private void shadows(Canvas c, RRect edge, boolean inset) {
            // CSS lists the frontmost shadow first. Outset skips the border box.
            // Inset blurs the complement of an offset, contracted padding box.
            for (var s : shadows.reversed()) {
                if (s.inset != inset || (s.color >>> 24) == 0) continue;
                var mask = shape(inset ? border + s.spread : -s.spread, s.dx, s.dy);
                if (!inset && mask == null) continue;
                int saved = c.save();
                try (var p = ink(s.color);
                     var blur = s.blur > 0 ? MaskFilter.makeBlur(FilterBlurMode.NORMAL, s.blur / 2) : null) {
                    c.clipRRect(edge, inset ? ClipMode.INTERSECT : ClipMode.DIFFERENCE, true);
                    if (blur != null) p.setMaskFilter(blur);
                    if (!inset) c.drawRRect(mask,p);
                    else if (mask == null) c.drawColor(s.color);
                    else {
                        float pad = Math.max(Math.abs(s.dx), Math.abs(s.dy)) + Math.abs(s.spread) + 2*s.blur + 2;
                        c.drawDRRect(RRect.makeXYWH(x-pad,y-pad,w+2*pad,h+2*pad,0),mask,p);
                    }
                } finally { c.restoreToCount(saved); }
            }
        }
    }

    private static void line(Canvas c, Rect r, boolean dashed, int color) {
        float h = r.getHeight();
        if (h == 0 || r.getWidth() == 0) return;
        try (var p = ink(color)) {
            // FF's thin CSS rules start and end on a full dash. Distribute the gap remainder.
            float mark = 3*h;
            int gaps = Math.round((r.getWidth()-mark)/(5*h));
            if (!dashed || gaps < 1 || r.getWidth() <= 2*mark) { c.drawRect(r,p); return; }
            float gap = (r.getWidth()-mark)/gaps - mark;
            float y = r.getTop() + h/2;
            try (var dash = PathEffect.makeDash(new float[]{mark,gap},0)) {
                c.drawLine(r.getLeft(),y,r.getRight(),y,p.setStroke(true).setStrokeWidth(h).setPathEffect(dash));
            }
        }
    }

    private static void arrow(Canvas c, float x, float y, float w, float h, int color) {
        if (w == 0 || h == 0) return;
        int saved = c.save();
        try (var builder = new PathBuilder();
             var path = builder.moveTo(1,1).lineTo(6,6).lineTo(11,1).detach();
             var p = ink(color).setStroke(true).setStrokeWidth(1.7f)
                     .setStrokeCap(PaintStrokeCap.BUTT).setStrokeJoin(PaintStrokeJoin.MITER)) {
            c.translate(x,y);
            c.scale(w/12,h/8);
            c.drawPath(path,p);
        } finally { c.restoreToCount(saved); }
    }

    private static void label(Canvas c, float x, float baseline, String text, String family,
                              float size, int weight, int color) {
        if (text.isEmpty() || size == 0) return;
        try (var face = FontMgr.getDefault().matchFamilyStyle(family,FontStyle.NORMAL.withWeight(weight))) {
            if (face == null) throw new IllegalArgumentException("Missing font: " + family);
            try (var font = new Font(face,size).setEdging(FontEdging.SUBPIXEL_ANTI_ALIAS).setSubpixel(true)
                         .setMetricsLinear(true).setHinting(FontHinting.SLIGHT);
                 var p = ink(color)) {
                for (short glyph : font.getStringGlyphs(text)) {
                    if (glyph == 0) throw new IllegalArgumentException("Missing glyph in " + family + ": " + text);
                }
                c.drawString(text,x,baseline,font,p);
            }
        }
    }

    static void checkGl(String stage) {
        int error = glGetError();
        if (error != GL_NO_ERROR) throw new IllegalStateException(stage + " GL error 0x" + Integer.toHexString(error));
    }

    static int[] composite(GpuLayer layer, FramebufferTarget target) {
        int w = target.width(), h = target.height();
        glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());
        glViewport(0,0,w,h);
        glDisable(GL_SCISSOR_TEST);
        glColorMask(true,true,true,true);
        glClearColor(0,0,0,0);
        glClear(GL_COLOR_BUFFER_BIT);
        var result = layer.compositeGl(target,new com.atom.lib.geometry.Rect(0,0,w,h),1f);
        if (result.status() != LayerPresentation.Status.DRAWN) throw new IllegalStateException(result.toString());

        // Validation only. Read the destination after the real GLSL pass; no CPU round trip into the layer.
        glBindFramebuffer(GL_READ_FRAMEBUFFER,target.framebuffer());
        int[] pixels = new int[w*h];
        glReadPixels(0,0,w,h,GL_BGRA,GL_UNSIGNED_INT_8_8_8_8_REV,pixels);
        checkGl("composite/readback");
        return pixels;
    }

    static void save(int[] pixels, int width, int height, Path file) throws IOException {
        var image = new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        // Convert RGBA8 premultiplied channels with integer half-up rounding.
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i], a = p >>> 24;
            if (a == 255) continue;
            int straight = a << 24;
            if (a != 0) {
                for (int shift = 0; shift <= 16; shift += 8) {
                    int component = (p >>> shift) & 255;
                    straight |= Math.min(255,(component * 255 + a/2) / a) << shift;
                }
            }
            pixels[i] = straight;
        }
        for (int y = 0; y < height; y++)
            image.setRGB(0,height-1-y,width,1,pixels,y*width,width);
        try (var stream = Files.newOutputStream(file)) {
            if (!ImageIO.write(image,"png",stream)) throw new IOException("PNG writer unavailable");
        }
    }

    static Image readGrain(Path file) throws IOException {
        byte[] data = Files.readAllBytes(file);
        if (!Arrays.equals(Arrays.copyOf(data,8),new byte[]{(byte)137,80,78,71,13,10,26,10}))
            throw new IOException("Expected PNG tile: " + file);
        return Image.makeDeferredFromEncodedBytes(data);
    }

    private static void run(SkijaRenderBridge bridge, Path input, Path output) throws IOException {
        var f = Fixture.parse(input);
        int w = f.width, h = f.height;
        var dest = GlLayerStorage.allocate(w,h);
        if (dest == null) throw new IllegalStateException("Cannot allocate RGBA8 destination " + w + "x" + h);
        try (var tile = f.grain ? readGrain(input.resolveSibling("grain.png")) : null;
             var host = bridge.openHost("draft",4L*w*h,() -> RenderCapabilities.DIRECT_GL,() -> dest.target);
             var layer = host.createLayer("fixture",w,h)) {
            var first = layer.update(1,c -> f.paint(c,tile));
            if (first.status() != LayerUpdate.Status.REDRAWN || !layer.isReady(1))
                throw new IllegalStateException(first.toString());
            var drawn = composite(layer,dest.target);
            var hit = layer.update(1,c -> { throw new AssertionError("Unchanged revision was repainted"); });
            if (hit.status() != LayerUpdate.Status.REUSED || !layer.isReady(1))
                throw new IllegalStateException(hit.toString());
            var reused = composite(layer,dest.target);
            int mismatch = Arrays.mismatch(drawn,reused);
            if (mismatch != -1) throw new AssertionError("Reuse pixel mismatch at bottom-up offset " + mismatch);
            save(reused,w,h,output);
        } finally { dest.dispose(bridge); }
        checkGl("release");
        System.out.printf("%s %dx%d ops=%d REDRAWN/REUSED compositeGl=DRAWN x2 RGBA identical%n",
                output.getFileName(),w,h,f.ops.size());
    }

    public static void main(String[] args) throws IOException {
        replay(args,"DraftProbe",(bridge,path,out,name) -> run(bridge,path,out.resolve(name + ".png")));
    }

    interface Runner {
        void run(SkijaRenderBridge bridge, Path input, Path output, String name) throws IOException;
    }

    static void replay(String[] args, String title, Runner runner) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("Usage: " + title + " inputDir outputDir");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        List<Path> cases;
        try (var files = Files.list(input)) {
            cases = files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        if (cases.isEmpty()) throw new IllegalArgumentException("No .json fixtures in " + input);
        Files.createDirectories(output);
        if (Files.isSameFile(input,output)) throw new IllegalArgumentException("Use a separate output directory");
        ImageIO.setUseCache(false);
        ClientNatives.start(Path.of("."),() -> true,p -> { throw new AssertionError(); },() -> { throw new AssertionError(); });
        ClientNatives.requireAvailable();
        if (ClientNatives.usesHostSkija() || ClientNatives.skijaLibrary() == null)
            throw new IllegalStateException("Expected bundled private Skija JNI");
        if (!glfwInit()) throw new IllegalStateException("glfwInit failed");
        long win = 0;
        try {
            glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,3);
            glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
            win = glfwCreateWindow(64,64,title,0,0);
            if (win == 0) throw new IllegalStateException("Cannot create hidden GL 3.3 window");
            glfwMakeContextCurrent(win);
            GL.createCapabilities();
            glDisable(GL_DITHER);
            System.out.println(java.time.OffsetDateTime.now() + " JDK " + Runtime.version() + " "
                    + glGetString(GL_RENDERER) + " " + glGetString(GL_VERSION) + " JNI=" + ClientNatives.skijaLibrary());
            try (var rt = AtomLibRuntime.open("draft"); var bridge = new SkijaRenderBridge(rt)) {
                for (var path : cases) {
                    String name = path.getFileName().toString();
                    try { runner.run(bridge,path,output,name.substring(0,name.length()-5)); }
                    catch (RuntimeException | IOException ex) { throw new IOException("Fixture " + path,ex); }
                }
            }
            checkGl("shutdown");
        } finally {
            if (win != 0) {
                GL.setCapabilities(null);
                glfwMakeContextCurrent(0);
                glfwDestroyWindow(win);
            }
            glfwTerminate();
        }
    }
}
