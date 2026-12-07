package com.mapcontrol.debugtools;

import org.json.JSONException;
import org.json.JSONObject;

/** Küme harita alanı testinin saf kuralları: isteği çözümler ve cevap verilip verilmeyeceğini söyler. */
public final class NaviAreaPlan {

    static final int MSG_TYPE = 8196;
    static final int SUB_TYPE = 1;
    /** Araç güç durumu: bu değerdeyken OEM harita uygulaması da küme isteğine cevap vermiyor. */
    static final int POWER_NO_ANSWER = 20;
    public static final int NONE = -1;

    private NaviAreaPlan() {}

    /** Kümenin istediği alan; mesaj alan isteği değilse veya bozuksa {@link #NONE}. */
    public static int parseRequest(int msgType, int subtype, String content) {
        if (msgType != MSG_TYPE || subtype != SUB_TYPE || content == null) {
            return NONE;
        }
        try {
            return new JSONObject(content).optInt("RequestNaviAreaDisplay", NONE);
        } catch (JSONException e) {
            return NONE;
        }
    }

    /** Bilinen alanlar: 0 kapat, 9 küçük, 10 büyük. */
    public static boolean isSendable(int area) {
        return area == 0 || area == 9 || area == 10;
    }

    /** Harita görünüm kipleri: 0..3. */
    public static boolean isPerspective(int perspective) {
        return perspective >= 0 && perspective <= 3;
    }

    /** Yankı kipinde gönderilecek alan; cevap verilmeyecekse {@link #NONE}. */
    public static int answerFor(boolean mirror, int requested, int powerStatus) {
        if (!mirror || !isSendable(requested) || powerStatus == POWER_NO_ANSWER) {
            return NONE;
        }
        return requested;
    }
}
