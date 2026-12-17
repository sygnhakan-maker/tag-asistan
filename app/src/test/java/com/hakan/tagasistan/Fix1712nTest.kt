package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 17.12 gece kaydı (21:46–22:42): Mola ver düştü, "Tekrar Rota Al" yutuldu, yuvarlanmış havalede çekingen Bitir sözü,
 * bayat otomatik cevap, sıra boşalmadan Toparla ve bildirimden okunmuş mesaj için sohbet okuması.
 */
class Fix1712nTest {
    private fun screen(s: String) = s.split(" | ")

    // ------------------------------------------------------------ Mola ver (Meşgul) / ana ekran
    @Test fun anaEkranHerhangiPenceredeGorulur() {
        // 22:29:43.532 [EKRAN marti]: ana ekran ekrandaydı; üstteki pencere (kayarken) başka yazı veriyordu
        val home = screen("TAG | Meşgul | Müsait | TAG Yolcu aranıyor")
        assertTrue(StatusFlow.homeSeen(listOf(emptyList(), home)))
        assertFalse(StatusFlow.homeSeen(listOf(emptyList(), screen("Bu talep artık geçerli değil"))))
        assertFalse(StatusFlow.homeSeen(emptyList()))
        // "Değerlendirilmemiş" kartı açıkken başlık tek başına TAG: durum okunabiliyor, ana ekran sayılır
        assertTrue(StatusFlow.homeSeen(listOf(screen("TAG | Değerlendirilmemiş TAG Yolculuğun Var!"))))
    }

    @Test fun mesgulBirKezYenidenDenenir() {
        assertTrue(StatusFlow.busyRetry(target = false, retry = false))
        assertFalse(StatusFlow.busyRetry(target = false, retry = true))
        // Müsait'in kendi yeniden denemesi var (ana ekran gelince); bu yol kullanılmaz
        assertFalse(StatusFlow.busyRetry(target = true, retry = false))
        assertEquals("Meşgul düğmesine basamadım. Martı'yı gösteriyorum, kendin bas.", StatusFlow.failSpeech("Meşgul"))
    }

    // ------------------------------------------------------------ Tekrar Rota Al: çalışan rota(kabul) yutmasın
    private fun route(why: String, at: Long = 0L, byDriver: Boolean = false) =
        JobQueue.Task(JobQueue.Kind.ROUTE, why = why, createdAt = at, byDriver = byDriver)

    @Test fun konumDegistiCalisanRotayaRagmenSirayaGirer() {
        val q = JobQueue()
        assertTrue(q.add(route("kabul", 1)))
        assertEquals("rota(kabul)", q.take({ true }).toString())
        // 22:27:32.958 "Zaten sırada: rota(konum değişti)" idi
        assertTrue(q.add(route(Reroute.WHY, 2), front = true))
        assertEquals(1, q.size)
        // İkinci sinyal (pencere) aynı işi ikinci kez eklemez
        assertFalse(q.add(route(Reroute.WHY, 3), front = true))
        q.finished(interrupted = false)
        val t = q.take({ true })!!
        assertTrue(Reroute.isReroute(t))
        // Konum değişikliği rotası çalışırken yenisi eklenmez
        assertFalse(q.add(route(Reroute.WHY, 4)))
    }

    @Test fun konumDegistiBekleyenEskiRotaninYeriniAlir() {
        val q = JobQueue()
        q.add(JobQueue.Task(JobQueue.Kind.MSG, text = "a", why = "kabul"))
        q.take({ true })
        q.add(route("kabul", 1))
        q.add(JobQueue.Task(JobQueue.Kind.CALL, why = "kabul"))
        assertTrue(q.add(route(Reroute.WHY, 2), front = true))
        val kinds = q.pending().map { it.toString() }
        assertEquals(listOf("rota(konum değişti)", "arama(kabul)"), kinds)
        // Sıradan rota, bekleyen konum değişikliği rotasının yanına eklenmez (aynı tür)
        assertFalse(q.add(route("perde", 3)))
    }

    // ------------------------------------------------------------ Yuvarlanmış havale: kesin söz
    @Test fun yuvarlanmisHavaleKesinSoylenir() {
        // 22:24:41.824: ₺500 havale, 487 TL nakit iş
        val s = FinishRemind.text("Nakit", 487.0, 500.0)
        // İnceleme: eşleştirme sezgisel; kesin söz yok, nakit tutarı da söylenmez (çift tahsilat yok), yolcuya sorulur
        assertEquals("Varıştaysan Bitir'e bas. Havaleyle 500 lira geldi, büyük ihtimalle bu işin, ücret yuvarlanmış. Yolcuya sor, havale yaptıysa nakit alma.", s)
        assertFalse(s.contains("Nakit alma."))
        assertFalse(s.contains("487"))
        assertTrue(FinishRemind.roundedUp(575.0, 600.0))
        // Ücretten az, 10'un katı değil ya da çok fazla: yuvarlama sayılmaz (iki ihtimal söylenir)
        assertFalse(FinishRemind.roundedUp(487.0, 480.0))
        assertFalse(FinishRemind.roundedUp(487.0, 495.0))
        assertFalse(FinishRemind.roundedUp(487.0, 600.0))
        assertTrue(FinishRemind.text("Nakit", 487.0, 600.0).contains("olabilir"))
        // Tam tutar ve havalesiz söz değişmedi
        assertEquals("Varıştaysan Bitir'e bas. Bu işin havalesi geldi, 265 lira. Nakit alma.", FinishRemind.text("Nakit", 265.0, 265.0))
        assertEquals("Varıştaysan Bitir'e bas. Nakit 487 lira al.", FinishRemind.text("Nakit", 487.0, null))
    }

    @Test fun konumDegistiSurucununBekleyenRotasiniSilmez() {
        // İnceleme: görüşmede sürücü "Yol tarifi"ne bastı (sırada), ardından "Tekrar Rota Al" geldi
        val q = JobQueue()
        q.add(JobQueue.Task(JobQueue.Kind.CALL, why = "kabul"))
        q.take({ true })
        q.add(route("kabul", 1))
        assertTrue(q.add(route("perde", 2, byDriver = true)))
        assertFalse(q.add(route(Reroute.WHY, 3), front = true))
        assertEquals(listOf("rota(perde)"), q.pending().map { it.toString() })
        assertTrue(q.pending().single().byDriver)
        // Çalışan sürücü rotası konum değişikliği rotasını engellemez (konum değişmeden önce basmış olabilir)
        val q2 = JobQueue()
        q2.add(route("perde", 1, byDriver = true))
        q2.take({ true })
        assertTrue(q2.add(route(Reroute.WHY, 2)))
    }

    // ------------------------------------------------------------ Bayat otomatik mesaj
    @Test fun bayatCevapGonderilmez() {
        // 22:27:47 "adres" cevabı sırada, 22:27:52 iptal cevabı geldi → ilk cevap düşer
        assertTrue(StaleMsg.skipWhy("cevap", false, 100, newerReplyQueued = true, cancelAskedAt = 0, isCancelReply = false) != null)
        // İptal istendikten sonra iptal talimatı dışındaki otomatik cevap ("Mesajınızı aldım.") gitmez
        assertTrue(StaleMsg.skipWhy("cevap", false, 300, newerReplyQueued = false, cancelAskedAt = 200, isCancelReply = false) != null)
        assertNull(StaleMsg.skipWhy("cevap", false, 300, newerReplyQueued = false, cancelAskedAt = 200, isCancelReply = true))
        // Kabul mesajı yalnız iptal istendiyse atlanır
        assertTrue(StaleMsg.skipWhy("kabul", false, 100, false, cancelAskedAt = 200, isCancelReply = false) != null)
        assertNull(StaleMsg.skipWhy("kabul", false, 100, false, cancelAskedAt = 0, isCancelReply = false))
        // Sürücünün kendi mesajı ve başka otomatik mesajlar dokunulmaz
        assertNull(StaleMsg.skipWhy("cevap", true, 100, true, 200, false))
        assertNull(StaleMsg.skipWhy("yaklaşma", false, 100, true, 200, false))
        assertNull(StaleMsg.skipWhy("cevap", false, 100, false, 0, false))
    }

    private fun reply(text: String, asked: Long, created: Long = asked) =
        JobQueue.Task(JobQueue.Kind.MSG, text = text, why = "cevap", createdAt = created, askedAt = asked)

    @Test fun iptalTalimatiSonrakiCevapYuzundenDusmez() {
        // 22:27:43 "adres yanlış" Gemini'ye gitti, 22:27:52 "iptal": CANCEL_REPLY sırada; Gemini cevabı sonra geldi
        val cancel = reply(Chat.CANCEL_REPLY, 200)
        val p = ReplyOrder.plan(listOf(cancel), null, "Adres doğru görünüyor.", 100, cancelAsked = true)
        assertFalse(p.add)
        assertTrue(p.drop.isEmpty())
        // Askedi daha yeni olan iptal dışı cevap da iptal talimatını silmez
        assertFalse(ReplyOrder.plan(listOf(cancel), null, "Mesajınızı aldım.", 300, cancelAsked = true).drop.contains(cancel))
        // Çalışan iptal talimatı, sonra kurulmuş cevap yüzünden atlanmaz
        assertFalse(ReplyOrder.newerQueued(cancel, listOf(reply("x", 300, 400))))
        assertNull(StaleMsg.skipWhy("cevap", false, 200, newerReplyQueued = true, cancelAskedAt = 150, isCancelReply = true))
        // İptal talimatı gelince bekleyen iptal dışı cevaplar düşer, talimat girer
        val old = reply("eski", 100)
        val c = ReplyOrder.plan(listOf(old), null, Chat.CANCEL_REPLY, 200, cancelAsked = true)
        assertTrue(c.add)
        assertEquals(listOf(old), c.drop)
    }

    @Test fun gecGelenEskiCevapYeniSorununCevabiniSilmez() {
        // A (100) Gemini'de; B "neredesiniz" (200) cevabı hemen sırada (createdAt 210); A'nın cevabı 250'de geldi
        val b = reply("Birazdan oradayım.", 200, 210)
        val a = ReplyOrder.plan(listOf(b), null, "A cevabı", 100, cancelAsked = false)
        assertFalse(a.add)
        assertTrue(a.drop.isEmpty())
        // B çalışıyorsa da A girmez
        assertFalse(ReplyOrder.plan(emptyList(), b, "A cevabı", 100, cancelAsked = false).add)
        // B çalışırken sırada A'nın (createdAt daha yeni, askedAt daha eski) cevabı varsa B atlanmaz
        assertFalse(ReplyOrder.newerQueued(b, listOf(reply("A cevabı", 100, 250))))
        // Yolcu yeniden yazdı: eski mesajın bekleyen cevabı düşer, yeni girer
        val n = ReplyOrder.plan(listOf(reply("A cevabı", 100, 250)), null, "C cevabı", 300, cancelAsked = false)
        assertTrue(n.add)
        assertEquals(1, n.drop.size)
        assertTrue(ReplyOrder.newerQueued(reply("A cevabı", 100, 250), listOf(reply("C cevabı", 300, 260))))
        // Aynı mesaja ait iki cevap birbirini silmez; sürücünün mesajına dokunulmaz
        val same = ReplyOrder.plan(listOf(reply("ilk", 300)), null, "ikinci", 300, cancelAsked = false)
        assertTrue(same.add && same.drop.isEmpty())
        val drv = JobQueue.Task(JobQueue.Kind.MSG, text = "sürücü", why = "cevap", byDriver = true, createdAt = 100, askedAt = 100)
        assertTrue(ReplyOrder.plan(listOf(drv), null, "yeni", 300, cancelAsked = false).drop.isEmpty())
    }

    // ------------------------------------------------------------ Toparla ertelenir
    @Test fun toparlaSiraBosalmadanHaritalaraDonmez() {
        val chatRead = JobQueue.Task(JobQueue.Kind.CHAT_READ)
        val msg = JobQueue.Task(JobQueue.Kind.MSG, text = "x", why = "cevap")
        val call = JobQueue.Task(JobQueue.Kind.CALL, why = "kabul")
        val rota = route("kabul")
        assertEquals(chatRead, TidyDefer.frontBlocker(listOf(rota, chatRead)) { true })
        assertEquals(call, TidyDefer.frontBlocker(listOf(call)) { true })
        assertNull(TidyDefer.frontBlocker(listOf(rota)) { true })
        // Artık gerekmeyen iş ertelemez
        assertNull(TidyDefer.frontBlocker(listOf(msg)) { false })
        // Sohbet yalnız sohbeti yeniden açacak iş varken açık kalır
        assertEquals(msg, TidyDefer.chatBlocker(listOf(call, msg)) { true })
        assertNull(TidyDefer.chatBlocker(listOf(call)) { true })
    }

    @Test fun bildirimdenOkunanMesajRozetiAciklar() {
        val now = 100_000L
        // 22:28:12 bildirimden okundu, rozet 1 arttı
        assertTrue(BadgeNotif.explained(1, listOf(now - 3000), now))
        assertFalse(BadgeNotif.explained(2, listOf(now - 3000), now))
        assertFalse(BadgeNotif.explained(1, listOf(now - 15_000), now))
        assertFalse(BadgeNotif.explained(1, emptyList(), now))
        assertFalse(BadgeNotif.explained(0, listOf(now), now))
    }
}
