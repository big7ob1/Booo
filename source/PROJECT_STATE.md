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

## 2) الحالة الحالية (آخر تحديث للملف: بعد إصدار v6.5)

| البند | القيمة |
|---|---|
| النسخة المنشورة | **v6.5 — versionCode 33** |
| تاريخ النشر | 2026-12-25 |
| عدد ملفات java | 31 (29 + Night + PlayerActivity) |
| مكان المصدر | `/home/z/my-project/apps/VideoSaver/` |
| الـAPK المحلي | `/home/z/my-project/download/Boooo.apk` |
| الريبو العام | `github.com/big7ob1/Booo` (فرع main) |
| update.json | `https://raw.githubusercontent.com/big7ob1/Booo/main/update.json` |
| التوقيع | `/home/z/my-project/scripts/keystore.jks` (باسورد `videosaver2026`) — **نفس المفتاح إلزامي لأي إصدار جديد** |

### سجل الإصدارات (مختصر)
- **v6.5** (المنشور 2026-12-26): **الجبهة المعمارية الكاملة** (طلب المستخدم: شرح مبسط لـ#١ ثم تنفيذ ١+٣+٤+٥+٦+١٠). **#١ محرك قواعد OTA**: `RuleBook.java` + `assets/rules.json` (v1 مدمجة) — كل الثوابت القابلة للكسر انتقلت للملف (bearer إكس، doc/app id انستا، مرايا tikwm، مضيفو Piped/Invidious، سلاسل UA، طوابع بينترست) عبر دوال حية (`uaDesktop()`, `igDocId()`, `pipedHosts()`...) مع fallback للمُجمّع؛ الجلب من raw.githubusercontent/Booo/main/rules.json كل ٦ ساعات (App.onCreate → init + autoCheck) بتحقق صارم (JSON سليم + نسخة أكبر + عقدة platforms موجودة) وتبديل ذري عبر cache `rules_live.json`؛ بطاقة إعدادات «محرك القواعد الذكي OTA» بالنسخة/التاريخ/الحالة وزر تحديث فوري؛ ملف rules.json يُرفع للريبو جنب update.json (سكربت الدفع يغلّفه). **#١٠ Plug-ins**: `Plugin.java` (واجهة موحدة: platform/key/resolve/variants افتراضي) + `Plugins.java` (سجل بـ11 فئة صغيرة تفوض لـExtractors كـtoolbox) — doResolve وqualityVariants يوجّهان عبر السجل بدل سلم if؛ إضافة منصة جديدة = فئة صغيرة + سطر سجل. **#٣ السلاسل**: عدادات ok/fail/blk لكل سلسلة تُحفظ في pref `engstats` وتظهر في بطاقة المحرك (`Extractors.statsLine()`) فوق نظام last-good/round-robin/cooling القائم. **#٤ الطابور**: `EXTRA_PRIO` (فقاعة/القلب/اللزق=1، إعادة تحميل/marاقب=0) + الانتقاء بالأولوية في dispatchLoop + حفظ/استعادة `p` + بوابة سياسة `prio_new` في الإعدادات (الافتراضي أولوية)؛ الاستئناف Range وwifi_only كانا موجودين فلم يُلمسا. **#٥ منع التكرار البصري**: `MediaHash.java` dHash-64 على إطار أول الفيديو/الصورة (شبكة 9×8 رمادية، مسافة هامينغ ≤8)؛ الفحص بعد الحفظ مباشرة مقابل بصمات السجل (`ph` في history) — وضعان: تحذير (افتراضي، توست باسم التوأم) أو تجاهل تلقائي (حذف الملف الجديد + تنبيه)؛ البصمة تخزن في السجل عبر `EXTRA_PHASH`. **#٦ المكتبة الذكية**: `LibraryIndex.java` — تطبيع عربي (حركات/تطويل/أإآ→ا/ى→ي/ة→ه) + بحث توكني فوري + تصنيف قواعدي بـ7 فئات من اسم الملف (طبخ/رياضة/أغاني/تعليم/كوميدي/تقنية/دين)؛ LibraryActivity: مربح بحث + صف شيبس فئات أفقي + `matches()` موسعة. ملاحظات صريحة للمستخدم: التصنيف قواعدي على اسم الملف وليس رؤية ML، والبحث فهرسة في الذاكرة (بدون FTS5 لأن توفرها متفاوت في SQLite المدمج). بيئة: `-A assets` أضيفت لأمر aapt2 link (كان يمنع حزم assets). التحقق: CONTRACTS OK · 8/8 بروتوكول · badging 33/6.5 · rules.json داخل APK · SHA متطابق 48b12edf62ac · rules v1 حية.
- **v6.4** (المنشور 2026-12-26): **الوضع الليلي/النهاري اشتغل فعليًا + بحث موحّد + تدقيق عيوب مخفية** (شكوى المستخدم: «الوضعين مش بيعملوا أي شئ» + «اسأي عيوب شبه كده»). التشخيص وجد ٤ أعطال متراكمة: (١) `bg_deep_day` النهاري شبه مطابق لليلي (#0B1120 كلاهما) — فلا فرق بصري أصلًا؛ (٢) توجل `thememode` في الإعدادات بيحفظ ومش بيعمل recreate — التغيير مش بيتطبق فورًا؛ (٣) `cardColor()` في الإعدادات بتقرأ مفتاح `dark` القديم المنفصول عن `thememode`؛ (٤) Library/Studio/Designer بيرسموا خلفياتهم الغامقة بأنفسهم — فوق أي تبديل للنافذة. **الحل**: إعادة كتابة Night.java كمحرك تحويل: خلفية أورورا نهارية حقيقية (ورقي + هالات لافندر/سماوي)، pass إعادة تلوين للشجرة كاملة عبر DAY_MAP منسق (نصوص→حبر غامق، accents→درجات أغمق للتباين، كروت→ورق، حواجز→سلات)، مفاتيح ذكية: اللي فوق كارت ملون/تدرج (الهيرو، نواة الدوك، تايلات السوشيال) بيفضل فاتح على الملون، الفيكتورز بتتحول حبر سلات فقط على الأسطح الفاتحة، PlayerActivity مستثنى سينمائي غامق، status bar بنهاير نهارية، dock نهاري `bg_dock_day` بتبديل بالـconstant-state، صفحة بداية المتصفح بلوحتين نهارية/ليلية. إعادة تشغيل الـpass بعد البناء الديناميكي (Main.onResume + refreshHistory، Library/Studio render) لأن الـpass الأول بييجي قبل الصفوف الجاهزة لاحقًا — الـmap idempotent فآمن للتكرار. **البحث الموحّد** (رقم ١٠ من الاقتراحات): صفحة بداية المتصفح v2 — مربح واحد + شيبس المنصات الست (تيكتوك/X/انستا/فيسبوك/فيميو/بينتريست) بروابط بحث حقيقية، انستا عبر DDG site-search لأن بحثها ويب محتاج لوجين، الإدخال الذكي: URL→مباشر، domain→https، كلمة→DDG، والنتيجة بتفتح داخل المتصفح وزر التحميل بيولّع من الـpipeline الحالي. الجواب الصريح للمستخدم: تجميع نتائج API حقيقي من المنصات محتاج باكند (توقيعات X-Bogus/توكينز) — الـhub ده هو النسخة الاحترافية المستقرة من غير خطر حظر. **التدقيق**: مسح كل مفاتيح prefs المكتوبة/المقروءة — مفيش مفاتيح ميتة غير `thememode` المصلح؛ `theme` (ألوان) مستهلك في Main/Overlay/Settings وسليم. بيئة: JDK رجع بالكامل. التحقق: CONTRACTS OK · 8/8 بروتوكول · badging 32/6.4 · SIGN_OK.
- **v6.3** (المنشور 2026-12-26): **صفحة المصمم + إصلاح ملاحة حرج + تحسين الدوك** (طلبات المستخدم). (1) **إصلاح «الرجوع بيخرج من التطبيق»**: `switchTab()` بيقفل الشاشة السابقة، فـ`finish()` من تبويب كان يعني خروج كامل — `Neon.back()` بقى بيرجّع للرئيسية بـCLEAR_TOP|SINGLE_TOP لأي نشاط مش Main/Player (يغطي Browser/Library/Studio)، والـPlayer يفضل finish عادي لأن Library حية تحته. (2) **الزر المدور كان مقصوص**: الـcore بيعي -18dp فوق حافة الدوك و`clipChildren` الافتراضي كان يقصّه — `Neon.dock()` بيلغي الكليبنج على الدوك والـparent وقت التشغيل، والدوك بقى 68dp والـcore 56dp مع **هالة نيون** `bg_dock_core_halo.xml` حواليه. (3) **تحسين القائمة السفلية**: dock_bar + قسم الدوك في activity_main أعيد بناؤهم — أيقونات 18dp، ليلبل 9sp، خلفية `bg_dock` زجاج أفتح بزاوية 32dp. (4) **صفحة المصمم إعادة تصميم احترافية**: هيرو Aurora (أفاتار + اسم + الدور + شارة **الإصدار الحي** من UpdateChecker)، سيكشن «تابعني» — تيكتوك **@drbirlen** وانستجرام **@drbe_rlin** ببطاقات بألوان البراند بتفتح تطبيقهم أولًا (setPackage) وبصيح للمتصفح، سيكشن «تواصل مباشر» (هاتف + واتساب)، وكارت حقائق التطبيق بنسخة live. سلاسل جديدة AR/EN. البنية والدوك نفس ids فمافيش كسر عقود. بيئة: الـJDK الملفّاق فقدها `lib/server/libjvm.so` بعد تدوير الساندبوكس — اتنسخ libjvm من openjdk-21-jre النظام (نفس الإصدار) والبناء رجع شغال. التحقق: CONTRACTS OK · 8/8 بروتوكول · badging 31/6.3 · PlayerActivity في المانيفست · 5 سلاسل جديدة في arsc.
- **v6.2** (المنشور 2026-12-25): **الحزمة الكبيرة — 12 ميزة من اقتراحات المستخدم**. (1) **مشغل داخلي** `PlayerActivity.java` جديد: VideoView واحد بيصوّت للفيديو والصوت، أزرار ⏮⏸⏭±10 ثانية، SeekBar، سحب أفقي للتقديم، أدوات بتخفي نفسها 3.2 ثانية، تسجيل في المانيفست مع configChanges — بيتفتح من «ملفاتي» ومن صفوف السجل للفيديو/الصوت. (2) **ملفاتي**: زر تبديل قائمة/شبكة، شبكة GridLayout 3 أعمدة بمصغرات LruCache+pool (loadThumbnail API29+ / sample-decode للـSAF والقديمة)، تحديد متعدد بشريط مشاركة/حذف (ACTION_SEND_MULTIPLE للجماعي). (3) **مظهر تلقائي** `Night.java`: thememode 0=تلقائي بالساعة (7ص–7م نهاري) 1=ليلي 2=نهاري، bg_deep_day.xml زجاج أفتح بيحافظ على تباين الأبيض، Night.apply في MainActivity/Browser/Designer/Settings، pageBg في Library/Studio، شيبس إعدادات مكان سويتش dark + **ترحيل تفضيل dark القديم** (dark=1 → ليلي) وpanelDark في OverlayService بيقرأ Night.dark. (4) **يوتيوب**: Platform.YOUTUBE في LinkDetector (watch/shorts/embed/live/v/youtu.be + youtubeId)، سلسلة `youtube()` من 4 مثيلات Piped + 3 Invidious بترتيب صحي مع YT_BACKOFF، muxed video/mp4 فقط (videoOnly=false) + أفضل مسار صوت m4a في audioUrl، `youtubeVariants()` للجودات. (5) **كاروسيل IG**: مسار graphql والـembed بيرجعوا صور السايدكار kind=image + extraUrls (بتتنزل كلها — DownloadService بيدعم الصور من v3.x)، والفيديو له الأولوية كالقديم. (6) **جودة الصوت**: `cobaltAudio()` كوبالت downloadMode=audio + audioFormat=mp3 + audioBitrate، setting audio_bitrate 128/192/320 (افتراضي 192)، في DownloadService بيحاول الأول وفشل → مسار المنصة القديم (c_dls_audio_fallback). (7) **تذكّر الجودة المفضلة**: qdef default بقى 1 (تذكّر اختياري) بدل 0. (8) **حفظ تلقائي للحالات**: pref st_autosave + توجل في كارت الحالات، `maybeAutosave()` بعد كل scan بيرفع غير المحفوظ بسر، refactor `saveOne()` مشترك. (9) **إشعار مراقبة غني**: notifyNew(line, firstUrl) بيجيب thumbUrl من resolve + BigPictureStyle + largeIcon، فشل → نصي زي الأول. (10) **واتساب بضغطة**: زر في صف المعاينة shareWhatsApp (com.whatsapp → w4b → شير عادي + توست). (11) **جديد/مشوهدة**: st_seen_set في StatusStore (isSaved يعدّي مشوهدة)، شيبس فلتر الكل/جديد/المشوهدة، markSeen في preview، عدّاد أحمر st_unseen_count على تاب btnStatus في Neon.dock. (12) **حالة المنصات**: سيكشن 07 في الإعدادات — 9 منصات × فحص حي GET 6 ثواني من جهاز المستخدم (أخضر ≤2.5s، أصفر أبطأ، أحمر فشل) + طابع آخر فحص + زر فحص، «حول» بقت 08. المقاييس: فحص مثيلات Piped/Invidious حي من الساندبوكس قبل القائمة (private.coffee ✓). التحقق: CONTRACTS OK · test_update_protocol 8/8 · badging 30/6.2 · نفس الشهادة cb2ba1b1 · 15 مورد جديد في arsc · PlayerActivity في المانيفست.
- **v6.1** (المنشور 2026-12-25): **اللمسة الاحترافية** (طلبات المستخدم). (1) **شعار براند جديد** `ic_brand_logo.xml` فيكتور: سكوير بتدرج Aurora (5B54F2→4F46E5→00E5FF) + سهم تحميل أبيض + حلقة مدارية شفافة + نقطة نيون ماچنتا على الحلقة — **استبدل الصورة الشخصية في أعلى الرئيسية، والصورة فضلت في صفحة المصمم فقط** (R.drawable.designer مش مستخدم غير في DesignerActivity). (2) **العناوين**: `b_lay_headline` «وين ننزل النهاردة؟» → «حمّل أي فيديو من أي منصة»، `b_lay_trips_title` «آخر الرحلات» → «آخر التنزيلات»، `b_lay_hist_btn` «السجل 👁» → «السجل الكامل»، `b_lay_hist_title` → «سجل التنزيلات» + نظائرها في values-en. (3) **ضغط السجل**: `refreshHistory()` بقى بيرسم معاينة مضغوطة HIST_PREVIEW=3 صف (صف أنحف سطر واحد maxLines=1 + padding أقل) + **شريحة فوتر «عرض الكل (N) ▾ / طوي السجل ▴»** بتقلب `histExpanded` وتعيد الرسم — السجل الطويل مش بيمدد الشاشة طوليًا تاني. (4) **انسيابية**: `showHistory` بقت تستخدم `Neon.expand` (أكورديون ارتفاع متحرك) بدل الظهور المفاجئ، فوتر السجل وزر السجل عليهم `Neon.press`. التحقق: CONTRACTS OK · SIGN_OK بنفس المفتاح · badging 29/6.1 · ic_brand_logo في resources.arsc.
- **v6.0.2** (المنشور 2026-12-25): **هوتفكس «الحالات مبتظهرش رغم التصريح» + كارت الكراش المرئي** (تقرير المستخدم بالسكرينشوتس). التشخيص: الاستوديو كان بيعدّ صح (١٢ فيديو/٦ صور) والتصريح والفحص سليمين — المشكلة كانت **عرض صفر للتايلز**: `GridLayout.LayoutParams` بـwidth=0 من غير weight على الـcolumnSpec (مختلفة عن LinearLayout) ⇒ 12 تايل بعرض 0px وشبكة فاضية. الإصلاح: `spec(UNDEFINED, 1f)` لأعمدة متساوية 3 + تصحيح span صفّي «المزيد» والحالة الفاضية (كانوا 3 صفوف × عمود واحد بالغلط). زيادة: حارس أجهزة <10 في `savedArchive()` والحفظ المباشر (MediaStore.Downloads + RELATIVE_PATH من API 29 بتضرب NoClassDefFoundError — Error مش Exception فالكاتش ما يلقطهاش)، وكارت **«⚠ آخر انهيار مسجل»** مستقل أعلى الإعدادات يقرأ last_crash.txt مع «نسخ التقرير الكامل» و«مسح» — **ده مسار التشخيص الرسمي لأي كراش جاي: سكرينشوت للكارت يكفي**. التحقق: badging 28/6.0.2 + تأكيد إن الـAPK الحي فيه c_cr_title في resources.arsc.
- **v6.0.1** (المنشور 2026-12-25): **هوتفكس كراش فتح الإعدادات والمصمم** («أول ما افتح الإعدادات التطبيق بيتقفل»). الجذر باجان من v5.1: (1) إعادة تبنّي `sc` جوه إطار الدوك بـ`page.addView(sc)` من غير فصلها عن الـcontent parent بعد `setContentView` ⇒ IllegalStateException فورًا — الإصلاح: detach صريح قبل التبنّي في الملفين. (2) شرط نواة الدوك `i == 2` بقى غلط بعد إضافة تاب الحالات (النواة بقت index 3) ⇒ زر المتصفح بيستبدل بـcoreAction وزر النواة ينفذ `new Intent(a, null)` → NPE — الإصلاح: `i == 3` + تحديث مؤشرات الإبراز. الدرس الموثق: أي إعادة تبنّي view اتخدّم setContentView لازم detach، وتغيير التابات ⇒ راجع فهارس Neon.dock. badging 27/6.0.1.
- **v6.0** (المنشور 2026-12-25): **Aurora Core Engine 3.0 + Aurora Status Studio** (التقرير الكامل في `AURORA_AUDIT.md`). محرك نقل جديد `Transfer.java`: استئناف بايتات دائم (.part + state JSON كل 500ms مع ETag/Last-Modified validation)، backoff أسي 1.2s→20s + jitter ×6 مع احترام Retry-After لـ429/503، fsync + atomic rename + Content-Length verify + SHA-256 أثناء البث، dedup للروابط المكررة، إيقاف عام من الإشعار، سرعة/ETA حقيقية (EMA) في الرئيسية. قرارات تقنية موثقة §1.4 (مرفوض مع التبرير): OkHttp/Cronet/Room/Coroutines/WorkManager — HttpURLConnection + FGS dataSync + JSON state بدلهم (لا تبعيات خارجية تحمي سلسلة التحديث الذاتي الموقّع). Status Studio: `StatusStore` + `StatusStudioActivity` + تاب سادس بالدوك + OPEN_DOCUMENT_TREE persistable على `.Statuses` + BFS recursion + LruCache thumbnails + تاب «المحفوظ» + كارت تصاريح بالإعدادات. باجات v5.1 المرئية اصلحت: هالة CyberRing خلف تاب الطي + clamp/magnet/uncollapse على 58dp بينما النافذة 76dp + الهالة ما بتتبعش الشفافية (OverlayService). badging 26/6.0.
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

كل بنود الخريطة القديمة اتنفذت: **ب4** (v5.0 — dispatcher + 3 slots)، **ج1** (v5.0 — WatchStore/Engine/Service + قسم 06)، **i18n** (v5.0 — Loc.java + values-en كامل)، **وضع ليلي/فلتر تاريخ/تصدير السجل** (v5.0)، **Aurora Core Engine 3.0 + Status Studio** (v6.0).

### الخطوة الجاية (الواقعية الآن)
1. **اختبار الجهاز الحقيقي** — مصفوفة الـ20 بند في `AURORA_AUDIT.md` §5: البنود المؤشرة ⏳ لسه محتاجة تأكيد على أجهزة فعلية (أندرويد 10/12/14+) — مفيش محاكي في الساندبوكس.
2. **تأكيد المستخدم** إن 6.0.2 قفل مشاكل الكراش + الحالات — ولو ظهر كراش جديد: سكرينشوت كارت «⚠ آخر انهيار مسجل» في الإعدادات.
3. بعد الاستقرار: أفكار المرحلة الجاية (توازي chunks للملفات الثابتة الكبيرة — قرار §1.4، ترحيل JSON state إلى Room لو دخل Gradle).

### ما تم تأجيله بوعي (مش ناسي)
- استيراد كوكيز يدوي: **بطل ضروري** — ب1 في v3.8 غطّى الحاجة بجلسة المتصفح
- تنزيل صور Instagram carousel — الحالي بيجيب الفيديو الأساسي بس

## 5) نقاط معرفة بالكود (عشان متدورش من الأول)

| الملف | دورة |
|---|---|
| `Extractors.java` (~1800 سطر) | كل المنصات: resolve(url) → VideoInfo، retry cycles ×3 مع ban للباكند الفاشل |
| `DownloadService.java` | dispatcher وحيد + 3 slots + QUEUE(5) persistent، المناولة لـ`Transfer.java` (v6.0)، حفظ MediaStore/SAF، Transcoder لـH.265، إشعار لكل job |
| `Transfer.java` (v6.0) | نواة النقل: .part + offset persistent + ETag/LM + backoff/Retry-After + fsync + SHA-256 + rename ذري + dedup |
| `StatusStore/StatusStudioActivity` (v6.0) | حالات واتساب/WA Business عبر SAF persistable على .Statuses + BFS + thumbnails + تاب محفوظ |
| `OverlayService.java` (~810 سطر) | الزر العائم + لوحة اللصق، probe حي للجودة، teardownPanel في onDestroy (v3.8) |
| `HttpUtil.java` | jar كوكيز لكل مضيف + جسر كوكيز WebView (`webviewReady` flag، `mergeWebViewCookies`) |
| `MainActivity` | شاشة رئيسية: رابط + أدوات + سجل (JSON في pref `history`) |
| `SettingsActivity` | كل الإعدادات برمجيًا، `showChangelog()` بيتحدث كل إصدار |
| `LibraryActivity` (v3.8) | MediaStore `%VideoSaver%` (API29+) أو فحص ملفات (أقدم) + أطفال شجرة SAF |
| `App.java` (v3.8) | defaultUncaughtExceptionHandler → `filesDir/last_crash.txt` — بيظهر في كارت «⚠ آخر انهيار مسجل» بالإعدادات (v6.0.2) |

## 6) جملة البدء لأي جلسة جديدة

قول للمساعد حرفيًا:
> **«كمل مشروع Boooo — اقرأ apps/VideoSaver/PROJECT_STATE.md الأول وبعدها نكمل من الخريطة»**

ولو الرمز (sandbox) اتعاد من الصفر: المصدر كله موجود على GitHub في `big7ob1/Booo` تحت `source/` + `scripts/`، وملف الحالة ده هو المرجع.
