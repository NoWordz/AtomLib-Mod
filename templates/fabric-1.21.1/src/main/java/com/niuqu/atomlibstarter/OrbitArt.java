package com.niuqu.atomlibstarter;

import com.atom.lib.design.material.SurfaceStyle;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Font;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.types.RRect;
import java.util.List;
import static com.atom.lib.design.material.SurfaceStyle.*;

/** The two snapshots contain every changing input to their respective cached painters. */
final class OrbitArt {
    record Sky(String title, String satellite, String close) {}
    record Controls(boolean paused, String action, String key) {}

    private static final SurfaceStyle SKY = new SurfaceStyle(
            new LinearGradient(120, List.of(new Stop(0, 0xff243863), new Stop(1, 0xff10182f))),
            Corners.all(16), new Border(1, 0xff35496d), List.of());
    private static final SurfaceStyle BAR = SurfaceStyle.solid(0xff192743, 12);
    private static final float RX = 104, RY = 43;
    private static final int MINT = 0xff7de4d4, PAPER = 0xfff1f7ff;
    private final Font heading, label;

    OrbitArt(Font heading, Font label) {
        this.heading = heading;
        this.label = label;
    }

    void sky(Canvas c, Rect bounds, Sky sky) {
        SKY.paint(c, bounds);
        SKY.clip(c, bounds, local -> {
            local.scale(bounds.width()/364, bounds.height()/162);
            try (var p = new Paint().setAntiAlias(true)) {
                for (int i = 0; i < 54; i++) {
                    float x = 7 + i*137 % 349, y = 7 + i*i*13 % 148;
                    local.drawCircle(x, y, i%5 == 0 ? 1.2f : .65f, p.setColor(0x729cbce9));
                }
                local.drawString(sky.title(), 18, 29, heading, p.setColor(PAPER));
                local.drawString(sky.close(), 346-label.measureTextWidth(sky.close()), 26, label, p.setColor(0xffc2d4ec));
                local.drawCircle(22, 140, 3, p.setColor(MINT));
                local.drawString(sky.satellite(), 32, 145, label, p.setColor(0xffc2d4ec));

                orbitSpace(local);
                local.drawOval(io.github.humbleui.types.Rect.makeXYWH(-RX,-RY,2*RX,2*RY),
                        p.setStroke(true).setStrokeWidth(1).setColor(0x785b9ed5));
                local.drawCircle(0,0,39,p.setStroke(false).setColor(0x184a95f1));
                local.drawCircle(0,0,32,p.setColor(0xff86caff));
                local.clipRRect(RRect.makeXYWH(-32,-32,64,64,32),true);
                local.drawCircle(10,10,38,p.setColor(0xff4479d2));
                local.drawCircle(16,21,35,p.setColor(0xff294b92));
                for (int i = 0; i < 4; i++)
                    local.drawRRect(RRect.makeXYWH(-40+i*12,-18+i*10,40,4,2),p.setColor(0x8891dfed));
            }
        });
    }

    private static void orbitSpace(Canvas c) {
        c.translate(196, 86);
        c.rotate(-14);
    }

    /** Dynamic painter in logical page coordinates. Use the same orbit transform as the static layer. */
    static void satellite(Canvas c, Rect box, double angle) {
        if (box.width() == 0 || box.height() == 0) return;
        c.translate(box.x(), box.y());
        c.scale(box.width()/364, box.height()/162);
        orbitSpace(c);
        try (var p = new Paint().setAntiAlias(true)) {
            for (int i = 1; i <= 10; i++) {
                double t = angle - i*.07;
                c.drawCircle((float)(RX*Math.cos(t)), (float)(RY*Math.sin(t)), 1.6f-i*.08f,
                        p.setColor(MINT).setAlphaf(1-i*.085f));
            }
            c.translate((float)(RX*Math.cos(angle)), (float)(RY*Math.sin(angle)));
            c.rotate((float)Math.toDegrees(Math.atan2(RY*Math.cos(angle), -RX*Math.sin(angle))));
            c.drawCircle(0,0,15,p.setColor(0x227de4d4));
            c.drawLine(-12,0,12,0,p.setStrokeWidth(2).setColor(PAPER));
            for (int x : new int[]{-14, 6}) {
                c.drawRRect(RRect.makeXYWH(x,-4,8,8,1),p.setColor(MINT));
                c.drawLine(x+4,-4,x+4,4,p.setStrokeWidth(1).setColor(0xff377793));
            }
            c.drawRRect(RRect.makeXYWH(-4,-6,8,12,2),p.setColor(0xffffc383));
        }
    }

    void controls(Canvas c, Rect bounds, Controls controls) {
        BAR.paint(c,bounds);
        try (var p = new Paint().setAntiAlias(true)) {
            float y = bounds.height()/2;
            if (controls.paused()) {
                try (var builder = new PathBuilder();
                     var play = builder.moveTo(18,y-7).lineTo(29,y).lineTo(18,y+7).closePath().detach()) {
                    c.drawPath(play,p.setColor(MINT));
                }
            } else {
                c.drawRRect(RRect.makeXYWH(18,y-6,4,12,1),p.setColor(MINT));
                c.drawRRect(RRect.makeXYWH(25,y-6,4,12,1),p);
            }
            c.drawString(controls.action(),40,y+5,label,p.setColor(PAPER));
            float keyWidth = label.measureTextWidth(controls.key()) + 20;
            float x = bounds.width()-keyWidth-14;
            c.drawRRect(RRect.makeXYWH(x,y-12,keyWidth,24,6),p.setColor(0xff304566));
            c.drawString(controls.key(),x+10,y+5,label,p.setColor(PAPER));
        }
    }
}
