// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.controls;

import com.atom.lib.controls.internal.ControlSlots;
import com.atom.lib.design.*;
import com.atom.lib.design.material.SurfaceStyle;
import com.atom.lib.geometry.Rect;
import com.atom.lib.layout.*;
import com.atom.lib.motion.FrameTime;
import com.atom.lib.text.TextRequest;
import com.atom.lib.text.TextService;
import io.github.humbleui.skija.Canvas;
import java.util.*;

/** Window-local state. The control retains its normal input, cancellation and focus transactions. */
final class FamilyBinding {
    private final AppearanceSession session;
    private final String family, role;
    enum Kind { ACTION, TOGGLE, SLIDER, SEGMENT }
    private final Kind kind;
    final SegmentedChoice choice;
    private final Channel hover = new Channel(false), press = new Channel(false);
    private final Channel travel, tint;
    private TextRequest measuredTitle, measuredBody, measuredValue;
    private ControlFamily lastStyle;
    private int lastColor;

    FamilyBinding(AppearanceSession session, String family, String role, Kind kind, boolean checked) {
        this(session, family, role, kind, checked, null);
    }

    FamilyBinding(AppearanceSession session, String family, String role, SegmentedChoice choice) {
        this(session, family, role, Kind.SEGMENT, false, Objects.requireNonNull(choice));
    }

    private FamilyBinding(AppearanceSession session, String family, String role, Kind kind,
                          boolean checked, SegmentedChoice choice) {
        this.session = session;
        this.family = Objects.requireNonNull(family);
        this.role = Objects.requireNonNull(role);
        this.kind = kind;
        this.choice = choice;
        travel = new Channel(checked);
        tint = new Channel(checked);
    }
    boolean belongsTo(UiSession owner) { return session.input() == owner; }
    private DesignSystem system() { return session.frameDesign(); }
    private ControlFamily.Switch switchStyle() { return system().family(family).toggle(role); }
    private ControlFamily.Slider sliderStyle() { return system().family(family).slider(role); }
    ControlFamily.Segments segments() { return system().family(family).segments(role); }
    private ControlFamily style() {
        return switch (kind) {
            case ACTION -> system().family(family).action(role);
            case TOGGLE -> switchStyle().row();
            case SLIDER -> sliderStyle().row();
            case SEGMENT -> segments().option();
        };
    }
    private TextService text() { return session.context().text(); }
    private static NodeId slot(NodeId id, String role) { return ControlSlots.slot(id,role); }

    // A new control can reuse a previous node ID. Compare the actual request, not its hash or a counter.
    private record LabelMeasure(TextService service, TextRequest request) implements LeafMeasure.ByValue {
        @Override public MeasuredSize measure(Constraints constraints) {
            return service.layout(request,constraints).size();
        }
    }
    private void updateMeasures(String label, String body, ControlFamily s) {
        int color = system().color(s.foreground());
        if (s.equals(lastStyle) && lastColor==color && measuredTitle.text().equals(label)
                && (measuredBody==null ? body.isEmpty() : measuredBody.text().equals(body))) return;
        var titleRequest = new TextRequest(label, s.font(), s.fontSize(), color, 1, true);
        var bodyRequest = body.isEmpty() ? null : new TextRequest(body, s.font(), s.fontSize()*.875f, color);
        measuredTitle = titleRequest;
        measuredBody = bodyRequest;
        measuredValue = null;
        lastStyle=s;
        lastColor=color;
    }

    private void sliderMeasures(SliderModel model, String value, ControlFamily row) {
        updateMeasures(model.label(), model.description(), row);
        if (measuredValue == null || !measuredValue.text().equals(value))
            measuredValue = new TextRequest(value, row.font(), row.fontSize(), lastColor, 1, true);
    }

    private LayoutNode label(NodeId id, TextRequest request, LayoutStyle layout) {
        if (request == null || request.text().isEmpty())
            return LayoutNode.leaf(id.value(),layout.size(Length.points(0),Length.points(0)),null,0);
        var service = text();
        return LayoutNode.leaf(id.value(),layout,new LabelMeasure(service,request),service.fontGeneration());
    }

    LayoutNode node(NodeId id, LayoutStyle outer, String title, String body, float iconSize) {
        var s = style();
        updateMeasures(title, body, s);
        var row = outer.direction(LayoutStyle.Direction.ROW).spacing(0,s.gap()).padding(s.padding())
                .limits(outer.minWidth(), Math.max(outer.minHeight(),s.minHeight()),outer.maxWidth(),outer.maxHeight())
                .align(LayoutStyle.Align.CENTER).justify(LayoutStyle.Justify.CENTER);
        var children = new ArrayList<LayoutNode>();
        if (kind == Kind.TOGGLE) {
            var sw = switchStyle();
            var labels = List.of(label(slot(id,"title"),measuredTitle,LayoutStyle.column()),
                    label(slot(id,"body"),measuredBody,LayoutStyle.column()));
            children.add(new LayoutNode(slot(id,"labels"),LayoutStyle.column().flex(1,1,Length.points(0)),labels,null,0));
            children.add(fixed(slot(id,"switch"),sw.width(),sw.height()));
        } else {
            if (iconSize > 0) children.add(fixed(slot(id,"icon"),iconSize,iconSize));
            children.add(label(slot(id,"text"),measuredTitle,LayoutStyle.column()));
        }
        return new LayoutNode(id,row,children,null,0);
    }

    LayoutNode sliderNode(NodeId id, LayoutStyle outer, SliderModel model, String value) {
        var slider = sliderStyle();
        var s = slider.row();
        sliderMeasures(model, value, s);
        var column = outer.direction(LayoutStyle.Direction.COLUMN).spacing(0, s.gap()).padding(s.padding())
                .limits(outer.minWidth(), Math.max(outer.minHeight(), s.minHeight()), outer.maxWidth(), outer.maxHeight())
                .align(LayoutStyle.Align.STRETCH).justify(LayoutStyle.Justify.CENTER);
        var labels = new LayoutNode(slot(id,"labels"), LayoutStyle.column().flex(1,1,Length.points(0)),
                List.of(label(slot(id,"title"), measuredTitle, LayoutStyle.column()),
                        label(slot(id,"body"), measuredBody, LayoutStyle.column())), null, 0);
        var header = new LayoutNode(slot(id,"header"), LayoutStyle.row().spacing(0,s.gap()).align(LayoutStyle.Align.CENTER),
                List.of(labels, label(slot(id,"value"), measuredValue, LayoutStyle.column())), null, 0);
        // Slider.press and drag use the same content rectangle for center-to-center travel.
        float d = slider.thumbDiameter(), vertical = (d - slider.trackHeight()) / 2;
        var track = LayoutStyle.column().size(Length.auto(), Length.points(d)).flex(0,0,Length.auto())
                .padding(new Edges(vertical,d/2,vertical,d/2));
        return new LayoutNode(id, column, List.of(header, LayoutNode.leaf(slot(id,"track").value(),track,null,0)), null, 0);
    }

    private static LayoutNode fixed(NodeId id, float width, float height) {
        return LayoutNode.leaf(id.value(),LayoutStyle.column().size(Length.points(width),Length.points(height))
                .flex(0,0,Length.auto()),null,0);
    }

    private static final class Channel {
        float start, value;
        boolean target;
        long since;
        Channel(boolean initial) { target=initial; start=value=initial?1:0; }
        float sample(boolean next, MotionFamily.Timing timing, long now, boolean enabled) {
            if (!enabled) {
                target=next;
                return start=value=next?1:0;
            }
            if (start != (target?1:0)) {
                double t = Math.min(1,Math.max(0,((double)now-since)/(timing.seconds()*1e9)));
                if (t == 1) start=value=target?1:0;
                else value=(float)(start+((target?1:0)-start)*timing.curve().at(t));
            }
            if (next != target) {
                start=value;
                since=now;
                target=next;
            }
            return bounded(value);
        }
    }
    private static float bounded(float value) { return Math.max(0,Math.min(1,value)); }
    void advance(Control control, FrameTime time, boolean enabled) {
        var m=system().motion(style().motion());
        long now=time.nowNanos();
        control.hover=hover.sample(control.hovered,m.hover(),now,enabled);
        control.press=press.sample(control.pressed,m.press(),now,enabled);
        boolean target=control.positionTarget()!=0;
        control.position=travel.sample(target,m.travel(),now,enabled);
        tint.sample(target,m.tint(),now,enabled);
    }

    private static int alpha(int color, float weight) {
        return (color & 0xffffff) | (Math.round((color>>>24)*bounded(weight))<<24);
    }
    private static int mix(int a,int b,float t) {
        int color=0;
        for (int i=0;i<32;i+=8) {
            int from=(a>>>i)&255, to=(b>>>i)&255;
            color|=Math.round(from+(to-from)*t)<<i;
        }
        return color;
    }
    private void drawText(Canvas c, PresentationFrame f, NodeId id, TextRequest request) {
        if (request==null || request.text().isEmpty()) return;
        var box=f.box(id);
        var r=box.content();
        var clip=r.intersect(box.clip());
        if (clip.width()==0 || clip.height()==0) return;
        int saved=c.save();
        try {
            c.clipRect(io.github.humbleui.types.Rect.makeXYWH(clip.x(),clip.y(),clip.width(),clip.height()));
            var constraints=new Constraints(Constraints.Axis.atMost(r.width()),Constraints.Axis.undefined());
            text().draw(c,text().layout(request,constraints),r.x(),r.y());
        } finally { c.restoreToCount(saved); }
    }

    private void paintBase(Canvas c, Rect r, Control control, ControlVisual visual, ControlFamily s, boolean selected) {
        var system = system();
        var surface = system.surface(selected ? s.selectedSurface() : s.surface());
        int accent = system.color(s.accent());
        if (!control.available()) c.saveLayerAlpha(null,115);
        surface.paint(c,r);
        if (visual.hover()>0 || visual.press()>0) {
            int wash = alpha(accent,.09f*visual.hover()+.16f*visual.press());
            surface.clip(c,r,canvas -> canvas.drawColor(wash));
        }
        if (visual.focused()) new SurfaceStyle(new SurfaceStyle.Solid(0),surface.corners(),
                new SurfaceStyle.Border(1.5f,accent), List.of()).paint(c,r);
        // A fixed rail or icon may not shrink with a narrow Yoga parent.
        c.clipRect(io.github.humbleui.types.Rect.makeXYWH(r.x(),r.y(),r.width(),r.height()));
    }

    void paintSlider(Canvas c, PresentationFrame frame, Slider control, ControlVisual visual,
                     SliderModel model, String value) {
        var system = system();
        var slider = sliderStyle();
        var id = control.id();
        sliderMeasures(model, value, slider.row());
        int saved = c.save();
        try {
            paintBase(c, frame.box(id).border(), control, visual, slider.row(), false);
            drawText(c,frame,slot(id,"title"),measuredTitle);
            drawText(c,frame,slot(id,"body"),measuredBody);
            drawText(c,frame,slot(id,"value"),measuredValue);
            var track = frame.box(slot(id,"track"));
            var rail = track.content();
            if (rail.width() <= 0) return;
            float d = track.border().height();
            float fraction = bounded((control.previewValue()-model.min()) / (model.max()-model.min()));
            float length = fraction * rail.width();
            SurfaceStyle.solid(system.color(slider.track()), rail.height()/2).paint(c,rail);
            SurfaceStyle.solid(system.color(slider.row().accent()), rail.height()/2)
                    .paint(c,new Rect(rail.x(),rail.y(),length,rail.height()));
            SurfaceStyle.solid(system.color(slider.thumb()), d/2)
                    .paint(c,new Rect(rail.x()+length-d/2,track.border().y(),d,d));
        } finally { c.restoreToCount(saved); }
    }

    void paint(Canvas c, PresentationFrame frame, Control control, ControlVisual visual, boolean selected,
               String title, String body, ControlIcon icon) {
        var system=system();
        var s=style();
        updateMeasures(title,body,s);
        var id=control.id();
        var r=frame.box(id).border();
        int saved=c.save();
        try {
            paintBase(c, r, control, visual, s, selected);
            if (kind == Kind.TOGGLE) {
                drawText(c,frame,slot(id,"title"),measuredTitle);
                drawText(c,frame,slot(id,"body"),measuredBody);
                var sw=switchStyle();
                var rail=frame.box(slot(id,"switch")).border();
                int fill=mix(system.color(sw.trackOff()),system.color(sw.trackOn()),bounded(tint.value));
                SurfaceStyle.solid(fill,sw.height()/2).paint(c,rail);
                float d=sw.thumbDiameter(), pad=(rail.height()-d)/2;
                var thumb=new Rect(rail.x()+pad+(rail.width()-rail.height())*visual.position(),rail.y()+pad,d,d);
                SurfaceStyle.solid(system.color(sw.thumb()),d/2).paint(c,thumb);
            } else {
                drawText(c,frame,slot(id,"text"),measuredTitle);
                if (icon!=null) {
                    var box=frame.box(slot(id,"icon"));
                    var clip=box.content().intersect(box.clip());
                    c.clipRect(io.github.humbleui.types.Rect.makeXYWH(clip.x(),clip.y(),clip.width(),clip.height()));
                    icon.paint(c,box.content(),1);
                }
            }
        } finally { c.restoreToCount(saved); }
    }
}
