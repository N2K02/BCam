package com.bcam.app;

/** Optional native implementation; callers retain their checked Kotlin fallback. */
public final class NativeApp {
    private NativeApp() {}
    public static final boolean AVAILABLE;
    static { boolean ok; try { System.loadLibrary("n2k02_app_native"); ok = true; }
        catch (LinkageError | SecurityException e) { ok = false; } AVAILABLE = ok; }
    /** Android Bitmap; opaque sRGB fast path only. Host and unsupported formats return -1. */
    public static native int packBitmap(Object bitmap, java.nio.ByteBuffer output);
    public static native int packRgb(int[] pixels, java.nio.ByteBuffer output);
    public static native int rankVideo(int[] ids, float[] scores, int[] counts, int[] brightness, int[] result);
    public static native int filterDetections(float[] kinds, float[] scores, float count, int classes, int[] out);
}
