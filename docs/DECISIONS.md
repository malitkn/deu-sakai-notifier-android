# Mimari Karar Kayıtları (Architecture Decision Log)

Bu belge, **DEU Sakai Notifier Android** (`deu-sakai-notifier-android`) projesinde alınan tüm kritik mimari, teknik, kütüphane ve altyapı kararlarını kronolojik olarak kayıt altına alır.

---

## Proje Kararları

### [DEC-001] Teknoloji Yığını: Kotlin, Jetpack Compose ve WorkManager Seçimi
* **Tarih:** 2026-10-11
* **Karar:** Uygulamanın geliştirme dili olarak Kotlin 2.0, UI katmanı için modern Jetpack Compose ve Material 3, arka plan periyodik bildirim motoru için Android WorkManager, HTTP oturum yönetimi için OkHttp 4 seçilmiştir.
* **Gerekçe:** Android işletim sisteminde pil optimizasyonu (Doze Mode) ve arka plan güvenilirliği için Google'ın resmi tavsiyesi `WorkManager`'dır. Jetpack Compose deklaratif, hafif ve modern bir arayüz sağlar.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Flutter / React Native:* Ekstra framework derleme yükü ve binary boyutunun (~30-50 MB) büyümesi sebebiyle elenmiştir. Saf Kotlin ile APK boyutu < 8 MB seviyesindedir.
* **Etkilenen Kapsam:** Tüm Android proje mimarisi.

### [DEC-002] Minimum 20 Dakika (1200 Saniye) Yoklama Kısıtı ve Anti-Ban Koruması
* **Tarih:** 2026-10-11
* **Karar:** Uygulama arayüzünde öğrencinin seçebileceği kontrol aralığı için katı bir alt sınır olarak minimum 20 dakika (1200 saniye) belirlenmiştir.
* **Gerekçe:** Universal APK yüzlerce öğrenci tarafından paylaşıldığında, DEU Sakai sunucularına eşzamanlı agresif istek gitmesini önlemek ve üniversitenin IP/WAF blokajı uygulamasını engellemek zorunludur.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *1-5 Dakikalık Yoklama:* Sunucu yükü ve hesap kilitlenme riski nedeniyle kesin olarak reddedilmiştir.
* **Etkilenen Kapsam:** `MainScreen.kt`, `WorkScheduler.kt`, `SakaiNotificationWorker.kt`.

### [DEC-003] Cihazda Donanım Destekli Şifreleme (Android KeyStore & EncryptedSharedPreferences)
* **Tarih:** 2026-10-11
* **Karar:** Öğrenci numarası ve şifresi merkezi bir backend'e gönderilmeksizin, Android KeyStore ile donanım seviyesinde korunan `EncryptedSharedPreferences` üzerinde saklanacaktır.
* **Gerekçe:** Sıfır sunucu maliyeti ile tam KVKK/GDPR uyumu sağlanır; geliştirici dahil hiçbir 3. taraf öğrenci şifrelerine erişemez.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Düz SharedPreferences:* Root'lu cihazlarda şifrenin düz metin okunabilmesi riski nedeniyle elenmiştir.
* **Etkilenen Kapsam:** `SecurePreferencesManager.kt`.

### [DEC-004] Universal APK ve GitHub Actions Otomatik Derleme Hattı
* **Tarih:** 2026-10-11
* **Karar:** Dağıtım için tek bir universal APK üretilecek ve her sürümde `.github/workflows/build-apk.yml` GitHub Actions CI hattı ile derlenip GitHub Releases'e otomatik yüklenecektir.
* **Gerekçe:** Öğrencilerin kendi telefonlarına (ARM64, ARMv7, x86) işlemci mimarisi düşünmeden doğrudan APK'yı indirip kurabilmesi sağlanır.
* **Etkilenen Kapsam:** `.github/workflows/build-apk.yml`, `app/build.gradle.kts`.

### [DEC-005] Dokuz Eylül Webmail (Roundcube) Entegrasyonu ve Çoklu Hesap (ÇAP) Mimarisi
* **Tarih:** 2026-10-11
* **Karar:** Uygulamaya isteğe bağlı DEU Öğrenci Webmail (`ogrmail.deu.edu.tr`) takibi eklenmiş ve Çift Anadal / Yan Dal öğrencileri için çoklu hesap desteği getirilmiştir.
* **Gerekçe:** Öğrencilerin önemli üniversite duyuruları, staj ve sınav bildirimlerini kaçırmaması; birden fazla öğrenci numarası olan öğrencilerin tüm bildirimleri tek uygulamada izole şekilde alabilmesi amaçlanmıştır.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *IMAP Protokolü:* Doğrudan soket bağlantısı mobil ağlarda bağlantı kopmalarına ve yüksek pil tüketimine sebep olduğu için elenmiş; hafif Roundcube HTTP endpoint'leri tercih edilmiştir.
* **Etkilenen Kapsam:** `DeuWebmailClient.kt`, `SakaiAccount.kt`, `SecurePreferencesManager.kt`, `MainScreen.kt`.

### [DEC-006] Sessiz E-posta Başlatma (Baseline) ve Anti-Flood Batch Bildirimleri
* **Tarih:** 2026-10-11
* **Karar:** Webmail ilk kez açıldığında mevcut inbox sessizce baseline olarak kaydedilecek (Silent Mail Bootstrap); 3'ten fazla yeni e-posta geldiğinde ise bildirim paneli patlatılmayıp tek bir `InboxStyle` özet bildirim kartı oluşturulacaktır.
* **Gerekçe:** Kullanıcının telefonuna yüzlerce eski e-posta için sesli/titreşimli bildirim patlaması yaşanmasını önlemek ve bildirim çubuğunu temiz tutmak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Her Mail İçin Bağımsız Bildirim:* 10+ mail geldiğinde telefonu kilitleme noktasına getirdiği için elenmiştir.
* **Etkilenen Kapsam:** `NotificationStateManager.kt`, `NotificationHelper.kt`, `SakaiNotificationWorker.kt`.

### [DEC-007] OEM Pil Kısıtlamaları ve Android 11+ Hibernation Uyarı Kartı
* **Tarih:** 2026-10-11
* **Karar:** Xiaomi, Samsung gibi agresif OEM pil kısıtlamalarına ve Android 11+ kullanılmayan uygulama etkinliğini durdurma (App Hibernation / Auto-Revoke) kısıtlamalarına karşı ana ekranda rehberlik kartları ve doğrudan sistem ayarları kısayolu sunulmuştur.
* **Gerekçe:** Öğrencilerin günlerce uygulamayı açmadığında arka plan kontrollerinin işletim sistemi tarafından sessizce durdurulmasını engellemek.
* **Etkilenen Kapsam:** `MainScreen.kt`, `README.md`.

### [DEC-008] Doze Mode ve OEM Kısıtlamaları İçin Exact Alarm (setExactAndAllowWhileIdle) Entegrasyonu
* **Tarih:** 2026-10-14
* **Karar:** Arka plan periyodik kontrol mekanizması ertelenebilir `PeriodicWorkRequest`'ten, donanım seviyesinde Doze modunu ve Xiaomi MIUI/HyperOS arka plan uyutmasını delen `AlarmManager.setExactAndAllowWhileIdle()` ve `WakeLock` + `goAsync()` tabanlı sessiz donanım alarmı döngüsüne yükseltilmiştir.
* **Gerekçe:** Xiaomi Mi 12 ve Android 12+ cihazlarda ekran kapalıyken JobScheduler ve Doze kısıtlarının periyodik kontrolleri saatlerce dondurmasını engellemek; kullanıcının seçtiği dakikada (min 20 dk) CPU'yu 2-3 saniye sessizce uyandırıp tam zamanında bildirim kontrolünü garanti altına almak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Kalıcı Ön Plan Servisi (Foreground Service):* Bildirim çubuğunu sürekli meşgul edip gereksiz kalabalık yaratacağı için yedek opsiyon olarak tutulmuş; birincil yöntem olarak tamamen sessiz ve görünmez AlarmManager seçilmiştir.
* **Etkilenen Kapsam:** `AndroidManifest.xml`, `AlarmScheduler.kt`, `AlarmReceiver.kt`, `BootReceiver.kt`, `MainScreen.kt`, `MainActivity.kt`.

### [DEC-009] Çoklu Hesap E-posta Oturum İzolasyonu, Dinamik Çerez Deposu ve Cooldown Mekanizması
* **Tarih:** 2026-10-14
* **Karar:** Çoklu hesap e-posta kontrollerinde oturumların birbirine sızmasını önlemek için dinamik `Set-Cookie` deposu (F5 yük dengeleyici ve Roundcube çerezleri dahil), her oturum sonrasında graceful `logout` çağrısı ve ardışık hesap taramalarında 1.5 saniye anti-throttle cooldown beklemesi eklenmiştir.
* **Gerekçe:** DEU F5 yük dengeleyicisinin sticky session çerezlerinin kaybolmasını önlemek, açık kalan PHP oturumlarının sonraki hesabı bozmasını engellemek ve Roundcube/WAF brute-force (login throttle) kısıtına takılmamak.
* **Etkilenen Kapsam:** `DeuWebmailClient.kt`, `MainScreen.kt`, `AlarmReceiver.kt`, `SakaiNotificationWorker.kt`.

### [DEC-010] Webmail Arama Yanıtı Yanlış Pozitif ("Giriş") Hatasının Giderilmesi ve Gelen Kutusu Oturum Isıtması (Inbox Warmup)
* **Tarih:** 2026-10-16
* **Karar:** Roundcube AJAX JSON arama yanıtlarında oturum düşmesini yakalamak için kullanılan genel `rawBody.contains("Giriş")` kontrolü kaldırılmış, bunun yerine yanıtın HTML içeriği ve login formu (`rcmloginuser` / `task-login`) varlığı doğrulanacak şekilde düzeltilmiştir. Ayrıca başarılı login sonrasında gelen kutusuna (`INBOX_URL`) doğrudan GET isteği atılarak güncel oturum CSRF belirteci (`requestToken`) ve IMAP oturumu ısıtması sağlanmış; arayüzdeki hata kırpma kısıtı (`take(30)`) genişletilmiştir.
* **Gerekçe:** Öğrencinin gelen kutusunda "Giriş" kelimesi geçen (örn: "Ders Kayıt Girişi", "Girişimcilik") geçerli bir e-posta bulunduğunda istemcinin bunu oturum düşmesi zannedip döngüye girmesini ve "Yeniden bağlanma sonrasında e-postalar alınamadı" hatası vermesini engellemek.
* **Etkilenen Kapsam:** `DeuWebmailClient.kt`, `MainScreen.kt`.

### [DEC-011] Kalıcı Release Keystore (Sabit İmza) ve Paket Çakışması Önleme
* **Tarih:** 2026-10-16
* **Karar:** GitHub Actions CI derleme hattında her sürümde rastgele anahtar üreten geçici `keytool -genkey` adımı kaldırılmış; tek seferlik üretilen kalıcı release keystore GitHub Actions Secret (`RELEASE_KEYSTORE_BASE64`) içerisine tanımlanarak tüm sürümlerin aynı sertifika ile imzalanması sağlanmıştır.
* **Gerekçe:** Android işletim sisteminde `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ("Paket çakıştığı için kurulamadı") imza uyuşmazlığı hatasını engellemek; öğrencilerin yeni sürüm APK'yı indirdiklerinde eski sürümü silmek zorunda kalmadan doğrudan güncelleyebilmesini, bu sayede kayıtlı hesaplarının ve sistem bildirim izinlerinin eksiksiz korunmasını güvenceye almak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Her Derlemede Rastgele Keystore (Mevcut Durum):* Her sürümde imza değiştiği için güncelleme imkansız hale geliyor ve kullanıcı her defasında uygulamayı silip hesaplarını baştan girmek zorunda kalıyordu.
* **Etkilenen Kapsam:** `.github/workflows/build-apk.yml`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

### [DEC-012] Canlı Servis Durumu Göstergesi, Tam Duyuru Metni Saklama ve Genişletilebilir Detay Kartları
* **Tarih:** 2026-10-16
* **Karar:** Ana ekranın en üstüne arka plan servisinin çalışıp çalışmadığını, son başarılı kontrol saatini ve bir sonraki tahmini kontrol zamanını gösteren canlı durum kartı eklenmiştir. Sakai duyurularının gövde açıklaması hiçbir kırpılma olmaksızın tam metin olarak saklanmakta; Android sistem bildirimlerinde `BigTextStyle` ile sistemin izin verdiği maksimum metin genişliği kullanılmakta ve uygulama arayüzünde uzun duyurular için genişletilebilir ("Daha Fazla Göster") kart yapısı ile varsayılan portal linki fallback'i sunulmaktadır.
* **Gerekçe:** Öğrencilerin arka plan yoklamasının aktifliğini teyit edebilmesi, uzun duyuruların kesilmeden bildirim çekmecesinde ve uygulama içinde baştan sona okunabilmesi, duyuru bağlantısı boş gelse dahi tek dokunuşla DEU Sakai portalına erişilebilmesi.
* **Etkilenen Kapsam:** `SakaiNotification.kt`, `SakaiParser.kt`, `NotificationHelper.kt`, `MainScreen.kt`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

### [DEC-013] Gece Sessizliği ve Derin Uyku Pil Tasarrufu (00:00 - 05:00)
* **Tarih:** 2026-10-18
* **Karar:** Gece saat 00:00 - 05:00 arasında DEU Sakai ve Webmail sistemlerinde yeni duyuru ve e-posta akışının durması sebebiyle, arka plan periyodik kontrol mekanizması bu saat aralığında geçici olarak uyutulacaktır. `AlarmScheduler` bir sonraki alarmı doğrudan sabah saat 05:00:00'a kurarak telefonun gece boyunca Doze (derin uyku) modunda kalmasını sağlar; `AlarmReceiver` ve `SakaiNotificationWorker` ise gece saatlerinde tetiklense dahi hiçbir ağ isteği veya WakeLock tutmadan işlemi atlar. Kullanıcıya bu özelliği kapatabilmesi için arayüzde bir tercih anahtarı (`isNightQuietHoursEnabled`, varsayılan: açık) sunulmuştur.
* **Gerekçe:** Öğrencinin gece uykusundayken telefonunun her 20 dakikada bir CPU ve Wi-Fi/Hücresel radyo uyandırarak pil ve mobil veri tüketmesini önlemek; üniversite sunucularına gereksiz gece istekleri göndermeyerek sunucu kaynaklarını korumak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Tüm Gece Boyunca Normal 20 Dakikalık Taramaya Devam Etmek:* Gece 00:00 - 05:00 arasında akademik duyuru yayınlanma ihtimali neredeyse sıfır olduğundan bataryayı ve sistemi boş yere yorduğu için elenmiştir.
  * *Uygulamayı Gece Tamamen Kapatmak (AlarmScheduler.cancel):* Sabah 05:00'te takibin tekrar başlaması için kullanıcının manuel uygulamayı açması gerekeceğinden elenmiş; sabah 05:00'e otomatik tek bir hedef alarm kurma yöntemi seçilmiştir.
* **Etkilenen Kapsam:** `SecurePreferencesManager.kt`, `AlarmScheduler.kt`, `AlarmReceiver.kt`, `SakaiNotificationWorker.kt`, `MainScreen.kt`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

### [DEC-014] Çok Formatlı Webmail Tarih Çözümleyici, Bağıl Zaman Normalizasyonu ve Kronolojik Sıralama Garantisi
* **Tarih:** 2026-10-18
* **Karar:** `SakaiNotification.kt` ve `DeuWebmailClient.kt` içerisine Roundcube öğrenci webmaili için çok katmanlı bir tarih çözümleme ve normalizasyon motoru (`parseDateToMillis`, `formatPublishedDate`) entegre edilmiştir. Roundcube AJAX yanıtında yer alan numeric Unix `timestamp`, `mdate`, `internaldate` ve `date_raw` önceliklendirilmiş; salt metin gelen "Bugün 14:30", "Dün 08:15", "14:30" gibi bağıl ifadeler yakalandığı anda mutlak takvim tarihine (`dd.MM.yyyy HH:mm`) dönüştürülmüştür. Türkçe ay isimleri (`18 Eki 14:30`), RFC 2822 ve standart Türk tarih formatları (`dd.MM.yyyy`) tam milisaniye karşılığına çevrilerek `NotificationStateManager` listelemesindeki sıralamanın `0L` varsayılanına düşmesi ve sıralamanın bozulması engellenmiştir.
* **Gerekçe:** Öğrencilerin bildirim kartlarında günler geçtikten sonra bile bayat "Bugün" ifadesini görmesini engellemek, saatsiz/tarihsiz kart görünümünü düzeltmek ve Sakai duyuruları ile e-postaların zaman çizelgesinde kusursuz kronolojik sırada listelenmesini sağlamak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Bağıl Metni Olduğu Gibi Saklamak ("Bugün 14:30"):* Kullanıcı 3 gün sonra uygulamayı açtığında 3 gün önceki maili "Bugün" gelmiş gibi gösterdiği için elenmiştir.
* **Etkilenen Kapsam:** `SakaiNotification.kt`, `DeuWebmailClient.kt`, `NotificationStateManager.kt`, `MainScreen.kt`, `docs/DECISIONS.md`.

### [DEC-015] DEBİS / OBS Not Takip Modülü, Otomatik Oturum Açma ve Kalıcı Yerel Not Hafızası
* **Tarih:** ~~2026-11-10~~ → 2026-11-14 (Güncelleme: DEÜ OBS geçişi)
* **Karar:** DEÜ Öğrenci Bilgi Sistemi (OBS / DEBİS) üzerindeki vize, quiz, ödev, final, bütünleme ve harf notlarını arka planda otomatik takip eden 3. veri kaynağı modülü yeni OBS (`https://obs.deu.edu.tr`) altyapısına geçirildi:
  1. ~~**Native CAPTCHA Görseli ve İnsan Girişi:** Güvenlik kodu kullanıcı tarafından klavyeyle girilir.~~ → **CAPTCHA'sız Tam Otomatik OBS Girişi:** DEÜ'nün yeni `https://obs.deu.edu.tr/login.php` uç noktası CAPTCHA gerektirmediğinden, `DebisClient` kayıtlı öğrenci e-posta kullanıcı adı (`mail`, `pass`, `mail_domain=@ogr.deu.edu.tr`) ile arka planda otomatik oturum açar (`302 Found -> //index.php`). (Tarih: 2026-11-14, Gerekçe: Eski `debis.deu.edu.tr` sistemi kapatılıp CAPTCHA'sız `obs.deu.edu.tr` sistemine geçilmesi).
  2. ~~**Session / CookieJar Devamlılığı & Keep-Alive Heartbeat:** Gece sessizliğinde dahi oturumu düşürmemek için periyodik keep-alive isteği atılır.~~ → **İsteğe Bağlı Önbellek Çerezi & Tam Gece Uykusu:** `PHPSESSID` çerezi geçerli olduğu sürece yeniden kullanılır; süresi dolduğunda arka planda sessizce tekrar giriş yapılır. Gece sessizliği (00:00 - 05:00) boyunca hiçbir keep-alive veya ağ isteği gönderilmez. (Tarih: 2026-11-14, Gerekçe: Otomatik yeniden giriş yapılabilmesi nedeniyle gece keep-alive gereksiniminin ortadan kalkması ve pil tasarrufunun korunması).
  3. **Dinamik Dönem & AJAX Not Tarama:** `https://obs.deu.edu.tr/modules/ogrenci/notgoruntuleme/index.php` ziyaret edilerek aktif en güncel dönem (`donem`, örn. `333`) seçilir; `index.ajax.php` (`islem=dersgetir` ve `islem=notgetir`) üzerinden dersler ve `ISO-8859-9` kodlamalı not tabloları çekilir. Her değerlendirme (`Vize`, `Quiz`, `Ödev`, `Final`, `Bütünleme Notu`, `Harf Notu`) `evaluations` haritasında dinamik olarak takip edilir.
  4. **Sessiz Başlangıç (Silent Bootstrap) & Kalıcı Yerel Hafıza:** İlk açılışta mevcut notlar sessizce kaydedilir. Sınav haftaları dışında kullanıcı "DEBİS / OBS Sınav Notları" anahtarını kapattığında arka plan istekleri tamamen durur, ancak yerel JSON not snapshot'ı (`grade_snapshot_<user>`) korunur; takip tekrar açıldığında sıfırdan gereksiz bildirim patlaması yaşanmaz ve arada açıklanan yeni not varsa yakalanır.
  5. **Eksik Ara Sertifika Zinciri Tamamlama (`obs.deu.edu.tr` TLS / PKI Doğrulaması):** `obs.deu.edu.tr` sunucusu 2026-11-10 tarihli `*.deu.edu.tr` yaprak sertifikasını sunarken Apache `SSLCertificateChainFile` üzerinde eski 2018 ara sertifikasını (`GlobalSign RSA OV SSL CA 2018`) gönderdiğinden Android `X509TrustManager` üzerinde `CertPathValidatorException` oluşmaktaydı. Sistem güvenini devre dışı bırakmak ("Trust-All") yerine, resmi `GlobalSign GCC R46 OV TLS CA 2025` ve `GlobalSign Root R46` ara sertifikaları `DebisClient.buildDefaultObsHttpClient()` özel `KeyStore` + `res/raw/` `network_security_config.xml` üzerinden tam PKI doğrulamasıyla dahil edilmiştir.
* **Gerekçe:** Öğrencilerin sınav dönemlerinde tek dokunuşla otomatik not takibini açıp kapatabilmesi, gereksiz arka plan trafiği oluşturmadan tüm sınav türlerinden (Vize, Quiz, Final vb.) anlık ve güvenli TLS doğrulamasıyla haberdar olması.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Öğrenci Numarasıyla OBS Girişi:* `obs.deu.edu.tr/login.php` yalnızca `@ogr.deu.edu.tr` / `@deu.edu.tr` kullanıcı adını (`ad.soyad`) kabul edip sayısal öğrenci numarasını reddettiği için e-posta kullanıcı adı zorunlu tutulmuştur.
  * *Kapatınca Yerel Hafızayı Silmek:* Her açılışta tüm notların tekrar bootstrap edilmesine veya bildirim tekrarına yol açacağı için reddedilmiştir.
  * *Güvensiz `TrustAllCerts` / `HostnameVerifier { _, _ -> true }` Kullanmak:* Ortadaki adam (MITM) saldırılarına kapı açacağı için kesinlikle reddedilmiş; resmi GlobalSign R46 ara sertifikaları ile tam X.509 PKI zincir doğrulaması seçilmiştir.
* **Etkilenen Kapsam:** `DebisGrade.kt`, `DebisParser.kt`, `DebisClient.kt`, `DebisGradeStateManager.kt`, `NotificationHelper.kt`, `AlarmScheduler.kt`, `AlarmReceiver.kt`, `SakaiNotificationWorker.kt`, `MainScreen.kt`, `DebisParserTest.kt`, `AndroidManifest.xml`, `res/xml/network_security_config.xml`, `res/raw/globalsign_*.pem`, `docs/ARGON_HANDOVER.md`.

### [DEC-016] Merkezi Senkronizasyon Koordinatörü, Şifreli Oturum Kalıcılığı, Zenginleştirilmiş Sakai Detayları ve Ana Ekran Widget'ı
* **Tarih:** 2026-12-01
* **Karar:**
  1. `AlarmReceiver` içerisindeki doğrudan `goAsync()` ağ çağrıları kaldırılarak `OneTimeWorkRequest` (`ExistingWorkPolicy.KEEP`, `deu_sakai_expedited_sync`) üzerinden `SyncCoordinator` (`Mutex` + kalıcı 15 dakikalık `lastBackgroundSyncEpochMs` debounce) yapısına geçilmiş; `NotificationStateManager.filterNewNotifications()` ilk çalıştırmada `emptyList()` dönecek şekilde tam sessiz başlatmaya çekilmiştir.
  2. `SecurePreferencesManager` üzerindeki plaintext `SharedPreferences` fallback'i tamamen kaldırılmış (`AEADBadTagException` durumunda bozuk şifreli dosya ve KeyStore anahtarı silinip yeniden oluşturulur); `backup_rules.xml` ve `data_extraction_rules.xml` ile şifreli tercihler bulut/cihaz yedeklemesinden hariç tutulmuştur. `SAKAI2SESSIONID`, `SAKAI_AFFINITY` ve OBS `PHPSESSID` çerezleri şifreli depoda saklanarak yeniden kullanılır; 401/oturum düşmesinde otomatik yeniden giriş yapılır ve kalıcı kimlik hatasında arka plan bildirimi üretilir.
  3. `SakaiNotification` modeline `fromDisplayName`, `event`, `tool`, `ref` ve `attachments` alanları eklenmiş; `SakaiApiClient` üzerinden `/direct/` detay çekme ve `DownloadManager` ile ek dosya indirme desteği `NotificationDetailSheet` (`ModalBottomSheet`) ile sunulmuştur.
  4. `MainScreen.kt` modüler `ui/components/` bileşenlerine bölünmüş, tüm sabit pastel renkler Dark Mode uyumlu `MaterialTheme.colorScheme` tokenlarına dönüştürülmüş (`DESIGN_SYSTEM.md`), `DeuSummaryWidgetProvider` ana ekran widget'ı ve JVM birim testleri (`NotificationStateManagerTest`, `SakaiParserEnrichmentTest`, `WebmailParserTest`) ile CI `testDebugUnitTest lintDebug` kapısı eklenmiştir.
* **Gerekçe:** Arka plan AlarmManager/WorkManager yarış koşullarını ve ilk kurulum bildirim taşkınını önlemek, yedekleme/geri yükleme sonrası şifreli depolama güvenliğini sıkılaştırmak, duyuru eklerini uygulama içinden indirebilmek ve karanlık tema ile ana ekran özet widget deneyimini standartlaştırmak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Plaintext SharedPreferences Fallback'ini Korumak:* Root'lu cihazlarda veya yedek geri yükleme sonrasında şifrelerin düz metin saklanma riskini doğurduğu için kesinlikle reddedilmiştir.
  * *Harici Widget / DI Kütüphanesi Eklemek:* `AGENTS.md` §3 gereği yeni Gradle bağımlılığı eklenmeden standart Android SDK `AppWidgetProvider` + `RemoteViews` ve `DownloadManager` tercih edilmiştir.
* **Etkilenen Kapsam:** `MainActivity.kt`, `SyncCoordinator.kt`, `AlarmReceiver.kt`, `SakaiNotificationWorker.kt`, `SecurePreferencesManager.kt`, `NotificationStateManager.kt`, `SakaiApiClient.kt`, `SakaiNotification.kt`, `SakaiParser.kt`, `NotificationHelper.kt`, `MainScreen.kt`, `ui/components/*`, `widget/DeuSummaryWidgetProvider.kt`, `backup_rules.xml`, `data_extraction_rules.xml`, `AndroidManifest.xml`, `.github/workflows/build-apk.yml`, `DESIGN_SYSTEM.md`, `app/src/test/...`.

### [DEC-017] Sakai 2 Adımlı `sakai_login_csrf` El Sıkışması, Geçici Sunucu/Çerez Hatalarının Ayrıştırılması ve Ardışık Hata Eşiği
* **Tarih:** 2026-12-17
* **Karar:**
  1. `SakaiAuthClient.authenticate()` doğrudan `POST /portal/xlogin` yerine önce `GET /portal/xlogin` ile `SAKAI_AFFINITY`, ön-oturum `SAKAI2SESSIONID` çerezlerini ve `sakai_login_csrf` gizli form tokenını alıp ardından `POST` yapacak şekilde 2 adımlı el sıkışmaya geçirildi (CSRF/pod uyuşmazlığında 1 kez otomatik yeniden deneme ile). `POST` yanıtında `SAKAI_AFFINITY` tekrar gönderilmediği için `GET` çerezleri ile birleştirilerek korunur.
  2. `SakaiApiClient`, `DeuWebmailClient` (`WebmailAuthException` eklendi) ve `DebisClient` içerisindeki tüm HTTP 5xx, zaman aşımı, CSRF uyuşmazlığı (`Invalid request! No data was saved.`) veya yeniden giriş sonrası geçici 401/403 durumları kimlik doğrulama hatası yerine geçici `IOException` / `Error` olarak sınıflandırıldı; yalnızca sunucudan açıkça dönen kimlik reddi mesajlarında (`Kullanıcı adı yada şifreniz hatalı`, `Login failed.`, `Kullanıcı bilgileri hatalıdır`) kimlik hatası fırlatılır.
  3. `SyncCoordinator` içerisine OBS not takibi için `canAccountLoginToObs` koruması eklendi ve `SecurePreferencesManager.shouldNotifyAuthFailure()` içine `AUTH_FAIL_CONSECUTIVE_THRESHOLD = 2` ardışık hata eşiği eklendi; böylece tekil ağ/oturum dalgalanmalarında kullanıcıya yanlış "Oturum Hatası / Şifrenizi güncelleyin" bildirimi gönderilmez.
* **Gerekçe:** DEU Sakai'nin `sakai_login_csrf` zorunluluğu ve Kubernetes NGINX Ingress `SAKAI_AFFINITY` pod yönlendirmesi nedeniyle CSRF'siz `POST` isteklerinin HTTP 200 login uyarısı döndürmesi ve istemcilerin geçici HTTP 401/403/5xx yanıtlarını yanlışlıkla "şifre hatalı" şeklinde sınıflandırarak aralıklı sahte oturum hatası bildirimi üretmesini kalıcı olarak engellemek.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Oturum Çerezi Önbelleğini Tamamen Kaldırmak:* `GOVERNANCE.md` §4.2 ("çerezler geçerli olduğu sürece yeniden kullanılır") kuralına aykırı olduğu ve her 20 dakikada gereksiz login yükü oluşturacağı için reddedilmiştir.
* **Etkilenen Kapsam:** `SakaiAuthClient.kt`, `SakaiApiClient.kt`, `DeuWebmailClient.kt`, `DebisClient.kt`, `SecurePreferencesManager.kt`, `SyncCoordinator.kt`, `MainScreen.kt`, `docs/SPEC.md`, `docs/DECISIONS.md`, `AuthSessionHandlingTest.kt`.

### [DEC-018] Genişletilmiş Kontrol Aralığı Seçenekleri (20 dk – 24 saat) ve OBS CAPTCHA Hata İzolasyonu
* **Tarih:** 2026-12-20
* **Karar:**
  1. `DEC-002` kapsamındaki minimum 20 dakika (`MIN_POLL_INTERVAL_MINUTES = 20`) alt sınırı korunarak kontrol aralığı üst sınırı `MAX_POLL_INTERVAL_MINUTES = 1440` (24 saat) olarak tanımlanmış; `SecurePreferencesManager`, `AlarmScheduler` ve `WorkScheduler` üzerinde `.coerceIn(MIN, MAX)` uygulanmıştır. `MainScreen.kt` aralık seçicisine `4 saat`, `6 saat`, `12 saat` ve `24 saat` seçenekleri eklenmiş, `LiveStatusCard.kt` içinde çok saatli/günlük süre ve tarih gösterimleri okunaklı hale getirilmiştir.
  2. `DebisClient.kt` içerisine `ObsCaptchaRequiredException` (`IOException` alt sınıfı) eklenerek aşırı geniş `hatalıdır` ve `login-error` kimlik reddi eşleşmeleri kaldırılmıştır. Yalnızca açık kimlik reddi ifadelerinde `IllegalArgumentException`, güvenlik kodu (`captcha.php`, `kapca`, `login-captcha`, `güvenlik kodu`) tespitinde `ObsCaptchaRequiredException` fırlatılır.
  3. `SyncCoordinator.kt` üzerinde `ObsCaptchaRequiredException` yakalandığında önbellekteki OBS çerezi temizlenir, sahte "Oturum Hatası / Şifrenizi güncelleyin" bildirimi üretilmez ve `anyNetworkFailure = true` işaretlenmeyerek `WorkManager` retry fırtınası önlenir. `MainScreen.kt` üzerindeki manuel OBS not yenileme akışları da `SecurePreferencesManager` şifreli OBS çerez deposuyla birleştirilmiştir (eski düz çerezlerden tek seferlik taşıma ile).
* **Gerekçe:** `obs.deu.edu.tr/login.php` yerel giriş formuna güvenlik kodu (`captcha.php` / `kapca`) eklenmesi nedeniyle arka planda otomatik OBS oturum yenilemesinin `login-error` / `hatalıdır` ifadeleri üzerinden yanlışlıkla "şifre hatalı" şeklinde sınıflandırılıp günde 1–2 kez sahte oturum hatası bildirimi üretmesini engellemek ve kullanıcıya 20 dakikadan 24 saate kadar esnek kontrol aralığı sunmak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Minimum Kontrol Aralığını 2 Saate Çıkarmak:* `DEC-002` ile uyumlu olmakla birlikte Sakai ve Webmail bildirimlerini gereksiz yere geciktireceği için alt sınır 20 dakikada bırakılıp üst seçenekler 24 saate genişletilmiştir.
  * *CAPTCHA'yı Otomatik Çözmek veya Atlatmak:* Güvenlik ve platform kuralları gereği kesinlikle reddedilmiştir.
* **Etkilenen Kapsam:** `SecurePreferencesManager.kt`, `AlarmScheduler.kt`, `WorkScheduler.kt`, `DebisClient.kt`, `SyncCoordinator.kt`, `MainScreen.kt`, `LiveStatusCard.kt`, `AuthSessionHandlingTest.kt`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

### [DEC-019] Ayrıştırılmış OBS CAPTCHA Görseli İndirme ve Kullanıcı Girişi Kanca Sözleşmesi (`ObsCaptchaInputHandler`)
* **Tarih:** 2026-12-20
* **Karar:**
  1. `ObsCaptchaInputHandler.kt` dosyasında `ObsCaptchaChallenge` (`preLoginCookie`, `imageBytes`, `contentType`, `saveToFile()`), `ObsCaptchaInputHandler` (`suspend fun requestCaptchaCode(challenge): String?`) ve `DefaultObsCaptchaInputHandler` tanımlanmıştır.
  2. `DebisClient.kt` içerisine `fetchCaptchaChallenge()` (önce `GET /login.php` ile `PHPSESSID` + `<img src='...captcha...'>` yolunu alır, ardından aynı çerezle görsel baytlarını indirir) ve `loginWithCaptcha()` (`mail`, `pass`, `mail_domain`, `kapca` payload'ı ile `POST /login.php` yapar) eklenmiştir.
  3. `MainScreen.kt` içindeki manuel OBS not çekme çağrıları `DefaultObsCaptchaInputHandler` kancasına bağlanmıştır; uygulama içi diyalog UI'ı geliştirici tarafından haricen eklenecektir.
* **Gerekçe:** Güvenlik kodu görselini ve eşleşen ön-oturum çerezini ağ katmanında temiz bir veri sözleşmesiyle sunarak, harici bir kullanıcı arayüzünün Kotlin/Android ağ detaylarını bilmeden yalnızca görseli gösterip girilen `kapca` metnini geri döndürebilmesini sağlamak.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Doğrudan UI Diyaloğu Eklemek:* Kullanıcının diyalog/giriş arayüzünü kendisinin tasarlamak istemesi nedeniyle UI katmanı kasıtlı olarak dışarıda bırakılmıştır.
* **Etkilenen Kapsam:** `ObsCaptchaInputHandler.kt`, `DebisClient.kt`, `MainScreen.kt`, `AuthSessionHandlingTest.kt`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.

### [DEC-020] OBS İçin Resmi DEÜ Keycloak OIDC SSO Girişine Geçiş ve CAPTCHA/OCR Katmanının Kaldırılması
* **Tarih:** 2026-12-20
* **Karar:**
  1. `obs.deu.edu.tr/login.php` yerel giriş formuna eklenen güvenlik kodu (`captcha.php` / `kapca`) yerine, OBS'nin kendi sunduğu resmi **DEÜ SSO (Keycloak OIDC)** akışı kullanılmaya başlanmıştır: `GET /sso_login.php` → `GET https://sso.deu.edu.tr:8443/realms/dokuzeylul/protocol/openid-connect/auth` → `POST .../login-actions/authenticate` → `GET /sso_callback.php`.
  2. Tüm CAPTCHA/OCR dosyaları (`CaptchaImagePreprocessor.kt`, `CaptchaOcrReader.kt`, `ObsCaptchaInputHandler.kt`) ve ML Kit / Fragment Gradle bağımlılıkları tamamen kaldırılmıştır.
  3. `DebisClient.buildDefaultObsHttpClient()` içindeki `GlobalSign GCC R46 OV TLS CA 2025` ve `GlobalSign Root R46` ara sertifikaları `sso.deu.edu.tr:8443` (`*.deu.edu.tr`) için de tam PKI doğrulaması sağlar.
* **Gerekçe:** Resmi Keycloak OIDC SSO akışı CAPTCHA gerektirmeden arka planda güvenli ve tam otomatik oturum açmaya olanak tanır; gereksiz ML Kit APK boyut artışını ve kararsız OCR bağımlılıklarını ortadan kaldırır.
* **Değerlendirilen Alternatifler & Seçilmeme Sebepleri:**
  * *Yerel `login.php` + OCR/CAPTCHA:* DEÜ'nün resmi SSO akışı varken yerel formdaki CAPTCHA ile uğraşmak gereksiz ve kırılgan olduğu için kaldırılmıştır.
* **Etkilenen Kapsam:** `DebisClient.kt`, `SyncCoordinator.kt`, `MainScreen.kt`, `app/build.gradle.kts`, `AuthSessionHandlingTest.kt`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`.




