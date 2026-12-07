package com.mapcontrol.debugtools;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Küme alanı testi, yalnız adb'den (DUMP izni):
 * {@code am broadcast -n <paket>/com.mapcontrol.debugtools.NaviAreaProbeReceiver --es mode mirror|log}
 * veya {@code --ei send 9|10|0 [--ei perspective 0..3]}.
 *
 * <p>Küme HMI katmanı (oval maske) denemeleri: {@code --ei qnxvis 0|1} katmanı gizle/göster,
 * {@code --es qnxcmd "<kabuk komudu>"} ham komut, {@code --ez qnxlist true} pencere listesi.
 * Üçü de QNX ekran yöneticisine gider ({@link QnxScreenClient}); ağ işi arka iş parçacığında.
 */
public final class NaviAreaProbeReceiver extends BroadcastReceiver {

    private static final String TAG = "QnxScreen";

    @Override
    public void onReceive(Context context, Intent intent) {
        NaviAreaProbe.start(context);
        String mode = intent.getStringExtra("mode");
        if (mode != null) {
            NaviAreaProbe.setMirror("mirror".equals(mode));
        }
        if (intent.hasExtra("overlay")) {
            TestPatternOverlay.set(context.getApplicationContext(), intent.getBooleanExtra("overlay", false));
        }
        if (intent.hasExtra("send")) {
            NaviAreaProbe.sendNow(intent.getIntExtra("send", NaviAreaPlan.NONE), intent.getIntExtra("perspective", 0));
        }
        if (intent.hasExtra("qnxvis")) {
            if (intent.getIntExtra("qnxvis", 1) == 0) {
                QnxLayerKeep.hide(context);
            } else {
                QnxLayerKeep.restore(context);
            }
        }
        if (intent.hasExtra("qnxlist")) {
            qnx("screen envanteri", QnxScreenClient::inventory);
        }
        if (intent.hasExtra("theme")) {
            ClusterThemeProbe.send(intent.getIntExtra("theme", 2));
        }
        String raw = intent.getStringExtra("qnxcmd");
        if (raw != null && !raw.trim().isEmpty()) {
            qnx("ham komut: " + raw, () -> QnxScreenClient.run(raw));
        }
        // Tanılama: LIST argümanını hiç sarmalamadan, olduğu gibi gönderir (format denemesi için).
        String rawList = intent.getStringExtra("qnxraw");
        if (rawList != null) {
            qnx("ham LIST: [" + rawList + "]", () -> QnxScreenClient.rawList(rawList));
        }
    }

    private interface Call {
        String run() throws Exception;
    }

    private static void qnx(String what, Call call) {
        new Thread(() -> {
            String result;
            try {
                result = call.run();
            } catch (Exception e) {
                result = "HATA " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            android.util.Log.i(TAG, what + " -> " + result);
            com.mapcontrol.util.DiagJournal.event("qnx", what + " -> " + result);
        }, "qnx-screen").start();
    }
}
