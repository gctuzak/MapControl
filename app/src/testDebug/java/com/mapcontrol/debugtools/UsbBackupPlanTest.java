package com.mapcontrol.debugtools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class UsbBackupPlanTest {

    @Test
    public void fatNameReplacesForbiddenCharsAndTrailingDots() {
        assertEquals("a_b_c", UsbBackupPlan.fatName("a:b*c"));
        assertEquals("x__y", UsbBackupPlan.fatName("x?\"y"));
        assertEquals("name", UsbBackupPlan.fatName("name. ."));
        assertEquals("_", UsbBackupPlan.fatName("..."));
        assertEquals("libfoo.so", UsbBackupPlan.fatName("libfoo.so"));
        assertEquals("tab_x", UsbBackupPlan.fatName("tab\tx"));
    }

    @Test
    public void uniqueIsCaseInsensitiveAndStableAcrossRuns() {
        File p = new File("/usb/yedek");
        for (int run = 0; run < 2; run++) {
            Set<String> used = new HashSet<>();
            assertEquals(new File(p, "Foo"), UsbBackupPlan.unique(p, "Foo", used));
            assertEquals(new File(p, "foo~2"), UsbBackupPlan.unique(p, "foo", used));
            assertEquals(new File(p, "FOO~3"), UsbBackupPlan.unique(p, "FOO", used));
        }
    }

    @Test
    public void smallFileIsOneItem() {
        List<UsbBackupPlan.Item> items = UsbBackupPlan.split(new File("/s"), UsbBackupPlan.FAT_MAX, new File("/d/f"));
        assertEquals(1, items.size());
        assertEquals(new File("/d/f"), items.get(0).dst);
        assertEquals(UsbBackupPlan.FAT_MAX, items.get(0).length);
    }

    @Test
    public void fileOverFatLimitIsSplitIntoNumberedParts() {
        long size = 5L * 1024 * 1024 * 1024 + 7;
        List<UsbBackupPlan.Item> items = UsbBackupPlan.split(new File("/s"), size, new File("/d/video.mp4"));
        assertEquals(3, items.size());
        assertEquals(new File("/d/video.mp4.001"), items.get(0).dst);
        assertEquals(new File("/d/video.mp4.003"), items.get(2).dst);
        assertEquals(0, items.get(0).offset);
        assertEquals(UsbBackupPlan.PART, items.get(1).offset);
        long total = 0;
        for (UsbBackupPlan.Item i : items) {
            assertTrue(i.length <= UsbBackupPlan.FAT_MAX);
            total += i.length;
        }
        assertEquals(size, total);
    }

    @Test
    public void doneOnlyWhenSizeMatches() {
        assertTrue(UsbBackupPlan.done(10, true, 10));
        assertFalse(UsbBackupPlan.done(9, true, 10));
        assertFalse(UsbBackupPlan.done(10, false, 10));
        assertTrue(UsbBackupPlan.done(0, true, 0));
    }

    @Test
    public void resumeBacksOffAndRestartsOnOversizedPartial() {
        long mb = UsbBackupPlan.RESUME_BACKOFF;
        assertEquals(0, UsbBackupPlan.resumeFrom(0, 100 * mb));
        assertEquals(0, UsbBackupPlan.resumeFrom(mb / 2, 100 * mb));
        assertEquals(49 * mb, UsbBackupPlan.resumeFrom(50 * mb, 100 * mb));
        assertEquals(0, UsbBackupPlan.resumeFrom(101 * mb, 100 * mb));
    }

    @Test
    public void insideMatchesWholePathSegmentsOnly() {
        assertTrue(UsbBackupPlan.inside("/storage/AB12", "/storage/AB12"));
        assertTrue(UsbBackupPlan.inside("/storage/AB12/x", "/storage/AB12"));
        assertFalse(UsbBackupPlan.inside("/storage/AB123", "/storage/AB12"));
    }
}
