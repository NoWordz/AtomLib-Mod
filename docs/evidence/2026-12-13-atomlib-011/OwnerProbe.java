import com.atom.lib.AtomLibRuntime;
import com.atom.lib.client.render.*;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.*;
import org.lwjgl.opengl.GL;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

// Uses the same low-level bridge as the Fabric entry point, without loading Minecraft.
public class OwnerProbe {
    static void verify(FramebufferTarget t,int rgba) {
        var bytes=BlurProbe.read(t);
        for(int i=0;i<bytes.capacity();i+=4)if(bytes.getInt(i)!=rgba)throw new AssertionError(i);
    }
    static void test(boolean offFirst) {
        var main=BlurProbe.target(128,64,1);
        var off=BlurProbe.target(60,42,2);
        var first=offFirst?off:main;
        var second=offFirst?main:off;
        try(var rt=AtomLibRuntime.open("first"); var rt2=AtomLibRuntime.open("second");
            var a=new SkijaRenderBridge(rt); var b=new SkijaRenderBridge(rt2)) {
            a.drawFrame(first,(c,f)->c.clear(0xffff0000));
            try {
                b.drawFrame(second,(c,f)->c.clear(0xff000000));
                throw new AssertionError("accepted a second owner");
            } catch(IllegalStateException e) {
                if(!"This GL context already has an AtomLib bridge".equals(e.getMessage()))throw e;
                System.out.println("offFirst="+offFirst+" conflict="+e.getMessage());
            }
            verify(first,0xff0000ff);
            for(int i=0;i<8;i++) {
                a.drawFrame(main,(c,f)->c.clear(0xff00ff00));
                a.drawFrame(off,(c,f)->c.clear(0xff0000ff));
                verify(main,0x00ff00ff);verify(off,0x0000ffff);
            }
            a.drawFrame(main,(c,f)->{
                try(var backend=BackendRenderTarget.makeGL(60,42,0,0,off.framebuffer(),GL_RGBA8);
                    var surface=Surface.wrapBackendRenderTarget(f.context(),backend,SurfaceOrigin.BOTTOM_LEFT,
                         ColorType.RGBA_8888,ColorSpace.getSRGB())) {
                    surface.getCanvas().clear(0xffffff00);
                    f.context().flushAndSubmit(surface);
                }
            });
            verify(main,0x00ff00ff);verify(off,0xffff00ff);
            a.close();
            b.drawFrame(second,(c,f)->c.clear(0xff00ffff));
            verify(second,0x00ffffff);
            BlurProbe.check();
            System.out.println("PASS shared alternating + wrapped offscreen + reacquire");
        } finally {
            for(var t:java.util.List.of(main,off)){glDeleteFramebuffers(t.framebuffer());glDeleteTextures(t.colorTexture());}
        }
        BlurProbe.check();
    }
    public static void main(String[] args) {
        if(!System.getProperty("os.name").startsWith("Windows"))throw new UnsupportedOperationException();
        System.out.println("useMinecraftGl="+System.getProperty("atomlib.skija.useMinecraftGl","default"));
        ClientNatives.start(java.nio.file.Path.of("."),()->true,p->{throw new AssertionError();},()->{throw new AssertionError();});
        if(!glfwInit())throw new AssertionError();
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,3);glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
        long window=glfwCreateWindow(64,64,"owner",0,0);
        if(window==0)throw new AssertionError();
        try {
            glfwMakeContextCurrent(window);GL.createCapabilities();
            test(false);test(true);
        } finally {glfwDestroyWindow(window);glfwTerminate();}
    }
}
