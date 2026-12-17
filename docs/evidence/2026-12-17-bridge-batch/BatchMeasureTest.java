// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.LayoutNode;
import com.atom.lib.layout.LayoutStyle;
import com.atom.lib.layout.LayoutTree;
import com.atom.lib.layout.Length;
import com.atom.lib.layout.NodeId;
import io.github.humbleui.skija.Paint;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BatchMeasureTest extends HiddenGlFixture {
    private static final String EVENT = "com.atomlib.PagePhase";
    private static final NodeId LEFT = new NodeId("left"), RIGHT = new NodeId("right");
    private static final Viewport VIEW = new Viewport(24, 12, 1);
    private static final long TILE = 12 * 12 * 4;
    private static final LayoutStyle CELL = LayoutStyle.column().size(Length.points(12),Length.points(12));
    private static final LayoutTree TREE = new LayoutTree(new LayoutNode(new NodeId("page"),
            LayoutStyle.row(), List.of(LayoutNode.leaf(LEFT.value(), CELL, null, 0),
            LayoutNode.leaf(RIGHT.value(), CELL, null, 0)), null, 0));
        @Test void compare() throws Exception {
        var target=framebuffer(24,12);
        try(var rt=AtomLibRuntime.open("bench");var bridge=new SkijaRenderBridge(rt);
            var host=bridge.openHost("bench",TILE,()->RenderCapabilities.DIRECT_GL,()->target);
            var a=host.createPageRenderer("a");var b=host.createPageRenderer("b")) {
            a.prepare(TREE,VIEW,p->p.draw((c,f)->c.clear(0xff112233)));
            var tile=b.<Integer>region(LEFT,(c,r,v)->c.clear(v));
            b.prepare(TREE,VIEW,p->p.region(tile,0x80ff0000));
            var results=new StringBuilder("round,batch,nanos\n");
            for(int round=-2;round<6;round++) {
                byte[] reference=null;
                for(int i=0;i<2;i++){
                    boolean batch=((round+i)&1)==0;
                    org.lwjgl.opengl.GL11C.glFinish();
                    for(int j=0;j<160;j++){
                        long start=System.nanoTime();
                        if(batch) host.drawPages(a,b);
                        else {a.drawMain();b.drawMain();}
                        long elapsed=System.nanoTime()-start;
                        if(round>=0) results.append(round).append(",").append(batch).append(",").append(elapsed).append("\n");
                    }
                    var pixels=GpuLayerReuseTest.rgba(target);
                    if(i==0)reference=pixels;
                    else assertArrayEquals(reference,pixels);
                }
            }
            java.nio.file.Files.writeString(Path.of(System.getProperty("atomlib.backdropEvidence")).getParent().resolve("ab.csv"),results);
        }
    }
}
