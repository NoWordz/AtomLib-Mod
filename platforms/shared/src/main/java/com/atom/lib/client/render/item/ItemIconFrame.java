package com.atom.lib.client.render.item;
import com.atom.lib.controls.ControlIcon;
import com.atom.lib.client.render.BorrowedFrame;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.*;
import java.util.*;
/** One synchronous frame of borrowed icons. Close after the bridge's drawFrame returns. */
public final class ItemIconFrame implements AutoCloseable {
    final ItemIconAtlas owner; final long generation; Image image;
    private final Runnable checkOwnedFrame;
    private final Runnable releaseOwnedFrame;
    private final Map<String,ItemIconAtlas.Tile> tiles;
    private final Object pixelIdentity;
    private final boolean borrowInFrame;
    boolean closed;
    ItemIconFrame(ItemIconAtlas owner, long generation, Image image, List<ItemIconAtlas.Tile> tiles,
                  Object pixelIdentity, boolean borrowInFrame) {
        this(owner, generation, image, tiles, pixelIdentity, borrowInFrame, null, null);
    }

    ItemIconFrame(Image image, List<ItemIconAtlas.Tile> tiles, Object pixelIdentity,
                  Runnable checkOwnedFrame, Runnable releaseOwnedFrame) {
        this(null, 0L, image, tiles, pixelIdentity, false, checkOwnedFrame, releaseOwnedFrame);
    }

    private ItemIconFrame(ItemIconAtlas owner, long generation, Image image, List<ItemIconAtlas.Tile> tiles,
                          Object pixelIdentity, boolean borrowInFrame, Runnable checkOwnedFrame, Runnable releaseOwnedFrame) {
        this.owner = owner;
        this.generation = generation;
        this.image = image;
        this.pixelIdentity = pixelIdentity;
        this.borrowInFrame = borrowInFrame;
        this.checkOwnedFrame = checkOwnedFrame;
        this.releaseOwnedFrame = releaseOwnedFrame;
        var map = new LinkedHashMap<String, ItemIconAtlas.Tile>();
        for (var tile : tiles) map.put(tile.key(), tile);
        this.tiles = Map.copyOf(map);
    }
    /** Equality by identity certifies unchanged pixels for an independent copy. Null means dynamic. */
    public Object pixelIdentity() {
        check();
        return pixelIdentity;
    }

    /** Attach the icon batch to this synchronous Skija paint, if it was prepared for deferred borrowing. */
    public void paintInFrame(BorrowedFrame borrowed, Runnable paint) {
        check();
        if (borrowInFrame) owner.paintInFrame(this, borrowed, paint);
        else paint.run();
    }

    public ControlIcon icon(String key){check();var tile=tiles.get(key);if(tile==null)throw new IllegalArgumentException("Unknown item icon key: "+key);
        return (canvas,bounds,opacity)->{check();if(tile.empty())return;
            if (image == null) throw new IllegalStateException("No active texture for this item frame");
            if(!Float.isFinite(opacity)||opacity<0||opacity>1)throw new IllegalArgumentException("Invalid icon opacity");
            try(var paint=new Paint().setAlphaf(opacity)){canvas.drawImageRect(image,io.github.humbleui.types.Rect.makeXYWH(tile.x(),tile.y(),tile.size(),tile.size()),io.github.humbleui.types.Rect.makeXYWH(bounds.x(),bounds.y(),bounds.width(),bounds.height()),paint,true);}
        };
    }
    private void check() {
        if (closed) throw new IllegalStateException("Item icon frame is expired");
        if (owner == null) checkOwnedFrame.run();
        else {
            owner.checkHandle();
            if (generation != owner.generation()) throw new IllegalStateException("Item icon frame is expired");
        }
    }

    public void close() {
        if (closed) return;
        if (owner != null) owner.release(this);
        else {
            check();
            closed = true;
            image = null;
            releaseOwnedFrame.run();
        }
    }
}
