// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VulkanRetainedInkTest {
    @Test void usesOnlyAnExactSuccessfullyPublishedPaintAcrossReservations() {
        var ink = new VulkanRetainedInk();
        ink.reserve("shortcut:position-1");
        assertFalse(ink.canReuse());
        ink.hostCopied();
        assertTrue(ink.beginDraw());
        assertFalse(ink.canReuse());
        ink.submitted();

        ink.reserve(new String("shortcut:position-1"));
        assertTrue(ink.canReuse());
        ink.hostCopied();
        assertFalse(ink.canReuse(), "the cached presentation itself consumes the reservation");
        ink.reserve("shortcut:position-2");
        assertFalse(ink.canReuse());
    }

    @Test void aForeignReservationAndAnUnfinishedWriteCannotReviveOlderInk() {
        var ink = new VulkanRetainedInk();
        ink.reserve("stable");
        ink.hostCopied();
        assertTrue(ink.beginDraw());
        ink.submitted();

        ink.reserve(null);
        ink.reserve("stable");
        assertFalse(ink.canReuse());
        ink.hostCopied();
        assertTrue(ink.beginDraw());

        // Failure before successful submission/hand-back never publishes this write.
        ink.reserve("stable");
        assertFalse(ink.canReuse());
        ink.hostCopied();
        assertTrue(ink.beginDraw());
        ink.submitted();
        ink.invalidate();
        ink.reserve("stable");
        assertFalse(ink.canReuse());
    }
    @Test void deferredInkRequiresTheActualPublishedContentAndItsOwner() {
        var ink = new VulkanRetainedInk();
        ink.reserve("chat slot proprietor");
        assertFalse(ink.canReuse("first painted rows"));
        ink.hostCopied();
        assertTrue(ink.beginDraw());
        ink.submitted("first painted rows");

        ink.reserve("chat slot proprietor");
        assertTrue(ink.canReuse("first painted rows"));
        assertFalse(ink.canReuse("different rows"));
        assertFalse(ink.canReuse(null));

        ink.reserve("different proprietor");
        assertFalse(ink.canReuse("first painted rows"));
        ink.reserve("chat slot proprietor");
        assertFalse(ink.canReuse("first painted rows"));
    }

}
