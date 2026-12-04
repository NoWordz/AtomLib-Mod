package com.atom.lib.client.render;

/** Switch for comparing the two lookup paths in one client. */
public final class SamplerLookupMode {
    private static volatile boolean enabled = !Boolean.getBoolean("atomlib.replay.legacySamplerLookup");

    private SamplerLookupMode() {}

    public static boolean enabled() {
        return enabled;
    }
}
