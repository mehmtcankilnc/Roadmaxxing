# Google Play — İnceleme Belgeleri (taslak)

Açıklamalar Türkçe, Play Console'a yapıştırılacak metinler İngilizcedir. Paket: `app.roadmaxxing`. Hedef API: 36 (`androidApp` derlemesinde `targetSdkVersion=36`; Play'in güncel hedef şartını yayın öncesi yeniden doğrula).

Gerçek durum (koddan): manifestte `ACCESS_FINE/COARSE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `ACTIVITY_RECOGNITION`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED` var; servis `foregroundServiceType="location"` (`androidApp/src/main/AndroidManifest.xml`). Konum arka planda yalnızca sürüş tespit edilince yüksek doğrulukla açılır; sürüş yokken düşük güçlü tetikleyiciler (etkinlik geçişi + geofence) kullanılır.

## 1. Arka plan konumu (Background location) beyanı

### Çekirdek özellik (Play Console: "Core functionality")
```
Roadmaxxing is a driving-tracking app. It automatically records the roads the user drives and shows the share of their city and country they have explored on a map (like map completion in a game). Automatic recording is the core feature: the user does not have to open the app or press anything before driving.
```

### Neden ön plan konumu yetmez
Kullanıcı sürüşe başlarken uygulamayı açmaz; telefon cepte ya da yuvadadır ve ekran kapalıdır. Ön plan izni yalnızca uygulama görünürken çalışır, bu durumda sürüşler kaydedilemez. Elle "Kaydı başlat" (ön plan servisi) her zaman seçenek olarak kalır; arka plan izni verilmezse uygulama bu moda düşer ve çalışmaya devam eder.
```
Drives start without the user opening the app (the phone is in a pocket or a mount with the screen off). Foreground-only location stops when the app is not visible, so the drive would not be recorded. Background location is used only to (1) confirm a suspected drive start and (2) record the drive until it ends. When the user is not driving, high-accuracy location is off; low-power activity-transition and geofence triggers wake the app. Users who decline background location can still record drives manually with the Start recording button (foreground service).
```

### Kullanıcıya görünen belirgin açıklama (prominent disclosure)
Paket A'nın nihai ekranıyla birebir aynı (`composeApp/src/commonMain/composeResources/values/strings.xml`, `autorec_disclosure_*`, `autorec_turn_on`, `autorec_not_now`). Ekran, ilk başarılı sürüş işlendikten ve bildirim gerekçesinden sonra, sistem diyaloglarından **önce** gösterilir; kullanıcı "Turn on"a dokunmadan hiçbir arka plan izni istenmez. Gönderim (EN, birebir):
```
Record every drive automatically?

Roadmaxxing collects location data in the background and uses your motion activity to detect when you start driving and record your drives automatically, even when the app is closed or not in use.

This is how the roads you drive turn green on your map without you pressing Start recording.

Your location is not used for ads. You can turn this off any time in your phone's settings.

[Turn on]   [Not now]
```
Türkçe karşılığı (`values-tr/strings.xml`): "Her sürüşü otomatik kaydedelim mi?" — "Roadmaxxing, sürüşe başladığını algılamak ve sürüşlerini otomatik kaydetmek için konum verilerini arka planda toplar ve hareket etkinliğini kullanır; uygulama kapalıyken veya kullanılmıyorken bile." / "Böylece sürdüğün yollar, Kaydı başlat'a basmana gerek kalmadan haritanda yeşile döner." / "Konumun reklam için kullanılmaz. Bunu istediğin zaman telefonunun ayarlarından kapatabilirsin." Düğmeler: "Aç" / "Şimdi değil".
Kurallar: "Not now" uygulamayı bozmaz (elle Kaydı başlat çalışır); metin arka planı, uygulama kapalıyken kullanımı ve reklam dışı kullanımı açıkça söyler. Metin değişirse bu bölüm ve Play Console beyanı birlikte güncellenir.

### Video senaryosu (≈1–2 dk, gerçek cihaz veya emülatör ekran kaydı; gerçek akışa göre)
1. Temiz kurulumdan uygulamayı aç.
2. Onboarding: yalnızca "uygulama kullanılırken" konum izni istenir (sistem diyaloğunda "While using the app" göster). Arka plan izni burada **istenmez**.
3. Haritadaki **Kaydı başlat** ("Start recording") düğmesiyle elle ilk sürüşü başlat (kısa sürüş; GPX oynatma ya da gerçek). Durum çubuğunda "Recording your drive" bildirimi görünür.
4. Sürüşü bitir; sürüş işlenir ve sonuç ekranı gösterilir.
5. Bildirim gerekçesi: "Get a note when a drive is saved?" — izin ver (Android 13+ sistem diyaloğu).
6. **"Record every drive automatically?" açıklaması** tam okunabilir şekilde ekranda kalır (en az 8 sn; metnin tamamı görünür); "Turn on"a dokun.
7. Sistem diyalogları sırayla: etkinlik tanıma (Physical activity) ve konum; "Allow all the time" seçimi (gerekirse Ayarlar sayfası) görünür.
8. Pil adımı ("Keep recording in the background"): kısa göster, "Open battery settings" ya da atla.
9. Uygulamayı kapat, ekranı kilitle; araç hareketine geç → "Recording your drive" bildirimini göster.
10. Sürüş bitince uygulamayı aç: otomatik kaydedilen sürüş ve yeşile dönen yollar görünür.
Video YouTube'a "listelenmemiş" yüklenir, bağlantı forma yazılır; anlatım/altyazı İngilizce.

## 2. Ön plan servisi (type: location) beyanı

Manifest: `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_LOCATION`, servis `foregroundServiceType="location"`.
```
Foreground service type: Location. The service records the user's drive (GPS fixes) while a drive is in progress. It is started either by the user pressing "Start recording" or by automatic drive detection, shows a persistent notification ("Recording your drive") with a Stop action, and stops when the drive ends. Without it, Android would stop location updates when the screen turns off and the drive would be lost mid-route.
```
Video senaryosu: (1) uygulamayı aç, haritada **Start recording**'a dokun; (2) "Recording your drive" bildirimini ("Drive safely. Roads turn green after the drive.") aşağı çekip göster; (3) ekranı kapat, 10–20 sn bekle; (4) ekranı aç: kayıt sürüyor, mesafe artıyor; (5) **Dur**; (6) bildirim kaybolur, sürüş sonucu gösterilir. (Dur eyleminin bildirimde mi uygulamada mı olduğu gerçek uygulamayla doğrulanmalı.)

## 3. Etkinlik tanıma (ACTIVITY_RECOGNITION) gerekçesi
```
Activity recognition is used only to notice that the device may be in a vehicle, so that GPS can stay off the rest of the time and save battery. Only the activity type (e.g. "in vehicle") is used; it is not shared.
```

## 4. Veri güvenliği formu (Data safety)

Kaynaklar: `docs/ARCHITECTURE.md`, `docs/DECISIONS.md` (93, 94, 105, 106), `firestore.rules`, `composeApp/src/commonMain/composeResources/files/legal/privacy_*.md`.

| Soru | Cevap | Not |
| --- | --- | --- |
| Veri toplanıyor mu? | Evet | |
| Veri paylaşılıyor mu? | **Hayır** | Firebase (Google) işleyen taraf (processor); Play'e göre "service provider" aktarımı paylaşım sayılmaz |
| Aktarım şifreli mi? | Evet | Firebase TLS |
| Silme isteği | Evet: uygulama içinde (Profil → Hesabı sil; Ayarlar → Tüm verimi sil, bulut yedeği dahil) | Karar 96/105. Play ayrıca **web'den silme yolu** ister (liste) |
| Konum → Kesin konum | Toplanır; paylaşılmaz; amaç: App functionality; hesap açıp senkron yapılırsa yalnızca **sadeleştirilmiş rota** Firebase'e yedeklenir (ham GPS noktaları yüklenmez, karar 94); zorunlu (özelliğin kendisi) | Reklam/analitik için kullanılmaz |
| Konum → Yaklaşık | Toplanır (aynı konum verisi) | Ayrı amaç yok |
| Kişisel bilgi → E-posta | Yalnızca hesap açılırsa; App functionality + Account management; paylaşılmaz; **isteğe bağlı** | Firebase Auth (e-posta/şifre, Google) |
| Kullanıcı kimlikleri | Hesap UID'si; App functionality | |
| Uygulama etkinliği / analitik | **Toplanmıyor** | PostHog `CLAUDE.md`'de planlı ama kodda **yok** (`*.kt`, `*.kts`, `*.toml` taramasında bulunmadı); gizlilik taslağı da "analitik yok" diyor. Eklenirse form ve gizlilik metni **önce** güncellenir |
| Çökme günlükleri | Toplanmıyor | Crashlytics yok |
| Finans / sağlık / fotoğraf-ses | Hayır | Paylaşım kartı yalnızca kullanıcı seçince oluşur |
| Cihaz/reklam kimliği | Hayır | |

Not: Sürüş özeti Firestore'da `avg`/`max` hız alanlarını taşır (`firestore.rules`); gizlilik taslağı bunu söylüyor. Paket C azami hızı özet ve karttan kaldırıyor; alan şemada kalır, metin hâlâ doğrudur.

## 5. Yayın kontrol listesi
- [ ] **Gizlilik politikası URL'si** (herkese açık, girişsiz). Taslak yalnızca uygulama içinde; **yayımlanmış URL yok** → engelleyici. `roadmaxxing.app` henüz alınmadı (`docs/BRAND.md`). Politika hukuken gözden geçirilmedi (dosya başında DRAFT notu).
- [ ] **Web'den hesap/veri silme URL'si** (hesap oluşturan uygulamalar için): sayfa yok → engelleyici.
- [ ] Hedef API 36; 16 KB sayfa boyutu uyumu doğrula (MapLibre gibi native kütüphaneler).
- [ ] Arka plan konum formu + video (bölüm 1), ön plan servisi formu + video (bölüm 2). Belirgin açıklama yayındaki sürümde olmalı.
- [ ] Data safety (bölüm 4), içerik derecelendirme, "reklam yok" beyanı.
- [ ] Mağaza metninde hız teşviki yok (CLAUDE.md).
- [ ] Test hesabı gerekmez (hesap isteğe bağlı). İnceleme notu:
```
Review note: The app works without an account. Tap Start recording on the map to record a manual drive. Because a reviewer cannot easily drive, please see the demo video linked in the Play Console for a full recording including automatic background recording. Automatic recording is offered after the first drive via a "Record every drive automatically?" screen; background location is optional and the app works without it.
```
