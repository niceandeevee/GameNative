package com.winlator.fexcore;

import androidx.annotation.NonNull;

public class FEXCorePreset {
    public static final String STABILITY = "STABILITY";
    public static final String COMPATIBILITY = "COMPATIBILITY";
    public static final String INTERMEDIATE = "INTERMEDIATE";
    public static final String PERFORMANCE = "PERFORMANCE";
    public static final String EXTREME = "EXTREME";
    public static final String DENUVO = "DENUVO";
    public static final String CUSTOM = "CUSTOM";
    // Per-container x87 precision: leave the preset's X87ReducedPrecision, or override it.
    public static final String X87_PRESET = "preset";
    public static final String X87_REDUCED = "reduced";
    public static final String X87_FULL = "full";
    public static final String[] X87_PRECISIONS = {X87_PRESET, X87_REDUCED, X87_FULL};
    public final String id;
    public final String name;

    public FEXCorePreset(String id, String name) {
        this.id = id;
        this.name = name;
    }

    public static String normalizeX87Precision(String precision) {
        if (X87_REDUCED.equals(precision) || X87_FULL.equals(precision)) return precision;
        return X87_PRESET;
    }

    /** The FEX_X87REDUCEDPRECISION value for this override, or null to keep the preset's. */
    public static String x87ReducedPrecisionValue(String precision) {
        switch (normalizeX87Precision(precision)) {
            case X87_REDUCED: return "1";
            case X87_FULL: return "0";
            default: return null;
        }
    }

    public boolean isCustom() {
        return id.startsWith(CUSTOM);
    }

    @NonNull
    @Override
    public String toString() {
        return name;
    }
}
