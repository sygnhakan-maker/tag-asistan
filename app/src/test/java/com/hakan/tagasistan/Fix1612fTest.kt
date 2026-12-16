package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16.12 incelemesi: durmaya zorla hedefleri ve acil düğmesinde vazgeçme şeridi. */
class Fix1612fTest {
    private val m = MARTI_DEFAULT_PACKAGE

    @Test fun herSeyUygunsaUcuDeDurur() {
        val (t, skip) = ForceStop.select(m, martiBusy = true, carConnected = false, stillIdle = true)
        assertEquals(listOf(m, ForceStop.MAPS, ForceStop.YT_MUSIC), t.map { it.first })
        assertTrue(skip.isEmpty())
    }

    @Test fun aracBagliykenHaritalarVeMuzikDurmaz() {
        val (t, skip) = ForceStop.select(m, martiBusy = true, carConnected = true, stillIdle = true)
        assertEquals(listOf(m), t.map { it.first })
        assertEquals(2, skip.size)
        assertTrue(skip.all { it.contains("araç bağlı") })
    }

    @Test fun mesgulDogrulanmadanMartiDurmaz() {
        val (t, skip) = ForceStop.select(m, martiBusy = false, carConnected = false, stillIdle = true)
        assertFalse(t.any { it.first == m })
        assertEquals(listOf(ForceStop.MAPS, ForceStop.YT_MUSIC), t.map { it.first })
        assertTrue(skip.any { it.contains("Martı") && it.contains("Meşgul") })
    }

    @Test fun durumDegistiyseHicbiriDurmaz() {
        val (t, skip) = ForceStop.select(m, martiBusy = true, carConnected = false, stillIdle = false)
        assertTrue(t.isEmpty())
        assertEquals(3, skip.size)
    }

    @Test fun planAtlananlariYazar() {
        val p = CleanPlan.plan(Tracker.Phase.NONE, available = null, pendingAccept = false, offerVisible = false,
            inCall = false, mapsNavRecent = true, carConnected = true, hasNotifAccess = true)
        assertEquals(CleanPlan.Mode.FULL, p.mode)
        assertTrue(p.skipped.any { it.contains("durmaya zorla") && it.contains("araç bağlı") })
        // 16.12 kaydı: Martı'nın durmaya zorlanması plan anında değil, Meşgul adımının ekran okumasıyla belirlenir
        assertFalse(p.skipped.any { it.contains("durmaya zorla: Martı") })
        assertTrue(CleanPlan.Step.SET_BUSY in p.steps)
    }

    @Test fun acilDugmesindeHafifModdaDaSeritVar() {
        assertTrue(CleanPlan.needsStrip(CleanPlan.Mode.LIGHT, fromButton = true))
        assertFalse(CleanPlan.needsStrip(CleanPlan.Mode.LIGHT, fromButton = false))   // bilerek üç dokunuş: eskisi gibi
        assertTrue(CleanPlan.needsStrip(CleanPlan.Mode.FULL, fromButton = false))
        assertTrue(CleanPlan.needsStrip(CleanPlan.Mode.FULL, fromButton = true))
        assertFalse(CleanPlan.needsStrip(CleanPlan.Mode.NONE, fromButton = true))
    }
}
