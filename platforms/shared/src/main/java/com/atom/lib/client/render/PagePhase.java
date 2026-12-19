// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Timespan;

/**
 * Wall time for one page operation. Callback times are subsets of this event, not additional
 * GL passes. A failed callback still counts, but only completed presentations return a path.
 */
@Name("com.atomlib.PagePhase")
@Label("AtomLib page phase")
@Category("AtomLib")
@StackTrace(false)
@Enabled(false)
final class PagePhase extends Event {
    private static final EventType TYPE = EventType.getEventType(PagePhase.class);

    String host;
    int hostIdentity;
    String page;
    int pageIdentity;
    String phase;
    private transient long started;
    @Timespan(Timespan.NANOSECONDS) long elapsedNanos;
    @Timespan(Timespan.NANOSECONDS) long layoutNanos;
    @Timespan(Timespan.NANOSECONDS) long buildNanos;
    @Timespan(Timespan.NANOSECONDS) long dynamicNanos;
    @Timespan(Timespan.NANOSECONDS) long regionNanos;
    // Exclusive of the region painter and each other. These measure wall time at API boundaries.
    @Timespan(Timespan.NANOSECONDS) long cacheNanos;
    @Timespan(Timespan.NANOSECONDS) long rasterNanos;
    @Timespan(Timespan.NANOSECONDS) long borrowNanos;
    @Timespan(Timespan.NANOSECONDS) long compositeNanos;
    int dynamicCalls;
    int regionCalls;
    int cacheDraws;
    int replays;
    int directDraws;
    boolean success;

    static PagePhase start(RenderHost host, PageRenderer page, String label, String phase) {
        if (!TYPE.isEnabled()) return null;
        var event = new PagePhase();
        event.host = host.modId;
        event.hostIdentity = System.identityHashCode(host);
        event.page = label;
        event.pageIdentity = System.identityHashCode(page);
        event.phase = phase;
        event.begin();
        event.started = System.nanoTime();
        return event;
    }

    // JFR ticks can have a different time base from the nanoTime phase counters.
    void finish() {
        elapsedNanos = System.nanoTime() - started;
        commit();
    }

    void presented(PaintCache.Path path) {
        switch (path) {
            case LAYER -> cacheDraws++;
            case REPLAY -> replays++;
            case DIRECT -> directDraws++;
        }
    }
}
