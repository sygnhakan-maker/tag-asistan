package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16.12 incelemesi: durmaya zorla hedefleri ve acil düğmesinde vazgeçme şeridi. */
class Fix1612fTest {
    private val m = MARTI_DEFAULT_PACKAGE

    /** 17.12 sürücü isteği: koşul yok, üçü de durur (araç bağlı / Meşgul doğrulanmadı / iş sürüyor fark etmez). */
    @Test fun ucuDeHepDurur() {
        assertEquals(listOf(m, ForceStop.MAPS, ForceStop.YT_MUSIC), ForceStop.targets(m).map { it.first })
        val p = CleanPlan.plan(Tracker.Phase.PICKUP, pendingAccept = false, offerVisible = false,
            inCall = false, mapsNavRecent = true, hasNotifAccess = true)
        assertTrue(CleanPlan.Step.FORCE_STOP in p.steps)
        assertFalse(p.skipped.any { it.contains("araç bağlı") })
    }
}
