// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import java.util.Objects;
import net.minecraft.world.item.ItemStack;

/** Immutable snapshot of the native stack, including count and components. */
public record ItemIconRequest(String key, ItemStack stack, int pixelSize) {
    public ItemIconRequest {
        if (key == null || key.isBlank() || pixelSize <= 0) {
            throw new IllegalArgumentException("Invalid item icon request");
        }
        stack = Objects.requireNonNull(stack).copy();
    }

    /** Entry point for consumers compiling against a differently mapped Minecraft artifact. */
    public static ItemIconRequest fromNativeStack(String key, Object value, int pixelSize) {
        if (!(value instanceof ItemStack stack)) {
            throw new IllegalArgumentException("Expected this platform's native ItemStack");
        }
        return new ItemIconRequest(key, stack, pixelSize);
    }

    @Override public ItemStack stack() {
        return stack.copy();
    }
}
