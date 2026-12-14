# Co-Pilot (TAG Asistan)

> **v0.9.25** · İş akışı tek plana indirildi, mod seçenekleri sadeleşti. Sıra: kabul → Martı'dan yol tarifi → Haritalar'da Başla → navigasyon doğrulanır → yolcuya mesaj, ayardaki sürede cevap yoksa arama (ya da ayar "Sadece ara" ise doğrudan arama) → ayardaki mesafeye gelince Martı öne gelir, "yaklaşık 150 metre kaldı" mesajı gider, Adresteyim'e basılır, kod kartı açılır, cevap gelmezse yolcu aranır → kod → varış rotası → Bitir → sıradaki iş. Düzeltilenler: (1) Kodu Martı'ya elle girince varış rotası başlamıyordu (14.12 19:34 kaydı: Martı Haritalar'ı kendi açtı, Bitir paneli hiç görünmediği için asistan alış aşamasında kaldı, Başla'ya sürücü bastı); artık kod ekranında dört hane görüldükten sonra Haritalar rotayla öne gelirse yolcu alınmış sayılır, Martı'nın açtığı rota kapatılmadan doğrulanır ve Başla'ya basılır. (2) Yaklaşınca önce mesaj, sonra Adresteyim, cevap yoksa arama (eskiden ayara göre mesajsız Adresteyim + arama). (3) Yaklaşma ayrı aşama: kabulde yolcuyla görüşmüş ya da aramayı kapatmış olman yaklaşınca aramayı engellemez (14.12 18:31 ve 19:31'de arama "gerekmiyor" diye düştü). (4) Mesaj üç denemede gönderilemezse yolcu cevap beklenmeden aranır (14.12 19:27: sohbet açılamadı, ne mesaj gitti ne arama yapıldı). (5) "Mesaj at + hemen ara", "Sadece mesaj at" ve yaklaşma modları kalktı; kullanılmayan eski ayarlar (WhatsApp'tan konum, köprü seçimi, kendi rota planı, Martı'yı öne al, otomatik arama) koddan söküldü.
>
> **v0.9.24** · Sohbet yerine Martı'nın sol menüsü açılmaz (14.12 18:59 ve 19:27 kayıtları: Martı öne gelirken pencere kayarak açılıyor, o sırada soldaki menü düğmesi ekranın sağ yarısında okunup sohbet ikonu sanılıyordu). İkon artık yolculuk panelinin kendi sınırlarına göre seçilir; pencere yerine oturmadan basılmaz. Menü yine de açılırsa kapatılır: Geri tuşu bu menüde işlemediği için (17 kez basıldı, menü 4,5 dk açık kaldı; karşılama mesajı, yolcuya cevap, otomatik Adresteyim ve arama yapılamadı) menünün dışına dokunulur, olmazsa menü sola kaydırılır. İş yokken açtığın menüye dokunulmaz.
>
> **v0.9.23** · Perdenin alt satırında "Co-Pilot" düğmesi: basınca uygulama açılır. Baloncuğa iki kez dokununca da uygulama açılır (tek dokunuş perdeyi geri getirir, basılı tutma da çalışmaya devam eder).
>
> **v0.9.22** · Sıfırlama düğmesi ayarlara dokunmaz: yalnız kayıtlar silinir (işler, vardiyalar, harcamalar, gelen paralar, yakıt alımları, paket, saat istatistikleri). Otomatik kabul, otomatik yol tarifi, eşikler, mesajlar ve anahtarlar olduğu gibi kalır. (14.12 18:13 kaydı: sıfırlama otomatik kabulü kapatmış, iki iş perdede bekleyip kaçmıştı.)
>
> **v0.9.21** · Gelir-gider hesabı değişti: net = kazanç − ödenen giderler, günlük ve haftalık (Pazartesi–Pazar). Km × litre fiyatından yakıt hesabı tablodan çıktı (yalnız teklif değerlendirmesinde kalır). Gider = elle girdiklerin (yakıt, Martı paketi / üyelik, diğer) + Enpara kartından yakalananlar; vardiya ya da asistan kapalıyken girilen yakıt ve paket de sayılır. Depo ya da paket alınca gün ve hafta eksiyle başlar, kazandıkça yükselir. Elle girilen yakıt alımı ve paket artık Para sekmesinde birer gider satırı (dokunup düzeltilir, silinir); litre yazmadan yalnız tutarla yakıt girilebilir. Aynı yakıt ya da paket hem karttan gelip hem elle girildiyse bir kez sayılır. Gün kapalıyken girilen gider sıradaki güne yazılır. Ana ekranda ve perdede haftalık net görünür. Önceki sürümde elle girilmiş yakıt ve paketler güncellemede gidere alınır. Sıfırlamadan sonra otomasyon varsayılanları çalışan serviste yanlış okunuyordu (14.12 17:49 kaydı: otomatik selfie başlamadı); düzeltildi.
>
> **v0.9.20** · Bankadan yakalanan Martı ödemesinin paket türü seçilir: Para sekmesinde Martı satırına dokunup "Paket türünü seç" → 3 saatlik / günlük / haftalık. Paket o tutar ve ödeme saatiyle başlar; paket olarak işlenen ödeme ayrıca gider sayılmaz. Martı ödemesi vardiya kapalıyken de kaydedilir. Elle "3 saatlik paket aldım" düğmesi eklendi.
>
> **v0.9.19** · Sıfırlama düğmesi artık her şeyi siler: bütün kayıtlar (yakıt alımları, paket, saat istatistikleri dahil) ve bütün ayarlar. Yalnız Gemini ve GitHub anahtarları kalır. Önce yedek alınır.
>
> **v0.9.18** · Raporlar sekmesine "Raporları sıfırla (temiz sayfa)" düğmesi: işler, vardiyalar, harcamalar, gelen paralar ve yakıt alımları silinir; ayarlar, Martı paketi, litre fiyatı ve saat istatistikleri kalır. Vardiya kapalıyken çalışır, iki kez onay ister, silmeden önce yedek alır; yedek alınamazsa silmez.
>
> **v0.9.17** · Yakıt harcamasına litre yazılır: Para sekmesinde yakıt satırına dokunup "Litre yaz" seçilir (kategori Yakıt yapılınca da sorulur). Litre satırda görünür, litre fiyatı bu alımdan güncellenir ve alım yakıt geçmişine eklenir.
>
> **v0.9.16** · Harcamanın kategorisi sonradan düzeltilebilir: Para sekmesindeki harcama satırına dokununca kategori seçilir ya da harcama silinir (benzinlikten alınan sigara "Yakıt" sayılıyordu). Listede son 30 harcama görünür.
>
> **v0.9.15** · Gün artık saatle değil sürücünün kararıyla biter. "Bugün" raporu gece yarısında sıfırlanmaz; sürücü "Günü bitir" diyene kadar aynı günün kazancı ve iş sayısı birikir. "Vardiyayı bitir"e basınca "Mola mı, gün bitti mi?" diye sorulur: mola günü kapatmaz, moladan dönünce aynı güne eklenir. Vardiya kapalıyken ayrıca "Günü bitir" düğmesi görünür. Önceki bir tarihte başlamış ve en az 4 saattir çalışılmamış gün açık kaldıysa vardiya başlatılırken sorulur (Kapat, yeni gün başlat / Aynı güne devam et); kendiliğinden kapatılmaz. Günlük rapor dosyası da çalışma gününe göre yazılır. Haftalık ve aylık raporlar takvime göre kalır.
>
> **v0.9.14** · İşin çekirdeği sıfırdan yazıldı (24 kaydın tamamı tarandı; 14.12 15:47'de sürücü Ovacık Sk. yerine önceki işin adresi olan Çağlayan Sk.'ya götürüldü). Eski rota ve akış sıralama kodu silindi; yenisi şu derslere göre: (1) Yol Tarifi'ne basılmadan önce Haritalar'da açık kalan eski rota kapatılır ve kapandığı görülür (13.12 20:54, 14.12 03:22 ve 15:47'de eski işin rotası yeni işinki sanıldı). (2) Haritalar'ın açtığı rotanın mesafesi Martı'nın yazdığıyla, hedefi önceki rotanın hedefiyle karşılaştırılır; tutmazsa Başla'ya basılmaz, rota bir kez yeniden alınır, yine tutmazsa sürücüye söylenir. (3) Rota yalnız Martı'nın Yol Tarifi düğmesinden alınır: adresten konum bulma, kendi başına navigasyon açma, bağlantı yakalama ve WhatsApp'tan konum isteme söküldü. (4) İşler tek sırada yapılır (rota → mesaj → arama …); araya giren iş ya da perdedeki bir düğme öbürünü silmez, yarım kalan iş sıranın başına döner (kayıtlarda en az 12 kez mesaj ya da arama bu yüzden hiç yapılmadı). (5) Aramadan hemen önce yolcu yazmış mı, kod girilmiş mi diye bakılır. (6) Yolcu arandı, cevap yoksa iş kendiliğinden iptal edilmez: perdede sorulur (Tekrar ara / İşi iptal et / Bekle). (7) Yaklaşma yalnız Haritalar'ın "Kalan mesafe"sinden okunur; telefonun GPS'i kullanılmaz (GPS 88 m derken yolcu 470 m ötedeydi). Bunun için yolcuya giderken Haritalar önde kalır, Martı yalnız mesaj ve arama için öne gelir. (8) Yaklaşınca yolcuya mesaj atılır, cevap yoksa aranır (ayar: Yolcuya yaklaşınca). (9) Martı'nın "yolcu iptal etti" bildirimi gelir gelmez sıradaki işler durur. (10) Yolcunun mesajı bildirimde yazıyorsa sohbet açılmadan işlenir. Çekirdek mantık kayıtlardaki gerçek ekran yazılarıyla test edilir (`app/src/test`).
>
> **v0.9.13** · Teklif perdeye hemen düşer (14.12 05:49 kaydı): perde her ekran olayında 250 ms'lik beklemeyi baştan başlatıyordu; teklif ekranındaki sayaç yaklaşık 220 ms'de bir olay ürettiği için bekleme dolmuyor, ses çaldığı hâlde teklif kartı perdeye geç geliyordu. Artık teklif okunur okunmaz perdeye çizilir, perde de olaylar sürerken en geç 100 ms'de bir yenilenir. Teklifin perdeye kaç ms'de düştüğü kayda "PERDE · Teklif perdede" diye yazılır. Haritalar'da Başla artık süre beklemeden basılır: "önizleme 4 sn yerinde dursun" kuralı kalktı, düğme basılabilir olur olmaz basılır (önizleme 10 sn ekranda bekliyor, Başla'ya sen basıyordun). Yol tarifi alınırken baloncuğa dokunmak Martı'yı öne almaz; Haritalar arkaya düşerse bir kez geri getirilir. Rota beklenirken ekranda ne görüldüğü kayda "ROTA · Bekleniyor" diye yazılır. Perde artık yalnız kılıf: açık, kapalı ya da kaldırılmış olması asistanın hiçbir kararını değiştirmez (akış bekletme, bekçi, akış sonunda öne gelen uygulama perdeye bakmaz; vardiyada akış bitince altta Martı kalır). Baloncuk yalnız perdeyi indirir, alttaki uygulamayı değiştirmez. Martı'ya elle dokununca akışlar 12 sn yerine 2 sn bekler. Senin yaptığın işi asistan bir daha yapmaz: Yol Tarifi'ne ya da Başla'ya sen bastıysan, Adresteyim'e sen bastıysan, yolcuya sohbetten sen yazdıysan o adım atlanır ve kayda "sen basmışsın / sen yazmışsın, atlandı" yazılır (arama için bu kural zaten vardı).
>
> **v0.9.12** · Akış sadeleşti, çakışan eski kurallar ayıklandı (14.12 03:56 kaydı). Perde tek kurala bağlı: asistanın kullandığı her ekranın üstünde durur (Martı, Haritalar, telefon / arama ekranı, asistan yazarken WhatsApp), alttaki uygulama değişirken kıpırdamaz; yalnız sen kaldırırsan (alttakini göster / Harita düğmesi; baloncukla geri gelir) ve telefon çalarken kalkar. Kullanılmayan eski kurallar koddan söküldü: asistanın kendi rota planı (köprü bacağı, ücretli geçişten kaçınma, adrese yedek navigasyon, eski rotayı kapatma, mesafe karşılaştırması), yaklaşık 370 satır. Yeni rota doğru anlaşılır: eski navigasyonun mesafesi araç ilerledikçe değiştiği için 1 sn'de "yeni rota açıldı" denip Martı'ya dönülüyor, Haritalar yeni rotayı başlatamıyordu (iptal edilen işin rotasıyla yola çıkıldı); artık araya başka bir Haritalar ekranı girmesi ya da mesafenin/sürenin sıçraması beklenir, bekleme 45 sn. Önizleme navigasyona kendiliğinden dönerse "Başla olmadı" denmez; önizleme 4 sn yerinde durursa Başla'ya basılır. Yolcu konumunu değiştirince çıkan "Yeniden Rota Al" penceresi kapatılır ve yol tarifi yeniden alınır (pencere tanınmadığı için bütün akışlar 1 dakika "Ana panel"de takılıyor, yolcuya cevap gitmiyordu); tanınmayan başka Martı pencereleri de Vazgeç / Kapat / Tamam ile, olmazsa Geri ile kapatılır. Otomatik Adresteyim yeniden tek kurala bağlı: ayarlanan mesafeye girince basılır ("Haritalar'ın kalan mesafesi" ve "araç 8 sn dursun" şartları perde açıkken hiç sağlanmıyordu); mesafe 30 sn'de bir kayda yazılır. Kendiliğinden basılınca yolcuya "Yaklaştım, birazdan oradayım." yazılır, perdeden basınca "Adrese geldim, sizi bekliyorum.". Araya başka iş girdiği için gönderilemeyen mesaj kaybolmaz, sıradaki boşlukta gönderilir. "Tamam inşallah", "Tamamdır bekliyorum" gibi onay mesajlarına yapay zekâ cevap yazmaz.
>
> **v0.9.11** · Rota hızlandı: Haritalar'daki eski rota artık kapatılmaz (her işte 5-7 sn sürüyordu); kabulden sonra Martı'daki Yol Tarifi düğmesi etkinleşir etkinleşmez basılır, Martı'nın açtığı navigasyon eskisinin yerine geçer, önizleme çıkarsa Başla'ya asistan basar. Yeni rota, Haritalar'daki süre/mesafe değişince ya da "Navigasyon başlatılıyor" bildiriminden anlaşılır; Android Auto'da telefonda Haritalar öne gelmezse 8 sn'de bir kez bakılır. Önce rota, sonra kabul mesajı. Perde gidip gelmez: perde açıkken dinlenme hâli Martı + perde; mesaj, arama, sohbet bitince Haritalar öne alınmaz (harita araç ekranında; telefonda perdedeki Harita düğmesiyle geçilir, sen geçtiysen 3 dk geri çekilmez). Kendi sesler: telefonun bildirim sesi kullanılmaz; yeni iş, yolcu iptali, ödeme (kasa) ve diğerleri için ayrı sesler (Ayarlar → Ekran ve ses → Sesleri dene). Yolcu iptal ederse iptal sesi + araç kartı; sen iptal ettiysen ses çalmaz. İşi iptal et: perdede (yolcuya giderken) ve Android Auto panelinde (sağ üstte İptal) sebep sorulur: Martı'nın sebepleri ya da "İptal etmek istemiyorum"; seçilince Martı'da İptal Et → sebep → "İptal et" onayı sırayla yapılır. Perdede yolcuya giderken işin tutarı yazar. Android Auto kartları iki biçimde (mesaj / araç uygulaması) gönderilir; Ayarlar → Android Auto'da ikisi ayrı denenip seçilebilir, her kart kayda yazılır.
>
> **v0.9.10** · Sesler sadeleşti: gizli modda yalnız yeni iş gelince bildirim sesi, ödeme gelince (Enpara ya da Nakit ödendi) kasa sesi çalar; geri kalan her şey sessiz, perdede yazılı. Yapay zekâ cevabı artık bekletilmez: bir akış bitince sıradaki mesaj hemen gönderilir (kayıtta 2-6 dk gecikiyordu). Kod girildikten sonra "yolcu yazmadı" diye arama yapılmaz. Rota beklenirken Haritalar 12 sn'de öne gelmediyse bir kez öne alınıp bakılır (40 sn boşuna bekleniyordu). Nakit tutarı "Yolcudan Alınacak Tutar"dan okunur (uzak eşleşme bonusu ücret sanılıyordu).
>
> **v0.9.9** · Yeni ad: Co-Pilot (uygulama, baloncuk, Android Auto paneli ve kartları). "Açtığını kapat": her iş Martı'nın ana yolculuk paneline + perdeye döner, Haritalar arkada kalır. Mesaj gönderilince sohbet kapanır; yolcu yazınca Martı'nın bildirimiyle sohbet açılır, okunur, cevap verilir, yeniden kapanır. Adresteyim'den sonra Martı'nın kod ekranı açık bırakılmaz (açık kalınca "Yolcuyu ara" bulunamıyordu); kod girilince açılıp Yolculuğu Başlat'a basılır. Arama bitince telefon uygulaması (tuş takımı / arama ekranı) kapatılır, navigasyon varsa Haritalar'a dönülür. Bekçi: akış yokken asistanın bıraktığı sohbet/kod ekranı/planlayıcı 10 sn'den uzun açık kalırsa kapatılır (sen Martı'yı elle kullanıyorsan dokunmaz). Her kapatma kayda "TOPARLA" diye yazılır.
>
> **v0.9.8** · Rota artık tamamen Martı'nın: asistan yalnız Martı'daki Yol Tarifi'ne basar ve navigasyonu başlatır; kendi rota planı (Avrasya/Yavuz Sultan kaçınma, ücretsiz rota, "önce köprü", adres yazısından yedek rota) kaldırıldı. Yanlış yakaya rota veren "Yol Tarifi, İstanbul" yedek navigasyonu bu yüzden yok. Kabul mesajı rotadan önce gönderilir (eskiden ~30 sn sonra). Cevap gelmezse arama, Martı'nın kod ekranı açıkken önce onu kapatır. Otomatik Adresteyim: adres konumuna ayarlanan mesafeden yakın ve 8 sn durmuşsan basılır (Android Auto'da Haritalar kalan mesafeyi vermediği için tetiklenmiyordu). Android Auto: kartlar CarAppExtender ile gönderilir, araç ekranında bildirim olarak düşer (teklif, iş kabul, yolcu mesajı, ödeme); panel perde gibi: büyük saat ve durum görseli, kısa satırlar, perdedeki iki ana düğme.
>
> **v0.9.7** · Gizli mod (varsayılan açık): asistan konuşmaz, telefonun sıradan bildirim sesini çalar (uyarıda iki kez); yolcu "312 lira kârlı iş" duymaz, para gelince kasa sesi de çalmaz. Sıradaki iş kabul edilince Martı'nın susmayan zili: asistan çalan sesleri kayda yazar, zil/alarm/bildirim kanalından çalıyorsa ses bitene kadar o kanalı susturur, müzik kanalındaysa kısa ses odağı alır. Android Auto deneme aşaması: ödeme gelince araç ekranında kart, araçtaki uygulama listesinde salt okunur "TAG Asistan" paneli (mevcut iş, ödeme, yazışma, bugün); Ayarlar → Android Auto'da kurulum adımları ve deneme kartı düğmesi.
>
> **v0.9.6** · Görünüm sadeleşti: nötr grafit tonlar, renkli düğme zemini yok. Düğmeler gri cam / açık nötr; durum yalnız düğmenin içindeki küçük simgenin soluk renginden anlaşılır (perde dahil). Baloncuk halkası inceldi ve soluklaştı. Ayarlar gruplandı: Başlangıç · Teklif ve yolculuk (değerlendirme, kabul, varış, rota) · Yolcu ve iletişim (aramalar ve mesajlar tek sayfada, yapay zekâ ayrı) · Ekran ve ses · Veri ve sistem (kayıt, Claude'a gönderim, yedek, hakkında ayrı sayfalar). Arama sesi ayarı tek yerde.
>
> **v0.9.5** · Yolcuyla iletişim: "İş kabul edilince" seçeneklerine "Mesaj at, cevap gelmezse ara" eklendi (bekleme süresi yaklaşınca seçeneğiyle ortak). Sesle kod: kod kartı açıkken 3 dakika boyunca dinlemeyi sürdürür; eskiden yaklaşık 10 saniyede üç hakkı bitirip bırakıyordu, yolcu kodu ondan sonra söylüyordu. Kod kartındaki düğme durumunu yazar: kod dördüncü hanede kendiliğinden gönderilir, Yolculuğu Başlat'a asistan basar.
>
> **v0.9.4** · Android Auto bağlıyken navigasyon kendiliğinden başlar: rota önizlemesi araç ekranında açıldığı için oradaki Başlat'a asistan basamıyordu; artık Yol Tarifi'nden 5 saniye sonra telefonda önizleme yoksa navigasyon adrese doğrudan başlatılır. Müsait/Meşgul durumu artık doğru okunur: Martı Müsait'ken alttaki yazıyı 10 saniyede bir değiştiriyor ("Yolcu aranıyor", "Çevrimiçisin", "Sana uygun yolculuk aranıyor"); asistan yalnız ilkini tanıdığı için perdede durum kendiliğinden Meşgul'e dönüyordu. Haritalar'ın rotayı göstermesi için bekleme 40 saniyeye çıkarıldı (kayıtta 20 sn sürdü).
>
> **v0.9.3** · Yol tarifinde sabır: Martı'da Yol Tarifi'ne basınca Haritalar rotayı 10-15 saniyeden geç gösterebiliyor; asistan artık Haritalar'da 25 saniye bekler, erken "açılmadı" demez ve düğmeye yeniden basmaz. Yine açılmazsa önce Haritalar'a bir kez daha bakar, sonra adrese doğrudan navigasyon açar. Yedek navigasyon başladığı halde "navigasyon başlamadı" denmesi düzeltildi. Biten rotanın varış ekranı yeni rota sanılmaz.
>
> **v0.9.2** · Yol tarifi sağlamlaştırıldı: Martı'da Yol Tarifi'ne basıldığında Haritalar rotayı göstermezse (ana ekranında kalırsa) asistan bırakmaz; düğmeye bir kez daha basar, yine açılmazsa Martı'nın yazdığı adrese doğrudan navigasyon açar ve "adresi kontrol et" der. "Martı'dan sen aç" ancak hiçbiri tutmazsa söylenir. Mesajdan sonra arama için sohbet kapatılıp yeniden açılmaz. Güncelleme dosyası yayın sırasında bulunamazsa indirme yeniden denenir.
>
> **v0.9.1** · Perde: üst bildirim şeridi dahil tam ekran, kutular yarı saydam koyu, alt düğmeler yalnız simge (yeşil direksiyon = Müsait, sarı fincan = Meşgul, iğne = Harita). Düğmeye basınca titreşim + "yapılıyor… / tamam / olmadı: neden" yazısı; çift basış sayılmaz. Perdeyi kaldırırsan baloncuğa basana ya da yeni teklif gelene kadar geri gelmez. Senin yaptığın görüşme ekrandayken ve Martı'da elle iş yaparken akışlar bekler; aramayı sen kapattıysan ya da yolcuyla kendin görüştüysen o işte bir daha otomatik aranmaz. Kuş uçuşu yolcunun yanındayken Haritalar uzun yol gösteriyorsa "yolcu yakında" diye haber verilir.
>
> **v0.9.0** · Yol tarifi hep Martı'dan alınır (tam adres): önce Haritalar'daki eski rota kapatılır ve kapandığı görülür, Martı'da Yol Tarifi'ne basılır, önizlemeden adres ve ücretli geçiş okunur (ücretliyse ücretsiz rotaya çevrilir, yaka değişiyorsa önce köprü), Başla'ya basılır, navigasyonun başladığı görülünce asistana dönülür. Adımlar ekran oturmadan ilerlemez; pasif düğmeye basılmış sayılmaz.
>
> **v0.7.7** · Kilit ekranı görünümlü perde (saat, hava durumu, yağmur saatleri, alış/varış adresi), adım adım kontrol edilen iş akışları, yolcuya yaklaşınca otomatik Adresteyim + hoparlörden arama, sesle 4 haneli kod, Haritalar'da doğrudan yeni rota, sıradaki işe otomatik geçiş, Enpara gelen para/harcama takibi (nakit/havale ayrımı).
>
> **v0.4** · Vardiya (GPS km), anlık/günlük/haftalık/aylık rapor, saat önerileri, yakıt ve Martı paketi amorti takibi, sade "Asistan" baloncuğu, uygulama içi güncelleme.
>
> **İki katman:** Çekirdek (takip, rapor, analiz; yayınlanabilir) + kişisel Martı otomasyonları (`Features.MARTI_AUTOMATION`).

Martı TAG Sürücü için kişisel yardımcı Android uygulaması.

## Ne yapar

- Martı ekranına gelen iş tekliflerini **okur** (uygulama arka plandayken de).
- Ücret ve km'den **TL/km, yakıt maliyeti ve neti** hesaplar.
- Sonucu **sesli söyler**: "312 lira, toplam 10 kilometre, kilometresi 30 lira. Uygun."
- Yolcu fazla uzaktaysa uyarır.
- Sürüş sırasında **ekranı açık tutar**.
- İstenirse ekranda görünen yolcu numarasını **arar**.
- **Keşif modu:** Martı ekranındaki yazıları telefonda bir dosyaya kaydeder (teklif okumayı ayarlamak için).

## Ne yapmaz

- Kişisel otomasyonlar (otomatik kabul, Adresteyim, kod, arama) ayarlardan açılır; kapalıyken hiçbir butona basmaz.
- Kayıt sadece telefonda durur; sen paylaşırsan gider. Banka uygulamasının ekranı kaydedilmez.
- İnternete gidenler (ilgili özellik açıksa): hava durumu için yaklaşık konum (Open-Meteo),
  yapay zekâ cevabı için yolcu mesajı (Gemini), sesli kod için ses (Google ses tanıma),
  adres çözmek için konum (Google). WhatsApp/SMS özellikleri numaranı yolcuya gösterir.

## Kurulum

1. Repo'nun **Releases** bölümünden `TagAsistan.apk` dosyasını telefona indir.
2. Dosyayı aç. "Bilinmeyen kaynaklardan yükleme" izni isterse ver.
3. Uygulamayı aç:
   - **Erişilebilirlik ayarlarını aç** → *Yüklü uygulamalar* → **TAG Asistan - teklif okuyucu** → Aç.
     (Samsung'da "kısıtlanmış ayar" uyarısı çıkarsa: Ayarlar → Uygulamalar → TAG Asistan → sağ üst ⋮ → *Kısıtlanmış ayarlara izin ver*, sonra tekrar dene.)
   - **İzinleri ver**'e bas.
   - **Sesli okumayı dene** ile sesi kontrol et.
4. Sürüşe başlarken **Ekranı açık tut**'a bas.

## Ayarlar (varsayılan)

| Ayar | Değer |
|---|---|
| En az net TL/km | 15 |
| Çok iyi net TL/km | 22 |
| Yakıt TL/km | 5,2 (6,3 L/100 km × ~82,5 TL) |
| Yolcuya en fazla | 4 km |

## Sürüm

`main` dalına her gönderimde GitHub Actions APK'yı derleyip **son-surum** adıyla yayınlar.

## Kayıtlar ve gizlilik

Kayıt tutucu açıkken ekran yazıları telefonda saklanır. Ayarlar > Kayıtlar'da gizli bir GitHub deposu ve
anahtar girilirse kayıt oraya yüklenir (elle ya da vardiya bitince); yükleme başarılı olunca telefondaki
kayıt temizlenir. Telefon numarası, IBAN, bakiye, e-posta ve plaka kayda yazılmadan gizlenir; yine de
kayıtta yolcu adresleri ve mesajlar bulunur, bu yüzden depo **gizli** olmalıdır.
