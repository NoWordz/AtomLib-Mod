package com.atom.example.verification;

import com.atom.lib.*;
import com.atom.lib.controls.*;
import com.atom.lib.design.atomdefault.*;
import com.atom.lib.geometry.*;
import com.atom.lib.layout.*;
import com.atom.lib.motion.*;
import io.github.humbleui.skija.Surface;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs against the published platform coordinate, without Minecraft or a project dependency. */
public final class SessionConsumerProbe {
    public static void main(String[] args){
        try(var runtime=AtomLibRuntime.open("independent-consumer");var a=AtomDefault.createSession(runtime);var b=AtomDefault.createSession(runtime)){
            a.selectTheme("dusk");b.selectTheme("minimal");a.selectMotion("off");
            var time=new FrameTime(1,0,0);var viewport=new Viewport(240,160,1);
            try(var af=a.beginFrame(time,viewport);var bf=b.beginFrame(time,viewport)){
                if(af.theme().controls().panelBackgroundColor()==bf.theme().controls().panelBackgroundColor())throw new AssertionError("Host theme collision");
                if(af.motion().enabled()||!bf.motion().enabled())throw new AssertionError("Host motion collision");
            }
            try(var preview=a.preview()){preview.selectTheme("raven");if(!a.themeId().equals("dusk"))throw new AssertionError("Preview leaked");}
            var draft=new TextEditModel("A👩‍💻é",false);draft.select(draft.text().length(),draft.text().length());draft.backspace();draft.backspace();if(!draft.text().equals("A"))throw new AssertionError("Split grapheme");
            a.close();if(runtime.isClosed()||b.isClosed())throw new AssertionError("Closing one view closed its host");
            try(var frame=b.beginFrame(new FrameTime(2,1,0),viewport)){if(!frame.theme().palette().id().equals("minimal"))throw new AssertionError("Sibling changed");}
            float width = verifyMotionComposition();
            if (List.of(args).contains("--with-yoga")) verifyModalRemoval(b, viewport, width);
        }
        System.out.println("Session consumer passed");
    }

    private static float verifyMotionComposition() {
        var time = new FrameTime(3, 10_000_000, 0);
        var timeline = MotionTimeline.<String>builder().label("enter", 0).at("width", "enter", 0, .2, 120, 180).build();
        var player = timeline.player();
        player.seek(.1, time);
        var group = new MotionGroup<>(Map.of("width", MotionGroup.Track.tween(120)));
        group.target(player.sample(time, true), time, MotionSpec.OFF);

        float width = group.sample(time, MotionSpec.OFF).get("width");
        var node = LayoutNode.leaf("root", LayoutStyle.row(), null, 0);
        var changed = new LayoutTree(node).withStyles(Map.of(node.id(),
                node.style().size(Length.points(width), Length.auto())));
        if (changed.root().style().width().value() != 150) throw new AssertionError("Animated width did not reach the tree");
        return width;
    }

    private static void verifyModalRemoval(AppearanceSession ui, Viewport viewport, float width) {
        var dialog = new ModalDialog(new NodeId("drawer"), ui.context(), new ModalOptions("Options", width, 4, true, null));
        var removed = new AtomicInteger();
        var input = ui.input();
        input.openReversible(dialog, ModalPlacement.RIGHT, ignored -> removed.incrementAndGet());
        input.closeModal(ModalCloseReason.CANCELLED);
        if (!input.reopenModal(dialog) || removed.get() != 0) throw new AssertionError("Premature modal removal");

        var base = PresentationFrame.hosted(1, new NodeId("root"), viewport.bounds());
        input.closeModal(ModalCloseReason.COMPLETED);
        var exit = new FrameTime(4, 30_000_000, .02);
        try (var surface = Surface.makeRasterN32Premul((int) viewport.width(), (int) viewport.height())) {
            var modal = input.modalFrame(viewport, exit, false);
            input.paint(surface.getCanvas(), PresentationFrame.compose(List.of(base, modal)), viewport, exit, false);
        }
        if (removed.get() != 1 || input.modalFrame(viewport) != null) throw new AssertionError("Modal removal missing");
    }
}
