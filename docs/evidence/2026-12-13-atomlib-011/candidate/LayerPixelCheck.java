package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.*;
import java.util.function.Consumer;

// An actual Vulkan queue and 16x16 backend target supplied by the headless harness.
// The adapter replaces only the game scheduler. Every GpuLayer call runs in the installation JAR.
public final class LayerPixelCheck {
    public static void verify(DirectContext context, Surface destination, Bitmap output) {
        var device=new VulkanLayerDevice(){
            public void checkLayerDevice(){if(context.isClosed())throw new AssertionError();}
            public void beforeHostWork(){checkLayerDevice();}
            public DirectContext layerContext(){return context;}
            public Surface allocateLayerSurface(int w,int h){
                return Surface.makeRenderTarget(context,false,new ImageInfo(w,h,ColorType.RGBA_8888,ColorAlphaType.PREMUL),
                    1,SurfaceOrigin.TOP_LEFT,null);
            }
            public void paintLayer(Surface surface,Consumer<Canvas> painter){
                SkijaRenderBridge.enterDevicePass();
                try { surface.getCanvas().clear(0);painter.accept(surface.getCanvas()); }
                finally {SkijaRenderBridge.exitDevicePass();}
                context.flush(surface);
                if(!context.submit(false))throw new AssertionError("failed Vulkan submit");
            }
        };
        try(var rt=AtomLibRuntime.open("headless-vk");var bridge=new SkijaRenderBridge(rt);
            var h=bridge.openHost("sample",16*16*4,()->RenderCapabilities.GUI_VULKAN,null,()->device);
            var layer=h.createLayer("card",8,9)) {
            int[] paints={0};
            for(int i=0;i<100;i++){
                int version=i/25;
                int color=0xff4787a0+version;
                int background=0xff122100+i;
                int x=i%8;
                var update=layer.update(version,c->{paints[0]++;c.clear(color);});
                if(update.status()!=(i%25==0?LayerUpdate.Status.REDRAWN:LayerUpdate.Status.REUSED))
                    throw new AssertionError(update);
                if(!layer.isReady(version))throw new AssertionError();
                var f=new BorrowedFrame(context,null,destination,()->!context.isClosed());
                f.setDestination(0,false);
                SkijaRenderBridge.enterDevicePass();
                try {
                    destination.getCanvas().clear(background);
                    layer.drawInto(f,x,2,1);
                } finally {f.invalidate();SkijaRenderBridge.exitDevicePass();}
                context.flushAndSubmit(true);
                if(!destination.readPixels(output,0,0))throw new AssertionError("readback");
                for(int row=0;row<16;row++)for(int col=0;col<16;col++) {
                    int expected=(col>=x&&col<x+8&&row>=2&&row<11)?color:background;
                    if(output.getColor(col,row)!=expected)throw new AssertionError("pixel "+i+" "+col+" "+row);
                }
            }
            if(paints[0]!=4)throw new AssertionError(paints[0]);
            System.out.println("PASS Vulkan GpuLayer 4 redraws 96 hits 25600 ARGB pixels");
        }
    }
}
