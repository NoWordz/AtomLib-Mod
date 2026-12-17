// SPDX-License-Identifier: Apache-2.0
package com.atom.example.a;

import com.atom.lib.RuntimeHandle;
import com.atom.lib.controls.*;
import com.atom.lib.design.*;
import com.atom.lib.design.atomchat.AtomChatFonts;
import com.atom.lib.design.atomdefault.AtomDefault;
import com.atom.lib.design.material.SurfaceStyle;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.*;
import com.atom.lib.layout.internal.YogaLayoutEngine;
import com.atom.lib.motion.FrameTime;
import io.github.humbleui.skija.Canvas;
import java.util.List;
import java.util.Map;

/** Each mod creates a HostDesign. Windows share it only when the mod explicitly passes it in. */
public final class FamilyRecipe implements AutoCloseable {
    private final AppearanceSession window;
    private final YogaLayoutEngine layout;
    private final Toggle notifications;

    public static DesignSystem theme(boolean dark) {
        int accent=dark?0xffa1d6ff:0xff527843;
        int ink=dark?0xfff5f7ff:0xff243e32;
        int page=dark?0xff1e293b:0xfff6f3e8;
        int card=dark?0xff34445d:0xfffffdf5;
        var row=new ControlFamily("row","row","text","accent",AtomChatFonts.BODY,15,54,
                Edges.uniform(12),10,"fast");
        var chrome=new SurfaceStyle(new SurfaceStyle.Solid(card),SurfaceStyle.Corners.all(9),
                new SurfaceStyle.Border(1,dark?0xff5a7194:0xffbfb49a),
                List.of(new SurfaceStyle.Shadow(0,2,5,0,0x29413820,false)));
        var layout=new ResponsiveLayout(LayoutStyle.column().spacing(22,14))
                .when(new ResponsiveLayout.Rule(360,Float.POSITIVE_INFINITY,null,Edges.uniform(10),null))
                .when(new ResponsiveLayout.Rule(Float.POSITIVE_INFINITY,220,null,null,6f));
        var panel=new UiFamily("page",layout,Map.of("theme",row),
                Map.of("notices",new ControlFamily.Switch(row,38,22,16,"rail","accent","thumb")));
        return new DesignSystem(Map.of("text",ink,"accent",accent,"rail",0xffaaacb1,"thumb",0xffffffff),
                Map.of("page",SurfaceStyle.solid(page,0),"row",chrome),
                Map.of("fast",MotionFamily.standard()),Map.of("settings",panel));
    }

    public FamilyRecipe(RuntimeHandle runtime, HostDesign host) {
        window=AtomDefault.createSession(runtime);
        try {
            window.design(host);
            var action=window.action("settings","theme",new NodeId("theme"),
                    new ActionModel("切换主题 / Theme",true,ActionModel.Role.NORMAL),()->{
                        boolean dark=host.snapshot().system().color("text")==0xfff5f7ff;
                        host.publish(theme(!dark));
                    });
            notifications=window.toggle("settings","notices",new NodeId("notices"),model(false),this::change);
            window.input().setControls(List.of(action,notifications));
            layout=new YogaLayoutEngine();
        } catch (RuntimeException | Error failure) {
            try (window) { throw failure; }
        }
    }
    private static ToggleModel model(boolean value){return new ToggleModel("消息通知 / Notifications","",value,true);}
    private void change(boolean value){ notifications.update(model(value)); }
    public UiSession input(){return window.input();}
    public PresentationFrame paint(Canvas canvas, Viewport viewport, FrameTime time){
        try(var frame=window.beginFrame(time,viewport)){
            return frame.render(canvas,"settings",new NodeId("root"),layout);
        }
    }
    @Override public void close(){try(window;layout){}}
}
