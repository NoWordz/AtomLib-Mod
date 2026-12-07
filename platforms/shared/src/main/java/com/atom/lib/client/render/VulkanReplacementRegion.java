// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

/** The vanilla GUI scissor and the matching host rectangle sampled by the Vulkan replacement shader. */
record VulkanReplacementRegion(int framebufferWidth, int framebufferHeight, int scale,
                               int left, int top, int right, int bottom) {
    static VulkanReplacementRegion clip(int width, int height, int scale,
                                        int left, int top, int right, int bottom) {
        if (width <= 0 || height <= 0 || scale <= 0) return null;
        int guiWidth = 1 + (width - 1) / scale;
        int guiHeight = 1 + (height - 1) / scale;
        left = Math.max(0, left);
        top = Math.max(0, top);
        right = Math.min(guiWidth, right);
        bottom = Math.min(guiHeight, bottom);
        if (left >= right || top >= bottom) return null;
        return new VulkanReplacementRegion(width, height, scale, left, top, right, bottom);
    }

    int copyX() {
        return left * scale;
    }

    int copyY() {
        // The shader samples the host at (u, 1 - v). Its Y range matches the vanilla
        // scissor handed to the render pass, including the odd final GUI unit.
        return framebufferHeight - pixelEdge(bottom, framebufferHeight);
    }

    int copyWidth() {
        return pixelEdge(right, framebufferWidth) - copyX();
    }

    int copyHeight() {
        return pixelEdge(bottom, framebufferHeight) - top * scale;
    }

    private int pixelEdge(int guiEdge, int dimension) {
        return (int) Math.min((long) guiEdge * scale, dimension);
    }
}
