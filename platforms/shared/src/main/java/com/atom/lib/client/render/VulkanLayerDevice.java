// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Surface;
import java.util.function.Consumer;
import io.github.humbleui.skija.Canvas;

/** Implemented by the actual GUI device. No Vulkan types leak into the shared source set. */
interface VulkanLayerDevice {
    void checkLayerDevice();
    void beforeHostWork();
    DirectContext layerContext();
    /** A missing allocation (null) or a rejected image size is recoverable for cached layers. */
    Surface allocateLayerSurface(int width, int height);
    void paintLayer(Surface surface, Consumer<Canvas> painter);
}
