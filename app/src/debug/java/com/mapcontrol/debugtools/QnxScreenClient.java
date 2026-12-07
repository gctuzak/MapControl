package com.mapcontrol.debugtools;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Küme tarafındaki QNX ekran yöneticisine (screen) tek kabuk komudu gönderir.
 *
 * <p>Araçta QNX tarafı 60005 portunda anonim FTP sunuyor; sunucu LIST argümanını kabuğa verdiği
 * için komut, LIST argümanına gömülerek çalıştırılıyor (TYPE I + PASV). Yanıt veri bağlantısından
 * okunur; çıkış kodu işaretlerin arasından ayrıştırılır.
 *
 * <p>Yalnız debug derlemede, adb kabuğundan ({@code android.permission.DUMP}) çağrılır. Komut
 * kümenin kendi ekran katmanlarına dokunur; sürüş hâlinde kullanılmaz, geri alma komutu
 * {@link #clusterAppVisible(boolean)} ile aynı yoldan yapılır.
 */
final class QnxScreenClient {

    /** Küme QNX düğümü ve FTP-komut portu (araçta sabit). */
    static final String HOST = "192.168.8.1";
    static final int PORT = 60005;

    private static final int TIMEOUT_MS = 4000;
    private static final String MARK_BEGIN = "__MC_QNX_BEGIN__";
    private static final String MARK_END = "__MC_QNX_END__:";

    /** Kümenin kendi HMI katmanı (göstergeler + oval maske). */
    static final String CLUSTER_APP = "ClusterApp";

    private QnxScreenClient() {
    }

    /** Küme HMI katmanını göster/gizle: {@code /bin/screencmd setiv ClusterApp SCREEN_PROPERTY_VISIBLE 0|1}. */
    static String clusterAppVisible(boolean visible) throws IOException {
        return run("/bin/screencmd setiv " + CLUSTER_APP + " SCREEN_PROPERTY_VISIBLE " + (visible ? "1" : "0")
                + ";/bin/screencmd apply");
    }

    /**
     * Salt okunur envanter: QNX screen düğümleri ve pencereleri. {@code screencmd list/getiv}
     * belgelenmiş değil; bu yüzden önce /dev/screen ağacı ve süreç listesi okunur.
     */
    static String inventory() throws IOException {
        return run("uname -a; ls -l /dev/screen /dev/screen/* 2>&1 | head -60; "
                + "pidin ar 2>/dev/null | grep -i screen | head -20");
    }

    /** Tanılama: LIST argümanını MARK sarmalaması YAPMADAN, olduğu gibi gönderir; ham yanıtı döndürür. */
    static String rawList(String arg) throws IOException {
        try (Socket ctl = new Socket()) {
            ctl.connect(new InetSocketAddress(HOST, PORT), TIMEOUT_MS);
            ctl.setSoTimeout(TIMEOUT_MS);
            BufferedReader in = new BufferedReader(new InputStreamReader(ctl.getInputStream(), StandardCharsets.ISO_8859_1));
            OutputStream out = ctl.getOutputStream();
            expect(in, 220);
            send(out, "USER anonymous");
            expect(in, 331);
            send(out, "PASS anonymous@qnx.local");
            in.readLine();
            send(out, "TYPE I");
            expect(in, 200);
            String pasv = request(in, out, "PASV");
            expectCode(pasv, 227);
            int port = parsePasvPort(pasv);
            try (Socket data = new Socket()) {
                data.connect(new InetSocketAddress(ctl.getInetAddress(), port), TIMEOUT_MS);
                data.setSoTimeout(TIMEOUT_MS);
                send(out, arg == null || arg.isEmpty() ? "LIST" : "LIST " + arg);
                String body = readAll(data.getInputStream());
                String first = in.readLine();
                if (first != null && first.startsWith("1")) {
                    in.readLine();
                }
                send(out, "QUIT");
                return body;
            }
        }
    }

    /** Verilen kabuk komudunu kümede çalıştırır ve çıktısını döndürür. */
    static String run(String command) throws IOException {
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalArgumentException("komut boş");
        }
        try (Socket ctl = new Socket()) {
            ctl.connect(new InetSocketAddress(HOST, PORT), TIMEOUT_MS);
            ctl.setSoTimeout(TIMEOUT_MS);
            BufferedReader in = new BufferedReader(new InputStreamReader(ctl.getInputStream(), StandardCharsets.ISO_8859_1));
            OutputStream out = ctl.getOutputStream();

            expect(in, 220);
            send(out, "USER anonymous");
            expect(in, 331);
            // Bu sunucu betik tabanlı; PASS'a gerçek durum geçişi yapmadan hep 331 dönebiliyor
            // (sahadan teyit edilen yöntem de aynı şekilde devam ediyor). 230 veya 331 ikisi de kabul.
            send(out, "PASS anonymous@qnx.local");
            String passReply = in.readLine();
            if (passReply == null) {
                throw new IOException("PASS yanıtı yok");
            }
            if (!passReply.startsWith("230") && !passReply.startsWith("331")) {
                throw new IOException("FTP yanıtı " + passReply.trim() + ", beklenen 230/331");
            }
            send(out, "TYPE I");
            expect(in, 200);

            String pasv = request(in, out, "PASV");
            expectCode(pasv, 227);
            int port = parsePasvPort(pasv);
            String arg = ";echo " + MARK_BEGIN + ";" + command + ";" + MARK_END + "$?";

            try (Socket data = new Socket()) {
                data.connect(new InetSocketAddress(ctl.getInetAddress(), port), TIMEOUT_MS);
                data.setSoTimeout(TIMEOUT_MS);
                send(out, "LIST " + arg);
                String body = readAll(data.getInputStream());
                // 150 … (veri aktarımı) ve ardından 226 … gelir; ikisini de tüket.
                String first = in.readLine();
                if (first != null && first.startsWith("1")) {
                    in.readLine();
                }
                send(out, "QUIT");
                return strip(body);
            }
        }
    }

    /** Ham yanıt gövdesinden işaretleri ve çıkış kodunu ayıklar: "cikis=0\n<çıktı>". */
    private static String strip(String body) {
        String text = body == null ? "" : body.replace("\r", "");
        int begin = text.indexOf(MARK_BEGIN);
        if (begin >= 0) {
            text = text.substring(begin + MARK_BEGIN.length());
        }
        int end = text.indexOf(MARK_END);
        String code = "";
        if (end >= 0) {
            code = text.substring(end + MARK_END.length()).trim();
            code = code.isEmpty() ? "" : code.split("\n")[0].trim();
            text = text.substring(0, end);
        }
        return "cikis=" + (code.isEmpty() ? "?" : code) + "\n" + text.trim();
    }

    private static int parsePasvPort(String reply) throws IOException {
        int open = reply.indexOf('(');
        int close = reply.indexOf(')', open + 1);
        if (open < 0 || close < 0) {
            throw new IOException("PASV yanıtı çözülemedi: " + reply);
        }
        String[] parts = reply.substring(open + 1, close).split(",");
        if (parts.length < 6) {
            throw new IOException("PASV yanıtı eksik: " + reply);
        }
        try {
            int high = Integer.parseInt(parts[4].trim());
            int low = Integer.parseInt(parts[5].trim());
            return high * 256 + low;
        } catch (NumberFormatException e) {
            throw new IOException("PASV portu çözülemedi: " + reply, e);
        }
    }

    private static String request(BufferedReader in, OutputStream out, String line) throws IOException {
        send(out, line);
        String reply = in.readLine();
        if (reply == null) {
            throw new IOException("yanıt yok: " + line);
        }
        return reply;
    }

    private static void send(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private static void expect(BufferedReader in, int code) throws IOException {
        String reply = in.readLine();
        if (reply == null) {
            throw new IOException("FTP yanıtı yok, beklenen " + code);
        }
        expectCode(reply, code);
    }

    private static void expectCode(String reply, int code) throws IOException {
        if (reply.length() < 3 || !reply.startsWith(String.valueOf(code))) {
            throw new IOException("FTP yanıtı " + reply.trim() + ", beklenen " + code);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toString("UTF-8");
    }
}
