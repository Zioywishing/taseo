<p align="center">
  <img src="../design/taseo-logo.svg" width="112" height="112" alt="Taseo Logo" />
</p>

<h1 align="center">Taseo</h1>

<p align="center" dir="rtl">
  <strong>حاسوب Linux لذكائك الاصطناعي، ومساحة عمل لك للتعاون معه. كل ذلك على هاتفك.</strong><br>
  <em dir="ltr">A Linux computer for your AI. A workspace for you. All on your phone.</em>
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

<div dir="ltr" align="center">

**Taseo = [PRoot](https://github.com/termux/proot) + [Paseo](https://github.com/getpaseo/paseo)**

</div>

<div dir="rtl">

Taseo تطبيق خفيف لنظام Android يوفّر للذكاء الاصطناعي بيئة Linux خاصة به على هاتفك. يمكنك تثبيت وكلاء الذكاء الاصطناعي الذين تختارهم وتشغيلهم بحرية.

يوفّر Paseo بيئة تطوير قائمة على الوكلاء (ADE) تتيح لك التحاور مع مختلف الوكلاء والتعاون معهم وإدارة المهام من واجهة موحّدة.

**حجم ملف APK نحو 4 ميغابايت. لا تحتاج إلى صلاحيات الجذر أو حاسوب منفصل أو إعداد يدوي للطرفية.**

[تنزيل أحدث إصدار](https://github.com/Zioywishing/taseo/releases/latest)

## فلسفة التصميم

**إعادة استخدام أكبر قدر ممكن من البرمجيات وتقليل أعمال الصيانة إلى الحد الأدنى.**

يتمتع Linux بمنظومة برمجية غنية، ويسهّل Paseo التعاون مع الوكلاء، بينما يتطور وكلاء الذكاء الاصطناعي أنفسهم بسرعة.

يجمع Taseo هذه العناصر لتعمل معًا على هاتف Android.

- يتيح **PRoot** تشغيل بيئة Linux.
- يوفّر **Paseo** واجهة موحّدة للتفاعل مع الوكلاء وإدارتهم.
- يمكن تثبيت **وكلاء الذكاء الاصطناعي** وتحديث كل منهم على حدة.

نستخدم إصدارات المشاريع الأصلية مباشرة كلما أمكن، ونتجنّب تكرار العمل وصيانة فروع مستقلة، ونكتفي بما يلزم من أعمال الدمج والتكييف.

**خفض تكلفة الصيانة هدف أساسي في تصميم Taseo.**

نريد أن تواصل الاستفادة من تطورات مجتمع البرمجيات مفتوحة المصدر حتى لو تباعدت إصدارات Taseo نفسه.

## الميزات الرئيسية

### إدارة وكلاء الذكاء الاصطناعي

يمكنك تثبيت أشهر الوكلاء وتفعيلهم وتحديثهم وإزالتهم من داخل التطبيق.

- [Pi](https://github.com/earendil-works/pi)
- [Codex](https://github.com/openai/codex)
- [OpenCode](https://github.com/anomalyco/opencode)
- [Oh My Pi](https://github.com/can1357/oh-my-pi)

يمكنك أيضًا تثبيت وكلاء آخرين داخل Linux بنفسك أو تكليف أحد الوكلاء بذلك. يكتشف Paseo تلقائيًا الوكلاء الذين يدعمهم.

### بيئات Linux متعددة

أنشئ عدة بيئات Linux مستقلة على هاتف واحد وشغّلها في الوقت نفسه. تتوفر 10 خيارات من توزيعات Linux وإصداراتها لمعمارية ARM64.

| التوزيعة | الإصدار |
| --- | --- |
| Debian | 12 / 13 |
| Ubuntu | 24.04 LTS / 26.04 LTS |
| Kali Linux | Rolling |
| Fedora | Latest |
| Rocky Linux | 9 |
| AlmaLinux | 9 |
| Arch Linux ARM | Rolling |
| openSUSE | Tumbleweed |

يمكنك ضبط عدد البيئات المتزامنة وإيقاف البيئات الخاملة تلقائيًا. افتح «الوصول من» في البيئة العاملة واختر الهدف واسمح باتصال SSH ثم نفّذ `taseo-ssh <id>`. إذا تعذّر الاتصال، اسمح بالوصول إلى الملفات عبر MCP ثم أعد فتح جلسة الوكيل.

### إعدادات موحّدة لواجهات API

- استخدم الإعدادات الجاهزة لخدمات DeepSeek وOpenAI وOpenRouter وOpenCode Go.
- أضف خدمات مخصّصة متوافقة مع OpenAI.
- اختبر الاتصال واجلب قائمة النماذج المتاحة.
- اختر إعدادات API مستقلة لكل وكيل.

### وصول اختياري إلى تخزين الهاتف

لا يربط التطبيق مساحة التخزين المشتركة افتراضيًا. يمكنك ربط مجلدات محددة أو مساحة التخزين المشتركة بالكامل بالمسار `/mnt/sdcard` في Linux.

### إدارة البيئات وصيانتها

- تحقّق من المساحة التي تشغلها بيئة Linux والمساحة المتاحة على هاتفك.
- امسح ذاكرة التخزين المؤقت للنظام وnpm.
- اعرض السجلات وانسخها مع إخفاء البيانات الحساسة.
- حدّث Paseo من داخل التطبيق.
- أعد تشغيل المحرّك المحلي بنقرة واحدة.

### اللغات

تتوفر الواجهة بالإنجليزية والصينية المبسطة واليابانية والكورية والإسبانية والفرنسية والبرتغالية البرازيلية والروسية والعربية.

## البدء السريع

1. نزّل أحدث ملف APK من [GitHub Releases](https://github.com/Zioywishing/taseo/releases/latest) وثبّته.
2. افتح Taseo وانتظر اكتمال الإعداد الأولي.
3. ثبّت وكيل الذكاء الاصطناعي الذي تفضّله من Taseo Control.
4. أضف مفتاح API أو سجّل الدخول بالحساب المناسب.

يمكنك الآن بدء العمل مع الذكاء الاصطناعي.

## متطلبات التشغيل

| العنصر | المتطلب |
| --- | --- |
| نظام التشغيل | Android 8.0 أو أحدث |
| معمارية المعالج | ARM64 (`arm64-v8a`) |
| مساحة التخزين | يُنصح بتوفير نحو 1.5 غيغابايت لكل بيئة Linux |
| الشبكة | مطلوبة للإعداد الأولي وتثبيت الوكلاء والوصول إلى النماذج عبر الإنترنت |
| ربط التخزين المشترك | اختياري، يتطلب Android 11 أو أحدث |

يتضمن ملف APK المكوّنات الأساسية فقط. ينزّل Taseo بيئة Linux والأدوات اللازمة أثناء الإعداد.

## البناء من الشيفرة المصدرية

تحقّق من أنواع البيانات في الإضافة المضمّنة.

</div>

```bash
cd plugin
npm ci
npm run typecheck
```

<div dir="rtl">

أنشئ ملف APK لتصحيح الأخطاء.

</div>

```bash
cd ../android
./gradlew :app:assembleDebug
```

<div dir="rtl">

لإنشاء ملف APK أو AAB موقّع للنشر، اضبط إعدادات التوقيع بالرجوع إلى [keystore.properties.example](../android/keystore.properties.example) ثم نفّذ الأمر التالي في مجلد `android`.

</div>

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

<div dir="rtl">

تُجري GitHub Actions الفحوصات فقط على فرع `main`. يقتصر إنشاء ملفات APK وAAB الموقّعة على فرع `release`. لنشر إصدار على GitHub، ادفع تغييرات Android أو الإضافة أو بيئة التشغيل إلى هذا الفرع مع قيمة جديدة لـ `versionName`. إذا اقتصر التغيير على README، فلن يعمل أيّ من مساري العمل.

[CI](../.github/workflows/ci.yml) · [Release](../.github/workflows/release.yml)

## شكر وتقدير

يعتمد Taseo على جهود عدد كبير من المشاريع مفتوحة المصدر. نتوجّه بالشكر خصوصًا إلى المشاريع التالية والمساهمين فيها.

- [PRoot](https://github.com/termux/proot)
- [Paseo](https://github.com/getpaseo/paseo)
- [Termux](https://github.com/termux)
- [Node.js](https://github.com/nodejs/node)
- مجتمعات توزيعات Linux ووكلاء الذكاء الاصطناعي

شكرًا لكل من ساهم في جعل هذا المشروع ممكنًا.

## الترخيص

تخضع الشيفرة والوثائق الأصلية لمشروع Taseo لشروط [ترخيص MIT + NO CLAUDE (MITNC-1.0)](../LICENSE).

تحتفظ مكوّنات الجهات الخارجية بتراخيصها الأصلية. انظر [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

</div>
