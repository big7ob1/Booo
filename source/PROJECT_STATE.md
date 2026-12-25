# 📌 PROJECT_STATE — مشروع Boooo (اقرأني أول أي جلسة جديدة)

> **للوكلاء:** الملف ده هو الذاكرة الرسمية للمشروع. اقرأه بالكامل قبل أي تعديل، وحدّثه في نهاية كل جلسة (النسخة، آخر عمل، الخطوة الجاية).

---

## 1) المشروع إيه؟

**Boooo** — تطبيق أندرويد لتنزيل الفيديو من 8 منصات (تيك توك، انستجرام، تويتر/X، فيسبوك، فيميو، بينترست، ريدت، ولايك) بـ:
- زر عائم فوق كل التطبيقات بيلصق الرابط وينزّل (OverlayService)
- متصفح مدمج (BrowserActivity) جلسة كوكيزه بتتستخدم في التحميلات
- محرك مصادر متعددة: سيرفرات Cobalt وسيطة + tikwm + ttweb + IG graphql/embed/ylp، مع صحة وترتيب وتجربة تلقائية (Extractors + HttpUtil)
- تحويل حقيقي H.265→H.264 بـMediaCodec (Transcoder) عشان واتساب
- تحديث ذاتي من update.json + تحقق SHA-256 (UpdateChecker + ApkProvider)
- مكتبة «ملفاتي» بتقرأ MediaStore + مجلد SAF (LibraryActivity)
- تقاطع أعطال محلي بيطلع في تقرير التشخيص (App.java)
- Package: `zs.videosaver` — **متغيرهوش أبدًا** (التحديث الذاتي هيبوظ)

## 2) الحالة الحالية (آخر تحديث للملف: بعد إصدار v5.1)

| البند | القيمة |
|---|---|
| النسخة المنشورة | **v5.1 — versionCode 25** |
| تاريخ النشر | 2026-12-24 |
| عدد ملفات java | 26 (20 + 6 كِت NEON الجديدة: Neon, CyberBar, GlitchText, Scanlines, CyberRing, RadarView, NeonCard) |
| مكان المصدر | `/home/z/my-project/apps/VideoSaver/` |
| الـAPK المحلي | `/home/z/my-project/download/Boooo.apk` |
| الريبو العام | `github.com/big7ob1/Booo` (فرع main) |
| update.json | `https://raw.githubusercontent.com/big7ob1/Booo/main/update.json` |
| التوقيع | `/home/z/my-project/scripts/keystore.jks` (باسورد `videosaver2026`) — **نفس المفتاح إلزامي لأي إصدار جديد** |

### سجل الإصدارات (مختصر)
- **v5.1** (المنشور 2026-12-24): **NEON://NIGHT-CITY — إعادة تصميم UI/UX سايبر بانك كاملة على كل الشاشات**. كِت مشترك جديد `Neon.java` + 6 Views مخصصة (كلها framework API خالص، واللوبز بتتلغي في onDetachedFromWindow): `CyberBar` (شريط تحميل احترافي: تدرج + شرائط متحركة + مؤشر متوهج + وضع comet غير محدد)، `GlitchText` (RGB-split glitch bursts)، `Scanlines` (نمط CRT + شريط sweep)، `CyberRing` (حلقتان نيون تدوران حول الزر العائم)، `RadarView` (رادار للشاشات الفاضية)، `NeonCard` (كارت نيون: glass + hairline + HUD brackets + ضوء بيلف على الحدود). التغطية: MainActivity (boot HUD مرة لكل عملية، ticker marquee، dlBar حي يقرأ % من broadcast progress، dock entrance، radar فارغ، stagger)، BrowserActivity (pbBrowse بقى CyberBar comet→determinate، الدوك السفلي مثبت في وحدة واحدة مع CTA + insets للنافيجيشن، نبض زر التحميل عند توفر الصفحة)، Library/Settings/Designer (dock_bar.xml مشترك بـ5 تابات نفس الـIDs، تمييز التاب النشط بنقطة نابضة، dock-core من أي شاشة → Main مع extra `ny_go` = لصق ذكي + بدء تلقائي)؛ Settings (كل card() بقى NeonCard، أكورديون متحرك `Neon.expand` مع chevron spin — الفلتر فوري بدون أنيميشن، كارت التحديث sweep+brackets+updBar، نقاط حالة نابضة لصفوف المراقبة، dock)؛ OverlayService (قائمة الضغط الطويل بقى HUD chips بتظهر بالتتابع + إضافة «ملفاتي»، سكانلاين أعلى البانل + probeBar أثناء الفحص، press على chips الجودة). انتقالات: res/anim ny_in/ny_out + `Neon.go/switchTab/back` على كل التنقل. Haptic tick على اللمس (API 26+). strings d_ny_* في values + values-en. CONTRACTS OK + SIGN_OK + badging 25/5.1 + تحقق ثلاثي (update.json 25/5.1 + SHA local=live).
- **v5.0.1** (المنشور 2026-12-23): **هوتفكس «زر التحديث اختفي»** — تقرير المستخدم بعد تثبيت v5.0. التشخيص: كارت التحديث كان جوه أكورديون «حول Boooo» اللي اتنقل من 06 لـ07 عند إضافة قسم المراقبة، والأكورديون مطوي افتراضيًا (`content GONE` + الفلتر بيفتح القسم الأول بس) — فالزر اختفى بصريًا مش من الكود (كل root.addView سليمة). الإصلاح: كارت التحديث (`cUpd` + `updBtn` + `updStatus` + سطر النسخة) طلع من الأكورديون خالص وبقى **عنصر ثابت أعلى الإعدادات مباشرة تحت pill البحث** — مش بيتأثر بالطي ولا بالبحث أبدًا. قسم 07 فضل فيه سجل التغييرات + إعادة الضبط. فحص رجعي: الـ7 أقسام كلها بتترسم، updBtn مرة واحدة، CONTRACTS OK، badging 24/5.0.1، وتحقق ثلاثي (update.json + raw APK + local SHA متطابقة).
- **v3.3**: فحص الجودة قبل التحميل (probe) + دولة UA (5 هويات)
- **v3.4**: طابور تحميل (5) + تقرير تشخيص + سجل قابل للمسح
- **v3.5**: صوت m4a/mp3 + إزالة تكرار بالحجم
- **v3.6**: جار كوكيز لكل مضيف (جلسات مجهولة)
- **v3.7**: تحويل H.265→H.264 حقيقي + مجلد حفظ SAF + محرك صحة السيرفرات الوسيطة
- **v3.7.1**: مراجعة شاملة — شريط تقدم التحويل، التقاط كل كوكيز الجلسات، نسخة التقرير
- **v3.8**: جسر كوكيز المتصفح المدمج (المنشورات الخاصة تشتغل بعد تسجيل دخول جوه التطبيق، 4 مسارات IG متدمجة) + App.java لتقاطع الأعطال + مكتبة ملفاتي (فلاتر/مشاركة/مسح/SAF) + إصلاحات أ1-أ4 (تسريب نافذة الزر العائم، إعادة ضبط تحافظ على البيانات، حفظ الطابور في prefs، رسالة H.265 واعية بـSAF)
- **v4.0** (المنشور 2026-12-23): **Aurora Orbit — إعادة تصميم UI/UX كاملة** (الاتجاه A من 3 اتجاهات معروضة على المستخدم واعتمدها). الهيكل تغيّر جذريًا والدوال/العقود كلها ثابتة (فحص آلي للـIDs + بناء ناجح + apksigner verify + تحقق raw):
  - `activity_main.xml` أُعيدت من الصفر: شريط هوية مصغر بدل الهيرو، **حلقة أوامر مدارية** (حلقتان + 6 شارات منصات + زر مركزي `btnCore` جديد)، pill لصق يحتوي `etLink`، CTA Aurora، **rail نشاط** (إحصائيات + آخر ملف/نسخ)، قسم «آخر الرحلات»، كارت الزر العائم بستايل Sheet، و**Dock عائم** سفلي (ملفاتي/متصفح/زر لصق مركزي مرفوع `btnDockCore`/الإعدادات/المصمم).
  - `SettingsActivity` أُعيد تنظيمها: **6 أقسام Accordion مرقّمة** (01-06) + **بحث** في الأقسام + فواصل hairline بدل 20 كارت مسطح — كل المفاتيح والسلوك نفسه حرفيًا.
  - `view_panel.xml`: لوحة الزر العائم بستايل **Top-Sheet زجاجي** (grabber + pill لصق + مصغرة حية + جودات) — الأعلى مش الأسفل عشان الكيبورد فوق النوافذ Overlay. `applyPanelTheme()` طلّت زجاج أسفل مدور وألغت tint زر Aurora (الثيم بيفضل على الزر العائم نفسه).
  - 24 drawable جديد (`*_v4`/`*_v4` icons) + `colors.xml`: primary #4F46E5 و bg #04060C.
  - إصلاحات بصرية: شارة الإصدار بتقرأ النسخة الحقيقية من `UpdateChecker` (كانت ثابتة v3.3 قديمة)، tint الثيم اتقصر على `btnBubble`، صفوف السجل بزجاج v4، وسجل التغييرات جوه التطبيق فيه entry v4.0.
  - **الرفع اتعمل**: 91 ملف مصدر + APK + update.json + index.html + README + السكربتات (منها `check_contracts.py` و`aurora_gen_drawables.py` الجداد) — raw fetch متطابق بايت-بايت وSHA-256 مطابق للمحلي.
  - ملاحظة اختبار: مفيش محاكي هنا — جرب على جهاز حقيقي: الحلقة على شاشات مختلفة، الـDock فوق الكيبورد، بحث الإعدادات، والـSheet مع probe حي.
- **v5.0** (المنشور 2026-12-23): **التحديث الشامل — الخريطة كاملة اتنفذت في إصدار واحد** (99 ملف مصدر مرفوع + تحقق raw وSHA مطابق):
  - **ب4 — التنزيلات المتوازية**: `DownloadService` أُعيدت كتابته — dispatcher وحيد يملك انتقالات الطابور + pool (حتى 3 jobs فعلًا، إعداد `parallel_dl` الافتراضي 2)، إشعار تقدم مستقل لكل job (slot ids 101-103) + إشعار ملخص foreground، كل كتابة الإشعارات تحت قفل `GATE` واحد، إلغاء فردي `ACTION_CANCEL_ONE` لكل job وإلغاء الكل يمسح الطابور، حفظ الطابور والاسترجاع زي ما هم.
  - **ج1 — مراقبة الحسابات**: 3 ملفات جديدة — `WatchStore` (JSON في prefs مع ring «seen» 10 روابط)، `WatchEngine` (أحدث المنشورات: انستجرام web-profile API/HTML بجلسة المتصفح، تيك توك من صفحة الحساب، ريدت submitted.json، بينترست profile pins، تمبلر blog RSS — يوتيوب مش مدعوم في المحرك أصلًا)، `WatchService` (ألارم متسلسل `setAndAllowWhileIdle` كل 15/30/60 د، أول فحص بيسجل خط أساس وينزل آخر منشور واحدة، حد 3 جديد/حساب و6/دورة، إشعارات CH_WATCH_A). قسم إعدادات جديد **06** (تشغيل + فترة + ضيف حساب + قائمة + افحص الآن)، `WatchService.scheduleNext` في BootReceiver بعد الإقلاع.
  - **i18n عربي+English كامل**: `Loc.java` (wrap بـpref «lang»: sys/ar/en + attachBaseContext في 8 كلاسات)، `values-en/` بموارد إنجليزية (zz_strings_b = 110 مفتاح للشاشات، zz_strings_c = 302 مفتاح للخدمات والإعدادات + 10 c_upd_)، تحويل ~500 نص حرفي لموارد R.string، أسماء المنصات في `LinkDetector` بتتبع اللغة، مبدّل لغة في قسم 01 (نظام الهاتف/العربية/English)، سجل التغييرات يفضل عربي عمدًا. الرسائل الداخلية في Extractors/HttpUtil/Transcoder فضلت زي ما هي (tokens بتتطابق في `friendly()`) — الـfallback النادر ممكن يظهر عربي لمستخدم EN.
  - **إضافات بقية الخريطة**: مظهر اللوحة (`panel_mode`: متابعة الثيم/زجاج فاتح/زجاج داكن في `applyPanelTheme`)، فلتر تاريخ للسجل (الكل/اليوم/أسبوع/شهر chips) + 📤 تصدير السجل لملف نصي في Download/VideoSaver.
  - **التحقق**: CONTRACTS OK (بعد توسيع check_contracts ليشمل zz_strings_*)، بناء ناجح، SIGN_OK، badging `versionCode='23' versionName='5.0'`، raw fetch للـAPK وupdate.json متطابق وSHA مطابق.
  - ملاحظة اختبار على جهاز حقيقي: توازي فعلي (شغّل 2-3 روابط)، مراقبة حساب حقيقي دورة كاملة، مبدّل اللغة وعودة الشاشات، مظهر اللوحة، فلتر/تصدير السجل.

## 3) إزاي تبني وترفع (الترتيب الثابت)

```bash
# 1) عدّل الثوابت في الثلاثة أماكن دي كلها:
#    - apps/VideoSaver/AndroidManifest.xml  (versionCode/versionName)
#    - scripts/build_apk.sh                 (سطر --version-code/--version-name)
#    - scripts/gh_push_repo.py              (VERSION_CODE/VERSION_NAME/CHANGELOG)
# 2) ابنِ:
bash /home/z/my-project/scripts/build_apk.sh     # aapt2→javac→d8→sign→download/Boooo.apk
# 3) ارفع كل حاجة (APK + update.json + المصدر كله + تحقق raw):
python3 /home/z/my-project/scripts/gh_push_repo.py
# التوكن بيقرأ تلقائي من apps/boooo-updates/.gh_token
```

**ملاحظات بتبوظ وبتتكشف متأخر:**
- `resources.arsc` لازم تكون STORED — سكربت البناء بيعالجها لوحده، متلعبش فيه
- مفيش `BuildConfig` (البناء يدوي مش Gradle) — للنسخة استخدم `UpdateChecker.installedVersionName/Code`
- أدوات البناء في `android-tools/bt35_tmp/android-15/` (aapt2, d8, zipalign, apksigner, platforms/android.jar, jdk)
- بعد البناء: `aapt2 dump badging` لازم يظهر versionCode/versionName الجداد، و`apksigner verify`
- تحقق أخير من update.json الحي بـcurl قبل ما تقول للمستخدم "خلص"

## 4) خريطة الطريق (الترتيب المتفق عليه)

1. **ب4 — التنزيل المتوازي (×2-3 روابط في نفس الوقت)** ← الخطوة الجاية، مرشحة لـv3.9
   ملاحظة تنفيذية: worker واحد حاليًا في DownloadService (`worker` thread + QUEUE) — التوازي محتاج إعادة تصميم لـexecutor، وبدء الـforeground notification بتتحدث من خيط واحد
2. **ج1 — مراقبة حسابات** (تنزيل جديد تلقائي من حساب تتابعه) — القفزة الكبيرة
3. **i18n إنجليزي** — مؤجل عشان refactor للنصوص (كلها hardcoded عربي)
4. أفكار مسجلة قبل كده: وضع ليلي للوحة، فلتر تاريخ في السجل، تصدير السجل

### ما تم تأجيله بوعي (مش ناسي)
- استيراد كوكيز يدوي: **بطل ضروري** — ب1 في v3.8 غطّى الحاجة بجلسة المتصفح
- تنزيل صور Instagram carousel — الحالي بيجيب الفيديو الأساسي بس

## 5) نقاط معرفة بالكود (عشان متدورش من الأول)

| الملف | دورة |
|---|---|
| `Extractors.java` (~1800 سطر) | كل المنصات: resolve(url) → VideoInfo، retry cycles ×3 مع ban للباكند الفاشل |
| `DownloadService.java` (~1100 سطر) | worker واحد + QUEUE(5)، حفظ MediaStore/SAF، Transcoder لـH.265، إشعارات |
| `OverlayService.java` (~810 سطر) | الزر العائم + لوحة اللصق، probe حي للجودة، teardownPanel في onDestroy (v3.8) |
| `HttpUtil.java` | jar كوكيز لكل مضيف + جسر كوكيز WebView (`webviewReady` flag، `mergeWebViewCookies`) |
| `MainActivity` | شاشة رئيسية: رابط + أدوات + سجل (JSON في pref `history`) |
| `SettingsActivity` | كل الإعدادات برمجيًا، `showChangelog()` بيتحدث كل إصدار |
| `LibraryActivity` (v3.8) | MediaStore `%VideoSaver%` (API29+) أو فحص ملفات (أقدم) + أطفال شجرة SAF |
| `App.java` (v3.8) | defaultUncaughtExceptionHandler → `filesDir/last_crash.txt` |

## 6) جملة البدء لأي جلسة جديدة

قول للمساعد حرفيًا:
> **«كمل مشروع Boooo — اقرأ apps/VideoSaver/PROJECT_STATE.md الأول وبعدها نكمل من الخريطة»**

ولو الرمز (sandbox) اتعاد من الصفر: المصدر كله موجود على GitHub في `big7ob1/Booo` تحت `source/` + `scripts/`، وملف الحالة ده هو المرجع.
