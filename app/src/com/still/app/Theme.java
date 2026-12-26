package com.still.app;

import android.content.Context;
import android.graphics.Typeface;

/** Design tokens: one place for colour, type and metric constants. */
final class Theme {

    static float d = 3f;

    static void init(Context c) {
        d = c.getResources().getDisplayMetrics().density;
    }

    static int dp(float v) {
        return Math.round(v * d);
    }

    static float dpf(float v) {
        return v * d;
    }

    /* ---- surfaces ---- */
    static final int BG = 0xFF070708;
    static final int GLASS = 0x0FFFFFFF;
    static final int GLASS_MID = 0x16FFFFFF;
    static final int GLASS_HI = 0x26FFFFFF;
    static final int HAIR = 0x1FFFFFFF;
    static final int HAIR_SOFT = 0x14FFFFFF;

    /* ---- ink ---- */
    static final int TEXT = 0xF2FFFFFF;
    static final int TEXT_DIM = 0x8CFFFFFF;
    static final int TEXT_FAINT = 0x4DFFFFFF;
    static final int INK_ON_LIGHT = 0xF0000000;

    private static Typeface thin, light, reg, med, mono;

    static Typeface thin() {
        if (thin == null) thin = Typeface.create("sans-serif-thin", Typeface.NORMAL);
        return thin;
    }

    static Typeface light() {
        if (light == null) light = Typeface.create("sans-serif-light", Typeface.NORMAL);
        return light;
    }

    static Typeface reg() {
        if (reg == null) reg = Typeface.create("sans-serif", Typeface.NORMAL);
        return reg;
    }

    static Typeface med() {
        if (med == null) med = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        return med;
    }

    static Typeface mono() {
        if (mono == null) mono = Typeface.create("monospace", Typeface.NORMAL);
        return mono;
    }
}
