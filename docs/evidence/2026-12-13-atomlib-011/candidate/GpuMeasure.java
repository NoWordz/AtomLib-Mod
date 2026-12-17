package ffprobe;

import com.atom.lib.client.render.*;
import com.atom.lib.geometry.Rect;
import framefolio.render.gl.GlTarget;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.RRect;
import java.nio.file.Files;
import java.util.Arrays;

// Invoked at client-frame tail by an isolated Fabric test mod. Never alters the main framebuffer.
public final class GpuMeasure {
    enum Route { DIRECT, CACHED_GL, CACHED_SKIA, MIXED, ALL_DIRTY }
    static final int WIDTH=568,HEIGHT=300, WARM=36,N=120;
    static final Rect DEST=new Rect(0,0,WIDTH,HEIGHT);
    static final Route[] CASES=Route.values();
    static final StringBuilder DATA=new StringBuilder("round,mode,frame,submit_ns,interval_ns,redraws\n");
    static RenderHost a,b;
    static GpuLayer layer;
    static GlTarget target;
    static FramebufferTarget fb;
    static Paint paint;
    static Font font;
    static Typeface face;
    static RRect[] shapes;
    static int step,revision,calls,hold;
    static long last;
    static boolean finished;
    static void init(){
        a=MinecraftRenderBridge.openHost("sample",4L<<20);
        b=MinecraftRenderBridge.openHost("sample",4L<<20);
        System.out.println("MEASURE "+a.capabilities());
        if(!a.capabilities().glTarget()||!a.capabilities().compositeGl())throw new AssertionError(a.capabilities());
        layer=a.createLayer("held",WIDTH,HEIGHT);
        target=new GlTarget(WIDTH,HEIGHT);
        fb=new FramebufferTarget(target,target.framebuffer(),target.texture(),WIDTH,HEIGHT);
        paint=new Paint().setAntiAlias(true);
        face=FontMgr.getDefault().matchFamilyStyle("Arial",FontStyle.NORMAL);
        if(face==null)throw new AssertionError("Font unavailable");
        font=new Font(face,14);
        shapes=new RRect[192];
        for(int i=0;i<192;i++)shapes[i]=RRect.makeXYWH(10+(i%16)*34,10+(i/16)*23,29,17,4);
    }
    static void draw(Canvas c) {
        calls++;
        c.clear((revision&1)==0?0xff172235:0xff253348);
        for(int i=0;i<192;i++){
            c.drawRRect(shapes[i],paint.setColor(0xff497caa+i*97));
            c.drawCircle(17+(i%16)*34,18+(i/16)*23,4,paint.setColor(0x99ffda88));
        }
        for(int i=0;i<12;i++)
            c.drawString("GpuLayer 0.11.0  /  Frame  "+i,22,24+i*23,font,paint.setColor(0xffeef1ff));
    }
    static void render(Route path,int i){
        if(path==Route.DIRECT){b.drawGlTarget(fb,1,(c,f)->draw(c));return;}
        boolean redraw=i==0 || path==Route.ALL_DIRTY || (path==Route.MIXED&&i%10==0);
        if(redraw)revision++;
        LayerUpdate r=layer.update(revision,GpuMeasure::draw);
        if(r.status()!=(redraw?LayerUpdate.Status.REDRAWN:LayerUpdate.Status.REUSED))throw new AssertionError(r);
        if(!layer.isReady(revision))throw new AssertionError("Lost publication");
        if(path==Route.CACHED_SKIA)b.drawGlTarget(fb,1,(c,f)->layer.drawInto(f,0,0,1));
        else {
            LayerPresentation p=layer.compositeGl(fb,DEST,1);
            if(p.status()!=LayerPresentation.Status.DRAWN)throw new AssertionError(p);
        }
    }
    static int[] read(){
        return target.read().getRGB(0,0,WIDTH,HEIGHT,null,0,WIDTH);
    }
    static void compare(){
        for(var mode:CASES)if(mode!=Route.DIRECT) {
            layer.invalidate();
            for(int i:new int[]{0,1,10}){
                b.drawGlTarget(fb,1,(c,f)->c.clear(0xff112211));
                render(mode,i);
                int[] received=read();
                render(Route.DIRECT,i);
                int index=Arrays.mismatch(read(),received);
                if(index>=0)throw new AssertionError(mode+" differs at pixel "+index);
            }
        }
        System.out.println("MEASURE 12 full ARGB comparisons passed");
    }
    static boolean tick()throws Exception {
        if(finished)return true;
        if(++hold<180)return false;
        if(step==0){init();compare();}
        int block=step/(N+WARM),i=step%(N+WARM),round=block/CASES.length;
        Route path=CASES[round==0?block%CASES.length:CASES.length-1-(block%CASES.length)];
        int prior=calls;
        if(path==Route.DIRECT&&i%10==0)revision++;
        long start=System.nanoTime();
        render(path,i);
        long time=System.nanoTime()-start;
        if(i>=WARM)DATA.append(round+","+path+","+i+","+time+","+(start-last)+","+(calls-prior)+"\n");
        last=start;
        if(++step==2*CASES.length*(N+WARM)){
            a.close();
            b.drawGlTarget(fb,1,(c,f)->draw(c));
            b.releaseGlTarget(target,1);
            target.close();b.close();paint.close();font.close();face.close();
            Files.writeString(Run.report.resolve("layer.csv"),DATA);
            finished=true;
            System.out.println("MEASURE PASS");
        }
        return false;
    }
}
