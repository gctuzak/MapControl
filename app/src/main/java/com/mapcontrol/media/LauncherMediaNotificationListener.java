package com.mapcontrol.media;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import com.mapcontrol.launcher.NavigationSource;
import com.mapcontrol.nav.GoogleMapsNavNotificationCoordinator;
import com.mapcontrol.util.LauncherModeManager;

import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Aktif medya oturumlarını okumak, Google Maps navigasyon bildirimini izlemek ve Yandex rehberlik bildirimini
 * Sahne Navigasyon paneline ({@link NavigationSource}) iletmek için dinleyici.
 * Ayarlar &gt; Bildirim erişimi üzerinden etkinleştirilmesi gerekebilir.
 */
public final class LauncherMediaNotificationListener extends NotificationListenerService {

    /** Her medya denetleyicisi (ana ekran kartı, spor, Mini gösterge) kendi dinleyicisini ekler; biri durunca ötekiler silinmez. */
    /** Sistem dinleyiciyi gerçekten bağladı mı (ayarda açık olması yetmez; tanılama). */
    private static volatile boolean connected;

    public static boolean isConnected() {
        return connected;
    }

    private static final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private static final CopyOnWriteArraySet<Runnable> accessReadyWatchers = new CopyOnWriteArraySet<>();
    private static final CopyOnWriteArraySet<Runnable> accessLostWatchers = new CopyOnWriteArraySet<>();

    interface Listener {
        void onListenerConnected();
    }

    static void addListener(Listener value) {
        if (value != null) {
            listeners.add(value);
        }
    }

    static void removeListener(Listener value) {
        listeners.remove(value);
    }

    static void watchAccess(Runnable onReady, Runnable onLost) {
        if (onReady != null) {
            accessReadyWatchers.add(onReady);
        }
        if (onLost != null) {
            accessLostWatchers.add(onLost);
        }
    }

    @Override
    public void onListenerConnected() {
        connected = true;
        com.mapcontrol.util.DiagJournal.event("bildirim", "dinleyici baglandi");
        GoogleMapsNavNotificationCoordinator.onListenerConnected(this);
        GoogleMapsNavNotificationCoordinator.resyncActiveNotifications(this);
        NavigationSource.onListenerConnected(this);
        // Telefon önceliği yalnız launcher modu açıkken çalışır; mod kapalıyken Bluetooth oturumu izlenmez.
        if (LauncherModeManager.isEnabled(this)) {
            BtSessionWatcher.start(this);
        }
        for (Listener current : listeners) {
            current.onListenerConnected();
        }
        for (Runnable watcher : accessReadyWatchers) {
            watcher.run();
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        com.mapcontrol.debugtools.NavTripLog.posted(this, sbn); // yalnız debug derlemede iş yapar
        GoogleMapsNavNotificationCoordinator.onNotificationPosted(this, sbn);
        NavigationSource.onNotificationPosted(this, sbn);
    }

    /**
     * GEÇİCİ araç testi (2026-11-26): Google Haritalar rotası varmadan sessizce bitiyor. Bildirimin neden kaldırıldığı
     * (1 tıklama, 2 kullanıcı, 8 uygulama iptal etti, 9 paket değişti...) ve son metni yazılır; sonra varsayılan yol.
     */
    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap, int reason) {
        com.mapcontrol.debugtools.NavTripLog.removed(this, sbn, reason);
        if (sbn != null && "com.google.android.apps.maps".equals(sbn.getPackageName())) {
            android.os.Bundle x = sbn.getNotification().extras;
            com.mapcontrol.util.DiagJournal.event("bildirim", "google kaldirildi neden=" + reason + " id=" + sbn.getId()
                    + " kategori=" + sbn.getNotification().category
                    + " baslik=" + x.getCharSequence(android.app.Notification.EXTRA_TITLE)
                    + " metin=" + x.getCharSequence(android.app.Notification.EXTRA_TEXT)
                    + " alt=" + x.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT));
        }
        super.onNotificationRemoved(sbn, rankingMap, reason);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        GoogleMapsNavNotificationCoordinator.onNotificationRemoved(this, sbn);
        NavigationSource.onNotificationRemoved(this, sbn);
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        com.mapcontrol.util.DiagJournal.event("bildirim", "dinleyici koptu");
        com.mapcontrol.debugtools.NavTripLog.event(this, "bildirim dinleyicisi koptu");
        GoogleMapsNavNotificationCoordinator.onListenerDisconnected();
        NavigationSource.onListenerDisconnected();
        BtSessionWatcher.stop();
        for (Runnable watcher : accessLostWatchers) {
            watcher.run();
        }
    }
}
