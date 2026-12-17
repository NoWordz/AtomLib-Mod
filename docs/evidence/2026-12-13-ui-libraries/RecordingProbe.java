package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.RRect;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

// Isolated test fixture in the bridge package, never part of an installable jar.
public final class RecordingProbe implements AutoCloseable {
    enum Route { DIRECT, PICTURE, SPLIT, WHOLE }
    static final int W=568,H=300,N=160;
    final RenderHost host;
    final GpuLayer layer;
    final Paint paint=new Paint().setAntiAlias(true);
    final Typeface face=FontMgr.getDefault().matchFamilyStyle("Arial",FontStyle.NORMAL);
    final Font font=new Font(face,14);
    final RRect[] tiles=new RRect[192];
    final String[] labels=new String[12];
    final Rect panel=Rect.makeWH(W,H);
    final FramebufferTarget target;
    Picture pic;
    int previous=-1, builds;

    RecordingProbe(SkijaRenderBridge bridge) {
        if(face==null) throw new AssertionError("Arial missing");
        int tex=glGenTextures(), fb=glGenFramebuffers();
        glBindTexture(GL_TEXTURE_2D,tex);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,W,H,0,GL_RGBA,GL_UNSIGNED_BYTE,0L);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glBindTexture(GL_TEXTURE_2D,0);
        glBindFramebuffer(GL_FRAMEBUFFER,fb);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new AssertionError();
        glDisable(GL_DITHER);
        glViewport(0,0,W,H);
        target=new FramebufferTarget(new Object(),fb,tex,W,H);
        host=bridge.openHost("research",4L<<20,()->RenderCapabilities.DIRECT_GL,()->target);
        layer=host.createLayer("panel",W,H);
        for(int i=0;i<tiles.length;i++) tiles[i]=RRect.makeXYWH(10+(i%16)*34,10+(i/16)*23,29,17,4);
        for(int i=0;i<labels.length;i++) labels[i]="AtomLib / layer sample "+i;
    }

    void base(Canvas c,int rev){
        builds++;
        c.drawRect(panel,paint.setColor((rev&1)==0?0xff172235:0xff253348));
        for(int i=0;i<tiles.length;i++){
            c.drawRRect(tiles[i],paint.setColor(0xff497caa+i*97));
            c.drawCircle(17+(i%16)*34,18+(i/16)*23,4,paint.setColor(0x99ffda88));
        }
        for(int i=0;i<labels.length;i++)
            c.drawString(labels[i],22,24+i*23,font,paint.setColor(0xffeef1ff));
    }
    void cursor(Canvas c,int i){
        c.drawRect(Rect.makeXYWH(8+(i*7)%540,278,2,16),paint.setColor(0xffef8155));
    }
    void render(Route route,int i,int period){
        int rev=period==0?0:i/period;
        if(route==Route.PICTURE && rev!=previous){
            if(pic!=null) pic.close();
            try(var rec=new PictureRecorder()){
                base(rec.beginRecording(panel),rev);
                pic=rec.finishRecordingAsPicture();
            }
            previous=rev;
        }
        boolean whole=route==Route.WHOLE;
        long key=whole?i:rev;
        if(whole || route==Route.SPLIT){
            LayerUpdate r=layer.update(key,c->{base(c,rev);if(whole)cursor(c,i);});
            if(r.status()==LayerUpdate.Status.UNAVAILABLE)throw new AssertionError(r);
        }
        host.drawGlTarget(target,1,(c,f)->{
            switch(route){
                case DIRECT -> base(c,rev);
                case PICTURE -> c.drawPicture(pic);
                default -> {
                    if(!layer.isReady(key))throw new AssertionError();
                    layer.drawInto(f,0,0,1);
                }
            }
            if(!whole) cursor(c,i);
        });
    }
    ByteBuffer pixels(){
        var buf=ByteBuffer.allocateDirect(W*H*4);
        glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());
        glReadPixels(0,0,W,H,GL_RGBA,GL_UNSIGNED_BYTE,buf);
        return buf;
    }
    void reset(){
        layer.invalidate();
        if(pic!=null)pic.close();
        pic=null;
        previous=-1;
    }
    void verify(int period){
        for(var route:Route.values()){
            if(route==Route.DIRECT)continue;
            reset();
            for(int i:new int[]{0,1,9,10,11,20,21,159}){
                render(Route.DIRECT,i,period);
                var expected=pixels();
                glClearColor(1,0,1,0);glClear(GL_COLOR_BUFFER_BIT);
                render(route,i,period);
                int diff=expected.mismatch(pixels());
                if(diff!=-1)throw new AssertionError(route+" "+period+" frame="+i+" byte="+diff);
            }
        }
        System.out.println("period="+period+" 24 full RGBA comparisons passed");
    }
    void measure(int period,int round,Route route,StringBuilder out){
        reset();
        for(int i=0;i<48;i++)render(route,i,period);
        glFinish();
        builds=0;
        long[] wall=new long[N];
        long t=System.nanoTime();
        for(int i=0;i<N;i++){
            long start=System.nanoTime();
            render(route,48+i,period);
            wall[i]=System.nanoTime()-start;
        }
        glFinish();
        long batch=System.nanoTime()-t;
        int expected=switch(route){
            case DIRECT,WHOLE -> N;
            default -> period==0?0:(47+N)/period-47/period;
        };
        if(builds!=expected || glGetError()!=GL_NO_ERROR)throw new AssertionError(route+" builds="+builds);
        for(int i=0;i<N;i++)
            out.append(period+","+round+","+route+","+i+","+wall[i]+","+batch+","+builds+"\n");
    }
    public void close(){
        reset();layer.close();host.releaseGlTarget(target.identity(),1);host.close();
        font.close();face.close();paint.close();
        glDeleteFramebuffers(target.framebuffer());glDeleteTextures(target.colorTexture());
    }
    public static void main(String[] args)throws Exception{
        ClientNatives.start(Path.of("."),()->true,p->{throw new AssertionError();},()->{throw new AssertionError();});
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,3);glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        long win=glfwCreateWindow(64,64,"probe",0,0);
        if(win==0)throw new AssertionError();
        try{
            glfwMakeContextCurrent(win);GL.createCapabilities();
            System.out.println(java.time.OffsetDateTime.now()+" "+Runtime.version()+" "+glGetString(GL_RENDERER)+" "+glGetString(GL_VERSION));
            StringBuilder out=new StringBuilder("period,round,route,sample,submit_ns,batch_ns,builds\n");
            try(var rt=AtomLibRuntime.open("probe");var bridge=new SkijaRenderBridge(rt);
                var probe=new RecordingProbe(bridge)){
                var routes=Route.values();
                for(int period:new int[]{0,10,1}){
                    probe.verify(period);
                    for(int r=0;r<routes.length;r++)
                        for(int j=0;j<routes.length;j++)
                            probe.measure(period,r,routes[(r+j)%routes.length],out);
                }
            }
            if(glGetError()!=GL_NO_ERROR)throw new AssertionError();
            Files.writeString(Path.of("recording.csv"),out);
            System.out.println(java.time.OffsetDateTime.now()+" done");
        }finally{glfwDestroyWindow(win);glfwTerminate();}
    }
}
