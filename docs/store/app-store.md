# App Store — İnceleme Belgeleri (taslak)

Açıklamalar Türkçe, App Store Connect'e yapıştırılacak metinler İngilizcedir. Bundle ID: `app.roadmaxxing`. Arka plan modu: `UIBackgroundModes = location` (`iosApp/iosApp/Info.plist`).

## ENGELLEYİCİ: Apple ile giriş (Guideline 4.8)
Uygulama Google ile giriş sunuyor (`docs/DECISIONS.md` karar 87/K2). Apple ile giriş **henüz uygulanmadı** (Mac yok, cihaz testi yok). Yayından önce zorunlu; yoksa 4.8 ile reddedilir. Alternatif: iOS'ta Google girişini kaldırıp yalnızca e-posta/şifre sunmak (4.8 yalnızca üçüncü taraf giriş sunanları kapsar). Karar kullanıcıya ait. Uygulanırsa `iosApp/iosApp/iosApp.entitlements` içine `com.apple.developer.applesignin` gerekir (bu pakette dokunulmadı).

## Kontrol listesi
- [ ] Apple ile giriş (yukarıda) — engelleyici.
- [ ] Yayımlanmış **gizlilik politikası URL'si** (zorunlu) — yok; taslak hukuken gözden geçirilmedi.
- [ ] Hesap silme uygulama içinde var (Profil → Hesabı sil; 5.1.1(v) karşılanır).
- [ ] İnceleme için demo video bağlantısı (aşağıda).
- [ ] Hız teşvik eden metin yok (CLAUDE.md).

## App Review notları (Notes alanına yapıştır)
Gözden geçiren kişi gerçek sürüş yapamaz ve kendi cihazında GPX simülasyonu çalıştıramaz. Önerilen yol: demo videosu + elle Kaydı başlat.
```
Roadmaxxing records the roads you drive and shows how much of your city you have explored. No account is required; sign-in is optional.

How to see the core feature without driving: the app opens on the map after a short onboarding that asks only for "While Using" location. Tap "Start recording" on the map to record a manual drive. Because a reviewer cannot drive a car, we provide a screen recording of a real drive, including automatic background recording, at: <DEMO VIDEO URL — to be added>.

Location: "While Using" is requested during onboarding for manual recording. After the user's first completed drive is processed (and after an optional notification prompt), the app shows its own explanation screen ("Record every drive automatically?", with buttons "Turn on" / "Not now") before asking for "Always" location, so drives are recorded even when the app is closed. This is optional; the app works without it. Motion & Fitness is used to detect that the user may have started driving, so GPS can stay off the rest of the time.

Location is not used for advertising and is not sold or shared. Without an account, all data stays on the device. If the user signs in, a summary of drives and a simplified route are backed up to Firebase; raw GPS points are never uploaded. The account and its data can be deleted in the app (Profile).
```

## Yönerge 2.5.4 — arka plan konumu gerekçesi
Arka plan konumu ana özellik olan otomatik sürüş kaydı için gerekir ve yalnızca sürüş boyunca kullanılır. Sürüş yokken yüksek doğruluklu GPS kapalıdır; hareket sensörü ve düşük güçlü tetikleyiciler kullanılır. İzin verilmezse elle Kaydı başlat çalışır.
```
Background location (UIBackgroundModes: location) is used only while a drive is being recorded, so the drive continues when the screen is off or the app is in the background. It is the core feature of the app and is not used for advertising or tracking across apps.
```

Belirgin açıklama metni (App Review'a da aynen yazılabilir; kaynak: `values/strings.xml`):
```
Record every drive automatically?
Roadmaxxing collects location data in the background and uses your motion activity to detect when you start driving and record your drives automatically, even when the app is closed or not in use. This is how the roads you drive turn green on your map without you pressing Start recording. Your location is not used for ads. You can turn this off any time in your phone's settings.
[Turn on] [Not now]
```

## 5.1.1 — veri ve izinler
- İzinler bağlamsal istenir: onboarding'de yalnızca "uygulama kullanılırken"; "Her zaman" yalnızca ilk sürüşten sonra, kendi açıklama ekranından sonra.
- İzin reddedilirse uygulama çalışır (elle Kaydı başlat).
- Hesap isteğe bağlı; silme uygulama içinde. Gizlilik politikası uygulama içinde (`composeApp/src/commonMain/composeResources/files/legal/`) ve URL olarak yayımlanmalı.

## Gizlilik "beslenme etiketi" (App Privacy)
| Veri türü | Toplanıyor | Kullanıcıya bağlı | Takip | Amaç |
| --- | --- | --- | --- | --- |
| Konum → Kesin konum (hesapla yedeklenirse sadeleştirilmiş rota) | Evet | Evet (yalnızca hesap açıksa) | **Hayır** | App Functionality |
| İletişim → E-posta adresi | Yalnızca hesap açılırsa | Evet | Hayır | App Functionality |
| Tanımlayıcılar → Kullanıcı kimliği (UID) | Yalnızca hesap açılırsa | Evet | Hayır | App Functionality |
| Kullanım verisi / Tanılama | **Hayır** | — | — | PostHog kodda yok; eklenirse güncelle |

Firebase işleyen taraftır (Google). Hesapsız kullanımda veri cihazdan çıkmaz, ama hesaplı yedekleme mümkün olduğu için yukarıdaki satırlar işaretlenir.

## Info.plist izin metinleri
`iosApp/iosApp/Info.plist` (varsayılan EN) ile `en.lproj` / `tr.lproj` `InfoPlist.strings` aynı metinleri taşır; üçü senkron tutulur.

| Anahtar | Amaç |
| --- | --- |
| `NSLocationWhenInUseUsageDescription` | Elle kayıt, yol eşleştirme |
| `NSLocationAlwaysAndWhenInUseUsageDescription` | Otomatik kayıt (arka plan) |
| `NSMotionUsageDescription` | Sürüş başlangıcı tespiti (CoreMotion) |
| `NSPhotoLibraryAddUsageDescription` | Paylaşım kartını kaydetme |
| `UIBackgroundModes: location` | Arka plan kaydı |

Eksik anahtar yok; hız dili yok.
