package com.atom.lib.controls;
import com.atom.lib.controls.internal.*;
import com.atom.lib.geometry.*;
import com.atom.lib.input.*;
import com.atom.lib.layout.*;
import com.atom.lib.motion.FrameTime;
import io.github.humbleui.skija.Canvas;
import java.util.*;

/** Page-local input/focus coordinator. Borrows all rendering and text services. */
public final class UiSession implements AutoCloseable {
    private List<Control> controls=List.of();
    private Map<NodeId,Control> controlsById=Map.of();
    private final Map<Control,ControlTarget> targets=new IdentityHashMap<>();
    private final FocusState focus=new FocusState();
    private Object textFocusToken=new Object();
    private Control textFocusControl;
    private final InputDispatcher dispatcher=new InputDispatcher(this::topAt);
    private PresentationFrame displayed;
    private Set<Control> displayedInstances=Collections.newSetFromMap(new IdentityHashMap<>());
    private Viewport displayedViewport;
    private Float preparedPixelsPerUnit;
    private Viewport preparedViewport;
    private CancelReason cancelling=CancelReason.CLOSED;
    private long lastFrame=Long.MIN_VALUE,lastNow=Long.MIN_VALUE;
    private boolean closed;
    private boolean closingSession;
    private boolean openingComposite;
    private boolean replacingControls;
    private ModalState modal;
    private Composite composite;
    private com.atom.lib.layout.internal.YogaLayoutEngine legacyModalLayout;
    private final boolean modalChild;
    private final UiSession familyRoot;
    private static final class Composite {
        final ModalDialog dialog; final java.util.function.Consumer<ModalCloseReason> callback; final NodeId savedFocus;
        final UiSession child; final ModalLayout layout=new ModalLayout();
        final ModalPlacement placement;
        final boolean reversible;
        boolean shown,backdropPressed,initialFocusApplied,forcedRemoval;
        float opacity;
        FrameTime sampled;
        ModalCloseReason closeReason;
        NodeId focusWhenVisible;

        Composite(UiSession parent, ModalDialog dialog, java.util.function.Consumer<ModalCloseReason> callback, NodeId savedFocus,
                  ModalPlacement placement, boolean reversible) {
            this.dialog = dialog;
            this.callback = callback;
            this.savedFocus = savedFocus;
            this.placement = placement;
            this.reversible = reversible;
            focusWhenVisible = dialog.options.initialFocus();
            child = new UiSession(List.of(), parent);
            child.scrollViewport(layout.scroll);
        }

        boolean closing() {
            return closeReason != null;
        }

        void advance(FrameTime time, boolean motionEnabled) {
            if (sampled != null) {
                if (time.frameId() < sampled.frameId() || time.nowNanos() < sampled.nowNanos()) {
                    throw new IllegalArgumentException("Nonmonotonic modal frame");
                }
                if (time.frameId() == sampled.frameId() && motionEnabled) return;
            }
            float target = closing() ? 0 : 1;
            opacity = Control.approach(opacity, target, time.deltaSeconds(),
                    dialog.context.skin().motion().modal(), motionEnabled);
            sampled = time;
        }
    }
    private ScrollViewport scroll;
    private boolean draggingScroll;
    private com.atom.lib.motion.MotionSpec appearanceMotion;
    private FrameTime appearanceTime;
    /** Samples optional scrolling before layout. Policy and time belong to this session only. */
    public void advanceAppearance(FrameTime time,com.atom.lib.motion.MotionSpec policy){requireOpen();appearanceTime=Objects.requireNonNull(time);appearanceMotion=Objects.requireNonNull(policy);if(scroll!=null)scroll.advance(time,policy);if(composite!=null)composite.child.advanceAppearance(time,policy);}
    private float scrollY,coordinateScale=1;
    public void scrollViewport(ScrollViewport value){requireOpen();if(scroll!=value){cancel(CancelReason.COORDINATE_SPACE_CHANGED);scroll=value;if(scroll!=null&&appearanceTime!=null)scroll.advance(appearanceTime,appearanceMotion);}}
    public void prepareCoordinates(float scale){requireOpen();if(!Float.isFinite(scale)||scale<=0)throw new IllegalArgumentException("Invalid coordinate scale");if(scale!=coordinateScale){coordinateScale=scale;cancel(CancelReason.COORDINATE_SPACE_CHANGED);}}
    private final Map<NodeId,PointerTarget> modalTargets=new LinkedHashMap<>();
    private final Set<Integer> buttonsDown=new HashSet<>(),swallowedButtons=new HashSet<>();
    private final Set<KeyEvent.Key> keysDown=EnumSet.noneOf(KeyEvent.Key.class),swallowedKeys=EnumSet.noneOf(KeyEvent.Key.class);
    public UiSession(List<? extends Control> controls){this(controls,null);}
    private UiSession(List<? extends Control> controls,UiSession parent){
        modalChild=parent!=null;
        familyRoot=parent==null?this:parent.familyRoot;
        setControls(controls);
    }
    public List<Control> controls(){return controls;}
    /** Call before model update and Yoga layout, so density cancellation's
     * rollback participates in that layout rather than changing it during draw. */
    public void prepare(Viewport viewport){
        requireOpen();Objects.requireNonNull(viewport);
        Float previous=preparedPixelsPerUnit!=null?preparedPixelsPerUnit:displayedViewport==null?null:displayedViewport.pixelsPerUnit();
        var previousViewport=preparedViewport;preparedViewport=viewport;preparedPixelsPerUnit=viewport.pixelsPerUnit();
        if(previous!=null&&previous!=viewport.pixelsPerUnit())cancel(CancelReason.COORDINATE_SPACE_CHANGED);
        else if(previousViewport!=null&&(previousViewport.width()!=viewport.width()||previousViewport.height()!=viewport.height()))cancelResizeGestures();
    }
    private void cancelResizeGestures(){
        if(composite==null)return; // Existing page controls retain their continuous-resize contract.
        swallowedButtons.addAll(buttonsDown);swallowedKeys.addAll(keysDown);
        composite.child.cancel(CancelReason.COORDINATE_SPACE_CHANGED);
    }
    public void setControls(List<? extends Control> next){
        if(replacingControls)throw new IllegalStateException("Cannot recursively replace controls while cancelling a replacement");
        requireOpen();List<Control> copy=List.copyOf(next);var ids=new HashSet<NodeId>();
        for(var c:copy){
            if(c instanceof ConfirmationDialog)throw new IllegalArgumentException("Dialogs must use open()");
            if(c.family!=null&&!c.family.belongsTo(familyRoot))
                throw new IllegalArgumentException("A family control belongs to its creating appearance session");
            if(c.owner!=null&&c.owner!=this)throw new IllegalArgumentException("Control belongs to another session");
            for(var id:c.slots())if(!ids.add(id))throw new IllegalArgumentException("Duplicate or reserved control ID: "+id);
        }
        if(modal!=null)for(var id:modal.dialog.slots())if(ids.contains(id))throw new IllegalArgumentException("Control ID collides with modal: "+id);
        if(composite!=null)for(var id:compositeLayoutIds(composite.dialog))if(ids.contains(id))throw new IllegalArgumentException("Control ID collides with modal: "+id);
        var index=new HashMap<NodeId,Control>();for(var c:copy)index.put(c.id(),c);
        var retained=new HashSet<>(copy);
        replacingControls=true;
        Throwable failure=null;
        try{
            var old=controls;controls=copy;controlsById=Map.copyOf(index);
            for(var c:old)if(!retained.contains(c)){
                try{cancelControl(c,CancelReason.REMOVED);}
                catch(RuntimeException|Error e){if(failure==null)failure=e;else if(e!=failure)failure.addSuppressed(e);}
                finally{c.owner=null;targets.remove(c);}
            }
            if(!closed){
                for(var c:copy){c.owner=this;targets.computeIfAbsent(c,this::target);}
                refreshTargets();refreshFocus();
            }
        }finally{replacingControls=false;}
        if(failure instanceof RuntimeException e)throw e;
        if(failure instanceof Error e)throw e;
    }
    private ControlTarget target(Control c){return new ControlTarget(new PointerTarget(){
        public boolean enabled(){return c.available()&&visible(c);}
        public boolean press(PointerEvent e){return c.press(e,displayed);}
        public void drag(PointerEvent e){c.drag(e,displayed);}
        public void release(PointerEvent e){c.release(e,displayed);}
        public void cancel(){c.cancel(cancelling);}
    });}
    private void refreshTargets(){
        if(modal!=null){dispatcher.setTargets(modalTargets);return;}
        var map=new LinkedHashMap<NodeId,PointerTarget>();for(var c:controls)map.put(c.id(),targets.get(c));dispatcher.setTargets(map);
    }
    private boolean visible(Control c){return visible(c,displayed,displayedInstances);}
    private boolean visible(Control c,PresentationFrame frame,Set<Control> instances){
        if(c.suspended()||frame==null||!instances.contains(c)||!frame.contains(c.id()))return false;
        var box=frame.box(c.id());var shown=box.hit().intersect(box.clip());return shown.width()>0&&shown.height()>0;
    }
    private NodeId topAt(float x,float y){
        if(modal!=null){
            if(displayed==null||!modal.shown||modal.phase==ModalState.Phase.CLOSING)return null;
            var id=displayed.topAt(modalTargets.keySet(),x,y);
            return id!=null&&modalHit(modal,id,x,y)?id:null;
        }
        if(displayed==null)return null;
        var ids=new HashSet<NodeId>();
        for(var c:controls){
            if(c.available()&&visible(c)&&(!(c instanceof HostedControl host)||host.acceptsPointer(x,y,displayed)))ids.add(c.id());
        }
        return displayed.topAt(ids,x,y);
    }
    private Control byId(NodeId id){return id==null?null:controlsById.get(id);}
    private HostedControl editingHost(){
        Control control=byId(focus.current());
        return control instanceof HostedControl host&&host.available()&&visible(host)&&host.capturesEditingInput()?host:null;
    }
    private void refreshFocus(){
        if(modal!=null)return;
        var previous=focus.current();
        focus.candidates(displayed==null?List.of():displayed.paintOrder().stream().filter(id->{var c=byId(id);return c!=null&&c.available()&&(visible(c)||(scroll!=null&&scroll.contains(id)));}).toList());
        if(!Objects.equals(previous,focus.current())){textFocusToken=new Object();swallowedKeys.addAll(keysDown);var old=byId(previous);if(old!=null)cancelControl(old,CancelReason.FOCUS_LOST);}
    }
    private void select(NodeId id){var previous=focus.current();if(Objects.equals(previous,id))return;textFocusToken=new Object();swallowedKeys.addAll(keysDown);var c=byId(previous);if(c!=null)cancelControl(c,CancelReason.FOCUS_LOST);focus.select(id);}
    public InputResult pointer(PointerEvent event){
        requireOpen();Objects.requireNonNull(event);
        if(event.type()==PointerEvent.Type.PRESS)buttonsDown.add(event.button());
        if(event.type()==PointerEvent.Type.RELEASE)buttonsDown.remove(event.button());
        boolean swallowed=swallowedButtons.contains(event.button())||(event.type()==PointerEvent.Type.MOVE&&!swallowedButtons.isEmpty());
        if(event.type()==PointerEvent.Type.RELEASE)swallowedButtons.remove(event.button());
        if(swallowed)return InputResult.CONSUMED;
        if(composite!=null){
            var state=composite;
            if(state.closing()){swallowedButtons.addAll(buttonsDown);return InputResult.CONSUMED;}
            if(event.type()==PointerEvent.Type.CANCEL){cancel(CancelReason.FOCUS_LOST);return InputResult.CONSUMED;}
            if(!state.shown)return InputResult.CONSUMED;
            var card=displayed.box(state.dialog.id).border();
            if(event.type()==PointerEvent.Type.PRESS&&event.button()==0&&!card.contains(event.x(),event.y())){state.backdropPressed=true;return InputResult.CONSUMED;}
            if(state.backdropPressed){if(event.type()==PointerEvent.Type.RELEASE&&event.button()==0){state.backdropPressed=false;if(!card.contains(event.x(),event.y())&&state.dialog.options.dismissOnBackdrop())closeModal(ModalCloseReason.CANCELLED);}return InputResult.CONSUMED;}
            if (state.reversible && event.type() == PointerEvent.Type.PRESS && event.button() == 0
                    && state.child.topAt(event.x(), event.y()) != null) {
                state.initialFocusApplied = true;
            }
            state.child.pointer(event);return InputResult.CONSUMED;
        }
        if(modal!=null){
            if(modal.phase==ModalState.Phase.CLOSING)swallowedButtons.addAll(buttonsDown);
            if(event.type()==PointerEvent.Type.CANCEL){cancel(CancelReason.FOCUS_LOST);return InputResult.CONSUMED;}
            if(event.type()==PointerEvent.Type.PRESS&&event.button()==0){var id=topAt(event.x(),event.y());if(id!=null&&!id.equals(slot(modal.dialog,"overlay"))){modal.activation=null;modal.activationTarget=null;swallowedKeys.addAll(keysDown);modal.focus.select(id);}}
            if(modal.phase!=ModalState.Phase.CLOSING)dispatcher.dispatch(event);
            return InputResult.CONSUMED;
        }
        if(event.type()==PointerEvent.Type.PRESS){
            var editor=editingHost();
            if(editor!=null&&editor.beforePointerPress(event,displayed)){
                swallowedButtons.add(event.button());
                return InputResult.CONSUMED;
            }
        }
        if(draggingScroll){if(event.type()==PointerEvent.Type.MOVE){scroll.dragThumb(event.y()-scrollY);scrollY=event.y();}if((event.type()==PointerEvent.Type.RELEASE&&event.button()==0)||event.type()==PointerEvent.Type.CANCEL)draggingScroll=false;return InputResult.CONSUMED;}
        if(scroll!=null&&event.type()==PointerEvent.Type.PRESS&&event.button()==0&&scroll.thumb().height()>0&&scroll.thumb().contains(event.x(),event.y())){cancel(CancelReason.COORDINATE_SPACE_CHANGED);draggingScroll=true;scrollY=event.y();return InputResult.CONSUMED;}
        if(event.type()==PointerEvent.Type.CANCEL){boolean captured=dispatcher.captureOwner()!=null;cancel(CancelReason.FOCUS_LOST);return captured?InputResult.CONSUMED:InputResult.PASS;}
        if(event.type()==PointerEvent.Type.PRESS&&event.button()==0){refreshFocus();var id=topAt(event.x(),event.y());select(id);if(id!=null&&dispatcher.captureOwner()==null)cancelControl(byId(id),CancelReason.FOCUS_LOST);}
        return dispatcher.dispatch(event);
    }
    public InputResult key(KeyEvent event){
        requireOpen();Objects.requireNonNull(event);refreshFocus();
        boolean freshPress=event.pressed()&&keysDown.add(event.key());if(!event.pressed())keysDown.remove(event.key());
        if(swallowedKeys.contains(event.key())){if(!event.pressed())swallowedKeys.remove(event.key());return InputResult.CONSUMED;}
        if (composite != null) {
            var state = composite;
            if (state.closing()) {
                swallowedKeys.addAll(keysDown);
            } else if (event.key() == KeyEvent.Key.ESCAPE && event.pressed()) {
                closeModal(ModalCloseReason.CANCELLED);
            } else if (state.shown) {
                if (event.pressed() && event.key() == KeyEvent.Key.TAB) state.initialFocusApplied = true;
                boolean activating = event.key() == KeyEvent.Key.ENTER || event.key() == KeyEvent.Key.SPACE;
                if (state.reversible && activating && !state.initialFocusApplied) swallowedKeys.addAll(keysDown);
                else state.child.key(event);
            } else {
                swallowedKeys.addAll(keysDown);
            }
            return InputResult.CONSUMED;
        }
        if(modal!=null){if(modal.phase==ModalState.Phase.CLOSING)swallowedKeys.addAll(keysDown);modalKey(event,freshPress);return InputResult.CONSUMED;}
        var editor=editingHost();
        if(editor!=null){
            editor.key(event);
            if(event.pressed()&&!editor.capturesEditingInput())swallowedKeys.add(event.key());
            return InputResult.CONSUMED;
        }
        if(event.key()==KeyEvent.Key.ESCAPE&&event.pressed()){boolean active=draggingScroll||controls.stream().anyMatch(Control::interacting);cancel(CancelReason.ESCAPE);return active?InputResult.CONSUMED:InputResult.PASS;}
        if(event.key()==KeyEvent.Key.TAB){if(event.pressed()){var previous=focus.current();var id=focus.step(event.shift());if(!Objects.equals(previous,id)){textFocusToken=new Object();swallowedKeys.addAll(keysDown);var c=byId(previous);if(c!=null)cancelControl(c,CancelReason.FOCUS_LOST);}if(id!=null&&scroll!=null&&scroll.contains(id))scroll.ensureVisible(displayed.box(id).border());}return InputResult.CONSUMED;}
        var c=byId(focus.current());return c!=null&&c.available()&&c.key(event)?InputResult.CONSUMED:InputResult.PASS;
    }
    public InputResult wheel(float x,float y,float dx,float dy){requireOpen();if(composite!=null){if(!composite.closing()&&composite.shown)composite.child.wheel(x,y,dx,dy);return InputResult.CONSUMED;}if(modal!=null||editingHost()!=null)return InputResult.CONSUMED;if(scroll==null||!scroll.bounds().contains(x,y)||dy==0)return InputResult.PASS;cancel(CancelReason.COORDINATE_SPACE_CHANGED);scroll.wheelBy(-dy*40);return InputResult.CONSUMED;}
    private TextClipboard clipboard=TextClipboard.memory();
    public TextClipboard clipboard(){return clipboard;}
    public void clipboard(TextClipboard value){requireOpen();clipboard=Objects.requireNonNull(value);if(composite!=null)composite.child.clipboard(value);}
    public InputResult text(String text){
        requireOpen();Objects.requireNonNull(text);refreshFocus();
        if(composite!=null){if(composite.shown&&!composite.closing())composite.child.text(text);return InputResult.CONSUMED;}
        if(modal!=null)return InputResult.CONSUMED;
        var c=byId(focus.current());return c!=null&&c.available()&&visible(c)&&c.text(text)?InputResult.CONSUMED:InputResult.PASS;
    }
    public InputResult character(int codePoint){
        requireOpen();refreshFocus();
        if(composite!=null){if(composite.shown&&!composite.closing())composite.child.character(codePoint);return InputResult.CONSUMED;}
        if(modal!=null)return InputResult.CONSUMED;
        if(!Character.isValidCodePoint(codePoint)||codePoint>=0xd800&&codePoint<=0xdfff||Character.isISOControl(codePoint))return InputResult.PASS;
        var c=byId(focus.current());return c!=null&&c.available()&&visible(c)&&c.character(codePoint)?InputResult.CONSUMED:InputResult.PASS;
    }
    Object textInputTarget(){
        requireOpen();refreshFocus();
        if(composite!=null)return composite.shown&&!composite.closing()?composite.child.textInputTarget():null;
        if(modal!=null)return null;
        var c=byId(focus.current());
        if(c!=textFocusControl){textFocusControl=c;textFocusToken=new Object();}
        return c instanceof TextField&&c.available()&&visible(c)?textFocusToken:null;
    }
    public void hover(float x,float y){requireOpen();if(composite!=null){if(composite.shown&&!composite.closing())composite.child.hover(x,y);return;}if(scroll!=null)scroll.hover(x,y);var id=topAt(x,y);for(var c:controls){c.hovered=c.id().equals(id);c.hoverPointer(x,y,displayed);}}
    public void paint(Canvas canvas,PresentationFrame frame,Viewport viewport,FrameTime time,boolean motionEnabled){
        paintInternal(canvas,frame,viewport,time,motionEnabled,Map.of(),Map.of(),false);
    }
    /** Paints decorations in frame order inside the same entrance layer as their descendants. */
    public void paint(Canvas canvas,PresentationFrame frame,Viewport viewport,FrameTime time,boolean motionEnabled,Map<NodeId,java.util.function.Consumer<Canvas>> decorations){
        paintInternal(canvas,frame,viewport,time,motionEnabled,Map.copyOf(decorations),Map.of(),true);
    }
    /** Paints group surfaces and keeps their canvas clips in force for the group's descendants. */
    public void paintGroups(Canvas canvas, PresentationFrame frame, Viewport viewport, FrameTime time,
                            Map<NodeId, java.util.function.Consumer<Canvas>> groups) {
        paintInternal(canvas, frame, viewport, time, true, Map.of(), Map.copyOf(groups), false);
    }

    private record PaintGroup(NodeId id, int saveCount) {}

    private static boolean inside(PresentationFrame frame, NodeId node, NodeId group) {
        for (var parent = frame.box(node).parent(); parent != null; parent = frame.box(parent).parent()) {
            if (parent.equals(group)) return true;
        }
        return false;
    }

    private static NodeId entranceRoot(PresentationFrame frame,NodeId id){
        if(!frame.hasEntrance(id))return null;
        var parent=frame.box(id).parent();while(parent!=null&&frame.hasEntrance(parent)){id=parent;parent=frame.box(id).parent();}return id;
    }
    private void paintInternal(Canvas canvas,PresentationFrame frame,Viewport viewport,FrameTime time,boolean motionEnabled,Map<NodeId,java.util.function.Consumer<Canvas>> decorations,Map<NodeId,java.util.function.Consumer<Canvas>> groups,boolean groupEntrances){
        requireOpen();Objects.requireNonNull(canvas);Objects.requireNonNull(frame);Objects.requireNonNull(viewport);Objects.requireNonNull(time);
        if(!decorations.keySet().stream().allMatch(frame::contains)||!groups.keySet().stream().allMatch(frame::contains))throw new IllegalArgumentException("Decoration missing from presentation frame");
        if(time.frameId()<lastFrame||time.nowNanos()<lastNow)throw new IllegalArgumentException("Nonmonotonic frame time");
        for(var c:controls)validate(c,frame,viewport);
        if(modal!=null)validate(modal.dialog,frame,viewport);
        prepare(viewport);
        boolean advance=time.frameId()!=lastFrame;
        ModalState paintedConfirmation = null;
        // Animation is sampled once even when a painter later fails. Hit
        // geometry is still published only after the entire paint succeeds.
        lastFrame=time.frameId();lastNow=time.nowNanos();
        int saved=canvas.getSaveCount();canvas.save();
        try{
            NodeId activeEntrance=null;int entranceSaved=-1;
            Deque<PaintGroup> openGroups = new ArrayDeque<>();
            for(var id:frame.paintOrder()){
                while (!openGroups.isEmpty() && !inside(frame, id, openGroups.peek().id())) {
                    canvas.restoreToCount(openGroups.pop().saveCount());
                }
                var group = groups.get(id);
                if (group != null) {
                    int groupSaved = canvas.getSaveCount();
                    canvas.save();
                    openGroups.push(new PaintGroup(id, groupSaved));
                    var clip = frame.box(id).clip();
                    canvas.clipRect(io.github.humbleui.types.Rect.makeXYWH(clip.x(), clip.y(), clip.width(), clip.height()));
                    group.accept(canvas);
                }
                if(groupEntrances){
                    var root=entranceRoot(frame,id);
                    if(!Objects.equals(root,activeEntrance)){
                        if(entranceSaved>=0){canvas.restoreToCount(entranceSaved);entranceSaved=-1;}
                        activeEntrance=root;
                        if(root!=null&&frame.opacity(root)<1){entranceSaved=canvas.getSaveCount();canvas.saveLayerAlpha(null,Math.round(frame.opacity(root)*255));}
                    }
                    var decoration=decorations.get(id);if(decoration!=null){int decorationSaved=canvas.getSaveCount();canvas.save();try{decoration.accept(canvas);}finally{canvas.restoreToCount(decorationSaved);}}
                }
                var c=byId(id);if(c==null||c.suspended())continue;
                if(advance||!motionEnabled)c.advance(time,motionEnabled);
                var clip=frame.box(c.id()).clip();int count=canvas.getSaveCount();canvas.save();
                try{canvas.clipRect(io.github.humbleui.types.Rect.makeXYWH(clip.x(),clip.y(),clip.width(),clip.height()));if(!groupEntrances&&frame.opacity(c.id())<1)canvas.saveLayerAlpha(null,Math.round(frame.opacity(c.id())*255));float scale=frame.renderScale(c.id());canvas.scale(scale,scale);c.paint(canvas,frame.forPainting(c.id()),new ControlVisual(c.id().equals(focus.current()),c.hover,c.press,c.position,1));}
                finally{canvas.restoreToCount(count);}
            }
            while (!openGroups.isEmpty()) canvas.restoreToCount(openGroups.pop().saveCount());
            if(entranceSaved>=0)canvas.restoreToCount(entranceSaved);
            if(scroll!=null&&scroll.scrollbarVisible()&&scroll.thumb(frame).height()>0){var r=scroll.thumb(frame);try(var p=new io.github.humbleui.skija.Paint().setColor((Math.round(136*scroll.scrollbarOpacity())<<24)|0x989ba5)){canvas.drawRRect(io.github.humbleui.types.RRect.makeXYWH(r.x(),r.y(),r.width(),r.height(),r.width()/2),p);}}
            if(composite!=null){
                var state=composite;
                if(!frame.contains(state.dialog.id))throw new IllegalArgumentException("Visible composable modal missing from frame");
                if (advance) state.advance(time, motionEnabled);
                int count=canvas.getSaveCount();canvas.saveLayerAlpha(io.github.humbleui.types.Rect.makeXYWH(0,0,viewport.width(),viewport.height()),Math.round(255*state.opacity));
                try{
                    var bounds = io.github.humbleui.types.Rect.makeXYWH(0, 0, viewport.width(), viewport.height());
                    if (state.reversible) canvas.clipRect(bounds);
                    try(var paint=new io.github.humbleui.skija.Paint().setColor(0xaa000000)){canvas.drawRect(bounds,paint);}
                    state.dialog.context.skin().paintModalSurface(canvas,frame,state.dialog.id,state.dialog.options.title(),state.dialog.context.text());
                    state.child.paint(canvas,frame,viewport,time,motionEnabled);
                }finally{canvas.restoreToCount(count);}
            }
            if(modal!=null){
                paintedConfirmation = modal;
                if(!frame.contains(modal.dialog.id()))throw new IllegalArgumentException("Visible modal missing from frame");
                if(advance){
                    var timing=modal.dialog.context.skin().motion();modal.advance(time.deltaSeconds(),timing.modal(),motionEnabled);
                    var action=modalTargets.get(modal.focus.current());
                    boolean pressed=modal.activation!=null||(action instanceof ActionTarget target&&target.pressed());
                    modal.press=Control.approach(modal.press,pressed?1:0,time.deltaSeconds(),timing.hover(),motionEnabled);
                }
                int count=canvas.getSaveCount();canvas.saveLayerAlpha(io.github.humbleui.types.Rect.makeXYWH(0,0,viewport.width(),viewport.height()),Math.round(255*modal.opacity));
                try{
                    // Scrim is part of the modal layer; underlying geometry is unchanged.
                    try(var paint=new io.github.humbleui.skija.Paint().setColor(0xaa000000)){canvas.drawRect(io.github.humbleui.types.Rect.makeXYWH(0,0,viewport.width(),viewport.height()),paint);}
                    float scale=frame.renderScale(modal.dialog.id());canvas.scale(scale,scale);
                    modal.dialog.paint(canvas,frame.forPainting(modal.dialog.id()),modal.focus.current(),new ControlVisual(false,0,modal.press,0,modal.opacity));
                }finally{canvas.restoreToCount(count);}
            }
        }finally{canvas.restoreToCount(saved);}
        // Cancellation callbacks can throw. Complete them before publishing any new hit boxes.
        Set<Control> nextInstances=Collections.newSetFromMap(new IdentityHashMap<>());nextInstances.addAll(controls);
        for(var c:controls)if(!visible(c,frame,nextInstances))cancelControl(c,CancelReason.REMOVED);
        for(var c:controls)if(c instanceof TextField field)field.publishInputFrame();
        displayed=frame;displayedViewport=viewport;lastFrame=time.frameId();lastNow=time.nowNanos();
        if(scroll!=null)scroll.publish(frame);
        displayedInstances=nextInstances;
        if (composite != null) {
            var state = composite;
            state.shown = !state.reversible || state.opacity > 0;
            if (state.shown && !state.closing() && !state.initialFocusApplied
                    && (!state.reversible || state.focusWhenVisible == null || state.opacity == 1
                    || state.child.focus.contains(state.focusWhenVisible))) {
                state.child.focus.restore(state.focusWhenVisible);
                state.initialFocusApplied = true;
            }
            if (state.closing() && state.opacity == 0) finishComposite();
        }
        if (paintedConfirmation != null && modal == paintedConfirmation) {
            modal.shown = true;
            if (modal.phase == ModalState.Phase.CLOSING && modal.opacity == 0) finishModal();
        }
        refreshTargets();refreshFocus();
    }
    private void validate(Control c,PresentationFrame f,Viewport viewport){
        if(!f.contains(c.id()))return; // hidden controls have no active roles
        for(var id:c.slots()){
            var box=f.box(id);var clip=box.clip();
            if (f.hasPresentationTransform(id) && (clip.width() == 0 || clip.height() == 0)) continue;
            if(clip.x()<0||clip.y()<0||clip.right()>viewport.width()+.01||clip.bottom()>viewport.height()+.01)throw new IllegalArgumentException("Clip outside viewport: "+id);
        }
        var root=f.unanimatedBorder(c.id());
        if(!f.hasPresentationTransform(c.id())&&(scroll==null||!scroll.contains(f,c.id()))&&(root.bottom()>viewport.height()+.01||root.right()>viewport.width()+.01||root.x()<0||root.y()<0))throw new IllegalArgumentException("Control does not fit viewport: "+c.id());
    }
    void cancelControl(Control c,CancelReason reason){
        var old=cancelling;cancelling=Objects.requireNonNull(reason);
        if(c.interacting()||c.id().equals(dispatcher.captureOwner()))swallowedKeys.addAll(keysDown);
        try{if(c.id().equals(dispatcher.captureOwner()))dispatcher.cancel();else c.cancel(reason);}finally{cancelling=old;}
    }
    // Window deactivation may lose keyup entirely; ordinary cancellation must
    // instead retain suppression until the held gesture actually ends.
    void resetPhysicalInputTracking(){keysDown.clear();swallowedKeys.clear();buttonsDown.clear();swallowedButtons.clear();}
    public void cancel(CancelReason reason){
        requireOpen();textFocusToken=new Object();if(draggingScroll)swallowedButtons.addAll(buttonsDown);draggingScroll=false;Throwable failure=null;
        var active = composite;
        var activeConfirmation = modal;
        boolean force = reason == CancelReason.FOCUS_LOST || reason == CancelReason.COORDINATE_SPACE_CHANGED
                || reason == CancelReason.CLOSED || reason == CancelReason.REMOVED;
        if (active != null && force) active.forcedRemoval = true;
        for(var c:List.copyOf(controls))try{cancelControl(c,reason);}catch(RuntimeException|Error e){if(failure==null)failure=e;else if(failure!=e)failure.addSuppressed(e);}
        if (active != null && composite == active && reason != CancelReason.MODAL_OPENED) {
            try { closeModal(switch(reason){case FOCUS_LOST->ModalCloseReason.FOCUS_LOST;case COORDINATE_SPACE_CHANGED->ModalCloseReason.COORDINATE_SPACE_CHANGED;case CLOSED,REMOVED->ModalCloseReason.HOST_CLOSED;default->ModalCloseReason.CANCELLED;}); }
            catch (RuntimeException | Error e) { if (failure == null) failure = e; else if (failure != e) failure.addSuppressed(e); }
            finally {
                if (force && composite == active) {
                    try { finishComposite(); }
                    catch (RuntimeException | Error e) { if (failure == null) failure = e; else if (failure != e) failure.addSuppressed(e); }
                }
            }
        }
        if(activeConfirmation!=null&&modal==activeConfirmation&&reason!=CancelReason.MODAL_OPENED)try{resolve(ConfirmationResult.CANCELLED);}catch(RuntimeException|Error e){if(failure==null)failure=e;else if(failure!=e)failure.addSuppressed(e);}
        if(failure instanceof RuntimeException e)throw e;if(failure instanceof Error e)throw e;
    }
    private void requireOpen(){if(closed)throw new IllegalStateException("UI session closed");}
    @Override public void close(){
        if(closed||closingSession)return;
        closingSession=true;
        try{cancel(CancelReason.CLOSED);}finally{if(composite!=null)finishComposite();if(legacyModalLayout!=null)legacyModalLayout.close();closed=true;displayed=null;if(modal!=null){modal.dialog.owner=null;modal=null;}modalTargets.clear();for(var c:controls)c.owner=null;controls=List.of();controlsById=Map.of();targets.clear();dispatcher.setTargets(Map.of());buttonsDown.clear();keysDown.clear();swallowedKeys.clear();swallowedButtons.clear();}
    }
    private NodeId slot(Control c,String role){return ControlSlots.slot(c.id(),role);}
    public void open(ConfirmationDialog dialog,java.util.function.Consumer<ConfirmationResult> onResult){
        requireOpen();Objects.requireNonNull(dialog);Objects.requireNonNull(onResult);
        requireModalSlot();
        if(dialog.owner!=null)throw new IllegalArgumentException("Dialog already owned");
        var reserved=new HashSet<NodeId>();for(var c:controls)reserved.addAll(c.slots());
        for(var id:dialog.slots())if(reserved.contains(id))throw new IllegalArgumentException("Duplicate modal ID: "+id);
        var state=new ModalState(dialog,onResult,focus.current());modal=state;dialog.owner=this;
        swallowedButtons.addAll(buttonsDown);swallowedKeys.addAll(keysDown);
        state.focus.candidates(List.of(slot(dialog,"cancel"),slot(dialog,"confirm")));state.focus.restore(slot(dialog,"cancel"));
        modalTargets.clear();
        for(String role:List.of("overlay","cancel","confirm")){
            var id=slot(dialog,role);
            modalTargets.put(id,new ActionTarget(()->modal==state&&state.shown&&state.phase!=ModalState.Phase.CLOSING&&displayed!=null&&displayed.contains(id),
                e->modalHit(state,id,e.x(),e.y()),
                ()->resolve(role.equals("confirm")?ConfirmationResult.CONFIRMED:ConfirmationResult.CANCELLED)));
        }
        try{cancel(CancelReason.MODAL_OPENED);}finally{refreshTargets();}
    }
    public LayoutNode modalNode(Viewport viewport){
        requireOpen();Objects.requireNonNull(viewport);if(composite!=null)throw new IllegalStateException("Composable modals require modalFrame(viewport)");if(modal==null)return null;
        var dialog=modal.dialog.node(modal.dialog.context.skin().modalDialogStyle(viewport));
        return new LayoutNode(slot(modal.dialog,"overlay"),LayoutStyle.column().size(Length.points(viewport.width()),Length.points(viewport.height())).align(LayoutStyle.Align.CENTER).justify(LayoutStyle.Justify.CENTER),List.of(dialog),null,0);
    }
    public void open(ModalDialog dialog,java.util.function.Consumer<ModalCloseReason> onClosed){
        openComposite(dialog, ModalPlacement.CENTER, onClosed, false);
    }

    /** The callback is delivered once after removal. Reopening an exiting modal abandons its pending close. */
    public void openReversible(ModalDialog dialog, ModalPlacement placement,
                               java.util.function.Consumer<ModalCloseReason> onRemoved) {
        openComposite(dialog, placement, onRemoved, true);
    }

    private void openComposite(ModalDialog dialog, ModalPlacement placement,
                               java.util.function.Consumer<ModalCloseReason> onClosed, boolean reversible) {
        requireOpen();
        Objects.requireNonNull(dialog);
        Objects.requireNonNull(placement);
        Objects.requireNonNull(onClosed);
        requireModalSlot();
        if(dialog.owner!=null)throw new IllegalArgumentException("Dialog already owned");
        var state = new Composite(this, dialog, onClosed, focus.current(), placement, reversible);
        openingComposite = true;
        dialog.owner = this;
        try {
            syncComposite(state);
            cancel(CancelReason.MODAL_OPENED);
            requireOpen();
        } catch (RuntimeException | Error failure) {
            dialog.owner = null;
            try (var layout = state.layout; var child = state.child) {
                throw failure;
            }
        } finally {
            openingComposite = false;
        }
        composite=state;swallowedButtons.addAll(buttonsDown);swallowedKeys.addAll(keysDown);dispatcher.cancel();
    }

    private void requireModalSlot() {
        if (openingComposite || closingSession || modalChild || modal != null || composite != null) {
            throw new IllegalStateException("A modal cannot be opened in this session now");
        }
    }
    private Set<NodeId> compositeLayoutIds(ModalDialog dialog){
        var ids=new HashSet<NodeId>();ids.add(dialog.id);
        for(var suffix:List.of("title","header","scroll","footer","actions"))ids.add(new NodeId(dialog.id.value()+"/"+suffix));
        var roots=new ArrayList<LayoutNode>();
        if(dialog.navigation!=null)roots.add(dialog.navigation.node(LayoutStyle.row()));
        if(dialog.body!=null)roots.add(dialog.body);
        for(var action:dialog.actions)roots.add(action.node(LayoutStyle.column()));
        for(var root:roots)for(var node:new LayoutTree(root).nodes())if(!ids.add(node.id()))throw new IllegalArgumentException("Duplicate or reserved modal ID: "+node.id());
        for(var control:dialog.controls())for(var id:control.slots())if(!ids.contains(id))throw new IllegalArgumentException("Modal control slot missing from layout: "+id);
        return ids;
    }
    private void syncComposite(Composite state){
        var ids=new HashSet<NodeId>();for(var c:controls)ids.addAll(c.slots());
        for(var id:compositeLayoutIds(state.dialog))if(ids.contains(id))throw new IllegalArgumentException("Modal ID collides with base control: "+id);
        state.child.clipboard(clipboard);state.child.setControls(state.dialog.controls());
    }
    public void closeModal(ModalCloseReason reason) {
        requireOpen();
        Objects.requireNonNull(reason);
        var state = composite;
        if (state == null || state.closing()) return;

        state.closeReason = reason;
        if (state.reversible && state.initialFocusApplied) state.focusWhenVisible = state.child.focus.current();
        state.backdropPressed = false;
        swallowedButtons.addAll(buttonsDown);
        swallowedKeys.addAll(keysDown);
        Throwable failure = null;
        try { state.child.cancel(CancelReason.CLOSED); }
        catch (RuntimeException | Error error) { failure = error; }
        if (!state.reversible) {
            try { state.callback.accept(reason); }
            catch (RuntimeException | Error error) {
                if (failure == null) failure = error;
                else if (failure != error) failure.addSuppressed(error);
            }
        }
        if (failure != null && composite == state && state.closing()) {
            state.forcedRemoval = true;
            try { finishComposite(); }
            catch (RuntimeException | Error cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
        }
        if (failure instanceof RuntimeException error) throw error;
        if (failure instanceof Error error) throw error;
    }

    /** Reverses the pending exit of this exact instance. The modal retains its own focus and scroll. */
    public boolean reopenModal(ModalDialog dialog) {
        requireOpen();
        Objects.requireNonNull(dialog);
        var state = composite;
        if (closingSession || state == null || state.forcedRemoval || !state.reversible || state.dialog != dialog || !state.closing()) return false;
        state.closeReason = null;
        if (state.initialFocusApplied && !Objects.equals(state.child.focus.current(), state.focusWhenVisible)) {
            if (state.focusWhenVisible == null || state.child.focus.contains(state.focusWhenVisible)) {
                state.child.focus.restore(state.focusWhenVisible);
            } else {
                state.initialFocusApplied = false;
            }
        }
        // The parent will swallow releases that were already in flight when close was requested.
        // They cannot clear the child session's physical key and button tracking.
        state.child.resetPhysicalInputTracking();
        return true;
    }

    private void finishComposite() {
        var state = composite;
        if (state == null) return;
        composite = null;
        state.dialog.owner = null;
        Throwable failure = null;
        try (var layout = state.layout; var child = state.child) {
            // Release control ownership before the removal callback.
        } catch (RuntimeException | Error error) {
            failure = error;
        } finally {
            swallowedButtons.addAll(buttonsDown);
            swallowedKeys.addAll(keysDown);
            refreshFocus();
            focus.restore(state.savedFocus);
        }
        if (state.reversible && state.closeReason != null) {
            try { state.callback.accept(state.closeReason); }
            catch (RuntimeException | Error error) {
                if (failure == null) failure = error;
                else if (failure != error) failure.addSuppressed(error);
            }
        }
        if (failure instanceof RuntimeException error) throw error;
        if (failure instanceof Error error) throw error;
    }

    public PresentationFrame modalFrame(Viewport viewport) {
        return modalFrame(viewport, appearanceTime, appearanceMotion == null || appearanceMotion.enabled());
    }

    /** For hosts that pass their own clock, sample before composing the frame that will be painted and hit-tested. */
    public PresentationFrame modalFrame(Viewport viewport, FrameTime time, boolean motionEnabled) {
        requireOpen();
        Objects.requireNonNull(viewport);
        if (composite != null) {
            var state = composite;
            syncComposite(state);
            var frame = state.layout.layout(state.dialog, viewport, state.placement);
            if (state.reversible && time != null) {
                state.advance(time, motionEnabled);
                if (state.placement == ModalPlacement.RIGHT && state.opacity < 1) {
                    float offset = frame.box(state.dialog.id).border().width() * (1 - state.opacity);
                    return frame.transformed(1, 0, 0, offset, 0).clipped(viewport.bounds());
                }
            }
            return frame;
        }
        var root=modalNode(viewport);if(root==null)return null;
        if(legacyModalLayout==null)legacyModalLayout=new com.atom.lib.layout.internal.YogaLayoutEngine();
        var tree=new LayoutTree(root);var snapshot=legacyModalLayout.layout(tree,viewport);var dialog=root.children().get(0);var bounds=snapshot.box(dialog.id()).border();
        float fit=Math.min(1,Math.min(viewport.width()/Math.max(1,bounds.width()),viewport.height()/Math.max(1,bounds.height())));
        if(fit==1||fit<=0)return PresentationFrame.create(tree,snapshot,viewport,Map.of(),new PresentationFrame.Offset(0,0));
        var overlay=new LayoutNode(root.id(),root.style(),List.of(),null,0);
        var background=PresentationFrame.create(new LayoutTree(overlay),snapshot,viewport,Map.of(),new PresentationFrame.Offset(0,0));
        var logical=new Viewport(viewport.width()/fit,viewport.height()/fit,viewport.pixelsPerUnit()*fit);
        var offset=new PresentationFrame.Offset((logical.width()-bounds.width())/2-bounds.x(),(logical.height()-bounds.height())/2-bounds.y());
        return PresentationFrame.compose(List.of(background,PresentationFrame.create(new LayoutTree(dialog),snapshot,logical,Map.of(),offset).scaled(fit)));
    }
    private boolean modalHit(ModalState state,NodeId id,float x,float y){
        if(displayed==null||!displayed.contains(id))return false;
        var box=displayed.box(id);
        if(!box.hit().contains(x,y)||!box.clip().contains(x,y))return false;
        if(id.equals(slot(state.dialog,"overlay"))){
            var card=displayed.box(state.dialog.id());
            if(card.border().contains(x,y)&&card.clip().contains(x,y))return false;
        }
        return true;
    }
    private void modalKey(KeyEvent e,boolean freshPress){
        var state=modal;if(state.phase==ModalState.Phase.CLOSING)return;
        if(e.key()==KeyEvent.Key.ESCAPE&&e.pressed()){resolve(ConfirmationResult.CANCELLED);return;}
        if(!state.shown)return;
        if(e.key()==KeyEvent.Key.TAB){if(e.pressed()){state.activation=null;state.activationTarget=null;state.focus.step(e.shift());}return;}
        if(e.key()!=KeyEvent.Key.ENTER&&e.key()!=KeyEvent.Key.SPACE)return;
        if(e.pressed()){if(state.activation==null&&freshPress){state.activation=e.key();state.activationTarget=state.focus.current();}return;}
        if(state.activation!=e.key())return;
        var target=state.activationTarget;state.activation=null;state.activationTarget=null;
        if(Objects.equals(target,state.focus.current()))resolve(target.equals(slot(state.dialog,"confirm"))?ConfirmationResult.CONFIRMED:ConfirmationResult.CANCELLED);
    }
    private void resolve(ConfirmationResult result){
        var state=modal;if(state==null||!state.resolve())return;
        swallowedButtons.addAll(buttonsDown);swallowedKeys.addAll(keysDown);dispatcher.cancel();
        state.callback.accept(result);
    }
    private void finishModal(){
        var state=modal;dispatcher.cancel();modalTargets.clear();modal=null;state.dialog.owner=null;
        swallowedButtons.addAll(buttonsDown);swallowedKeys.addAll(keysDown);
        refreshFocus();focus.restore(state.savedFocus);
    }
}
