package com.supernesdroid;

public final class SnesCore {
    static {
        System.loadLibrary("snesdroid");
    }

    public static final int BTN_B = 1 << 0;
    public static final int BTN_Y = 1 << 1;
    public static final int BTN_SELECT = 1 << 2;
    public static final int BTN_START = 1 << 3;
    public static final int BTN_UP = 1 << 4;
    public static final int BTN_DOWN = 1 << 5;
    public static final int BTN_LEFT = 1 << 6;
    public static final int BTN_RIGHT = 1 << 7;
    public static final int BTN_A = 1 << 8;
    public static final int BTN_X = 1 << 9;
    public static final int BTN_L = 1 << 10;
    public static final int BTN_R = 1 << 11;

    public static final int MEM_SAVE_RAM = 0;
    public static final int MEM_SYSTEM_RAM = 2;

    public static final int CORE_SNES9X = 0;
    public static final int CORE_MESEN2 = 1;

    private SnesCore() {}

    public static native void nativeSetCore(int coreId);
    public static native int nativeGetCore();
    public static native void nativeInit(String saveDir);
    public static native boolean nativeLoadRom(byte[] romData, String romName);
    public static native int nativeRunFrame(int[] outPixels, int[] outDims);
    public static native int nativeRunFrameStep(int[] outDims);
    public static native boolean nativeCopyFrameToBitmap(android.graphics.Bitmap outBitmap);
    public static native boolean nativeIsRgb565();
    public static native double nativeGetTargetFps();
    public static native int nativeGetAudioSamples(short[] outAudio);
    public static native void nativeSetInput(int port, int mask);
    public static native void nativeReset();
    public static native void nativeUnload();
    public static native boolean nativeSaveState(String path);
    public static native boolean nativeLoadState(String path);
    public static native int nativeGetMemorySize(int memId);
    public static native int nativeReadMemory(int memId, int offset, byte[] outBuf);
    public static native void nativeCheatReset();
    public static native void nativeCheatSet(int index, boolean enabled, String code);
    public static native void nativeSetXbrzFilter(int factor);
}
