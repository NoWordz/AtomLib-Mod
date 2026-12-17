package com.niuqu.atomlibstarter;

/** Screen-local time. Hold the exact displayed phase across pause and resume. */
final class OrbitClock {
    private static final long PERIOD = 12_000_000_000L;
    private long previous, elapsed;
    private boolean running, paused;

    double angle(long now) {
        if (!paused) {
            if (running) elapsed = (elapsed + (now - previous) % PERIOD) % PERIOD;
            previous = now;
            running = true;
        }
        return Math.PI * 2 * elapsed / PERIOD;
    }

    boolean paused() { return paused; }

    void toggle() {
        paused = !paused;
        running = false;
    }
}
