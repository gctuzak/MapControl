package com.mapcontrol.debugtools;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.desaysv.ivi.vdb.client.VDBus;
import com.desaysv.ivi.vdb.client.bind.VDServiceDef;
import com.desaysv.ivi.vdb.client.bind.VDThreadType;
import com.desaysv.ivi.vdb.client.listener.VDBindListener;
import com.desaysv.ivi.vdb.IVDBusNotify;
import com.desaysv.ivi.vdb.event.VDEvent;
import com.desaysv.ivi.vdb.event.id.cabin.VDEventCabinLan;
import com.desaysv.ivi.vdb.event.id.cabin.bean.VDCLCommonMessage;
import com.desaysv.ivi.vdb.event.id.carlan.VDEventCarLan;
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDNaviAreaDisplay;
import com.desaysv.ivi.vdb.event.id.carstate.VDEventCarState;
import com.mapcontrol.manager.ClusterDisplayManager;
import com.mapcontrol.util.DiagJournal;

/**
 * Araç testi (yalnız debug): kümenin istediği harita alanını kaydeder. Varsayılan kip yalnız dinler; yankı kipi
 * istenen alanı geri gönderir. Kip bellekte tutulur, süreç yeniden başlayınca "yalnız dinle"ye döner.
 */
public final class NaviAreaProbe {

    private static final String TAG = "NaviAreaProbe";
    private static final long ANSWER_DELAY_MS = 350;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean started;
    private static boolean subscribed;
    private static boolean mirror;
    private static int lastRequest = NaviAreaPlan.NONE;
    private static int count;
    private static int pendingArea = NaviAreaPlan.NONE;
    private static Runnable pending;

    private static final IVDBusNotify.Stub NOTIFY = new IVDBusNotify.Stub() {
        @Override
        public void onVDBusNotify(VDEvent event) {
            if (event != null && event.getId() == VDEventCarLan.NAVIGATION_AREA_DISPLAY_REQUEST) {
                VDNaviAreaDisplay v = VDNaviAreaDisplay.getValue(event);
                if (v != null) {
                    int requested = v.getRequestNaviAreaDisplay();
                    MAIN.post(() -> onRequest(requested));
                }
                return;
            }
            if (event == null || event.getId() != VDEventCabinLan.CABIN_LAN_MSG_COMMON) {
                return;
            }
            if (event.getPayload() == null) {
                return;
            }
            // getValue() tek bir paylaşılan nesneye yazar (eski alanlar kalır); her mesaj için yeni nesne.
            VDCLCommonMessage m = new VDCLCommonMessage(event.getPayload());
            if (m.getContent() == null) {
                return;
            }
            int area = NaviAreaPlan.parseRequest(m.getMsgType(), m.getSubtype(), m.getContent());
            if (area != NaviAreaPlan.NONE) {
                MAIN.post(() -> onRequest(area));
            }
        }
    };

    private static final VDBindListener BIND = new VDBindListener() {
        @Override
        public void onVDConnected(VDServiceDef.ServiceType type) {
            MAIN.post(() -> connected(type));
        }

        @Override
        public void onVDDisconnected(VDServiceDef.ServiceType type) {
            if (type == VDServiceDef.ServiceType.CABIN_LAN) {
                MAIN.post(() -> {
                    subscribed = false;
                    note("CabinLan koptu");
                    VDBus.getDefault().bindService(type);
                });
            }
        }
    };

    private NaviAreaProbe() {}

    public static void start(Context context) {
        MAIN.post(() -> {
            if (started) {
                return;
            }
            started = true;
            try {
                VDBus bus = VDBus.getDefault();
                bus.init(context.getApplicationContext());
                bus.registerVDBindListener(BIND);
                for (VDServiceDef.ServiceType type : new VDServiceDef.ServiceType[]{
                        VDServiceDef.ServiceType.CABIN_LAN, VDServiceDef.ServiceType.CAR_LAN}) {
                    if (bus.isServiceConnected(type)) {
                        connected(type);
                    } else {
                        note(type + " bağlanıyor: " + bus.bindService(type));
                    }
                }
            } catch (Throwable t) {
                note("başlatılamadı: " + t);
            }
        });
    }

    static void setMirror(boolean on) {
        MAIN.post(() -> {
            mirror = on;
            cancelPending();
            note("kip: " + (on ? "yankı" : "yalnız dinle"));
        });
    }

    /** Elle deneme: alanı doğrudan gönderir. */
    static void sendNow(int area, int perspective) {
        MAIN.post(() -> {
            if (!NaviAreaPlan.isSendable(area) || !NaviAreaPlan.isPerspective(perspective)) {
                note("gönderilmedi, bilinmeyen alan/görünüm: " + area + "/" + perspective);
                return;
            }
            cancelPending();
            send(area, perspective, "elle");
        });
    }

    private static void connected(VDServiceDef.ServiceType type) {
        try {
            if (type == VDServiceDef.ServiceType.CABIN_LAN && !subscribed) {
                VDBus.getDefault().subscribe(new VDEvent(VDEventCabinLan.CABIN_LAN_MSG_COMMON), NOTIFY);
                subscribed = true;
                note("CabinLan dinleniyor");
            } else if (type == VDServiceDef.ServiceType.CAR_LAN) {
                // CabinLan sistem servisine uygulamadan bağlanılamayabiliyor; aynı istek CarLan'dan da dinlenir.
                VDBus.getDefault().subscribe(new VDEvent(VDEventCarLan.NAVIGATION_AREA_DISPLAY_REQUEST), NOTIFY);
                note("CarLan isteği dinleniyor");
                VDBus.getDefault().get(VDEventCarLan.NAVIGATION_AREA_DISPLAY_REQUEST, VDThreadType.MAIN_THREAD,
                        (event, code) -> {
                            VDNaviAreaDisplay v = VDNaviAreaDisplay.getValue(event);
                            note("açılışta okunan istek: " + (v == null ? "yok" : v.getRequestNaviAreaDisplay()));
                        });
            }
        } catch (Throwable t) {
            note(type + " dinlenemedi: " + t);
        }
    }

    private static void onRequest(int area) {
        count++;
        int power = powerStatus();
        String line = "küme istedi: " + area + " (güç " + power + ", sıra " + count + ")";
        Log.i(TAG, line);
        // Küme isteği saniyede ~10 kez yineleyebiliyor; günlüğe yalnız değişim ve her 20. istek yazılır.
        if (area != lastRequest || count % 20 == 0) {
            DiagJournal.event("kumeistek", line);
        }
        lastRequest = area;
        int answer = NaviAreaPlan.answerFor(mirror, area, power);
        if (answer == NaviAreaPlan.NONE || answer == pendingArea) {
            return;
        }
        cancelPending();
        pendingArea = answer;
        pending = () -> {
            pendingArea = NaviAreaPlan.NONE;
            pending = null;
            send(answer, 0, "yankı");
        };
        MAIN.postDelayed(pending, ANSWER_DELAY_MS);
    }

    private static void cancelPending() {
        if (pending != null) {
            MAIN.removeCallbacks(pending);
        }
        pending = null;
        pendingArea = NaviAreaPlan.NONE;
    }

    private static void send(int area, int perspective, String why) {
        try {
            ClusterDisplayManager.sendNaviArea(area, perspective);
            note("gönderildi (" + why + "): alan " + area + " görünüm " + perspective);
        } catch (Throwable t) {
            note("gönderilemedi: " + area + " " + t);
        }
    }

    private static int powerStatus() {
        try {
            VDEvent e = VDBus.getDefault().getOnce(VDEventCarState.POWER_STATUS);
            return e == null || e.getPayload() == null ? -1 : e.getPayload().getInt("status", -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void note(String line) {
        Log.i(TAG, line);
        DiagJournal.event("kumealan", line);
    }
}
