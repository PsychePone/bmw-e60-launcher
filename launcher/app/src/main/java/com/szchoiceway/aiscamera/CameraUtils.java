package com.szchoiceway.aiscamera;

import android.view.Surface;

/**
 * Kamera radia KSW przez Qualcomm AIS (usługa vendor.fibo.multicamera) – ta sama droga co fabryczny ekran cofania
 * w EventCenter. Camera2 na radiu nie widzi żadnej kamery.
 *
 * libcamera_utils.so to biblioteka JNI z EventCenter (lib/arm64-v8a); w JNI_OnLoad rejestruje metody dla klasy
 * o tej dokładnie nazwie i sygnaturach, a sama woła systemową /system/lib64/libais_camera.so (na liście bibliotek
 * publicznych, więc dostępną dla zwykłej aplikacji). Kolejność jak w EventCenter (MipiCameraUtil):
 * setSurface(surface, indeks) → openCamera(0) (blokuje ~1,7 s – wątek w tle); zamknięcie: closeCamera() → deleteSurface(indeks).
 * Cofanie w EventCenter: cameraId 0, surfaceIndex 1 (log z radia 21.11.2026). Tylko arm64 (radio).
 */
public final class CameraUtils {
    public static final int CCAM_MIPI_DEV_ALL = 0;
    private static boolean loaded;

    static {
        try { System.loadLibrary("camera_utils"); loaded = true; } catch (Throwable t) { loaded = false; }
    }

    private CameraUtils() {}

    public static boolean available() { return loaded; }

    public static native void adjustColors(int a, int b, float c, float d, float e, float f);
    public static native void closeCamera();
    public static native void deleteSurface(int index);
    public static native int getFrameCount(int index);
    public static native int openCamera(int cameraId);
    public static native void setDataCallBack(CameraCallBack cb);
    public static native void setSurface(Surface surface, int index);
}
