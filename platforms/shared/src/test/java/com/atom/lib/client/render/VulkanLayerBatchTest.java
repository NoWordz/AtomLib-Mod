// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VulkanLayerBatchTest {
    private final Object blur = new Object();
    private final Object overlay = new Object();
    private final Object other = new Object();
    private final List<String> commands = new ArrayList<>();
    private final List<List<Object>> returned = new ArrayList<>();
    private final VulkanLayerBatch<Object> batch = new VulkanLayerBatch<>(blur, overlay, () -> {
        commands.add("submit");
        return true;
    }, () -> commands.add("abandon"), outputs -> {
        returned.add(List.copyOf(outputs));
        commands.add("return");
    });

    private void paint(Object texture) {
        assertTrue(batch.beforeDraw(texture));
        batch.acquired(texture);
        batch.flushed();
    }

    @Test
    void distinctSurfacesSubmitOnceAndReturnTogether() {
        paint(blur);
        assertTrue(batch.isOverlay(overlay));
        assertTrue(commands.isEmpty());
        paint(overlay);

        batch.finish();

        assertEquals(List.of("submit", "return"), commands);
        assertEquals(List.of(List.of(blur, overlay)), returned);
        assertEquals(2, batch.acquiredCount());
        assertEquals(2, batch.flushedCount());
        assertEquals(1, batch.submitCount());
        assertEquals(1, batch.successfulSubmitCount());
        assertEquals(2, batch.returnedCount());
        assertEquals(1, batch.handoffCount());
        assertDoesNotThrow(batch::requireReturned);
        batch.finish();
        assertEquals(2, commands.size());
    }

    @Test
    void repeatedAndForeignTargetsFinishTheHeldWorkBeforeNativeAccess() {
        paint(blur);
        paint(blur);
        assertFalse(batch.beforeDraw(other));
        assertEquals(List.of("submit", "return", "submit", "return"), commands);
        assertEquals(List.of(List.of(blur), List.of(blur)), returned);
    }

    @Test
    void externalBoundarySplitsTwoIndependentPaints() {
        paint(blur);
        batch.finish();
        commands.add("host");
        paint(overlay);
        batch.finish();

        assertEquals(List.of("submit", "return", "host", "submit", "return"), commands);
        assertEquals(List.of(List.of(blur), List.of(overlay)), returned);
    }

    @Test
    void borrowedInputSurvivesBothOutputsAndReturnsAfterTheSingleSubmit() {
        var input = new Object();
        var group = new VulkanLayerBatch<>(blur, overlay, () -> {
            commands.add("submit");
            return true;
        }, () -> fail("valid batch abandoned"), (outputs, borrowed) -> {
            assertSame(input, borrowed);
            assertEquals(List.of(blur, overlay), outputs);
            commands.add("return");
        });
        group.acquired(blur);
        group.borrowedInput(input, () -> commands.add("close"));
        assertTrue(group.holdsInput(input));
        assertTrue(group.beforeDraw(overlay));
        group.acquired(overlay);
        assertTrue(commands.isEmpty());
        group.finish();
        assertEquals(List.of("submit", "return", "close"), commands);
        assertFalse(group.holdsInput(input));
    }

    @Test
    void rejectedBorrowedSubmitAbandonsBeforeHandingBackEitherImage() {
        var input = new Object();
        var group = new VulkanLayerBatch<>(blur, overlay, () -> {
            commands.add("reject");
            return false;
        }, () -> commands.add("abandon"), (outputs, borrowed) -> {
            assertSame(input, borrowed);
            assertEquals(List.of(blur), outputs);
            commands.add("return");
        });
        group.acquired(blur);
        group.borrowedInput(input, () -> commands.add("close"));
        assertThrows(IllegalStateException.class, group::finish);
        assertEquals(List.of("reject", "abandon", "return", "close"), commands);
        assertThrows(IllegalStateException.class, group::requireReturned);
    }

    @Test
    void painterFailureWithFlushedWorkReturnsImagesWithoutAbandoningContext() {
        var failure = new IllegalStateException("painter failed");
        var input = new Object();
        var group = new VulkanLayerBatch<>(blur, overlay, () -> {
            commands.add("submit");
            return true;
        }, () -> fail("a painter error cannot abandon a context with flushed work"),
                (outputs, borrowed) -> {
                    assertSame(input, borrowed);
                    assertEquals(List.of(blur), outputs);
                    commands.add("return");
                });
        assertSame(failure, assertThrows(IllegalStateException.class, () -> {
            try (group) {
                group.acquired(blur);
                group.borrowedInput(input, () -> commands.add("close"));
                group.flushed();
                throw failure;
            }
        }));
        assertDoesNotThrow(group::requireReturned);
        paint(overlay);
        assertDoesNotThrow(batch::finish);
        assertEquals(List.of("submit", "return", "close", "submit", "return"), commands);
    }

    @Test
    void rejectedSubmitDiscardsGaneshWorkBeforeReturningImages() {
        var failing = new VulkanLayerBatch<>(blur, overlay, () -> {
            commands.add("rejected");
            return false;
        }, () -> commands.add("abandon"), outputs -> {
            returned.add(List.copyOf(outputs));
            commands.add("return");
        });
        failing.acquired(blur);
        failing.flushed();

        assertThrows(IllegalStateException.class, failing::finish);
        failing.finish();

        assertEquals(List.of("rejected", "abandon", "return"), commands);
        assertEquals(List.of(List.of(blur)), returned);
        assertEquals(1, failing.submitCount());
        assertEquals(0, failing.successfulSubmitCount());
        assertEquals(1, failing.returnedCount());
    }

    @Test
    void unknownGaneshStateDoesNotHandBackImagesIfDiscardFails() {
        var failure = new IllegalArgumentException("submit failed");
        var discard = new IllegalStateException("abandon failed");
        var failing = new VulkanLayerBatch<>(blur, overlay, () -> { throw failure; },
                () -> { throw discard; }, outputs -> fail("unknown ownership"));
        failing.acquired(blur);

        assertSame(failure, assertThrows(IllegalArgumentException.class, failing::finish));
        assertArrayEquals(new Throwable[] {discard}, failure.getSuppressed());
        assertEquals(0, failing.returnedCount());
        assertThrows(IllegalStateException.class, failing::requireReturned);
    }

    @Test
    void aHostHandoffFailureCannotBeMistakenForACompletedBatch() {
        var failure = new IllegalArgumentException("return failed");
        var failing = new VulkanLayerBatch<>(blur, overlay, () -> true,
                () -> fail("a successful Skija submit must not be abandoned"), outputs -> { throw failure; });
        failing.acquired(blur);
        assertSame(failure, assertThrows(IllegalArgumentException.class, failing::finish));
        assertEquals(1, failing.successfulSubmitCount());
        assertEquals(0, failing.returnedCount());
        assertThrows(IllegalStateException.class, failing::requireReturned);
    }

    @Test
    void flushFailureDiscardsAndKeepsReturnFailureSuppressed() {
        var failure = new IllegalArgumentException("flush failed");
        var cleanup = new IllegalStateException("return failed");
        var failing = new VulkanLayerBatch<>(blur, overlay, () -> fail("must not submit failed recording"),
                () -> commands.add("abandon"), outputs -> { throw cleanup; });
        failing.acquired(blur);

        failing.abort(failure);
        failing.finish();

        assertEquals(List.of("abandon"), commands);
        assertArrayEquals(new Throwable[] {cleanup}, failure.getSuppressed());
        assertEquals(0, failing.returnedCount());
        assertThrows(IllegalStateException.class, failing::requireReturned);
    }
}
