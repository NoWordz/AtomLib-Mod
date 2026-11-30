package com.atom.lib.client.input;

import com.atom.lib.controls.*;
import com.atom.lib.input.KeyEvent;
import com.atom.lib.input.KeyEvent.Key;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.Objects;
import net.minecraft.client.Minecraft;

/**
 * Screen callback bridge. Receives GUI coordinates, SDL button and keyboard events, and committed Unicode.
 * A host with editable controls owns their focus and composition presentation.
 */
public final class ControlInputAdapter {
    private final ControlScreenAdapter input;
    public ControlInputAdapter(UiSession session){
        input=new ControlScreenAdapter(Objects.requireNonNull(session));
        input.clipboard(new TextClipboard(){
            public String read(){return Minecraft.getInstance().keyboardHandler.getClipboard();}
            public void write(String value){Minecraft.getInstance().keyboardHandler.setClipboard(value);}
        });
    }
    public boolean press(double x,double y,int button){return input.press(x,y,pointerButton(button));}
    public boolean drag(double x,double y,int button,double dx,double dy){return input.drag(x,y,pointerButton(button),dx,dy);}
    public boolean release(double x,double y,int button){return input.release(x,y,pointerButton(button));}
    public boolean scroll(double x,double y,double dx,double dy){return input.scroll(x,y,dx,dy);}
    public void hover(double x,double y){input.hover(x,y);}
    public void windowFocused(boolean value){input.windowFocused(value);}
    public void removed(){input.removed();}
    public boolean keyPressed(int key,int keycode,int modifiers){return input.key(event(key,keycode,true,modifiers));}
    public boolean keyReleased(int key,int keycode,int modifiers){return input.key(event(key,keycode,false,modifiers));}
    /** Minecraft char callbacks may split a supplementary scalar into two UTF-16 units. */
    public boolean character(char value,int modifiers){
        boolean shortcut=(modifiers&(InputConstants.MOD_CONTROL|InputConstants.MOD_SUPER))!=0&&(modifiers&InputConstants.MOD_ALT)==0;
        return !shortcut&&input.character(value);
    }
    /** SDL code-point callback, when a host can forward it directly. */
    public boolean character(int codePoint){return input.character(codePoint);}
    /** One committed text transaction, for a host with a whole-string submission callback. */
    public boolean text(String committedText){return input.text(committedText);}
    public static KeyEvent event(int key, int keycode, boolean pressed, int modifiers) {
        var host = new net.minecraft.client.input.KeyEvent(key, keycode, modifiers);
        var mapped = switch (host.shortcutKey()) {
            case InputConstants.KEYCODE_TAB -> KeyEvent.Key.TAB;
            case org.lwjgl.sdl.SDLKeycode.SDLK_ESCAPE -> KeyEvent.Key.ESCAPE;
            case InputConstants.KEYCODE_LEFT -> KeyEvent.Key.LEFT;
            case InputConstants.KEYCODE_RIGHT -> KeyEvent.Key.RIGHT;
            case InputConstants.KEYCODE_UP -> KeyEvent.Key.UP;
            case InputConstants.KEYCODE_DOWN -> KeyEvent.Key.DOWN;
            case InputConstants.KEYCODE_HOME -> KeyEvent.Key.HOME;
            case InputConstants.KEYCODE_END -> KeyEvent.Key.END;
            case InputConstants.KEYCODE_RETURN,InputConstants.KEYCODE_NUMPADENTER -> KeyEvent.Key.ENTER;
            case InputConstants.KEYCODE_SPACE -> KeyEvent.Key.SPACE;
            case InputConstants.KEYCODE_BACKSPACE -> KeyEvent.Key.BACKSPACE;
            case InputConstants.KEYCODE_DELETE -> KeyEvent.Key.DELETE;
            case InputConstants.KEYCODE_A -> KeyEvent.Key.A;
            case InputConstants.KEYCODE_C -> KeyEvent.Key.C;
            case InputConstants.KEYCODE_V -> KeyEvent.Key.V;
            case InputConstants.KEYCODE_X -> KeyEvent.Key.X;
            case InputConstants.KEYCODE_Z -> KeyEvent.Key.Z;
            case InputConstants.KEYCODE_Y -> KeyEvent.Key.Y;
            default -> KeyEvent.Key.OTHER;
        };
        return new KeyEvent(mapped, pressed, host.hasShiftDown(),
                host.hasControlDownWithQuirk() && !host.hasAltDown(), host.hasAltDown());
    }

    /** The cross-platform controls use 0/1/2 for primary/secondary/middle. */
    private static int pointerButton(int button) {
        return switch (button) {
            case InputConstants.MOUSE_BUTTON_LEFT -> 0;
            case InputConstants.MOUSE_BUTTON_RIGHT -> 1;
            case InputConstants.MOUSE_BUTTON_MIDDLE -> 2;
            default -> button;
        };
    }
}
