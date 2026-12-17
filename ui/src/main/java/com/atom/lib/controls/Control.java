package com.atom.lib.controls;
import com.atom.lib.input.*;
import com.atom.lib.layout.*;
import java.util.*;
import io.github.humbleui.skija.Canvas;
import com.atom.lib.motion.FrameTime;
/** Stable instance; node() produces data without recreating interaction state. */
public abstract sealed class Control permits Slider, Toggle, ConfirmationDialog, ActionButton, TextField, HostedControl {
    private final NodeId id;
    final ControlContext context;
    UiSession owner;
    FamilyBinding family;
    boolean hovered,pressed;
    float hover,press,position;
    private ControlPresentation presentation=ControlPresentation.CARD;
    private boolean suspended;
    final boolean available(){return !suspended&&enabled();}
    final boolean suspended(){return suspended;}
    final void suspend(boolean value){if(suspended==value)return;suspended=value;if(value)terminate(CancelReason.REMOVED);}
    public final void presentation(ControlPresentation value){presentation=Objects.requireNonNull(value);}
    public final ControlPresentation presentation(){return presentation;}
    protected Control(NodeId id,ControlContext context){this.id=Objects.requireNonNull(id);this.context=Objects.requireNonNull(context);}
    /** A host component owns its renderer and timing; it never borrows an unrelated library skin. */
    Control(NodeId id){this.id=Objects.requireNonNull(id);context=null;}
    public final NodeId id(){return id;}
    public final ControlObservation observation(){return snapshotObservation();}
    protected ControlObservation snapshotObservation(){return new ControlObservation(available(),hovered,pressed,hover,press,position);}
    public abstract LayoutNode node(LayoutStyle style);
    abstract Set<NodeId> slots();
    abstract boolean enabled();
    abstract boolean interacting();
    abstract boolean press(PointerEvent e,PresentationFrame frame);
    void hoverPointer(float x,float y,PresentationFrame frame){}
    abstract void drag(PointerEvent e,PresentationFrame frame);
    abstract void release(PointerEvent e,PresentationFrame frame);
    abstract void cancel(CancelReason reason);
    abstract boolean key(KeyEvent event);
    /** Committed Unicode scalar; key events never synthesize printable text. */
    boolean character(int codePoint){return false;}
    boolean text(String value){boolean consumed=false;for(int cp:value.codePoints().toArray())consumed|=character(cp);return consumed;}
    abstract void paint(Canvas c,PresentationFrame f,ControlVisual v);
    float positionTarget(){return 0;}
    void terminate(CancelReason reason){if(owner!=null)owner.cancelControl(this,reason);else cancel(reason);}
    void abort(Throwable original){try{terminate(CancelReason.CLOSED);}catch(RuntimeException|Error cleanup){if(original!=cleanup)original.addSuppressed(cleanup);}}
    void advance(FrameTime frame,boolean motion){
        if(family!=null){family.advance(this,frame,motion);return;}
        double delta=frame.deltaSeconds();
        var timing=context.skin().motion();
        hover=approach(hover,hovered?1:0,delta,hovered?timing.hover():timing.hoverExit(),motion);
        press=approach(press,pressed?1:0,delta,timing.hover(),motion);
        position=approach(position,positionTarget(),delta,timing.toggle(),motion);
    }
    static float approach(float value,float target,double dt,double duration,boolean motion){
        if(!motion)return target;
        float next=value+Math.copySign(Math.min(Math.abs(target-value),(float)(dt/duration)),target-value);
        return Math.abs(next-target)<.001f?target:next;
    }
}
