// SPDX-License-Identifier: Apache-2.0
package com.atom.example.a.fabric;

import com.atom.example.a.ControlsRecipe;
import com.atom.example.a.FamilyRecipe;
import com.atom.lib.design.HostDesign;
import com.atom.lib.AtomLibRuntime;
import com.atom.lib.NativePreparation;
import com.atom.lib.controls.TextField;
import com.atom.lib.controls.TextFieldEvents;
import com.atom.lib.design.atomdefault.AtomDefault;
import com.atom.lib.geometry.Rect;
import com.atom.lib.layout.*;
import com.atom.lib.layout.internal.YogaLayoutEngine;
import java.util.List;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;

public final class ExampleClient implements ClientModInitializer {
    @Override public void onInitializeClient() { }

    /** Share host between this mod's screens. The native session stays owned by the screen. */
    public static ControlsRecipe familyScreen(HostDesign host) {
        if (NativePreparation.status().state() != NativePreparation.State.AVAILABLE)
            throw new IllegalStateException(NativePreparation.status().detail());
        var runtime = AtomLibRuntime.open("atomlib_example_a");
        try {
            var page = new FamilyRecipe(runtime,host);
            runtime.own(page);
            return new ControlsRecipe(page.input(),page::paint,runtime::close);
        } catch (RuntimeException | Error failure) {
            try (runtime) { throw failure; }
        }
    }

    /** Call client.setScreen(ExampleClient.screen()) on the render thread once natives are available. */
    public static ControlsRecipe screen() {
        if (NativePreparation.status().state() != NativePreparation.State.AVAILABLE)
            throw new IllegalStateException(NativePreparation.status().detail());
        var runtime = AtomLibRuntime.open("atomlib_example_a");
        try {
            var page = AtomDefault.createSession(runtime);
            runtime.own(page);
            var yoga = new YogaLayoutEngine();
            runtime.own(yoga);
            var field = new TextField(new NodeId("name"),page.context(),"AtomLib",new TextFieldEvents() {});
            page.input().setControls(List.of(field));
            var tree = new LayoutTree(new LayoutNode(new NodeId("page"), LayoutStyle.column()
                    .size(Length.percent(100),Length.auto()).padding(16),
                    List.of(field.node(LayoutStyle.column())),null,0));
            return new ControlsRecipe(page.input(), (canvas,viewport,time) -> {
                try (var frame = page.beginFrame(time,viewport)) {
                    frame.panel(canvas,new Rect(0,0,viewport.width(),viewport.height()),12,() -> false);
                    var layout = yoga.layout(tree,viewport);
                    frame.paint(canvas,PresentationFrame.create(tree,layout,viewport,Map.of(),new PresentationFrame.Offset(0,0)));
                }
            }, runtime::close);
        } catch (RuntimeException | Error failure) {
            try (runtime) { throw failure; }
        }
    }
}
