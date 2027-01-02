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
    /** Raw 8×25 model tensors, count and brightness; one reusable batch per video. */
    public static native int rankModelVideo(float[] kinds, float[] scores, float[] counts, int[] brightness, int frames, int[] classes, int[] result);
    public static native int rankFacets(int[] ids,int[] rows,int keys,int darkId,int[] result);
    public static native long[] sampleTimes(long durationMs);
    public static native int rankVideo(int[] ids, float[] scores, int[] counts, int[] brightness, int[] result);
    public static native int filterDetections(float[] kinds, float[] scores, float count, int classes, int[] out);
    public static native int recordPlan(long freeBytes, long bits, int battery, boolean present, boolean plugged, int heat);
    public static native long recordStorage(long freeBytes, long bits);
    public static native long recordRemaining(long start, int minutes, long now);
    public static native int recordBitrate(int width, int height, int fps, int quality, boolean hevc);
    public static native long recordQuality(int resolution, int fps, int quality, int level);
    public static native long recordSegment(long bits, int minutes);
}
