// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.Objects;

/** Publication state for a single owned GUI image, with one reservation at a time. */
final class VulkanRetainedInk {
    private Object requested;
    private Object published;
    private Object publishedContent;
    private boolean hostCopied;

    void reserve(Object key) {
        if (!Objects.equals(key, published)) {
            published = null;
            publishedContent = null;
        }
        requested = key;
        hostCopied = false;
    }

    boolean canReuse() {
        return requested != null && !hostCopied && requested.equals(published);
    }

    boolean canReuse(Object content) {
        return content != null && canReuse() && content.equals(publishedContent);
    }

    void hostCopied() {
        hostCopied = true;
    }

    /** Any attempt to write replaces the old image, including a failed one. */
    boolean beginDraw() {
        published = null;
        publishedContent = null;
        return requested != null && hostCopied;
    }

    void submitted() {
        submitted(null);
    }

    void submitted(Object content) {
        published = requested;
        publishedContent = content;
    }

    void invalidate() {
        reserve(null);
    }
}
