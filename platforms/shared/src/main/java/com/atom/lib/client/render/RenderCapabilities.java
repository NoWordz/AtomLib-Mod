// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

/** Device capabilities at the time of the query. GUI submission still requires a legal reservation. */
public record RenderCapabilities(Device device, boolean directMain, boolean glTarget, boolean gpuCache,
                                 boolean compositeGl, boolean guiLayer) {
    public enum Device { UNAVAILABLE, OPENGL, VULKAN }

    static final RenderCapabilities NONE = new RenderCapabilities(Device.UNAVAILABLE, false, false, false, false, false);
    static final RenderCapabilities DIRECT_GL = new RenderCapabilities(Device.OPENGL, true, true, true, true, false);
    static final RenderCapabilities GUI_GL = new RenderCapabilities(Device.OPENGL, false, true, true, true, true);
    static final RenderCapabilities GUI_VULKAN = new RenderCapabilities(Device.VULKAN, false, false, true, false, true);
}
