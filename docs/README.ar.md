<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center">
  <strong>محطة برمجة محمولة بالذكاء الاصطناعي لنظام Android</strong>
</p>

<p align="center">
  <a href="../README.md">English</a> ·
  <a href="README.zh-CN.md">简体中文</a> ·
  <a href="README.ja.md">日本語</a> ·
  <a href="README.ko.md">한국어</a> ·
  <a href="README.es.md">Español</a> ·
  <a href="README.fr.md">Français</a> ·
  <a href="README.pt-BR.md">Português (BR)</a> ·
  <a href="README.ru.md">Русский</a> ·
  <strong>العربية</strong>
</p>

---

<div dir="rtl">

يحوّل **Taseo** هاتفك بنظام Android إلى محطة عمل محلية متكاملة بنظام Linux ووكلاء البرمجة بالذكاء الاصطناعي داخل ملف APK واحد خفيف (~4 ميجابايت) — دون الحاجة إلى صلاحيات Root أو إعداد يدوي للطرفية. افتح التطبيق، أضف مفتاح API، ثبّت وكلاء البرمجة المفضلين لديك، وابدأ التطوير من أي مكان.

## أبرز الميزات

### إدارة وكلاء البرمجة بالذكاء الاصطناعي بضغطة واحدة
- ثبّت وفعّل وحدّث وأزل أشهر وكلاء البرمجة عبر سطر الأوامر مباشرة من داخل التطبيق مع شريط تقدم وسجلات فورية:
  - **Pi** (`@earendil-works/pi-coding-agent`)
  - **Codex** (`@openai/codex`)
  - **OpenCode** (V2)
  - **Oh My Pi** (`omp`)
- تستمر عمليات التثبيت في الخلفية ولا تنقطع عند التنقل بين الشاشات.
- تحتاج إلى وكيل آخر مثل Claude Code أو Gemini CLI؟ ما عليك سوى تثبيته داخل بيئة Linux أو الطلب من وكيل حالي تثبيته، وسيتعرف عليه Taseo تلقائيًا.

### مدير بيئات Linux المتعددة
- أنشئ وأدر عدة بيئات Linux معزولة تمامًا على نفس الجهاز.
- اختر من بين **10 توزيعات Linux ARM64 مختارة**:
  - **APT**: Debian 13 (Trixie)، Debian 12 (Bookworm)، Ubuntu 24.04 LTS (Noble)، Ubuntu 26.04 LTS (Resolute)، Kali Linux
  - **DNF**: Fedora Linux (Latest)، Rocky Linux 9، AlmaLinux 9
  - **Pacman / Zypper**: Arch Linux ARM، openSUSE Tumbleweed
- شغّل أكثر من بيئة بالتوازي مع حدود قابلة للتخصيص وإيقاف تلقائي للبيئات الخاملة.
- **الربط للإنقاذ**: اربط أي بيئة متوقفة داخل بيئة أخرى قيد التشغيل لفحص الملفات أو نسخ البيانات أو إصلاح الأعطال.

### إدارة موحدة لمفاتيح API واكتشاف النماذج مباشرًا
- إعدادات جاهزة لكل من **DeepSeek** و**OpenAI** و**OpenRouter** و**OpenCode Go** بالإضافة إلى أي **بوابة مخصصة متوافقة مع OpenAI**.
- اختبر الاتصال واجلب قائمة `/models` المباشرة، وابحث وانسخ معرّفات النماذج، وخصّص الأيقونات، واختر الوكلاء المرتبطين بكل مفتاح.

### وصول اختياري إلى تخزين الهاتف (معطّل افتراضيًا)
- تبقى كل بيئة Linux معزولة تمامًا عن ملفاتك الشخصية بشكل افتراضي.
- عند الحاجة (Android 11 فأحدث)، يمكنك بعد تأكيد صريح للمخاطر اختيار ربط مجلدات محددة (`Download` و`Documents` و`Taseo`) أو التخزين المشترك بالكامل تحت `/mnt/sdcard`.

### الصيانة والسجلات ودعم اللغات
- اعرض مساحة بيئة Linux والمساحة المتاحة على الهاتف بنظرة سريعة.
- تنظيف الذاكرة المؤقتة بضغطة واحدة، تحديث المزودين، عرض ونسخ السجلات المنقحة من الأسرار مع تصفية الأخطاء، ترقية Paseo، وإعادة تشغيل المحرك المحلي.
- يعمل محليًا بالدرجة الأولى ويدعم واجهة كاملة بـ **9 لغات** مع دعم كامل لاتجاه اليمين إلى اليسار (RTL) للغة العربية.

## المتطلبات

- **الجهاز**: Android 8.0 فأحدث (API 26+)، معالج **ARM64 (`arm64-v8a`)**
- **مساحة التخزين**: نحو 1.5 جيجابايت فارغة لكل بيئة Linux
- **الشبكة**: مطلوبة للتهيئة الأولى وتثبيت الوكلاء والاتصال بواجهات النماذج
- **اختياري**: Android 11 فأحدث عند تفعيل ربط التخزين المشترك للهاتف

## البدء السريع

1. نزّل أحدث ملف APK من **GitHub Releases** وثبّته على جهازك.
2. افتح **Taseo** وانتظر اكتمال التهيئة التلقائية في التشغيل الأول.
3. افتح **تحكم Taseo ← مفاتيح API** وأضف مفتاح مزوّد النماذج الخاص بك.
4. انتقل إلى **الوكلاء** وثبّت **Pi** أو **Codex** أو **OpenCode** أو **Oh My Pi** وابدأ البرمجة فورًا.

## البناء من الشيفرة المصدرية

</div>

```bash
# 1. Verify bundled plugin types
cd plugin
npm ci
npm run typecheck

# 2. Build Android Debug APK
cd ../android
./gradlew :app:assembleDebug
```

<div dir="rtl">

لبناء حزمة Release موقّعة (APK / AAB) محليًا، انسخ [android/keystore.properties.example](../android/keystore.properties.example) إلى `android/keystore.properties` (مُستبعد من Git) ثم نفّذ:

</div>

```bash
cd android
./gradlew :app:assembleRelease :app:bundleRelease
```

<div dir="rtl">

تُدار عمليات البناء الآلي والإصدارات الموقّعة عبر GitHub Actions ([CI](../.github/workflows/ci.yml) و[Release](../.github/workflows/release.yml)).

## إشعارات الطرف الثالث

راجع [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) للاطلاع على المكونات المضمنة وتراخيص المصادر المفتوحة.

</div>
