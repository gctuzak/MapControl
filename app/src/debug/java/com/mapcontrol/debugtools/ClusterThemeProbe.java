package com.mapcontrol.debugtools;

import android.os.Bundle;
import android.util.Log;

import com.desaysv.ivi.vdb.client.VDBus;
import com.desaysv.ivi.vdb.event.VDEvent;
import com.desaysv.ivi.vdb.event.id.vehicle.VDEventVehicleHal;
import com.desaysv.ivi.vdb.event.id.vehicle.VDKeyVehicleHal;

/**
 * Küme temasını head-unit'ten değiştirir (araçtaki menüye gitmeden).
 *
 * <p>OEM yol: tema değişimi VDBus VEHICLE_HAL kanalından {@code SV_DISPATCH_RADIO_REQUEST_INFO}
 * (17427) olayı ile {@code IntVector = {93, tema}} gönderiliyor; ayrıca
 * {@code Settings.System "cluster_theme"} yazılıyor. Burada yalnız çalışma anı olayı gönderilir,
 * ayar yazılmaz (kontak döngüsünde eski tema geri gelir).
 *
 * <p>Yalnız debug derlemede, adb kabuğundan ({@code android.permission.DUMP}). Oval maskenin hangi
 * temada dikdörtgen/tam ekran olduğunu denemek için; bilinen değerler 1..3, mevcut tema 2.
 */
final class ClusterThemeProbe {

    private static final String TAG = "ClusterThemeProbe";

    /** Tema gönderim komudu (OEM VehicleHalUtil: SV_DISPATCH_RADIO_REQUEST_INFO + {93, tema}). */
    private static final int DISPATCH_CLUSTER_THEME = 93;

    static final int MIN_THEME = 1;
    static final int MAX_THEME = 3;

    private ClusterThemeProbe() {
    }

    static boolean isKnown(int theme) {
        return theme >= MIN_THEME && theme <= MAX_THEME;
    }

    static void send(int theme) {
        if (!isKnown(theme)) {
            Log.i(TAG, "bilinmeyen tema, gönderilmedi: " + theme);
            return;
        }
        try {
            Bundle payload = new Bundle();
            payload.putIntArray(VDKeyVehicleHal.INT_VECTOR, new int[]{DISPATCH_CLUSTER_THEME, theme});
            VDBus.getDefault().set(new VDEvent(VDEventVehicleHal.SV_DISPATCH_RADIO_REQUEST_INFO, payload));
            Log.i(TAG, "tema gönderildi: " + theme);
        } catch (Throwable t) {
            Log.i(TAG, "tema gönderilemedi: " + theme + " " + t);
        }
    }
}
