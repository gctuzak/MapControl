package com.mapcontrol.debugtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NavTripLogTest {

    @Test
    public void distanceTicksAreThrottled() {
        String a = NavTripLog.shape("baslik=350 m metin=Sağa dönün");
        String b = NavTripLog.shape("baslik=340 m metin=Sağa dönün");
        assertEquals(a, b);
        assertTrue(NavTripLog.shouldWrite(null, a, 0));
        assertFalse(NavTripLog.shouldWrite(a, b, 1_000));
        assertTrue(NavTripLog.shouldWrite(a, b, 5_000));
    }

    @Test
    public void newInstructionIsWrittenAtOnce() {
        String a = NavTripLog.shape("baslik=350 m metin=Sağa dönün");
        String b = NavTripLog.shape("baslik=350 m metin=Sola dönün");
        assertTrue(NavTripLog.shouldWrite(a, b, 0));
    }
}
