# 📋 تقرير التدقيق الشامل — Boooo قبل إعادة التصميم (Aurora Ultra)

> حالة: **تدقيق مكتمل — لم يُكتب أو يُعدّل أي كود**. التنفيذ لا يبدأ إلا بعد موافقتك.

---

## 0) ملاحظة مهمة عن التصميم المرجعي المرفق

الملف المرفق الكبير (`file_0000000050b8...png`) **ليس تصميم UI** — صورة شخصية، مش mockup. السكرينشوتات الأربعة هي من التطبيق الحالي (استخدمتها لتوثيق الوضع الحالي). لذلك سأبني الهوية البصرية على **المواصفة المكتوبة في طلبك** وهي كاملة: Deep Midnight Navy + Aurora Gradients (بنفسجي/أزرق ملكي/سماوي) + Glassmorphism + RTL. لو عندك mockup حقيقي، ابعتِه قبل الفاز 2 وسأدمجه.

---

## 1) نظرة معمارية شاملة (Project Architecture)

- **تطبيق أندرويد أصلي بملف واحد**: package `zs.videosaver`، 15 ملف Java (~8,300 سطر)، بدون أي مكتبات خارجية إطلاقًا (لا androidx، لا Glide، لا Compose، لا Billing) — كل حاجة من `android.jar` الرسمي.
- **بناء يدوي (بدون Gradle)**: `scripts/build_apk.sh` يشغّل aapt2 → javac(1.8) → d8 → zipalign → apksigner. أدوات البناء في `android-tools/`. الناتج `download/Boooo.apk`.
- **الواجهات بنمطين**: XML (الرئيسية، اللوحة العائمة، الزر، المتصفح) + **برمجية بالكامل** (الإعدادات، المكتبة، صفحة المصمم) — ده رأس الحربة في خطة التنفيذ.
- **الحالة**: كل الإعدادات والسجل في `SharedPreferences` واحد (`boooo_prefs`) بمفاتيح ثابتة — إعادة التصميم لازم تستهلك نفس المفاتيح.
- **عقود الاتصال الداخلية**: Broadcasts (`ACTION_STATE` مع `EXTRA_STATE/MSG/URI/PLAT/SRC_URL`) بين الخدمات والشاشات، و`ACTION_APPLY/ACTION_HIDE` للزر العائم، و`ACTION_CANCEL` للطابور.
- **التحديث الذاتي**: `update.json` على GitHub (`big7ob1/Booo`) → تنزيل APK → تحقق SHA-256 → تثبيت عبر `ApkProvider`.
- **التوقيع**: `scripts/keystore.jks` — نفس المفتاح إلزامي، وإلا التحديث فوق النسخ القديمة هيفشل.

## 2) اللغة والإطار والبناء

| البند | القيمة |
|---|---|
| اللغة | Java 8 (لا Kotlin) |
| Compile SDK | 34 (platform android.jar) — **minSdk 24 / targetSdk 34** |
| نظام البناء | سكربت يدوي، لا Gradle → **لا يمكن إضافة أي dependency** |
| versionCode/Name | 21 / 3.8 — محفوظة في **3 أماكن**: AndroidManifest.xml + build_apk.sh + gh_push_repo.py |
| سكربتات الإصدار | `build_apk.sh` (بناء) → `gh_push_repo.py` (رفع APK + update.json + المصدر على GitHub + تحقق raw) |
| قيود صارمة | `resources.arsc` لازم تكون STORED؛ لا يوجد `BuildConfig` (استخدم `UpdateChecker.installedVersion*`) |

## 3) قائمة الميزات الكاملة (كلها موجودة وتعمل)

**المحرك**: 10 منصات + روابط صوت مباشرة (تيك توك، تويتر/X، انستجرام، فيسبوك، فيميو، بينترست، ريدت، لايك، ستريمابل، تمبلر) • سلسلة مصادر متعددة مع ban/cooldown • طبقة بروكسيات ضد الحجب • تدوير 5 هويات متصفح • pace (سريع/متوازن/آمن) • وضع هادئ 403/429 • كوكيز جلسة لكل مضيف + **جسر كوكيز المتصفح المدمج (v3.8)**.
**التنزيل**: طابور 5 • تحميل دفعي (لصق عدة روابط) • جودة محددة من اللوحة (probe حي بالسعر والحجم) • جودة افتراضية/اقتصادي • صوت MP3/M4A • تيك توك بدون علامة مائية • تحويل H.265→H.264 حقيقي • تسمية ذكية (بادئة/اسم الحساب/تاريخ) • تصنيف ملف بالبايت السحرية • حفظ: المعرض (Movies/Pictures/Music)/مجلد SAF مختار/تنزيلات • Wi-Fi فقط • قفل نوم • 3 دورات retry تلقائية برسائل ودية بالعربي.
**الزر العائم**: سحب/مغنطة/انكماش لتبويب حافة • 4 أشكال • شفافية • حجم • قائمة سريعة • لوحة لصق بمعاينة صورة وعنوان وجودات • إقلاع تلقائي.
**الشاشات**: رئيسية (hero + إحصائيات حية + شريط منصات + سجل تفاعلي بالبحث وإعادة التنزيل والمشاركة) • إعدادات 18 قسم • متصفح مدمج بزر ذكي • مكتبة «ملفاتي» (فلاتر/مشاركة/مسح/SAF) • صفحة المصمم.
**النظام**: تحديث ذاتي من جوه التطبيق (SHA-256) • تقاطع أعطال محلي (v3.8) • مشاركة التطبيق • ثيم 8 ألوان + وضع ليلي.

## 4) خريطة الشاشات شاشة-بشاشة

1. **MainActivity** (`activity_main.xml` + كود): hero (صورة المصمم + الاسم + badge إصدار — نص ثابت "v3.3" قديم ⚠) → stats bento (تحميل/بيانات، bounce animation) → شريط 6 منصات → بطاقة تنزيل (etLink + tvPlatHint حي + تحميل/صوت/لصق + tvStatus) → histHeader (بحث/مسح) + llHistory (صفوف: فتح/مشاركة/↻/✕) → صف آخر ملف/السجل → صف متصفح/نسخ → **إعدادات الزر العائم المضمنة** (4 أشكال، شفافية 30-100، إخفاء أطراف، تشغيل/إخفاء) → ملفاتي → الإعدادات → تصميم/مشاركة. استقبال ACTION_SEND + autoPaste من الحافظة + pressFX.
2. **OverlayService**: bubble (58dp، سحب، مغنطة، انكماش حافة) + tab + quick menu (إعدادات/إخفاء/فتح) + **view_panel** (إغلاق، etLink، إعدادات/لصق/تنزيل، صوت/متصفح، ivThumb، tvMeta، جودات chips) مع probe حي (700ms debounce) وأنيميشن دخول ونقاط انتظار.
3. **BrowserActivity** (`activity_browser.xml`): شريط عنوان + اذهب، progress، WebView، أزرار رجوع/أمام/تحديث + زر تحميل ذكي أخضر + إفلات، صفحة بداية Aurora، تسليم للمنصات الخارجية، **جسر كوكيز v3.8**.
4. **SettingsActivity** (برمجية): هيدر ملون + 18 قسم (ثيم 8 ألوان، ليلي، اسم الحساب/تاريخ بالملف، تيك توك نظيف، pace، جودة افتراضية، اهتزاز، فتح تلقائي، حجم الزر، بروكسيات، صوت، اقتصادي، إقلاع، Wi-Fi فقط، بادئة، حجم السجل، تحديث ذاتي، حالة مضاد الحجب، مجلد SAF، طبيب الشبكة، نسخ تقرير، سجل التغييرات، إعادة ضبط).
5. **LibraryActivity** (برمجية، v3.8): فلاتر + عدد وحجم + صفوف بفتح/مشاركة/مسح + مصادر MediaStore/ملفات/SAF.
6. **DesignerActivity**: بطاقة aurora + اتصال/واتساب.
7. **تدفقات خفية**: ACTION_SEND، إقلاع، تحديث ذاتي، تقاطع أعطال، إشعارات (تقدم/تنبيهات/فتح الملف).

## 5) محرك التنزيل وسير العمل (Protected Core)

`LinkDetector.detect/allUrls/cleanUrl` → `DownloadService.onStartCommand` (de-dup 15s، طابور 5، حفظ واسترجاع الطابور v3.8) → worker واحد → `runJob`: wake lock → `enforceNetworkPref` → **3 دورات**: resolve (`Extractors.resolveFresh` — سلاسل backends لكل منصة: cobalt relays الصحية أولًا + tikwm + tt-web + استخراج مباشر + IG graphql/embed/ylp، مع ban/cooldown/pace/UA rotation/relays) → `probeSize` (HEAD) → `downloadToGallery` (تنزيل مؤقت + `classifyBytes` magic bytes + تحقق mp4/m4a + **Transcoder** للـH.265 → H.264 على الدورة الأخيرة يقبل بتحذير) → `publish` (SAF إن مفعّل وإلا MediaStore/معرض للـ<29) → إحصائيات → `doneNotif` (فتح/مشاركة) → broadcast `done`. الفشل: `friendly()` يترجم 403/429/410/rate-limit/login-wall لرسائل عربية + إشعار بإعادة المحاولة.

## 6) نظام الزر العائم (Protected Core)

FGS نوع specialUse بإشعار MIN → `buildBubbleRoot` (FrameLayout: bubble + tab) → WindowManager `TYPE_APPLICATION_OVERLAY` → لمس مخصص (سحب/مغنطة/انكماش حافة edgeMode/تبويب) → `expandPanel` (نافذة focusable للكتابة، inflate view_panel، probe خيط منفصل، جودات، صورة مصغرة) → `collapsePanel/teardownPanel` (v3.8 بدون تسريب) → prefs: `icon/opacity/edge/bubble_size/pos_x/pos_y/dark/theme` → `ACTION_APPLY` يطبق حيًا → `ACTION_HIDE` ينهي كل شيء → BootReceiver يرجعه.

## 7) الصلاحيات والخدمات

**Permissions (11)**: INTERNET • REQUEST_INSTALL_PACKAGES • POST_NOTIFICATIONS • SYSTEM_ALERT_WINDOW • FOREGROUND_SERVICE + DATA_SYNC + SPECIAL_USE • VIBRATE • WAKE_LOCK • RECEIVE_BOOT_COMPLETED • WRITE_EXTERNAL_STORAGE (maxSdk 28). **Components**: MainActivity (launcher + SEND) • Settings/Designer/Browser/Library • OverlayService (specialUse) • DownloadService (dataSync) • BootReceiver • ApkProvider • **App (Application — crash catcher v3.8)**. طلب الصلاحيات وقت التشغيل: إشعارات (33+)، كتابة (<29)، وأوفرلاي عند التفعيل.

## 8) الملفات الحساسة (لا تُكسر — قائمة الحماية)

| الطبقة | الملفات | القاعدة |
|---|---|---|
| المحرك | `Extractors` `HttpUtil` `LinkDetector` `Transcoder` | **لا تُلمس إطلاقًا** |
| الخدمة | `DownloadService` (طابور/دورات/حفظ/إشعارات/رسائل) | منطقها مقفل؛ الواجهة (إشعارات/نصوص) تتجميل فقط |
| الزر | `OverlayService` (WindowManager/لمس/teardown) | المنطق مقفل؛ شكل view_bubble/view_panel يتغير فقط |
| العقود | مفاتيح prefs + Broadcasts + EXTRA_* | نفس الأسماء حرفيًا |
| النظام | Manifest (مكونات/صلاحيات) • ApkProvider • UpdateChecker • App • keystore | لا حذف/لا تغيير أسماء |
| البناء | versionCode×3 • resources.arsc STORED • minSdk 24 | كل إصدار يزامن الثلاثة |

## 9) خطة إعادة التصميم المقترحة (بعد الموافقة)

**القيد الحاكم**: لا مكتبات خارجية → Design System كله بـXML drawables + Java Kit. شفافية زجاجية = LayerList بشفافيات + حدود؛ التمويه الحقيقي متاح API 31+ فقط (RenderEffect بمقارنة إصدار آمنة) وبديل شفاف لكل الأجهزة.

- **Phase 1 — Aurora Design System**: `values/aurora.xml` (الألوان: Midnight Navy `#070B14`، السطوح، حدود الزجاج، Aurora ramp: `#7C3AED→#4F46E5→#0EA5E9`) + **`UiKit.java`** جديد (ألوان/gradient builders/بطاقات زجاجية/أزرار/chips/أحجام خط عربي متدرج/pressFX موحد/toast مخصص/skeleton) + إعادة رسم الـdrawables المشتركة (bg_hero/bg_glass/bg_btn/bg_chip/bg_input/badge) + أيقونات vector احترافية جديدة تُستبدل تدريجيًا بالإيموجي + مصفوفة إيقاع (spacing 4dp/radius 12-28dp). الخط: نظام (Noto Sans Arabic) بأحجام/أوزان مضبوطة — بدون ملفات خط خارجية (اختياري لو زوّدت TTF).
- **Phase 2 — Dashboard**: إعادة كتابة `activity_main.xml` (نفس كل الـIDs الموجودة + الجديد فقط): hero aurora مع عمق، إصلاح badge الإصدار القديم ليقرأ النسخة الحقيقية، بطاقة تنزيل بإدخال أذكى وزر Aurora أساسي، شريط منصات بأيقونات، stats محسّنة، سجل بكروت أغنى. `MainActivity` يتعدل **بصريًا فقط**.
- **Phase 3 — Download Management**: كروت سجل/مكتبة premium بحالة لونية (نجاح/فشل/جاري) + **شريط تقدم حي** (الـbroadcast progress موجود بالفعل في الخدمة) + thumbnails للمكتبة (API 29+ مع fallback) + فرز/فلتر السجل الموجود يتحول لشريط chips. عمليات الحفظ/الفتح/المشاركة/الحذف تظل نفس الـhandlers.
- **Phase 4 — Floating Button**: **صفحة إعدادات الزر الجديدة** `BubbleSettingsActivity` (تجميع المضمن في الرئيسية + حجم + إقلاع): 6 أشكال/أنماط، شفافية وحجم بسلايدر مع **معاينة حية** داخل الصفحة، شرح لكل إعداد، ويستهلك **نفس مفاتيح prefs ونفس ACTION_APPLY** — منطق OverlayService مقفل.
- **Phase 5 — الشاشات الثانوية**: إعدادات مجمعة بأقسام (عام/محرك مضاد حجب/ملفات/حول التطبيق) بنفس الـswitches والقيم • متصفح بشريط أدوات aurora • مكتبة بترويسة وفلاتر aurora • صفحة المصمم/حول • **Onboarding أول تشغيل** (3 صفحات: الزر العائم/اللصق/المتصفح + الصلاحيات) بpref `onboarded` • توحيد الـdialogs وبطاقة النجاح/الفشل.
- **Phase 6 — الحركة واللقطة الأخيرة**: انتقالات بين الشاشات، skeleton في المعاينة والسجل، pressFX موحد، glow محسوب على العناصر الأساسية فقط، مراجعة overdraw.
- **Phase 7 — التكامل والاختبار**: بناء نظيف + `aapt2 dump badging` + apksigner verify + قائمة فحص يدوية لكل زر/تدفق + إصدار **v4.0 (code 22)** بنفس خط الإصدار (build → push → update.json) + تحديث PROJECT_STATE.md. **اختبار الجهاز الحقيقي علينا معًا — لا يوجد محاكي في البيئة هنا**، وسأسلمك APK مع قائمة اختبار دقيقة.

## 10) المخاطر التقنية ومشاكل التوافق

1. **IDs الـXML**: `MainActivity`/`OverlayService` بتربط بالـIDs — أي rename يكسر الكومبايل (يُكتشف فورًا في javac؛ القاعدة: نفس الIDs + إضافات فقط).
2. **الزجاجية/التمويه**: blur حقيقي 31+ فقط — سأشترط fallback؛ **no Compose/no libs** إطلاقًا.
3. **إعادة كتابة `activity_main.xml`** هي أعلى نقطة خطر (أكبر ملف UI) — تُبنى مرحليًا وكل مرحلة تُبنى وتُفحص.
4. **إيموجي → أيقونات**: تحتاج ~14 vector جديد مرسوم يدويًا (ممكن، بدون مكتبات) — سأبدأ بالأساسي (تحميل/صوت/متصفح/لصق/إعدادات/حذف/بحث/مشاركة).
5. **الخط العربي**: بدون TTF مرفق يبقى خط النظام — مقبول ومتسق؛ لو عايز خط premium ابعِث ملف TTF.
6. **اختبار الأداء**: لا محاكي هنا — سألتزم قواعد خفيفة (لا حلقات أنيميشن دائمة على الشاشة الرئيسية، نفس إيقاع الـprobe الحالي).
7. **الإصدار**: تزامن versionCode في 3 أماكن + نفس التوقيع + raw verification بعد الرفع.

## 11) قرارات محتاج موافقتك صراحة (وإلا لن تُنفذ)

- **أ. Pro Membership**: لا يمكن تنفيذ دفع حقيقي (لا Play Billing، لا Gradle، لا متجر). **لن أفكّ زر Pro وهمي**. الخياران: (1) شاشة «حول/ادعم» بروابط الدعم فقط، أو (2) ترك بنيته لما يتوفر وسيلة دفع. اختياري الافتراضي: (1).
- **ب. Pause/Resume للتحميل**: المحرك حاليًا إلغاء فقط. الاستئناف ممكن تقنيًا (دعم Range موجود جزئيًا في كود التنزيل) لكنه **تعديل في المحرك المحمي** — لن أنفذه ضمن إعادة التصميم إلا بموافقتك كبند مستقل بعد الفاز 7.
- **ج. Onboarding أول تشغيل**: سيّئ؟ افتراضيًا سأضيفه (pref جديد، لا يغير أي سلوك قائم) — أخبرني لو ترفض.
- **د. شكل الزر العائم نفسه**: أطرح شكلًا جديدًا زجاجيًا مع الحفاظ على الأشكال الأربعة الحالية كخيارات.

---

## ✋ شرط التوقف

هذا التقرير هو التسليم المطلوب. **لم يُعدّل أي ملف من المشروع.** انتظر ردك:
- «موافق — ابدأ من الفاز 1» (مع قراراتك في 11أ-11د)، أو
- تعديلات على الخطة، أو
- mockup مرجعي حقيقي إن وُجد.
