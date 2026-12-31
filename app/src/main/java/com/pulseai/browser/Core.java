package com.pulseai.browser;

import java.nio.charset.StandardCharsets;

/** The Blood search core. If it cannot run, the input is passed through unchanged. */
final class Core {
    static final int RANK = 0, PASSAGES = 1, SIMPLIFY = 2, RESOLVE = 3, EXTERNAL = 4,
            HEALTH = 5, UPDATE = 6, NEXT_TAB = 7, PAGE = 8,
            LINKS = 9, ROBOTS = 10, FIND = 11;
    private static final boolean LOADED = load();

    private Core() {}

    private static boolean load() {
        try {
            System.loadLibrary("pulse");
            return true;
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    private static native byte[] call(int op, byte[] input);

    static boolean working() {
        return "blood".equals(run(SIMPLIFY, "the blood"));
    }

    /** Returns null when the core is unavailable or stopped with an error. */
    static String run(int op, String input) {
        if (!LOADED) return null;
        byte[] out = call(op, input.getBytes(StandardCharsets.UTF_8));
        return out == null ? null : new String(out, StandardCharsets.UTF_8);
    }
}
