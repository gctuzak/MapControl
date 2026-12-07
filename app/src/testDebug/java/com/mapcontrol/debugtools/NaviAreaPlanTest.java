package com.mapcontrol.debugtools;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NaviAreaPlanTest {

    @Test
    public void parsesOnlyAreaRequests() {
        assertEquals(9, NaviAreaPlan.parseRequest(8196, 1, "{\"RequestNaviAreaDisplay\":9}"));
        assertEquals(0, NaviAreaPlan.parseRequest(8196, 1, "{\"RequestNaviAreaDisplay\":0}"));
        assertEquals(-1, NaviAreaPlan.parseRequest(8197, 1, "{\"RequestNaviAreaDisplay\":9}"));
        assertEquals(-1, NaviAreaPlan.parseRequest(8196, 4, "{\"RequestNaviAreaDisplay\":9}"));
        assertEquals(-1, NaviAreaPlan.parseRequest(8196, 1, "{}"));
        assertEquals(-1, NaviAreaPlan.parseRequest(8196, 1, "bozuk"));
        assertEquals(-1, NaviAreaPlan.parseRequest(8196, 1, null));
    }

    @Test
    public void answersOnlyInMirrorModeAndWhenPowerAllows() {
        assertEquals(-1, NaviAreaPlan.answerFor(false, 9, 1));
        assertEquals(9, NaviAreaPlan.answerFor(true, 9, 1));
        assertEquals(10, NaviAreaPlan.answerFor(true, 10, -1));
        assertEquals(-1, NaviAreaPlan.answerFor(true, 10, 20));
        assertEquals(-1, NaviAreaPlan.answerFor(true, 1, 1));
        org.junit.Assert.assertTrue(NaviAreaPlan.isPerspective(3));
        org.junit.Assert.assertFalse(NaviAreaPlan.isPerspective(4));
        org.junit.Assert.assertFalse(NaviAreaPlan.isPerspective(-1));
    }
}
