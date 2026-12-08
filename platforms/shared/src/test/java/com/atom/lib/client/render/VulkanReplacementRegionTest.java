// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class VulkanReplacementRegionTest {
    @Test void copiesTheSameHostTexelsAsTheFlippedShaderOnAnOddViewport() {
        var region = VulkanReplacementRegion.clip(1279, 719, 3, 401, 233, 430, 242);
        assertNotNull(region);
        assertEquals(401, region.left());
        assertEquals(233, region.top());
        assertEquals(427, region.right());
        assertEquals(240, region.bottom());
        assertEquals(1203, region.copyX());
        assertEquals(0, region.copyY());
        assertEquals(76, region.copyWidth());
        assertEquals(20, region.copyHeight());
        assertShaderSamplesStayInsideCopy(region);
    }

    @Test void clipsNegativeCoordinatesAndConvertsAnInteriorScissor() {
        var region = VulkanReplacementRegion.clip(1280, 720, 3, -10, 17, 11, 31);
        assertNotNull(region);
        assertEquals(0, region.left());
        assertEquals(0, region.copyX());
        assertEquals(627, region.copyY());
        assertEquals(33, region.copyWidth());
        assertEquals(42, region.copyHeight());
        assertShaderSamplesStayInsideCopy(region);
    }

    @Test void treatsEmptyAndOutOfRangeRegionsAsARequestForFullReplacement() {
        assertNull(VulkanReplacementRegion.clip(1279, 719, 3, 5, 8, 5, 10));
        assertNull(VulkanReplacementRegion.clip(1279, 719, 3, 432, 244, 450, 266));
        assertNull(VulkanReplacementRegion.clip(1279, 719, 3, 5, 10, 8, 6));
        assertNull(VulkanReplacementRegion.clip(1279, 719, 0, 5, 8, 6, 10));
        assertNull(VulkanReplacementRegion.clip(0, 719, 3, 5, 8, 6, 10));
    }

    private static void assertShaderSamplesStayInsideCopy(VulkanReplacementRegion region) {
        int width = region.framebufferWidth(), height = region.framebufferHeight(), scale = region.scale();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1;
        for (int y = region.top() * scale; y < Math.min(height, region.bottom() * scale); y++) {
            for (int x = region.left() * scale; x < Math.min(width, region.right() * scale); x++) {
                float u = (x + .5F) / width, v = (y + .5F) / height;
                int sampleX = (int) (u * width), sampleY = (int) ((1F - v) * height);
                minX = Math.min(minX, sampleX);
                minY = Math.min(minY, sampleY);
                maxX = Math.max(maxX, sampleX);
                maxY = Math.max(maxY, sampleY);
            }
        }
        assertEquals(region.copyX(), minX);
        assertEquals(region.copyY(), minY);
        assertEquals(region.copyX() + region.copyWidth() - 1, maxX);
        assertEquals(region.copyY() + region.copyHeight() - 1, maxY);
    }
}
