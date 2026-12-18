package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.9.85 perdenin canlı durum satırı: hangi adım yazılır, sayaç, takılma, yutulan basışın notu, gizli perdedeki kısa hâli. */
class CoverLiveTest {
    private val S = CoverLive.Step.values()
    private fun line(i: CoverLive.Input, now: Long = 100_000L) = CoverLive.of(i, now)

    @Test fun calisanAdimYaziVeSayac() {
        val l = line(CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 99_000L, done = setOf(CoverLive.Step.MSG)))
        assertEquals(CoverLive.Kind.WORK, l.kind)
        assertEquals("Yolcu aranıyor…", l.text)
        assertEquals("2 / 4", l.count)
        assertEquals(listOf(CoverLive.Mark.DONE, CoverLive.Mark.ACTIVE, CoverLive.Mark.TODO, CoverLive.Mark.TODO), l.marks)
        assertTrue(l.active); assertNull(l.retry)
        assertEquals("Yolcuya yazılıyor…", line(CoverLive.Input(running = CoverLive.Step.MSG, runningSince = 99_000L)).text)
        assertEquals("1 / 4", line(CoverLive.Input(running = CoverLive.Step.MSG, runningSince = 99_000L)).count)
        val m = line(CoverLive.Input(running = CoverLive.Step.MAP, runningSince = 99_000L, done = setOf(CoverLive.Step.MSG, CoverLive.Step.CALL)))
        assertEquals("Harita açılıyor…", m.text); assertEquals("3 / 4", m.count)
        assertEquals("Adresteyim bildiriliyor…", line(CoverLive.Input(running = CoverLive.Step.ARRIVE, runningSince = 99_000L)).text)
        // çalışan adım daha önce bitmiş sayılsa da (yeniden rota) sayaç ve işaret şaşmaz
        val again = line(CoverLive.Input(running = CoverLive.Step.MAP, runningSince = 99_000L, done = setOf(CoverLive.Step.MAP, CoverLive.Step.MSG)))
        assertEquals("2 / 4", again.count); assertEquals(CoverLive.Mark.ACTIVE, again.marks[2])
    }

    @Test fun sekizSaniyedeTakilir() {
        val base = CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 100_000L, done = setOf(CoverLive.Step.MSG))
        assertEquals(CoverLive.Kind.WORK, line(base, 107_999L).kind)
        val s = line(base, 108_000L)
        assertEquals(CoverLive.Kind.STUCK, s.kind)
        assertEquals("Arama başlamadı", s.text)
        assertEquals(CoverLive.Step.CALL, s.retry)
        assertEquals(CoverLive.Mark.STUCK, s.marks[1]); assertFalse("takılınca nabız durur", s.active)
        // asıl iş yapıldıysa (arama çalıyor) ya da akış bilerek bekletiliyorsa takılmış sayılmaz
        assertEquals(CoverLive.Kind.WORK, line(base.copy(acted = true), 160_000L).kind)
        assertEquals(CoverLive.Kind.WORK, line(base.copy(paused = true), 160_000L).kind)
    }

    @Test fun adimlarBitinceTekSatir() {
        val all = line(CoverLive.Input(done = S.toSet()))
        assertEquals(CoverLive.Kind.DONE, all.kind)
        assertEquals("Hazırlık tamam · asistan beklemede", all.text)
        // Adresteyim gönderildi / yolcu araçta: aranmamış olsa da hazırlık kapanır
        assertEquals(CoverLive.Kind.DONE, line(CoverLive.Input(done = setOf(CoverLive.Step.MAP), closed = true)).kind)
        // arada: sıradaki adım bekleniyor
        val w = line(CoverLive.Input(done = setOf(CoverLive.Step.MAP)))
        assertEquals(CoverLive.Kind.WAIT, w.kind); assertEquals("Asistan beklemede", w.text); assertEquals("1 / 4", w.count)
        assertEquals("Sırada · Mesaj", line(CoverLive.Input(done = setOf(CoverLive.Step.MAP), pending = listOf(CoverLive.Step.MSG))).text)
    }

    @Test fun yutulanBasisNotuSuresiKadarGorunur() {
        val i = CoverLive.Input(running = CoverLive.Step.MAP, runningSince = 99_000L, flash = "Zaten sırada · Harita", flashUntil = 102_000L)
        assertEquals("Zaten sırada · Harita", line(i, 101_000L).flash)
        assertEquals("", line(i, 102_000L).flash)
        assertEquals("not adımın kendi yazısını silmez", "Harita açılıyor…", line(i, 101_000L).text)
    }

    @Test fun gizliPerdedeKisaVeAdsiz() {
        val work = line(CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 99_000L, done = setOf(CoverLive.Step.MSG)))
        assertEquals("Hazırlanıyor 2/4", CoverLive.disguised(work))
        assertEquals("Hazır", CoverLive.disguised(line(CoverLive.Input(closed = true))))
        assertEquals("Beklemede 1/4", CoverLive.disguised(line(CoverLive.Input(done = setOf(CoverLive.Step.MAP)))))
        val stuck = line(CoverLive.Input(running = CoverLive.Step.CALL, runningSince = 1L))
        listOf(work, stuck).forEach { l ->
            val d = CoverLive.disguised(l).lowercase()
            listOf("yolcu", "ara", "mesaj", "harita", "adres").forEach { w -> assertFalse("gizli satırda '$w' geçiyor: $d", d.contains(w)) }
        }
    }

    @Test fun siraIsiHangiAdim() {
        assertEquals(CoverLive.Step.MSG, CoverLive.stepOf(JobQueue.Kind.MSG))
        assertEquals(CoverLive.Step.CALL, CoverLive.stepOf(JobQueue.Kind.CALL))
        assertEquals(CoverLive.Step.MAP, CoverLive.stepOf(JobQueue.Kind.ROUTE))
        assertEquals(CoverLive.Step.ARRIVE, CoverLive.stepOf(JobQueue.Kind.ARRIVE))
        assertNull("sohbet okuma adım sayılmaz", CoverLive.stepOf(JobQueue.Kind.CHAT_READ))
    }

    /** Akışın adımı ilerledikçe [FlowRunner.stepSince] yenilenir: takılma tek adımın süresinden ölçülür. */
    @Test fun akisAdimiIlerleyinceSureSifirlanir() {
        val q = ArrayList<() -> Unit>()
        var now = 1_000L
        var first = false
        val r = FlowRunner({ _, f -> q += f }, { now }, { })
        r.start(Flow("deneme", 1, listOf(
            Step("bir", done = { first }, doneMs = 60_000),
            Step("iki", done = { false }, doneMs = 60_000))))
        fun turn() { val l = ArrayList(q); q.clear(); l.forEach { it() } }
        turn()
        assertEquals("bir", r.step); assertEquals(1_000L, r.stepSince)
        now = 6_000L; turn()
        assertEquals("ilerlemeyen adımın süresi işlemeye devam eder", 1_000L, r.stepSince)
        first = true; now = 7_000L; turn()
        assertEquals("iki", r.step); assertEquals(7_000L, r.stepSince)
        r.stop("test"); assertNull(r.step)
    }
}
