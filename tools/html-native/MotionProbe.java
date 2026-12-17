// Offline FF replay. The player reads only animation recipes, scene ops and original assets.
package com.atom.lib.client.render;

import com.atom.lib.motion.MotionTimeline;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.GradientStyle;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Matrix33;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntFunction;

import static com.atom.lib.client.render.DraftProbe.*;

public final class MotionProbe {
    private static JsonObject object(JsonObject parent, String key) {
        if (!(parent.get(key) instanceof JsonObject obj)) throw new IllegalArgumentException("Expected object " + key);
        return obj;
    }

    private static double[] vector(JsonObject obj, String key, int count) {
        var values = array(obj,key);
        if (values.size() != count) throw new IllegalArgumentException("Expected " + count + " numbers in " + key);
        double[] result = new double[count];
        for (int i = 0; i < count; i++) {
            var v = values.get(i);
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() || !Float.isFinite(v.getAsFloat()))
                throw new IllegalArgumentException("Invalid " + key + "[" + i + "]");
            result[i] = v.getAsDouble();
        }
        return result;
    }

    private static int[] times(JsonObject root, String key) {
        var list = array(root,key);
        if (list.isEmpty()) throw new IllegalArgumentException("Empty " + key);
        int[] times = new int[list.size()];
        int previous = -1;
        for (int i = 0; i < times.length; i++) {
            var v = list.get(i);
            if (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isNumber() ||
                    (times[i] = v.getAsBigDecimal().intValueExact()) <= previous)
                throw new IllegalArgumentException("Expected increasing nonnegative milliseconds in " + key);
            previous = times[i];
        }
        return times;
    }

    private static double bezier(double u, double a, double b) {
        double v = 1-u;
        return 3*v*v*u*a + 3*v*u*u*b + u*u*u;
    }

    private static double ease(double t, double[] curve) {
        if (t == 0 || t == 1) return t;
        // Solve x(u) = linear time before sampling y(u). Bisection also handles horizontal tangents.
        double lo = 0, hi = 1;
        for (int i = 0; i < 48; i++) {
            double u = (lo+hi)/2;
            if (bezier(u,curve[0],curve[2]) < t) lo = u;
            else hi = u;
        }
        return bezier((lo+hi)/2,curve[1],curve[3]);
    }

    private static final class Clock {
        final MotionTimeline<String> timeline;
        final Map<String,double[]> curves = new HashMap<>();

        Clock(JsonObject recipe, String... keys) {
            var builder = MotionTimeline.<String>builder();
            for (String key : keys) {
                var track = object(recipe,key);
                double[] curve = vector(track,"bezier",4);
                if (curve[0] < 0 || curve[0] > 1 || curve[2] < 0 || curve[2] > 1)
                    throw new IllegalArgumentException("Invalid bezier time controls for " + key);
                curves.put(key,curve);
                builder.at(key,number(track,"delay")/1000.0,number(track,"duration")/1000.0,
                        0,1,MotionTimeline.Easing.LINEAR);
            }
            timeline = builder.build();
        }

        Map<String,Double> at(int ms) {
            var progress = new HashMap<String,Double>();
            timeline.sample(ms/1000.0).forEach((key,t) -> progress.put(key,ease(t,curves.get(key))));
            return progress;
        }
    }

    private static double mix(double from, double to, double t) { return from + (to-from)*t; }

    private static double opacity(JsonObject track, String endpoint) {
        double value = Double.parseDouble(string(object(track,endpoint),"opacity"));
        if (!(value >= 0 && value <= 1)) throw new IllegalArgumentException("Bad " + endpoint + " opacity");
        return value;
    }

    private record Page(double pageX, double cosY, double perspectiveX, double pageAlpha,
                        double cardY, double cardAlpha, double edgeX) {
        void draw(Canvas c, Op workspace, Image tile, Image group, double[] pivot) {
            workspace.draw(c,tile);
            if (pageAlpha == 0 || cardAlpha == 0) return;
            int saved = c.save();
            try (var ink = new Paint().setAlphaf((float)(pageAlpha*cardAlpha))) {
                float x = (float)pivot[0], y = (float)pivot[1];
                c.translate(x,y);
                c.concat(new Matrix33((float)cosY,0,(float)pageX, 0,1,0, (float)perspectiveX,0,1));
                c.translate(-x,-y);
                c.translate(0,(float)cardY);
                Rect rect = Rect.makeWH(group.getWidth(),group.getHeight());
                c.drawImageRect(group,rect,rect,SamplingMode.LINEAR,ink,true);
            } finally { c.restoreToCount(saved); }
        }
    }

    // Only owned GPU snapshots survive the bridge callback. No intermediate readback.
    private static Image gpuImage(SkijaRenderBridge bridge, int w, int h, Consumer<Canvas> draw) {
        return bridge.withContext(context -> {
            try (var surface = Surface.makeRenderTarget(context,false,ImageInfo.makeN32Premul(w,h))) {
                if (surface == null) throw new IllegalStateException("No GPU surface " + w + "x" + h);
                Canvas c = surface.getCanvas();
                c.clear(0);
                draw.accept(c);
                return surface.makeImageSnapshot();
            }
        });
    }

    private static int color(String value) {
        if (!value.matches("#[0-9a-fA-F]{8}")) throw new IllegalArgumentException("Expected #RRGGBBAA: " + value);
        return Integer.rotateRight(Integer.parseUnsignedInt(value.substring(1),16),8);
    }

    private record Gradient(int[] colors, float[] stops) {
        static Gradient parse(JsonObject obj, String colorsKey, String stopsKey) {
            var values = array(obj,colorsKey);
            if (values.size() < 2) throw new IllegalArgumentException("Missing gradient colors");
            var positions = vector(obj,stopsKey,values.size());
            var colors = new int[values.size()];
            var stops = new float[values.size()];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = color(values.get(i).getAsJsonPrimitive().getAsString());
                if (positions[i] < 0 || positions[i] > 1 || (i > 0 && positions[i] < positions[i-1]))
                    throw new IllegalArgumentException("Invalid " + stopsKey + "[" + i + "]");
                stops[i] = (float)positions[i];
            }
            return new Gradient(colors,stops);
        }

        void draw(Canvas c, Rect box, float angle) {
            // CSS angles run clockwise from up. Project all four corners onto the gradient axis.
            double rad = Math.toRadians(angle);
            double ux = Math.sin(rad), uy = -Math.cos(rad);
            double half = (box.getWidth()*Math.abs(ux) + box.getHeight()*Math.abs(uy))/2;
            float dx = (float)(ux*half), dy = (float)(uy*half);
            float x = box.getLeft()+box.getWidth()/2, y = box.getTop()+box.getHeight()/2;
            try (var shader = Shader.makeLinearGradient(x-dx,y-dy,x+dx,y+dy,colors,stops,
                         GradientStyle.DEFAULT.withPremul(true));
                 var p = new Paint().setAntiAlias(true).setShader(shader)) {
                c.drawRect(box,p);
            }
        }
    }

    private static Rect bounds(JsonObject o) {
        float w = number(o,"w"), h = number(o,"h");
        if (w <= 0 || h <= 0) throw new IllegalArgumentException("Expected positive gallery dimensions");
        return Rect.makeXYWH(number(o,"x"),number(o,"y"),w,h);
    }

    private static void path(Canvas c, JsonObject o) {
        float scale = number(o,"scale"), border = number(o,"border");
        if (scale <= 0 || border < 0) throw new IllegalArgumentException("Invalid path scale or stroke width");
        int fill = color(string(o,"fill")), stroke = color(string(o,"stroke"));
        int saved = c.save();
        try (var shape = io.github.humbleui.skija.Path.makeFromSVGString(string(o,"svg"));
             var p = new Paint().setAntiAlias(true)) {
            c.translate(number(o,"x"),number(o,"y"));
            c.scale(scale,scale);
            if ((fill >>> 24) != 0) c.drawPath(shape,p.setColor(fill));
            if (border > 0) c.drawPath(shape,p.setColor(stroke).setStroke(true).setStrokeWidth(border)
                    .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND));
        } finally { c.restoreToCount(saved); }
    }

    private static final Rect PHOTO_CANVAS = Rect.makeWH(960,540);

    private static Image photoCanvas(SkijaRenderBridge bridge, Path file) throws IOException {
        // FF drawPhoto first crops the original JPEG into a 960x540 canvas. CSS scales that canvas later.
        var crop = Rect.makeXYWH(43,278,1602,901);
        try (var source = Image.makeDeferredFromEncodedBytes(Files.readAllBytes(file));
             var paint = new Paint()) {
            if (source.getWidth() < crop.getRight() || source.getHeight() < crop.getBottom())
                throw new IOException("Photo smaller than source crop: " + file);
            return gpuImage(bridge,960,540,c ->
                    c.drawImageRect(source,crop,PHOTO_CANVAS,SamplingMode.LINEAR,paint,true));
        }
    }

    private record Gallery(Image image, float left, float pageWidth, float edgeWidth,
                           Gradient edge) implements AutoCloseable {
        static Gallery build(SkijaRenderBridge bridge, JsonObject obj, Fixture scene, Image tile,
                             Path photoFile) throws IOException {
            float left = number(obj,"left"), width = number(obj,"pageWidth"), edgeWidth = number(obj,"edgeWidth");
            if (width <= 0 || edgeWidth <= 0) throw new IllegalArgumentException("Invalid gallery width");
            var edge = Gradient.parse(obj,"edgeColors","edgeStops");
            var ops = array(obj,"ops");
            if (ops.isEmpty()) throw new IllegalArgumentException("Empty gallery");
            var standard = new JsonArray();
            var stack = new ArrayDeque<String>();
            boolean needsPhoto = false;
            for (var value : ops) {
                var type = string(value.getAsJsonObject(),"type");
                switch (type) {
                    case "rotate" -> stack.push("pop");
                    case "clip" -> { stack.push("restore"); standard.add(value); }
                    case "pop", "restore" -> {
                        if (!type.equals(stack.poll())) throw new IllegalArgumentException("Unmatched gallery " + type);
                        if (type.equals("restore")) standard.add(value);
                    }
                    case "photo" -> needsPhoto = true;
                    case "gradient", "path" -> { }
                    default -> standard.add(value);
                }
            }
            if (!stack.isEmpty()) throw new IllegalArgumentException("Missing gallery " + stack.peek());
            // Keep DraftProbe's validation of ordinary operations and clip pairs, then interleave the extra ops.
            var fixture = new JsonObject();
            fixture.addProperty("width",scene.width());
            fixture.addProperty("height",scene.height());
            fixture.add("ops",standard);
            var base = Fixture.parse(fixture).ops().iterator();
            try (var photo = needsPhoto ? photoCanvas(bridge,photoFile) : null) {
                Image result = gpuImage(bridge,scene.width(),scene.height(),c -> {
                    int saved = c.save();
                    try {
                        for (int i = 0; i < ops.size(); i++) {
                            var o = ops.get(i).getAsJsonObject();
                            try {
                                switch (string(o,"type")) {
                                    case "rotate" -> {
                                        float x = number(o,"x"), y = number(o,"y");
                                        c.save();
                                        c.translate(x,y);
                                        c.rotate(number(o,"angle"));
                                        c.translate(-x,-y);
                                    }
                                    case "pop" -> c.restore();
                                    case "gradient" -> Gradient.parse(o,"colors","stops").draw(c,bounds(o),number(o,"angle"));
                                    case "path" -> path(c,o);
                                    case "photo" -> {
                                        try (var paint = new Paint().setAntiAlias(true)) {
                                            c.drawImageRect(photo,PHOTO_CANVAS,bounds(o),SamplingMode.LINEAR,paint,false);
                                        }
                                    }
                                    default -> base.next().draw(c,tile);
                                }
                            } catch (RuntimeException ex) {
                                throw new IllegalArgumentException("gallery.ops[" + i + "]",ex);
                            }
                        }
                    } finally { c.restoreToCount(saved); }
                });
                return new Gallery(result,left,width,edgeWidth,edge);
            }
        }

        void draw(Canvas c, double edgeX) {
            float split = left + (float)edgeX;
            if (edgeX > 0) {
                int saved = c.save();
                try {
                    c.clipRect(Rect.makeXYWH(left,0,Math.min(pageWidth,(float)edgeX),image.getHeight()),true);
                    c.drawImage(image,0,0);
                } finally { c.restoreToCount(saved); }
            }
            edge.draw(c,Rect.makeXYWH(split-edgeWidth/2,0,edgeWidth,image.getHeight()),90);
        }

        @Override public void close() { image.close(); }
    }


    private record Frame(Object state, Consumer<Canvas> draw) {}

    private static void page(SkijaRenderBridge bridge, JsonObject root, String width, Path output,
                             JsonObject trace, Image tile, Path photoFile) throws IOException {
        var scene = Fixture.parse(object(root,"scene"));
        if (scene.ops().size() < 2 || !(scene.ops().getFirst() instanceof Box workspace)
                || !(scene.ops().get(1) instanceof Box)) throw new IllegalArgumentException("Expected workspace and card");
        var clock = new Clock(root,"page","card","edge");
        var page = object(root,"page");
        var card = object(root,"card");
        double distance = number(page,"distance"), dx = number(page,"dx"), angle = number(page,"angle");
        if (distance <= 0) throw new IllegalArgumentException("Expected positive perspective distance");
        double dy = number(card,"dy"), edge = number(object(root,"edge"),"dx");
        double p0 = opacity(page,"start"), p1 = opacity(page,"end");
        double c0 = opacity(card,"start"), c1 = opacity(card,"end");
        var pivot = vector(root,"pivot",2);
        try (var group = gpuImage(bridge,scene.width(),scene.height(),c -> {
                for (var op : scene.ops().subList(1,scene.ops().size())) op.draw(c,tile);
             });
             var gallery = root.has("gallery")
                     ? Gallery.build(bridge,object(root,"gallery"),scene,tile,photoFile) : null) {
            play(bridge,scene,"page-"+width,times(root,"pageTimes"),output,trace,ms -> {
                var progress = clock.at(ms);
                double p = progress.get("page"), q = progress.get("card");
                double rad = Math.toRadians(angle*(1-p));
                var state = new Page(dx*(1-p),Math.cos(rad),Math.sin(rad)/distance,mix(p0,p1,p),
                        dy*(1-q),mix(c0,c1,q),edge*(1-progress.get("edge")));
                return new Frame(state,c -> {
                    state.draw(c,workspace,tile,group,pivot);
                    if (gallery != null) gallery.draw(c,state.edgeX);
                });
            });
        }
    }

    private static int toggleIndex(Fixture scene, double[] bounds) {
        int index = -1;
        for (int i = 0; i < scene.ops().size(); i++) {
            if (scene.ops().get(i) instanceof Box b && b.x()==bounds[0] && b.y()==bounds[1]
                    && b.w() == bounds[2] && b.h() == bounds[3]) {
                if (index != -1) throw new IllegalArgumentException("Ambiguous toggleBox");
                index = i;
            }
        }
        if (index < 0 || index+1 >= scene.ops().size() || !(scene.ops().get(index+1) instanceof Box thumb))
            throw new IllegalArgumentException("Expected toggleBox followed by its thumb");
        var track = (Box)scene.ops().get(index);
        if (thumb.w() <= 0 || thumb.w() != thumb.h() || thumb.x() < track.x() || thumb.y() < track.y()
                || thumb.x()+thumb.w() > track.x()+track.w() || thumb.y()+thumb.h() > track.y()+track.h())
            throw new IllegalArgumentException("Invalid thumb inside toggleBox");
        return index;
    }

    private static double[] rgb(JsonObject obj, String key) {
        var values = vector(obj,key,3);
        for (double v : values) if (v < 0 || v > 255 || v != Math.rint(v))
            throw new IllegalArgumentException("Invalid RGB " + key);
        return values;
    }

    private record Toggle(double thumb, int[] color) {
        void draw(Canvas c, Fixture scene, Image tile, int index) {
            int argb = 0xff000000 | color[0]<<16 | color[1]<<8 | color[2];
            for (int i = 0; i < scene.ops().size(); i++) {
                var op = scene.ops().get(i);
                if (i == index) ((Box)op).withFill(argb).draw(c,tile);
                else if (i == index+1) {
                    int saved = c.save();
                    try { c.translate((float)thumb,0); op.draw(c,tile); }
                    finally { c.restoreToCount(saved); }
                } else op.draw(c,tile);
            }
        }
    }

    private static void toggles(SkijaRenderBridge bridge, JsonObject root, String width, Path output,
                                JsonObject trace, Image tile) throws IOException {
        var scene = Fixture.parse(object(root,"switchScene"));
        var times = times(root,"switchTimes");
        int index = toggleIndex(scene,vector(root,"toggleBox",4));
        for (String direction : new String[]{"forward","reverse"}) {
            var recipe = object(root,direction);
            var clock = new Clock(recipe,"thumb","color");
            var thumb = object(recipe,"thumb");
            var color = object(recipe,"color");
            double start = number(thumb,"from"), end = number(thumb,"to");
            double[] from = rgb(color,"from"), to = rgb(color,"to");
            play(bridge,scene,direction+"-"+width,times,output,trace,ms -> {
                var progress = clock.at(ms);
                int[] channels = new int[3];
                for (int i = 0; i < 3; i++)
                    channels[i] = (int)Math.round(mix(from[i],to[i],progress.get("color")));
                var state = new Toggle(mix(start,end,progress.get("thumb")),channels);
                return new Frame(state,c -> state.draw(c,scene,tile,index));
            });
        }
    }

    private static void play(SkijaRenderBridge bridge, Fixture scene, String name, int[] times, Path output,
                             JsonObject trace, IntFunction<Frame> sample) throws IOException {
        int w = scene.width(), h = scene.height();
        var dest = GlLayerStorage.allocate(w,h);
        if (dest == null) throw new IllegalStateException("No RGBA8 destination for " + name);
        try (var host = bridge.openHost("motion",4L*w*h,() -> RenderCapabilities.DIRECT_GL,() -> dest.target);
             var layer = host.createLayer(name,w,h)) {
            for (int ms : times) {
                String key = name+"-"+ms;
                Frame frame = sample.apply(ms);
                var first = layer.update(ms,frame.draw);
                if (first.status() != LayerUpdate.Status.REDRAWN || !layer.isReady(ms))
                    throw new IllegalStateException(key+" "+first);
                var pixels = composite(layer,dest.target);
                var hit = layer.update(ms,c -> { throw new AssertionError("Unexpected repaint " + key); });
                if (hit.status() != LayerUpdate.Status.REUSED || !layer.isReady(ms))
                    throw new IllegalStateException(key+" "+hit);
                int mismatch = Arrays.mismatch(pixels,composite(layer,dest.target));
                if (mismatch != -1) throw new AssertionError(key+" reuse mismatch at pixel "+mismatch);
                save(pixels,w,h,output.resolve(key+".png"));
                trace.add(key,JSON.toJsonTree(frame.state));
            }
        } finally { dest.dispose(bridge); }
        checkGl(name+" release");
        System.out.printf("%s %dx%d frames=%d one layer REDRAWN/REUSED compositeGl=DRAWN x2 RGBA identical%n",
                name,w,h,times.length);
    }

    private static void run(SkijaRenderBridge bridge, Path input, Path output, String width) throws IOException {
        if (!width.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Expected viewport width as file name");
        var root = JSON.fromJson(Files.readString(input),JsonObject.class);
        if (root == null) throw new IllegalArgumentException("Expected motion recipe");
        var trace = new JsonObject();
        try (var tile = readGrain(input.resolveSibling("grain.png"))) {
            page(bridge,root,width,output,trace,tile,input.resolveSibling("photo.jpg"));
            toggles(bridge,root,width,output,trace,tile);
        }
        Files.writeString(output.resolve(width+".json"),JSON.toJson(trace));
    }

    public static void main(String[] args) throws IOException {
        replay(args,"MotionProbe",MotionProbe::run);
    }
}
