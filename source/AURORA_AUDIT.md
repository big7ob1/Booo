# Boooo — Aurora Core Engine 3.0
## التقرير الهندسي الكامل (Phase 0 → 5) — v6.0 / versionCode 26 — 2026-12-25

---

## 1) المراجعة الفنية (Technical Audit) — Phase 0

### 1.1 الهيكل الموجود قبل الترقية
| البند | القيمة |
|---|---|
| اللغة / المنصة | **Java خالص** (26 ملفًا) — لا Gradle، ولا androidx، ولا Kotlin |
| خط البناء | `scripts/build_apk.sh`: aapt2 → javac → d8 → zipalign → apksigner (SDK 34 platform) |
| الهدف | minSdk 24 / targetSdk 34 |
| المعمارية | `MainActivity` (اللصق الذكي + السجل) → `DownloadService` (FGS dataSync، طابور 3 slots) → `Extractors` (مستخرجات المنصات) → `HttpUtil` (UA pool + cookie jar) → `LibraryActivity` (MediaStore+SAF) + `OverlayService` (الزر العائم) + `WatchService` (مراقبة الحسابات) + `SettingsActivity` |
| التخزين | MediaStore (API 29+) + SAF tree (pref `saf_tree`) + `ApkProvider` للتحديث الذاتي |
| الشبكة | `HttpURLConnection` فقط — متصفح مدمج يغذي الـcookies |
| قاعدة بيانات | لا يوجد — SharedPreferences + JSON (queue/saved names) |

### 1.2 محرك التنزيل القديم — نقاط القوة (حُفظت كلها)
- Dispatcher بخيوط + 3 slots + طابور مُصرّح يعيش فوق عملية التطبيق (v5.0)
- Range resume داخل حياة الـjob (v3.5) + كشف تجاهل الـRange (200 بدل 206)
- كشف انتهاء الروابط الموقعة (403/410 → إعادة resolve بنفس الـbackend)
- `enforceNetworkPref` (v3.4): Wi-Fi-only + كشف الشبكة الضعيفة — **موجود مسبقًا فلم يُكرَّر**
- تصنيف بايتات الملف (HTML/MP4/صورة) + إعادة تعبئة styp/msdh → progressive MP4
- retry لكل الـmirrors (3 cycles) + cookie warm-keeping + UA rotation

### 1.3 الثغرات المكتشفة (وهي هدف الترقية)
1. **استئناف البايتات يموت مع العملية** — اسم الملف المؤقت كان `slot + currentTimeMillis` ⇒ يتغير كل تشغيل، ولا يوجد تخزين للـoffset.
2. **لا ETag/Last-Modified** — استئناف أعمى: لو المصدر تغير أثناء الانقطاع ⇒ ملف تالف بدون أي إنذار.
3. **لا Retry-After / backoff أسي / jitter** — ثابت 1.5s→3s و3 محاولات فقط، و429/503 تُعامل كأي خطأ.
4. **لا Content-Length verification ولا SHA-256 ولا fsync ولا تسمية ذرية** — انقطاع لحظة الفلوش = ملف "منتهي" مقصوص.
5. **لا منع تكرار** — نفس الرابط مرتين = تنزيلان متوازيان لنفس الملف.
6. **لا إيقاف عام** — إلغاء فقط.
7. **لا speed/ETA في الـUI** — السرعة كانت نص تقديري في الإشعار فقط.
8. **باجات v5.1 المرئية** (تقرير المستخدم «بج كتير وحاجات مكسورة») — التشخيص: هالة الزر العائم (CyberRing) تظل تدور خلف تاب الطي + قيم clamp/magnet/uncollapse محسوبة على 58dp بينما النافذة كبرت لـ76dp ⇒ الزر يُقص على الحواف، والهالة لا تتبع إعداد الشفافية.

### 1.4 قرار المكدس التقني (توثيق مطلوب في الـspec)
| طلب الـspec | القرار | التبرير الموثق |
|---|---|---|
| OkHttp | **مرفوض — HttpURLConnection** | لا يوجد مدير تبعيات (Gradle/maven) في المشروع؛ توريد JAR يدوي = مخاطرة supply-chain وثبات التحديث الذاتي الموقّع. الاتصال المفرد الدافئ + Range + cookie jar يغطي السلوك المطلوب بنفس الـAPI المعياري |
| Cronet | **مؤجل بعد قياس** | لا يوجد workload تظهر فيه فائدة QUIC قابلة للقياس (روابط CDN موقعة قصيرة العمر) — قرار "لا تفترض أن التوازي أسرع" ينطبق عليها أيضًا |
| Room | **مرفوض — JSON state لكل job** | Room يتطلب annotation processing + androidx. الـstate JSON (offset/etag/lastMod/total) يُكتب atomically كل 500ms ويُقرأ عند الاستئناف — نفس الضمانات بصفر تبعية |
| Coroutines/Flow | **مرفوض — ExecutorService + broadcasts** | المشروع Java خالص؛ الـUI يرصد حالة المحرك عبر ACTION_STATE (نمط observer أصلاً) — "الـUI يرصد ولا يملك منطق التنزيل" متحقق |
| WorkManager / UserInitiated Jobs | **FGS dataSync فقط** | موجود ومتوافق مع 34 (`foregroundServiceType="dataSync"` + صلاحية FOREGROUND_SERVICE_DATA_SYNC) — تنزيلات بدأها المستخدم بحاجة للعمل فورًا مع إشعار تقدم: FGS هو الآلية الصحيحة والسماحية |
| توازي chunks | **Sequential افتراضيًا + byte-resume** | CDN الموقعة تعيق الاتصالات المتعددة غالبًا؛ الاتصال الدافئ المفرد + الاستئناف يتفوق عمليًا على شبكات الهواتف |

---

## 2) معمارية Aurora Core (Architecture)

```
                        ┌──────────────────────────────────────────────┐
   UI (observe-only)    │ MainActivity (ETA/سرعة حية)    OverlayService │
   ◄─ACTION_STATE──     │ LibraryActivity               StatusStudio   │
                        └───────────────▲──────────────────────────────┘
                                        │ broadcasts (pct, bps, eta)
                        ┌───────────────┴──────────────────────────────┐
   DownloadService      │ Dispatcher (GATE lock, paused flag, dedup,   │
   (FGS dataSync)       │ QUEUE≤5 persistent، ACTIVE≤3 slots)          │
                        └───────────────┬──────────────────────────────┘
                                        │ runJob → resolve cycles
                        ┌───────────────┴──────────────────────────────┐
   Transfer.java        │ openFollowed (redirects، 403/410→Expired،    │
   (نواة النقل الجديدة)  │ 429/503→SlowDown+Retry-After)                │
                        │ ‎.part + offset (ETag/LM validated) + fsync   │
                        │ SHA-256 stream + Content-Length verify       │
                        │ atomic rename ◄── state JSON (يجري مع القتل)  │
                        └───────────────┬──────────────────────────────┘
                                        │ HttpUtil.open (UA pool + cookies)
                              CDN / origin (HTTPS)
```

---

## 3) خطة التنفيذ والمنفذ (Implementation plan — staged)

| المرحلة | المحتوى | الحالة |
|---|---|---|
| 0 | Audit كامل + توثيق الثغرات | ✅ |
| 1a | `Transfer.java`: Range/persistent-offset/ETag-LM/backoff+Retry-After/fsync/SHA-256/atomic | ✅ |
| 1b | دمج في `DownloadService` (adapter يحافظ على كل الـcontracts القديمة) + حذف follow/pipe القديمين (لا محرك مكرر) | ✅ |
| 1c | Orchestrator: dedup + global pause (زر في الإشعار) + speed/ETA حقيقية broadcast + tmp باسم URL-hash | ✅ |
| 2 | `StatusStore` + `StatusStudioActivity` + تاب سادس بالدوك + كارت تصاريح بالإعدادات | ✅ |
| 3 | DB/Events: JSON state + broadcasts (بديل Room بقرار تقني موثق) | ✅ |
| 4 | UX: ETA view في الرئيسية + تاب الحالات | ✅ |
| 5 | اختبارات + تقرير (أدناه) | ✅ ثابتة / ⏳ جهاز |

---

## 4) الملفات المعدلة/الجديدة

**جديدة (4):** `java/.../Transfer.java` · `java/.../StatusStore.java` · `java/.../StatusStudioActivity.java` · `res/drawable/ic_status.xml`
**معدلة (10):** `DownloadService.java` (11 باتش: dedup/pause/ETA/Transfer-adapter/حذف pipe+follow/stable-tmp) · `OverlayService.java` (إصلاح ring/clamp/magnet/applyLook) · `MainActivity.java` (etaView + fmtEta + extras) · `SettingsActivity.java` (كارت تصاريح الحالات + merge onActivityResult) · `Neon.java` (دوك 6 تابات) · `activity_main.xml` + `dock_bar.xml` (تاب سادس) · `view_bubble.xml` (ring id) · `AndroidManifest.xml` (Activity + versionCode 26) · `zz_strings_c.xml` عربي/English (43 مفتاح)
**سكربتات:** `scripts/patch_dl_v6.py` (باتش موثق 11/11 anchors) + bumps في build_apk.sh وgh_push_repo.py.

---

## 4.1) HOTFIX v6.0.1 — كراش فتح الإعدادات والمصمم (تقرير المستخدم بعد النشر)

**العرض:** «أول ما افتح الإعدادات التطبيق بيتقفل، وكذلك صفحة المصمم».
**الجذر — باجان، الأول من v5.1 (كان السبب الحقيقي لجزء من «حاجات مكسورة»):**
1. **IllegalStateException عند الفتح:** الإعدادات (والمصمم) عملوا `setContentView(sc)` أول الـonCreate ثم أعادوا تبنّي `sc` داخل إطار الدوك بـ`page.addView(sc)` **بدون فصلها عن الـcontent parent** — `addView` على view له parent يرمي IllegalStateException فورًا. الإصلاح: فصل صريح `if (sc.getParent() instanceof ViewGroup) ((ViewGroup) sc.getParent()).removeView(sc);` قبل التبنّي في الملفين. (المكتبة والاستوديو سليمان — root لديهما عمره ما اتsetContentView.)
2. **فهرس الدوك بعد تاب الحالات:** شرط النواة في `Neon.dock` كان `i == 2` من مصفوفة 5 عناصر؛ بعد إضافة `btnStatus` النواة بقت index 3 ⇒ زر المتصفح كان يستبدل بـcoreAction وزر النواة ينفذ `new Intent(a, null)` → NPE عند الضغط. الإصلاح: `i == 3` + تحديث مؤشرات الإبراز (الإعدادات 3→4، المصمم 4→5).
**التحقق:** CONTRACTS OK · SIGN_OK · badging 27/6.0.1 · push + SHA local=live ✓.
**الدرس الموثق:** أي إعادة تبنّي view اتخدّم setContentView لازم detach صريح — وشرط النواة في Neon.dock مرتبط بطول مصفوفة التابات (غيّر التابات ⇒ راجع الفهارس).

---

## 4.2) HOTFIX v6.0.2 — شبكة الحالات الفاضية + تقرير الكراش الظاهر (تقرير المستخدم بالسكرينشوتس)

**الشواهد:** الاستوديو يعدّ صح (١٢ فيديو / ٦ صور) والشبكة فاضية تمامًا، وكراش دايلوج على الرئيسية.
**الجذور:**
1. **التايلز بعرض صفر:** `cellFor`/`cellForSaved` ضبطوا `lp.width = 0` على `GridLayout.LayoutParams` **من غير weight على الـcolumnSpec** — في GridLayout الـwidth=0 لا يتمدد إلا لو الـspec فيه وزن (مختلفة عن LinearLayout). النتيجة: 12 تايل بعرض 0px → شبكة فارغة رغم العد الصحيح. الإصلاح: `spec(UNDEFINED, 1f)` للعمود (تساوي 3 أعمدة)، و`spec(UNDEFINED, 3, 1f)` + width=0 لصفّي «المزيد» والحالة الفاضية (كانا كمان بيـspanوا 3 صفوف × عمود واحد بالغلط). **الملاحظة:** الحالة الفاضية والفحص والتصريح وrecursion على `.Statuses` كانوا سليمين — التصريح شغال والعد صحيح.
2. **الـ«حبة» المعلقة في السكرينشوت:** دي الـbubble العائم لخدمة التنزيلات (موقعها/تدرجها/حجمها مطابقون) — مش باج، مسجل هنا حتى ما يتفحصش تاني.
3. **حارس أجهزة قديمة:** `MediaStore.Downloads` + `RELATIVE_PATH` من API 29 فقط — على أندرويد أقدم كانت تضرب NoClassDefFoundError (Error مش Exception فالكاتش ما يلقطهاش): `savedArchive()` بترجع فاضي + فرع الحفظ المباشر بيجيب توست «اختر مجلد حفظ» قبل أي وصول للكلاس.
4. **كارت «⚠ آخر انهيار مسجل»:** الـcrash reporter موجود من v3.8 (يكتب last_crash.txt) لكن كان مدفون جوه كارت التشخيص — دلوقتي كارت مستقل أعلى الإعدادات يظهر عند وجود تقرير مع «نسخ التقرير الكامل» و«مسح». **ده مسار التشخيص الرسمي لأي كراش جاي: سكرينشوت للكارت يكفي.**
**تحليل كراش الـ٠٣:٤٠:** كل الفحوصات الساكنة نظيفة (استدعاءات الـstrings الممنّصة، الدوك، إعادة التبنّي) — والاستوديو اللي بعده فتح وعدّ صح، فالكراش متوافق مع v6.0 (فتح الإعدادات/زر النواة) المصلح في 6.0.1، أو أي كراش آخر هيكشفه كارت الانهيار من النسخة دي.
**التحقق:** CONTRACTS OK · SIGN_OK · badging 28/6.0.2 · push + SHA local=live ✓ + تأكيد إن الـAPK الحي يحتوي موارد 6.0.2 (c_cr_title في resources.arsc).

---

## 5) تقرير الاختبار (Testing report) — مصفوفة الـ20 بند

| # | الحالة | التغطية في الكود |
|---|---|---|
| 1-2 تنزيلات صغيرة/كبيرة + Range | ⏳ جهاز | Transfer مسار 206 + verify |
| 3 بدون Range | ⏳ | كشف 200-مع-offset → truncate وإعادة |
| 4 توازي chunks | — | مرفق بقرار تقني موثق (1.4) |
| 5 انقطاع شبكة | ⏳ | backoff+jitter + استئناف offset |
| 6 قتل العملية | ⏳ | state JSON كل 500ms + tmp باسم URL-hash |
| 7 إعادة تشغيل الجهاز | ⏳ | restoreQueue (موجود) + يلتقط الـoffset الجديد |
| 8 روابط منتهية | ⏳ | 403/410 → Expired → re-resolve (3 cycles) |
| 9 403/416 | ⏳ | 403=Expired، 416=اتمام + FatalCode للباقي |
| 10 429 + Retry-After | ⏳ | SlowDown(seconds) + انتظار محترم ≤60s |
| 11 شبكة ضعيفة | ✅ موجود | enforceNetworkPref (v3.4) |
| 12 Wi-Fi-only | ✅ موجود | switch `wifi_only` بالإعدادات |
| 13 مساحة منخفضة | ⏳ | IOException → رسالة friendly (موجود) |
| 14 مكررات | ✅ جديد | dedup عند enqueue + Saved-set بالاستوديو |
| 15 تنزيلات متزامنة | ✅ | 3 slots + dispatcher (v5.0) |
| 16 استجابات تالفة | ✅ جديد | classifyBytes + Content-Length verify + c_dls_corrupt |
| 17 Scoped storage | ✅ | MediaStore IS_PENDING + SAF (موجود) |
| 18-19 تصاريح WA/W4B | ⏳ جهاز | OPEN_DOCUMENT_TREE + persistable + BFS لـ .Statuses |
| 20 معاينة وحفظ الحالات | ⏳ | نسخ بايتات أصلية + LruCache thumbs |

**ثابت مؤكد:** CONTRACTS OK · SIGN_OK بنفس المفتاح · badging `26/6.0` · تحقق ثلاثي (update.json 26/6.0 + SHA local=live بايت-بايت · 113 ملف مصدر). **اختبار الأجهزة الحقيقية عبر ثلاث إصدارات أندرويد (10/12/14+) متبقٍ للمالك — المحاكي لا يعمل هنا، ولن يُدَّعى نجاح غير مُختبر.**

---

## 6) حدود معروفة (Known limitations)
1. التوازي بالـchunks غير مفعل (قرار 1.4) — مستقبلًا للملفات الثابتة الكبيرة فقط.
2. تبويب «المحفوظ» في الاستوديو يقرأ MediaStore (API 29+) — تحته يظهر فارغًا برسالة.
3. SHA-256 يُحسب ويُخزن مع الـjob، لكن المنصات لا توفر hash موثوق للمقارنة — التحقق الفعلي = Content-Length + تصنيف البايتات + إعادة التعبئة.
4. الاستوديو يرى فقط الحالات المكشوفة للمزود (اللي فتحتها في واتساب) — صفر وصول لسيرفرات واتساب أو قواعد بياناته.
5. لا Room/Coroutines (قرار 1.4) — عند إدخال Gradle لاحقًا يُرحَّل الـstate JSON إلى Room دون تغيير الـUI.

## 7) مقارنة الأداء مع المحرك السابق
| القدرة | قبل (v5.1) | بعد (v6.0) |
|---|---|---|
| استئناف بعد قتل العملية | ❌ من الصفر | ✅ من آخر 500ms |
| حماية من دمج مصدر متغير | ❌ | ✅ ETag/Last-Modified |
| 429/503 + Retry-After | ❌ فشل | ✅ تهديئة محترمة |
| backoff | ثابت 1.5/3s ×3 | ✅ أسي 1.2s→20s + jitter ×6 |
| سلامة الملف النهائي | بدون fsync/rename ذري | ✅ fsync + atomic rename + verify حجم |
| SHA-256 | ❌ | ✅ أثناء البث (بدون IO إضافي) |
| تكرار الروابط | تنزيلان | ✅ مرفوض برسالة |
| إيقاف عام | ❌ (إلغاء فقط) | ✅ زر في الإشعار |
| سرعة/ETA في الـUI | نص إشعار فقط | ✅ حقيقية (EMA) في الرئيسية |
| الإنتاجية للاتصال الواحد | نفسها | نفسها (نفس مسار الكتابة + buffer 64KB) |
