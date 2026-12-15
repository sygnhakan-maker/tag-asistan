package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.9.33: otomatik kabul sürücünün ayarlarına uyar; yolcu mesajları (iptal isteği) doğru anlaşılır; karttan yakalanan
 * Martı ödemesi paketi başlatır. Teklifler 15.12 kaydından (yakıt ₺4,59/km, makul 20 · kârlı 27 net TL/km).
 */
class AutoAcceptTest {
    private val fuel = 4.587

    private fun verdict(fare: Double, pickup: Double?, trip: Double?): Verdict {
        val total = (pickup ?: 0.0) + (trip ?: 0.0)
        val perKm = fare / total
        val net = perKm - fuel
        val level = when {
            net >= 27.0 -> Verdict.Level.GOOD
            net >= 20.0 -> Verdict.Level.OK
            else -> Verdict.Level.BAD
        }
        return Verdict(Offer(fare, pickup, trip), perKm, net, total * fuel, 0.0, fare - total * fuel, null, level,
            (pickup ?: 0.0) > 4.0, total)
    }

    private val rules = AutoAccept.Rules(good = true, ok = false, maxPickupKm = 4.0)

    // 17:47:59 — 245 TL · yolcu 5,6 km · yolculuk 2 km: eskiden kabul edildi, 4 km sınırıyla edilmez
    @Test fun uzaktakiYolcuKabulEdilmez() {
        val why = AutoAccept.reject(verdict(245.0, 5.6, 2.0), rules, queued = false, multiStop = false)
        assertNotNull(why)
        assertTrue(why!!, why.contains("yolcu 5,6 km"))
    }

    // 17:47:08 — 431 TL · yolcu 6,3 km
    @Test fun altiKmYolcuKabulEdilmez() {
        assertNotNull(AutoAccept.reject(verdict(431.0, 6.3, 5.0), rules, false, false))
    }

    // 14:32 — 280 TL · yolcu 1,7 km · 6 km: kârlı, sınırların içinde
    @Test fun yakinKarliIsKabul() {
        assertNull(AutoAccept.reject(verdict(280.0, 1.7, 6.0), rules, false, false))
    }

    // 14:58 — 1100 TL · 38,2 km: makul iş, makul kapalıysa kabul edilmez
    @Test fun makulIsAyarKapaliysaKabulEdilmez() {
        val v = verdict(1100.0, 3.2, 35.0)
        assertEquals(Verdict.Level.OK, v.level)
        assertNotNull(AutoAccept.reject(v, rules, false, false))
        assertNull(AutoAccept.reject(v, rules.copy(ok = true), false, false))
    }

    @Test fun yolculukVeUcretSinirlari() {
        val v = verdict(280.0, 1.7, 6.0)
        assertNotNull(AutoAccept.reject(v, rules.copy(maxTripKm = 5.0), false, false))
        assertNotNull(AutoAccept.reject(v, rules.copy(minTripKm = 7.0), false, false))
        assertNotNull(AutoAccept.reject(v, rules.copy(minFare = 300.0), false, false))
        assertNotNull(AutoAccept.reject(v, rules.copy(minNetTl = 260.0), false, false))
        assertNotNull(AutoAccept.reject(v, rules.copy(maxTotalKm = 7.0), false, false))
        assertNull(AutoAccept.reject(v, rules.copy(maxTripKm = 10.0, minFare = 200.0, minNetTl = 200.0), false, false))
    }

    @Test fun sinirSifirsaYok() {
        assertNull(AutoAccept.reject(verdict(431.0, 6.3, 5.0), rules.copy(maxPickupKm = 0.0), false, false))
    }

    @Test fun yolcuUzakligiOkunamazsaKabulEdilmez() {
        assertNotNull(AutoAccept.reject(verdict(280.0, null, 7.7), rules, false, false))
    }

    @Test fun zararCokluDurakSiradaki() {
        assertNotNull(AutoAccept.reject(verdict(397.0, 4.0, 18.2), rules.copy(maxPickupKm = 0.0), false, false))
        assertNotNull(AutoAccept.reject(verdict(280.0, 1.7, 6.0), rules, false, multiStop = true))
        assertNotNull(AutoAccept.reject(verdict(280.0, 1.7, 6.0), rules, queued = true, multiStop = false))
        assertNull(AutoAccept.reject(verdict(280.0, 1.7, 6.0), rules.copy(queued = true), queued = true, multiStop = false))
    }

    @Test fun ozet() {
        val d = AutoAccept.describe(rules.copy(maxTripKm = 15.0, minFare = 200.0))
        assertTrue(d, d.startsWith("Kârlı"))
        assertTrue(d, d.contains("yolcu ≤4 km"))
        assertTrue(d, d.contains("ücret ≥₺200"))
    }

    // ------------------------------------------------------------------ yolcu mesajları

    @Test fun iptalIstegi() {
        assertTrue(Chat.asksCancel("İptql edebilir miyiz aciliyeyim var"))
        assertTrue(Chat.asksCancel("iptal eder misiniz"))
        assertTrue(Chat.asksCancel("Vazgeçtim kusura bakmayın"))
        assertFalse(Chat.asksCancel("İptal etmeyin geliyorum"))
        assertFalse(Chat.asksCancel("Kaç dk gözüküyor"))
        assertFalse(Chat.asksCancel("Acele etmenize gerek yok"))
    }

    // ------------------------------------------------------------------ paket türü

    @Test fun paketTuru() {
        assertEquals("günlük", Earnings.guessPkgType(999.99, emptyMap()))
        assertEquals("günlük", Earnings.guessPkgType(999.99, mapOf("günlük" to 1000.0)))
        assertEquals("haftalık", Earnings.guessPkgType(5000.0, emptyMap()))
        assertEquals("3 saatlik", Earnings.guessPkgType(250.0, emptyMap()))
        assertEquals("haftalık", Earnings.guessPkgType(2400.0, mapOf("haftalık" to 2400.0)))
        assertNull(Earnings.guessPkgType(2500.0, emptyMap()))
    }
}
