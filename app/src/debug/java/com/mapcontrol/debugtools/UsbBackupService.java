package com.mapcontrol.debugtools;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Yalnız debug derlemede: takılı USB belleğe aracın okunabilen her şeyini dosya dosya kopyalar.
 *
 * Kaynaklar sırayla: yazılım bölümleri (/system, /vendor, /product, /system_ext, /odm, /oem), yüklü uygulama
 * APK'ları, dahili paylaşımlı depolama (/storage/emulated/0). Hedef belleğin kökünde "MapControl_yedek"; köke
 * yazılamazsa belleğin uygulamaya ayrılmış klasörü (Android/data/&lt;paket&gt;/files/MapControl_yedek).
 *
 * Devam: biten dosya boyuyla tanınır ve atlanır; yarım dosya ".yarim" adıyla durur, sonraki seferde son 1 MB geri
 * alınarak kaldığı yerden sürer. Araç uyuyup uyanınca iş parçacığı kaldığı yerden devam eder; süreç ölürse
 * START_STICKY, açılış, uygulama başlangıcı ve bellek takılma yayınları servisi yeniden başlatır.
 * Uyandırma kilidi tutulmaz: kontak kapanınca ünitenin uykuya geçmesini engellemesin (akü).
 */
public class UsbBackupService extends Service {

    static final String PREFS = "usb_backup";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_LAST = "last_result";
    static final String DIR = "MapControl_yedek";
    static final String[] PARTS = {"system", "vendor", "product", "system_ext", "odm", "oem"};

    private static final int NOTIF_ONGOING = 7301;
    private static final int NOTIF_DONE = 7302;
    private static final long POLL_MS = 15_000L;
    private static final long FULL_WAIT_MS = 5 * 60_000L;
    private static final long SYNC_EVERY = 64L * 1024 * 1024;

    /** Ekranda gösterilen durum (aynı süreçte ayarlar kartı okur). */
    static volatile String status = "Kapalı";
    static volatile int percent = -1;

    private volatile boolean running;
    private Thread worker;
    private NotificationManager nm;
    private long lastUi;

    // Tanılama: takılan kopya hata fırlatmayabilir (yazma/okuma çağrısı dönmez). Ayrı iş parçacığı bunu günlüğe yazar.
    private static final long STALL_MS = 60_000L;
    /** Kopyalanan dosya ve konumu; kopya yokken null. */
    private volatile String current;
    /** Dosya üzerinde son başlanan adım: takılan çağrının okuma mı yazma mı olduğunu ayırır. */
    private volatile String step = "hazırlık";
    private volatile long movedAt;
    private int loggedPercent = -1;
    private ScheduledExecutorService watchdog;
    private final BroadcastReceiver volumeEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            com.mapcontrol.util.DiagJournal.event("usbyedek", "bellek olayı: " + intent.getAction() + " "
                    + intent.getData() + " (yedek %" + percent + ", " + current + ")");
        }
    };

    // ------------------------------------------------------------------ dışarıdan

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false);
    }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean(KEY_ENABLED, on).apply();
        com.mapcontrol.util.DiagJournal.event("usbyedek", on ? "açıldı" : "kapatıldı");
        Context app = c.getApplicationContext();
        if (on) {
            startIfEnabled(app, "ayar");
        } else {
            status = "Kapalı";
            percent = -1;
            app.stopService(new Intent(app, UsbBackupService.class));
        }
    }

    static void startIfEnabled(Context c, String why) {
        if (!isEnabled(c)) return;
        Context app = c.getApplicationContext();
        if (com.mapcontrol.admin.ServiceMode.isActive(app)) return; // servis modunda hiçbir özellik çalışmaz
        try {
            app.startForegroundService(new Intent(app, UsbBackupService.class).putExtra("neden", why));
        } catch (Throwable t) {
            com.mapcontrol.util.DiagJournal.event("usbyedek", "servis başlatılamadı (" + why + "): " + t);
        }
    }

    // ------------------------------------------------------------------ yaşam döngüsü

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("usb_yedek", "USB yedek (test)",
                NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("usb_yedek_tamam", "USB yedek tamamlandı",
                NotificationManager.IMPORTANCE_HIGH));
        startForeground(NOTIF_ONGOING, ongoing("Başlıyor…", -1));
        IntentFilter media = new IntentFilter();
        for (String a : new String[]{Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED,
                Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL}) {
            media.addAction(a);
        }
        media.addDataScheme("file");
        registerReceiver(volumeEvents, media);
        watchdog = Executors.newSingleThreadScheduledExecutor();
        watchdog.scheduleWithFixedDelay(this::reportStall, STALL_MS, STALL_MS, TimeUnit.MILLISECONDS);
    }

    /** Yalnız birim durumlarını okur: takılı bellekte dosya sistemi çağrısı bu iş parçacığını da kilitlerdi. */
    private void reportStall() {
        try {
            String file = current;
            long idle = System.currentTimeMillis() - movedAt;
            if (file == null || idle < STALL_MS) return;
            StringBuilder states = new StringBuilder();
            StorageManager sm = getSystemService(StorageManager.class);
            if (sm != null) {
                for (StorageVolume v : sm.getStorageVolumes()) {
                    if (v.isRemovable()) states.append(v.getState()).append(' ');
                }
            }
            com.mapcontrol.util.DiagJournal.event("usbyedek", "ilerleme yok " + (idle / 1000) + " sn: %" + percent
                    + ", adım: " + step + ", " + file + ", bellek durumu: " + (states.length() == 0 ? "görünmüyor" : states));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker == null || !worker.isAlive()) {
            String why = intent != null ? intent.getStringExtra("neden") : "sistem yeniden başlattı";
            com.mapcontrol.util.DiagJournal.event("usbyedek", "servis çalışıyor, neden: " + why);
            running = true;
            worker = new Thread(this::loop, "usb-yedek");
            worker.setPriority(Thread.MIN_PRIORITY);
            worker.start();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.interrupt();
        if (watchdog != null) watchdog.shutdownNow();
        unregisterReceiver(volumeEvents);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean active() {
        return running && isEnabled(this);
    }

    // ------------------------------------------------------------------ ana döngü

    private void loop() {
        while (active()) {
            try {
                Target t = findTarget(this);
                if (t == null) {
                    setStatus(hasRemovableVolume(this)
                            ? "USB bellek görünüyor ama yazılamıyor. Belleği FAT32/exFAT biçimleyip yeniden tak."
                            : "USB bellek bekleniyor. Takınca kendiliğinden başlar.", -1);
                } else if (new File(t.root, "TAMAM").isFile()) {
                    setStatus("Bu bellekte yedek tamam: " + t.root, 100);
                } else {
                    runBackup(t);
                }
            } catch (Throwable e) {
                current = null;
                String m = String.valueOf(e.getMessage());
                boolean full = m.contains("ENOSPC") || m.toLowerCase(Locale.ROOT).contains("no space");
                setStatus(full ? "Bellek doldu. Daha büyük bir bellek tak; kaldığı yerden sürer."
                        : "Kesildi, yeniden denenecek: " + e, -1);
                com.mapcontrol.util.DiagJournal.event("usbyedek", "hata: " + e);
                if (full) waitWhileSameVolumes(FULL_WAIT_MS);
            }
            sleep(POLL_MS);
        }
        status = "Kapalı";
        percent = -1;
        stopSelf();
    }

    /** Bellek doluyken boşuna denemesin: süre dolana ya da bellek değişene (çıkarıldı/başkası takıldı) kadar bekler. */
    private void waitWhileSameVolumes(long ms) {
        List<File> before = removableVolumes(this);
        long end = System.currentTimeMillis() + ms;
        while (active() && System.currentTimeMillis() < end && before.equals(removableVolumes(this))) {
            sleep(POLL_MS);
        }
    }

    // ------------------------------------------------------------------ bellek bulma

    static final class Target {
        final File volume;
        final File root;

        Target(File volume, File root) {
            this.volume = volume;
            this.root = root;
        }
    }

    static List<File> removableVolumes(Context c) {
        List<File> out = new ArrayList<>();
        StorageManager sm = c.getSystemService(StorageManager.class);
        if (sm == null) return out;
        for (StorageVolume v : sm.getStorageVolumes()) {
            if (!v.isRemovable() || !Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
            File d = volumeDir(v);
            if (d != null && d.isDirectory()) out.add(d);
        }
        return out;
    }

    private static boolean hasRemovableVolume(Context c) {
        return !removableVolumes(c).isEmpty();
    }

    static Target findTarget(Context c) {
        File[] appDirs = c.getExternalFilesDirs(null);
        for (File vol : removableVolumes(c)) {
            File root = new File(vol, DIR);
            if (writable(root)) return new Target(vol, root);
            if (appDirs == null) continue;
            for (File a : appDirs) {
                if (a != null && UsbBackupPlan.inside(a.getAbsolutePath(), vol.getAbsolutePath())) {
                    File r = new File(a, DIR);
                    if (writable(r)) return new Target(vol, r);
                }
            }
        }
        return null;
    }

    private static boolean writable(File dir) {
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File probe = new File(dir, ".yazma_denemesi");
        try {
            new FileOutputStream(probe).close();
            return probe.delete();
        } catch (IOException e) {
            return false;
        }
    }

    static File volumeDir(StorageVolume v) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return v.getDirectory();
        try {
            Object f = StorageVolume.class.getMethod("getPathFile").invoke(v);
            return f instanceof File ? (File) f : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Ekran için: sistemin gördüğü tüm depolama birimleri ve /storage içeriği. */
    static String describeVolumes(Context c) {
        StringBuilder b = new StringBuilder();
        StorageManager sm = c.getSystemService(StorageManager.class);
        if (sm != null) {
            for (StorageVolume v : sm.getStorageVolumes()) {
                File d = volumeDir(v);
                b.append(v.isRemovable() ? "Çıkarılabilir" : "Dahili").append(": ")
                        .append(v.getState()).append("  ")
                        .append(d == null ? "?" : d.getAbsolutePath());
                if (d != null && v.isRemovable()) {
                    b.append(String.format(Locale.ROOT, "  (boş %.1f GB)", d.getUsableSpace() / 1e9));
                }
                b.append('\n');
            }
        }
        String[] s = new File("/storage").list();
        b.append("/storage: ").append(s == null ? "okunamadı" : Arrays.toString(s));
        return b.toString();
    }

    // ------------------------------------------------------------------ yedek

    private static final class Scan {
        final List<UsbBackupPlan.Item> items = new ArrayList<>();
        final List<String> links = new ArrayList<>();
        final List<String> unreadable = new ArrayList<>();
        final Set<String> used = new HashSet<>();
        String exclude;
    }

    private void runBackup(Target t) throws IOException {
        File meta = new File(t.root, "bilgi");
        meta.mkdirs();
        com.mapcontrol.util.DiagJournal.event("usbyedek", "yedek başlıyor/sürüyor: " + t.root);

        setStatus("Bilgi dosyaları yazılıyor…", -1);
        writeMeta(meta);

        setStatus("Dosya listesi çıkarılıyor…", -1);
        Scan s = new Scan();
        s.exclude = t.volume.getAbsolutePath();
        for (String p : PARTS) {
            File src = new File("/" + p);
            if (src.isDirectory() && !Files.isSymbolicLink(src.toPath())) {
                walk(src, new File(t.root, "bolumler/" + p), s);
            }
        }
        addApks(new File(t.root, "uygulamalar"), s);
        File internal = Environment.getExternalStorageDirectory();
        if (internal != null && internal.isDirectory()) walk(internal, new File(t.root, "dahili_depolama"), s);

        long total = 0;
        long remaining = 0;
        for (UsbBackupPlan.Item i : s.items) {
            total += i.length;
            if (!UsbBackupPlan.done(i.dst.length(), i.dst.isFile(), i.length)) remaining += i.length;
        }
        long free = t.root.getUsableSpace();
        com.mapcontrol.util.DiagJournal.event("usbyedek", String.format(Locale.ROOT,
                "%d dosya, toplam %.2f GB, kalan %.2f GB, bellekte boş %.2f GB",
                s.items.size(), total / 1e9, remaining / 1e9, free / 1e9));

        long done = 0;
        int copied = 0;
        int skipped = 0;
        byte[] buf = new byte[1 << 20];
        for (int n = 0; n < s.items.size(); n++) {
            UsbBackupPlan.Item i = s.items.get(n);
            if (!active()) return;
            movedAt = System.currentTimeMillis();
            current = i.src.getAbsolutePath();
            step = "bellekte hedefe bakılıyor";
            if (!t.volume.isDirectory()) throw new IOException("bellek çıkarıldı");
            if (UsbBackupPlan.done(i.dst.length(), i.dst.isFile(), i.length)) {
                skipped++;
            } else if (copyOne(i, buf, s.unreadable, done, total, n, s.items.size())) {
                copied++;
            }
            done += i.length;
            progress(done, total, n + 1, s.items.size(), free > 0 && remaining > free);
        }

        current = null;
        writeLines(new File(meta, "baglantilar.txt"), s.links);
        writeLines(new File(meta, "okunamayan.txt"), s.unreadable);
        List<String> list = new ArrayList<>();
        for (UsbBackupPlan.Item i : s.items) {
            list.add(i.length + "\t" + i.src.getAbsolutePath() + "\t@" + i.offset + "\t" + i.dst.getAbsolutePath());
        }
        writeLines(new File(meta, "liste.tsv"), list);

        String summary = String.format(Locale.ROOT,
                "%d dosya (%.2f GB). Bu seferde kopyalanan %d, önceden hazır %d, okunamayan %d.",
                s.items.size(), total / 1e9, copied, skipped, s.unreadable.size());
        writeLines(new File(t.root, "TAMAM"), Arrays.asList(now(), summary));
        prefs(this).edit().putString(KEY_LAST, now() + " " + summary).apply();
        setStatus("TAMAMLANDI. " + summary + " Belleği çıkarabilirsin.", 100);
        com.mapcontrol.util.DiagJournal.event("usbyedek", "TAMAM: " + summary);
        nm.notify(NOTIF_DONE, new Notification.Builder(this, "usb_yedek_tamam")
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("USB yedek tamamlandı")
                .setContentText(summary)
                .setStyle(new Notification.BigTextStyle().bigText(summary + "\n" + t.root))
                .setAutoCancel(true)
                .build());
    }

    private void walk(File dir, File out, Scan s) {
        String[] names = dir.list();
        if (names == null) {
            s.unreadable.add(dir.getAbsolutePath() + "/ (klasör okunamadı)");
            return;
        }
        Arrays.sort(names);
        for (String name : names) {
            if (!active()) return;
            File f = new File(dir, name);
            String path = f.getAbsolutePath();
            if (UsbBackupPlan.inside(path, s.exclude)) continue;
            if (Files.isSymbolicLink(f.toPath())) {
                String target;
                try {
                    target = Files.readSymbolicLink(f.toPath()).toString();
                } catch (Throwable e) {
                    target = "?";
                }
                s.links.add(path + " -> " + target);
                continue;
            }
            File o = UsbBackupPlan.unique(out, UsbBackupPlan.fatName(name), s.used);
            if (f.isDirectory()) {
                walk(f, o, s);
            } else if (f.isFile()) {
                s.items.addAll(UsbBackupPlan.split(f, f.length(), o));
            }
        }
    }

    private void addApks(File out, Scan s) {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        java.util.Collections.sort(apps, (a, b) -> a.packageName.compareTo(b.packageName));
        for (ApplicationInfo ai : apps) {
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue; // sistem APK'ları bölümlerden zaten gelir
            List<String> paths = new ArrayList<>();
            if (ai.sourceDir != null) paths.add(ai.sourceDir);
            if (ai.splitSourceDirs != null) paths.addAll(Arrays.asList(ai.splitSourceDirs));
            File pkgDir = new File(out, UsbBackupPlan.fatName(ai.packageName));
            for (String p : paths) {
                File f = new File(p);
                if (f.isFile()) {
                    s.items.addAll(UsbBackupPlan.split(f, f.length(),
                            UsbBackupPlan.unique(pkgDir, UsbBackupPlan.fatName(f.getName()), s.used)));
                }
            }
        }
    }

    /** Kaynak okunamazsa listeye yazıp false döner; belleğe yazılamazsa IOException fırlatır. */
    private boolean copyOne(UsbBackupPlan.Item i, byte[] buf, List<String> unreadable,
                            long doneBefore, long total, int index, int count) throws IOException {
        File parent = i.dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("klasör açılamadı: " + parent);
        }
        File tmp = new File(parent, i.dst.getName() + ".yarim");
        long from = tmp.isFile() ? UsbBackupPlan.resumeFrom(tmp.length(), i.length) : 0;

        FileInputStream in;
        step = "kaynak açılıyor";
        try {
            in = new FileInputStream(i.src);
            in.getChannel().position(i.offset + from);
        } catch (IOException e) {
            unreadable.add(i.src.getAbsolutePath());
            return false;
        }
        step = "bellekte dosya açılıyor";
        try (FileInputStream src = in; RandomAccessFile out = new RandomAccessFile(tmp, "rw")) {
            out.setLength(from);
            out.seek(from);
            long pos = from;
            long sinceSync = 0;
            while (pos < i.length) {
                if (!active()) return false;
                int n;
                step = "kaynaktan okuma";
                try {
                    n = src.read(buf, 0, (int) Math.min(buf.length, i.length - pos));
                } catch (IOException readErr) {
                    unreadable.add(i.src.getAbsolutePath() + " (okuma hatası: " + readErr.getMessage() + ")");
                    return false;
                }
                if (n < 0) {
                    unreadable.add(i.src.getAbsolutePath() + " (kopyalanırken boyu değişti)");
                    return false;
                }
                step = "belleğe yazma";
                out.write(buf, 0, n);
                pos += n;
                sinceSync += n;
                movedAt = System.currentTimeMillis();
                current = i.src.getAbsolutePath() + " @" + pos + "/" + i.length;
                if (sinceSync >= SYNC_EVERY) {
                    step = "belleğe boşaltma (fsync)";
                    syncQuietly(out.getFD());
                    sinceSync = 0;
                }
                progress(doneBefore + pos, total, index, count, false);
            }
            step = "belleğe boşaltma (fsync) ve kapatma";
            syncQuietly(out.getFD());
        }
        step = "bellekte yeniden adlandırma";
        if (i.dst.exists() && !i.dst.delete()) throw new IOException("eski hedef silinemedi: " + i.dst);
        if (!tmp.renameTo(i.dst)) throw new IOException("yeniden adlandırılamadı: " + i.dst);
        return true;
    }

    private void writeMeta(File meta) {
        writeCmd(new File(meta, "ozellikler.txt"), "getprop");
        writeCmd(new File(meta, "paketler.txt"), "pm list packages -f -U --show-versioncode");
        writeCmd(new File(meta, "baglamalar.txt"), "mount");
        writeCmd(new File(meta, "disk.txt"), "df -h");
        writeCmd(new File(meta, "bolumler_by-name.txt"), "ls -l /dev/block/by-name /dev/block/platform/*/by-name");
        for (String p : PARTS) {
            if (new File("/" + p).isDirectory()) writeCmd(new File(meta, "ls_" + p + ".txt"), "ls -lRZ /" + p);
        }
    }

    private static void writeCmd(File f, String cmd) {
        try {
            Process pr = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            try (InputStream in = pr.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            pr.waitFor();
        } catch (Exception e) {
            com.mapcontrol.util.DiagJournal.event("usbyedek", "komut başarısız " + cmd + ": " + e);
        }
    }

    private static void writeLines(File f, List<String> lines) throws IOException {
        try (FileOutputStream fo = new FileOutputStream(f);
             Writer w = new OutputStreamWriter(fo, StandardCharsets.UTF_8)) {
            for (String s : lines) w.write(s + "\n");
            w.flush();
            syncQuietly(fo.getFD());
        }
    }

    // ------------------------------------------------------------------ durum

    private void progress(long done, long total, int n, int all, boolean tooSmall) {
        long now = System.currentTimeMillis();
        if (now - lastUi < 2000) return;
        lastUi = now;
        int pct = total == 0 ? 0 : (int) Math.min(100, done * 100 / total);
        if (pct != loggedPercent) {
            loggedPercent = pct;
            com.mapcontrol.util.DiagJournal.event("usbyedek", "ilerleme %" + pct + ", " + n + "/" + all + ", " + current);
        }
        setStatus(String.format(Locale.ROOT, "Kopyalanıyor %%%d  (%.2f / %.2f GB, %d/%d dosya)%s",
                pct, done / 1e9, total / 1e9, n, all,
                tooSmall ? "\nUyarı: bellekteki boş yer kalan veriden az." : ""), pct);
    }

    private void setStatus(String s, int pct) {
        if (!s.equals(status) && !s.startsWith("Kopyalanıyor")) com.mapcontrol.util.DiagJournal.event("usbyedek", s);
        status = s;
        percent = pct;
        if (nm != null && running) nm.notify(NOTIF_ONGOING, ongoing(s, pct));
    }

    private Notification ongoing(String text, int pct) {
        Notification.Builder b = new Notification.Builder(this, "usb_yedek")
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("USB yedek (test)")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (pct >= 0) b.setProgress(100, pct, false);
        return b.build();
    }

    /** Bazı USB bağlamaları (FUSE) fsync desteklemez; o zaman kapatma ile yazılır, kopya kesilmez. */
    private static void syncQuietly(java.io.FileDescriptor fd) {
        try {
            fd.sync();
        } catch (java.io.SyncFailedException ignored) {
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
