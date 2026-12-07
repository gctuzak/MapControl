package com.mapcontrol.debugtools;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.service.notification.StatusBarNotification;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Yalnız debug derleme: Google Haritalar yönlendirmesinin günlerce saklanan kaydı (varmadan bitme sorunu).
 * Kayıt uygulama klasöründe tutulur ({@code files/google-nav/}, 4 MB x 2) ve takılı USB belleğe
 * {@code MapControl_google/} altına kopyalanır: bellek takılınca, uygulama açılınca ve rehberlik bildirimi kalkınca.
 */
public final class NavTripLog {

    private static final String MAPS = "com.google.android.apps.maps";
    private static final String DIR = "google-nav";
    private static final String USB_DIR = "MapControl_google";
    private static final String CURRENT = "google-nav.txt";
    private static final String PREVIOUS = "google-nav.1.txt";
    private static final long MAX_BYTES = 4L * 1024 * 1024;
    private static final long REPEAT_MS = 5_000L;
    private static final String SNAPSHOT_PREFIX = "kapanma-";
    private static final int SNAPSHOT_LINES = 12000;
    private static final int SNAPSHOTS_KEPT = 8;

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static String lastShape;
    private static long lastWrittenAt;

    private NavTripLog() {}

    public static void onAppStart(Context context) {
        line(context, "uygulama basladi");
        export(context);
    }

    public static void event(Context context, String message) {
        line(context, message);
    }

    public static void posted(Context context, StatusBarNotification sbn) {
        if (sbn == null || !MAPS.equals(sbn.getPackageName())) return;
        String text = describe(sbn);
        long now = System.currentTimeMillis();
        synchronized (NavTripLog.class) {
            String shape = shape(text);
            if (!shouldWrite(lastShape, shape, now - lastWrittenAt)) return;
            lastShape = shape;
            lastWrittenAt = now;
        }
        line(context, "bildirim " + text);
    }

    public static void removed(Context context, StatusBarNotification sbn, int reason) {
        if (sbn == null || !MAPS.equals(sbn.getPackageName())) return;
        synchronized (NavTripLog.class) {
            lastShape = null;
        }
        line(context, "KALDIRILDI neden=" + reason + " " + describe(sbn));
        Context app = context.getApplicationContext();
        // Alt metin (kalan süre/yol) yalnız rota açıkken dolu: rotasız sürüş bildirimi için tam döküm alınmaz.
        boolean routeActive = sbn.getNotification().extras.getCharSequence(Notification.EXTRA_SUB_TEXT) != null;
        EXEC.execute(() -> {
            if (routeActive) saveFullLogcat(app);
            appendMapsLogcat(app);
            copyToUsb(app);
        });
    }

    public static void export(Context context) {
        Context app = context.getApplicationContext();
        EXEC.execute(() -> copyToUsb(app));
    }

    /** Mesafe/süre rakamları her saniye değişir; talimat aynıysa en fazla 5 saniyede bir yazılır. */
    static boolean shouldWrite(String previousShape, String shape, long elapsedMs) {
        return previousShape == null || !previousShape.equals(shape) || elapsedMs >= REPEAT_MS;
    }

    static String shape(String text) {
        return text.replaceAll("[0-9]+", "#");
    }

    private static String describe(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Bundle x = n.extras;
        return "id=" + sbn.getId() + " kategori=" + n.category
                + " surekli=" + ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0)
                + " baslik=" + x.getCharSequence(Notification.EXTRA_TITLE)
                + " metin=" + x.getCharSequence(Notification.EXTRA_TEXT)
                + " alt=" + x.getCharSequence(Notification.EXTRA_SUB_TEXT);
    }

    private static void line(Context context, String message) {
        Context app = context.getApplicationContext();
        String stamped = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date())
                + " " + message.replace("\r", "").replace('\n', '|') + "\n";
        EXEC.execute(() -> append(app, stamped));
    }

    private static void append(Context app, String text) {
        try {
            File dir = new File(app.getFilesDir(), DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File current = new File(dir, CURRENT);
            if (current.length() > MAX_BYTES) {
                File previous = new File(dir, PREVIOUS);
                previous.delete();
                current.renameTo(previous);
            }
            try (OutputStream out = new FileOutputStream(current, true)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException ignored) {
        }
    }

    /** Kaldırılma nedenini ayırmak için (Haritalar mı kapandı) o anki ilgili logcat satırları. READ_LOGS ister. */
    private static void appendMapsLogcat(Context app) {
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "1500").redirectErrorStream(true).start();
            StringBuilder found = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String row;
                while ((row = in.readLine()) != null) {
                    if (row.contains(MAPS)) found.append("  logcat ").append(row).append('\n');
                }
            }
            p.destroy();
            if (found.length() > 0) append(app, found.toString());
        } catch (IOException | RuntimeException ignored) {
        }
    }

    /**
     * Rota açıkken bildirim kalktıysa süzülmemiş son satırlar ayrı dosyaya. Paket adı süzgeci Haritalar'ın kendi
     * satırlarını, ses odağını (sesli uyarı oldu mu) ve sistem olaylarını kaçırır. READ_LOGS ister.
     */
    private static void saveFullLogcat(Context app) {
        // İzin yoksa logcat yalnız kendi satırlarımızı döker; dosya dolu görünüp boş çıkmasın.
        if (app.checkSelfPermission(android.Manifest.permission.READ_LOGS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            append(app, "  READ_LOGS yok, tam dokum alinamadi\n");
            return;
        }
        try {
            File dir = new File(app.getFilesDir(), DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            String name = SNAPSHOT_PREFIX + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()) + ".log";
            Process p = new ProcessBuilder("logcat", "-d", "-b", "main", "-b", "system", "-b", "events",
                    "-v", "threadtime", "-t", String.valueOf(SNAPSHOT_LINES)).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream(); OutputStream out = new FileOutputStream(new File(dir, name))) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            }
            p.destroy();
            File[] old = dir.listFiles((d, f) -> f.startsWith(SNAPSHOT_PREFIX));
            if (old == null || old.length <= SNAPSHOTS_KEPT) return;
            java.util.Arrays.sort(old);
            for (int i = 0; i < old.length - SNAPSHOTS_KEPT; i++) old[i].delete();
        } catch (IOException | RuntimeException ignored) {
        }
    }

    private static void copyToUsb(Context app) {
        try {
            File source = new File(app.getFilesDir(), DIR);
            File[] logs = source.listFiles();
            StorageManager sm = app.getSystemService(StorageManager.class);
            if (logs == null || sm == null) return;
            for (StorageVolume volume : sm.getStorageVolumes()) {
                if (!volume.isRemovable() || !Environment.MEDIA_MOUNTED.equals(volume.getState())) continue;
                File target = usbFolder(app, volume);
                if (target == null) continue;
                for (File log : logs) {
                    copy(log, new File(target, log.getName()));
                }
            }
        } catch (IOException | RuntimeException e) {
            com.mapcontrol.util.DiagJournal.event("googlenav", "usb kopyasi yazilamadi: " + e);
        }
    }

    /** Önce belleğin kökü; yazılamazsa uygulamanın bellekteki kendi klasörü. */
    private static File usbFolder(Context app, StorageVolume volume) {
        File root = UsbBackupService.volumeDir(volume);
        if (root == null) return null;
        File direct = new File(root, USB_DIR);
        if ((direct.isDirectory() || direct.mkdirs()) && direct.canWrite()) return direct;
        File[] own = app.getExternalFilesDirs(null);
        if (own == null) return null;
        for (File dir : own) {
            if (dir != null && dir.getAbsolutePath().startsWith(root.getAbsolutePath() + "/")) {
                File fallback = new File(dir, USB_DIR);
                if (fallback.isDirectory() || fallback.mkdirs()) return fallback;
            }
        }
        return null;
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            out.getFD().sync();
        }
    }
}
