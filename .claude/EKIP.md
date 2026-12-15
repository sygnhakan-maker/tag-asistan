# TAG Asistan geliştirme ekibi — çalışma düzeni

Telefon (Geliştirici modu açıkken) 30 dakikada bir kaydı `sygnhakan-maker/tag-asistan-kayit` deposuna
`kayit/TagAsistan_kayit_YYYYMMDD_HHMMSS.zip` olarak yükler. Zamanlanmış görev saatte bir ekibi çalıştırır.

## Bir çalışma turu
1. **Yeni kayıt var mı?** `tag-asistan-kayit` deposunda `analiz/son_incelenen.txt` içindeki adından sonraki
   zip'ler yeni kayıttır. Yoksa hiçbir şey yapma, bildirim gönderme, bitir.
2. **Paralel inceleme:** `hata-denetcisi` ve `akis-analisti` yeni zip(ler)i inceler (Agent aracı, aynı mesajda).
   Ekran görüntülerinde perde/kart görünüyorsa ya da bulgu arayüzle ilgiliyse `arayuz-sanatcisi` da bakar.
3. **Önceliklendir:** Koordinatör bulguları birleştirir, tekrarları atar; KRİTİK ve YÜKSEK olanları seçer.
4. **Düzelt:** `duzeltici` (arayüz işleri `arayuz-sanatcisi`) kodlar, test eder, derler. Derleme ve testler
   geçmezse o değişiklik yayına girmez.
5. **Yayınla:** Sürüm numarası artırılır, `main`'e push edilir. GitHub Actions APK'yı derleyip `son-surum`
   yayınına koyar. Telefon yeni sürümü görünce "Yeni sürüm var" bildirimi gösterir; kurulum sürücünün
   elindedir (otomatik kurulmaz).
6. **Kaydet ve bildir:** `analiz/RAPOR_<zip adı>.md` (bulgular + yapılanlar) ve `analiz/son_incelenen.txt`
   kayıt deposuna yazılır. Sürücüye kısa bir bildirim: "vX.Y.Z yayında: …" ya da "Kayıt temiz".

## Değişmez kurallar
- Yapay zekâ (Gemini) asla iş kabul etmez, iptal etmez, ödeme/durum değiştirmez.
- Kişisel veriler (isim, telefon, plaka) rapora ve commit'e yazılmaz.
- Bir turda en fazla ~5 düzeltme; büyük yeniden tasarımlar birkaç tura bölünür.
