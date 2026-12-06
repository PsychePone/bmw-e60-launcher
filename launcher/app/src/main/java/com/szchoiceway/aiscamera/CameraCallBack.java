package com.szchoiceway.aiscamera;

/** Sygnatura wymagana przez libcamera_utils.so (EventCenter KSW) przy rejestracji metod natywnych. */
public interface CameraCallBack {
    void onDataReceived(int index, byte[] data);
}
