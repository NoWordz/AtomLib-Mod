// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.io.IOException;
import com.atom.lib.design.material.SurfaceStyle;
import static com.atom.lib.design.material.SurfaceStyle.*;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Arrays;
import java.nio.file.Files;

// Recreate only the 375px settings tab and its binding, at their original physical coordinates.
// No reference pixels enter this process. The only image input is the existing SVG-derived grain tile.
public final class SurfaceProbe {
    static final int W = 375, H = 812;
    static final Rect BAND = new Rect(12,26,351,59);
    static final Rect TAB = new Rect(210,40,50,45);
    static final SurfaceStyle COVER = new SurfaceStyle(
            new LinearGradient(180,List.of(new Stop(0,0xffd4dfc6),new Stop(1,0xffbccba9))),
            new Corners(10,10,0,0),Border.NONE,List.of());
    static final SurfaceStyle LEATHER = new SurfaceStyle(new Solid(0),COVER.corners(),Border.NONE,
            List.of(new Shadow(0,-5,8,-7,0xa1354329,true)));
    static final SurfaceStyle SELECTED = new SurfaceStyle(new Solid(0xfffffdf5),new Corners(8,8,0,0),
            new Border(1,0xffa6ae95),List.of(new Shadow(0,-3,6,0,0x12354426,false),
                    new Shadow(0,3,0,0,0xff779567,true)));
    static final SurfaceStyle SHEET = new SurfaceStyle(new Solid(0xfffffdf5),Corners.all(0),Border.NONE,
            List.of(new Shadow(0,3,6,0,0x363d3120,false)));

    private static void paint(Canvas c, Image tile) {
        COVER.paint(c,BAND);
        COVER.clip(c,BAND,b -> {
            var vertical = solid(0x0a435338,0);
            var horizontal = solid(0x22ffffff,0);
            for (int x=13;x<362;x+=3) vertical.paint(b,new Rect(x,27,1,58));
            for (int y=84;y>26;y-=3) horizontal.paint(b,new Rect(13,y,349,1));
            try (var shader=tile.makeShader(FilterTileMode.REPEAT,FilterTileMode.REPEAT,Matrix33.makeTranslate(13,27));
                 var p=new Paint().setShader(shader)) {
                b.drawRect(io.github.humbleui.types.Rect.makeXYWH(12,26,351,59),p);
            }
        });
        LEATHER.paint(c,BAND);
        // CSS omits the tab's bottom border. Its last pixel lies underneath the sheet.
        COVER.clip(c,BAND,b -> SELECTED.paint(b,new Rect(TAB.x(),TAB.y(),TAB.width(),TAB.height()+1)));
        try (var face=FontMgr.getDefault().matchFamilyStyle("Microsoft YaHei",FontStyle.BOLD);
             var font=new Font(face,13).setSubpixel(true).setMetricsLinear(true)
                     .setEdging(FontEdging.SUBPIXEL_ANTI_ALIAS).setHinting(FontHinting.SLIGHT);
             var p=new Paint().setColor(0xff304e35).setAntiAlias(true)) {
            if (face == null) throw new IllegalStateException("Microsoft YaHei Bold required");
            c.drawString("选项",225,70,font,p);
        }
        SHEET.paint(c,new Rect(12,85,351,701));
    }

    private static void run(SkijaRenderBridge bridge,Path fixture,Path output,String name) throws IOException {
        if (!name.equals("tab")) throw new IllegalArgumentException("Expected tab.json");
        var spec=DraftProbe.JSON.fromJson(Files.readString(fixture),com.google.gson.JsonObject.class);
        if (DraftProbe.number(spec,"width")!=W || DraftProbe.number(spec,"height")!=H)
            throw new IllegalArgumentException("This fixture is calibrated for 375x812");
        var destination=GlLayerStorage.allocate(W,H);
        if(destination==null)throw new IllegalStateException("Missing GL target");
        var target=destination.target;
        try (var tile=DraftProbe.readGrain(fixture.resolveSibling("grain.png"));
             var host=bridge.openHost("material",4L*W*H,()->RenderCapabilities.DIRECT_GL,()->target);
             var layer=host.createLayer("selected-tab",W,H)) {
            if (layer.update(1,c->paint(c,tile)).status()!=LayerUpdate.Status.REDRAWN || !layer.isReady(1))
                throw new AssertionError("Layer not ready");
            int[] first=DraftProbe.composite(layer,target);
            if (layer.update(1,c->{throw new AssertionError("Repainted");}).status()!=LayerUpdate.Status.REUSED)
                throw new AssertionError("No reuse");
            if (!Arrays.equals(first,DraftProbe.composite(layer,target))) throw new AssertionError("Reuse mismatch");
            if (first[(H-1-42)*W+235]!=0xff779567 || first[(H-1-50)*W+235]!=0xfffffdf5)
                throw new AssertionError("Selected material mismatch");
            DraftProbe.save(first,W,H,output.resolve("selected-tab.png"));
            System.out.println("PASS selected tab REDRAWN/REUSED compositeGl twice, identical RGBA");
        } finally {destination.dispose(bridge);}
        DraftProbe.checkGl("release");
    }
    public static void main(String[] args) throws IOException {
        DraftProbe.replay(args,"SurfaceProbe",SurfaceProbe::run);
    }
}
