// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.controls;

import com.atom.lib.design.*;
import com.atom.lib.design.atomchat.AtomChatFonts;
import com.atom.lib.design.material.SurfaceStyle;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.input.*;
import com.atom.lib.layout.*;
import com.atom.lib.motion.*;
import io.github.humbleui.skija.Surface;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FamilySessionTest {
    static final NodeId ROOT=new NodeId("page"), ACTION=new NodeId("save"), SWITCH=new NodeId("sync");
    static final Viewport VIEW=new Viewport(240,160,1);
    static DesignSystem design(int accent, float pad) {
        var row=new ControlFamily("plain","selected","ink","focus",AtomChatFonts.BODY,14,42,
                Edges.uniform(5),6,"feedback");
        var sw=new ControlFamily.Switch(row,38,22,16,"off","focus","ink");
        var layout=new ResponsiveLayout(LayoutStyle.column().spacing(pad,8))
                .when(new ResponsiveLayout.Rule(260,Float.POSITIVE_INFINITY,null,null,5f))
                .when(new ResponsiveLayout.Rule(Float.POSITIVE_INFINITY,170,null,new Edges(9,pad,9,pad),null));
        return new DesignSystem(Map.of("ink",0xff101922,"off",0xffd5cebf,"focus",accent),
                Map.of("paper",SurfaceStyle.solid(0xffeeeeee,0),"plain",SurfaceStyle.solid(accent,4),
                        "selected",SurfaceStyle.solid(0xff888888,4)), Map.of("feedback",MotionFamily.standard()),
                Map.of("prefs",new UiFamily("paper",layout,Map.of("confirm",row),Map.of("sync",sw))));
    }
    static FrameTime clock(long ms){return new FrameTime(ms,ms*1000000L,.016);}
    static void setup(AppearanceSession ui, HostDesign design, int[] actions) {
        ui.design(design);
        var button=ui.action("prefs","confirm",ACTION,new ActionModel("确认",true,ActionModel.Role.NORMAL),()->actions[0]++);
        var toggle=ui.toggle("prefs","sync",SWITCH,new ToggleModel("Sync","",false,true),v->actions[1]++);
        ui.input().setControls(List.of(button,toggle));
    }
    private record Result(byte[] pixels, PresentationFrame geometry) {}
    private Result draw(AppearanceSession ui,ControlFixture f,long ms) {
        try(var frame=ui.beginFrame(clock(ms),VIEW);var surface=Surface.makeRasterN32Premul(240,160)){
            var geometry=frame.render(surface.getCanvas(),"prefs",ROOT,f.engine);
            try(var img=surface.makeImageSnapshot();var png=img.encodeToData()){return new Result(png.getBytes(),geometry);}
        }
    }
    @Test void sameNamesSeparateOwnersAndExplicitSharing() {
        try(var f=new ControlFixture();var a=new AppearanceSession(f.text);var b=new AppearanceSession(f.text);
            var sibling=new AppearanceSession(f.text)) {
            var one=new HostDesign(design(0xff556677,10));var other=new HostDesign(design(0xffa7c4bb,20));
            setup(a,one,new int[2]);setup(b,other,new int[2]);setup(sibling,one,new int[2]);
            var first=draw(a,f,1);var second=draw(b,f,1);
            assertFalse(Arrays.equals(first.pixels,second.pixels));
            assertArrayEquals(first.pixels,draw(sibling,f,1).pixels);
            assertEquals(10,first.geometry.box(ACTION).border().x());
            assertEquals(20,second.geometry.box(ACTION).border().x());
            assertEquals(9,first.geometry.box(ACTION).border().y());
            assertEquals(5,first.geometry.box(SWITCH).border().y()-first.geometry.box(ACTION).border().bottom());
            try(var preview=a.preview()){
                one.publish(design(0xffeedd11,12));
                assertArrayEquals(first.pixels,draw(a,f,1).pixels);
                assertArrayEquals(second.pixels,draw(b,f,2).pixels);
                var next=draw(a,f,2);
                assertFalse(Arrays.equals(first.pixels,next.pixels));
                assertArrayEquals(next.pixels,draw(sibling,f,2).pixels);
                try(var sample=preview.beginFrame(clock(3),VIEW)){
                    assertEquals(0xff556677,sample.design().system().color("focus"));
                }
            }
            var action=a.input().controls().get(0);
            a.input().setControls(List.of());
            assertThrows(IllegalArgumentException.class,()->b.input().setControls(List.of(action)));
            a.close();
            assertArrayEquals(second.pixels,draw(b,f,3).pixels);
            assertEquals(12,draw(sibling,f,3).geometry.box(ACTION).border().x());
        }
    }
    @Test void inputAndPaintingShareTheResolvedGeometry() {
        try(var f=new ControlFixture();var ui=new AppearanceSession(f.text)) {
            int[] events=new int[2];var host=new HostDesign(design(0xff779567,12));setup(ui,host,events);
            draw(ui,f,0);
            click(ui,15,25);
            assertArrayEquals(new int[]{1,0},events);
            host.publish(design(0xff779567,30));draw(ui,f,1);
            click(ui,15,25);click(ui,50,75);
            assertArrayEquals(new int[]{1,1},events);
            ui.input().key(new KeyEvent(KeyEvent.Key.SPACE,true,false,false,false));
            ui.input().key(new KeyEvent(KeyEvent.Key.SPACE,false,false,false,false));
            assertArrayEquals(new int[]{1,2},events);
            var toggle=(Toggle)ui.input().controls().get(1);
            toggle.update(new ToggleModel("Sync","",true,true));
            draw(ui,f,10);draw(ui,f,30);
            assertEquals(5.21507,toggle.observation().position()*16,.001);
            toggle.update(new ToggleModel("Sync","",false,true));
            draw(ui,f,35);
            assertTrue(toggle.observation().position()>0);
            ui.selectMotion("off");draw(ui,f,36);
            assertEquals(0,toggle.observation().position());
        }
    }
    static void click(AppearanceSession ui,float x,float y){
        ui.input().pointer(new PointerEvent(PointerEvent.Type.PRESS,x,y,0));
        ui.input().pointer(new PointerEvent(PointerEvent.Type.RELEASE,x,y,0));
    }
    @Test void invalidDefinitionCannotPartiallyReplaceActiveValues() {
        var current=design(0xff334455,7);
        var host=new HostDesign(current);
        var colors=new HashMap<>(current.colors());
        var next=new DesignSystem(colors,current.surfaces(),current.motions(),current.families());
        colors.clear();
        assertEquals(0xff334455,next.color("focus"));
        assertThrows(IllegalArgumentException.class,()->host.publish(
                new DesignSystem(colors,current.surfaces(),current.motions(),current.families())));
        host.publish(next);
        assertSame(current,host.snapshot().system());
        assertEquals(1,host.snapshot().revision());
        assertThrows(UnsupportedOperationException.class,()->current.family("prefs").actions().clear());
        assertThrows(IllegalArgumentException.class,()->current.family("prefs").toggle("confirm"));
    }

    @Test void replacementWithSameIdMeasuresNewLabelEvenIfControlIsRecreated() {
        try(var f=new ControlFixture();var ui=new AppearanceSession(f.text)){
            var design=new HostDesign(design(0xff446688,10));
            setup(ui,design,new int[2]);
            var text=new NodeId("save/text");
            float width=draw(ui,f,1).geometry.box(text).border().width();
            var replacement=ui.action("prefs","confirm",ACTION,
                    new ActionModel("Wider action label",true,ActionModel.Role.NORMAL),()->{});
            ui.input().setControls(List.of(replacement,ui.input().controls().get(1)));
            assertTrue(draw(ui,f,2).geometry.box(text).border().width()>width);
        }
    }
    @Test void modalUsesParentScopeOnlyAndPreservesActivation() {
        try(var f=new ControlFixture();var ui=new AppearanceSession(f.text);var other=new AppearanceSession(f.text);
            var surface=Surface.makeRasterN32Premul(480,320)){
            var d=new HostDesign(design(0xff446688,10));
            ui.design(d);other.design(d);
            int[] clicks={0};
            var ok=ui.action("prefs","confirm",ACTION,new ActionModel("OK",true,ActionModel.Role.NORMAL),()->clicks[0]++);
            var dialog=new ModalDialog(new NodeId("dialog"),ui.context(),new ModalOptions("Confirm",300,10,true,ACTION));
            dialog.actions(List.of(ok));
            var vp=new Viewport(480,320,1);
            try(var frame=ui.beginFrame(clock(0),vp)){
                assertThrows(IllegalArgumentException.class,()->other.input().open(dialog,reason->{}));
                ui.input().open(dialog,reason->{});
                frame.render(surface.getCanvas(),"prefs",ROOT,f.engine);
                ui.input().key(new KeyEvent(KeyEvent.Key.ENTER,true,false,false,false));
                ui.input().key(new KeyEvent(KeyEvent.Key.ENTER,false,false,false,false));
                assertEquals(1,clicks[0]);
            }
        }
    }
    @Test void reusedGeometryStillDrawsUpdatedText() {
        try(var f=new ControlFixture();var ui=new AppearanceSession(f.text);var surface=Surface.makeRasterN32Premul(240,160)){
            setup(ui,new HostDesign(design(0xffbbccaa,10)),new int[2]);
            var button=(ActionButton)ui.input().controls().get(0);
            var geometry=draw(ui,f,0).geometry;
            byte[][] images=new byte[2][];
            for(int i=0;i<2;i++){
                if(i==1)button.update(new ActionModel("删除",true,ActionModel.Role.NORMAL));
                try(var frame=ui.beginFrame(clock(i+1),VIEW)){
                    surface.getCanvas().clear(0);
                    frame.paint(surface.getCanvas(),geometry);
                    try(var image=surface.makeImageSnapshot();var data=image.encodeToData()){
                        images[i]=data.getBytes();
                    }
                }
            }
            assertFalse(Arrays.equals(images[0],images[1]));
        }
    }
    @Test void clippedSwitchCannotLeakOutsideItsHitBox() throws Exception {
        try(var f=new ControlFixture();var ui=new AppearanceSession(f.text);
            var surface=Surface.makeRasterN32Premul(240,160)){
            ui.design(new HostDesign(design(0xff334455,10)));
            var toggle=ui.toggle("prefs","sync",SWITCH,new ToggleModel("X","",true,true),v->{});
            ui.input().setControls(List.of(toggle));
            try(var frame=ui.beginFrame(clock(0),VIEW)){
                var narrow=LayoutStyle.column().size(Length.points(18),Length.points(50)).margin(Edges.uniform(12));
                var tree=new LayoutTree(frame.group("prefs",ROOT,List.of(toggle.node(narrow))));
                var shown=PresentationFrame.create(tree,f.engine.layout(tree,VIEW),VIEW,Map.of(),
                        new PresentationFrame.Offset(0,0));
                var bounds=shown.box(SWITCH).border();
                var rail=shown.box(new NodeId("sync/switch")).border();
                assertTrue(rail.width()>bounds.width());
                surface.getCanvas().clear(0);
                frame.paint(surface.getCanvas(),shown);
                try(var img=surface.makeImageSnapshot();var png=img.encodeToData()){
                    var image=javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png.getBytes()));
                    int y=(int)(bounds.y()+bounds.height()/2);
                    assertNotEquals(0,image.getRGB((int)bounds.x()+8,y));
                    for(int x=0;x<image.getWidth();x++)
                        if(!bounds.contains(x,y))assertEquals(0,image.getRGB(x,y),"unexpected ink at "+x);
                }
            }
        }
    }
}
