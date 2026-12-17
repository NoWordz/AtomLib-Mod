package com.atom.lib.layout.internal;

import com.atom.lib.geometry.*;
import com.atom.lib.layout.*;
import org.lwjgl.util.yoga.YGMeasureFunc;
import java.util.*;
import static org.lwjgl.util.yoga.Yoga.*;

/** One view owns one engine. Only the creating thread may access its native tree. */
public final class YogaLayoutEngine implements LayoutEngine {
    public enum Precision { DEVICE_PIXELS,FRACTIONAL }
    public YogaLayoutEngine(){this(Precision.DEVICE_PIXELS);}
    public YogaLayoutEngine(Precision precision){
        this.precision=Objects.requireNonNull(precision);
        YogaNatives.ensure();
        config=YogaNatives.newConfig();
    }
    private final Thread thread=Thread.currentThread();
    private final long config;
    private final Precision precision;
    private final Map<NodeId,Entry> entries=new LinkedHashMap<>();
    private LayoutTree previous;
    private Viewport viewport;
    private LayoutSnapshot snapshot;
    private long revision;
    private boolean closed;
    private boolean layoutInProgress;
    private boolean nativeStateValid;
    private boolean intrinsicHeight;
    private Throwable callbackFailure;

    private final class Entry {
        final long pointer=YGNodeNewWithConfig(config);
        LayoutStyle style;
        LeafMeasure measure;
        long measureRevision;
        List<NodeId> children=List.of();
        float rightMargin = Float.NaN, bottomMargin = Float.NaN;
        YGMeasureFunc callback;

        void setTrailingMargins(float right, float bottom) {
            if (right != rightMargin) {
                YGNodeStyleSetMargin(pointer, YGEdgeRight, right);
                rightMargin = right;
            }
            if (bottom != bottomMargin) {
                YGNodeStyleSetMargin(pointer, YGEdgeBottom, bottom);
                bottomMargin = bottom;
            }
        }
        void setMeasure(LayoutNode node){
            if(sameMeasure(measure,node.measure())&&measureRevision==node.measureRevision()){
                measure=node.measure();return;
            }
            measure=node.measure();measureRevision=node.measureRevision();
            // YGNodeSetMeasureFunc(null) does not dirty the node in Yoga itself.
            // YGNodeMarkDirty asserts a measure func, and only a whole-subtree
            // dirty invalidates Yoga's cached container layouts, so the renamed
            // tree-wide entry point (spelling generated per target, see
            // YogaDirty) stays load-bearing here.
            if(measure==null){YGNodeSetMeasureFunc(pointer,(YGMeasureFunc)null);if(callback!=null){callback.free();callback=null;}YogaDirty.markDirtyAndPropagateToDescendants(pointer);}
            else {
                if(callback==null){
                    callback=YGMeasureFunc.create((p,w,wm,h,hm,out)->{
                        try {
                            var size=measure.measure(new Constraints(axis(w,wm),axis(h,hm)));
                            out.set(axis(w,wm).constrain(size.width()),axis(h,hm).constrain(size.height()));
                        } catch(Throwable failure){if(callbackFailure==null)callbackFailure=failure;out.set(0,0);}
                    });
                    YGNodeSetMeasureFunc(pointer,callback);
                }
                YGNodeMarkDirty(pointer);
            }
        }
        void dispose(){YGNodeSetMeasureFunc(pointer,(YGMeasureFunc)null);YGNodeFree(pointer);if(callback!=null)callback.free();}
    }

    @Override public LayoutSnapshot layout(LayoutTree tree,Viewport nextViewport){
        return layout(tree,nextViewport,false);
    }
    /** Overlay-only measurement: exact viewport width, natural root height constrained by its style.
     * Keeps the same native tree between calls; public layout(tree, viewport) retains its fill behavior. */
    public LayoutSnapshot layoutIntrinsicHeight(LayoutTree tree,Viewport viewport){
        return layout(tree,viewport,true);
    }
    private LayoutSnapshot layout(LayoutTree tree,Viewport nextViewport,boolean naturalHeight){
        checkOpen();Objects.requireNonNull(tree);Objects.requireNonNull(nextViewport);
        if(layoutInProgress)throw new IllegalStateException("Cannot reenter an active Yoga layout");
        if (nativeStateValid && tree == previous && nextViewport.equals(viewport) && intrinsicHeight == naturalHeight) {
            return snapshot;
        }
        for(var node:tree.nodes())if(node.style().wrap()&&node.style().gap()>0)throw new IllegalArgumentException("wrap with gap is not supported by the locked Yoga adapter: "+node.id());
        layoutInProgress=true;
        try{return layoutTransaction(tree,nextViewport,naturalHeight);}
        catch(RuntimeException|Error failure){nativeStateValid=false;throw failure;}
        finally{layoutInProgress=false;}
    }
    private LayoutSnapshot layoutTransaction(LayoutTree tree,Viewport nextViewport,boolean naturalHeight){
        if (nativeStateValid && previous != null && nextViewport.equals(viewport) && intrinsicHeight == naturalHeight
                && sameLayout(previous.root(), tree.root())) {
            for(var node:tree.nodes())entries.get(node.id()).measure=node.measure();
            previous=tree;return snapshot;
        }
        Set<NodeId> replace=new HashSet<>();
        for(var node:tree.nodes()){
            var old=entries.get(node.id());
            // Yoga 1.19 retains measured dimensions when a callback is removed.
            // Recreate only nodes changing between measured/container modes.
            if(old!=null&&(old.measure==null)!=(node.measure()==null))replace.add(node.id());
        }
        // Detach before removing/reparenting so no native parent can retain a freed child.
        for(var pair:entries.entrySet()){
            LayoutNode next;
            try{next=tree.node(pair.getKey());}catch(IllegalArgumentException missing){next=null;}
            var wanted=next==null?List.<NodeId>of():next.children().stream().map(LayoutNode::id).toList();
            if(replace.contains(pair.getKey())||pair.getValue().children.stream().anyMatch(replace::contains)||!pair.getValue().children.equals(wanted)){YGNodeRemoveAllChildren(pair.getValue().pointer);pair.getValue().children=List.of();}
        }
        Set<NodeId> live=new HashSet<>();for(var node:tree.nodes())live.add(node.id());
        var iterator=entries.entrySet().iterator();
        while(iterator.hasNext()){var entry=iterator.next();if(!live.contains(entry.getKey())||replace.contains(entry.getKey())){entry.getValue().dispose();iterator.remove();}}
        for(var node:tree.nodes())entries.computeIfAbsent(node.id(),id->new Entry());
        for(var node:tree.nodes()){
            var entry=entries.get(node.id());entry.setMeasure(node);
            if(!node.style().equals(entry.style)){applyStyle(entry.pointer,node.style());entry.style=node.style();}
        }
        // The root has no parent gap, including after a node becomes the root.
        var root = tree.root();
        var rootMargin = root.style().margin();
        entries.get(root.id()).setTrailingMargins(rootMargin.right(), rootMargin.bottom());
        for (var node : tree.nodes()) {
            var entry = entries.get(node.id());
            var children = node.children();
            var childIds = children.stream().map(LayoutNode::id).toList();
            if (!entry.children.equals(childIds)) {
                for (int i = 0; i < childIds.size(); i++) {
                    YGNodeInsertChild(entry.pointer, entries.get(childIds.get(i)).pointer, i);
                }
                entry.children = childIds;
            }
            if (children.isEmpty()) continue;
            int lastVisible = children.size() - 1;
            while (lastVisible >= 0 && children.get(lastVisible).style().hidden()) lastVisible--;
            boolean row = node.style().direction() == LayoutStyle.Direction.ROW;
            for (int i = 0; i < children.size(); i++) {
                var child = children.get(i);
                var margin = child.style().margin();
                float gap = lastVisible < 0 || i == lastVisible ? 0 : node.style().gap();
                entries.get(child.id()).setTrailingMargins(margin.right() + (row ? gap : 0),
                        margin.bottom() + (row ? 0 : gap));
            }
        }
        YGConfigSetPointScaleFactor(config,precision==Precision.FRACTIONAL?0:nextViewport.pixelsPerUnit());
        // Yoga keeps per-node cached layouts; a new point scale factor only
        // takes effect once the subtree is dirty again, so the tree-wide
        // dirty must reach container nodes too (YGNodeMarkDirty cannot: it
        // asserts a measure func). The binding spelling differs between the
        // locked target versions — YogaDirty is generated against whichever
        // lwjgl-yoga this build compiles with.
        if(viewport!=null&&viewport.pixelsPerUnit()!=nextViewport.pixelsPerUnit())YogaDirty.markDirtyAndPropagateToDescendants(entries.get(tree.root().id()).pointer);
        callbackFailure=null;
        // A finite owner height makes Yoga stretch an auto root to the viewport.
        // Passing undefined here lets Yoga derive the popup height from its children.
        if(!nativeStateValid)YogaDirty.markDirtyAndPropagateToDescendants(entries.get(tree.root().id()).pointer);
        YGNodeCalculateLayout(entries.get(tree.root().id()).pointer,nextViewport.width(),naturalHeight?Float.NaN:nextViewport.height(),YGDirectionLTR);
        if(callbackFailure!=null){
            markMeasureLeavesDirty();
            if(callbackFailure instanceof Error error)throw error;
            throw new IllegalStateException("Yoga leaf measurement failed",callbackFailure);
        }
        Map<NodeId,LayoutBox> boxes=new LinkedHashMap<>();List<NodeId> order=new ArrayList<>();
        collect(tree.root(),null,null,0,0,nextViewport.bounds(),boxes,order);
        snapshot=new ImmutableLayoutSnapshot(++revision,boxes,order);previous=tree;viewport=nextViewport;intrinsicHeight=naturalHeight;nativeStateValid=true;return snapshot;
    }

    private static boolean sameMeasure(LeafMeasure a, LeafMeasure b) {
        if (a instanceof LeafMeasure.ByValue || b instanceof LeafMeasure.ByValue)
            return a instanceof LeafMeasure.ByValue && b instanceof LeafMeasure.ByValue && a.equals(b);
        return (a == null) == (b == null);
    }
    private static boolean sameLayout(LayoutNode a,LayoutNode b){
        if(!a.id().equals(b.id())||!a.style().equals(b.style())||a.measureRevision()!=b.measureRevision()
                ||!sameMeasure(a.measure(),b.measure())||a.children().size()!=b.children().size())return false;
        for(int i=0;i<a.children().size();i++)if(!sameLayout(a.children().get(i),b.children().get(i)))return false;
        return true;
    }
    private void collect(LayoutNode node,NodeId parent,NodeId scrollOwner,float px,float py,Rect inheritedClip,Map<NodeId,LayoutBox> boxes,List<NodeId> order){
        if(node.style().hidden())return;
        long p=entries.get(node.id()).pointer;
        var border=new Rect(px+YGNodeLayoutGetLeft(p),py+YGNodeLayoutGetTop(p),Math.max(0,YGNodeLayoutGetWidth(p)),Math.max(0,YGNodeLayoutGetHeight(p)));
        var clip=node.style().clip()?inheritedClip.intersect(border):inheritedClip;
        var pad=node.style().padding();
        var content=new Rect(border.x()+pad.left(),border.y()+pad.top(),
                Math.max(0,border.width()-pad.left()-pad.right()),Math.max(0,border.height()-pad.top()-pad.bottom()));
        boxes.put(node.id(),new LayoutBox(border,content,border,clip,parent,scrollOwner));order.add(node.id());
        var nextScroll=node.style().scroll()?node.id():scrollOwner;
        for(var child:node.children())collect(child,node.id(),nextScroll,border.x(),border.y(),clip,boxes,order);
    }
    /** YGNodeMarkDirty asserts a measure func, so only leaves with one qualify. */
    private void markMeasureLeavesDirty(){
        for(var entry:entries.values())if(entry.measure!=null)YGNodeMarkDirty(entry.pointer);
    }
    private static Constraints.Axis axis(float value,int mode){return mode==YGMeasureModeExactly?Constraints.Axis.exactly(value):mode==YGMeasureModeAtMost?Constraints.Axis.atMost(Math.max(0,value)):Constraints.Axis.undefined();}
    private static void applyStyle(long p,LayoutStyle s){
        YGNodeStyleSetFlexDirection(p,s.direction()==LayoutStyle.Direction.ROW?YGFlexDirectionRow:YGFlexDirectionColumn);
        setLength(p,s.width(),true);setLength(p,s.height(),false);
        YGNodeStyleSetMinWidth(p,s.minWidth());YGNodeStyleSetMinHeight(p,s.minHeight());
        YGNodeStyleSetMaxWidth(p,Float.isInfinite(s.maxWidth())?Float.NaN:s.maxWidth());YGNodeStyleSetMaxHeight(p,Float.isInfinite(s.maxHeight())?Float.NaN:s.maxHeight());
        YGNodeStyleSetFlexGrow(p,s.grow());YGNodeStyleSetFlexShrink(p,s.shrink());
        switch(s.basis().unit()){case AUTO->YGNodeStyleSetFlexBasisAuto(p);case POINTS->YGNodeStyleSetFlexBasis(p,s.basis().value());case PERCENT->YGNodeStyleSetFlexBasisPercent(p,s.basis().value());}
        YGNodeStyleSetMargin(p, YGEdgeTop, s.margin().top());
        YGNodeStyleSetMargin(p, YGEdgeLeft, s.margin().left());
        YGNodeStyleSetPadding(p,YGEdgeTop,s.padding().top());
        YGNodeStyleSetPadding(p,YGEdgeBottom,s.padding().bottom());
        YGNodeStyleSetPadding(p,YGEdgeLeft,s.padding().left());
        YGNodeStyleSetPadding(p,YGEdgeRight,s.padding().right());
        YGNodeStyleSetFlexWrap(p,s.wrap()?YGWrapWrap:YGWrapNoWrap);YGNodeStyleSetDisplay(p,s.hidden()?YGDisplayNone:YGDisplayFlex);
        YGNodeStyleSetAspectRatio(p,s.aspectRatio()>0?s.aspectRatio():YGUndefined);
        YGNodeStyleSetAlignItems(p,switch(s.align()){
            case FLEX_START->YGAlignFlexStart;case CENTER->YGAlignCenter;case FLEX_END->YGAlignFlexEnd;case STRETCH->YGAlignStretch;
        });
        YGNodeStyleSetJustifyContent(p,switch(s.justify()){
            case FLEX_START->YGJustifyFlexStart;case CENTER->YGJustifyCenter;case FLEX_END->YGJustifyFlexEnd;
            case SPACE_BETWEEN->YGJustifySpaceBetween;case SPACE_AROUND->YGJustifySpaceAround;
        });
    }
    private static void setLength(long p,Length value,boolean width){
        switch(value.unit()){
            case AUTO->{if(width)YGNodeStyleSetWidthAuto(p);else YGNodeStyleSetHeightAuto(p);}
            case POINTS->{if(width)YGNodeStyleSetWidth(p,value.value());else YGNodeStyleSetHeight(p,value.value());}
            case PERCENT->{if(width)YGNodeStyleSetWidthPercent(p,value.value());else YGNodeStyleSetHeightPercent(p,value.value());}
        }
    }
    private void checkThread(){if(Thread.currentThread()!=thread)throw new IllegalStateException("Layout engine belongs to "+thread.getName());}
    private void checkOpen(){checkThread();if(closed)throw new IllegalStateException("Layout engine is closed");}
    @Override public void close(){checkThread();if(layoutInProgress)throw new IllegalStateException("Cannot close an active Yoga layout");if(closed)return;for(var entry:entries.values())YGNodeRemoveAllChildren(entry.pointer);for(var entry:entries.values())entry.dispose();entries.clear();YGConfigFree(config);closed=true;previous=null;snapshot=null;}
}
