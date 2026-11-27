package com.mapcontrol.debugtools;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * USB yedeğinin saf kuralları (JVM'de sınanır; yalnız debug derlemede).
 * Bellek çoğunlukla FAT32: büyük/küçük harf ayırmaz, bazı karakterleri ve sondaki nokta/boşluğu kabul etmez,
 * 4 GiB - 1 baytdan büyük dosya almaz. Adlar her çalıştırmada aynı çıkmalı ki devam eden kopya aynı hedefi bulsun.
 */
final class UsbBackupPlan {

    private UsbBackupPlan() {}

    /** FAT32 tek dosya sınırı. */
    static final long FAT_MAX = 4L * 1024 * 1024 * 1024 - 1;
    /** Sınırı aşan dosya bu boyutta parçalara bölünür (ad.001, ad.002 ...). */
    static final long PART = 2L * 1024 * 1024 * 1024;
    /** Yarım dosyaya devam ederken sondan bu kadarı yeniden yazılır (güç kesilince son blok bozuk olabilir). */
    static final long RESUME_BACKOFF = 1024 * 1024;

    /** Bir kopya işi: kaynağın [offset, offset+length) aralığı hedef dosyaya. */
    static final class Item {
        final File src;
        final long offset;
        final long length;
        final File dst;

        Item(File src, long offset, long length, File dst) {
            this.src = src;
            this.offset = offset;
            this.length = length;
            this.dst = dst;
        }
    }

    /** FAT32'nin kabul etmediği karakterleri "_" yapar; sondaki nokta/boşluğu atar; boş ad "_" olur. */
    static String fatName(String name) {
        StringBuilder b = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || ":*?\"<>|\\".indexOf(c) >= 0) b.append('_');
            else b.append(c);
        }
        int end = b.length();
        while (end > 0 && (b.charAt(end - 1) == '.' || b.charAt(end - 1) == ' ')) end--;
        b.setLength(end);
        return b.length() == 0 ? "_" : b.toString();
    }

    /**
     * Büyük/küçük harf duyarsız çakışmada ada "~2", "~3" ekler. [used] tüm yolların küçük harfli hâli; kaynak sırası
     * sabit olduğu sürece her çalıştırmada aynı ad çıkar.
     */
    static File unique(File parent, String name, Set<String> used) {
        File f = new File(parent, name);
        if (used.add(f.getPath().toLowerCase(Locale.ROOT))) return f;
        for (int i = 2; ; i++) {
            File g = new File(parent, name + "~" + i);
            if (used.add(g.getPath().toLowerCase(Locale.ROOT))) return g;
        }
    }

    /** Dosyayı bir ya da (FAT sınırını aşıyorsa) birkaç kopya işine böler. */
    static List<Item> split(File src, long size, File dst) {
        List<Item> out = new ArrayList<>();
        if (size <= FAT_MAX) {
            out.add(new Item(src, 0, size, dst));
            return out;
        }
        int n = 1;
        for (long off = 0; off < size; off += PART, n++) {
            out.add(new Item(src, off, Math.min(PART, size - off),
                    new File(dst.getParentFile(), dst.getName() + String.format(Locale.ROOT, ".%03d", n))));
        }
        return out;
    }

    /** Hedef tam ve doğru boydaysa iş bitmiş sayılır. */
    static boolean done(long dstLength, boolean dstIsFile, long wanted) {
        return dstIsFile && dstLength == wanted;
    }

    /**
     * Yarım dosyanın kaçıncı baytından devam edilecek: sondan [RESUME_BACKOFF] geri, en az 0. Yarım dosya beklenenden
     * büyükse (kaynak değişmiş) baştan yazılır.
     */
    static long resumeFrom(long partialLength, long wanted) {
        if (partialLength <= 0 || partialLength > wanted) return 0;
        return Math.max(0, partialLength - RESUME_BACKOFF);
    }

    /** [path] [root]'un kendisi ya da içinde mi (hedef belleğin kendi içine kopyalamayı önler). */
    static boolean inside(String path, String root) {
        return path.equals(root) || path.startsWith(root.endsWith("/") ? root : root + "/");
    }
}
