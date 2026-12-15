package com.hakan.tagasistan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 15.12 gece kayıtları: 22:02 / 22:06 yazan yolcunun aranması, 22:17 çelişkili iki süre mesajı, 22:21 iş ortasında
 * servisin yeniden başlaması, 23:01 selfie için Meşgul'e alınma.
 */
@RunWith(RobolectricTestRunner::class)
class NightFixTest {
    private fun screen(s: String) = s.split(" | ")

    // ------------------------------------------------------------------ 22:21: akış durumu geri yüklenir

    @Test fun flowSaveRoundTrip() {
        val f = Tracker.FlowSave(
            navAt = 1_000L, nearDone = false, nearMsgSent = false, contacted = true, jobFlowAt = 900L,
            kabulSentAt = 1_200L, lastPassengerMsgAt = 1_100L,
            sent = listOf("Merhaba, yoldayım. Yaklaşık 8 dk içinde oradayım.", "Yaklasik 7 dakikaya oradayim."),
            notified = listOf("kac dakika"),
        )
        val back = Tracker.FlowSave.fromJson(org.json.JSONObject(f.toJson().toString()))
        assertEquals(f, back)
    }

    @Test fun flowSaveMissingOrOld() {
        assertNull(Tracker.FlowSave.fromJson(null))
        // Eski sürümün kaydında alan yok: varsayılanlar
        assertEquals(Tracker.FlowSave(), Tracker.FlowSave.fromJson(org.json.JSONObject()))
    }

    @Test fun flowSaveKeepsLastTexts() {
        val many = (1..50).map { "m$it" }
        val back = Tracker.FlowSave.fromJson(Tracker.FlowSave(sent = many).toJson())!!
        assertEquals(Tracker.FlowSave.MAX_TEXTS, back.sent.size)
        assertEquals("m50", back.sent.last())
    }

    @Test fun restoredSentTextsAreAssistants() {
        // Geri yüklenen mesajlar asistanın sayılır: "Sen yazışırken görüldü" denmez
        val s = ChatGuard.State()
        s.sent += "Merhaba, yoldayım. Yaklaşık 8 dk içinde oradayım."
        val m = Chat.Msg("Merhaba, yoldayım. Yaklaşık 8 dk içinde oradayım.", "22:17")
        assertEquals(ChatGuard.Kind.ASSISTANT, ChatGuard.judge(m, s, 0L, 22 * 60 + 27, true, 0L))
    }

    // ------------------------------------------------------------------ 22:02 / 22:06: yazan yolcu arandı

    @Test fun skipCallWhenPassengerWroteDuringFlow() {
        val created = 10_000L
        assertTrue(AutoCall.skipAfterPassengerMsg(false, 13_000L, created))    // "Bekliyorum" akış sürerken okundu
        assertFalse(AutoCall.skipAfterPassengerMsg(false, 9_000L, created))    // akıştan önceki mesaj: wanted() bakar
        assertFalse(AutoCall.skipAfterPassengerMsg(false, 0L, created))
        assertFalse(AutoCall.skipAfterPassengerMsg(true, 13_000L, created))    // sürücünün kendi araması her zaman
    }

    @Test fun chatBadge() {
        val none = screen("İptal Et | Güvenlik | TAG | B. A.(4.78 ★)\n₺265 | Yol Tarifi | Adresteyim")
        val one = screen("İptal Et | Güvenlik | TAG\n1 | B. A.(4.78 ★)\n₺265 | Yol Tarifi | Adresteyim")
        val two = screen("İptal Et\n04:42 | Güvenlik | TAG\n2 | B. A.(4.78 ★)\n₺265 | Yol Tarifi | Kodu Gir")
        assertEquals(0, MartiScreen.chatBadge(none))
        assertEquals(1, MartiScreen.chatBadge(one))
        assertEquals(2, MartiScreen.chatBadge(two))
        // Müsait ana ekranındaki dönen yazı rozet değildir; TAG başlığı yoksa bilinmiyor
        assertEquals(null, MartiScreen.chatBadge(screen("Meşgul | Müsait | TAG\nYolcu aranıyor\nNereye?\nİstanbul, İstanbul")))
        assertNull(MartiScreen.chatBadge(screen("Yolcuyu Ara | Neredesiniz?")))
    }

    @Test fun badgeRiseAfterArrivalLine() {
        // 22:05:46: Adresteyim'den 1 sn sonra rozet 0 → 1 (Martı'nın "kodu girip…" satırı): yolcu sayılmaz
        assertEquals(0 to true, AutoCall.badgePassengerRise(0, 1, 45_000L, 46_000L, false))
        // 22:06:01: 1 → 2 (yolcunun "Bekliyorum"u): satır zaten düşüldü, yolcu sayılır
        assertEquals(1 to false, AutoCall.badgePassengerRise(1, 2, 45_000L, 61_000L, true))
        // Adresteyim yokken her artış yolcudur
        assertEquals(1 to false, AutoCall.badgePassengerRise(0, 1, 0L, 61_000L, false))
        // Adresteyim'den çok sonra: yolcu
        assertEquals(1 to false, AutoCall.badgePassengerRise(0, 1, 45_000L, 45_000L + AutoCall.ARRIVE_LINE_MS + 1, false))
        // Aynı anda iki artış: biri Martı'nın, biri yolcunun
        assertEquals(1 to true, AutoCall.badgePassengerRise(0, 2, 45_000L, 47_000L, false))
        assertEquals(0 to false, AutoCall.badgePassengerRise(2, 0, 0L, 1L, false))
    }

    // ------------------------------------------------------------------ 22:17: "8 dk" + "7 dakika"

    @Test fun asksWhereWithoutTurkishLetters() {
        listOf("kac dakika", "Kac dk", "KAÇ DAKİKA", "kaç dakikaya gelirsiniz", "kac dakkada", "nerdesiniz", "NEREDESİNİZ",
            "yakin misiniz", "Geliyor musunuz?")
            .forEach { assertTrue(it, Chat.asksWhere(it)) }
        listOf("Tamam", "Bekliyorum", "Kapının önündeyim").forEach { assertFalse(it, Chat.asksWhere(it)) }
        assertEquals("kac dakika", Chat.fold("KAÇ  DAKİKA"))
    }

    @Test fun etaAlreadySent() {
        val now = 100_000L
        assertTrue(Reply.etaAlreadySent(true, 0L, now, now))               // kabul mesajı sırada / gönderiliyor
        assertTrue(Reply.etaAlreadySent(false, now - 6_000, now - 6_000, now))  // 22:17:52: soru okundu, kabul az önce gitti
        assertTrue(Reply.etaAlreadySent(false, now - 60_000, now - 70_000, now)) // kabul sorudan sonra gitti
        assertFalse(Reply.etaAlreadySent(false, now - 60_000, now - 50_000, now)) // kabul eski, soru yeni
        assertFalse(Reply.etaAlreadySent(false, 0L, now, now))
    }

    @Test fun mentionsDuration() {
        assertTrue(Reply.mentionsDuration("Yaklasik 7 dakikaya oradayim."))
        assertTrue(Reply.mentionsDuration("Yaklaşık 8 dk içinde oradayım."))
        assertTrue(Reply.mentionsDuration("yedi dakika"))
        assertFalse(Reply.mentionsDuration("Birazdan oradayım, bekliyorum."))
        assertFalse(Reply.mentionsDuration("Dakikalar içinde geliyorum"))
    }

    // ------------------------------------------------------------------ 23:01: selfie için Meşgul'e alındı

    @Test fun busyNotice() {
        assertTrue(MartiScreen.isBusyNotice("Selfie doğrulaması gerektiği için durumun meşgule alındı. Selfie çekip onaylandıktan sonra tekrar müsaite geçebilirsin."))
        assertTrue(MartiScreen.isBusyNotice("Durumun meşgule çekildi"))
        assertTrue(MartiScreen.isBusyNotice("DURUMUN MEŞGULE ALINDI"))
        assertFalse(MartiScreen.isBusyNotice("Meşgul"))
        assertFalse(MartiScreen.isBusyNotice("Müsait'e geçmek için dokun"))
    }

    @Test fun statusWithUnratedCard() {
        val card = screen("TAG | Değerlendirilmemiş TAG Yolculuğun Var! | Kağıthane/İstanbul | Özer Sokak")
        val notice = screen("Selfie doğrulaması gerekli 📸\nSelfie doğrulaması gerektiği için durumun meşgule alındı. | TAG | " +
            "Değerlendirilmemiş TAG Yolculuğun Var! | Kağıthane/İstanbul")
        assertEquals(false, MartiScreen.statusOf(card))
        assertEquals(false, MartiScreen.statusOf(notice))
        assertTrue(MartiScreen.isBusyNotice(notice))
        assertEquals(true, MartiScreen.statusOf(screen("Gümüş | Meşgul | Müsait | TAG\nYolcu aranıyor\nNereye?\nİstanbul")))
        assertEquals(false, MartiScreen.statusOf(screen("Gümüş | Meşgul | Müsait | TAG")))
        assertNull(MartiScreen.statusOf(screen("İptal Et | Güvenlik | TAG | Yol Tarifi")))
    }
}
