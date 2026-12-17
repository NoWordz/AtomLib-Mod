import com.atom.lib.*;
import com.atom.lib.client.render.*;
import com.atom.lib.client.render.backdrop.*;
import com.atom.lib.geometry.Rect;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.*;
import java.nio.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;
import org.lwjgl.opengl.GL;

// Standalone Windows probe. One hidden context, one owner. No game classes or game files.
public class BlurProbe {
    static final String SK = """
        uniform shader src;
        uniform float d;
        half4 main(float2 p) {
            float2 a=float2(d,d), b=float2(d,-d);
            float3 sum=src.eval(p-a).rgb+src.eval(p-b).rgb+src.eval(p+b).rgb+src.eval(p+a).rgb;
            return half4(sum*0.25,1);
        }
        """;
    static FramebufferTarget target(int w,int h,int seed) {
        int tex=glGenTextures(), fbo=glGenFramebuffers();
        glBindTexture(GL_TEXTURE_2D,tex);
        ByteBuffer buf=ByteBuffer.allocateDirect(w*h*4);
        Random r=new Random(seed);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++)
            buf.put((byte)(x^y)).put((byte)(y*3)).put((byte)r.nextInt(256)).put((byte)255);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,buf.flip());
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw new AssertionError();
        return new FramebufferTarget(new Object(),fbo,tex,w,h);
    }
    static ByteBuffer read(FramebufferTarget t) {
        ByteBuffer b=ByteBuffer.allocateDirect(t.width()*t.height()*4);
        glBindFramebuffer(GL_FRAMEBUFFER,t.framebuffer());
        glReadPixels(0,0,t.width(),t.height(),GL_RGBA,GL_UNSIGNED_BYTE,b);
        return b;
    }
    static void diff(ByteBuffer a,ByteBuffer b,String label) {
        int rgb=0,max=0,alpha=0;
        long sum=0;
        for(int i=0;i<a.capacity();i++) {
            int d=Math.abs((a.get(i)&255)-(b.get(i)&255));
            if(i%4==3){if(d>0)alpha++;}
            else {sum+=d;max=Math.max(d,max);if(d>0)rgb++;}
        }
        System.out.printf("%s rgbDiff=%d max=%d mae=%.6f alphaDiff=%d%n",label,rgb,max,sum/(a.capacity()*.75),alpha);
    }
    static void check() {
        int err=glGetError();
        if(err!=0)throw new AssertionError("GL error "+err);
    }
    static int mismatches;
    static final int N=120;
    static void measure(String name,Runnable action,StringBuilder csv) {
        for(int i=0;i<45;i++) action.run();
        glFinish(); check();
        long[] cpu=new long[N],gpu=new long[N];
        for(int i=0;i<N;i++) {
            long start=System.nanoTime();
            action.run();
            cpu[i]=System.nanoTime()-start;
        }
        glFinish();check();
        int[] q=new int[N];
        glGenQueries(q);
        for(int i=0;i<N;i++) {
            glBeginQuery(GL_TIME_ELAPSED,q[i]);
            action.run();
            glEndQuery(GL_TIME_ELAPSED);
        }
        for(int i=0;i<N;i++) {
            gpu[i]=glGetQueryObjectui64(q[i],GL_QUERY_RESULT);
            csv.append(name+","+i+","+cpu[i]+","+gpu[i]+"\n");
        }
        glDeleteQueries(q); check();
        Arrays.sort(cpu);Arrays.sort(gpu);
        System.out.printf("%s cpu us %.1f/%.1f GL us %.1f/%.1f%n",name,cpu[59]/1e3,cpu[113]/1e3,gpu[59]/1e3,gpu[113]/1e3);
    }
    static int compile(int type,String name) {
        int id=glCreateShader(type);
        try(var in=BlurProbe.class.getResourceAsStream("/assets/atomlib/shaders/backdrop/"+name)) {
            glShaderSource(id,new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        } catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        glCompileShader(id);
        if(glGetShaderi(id,GL_COMPILE_STATUS)==0)throw new AssertionError(glGetShaderInfoLog(id));
        return id;
    }
    // Known hidden test state only. No world capture or rounded composition.
    static class Filter implements AutoCloseable {
        int program=glCreateProgram(),vao=glGenVertexArrays(),d,s;
        FramebufferTarget a,b;
        Filter(int w,int h) {
            a=target(w,h,47);b=target(w,h,48);
            int v=compile(GL_VERTEX_SHADER,"fullscreen.vert"),f=compile(GL_FRAGMENT_SHADER,"kawase.frag");
            glAttachShader(program,v);glAttachShader(program,f);glLinkProgram(program);
            if(glGetProgrami(program,GL_LINK_STATUS)==0)throw new AssertionError(glGetProgramInfoLog(program));
            glDeleteShader(v);glDeleteShader(f);
            d=glGetUniformLocation(program,"displacement");s=glGetUniformLocation(program,"sourceImage");
            if(d<0||s<0)throw new AssertionError();
        }
        void draw(FramebufferTarget src,FramebufferTarget dst) {
            try(var scope=GlStateScope.captureBackdrop()) {
                glUseProgram(program);glBindVertexArray(vao);
                glActiveTexture(GL_TEXTURE0);glBindSampler(0,0);glUniform1i(s,0);
                glDisable(GL_BLEND);glDisable(GL_DITHER);glDisable(GL_SCISSOR_TEST);
                glViewport(0,0,dst.width(),dst.height());
                for(int i=0;i<4;i++) {
                    var out=i==3?dst:i%2==0?a:b;
                    glBindFramebuffer(GL_DRAW_FRAMEBUFFER,out.framebuffer());
                    glBindTexture(GL_TEXTURE_2D,src.colorTexture());
                    glUniform2f(d,(i+0.5f)/dst.width(),(i+0.5f)/dst.height());
                    glDrawArrays(GL_TRIANGLES,0,3);
                    src=out;
                }
            }
        }
        public void close() {
            glDeleteVertexArrays(vao);glDeleteProgram(program);
            for(var t:List.of(a,b)){glDeleteFramebuffers(t.framebuffer());glDeleteTextures(t.colorTexture());}
        }
    }
    static void run(int w,int h,StringBuilder csv) {
        var src=target(w,h,41);
        var dst=target(w,h,25);
        try(var rt=AtomLibRuntime.open("probe");
            var bridge=new SkijaRenderBridge(rt);
            var bd=new BackdropRenderer();var gl=new Filter(w,h);
            var effect=RuntimeEffect.makeForShader(SK);
            var paint=new Paint().setBlendMode(BlendMode.SRC);
            var ink=new Paint().setColor(0x90a00050);
            var image=bridge.withTextureResources(t->t.borrowRgba8Texture(w,h,src.colorTexture(),()->{}))) {
            var style=new BackdropStyle(8,0,1,0xff000000);
            var area=new Rect(0,0,w,h);
            var size=w+"x"+h;
            var layers=new Surface[3];
            var steps=new Data[4];
            for(int i=0;i<4;i++) steps[i]=Data.makeFromBytes(ByteBuffer.allocate(4).order(ByteOrder.nativeOrder()).putFloat(i+0.5f).array());
            bridge.drawFrame(dst,(c,f)->{
                for(int i=0;i<3;i++) layers[i]=Surface.makeRenderTarget(f.context(),true,
                    new ImageInfo(w,h,ColorType.RGBA_8888,ColorAlphaType.PREMUL,ColorSpace.getSRGB()));
            });
            BorrowedFramePainter front=(c,f)->c.drawCircle(18,18,11,ink);
            Runnable base=()->bridge.drawFrame(dst,front);
            Runnable hybrid=()->{
                var result=bd.render(src,dst,area,style,System.nanoTime());
                if(!result.drawn())throw new AssertionError(result);
                base.run();
            };
            Runnable sk=()->bridge.drawFrame(dst,(c,f)->{
                for(int i=0;i<4;i++) {
                    try(var prev=i==0?null:layers[i-1].makeImageSnapshot();
                        var child=(i==0?image:prev).makeShader(FilterTileMode.CLAMP,FilterTileMode.CLAMP,SamplingMode.LINEAR,null);
                        var shader=effect.makeShader(steps[i],new Shader[]{child})) {
                        (i==3?c:layers[i].getCanvas()).drawPaint(paint.setShader(shader));
                        paint.setShader(null);
                    }
                }
                front.paint(c,f);
            });
            Runnable direct=()->{gl.draw(src,dst);base.run();};
            Runnable split=()->{bridge.drawFrame(dst,(c,f)->{});base.run();};
            hybrid.run();var a=read(dst);
            sk.run();var b=read(dst);
            diff(a,b,size+" hybrid-vs-sk");
            direct.run();var g=read(dst);
            diff(g,b,size+" direct-vs-sk");
            diff(read(src),a,size+" input-vs-hybrid");
            int filterDiff=0,interiorDiff=0;
            for(int i=0;i<w*h;i++) {
                int x=i%w,y=i/w;
                for(int k=0;k<4;k++) {
                    int pos=i*4+k;
                    if(g.get(pos)!=b.get(pos)) filterDiff++;
                    if(x>0&&x<w-1&&y>0&&y<h-1&&a.get(pos)!=b.get(pos))interiorDiff++;
                }
            }
            System.out.printf("%s exact RGBA mismatch filter=%d productionInterior=%d%n",size,filterDiff,interiorDiff);
            mismatches+=filterDiff+interiorDiff;
            glBindFramebuffer(GL_FRAMEBUFFER,dst.framebuffer());check();
            String[] labels={"front","split","hybrid","direct","sk"};
            Runnable[] cases={base,split,hybrid,direct,sk};
            for(int round=0;round<2;round++) for(int j=0;j<cases.length;j++) {
                int idx=round==0?j:cases.length-1-j;
                measure(size+","+round+","+labels[idx],cases[idx],csv);
            }
            for(var layer:layers)layer.close();
            for(var d:steps)d.close();
        } finally {
            for(var t:List.of(src,dst)){glDeleteFramebuffers(t.framebuffer());glDeleteTextures(t.colorTexture());}
        }
        check();
    }
    public static void main(String[] args)throws Exception {
        Locale.setDefault(Locale.ROOT);
        if(!System.getProperty("os.name").startsWith("Windows"))throw new UnsupportedOperationException();
        ClientNatives.start(Path.of("."),()->true,p->{throw new AssertionError();},()->{throw new AssertionError();});
        if(!glfwInit())throw new AssertionError("GLFW");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,3);
        glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        long window=glfwCreateWindow(64,64,"Blur",0,0);
        if(window==0)throw new AssertionError("GL window");
        try {
            glfwMakeContextCurrent(window);GL.createCapabilities();
            System.out.println(Runtime.version()+" "+glGetString(GL_RENDERER)+" "+glGetString(GL_VERSION));
            System.out.println(ClientNatives.status());
            StringBuilder csv=new StringBuilder("size,round,case,index,cpu_ns,elapsed_ns\n");
            run(256,96,csv); run(960,540,csv); run(1920,1080,csv); run(1024,512,csv);
            Files.writeString(Path.of("times.csv"),csv);
            if(mismatches!=0)throw new AssertionError("Exact pixel comparisons failed, differing bytes across comparisons="+mismatches);
        } finally {glfwDestroyWindow(window);glfwTerminate();}
    }
}
