import com.atom.lib.AtomLibRuntime;
import com.atom.lib.client.render.*;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.*;
import io.github.humbleui.types.Rect;
import io.github.humbleui.types.RRect;
import org.lwjgl.opengl.GL;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

// Hidden test only. The known initial GL state is restored explicitly.
// Same static foreground over a changing host. No Minecraft render thread or swapchain.
public class PresentationProbe {
    enum Mode { DIRECT, OVER, REPLACE, CACHED, SCISSORED }
    static final int N=160;
    static int program,vao;
    static void link() {
        int v=BlurProbe.compile(GL_VERTEX_SHADER,"fullscreen.vert");
        int f=glCreateShader(GL_FRAGMENT_SHADER);
        glShaderSource(f,"""
            #version 330 core
            uniform sampler2D layer;
            out vec4 result;
            void main(){result=texelFetch(layer,ivec2(gl_FragCoord.xy),0);}
            """);
        glCompileShader(f);
        if(glGetShaderi(f,GL_COMPILE_STATUS)==0)throw new AssertionError(glGetShaderInfoLog(f));
        program=glCreateProgram();
        glAttachShader(program,v);glAttachShader(program,f);glLinkProgram(program);
        if(glGetProgrami(program,GL_LINK_STATUS)==0)throw new AssertionError(glGetProgramInfoLog(program));
        glDeleteShader(v);glDeleteShader(f);
        vao=glGenVertexArrays();
        glUseProgram(program);glUniform1i(glGetUniformLocation(program,"layer"),0);glUseProgram(0);
    }
    static void composite(FramebufferTarget layer,boolean blend) {
        glUseProgram(program);glBindVertexArray(vao);
        glBindTexture(GL_TEXTURE_2D,layer.colorTexture());
        if(blend){glEnable(GL_BLEND);glBlendFunc(GL_ONE,GL_ONE_MINUS_SRC_ALPHA);}
        glDrawArrays(GL_TRIANGLES,0,3);
        if(blend){glDisable(GL_BLEND);glBlendFunc(GL_ONE,GL_ZERO);}
        glBindTexture(GL_TEXTURE_2D,0);glBindVertexArray(0);glUseProgram(0);
    }
    static class Scene implements AutoCloseable {
        final FramebufferTarget host,off;
        final int w,h,n;
        final Paint paint=new Paint().setAntiAlias(true);
        final RRect[] tiles;
        final SkijaRenderBridge bridge;
        Scene(int w,int h,int n,SkijaRenderBridge bridge) {
            this.w=w;this.h=h;this.n=n;this.bridge=bridge;
            host=BlurProbe.target(w,h,5);off=BlurProbe.target(w,h,9);
            glBindFramebuffer(GL_FRAMEBUFFER,host.framebuffer());
            glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,0);
            glViewport(0,0,w,h);glDisable(GL_DITHER);glScissor(0,0,64,64);
            tiles=new RRect[n];
            for(int i=0;i<n;i++) tiles[i]=RRect.makeXYWH(32+(i%16)*34,32+(i/16)*23,29,17,4);
        }
        void paint(Canvas c,BorrowedFrame f) {
            c.drawRect(Rect.makeXYWH(20,20,568,300),paint.setColor(0xff172235));
            for(int i=0;i<n;i++){
                var r=tiles[i];
                c.drawRRect(r,paint.setColor(0xff497caa+i*97));
                c.drawCircle(39+(i%16)*34,40+(i/16)*23,4,paint.setColor(0x99ffda88));
            }
        }
        void fill() {
            bridge.drawFrame(off,(c,f)->{c.clear(0);paint(c,f);});
        }
        void frame(Mode mode,int i) {
            glClearColor(((i*13)&255)/255f,0.24f,0.46f,1);glClear(GL_COLOR_BUFFER_BIT);
            switch(mode) {
                case DIRECT -> bridge.drawFrame(host,this::paint);
                case OVER -> {fill();composite(off,true);}
                case REPLACE -> {
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER,off.framebuffer());
                    glBlitFramebuffer(0,0,w,h,0,0,w,h,GL_COLOR_BUFFER_BIT,GL_NEAREST);
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER,host.framebuffer());
                    bridge.drawFrame(off,this::paint);
                    composite(off,false);
                }
                case CACHED -> composite(off,true);
                case SCISSORED -> {
                    glEnable(GL_SCISSOR_TEST);glScissor(20,h-320,568,300);
                    composite(off,true);
                    glDisable(GL_SCISSOR_TEST);glScissor(0,0,64,64);
                }
            }
        }
        void verify(){
            for(int k:new int[]{1,17,63}) {
                frame(Mode.DIRECT,k);ByteBuffer ref=BlurProbe.read(host);
                for(var m:List.of(Mode.OVER,Mode.REPLACE,Mode.CACHED,Mode.SCISSORED)){
                    if(m==Mode.CACHED || m==Mode.SCISSORED)fill();
                    frame(m,k);
                    int index=ref.mismatch(BlurProbe.read(host));
                    if(index!=-1)throw new AssertionError(m+" byte "+index);
                    BlurProbe.check();
                }
            }
            // Reuse the same pixels on three consecutive backgrounds without refilling the layer.
            ByteBuffer[] refs=new ByteBuffer[3];
            for(int k=0;k<3;k++){frame(Mode.DIRECT,80+k);refs[k]=BlurProbe.read(host);}
            fill();
            for(var path:List.of(Mode.CACHED,Mode.SCISSORED))for(int k=0;k<3;k++){
                frame(path,80+k);
                if(refs[k].mismatch(BlurProbe.read(host))!=-1)throw new AssertionError("stale layer "+k);
            }
            BlurProbe.check();
            System.out.println(w+"x"+h+" tiles="+n+" PASS 12 RGBA comparisons + 6 retained");
        }
        void measure(Mode m,int round,StringBuilder out) {
            if(m==Mode.CACHED || m==Mode.SCISSORED)fill();
            for(int i=0;i<50;i++) frame(m,i);
            glFinish();BlurProbe.check();
            long[] cpu=new long[N];
            long first=System.nanoTime();
            for(int i=0;i<N;i++){
                long start=System.nanoTime();frame(m,i);cpu[i]=System.nanoTime()-start;
            }
            glFinish();
            long total=System.nanoTime()-first;
            int[] q=new int[N];glGenQueries(q);
            for(int i=0;i<N;i++){
                glBeginQuery(GL_TIME_ELAPSED,q[i]);frame(m,i);glEndQuery(GL_TIME_ELAPSED);
            }
            for(int i=0;i<N;i++) {
                long elapsed=glGetQueryObjectui64(q[i],GL_QUERY_RESULT);
                out.append(w+"x"+h+","+n+","+round+","+m+","+i+","+cpu[i]+","+elapsed+","+total+"\n");
            }
            glDeleteQueries(q);BlurProbe.check();
        }
        public void close(){
            bridge.close();
            paint.close();
            for(var t:List.of(off,host)){glDeleteFramebuffers(t.framebuffer());glDeleteTextures(t.colorTexture());}
        }
    }
    public static void main(String[] args)throws Exception {
        if(!System.getProperty("os.name").startsWith("Windows"))throw new UnsupportedOperationException();
        ClientNatives.start(Path.of("."),()->true,p->{throw new AssertionError();},()->{throw new AssertionError();});
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,3);glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        long win=glfwCreateWindow(64,64,"presentation",0,0);
        if(win==0)throw new AssertionError();
        try{
            glfwMakeContextCurrent(win);GL.createCapabilities();
            System.out.println(Runtime.version()+" "+glGetString(GL_RENDERER)+" "+glGetString(GL_VERSION));
            link();
            StringBuilder out=new StringBuilder("size,tiles,round,mode,sample,cpu_ns,gl_ns,batch_ns\n");
            for(int[] dims:new int[][]{{1279,719,8},{1920,1080,192},{1920,1080,8}}) {
                try(var rt=AtomLibRuntime.open("probe");var scene=new Scene(dims[0],dims[1],dims[2],new SkijaRenderBridge(rt))){
                    scene.verify();
                    var modes=Mode.values();
                    for(int round=0;round<modes.length;round++){
                        for(int j=0;j<modes.length;j++)scene.measure(modes[(j+round)%modes.length],round,out);
                    }
                    System.out.println("completed all five rotations");
                }
                BlurProbe.check();
            }
            glDeleteVertexArrays(vao);glDeleteProgram(program);
            Files.writeString(Path.of("presentation.csv"),out);
        } finally {glfwDestroyWindow(win);glfwTerminate();}
    }
}
