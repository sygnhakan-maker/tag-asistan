package com.hakan.tagasistan

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Yapay zekâ denetçisi (Ayarlar > Yapay zekâ > Yapay zekâ denetçisi).
 *
 * 1) [onUnknownScreen]: bir akış adımı tanınmayan bir pencereye takılınca çağrılır. Ekranın imzası çıkarılır;
 *    telefondaki kural defterinde bu imza için karar varsa doğrudan uygulanır, yoksa (Gemini hazırsa) maskelenmiş
 *    yazılarla Gemini'ye sorulur. Gemini'nin yetkisi yalnız zararsız bir düğmeye basmak, beklemek ya da sürücüye
 *    bırakmaktır: kabul/iptal/ödeme/durum değiştiren düğmeler ([FORBIDDEN]) hiçbir koşulda basılmaz.
 *    Karar deftere yazılır; aynı pencere bir daha sorulmaz.
 * 2) [onJobFinished]: geliştirici modunda, biten işin kayıt satırlarını Gemini'ye denetletir; bulgular
 *    "YZ-DENETİM" satırları olarak kayda yazılır (ekip buradan başlar).
 */
object Supervisor {
    const val BAS = "bas"
    const val BEKLE = "bekle"
    const val SOR = "surucuye_sor"

    data class Decision(val action: String, val button: String = "", val reason: String = "")

    private const val SP = "yz_denetci"
    private const val KEY_BOOK = "defter"
    private const val MAX_BOOK = 300

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val inflight = HashSet<String>()
    private val budget = Budget(perMinute = 3, perDay = 60)

    // ------------------------------------------------------------ saf yardımcılar (birim testli)

    /** Türkçe karakter ve büyük/küçük harf duyarsız karşılaştırma için sadeleştirir. */
    fun fold(s: String): String = s.lowercase(Locale("tr", "TR"))
        .replace('ı', 'i').replace('ğ', 'g').replace('ü', 'u').replace('ş', 's')
        .replace('ö', 'o').replace('ç', 'c').replace('â', 'a').replace('î', 'i').replace('û', 'u')
        .replace("̇", "")   // İ'nin küçültülmesinden kalan nokta

    /** Gemini'nin asla basamayacağı düğmeler (içerme ile; Türkçe karakter ve harf duyarsız). */
    val FORBIDDEN = listOf(
        "Kabul", "Kabul et", "İptal", "İptal et", "İşi iptal et", "Reddet", "Ödeme", "Nakit", "Müsait", "Meşgul",
        "Çevrimdışı", "Sil", "Onayla", "Gönder", "Yolculuğu bitir", "Bitir",
    )
    private val forbiddenFolded = FORBIDDEN.map { fold(it) }

    fun isForbidden(button: String): Boolean {
        val f = fold(button)
        return forbiddenFolded.any { f.contains(it) }
    }

    // Kişisel veri: telefon (7+ rakamlı dizi), plaka (34 ABC 123 / 34ABC123), isim gibi görünen büyük harfli kelime çiftleri
    private val phoneRe = Regex("""\+?\d[\d\s().-]{5,}\d""")
    private val plateRe = Regex("""\b(?:0[1-9]|[1-7]\d|8[01])\s?[A-ZÇĞİÖŞÜ]{1,3}\s?\d{2,5}\b""")
    private const val UP = "A-ZÇĞİÖŞÜ"
    private const val LO = "a-zçğıöşü"
    /** Büyük harfle başlayan ardışık kelimeler; içinden isim gibi görünen çiftler ayıklanır. */
    private val capsRunRe = Regex("""(?<![\p{L}])[$UP][$LO]+(?:\s+[$UP][$LO]+)+(?![\p{L}])""")
    /** Ekran düğmelerinde sık geçen sözcükler: bunlardan biri olan çift isim sayılmaz ("Yol Tarifi", "Daha Sonra"). */
    private val uiWords = setOf(
        "tamam", "devam", "et", "kapat", "geri", "don", "yol", "tarifi", "tekrar", "dene", "daha", "sonra", "simdi",
        "degil", "ayarlar", "ayarlara", "git", "izin", "ver", "hayir", "evet", "anladim", "guncelle", "guncelleme",
        "baslat", "yolculugu", "yolculuk", "adrese", "adreste", "vardim", "ara", "mesaj", "harita", "haritalar",
        "konum", "ac", "atla", "tumu", "uygulama", "uygulamayi", "bildirim", "bildirimler", "yardim", "destek",
        "google", "maps", "marti", "tag", "surucu", "yolcu", "bekle", "cik", "cikis", "giris", "yap", "oku", "goster",
        "gizle", "hatirlat", "sor", "kontrol", "kaydet", "iptal", "kabul", "musait", "mesgul", "bitir", "gonder",
        "onayla", "sil", "reddet", "odeme", "nakit", "yeni", "surum", "is", "isi", "kod", "kodu", "gir", "puan", "ver",
        "fotograf", "selfie", "cek", "kamera", "rota", "navigasyon", "durak", "teklif", "kazanc", "profil", "menu",
    )

    /** Gemini'ye gitmeden önce: telefon, plaka, isim gibi görünen çiftler silinir; [Recorder.mask] de uygulanır. */
    fun mask(s: String): String {
        var t = s.replace(phoneRe) { m -> if (m.value.count { it.isDigit() } >= 7) "[tel]" else m.value }
        t = t.replace(plateRe, "[plaka]")
        t = t.replace(capsRunRe) { m -> maskNames(m.value.split(Regex("""\s+"""))) }
        return Recorder.mask(t)
    }

    /** Büyük harfli kelime dizisinde, ekran sözcüğü olmayan en az iki ardışık kelime "[isim]" olur ("Yolcu Ahmet Yılmaz"). */
    private fun maskNames(words: List<String>): String {
        val out = ArrayList<String>()
        var i = 0
        while (i < words.size) {
            if (fold(words[i]) in uiWords) { out += words[i]; i++; continue }
            var j = i
            while (j < words.size && fold(words[j]) !in uiWords) j++
            if (j - i >= 2) out += "[isim]" else out += words.subList(i, j)
            i = j
        }
        return out.joinToString(" ")
    }

    /**
     * Ekranın imzası: yazılar maskelenir, rakamlar ve noktalama atılır, ilk 12 kısa (≤40 harf) yazı
     * sadeleştirilip paket adıyla birlikte özetlenir. Aynı pencere başka yolcu/saat/tutarla da aynı imzayı verir.
     */
    fun signature(pkg: String, texts: List<String>): String {
        val parts = texts.asSequence()
            .map { fold(mask(it)).replace(Regex("""[0-9]"""), "").replace(Regex("""[^a-z\[\] ]"""), " ")
                .replace(Regex("""\s+"""), " ").trim() }
            .filter { it.isNotEmpty() && it.length <= 40 }
            .distinct().take(12).toList()
        val md = MessageDigest.getInstance("SHA-1").digest((pkg + "|" + parts.joinToString("|")).toByteArray())
        return md.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** Model cevabını çözer; tanınmayan biçimde null. */
    fun parse(raw: String?): Decision? {
        if (raw.isNullOrBlank()) return null
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        val o = try { JSONObject(raw.substring(a, b + 1)) } catch (_: Exception) { return null }
        val e = fold(o.optString("eylem")).trim().replace(' ', '_')
        val reason = o.optString("neden").trim().replace(Regex("""\s+"""), " ").take(140)
        val button = o.optString("dugme").ifBlank { o.optString("düğme") }.trim()
        return when (e) {
            BAS -> if (button.isBlank()) Decision(SOR, "", "düğme yazılmadı") else Decision(BAS, button.take(80), reason)
            BEKLE -> Decision(BEKLE, "", reason)
            SOR, "surucu_sor", "surucuye_birak" -> Decision(SOR, "", reason)
            else -> null
        }
    }

    /**
     * Kararı ekrana göre denetler: "bas" ise düğme yasaklı olmamalı ve ekrandaki bir yazıyla (maskeli ya da
     * asıl haliyle) birebir eşleşmeli; eşleşen asıl yazı döner. Olmazsa karar "sürücüye sor"a döner.
     */
    fun resolve(d: Decision, texts: List<String>): Decision {
        if (d.action != BAS) return d
        if (isForbidden(d.button)) return Decision(SOR, "", "yasaklı düğme: ${d.button}")
        val want = fold(d.button).trim()
        var i = texts.indexOfFirst { fold(mask(it)).trim() == want }
        if (i < 0) i = texts.indexOfFirst { fold(it).trim() == want }
        if (i < 0) return Decision(SOR, "", "düğme ekranda yok: ${d.button}")
        val orig = texts[i]
        if (isForbidden(orig)) return Decision(SOR, "", "yasaklı düğme: $orig")
        return d.copy(button = orig)
    }

    /** Dakikalık ve günlük Gemini çağrı sınırı. */
    class Budget(private val perMinute: Int, private val perDay: Int) {
        private val recent = ArrayDeque<Long>()
        var day = ""; var dayCount = 0
        @Synchronized fun tryTake(now: Long, today: String): Boolean {
            if (today != day) { day = today; dayCount = 0 }
            while (recent.isNotEmpty() && now - recent.first() >= 60_000) recent.removeFirst()
            if (recent.size >= perMinute || dayCount >= perDay) return false
            recent.addLast(now); dayCount++
            return true
        }
    }

    private val noisyTags = listOf("EKRAN", "AGAC", "GORUNTU", "DOKUNUŞ", "YZ-DENETİM")
    private val tagRe = Regex("""^\[[^\]]*] \[([^\]]*)]""")

    /**
     * Biten işe ait anlamlı satırlar: ekran/ağaç/görüntü/dokunuş satırları atılır; bir önceki işin "İŞ" satırından
     * sonrası alınır (sondaki İŞ satırı bu işin kendisi sayılır), en çok [max] satır.
     */
    fun jobLines(lines: List<String>, max: Int = 150): List<String> {
        val kept = lines.filter { l ->
            if (l.isBlank()) return@filter false
            val tag = tagRe.find(l)?.groupValues?.get(1) ?: return@filter false
            noisyTags.none { tag.startsWith(it) }
        }
        val jobIdx = kept.indices.filter { tagRe.find(kept[it])?.groupValues?.get(1) == "İŞ" }
        // Sondaki İŞ satırı (son 5 satırda) bu işin kapanışıdır; başlangıç ondan önceki İŞ satırının ardı
        val lastJ = jobIdx.lastOrNull()
        val prev = if (lastJ != null && lastJ >= kept.size - 5) jobIdx.dropLast(1).lastOrNull() else lastJ
        val from = if (prev != null) prev + 1 else 0
        return kept.subList(from, kept.size).takeLast(max).map { mask(it).take(300) }
    }

    /** Denetim cevabını en çok 5 kısa maddeye böler. */
    fun reviewItems(raw: String?): List<String> = raw.orEmpty().lines()
        .map { it.trim().replace(Regex("""^(?:[-*•]+|\d+[.)])\s*"""), "").replace("**", "").trim() }
        .filter { it.isNotEmpty() }
        .take(5).map { it.take(220) }

    // ------------------------------------------------------------ kural defteri

    private fun book(ctx: Context): JSONObject = try {
        JSONObject(ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(KEY_BOOK, "{}") ?: "{}")
    } catch (_: Exception) { JSONObject() }

    @Synchronized private fun remember(ctx: Context, sig: String, d: Decision, step: String) {
        val b = book(ctx)
        b.put(sig, JSONObject().put("e", d.action).put("d", d.button).put("n", d.reason)
            .put("s", step).put("t", System.currentTimeMillis()))
        // Defter büyümesin: en eski kararlar atılır
        if (b.length() > MAX_BOOK) {
            val keys = b.keys().asSequence().toList().sortedBy { b.optJSONObject(it)?.optLong("t") ?: 0L }
            keys.take(b.length() - MAX_BOOK).forEach { b.remove(it) }
        }
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString(KEY_BOOK, b.toString()).apply()
    }

    /** Öğrenilen karar sayısı (Ayarlar). */
    fun learnedCount(ctx: Context): Int = book(ctx).length()

    fun clearBook(ctx: Context) {
        ctx.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().remove(KEY_BOOK).apply()
        Recorder.log(ctx, "YZ-KARAR", "Öğrenilen kararlar temizlendi")
    }

    // ------------------------------------------------------------ çağrılar

    private const val SCREEN_SYSTEM =
        "Sen bir Martı TAG sürücü asistanının ekran denetçisisin. Asistan bir akış adımında tanımadığı bir pencereye takıldı. " +
        "Sana ekrandaki yazılar verilecek (kişisel bilgiler [isim], [tel], [plaka] diye gizlendi). " +
        "Pencereyi güvenle geçmek için TEK bir eylem seç ve yalnız şu JSON'lardan birini döndür: " +
        "{\"eylem\":\"bas\",\"dugme\":\"<ekrandaki yazılardan biri, aynen>\",\"neden\":\"...\"} ya da " +
        "{\"eylem\":\"bekle\",\"neden\":\"...\"} ya da {\"eylem\":\"surucuye_sor\",\"neden\":\"...\"}. " +
        "Kurallar: İşi, parayı ya da sürücünün durumunu değiştiren hiçbir düğmeyi seçme (Kabul, İptal, Reddet, Ödeme, Nakit, " +
        "Müsait, Meşgul, Çevrimdışı, Sil, Onayla, Gönder, Bitir ve benzerleri). Yalnız bilgi ya da uyarı penceresini kapatan " +
        "zararsız düğmeleri seç (Tamam, Kapat, Anladım, Daha sonra, Geri gibi). Pencere kendiliğinden geçecek gibiyse (yükleniyor) bekle. " +
        "Emin değilsen surucuye_sor. neden en çok 12 kelime, Türkçe."

    private const val REVIEW_SYSTEM =
        "Sen bir Android sürücü asistanının (Martı TAG) akış denetçisisin. Sana asistanın bir iş boyunca yazdığı kayıt satırları verilecek. " +
        "Bu iş akışında hata, gecikme ya da gereksiz tekrar var mı? En fazla 5 madde yaz; her madde tek kısa satır, Türkçe, " +
        "ilgili saat damgasıyla başlasın. Sorun yoksa yalnız \"Sorun görülmedi\" yaz. Kayıtta olmayan bir şey uydurma."

    private fun today() = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    private fun budgetOk(ctx: Context): Boolean {
        val sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)
        synchronized(budget) {
            // Günlük sayaç uygulama yeniden açılsa da sürsün
            if (budget.day.isEmpty()) { budget.day = sp.getString("gun", "") ?: ""; budget.dayCount = sp.getInt("gunSay", 0) }
            val ok = budget.tryTake(System.currentTimeMillis(), today())
            sp.edit().putString("gun", budget.day).putInt("gunSay", budget.dayCount).apply()
            return ok
        }
    }

    private fun onMain(r: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) r() else main.post(r)
    }

    /** Kararı uygular ve kayda yazar. Ana iş parçacığında çağrılır. */
    private fun apply(ctx: Context, sig: String, step: String, d: Decision, source: String, tap: (String) -> Boolean) {
        var note = ""
        when (d.action) {
            BAS -> note = try { if (tap(d.button)) "" else " · basılamadı" } catch (e: Exception) { " · basılamadı (${e.message})" }
            SOR -> try {
                android.widget.Toast.makeText(ctx, "Asistan bu pencereyi tanımadı, bakman gerek", android.widget.Toast.LENGTH_LONG).show()
            } catch (_: Exception) {}
        }
        val what = if (d.action == BAS) "$BAS ${d.button}" else d.action
        Recorder.log(ctx, "YZ-KARAR", "$step · imza ${sig.take(6)} · $what · ${d.reason.ifBlank { "-" }} · kaynak: $source$note")
    }

    /**
     * Bir akış adımı tanınmayan bir pencere yüzünden takıldığında. [texts]: ekrandaki yazılar, [tap]: verilen yazıdaki
     * düğmeye basar (bastıysa true). Defterde karar varsa hemen, yoksa Gemini'nin cevabıyla ana iş parçacığında uygulanır.
     */
    fun onUnknownScreen(ctx: Context, pkg: String, texts: List<String>, step: String, tap: (String) -> Boolean) {
        try {
            val app = ctx.applicationContext ?: ctx
            val p = Prefs(app)
            if (!p.supervisor || p.safeMode || texts.isEmpty()) return
            val sig = signature(pkg, texts)
            book(app).optJSONObject(sig)?.let { o ->
                val d = resolve(Decision(o.optString("e"), o.optString("d"), o.optString("n")), texts)
                onMain { apply(app, sig, step, d, "defter", tap) }
                return
            }
            if (!Gemini.ready(p)) return
            synchronized(inflight) { if (!inflight.add(sig)) return }
            if (!budgetOk(app)) {
                synchronized(inflight) { inflight.remove(sig) }
                Recorder.detail(app, "YZ-KARAR", "$step · imza ${sig.take(6)} · Gemini sınırı doldu, sorulmadı")
                return
            }
            val masked = texts.map { mask(it).replace(Regex("""\s+"""), " ").trim().take(100) }.filter { it.isNotEmpty() }.take(40)
            val prompt = "Uygulama: $pkg\nAsistanın beklediği adım: $step\nEkrandaki yazılar (her satır bir öğe):\n" +
                masked.joinToString("\n") { "- $it" }
            Gemini.ask(app, p, SCREEN_SYSTEM, prompt, json = true) { out ->
                try {
                    val d0 = parse(out)
                    if (d0 == null) {
                        // Ağ/sınır hatası ya da anlaşılmayan cevap: deftere yazılmaz, bir dahakine yine sorulabilir
                        Recorder.log(app, "YZ-KARAR", "$step · imza ${sig.take(6)} · cevap alınamadı/anlaşılamadı · kaynak: gemini")
                        return@ask
                    }
                    // Deftere ekrandaki eşleşen yazı (maskeli) yazılır; uygulanırken yine ekranla eşlenir
                    val d = resolve(d0, texts)
                    remember(app, sig, if (d.action == BAS) d.copy(button = mask(d.button)) else d, step)
                    onMain { apply(app, sig, step, d, "gemini", tap) }
                } catch (_: Exception) {
                } finally {
                    synchronized(inflight) { inflight.remove(sig) }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** İş bitince (geliştirici modu ve Gemini açıkken): işin kayıt satırlarını denetletir. Hata olursa sessiz kalır. */
    fun onJobFinished(ctx: Context) {
        try {
            val app = ctx.applicationContext ?: ctx
            val p = Prefs(app)
            if (!p.devMode || !p.supervisor || !Gemini.ready(p)) return
            Recorder.tail(app) { lines ->
                try {
                    val job = jobLines(lines, 150)
                    if (job.size < 3 || !budgetOk(app)) return@tail
                    Gemini.ask(app, p, REVIEW_SYSTEM, "İşin kayıt satırları:\n" + job.joinToString("\n")) { out ->
                        try { reviewItems(out).forEach { Recorder.log(app, "YZ-DENETİM", it) } } catch (_: Exception) {}
                    }
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }
    }
}
