package com.mapcontrol.debugtools;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.mapcontrol.util.DiagJournal;

/**
 * Kümenin QNX katmanını ({@code ClusterApp}) gizleyen deneysel yolun emniyet ağı.
 *
 * <p>Katman gizliyken uygulama ölürse küme göstergesiz (ve maskesiz) kalır. Bu yüzden gizleme
 * bayrağı diske yazılır: süreç yeniden başladığında ({@link #onAppStart}) katman kendiliğinden geri
 * getirilir. Yalnız debug derlemede etkin; normal sürümde aynı adlı sınıf hiçbir şey yapmaz.
 */
public final class QnxLayerKeep {

    private static final String TAG = "QnxLayerKeep";
    private static final String PREFS = "QnxLayer";
    private static final String KEY_HIDDEN = "hidden";

    private QnxLayerKeep() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Katmanı gizle ve bunu kalıcı işaretle (süreç ölürse başlangıçta geri alınır). */
    public static void hide(Context context) {
        prefs(context).edit().putBoolean(KEY_HIDDEN, true).apply();
        run(context, false, "gizle");
    }

    /** Katmanı geri getir (elle ya da açılış emniyeti). */
    public static void restore(Context context) {
        prefs(context).edit().putBoolean(KEY_HIDDEN, false).apply();
        run(context, true, "geri al");
    }

    /** Süreç başlangıcı: katman biz gizlediysek geri getir. */
    public static void onAppStart(Context context) {
        if (!prefs(context).getBoolean(KEY_HIDDEN, false)) {
            return;
        }
        DiagJournal.event("qnxkatman", "başlangıçta katman geri alınıyor (önceki oturum gizlemiş)");
        restore(context);
    }

    private static void run(Context context, boolean visible, String why) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            String result;
            try {
                result = QnxScreenClient.clusterAppVisible(visible);
            } catch (Exception e) {
                result = "HATA " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            Log.i(TAG, why + " -> " + result);
            DiagJournal.event("qnxkatman", why + ": " + result.replace('\n', ' '));
        }, "qnx-layer").start();
    }
}
