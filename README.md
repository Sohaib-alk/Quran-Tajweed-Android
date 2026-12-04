# Quran Tajweed — القرآن الكريم بالتجويد الملون

<a href="https://rookieenough.github.io/Orion-Data/app/?id=quran-tajweed-android"><img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png" alt="Get it on Orion Store" height="56"></a>

> **100% Offline • On-Device AI Voice Tracking (Tilawa v2 Full) • FOSS (MIT) • Material 3 • 604 Madinah Mushaf Fonts • Arabic & English (RTL / LTR)**

- **Package ID:** `com.qurantajweed.app`
- **Version:** `2.7.2`
- **Min SDK:** Android 8.0 (API 26) • **Target SDK:** Android 15 (API 35)
- **License:** [MIT](./LICENSE)
- **🌐 نسخة الويب (جرّب التطبيق مباشرة من المتصفح) / Live Web Version:** **[ksa402.github.io/Quran-Tajweed-Web](https://ksa402.github.io/Quran-Tajweed-Web/)** ([المستودع / Source Repo](https://github.com/ksa402/Quran-Tajweed-Web))
- **FOSS Store Metadata:** Full [Fastlane Metadata](./fastlane/metadata/android) & [`.fdroid.yml`](./.fdroid.yml) included for **Obtainium**, **Neo Store**, **Droid-ify**, **Orion**, **IzzyOnDroid**, and **F-Droid**.

---

## Screenshots / لقطات الشاشة

| القراءة بالتجويد الملون / Tajweed Reader | قائمة السور / Surahs Home | العلامات المرجعية / Bookmarks | الإعدادات / Settings |
| :---: | :---: | :---: | :---: |
| <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpeg" width="200" alt="Tajweed Reader" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpeg" width="200" alt="Surahs Home" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpeg" width="200" alt="Bookmarks" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/4.jpeg" width="200" alt="Settings" /> |

---

## العربية

تطبيق أندرويد مفتوح المصدر لقراءة القرآن الكريم برسم المصحف الشريف (خطوط مجمع الملك فهد للطباعة - 604 صفحة) مع تلوين أحكام التجويد السبعة بدقة عالية، وميزة **متابعة التلاوة والتمرير بالصوت عبر الذكاء الاصطناعي المحلي (Tilawa v2 الكامل)** — ويعمل **بالكامل بدون إنترنت**.

### المميزات الرئيسية
- **متابعة التلاوة والتمرير بالصوت (ذكاء اصطناعي محلي بدون إنترنت):**
  - مدمج بمحرك **[Tilawa v2](https://github.com/yazinsai/tilawa) بنسخته الكاملة** (`tilawa-v2-full-c16-l128-int8`) ويعمل محلياً بالكامل عبر `ONNX Runtime Android` دون إرسال أي صوت للإنترنت.
  - يُحمَّل النموذج (65 MB) **لمرة واحدة فقط** من الإعدادات (مع التحقق من بصمة SHA-256)، وبعدها يُفعّل التتبع بالصوت تلقائياً ويعمل بدون اتصال بالإنترنت نهائياً.
  - **تمرير تلقائي بناءً على صوتك فقط:** يتتبع قراءتك كلمة بكلمة مع تظليل خلفي زمردي للكلمة الحالية، وينزل المصحف بسلاسة مع تقدّم تلاوتك (لا يرتبط بسرعة زمنية ثابتة).
  - **تنبيهات أخطاء القراءة والتجاوز (اختيارية — مغلقة افتراضياً):** يمكنك تفعيلها من الإعدادات للتنبيه عند الخطأ في كلمة، أو تجاوز كلمة، أو إضافة كلمة، أو تجاوز آيات مع تظليل موضع التنبيه على المصحف.
- **أحكام التجويد الملونة (أو المصحف العادي):** تلوين الحروف وفق أحكام التجويد السبعة المعتمدة مع دليل تفاعلي للألوان، وإمكانية التبديل إلى المصحف العادي بلون موحد.
- **قراءة مستمرة وسلسة (120Hz):** عرض متواصل للآيات مع حفظ لحظي لموضع القراءة، وتوسيط تلقائي للآية عند تدوير الشاشة بين الطول والعرض.
- **4 سمات مريحة للعين:** أسود عميق (OLED)، داكن كحلي (Dark)، ورق دافئ (Sepia)، وأبيض نهاري (Light).
- **دعم كامل للغتين العربية والإنجليزية:** يتبع لغة الجهاز تلقائياً مع إمكانية التغيير اليدوي من الإعدادات ودعم كامل للاتجاهين (RTL / LTR).
- **أدوات قراءة متقدمة:** نزول تلقائي بالسرعة أو بالصوت، تكبير وتصغير الخط، إشارات مرجعية، تذكير بسورة الكهف يوم الجمعة، وبحث سريع باسم السورة أو رقم الصفحة أو نص الآية (يدعم البحث مثل `2:255`).
- **إبقاء الشاشة مضاءة:** تبقى الشاشة مضاءة تلقائياً أثناء التلاوة.

### التحميل والتثبيت / تجربة نسخة الويب
- **تجربة التطبيق مباشرة عبر المتصفح (نسخة الويب الكاملة):** يمكنك استخدام وتجربة التطبيق بكامل مميزاته (بما فيها التتبع بالصوت عبر الذكاء الاصطناعي المحلي) مباشرة على موقع الويب: **[https://ksa402.github.io/Quran-Tajweed-Web/](https://ksa402.github.io/Quran-Tajweed-Web/)** (الكود المصدري: **[Quran-Tajweed-Web](https://github.com/ksa402/Quran-Tajweed-Web)**).
- يمكنك تحميل ملف تطبيق الأندرويد من صفحة [الإصدارات (**Releases**)](../../releases/latest) أو إضافته في متاجر التطبيقات مفتوحة المصدر (مثل Obtainium / Neo Store / Orion):
- آخر إصدار: **[صفحة الإصدارات (Releases)](../../releases/latest)** (`v2.7.2` • مضغوط ومحسن بـ R8)

### البناء من المصدر
يتطلب JDK 17 أو أحدث وAndroid SDK 35.

```bash
cd android-app
./gradlew assembleRelease
```

---

## English

An open-source, **100% offline** Android application (**Quran Tajweed**) for reading the Noble Quran rendered with authentic Madinah Mushaf calligraphy (604 per-page King Fahad Complex fonts), accurate **color-coded Tajweed** layers, and **on-device AI voice recitation tracking** powered by **Tilawa v2 Full**.

### Key Features
- **On-Device AI Voice Recitation Tracking (100% Offline):**
  - Powered by the full **[Tilawa v2](https://github.com/yazinsai/tilawa)** streaming engine (`tilawa-v2-full-c16-l128-int8`) running natively via `ONNX Runtime Android` — audio never leaves your device.
  - One-time download of the 65 MB local model in Settings (SHA-256 verified); once downloaded, voice tracking activates automatically and works **100% offline**.
  - **Voice-Driven Auto-Scroll:** Follows your recitation word-by-word with a clean emerald word highlight and scrolls the Mushaf smoothly at your exact reading pace (not a fixed timer).
  - **Optional Mistake & Skip Alerts (OFF by default):** Toggle in Settings to highlight wrong words, omitted words, added words, and skipped passages with a non-intrusive live alert banner.
- **Color-Coded Tajweed & Standard Mode:** Highlights the 7 standard Tajweed rules with an interactive color guide, plus an option to switch to a monochrome standard Mushaf.
- **Fluid Continuous Reading:** Smooth 120fps vertical scrolling with automatic reading-position saving, instant resume banner, and focal-centered orientation lock when rotating between portrait and landscape.
- **4 Eye-Comfort Themes:** Pure OLED Black, Dark Slate, Warm Sepia Paper, and Daylight White.
- **Full Bilingual UI (Arabic & English):** Automatically adapts to your device's default language (RTL for Arabic, LTR for English) with manual language switching in Settings.
- **Smart Reader Tools:** Voice-driven or variable-speed auto-scroll, customizable font size, bookmarks, Friday Surah Al-Kahf reminder, quick Surah/Ayah jump modal, and fast search by Surah name (Arabic/English), page number, or verse key (e.g., `2:255`).
- **Always-On Screen:** Keeps the display awake automatically while reading.

### Download & Install / Try the Web Version
- **Try directly in your browser (Full Web Edition):** You can try and use the full web version (including on-device AI voice recitation tracking) right here: **[https://ksa402.github.io/Quran-Tajweed-Web/](https://ksa402.github.io/Quran-Tajweed-Web/)** (Source repo: **[Quran-Tajweed-Web](https://github.com/ksa402/Quran-Tajweed-Web)**).
- Download the Android APK directly from the **[Releases](../../releases/latest)** tab or add this repository URL to **Obtainium / Neo Store / Orion**:
- Latest APK: **[Releases](../../releases/latest)** (`v2.7.2` • R8-shrunk release build)

### Build from Source
Requires JDK 17 or newer and Android SDK 35.

```bash
cd android-app
./gradlew assembleRelease
```

---

## License & Credits / الرخصة والحقوق

- The [MIT License](./LICENSE) covers the application source code.
- The Quran fonts (King Fahd Quran Printing Complex) and the Quran text and Tajweed data belong to their respective owners and remain subject to their terms.
- On-device voice recitation tracking uses **[Tilawa](https://github.com/yazinsai/tilawa)** (MIT License) and **ONNX Runtime Android** (MIT License).

رخصة [MIT](./LICENSE) تشمل الكود المصدري للتطبيق. خطوط المصحف (مجمع الملك فهد لطباعة المصحف الشريف) ونص القرآن وبيانات التجويد حقوقها لأصحابها وتخضع لشروطهم. كما يعتمد التتبع الصوتي المحلي على مشروع **[Tilawa](https://github.com/yazinsai/tilawa)** (رخصة MIT) و**ONNX Runtime Android**.

---

## Support / الدعم

If you find this project helpful, you can support its development here:
- **Buy Me a Coffee:** https://buymeacoffee.com/ksa402

## ☁️ المزامنة السحابية بحساب جوجل / Cloud sync with Google

سجّل الدخول من **الإعدادات ← الحساب والمزامنة السحابية** لمزامنة آخر قراءة والعلامات المرجعية وسجل القراءة تلقائيًا بين الجوال و[نسخة الويب](https://ksa402.github.io/Quran-Tajweed-Web/). اختيارية، ولا تُرسَل إلا هذه البيانات (XML) إلى حسابك.

Sign in from **Settings → Account & Cloud Sync** to keep your last reading position, bookmarks and reading history in sync with the [web version](https://ksa402.github.io/Quran-Tajweed-Web/). It is optional and sends only that XML to your own account (Firebase Auth + Cloud Firestore, free plan, no analytics). Rules and setup live in the web repo (`firestore.rules`).

## 🕘 سجل القراءة / Reading History

أيقونة الساعة بجانب الإعدادات تفتح **سجل القراءة**: يُسجَّل تلقائيًا (دون أي تدخل) اسم السورة ونطاق الآيات التي قرأتها وتاريخ ووقت كل جلسة، وتُسجَّل كل سورة تنتقل إليها كجلسة مستقلة. مستقل عن العلامات المرجعية وعن «آخر موضع». يُحفظ ضمن ملف XML ويتزامن مع السحابة، ويُستعاد بعد إعادة التثبيت.

The clock icon next to Settings opens the **Reading History**: the surah, the verse range and the date and time of every reading session are recorded automatically; each surah you jump to is its own session. It is independent of bookmarks and of the "last position" marker, is stored in the XML backup, syncs to the cloud, and is restored after a reinstall.

## 🧠 نموذج التتبع الصوتي والترخيص / Voice model & license

التطبيق والموقع يحمّلان نموذج **Tilawa v2** من نسخة منشورة في مستودعنا أولًا ([Release: model-v2-1](https://github.com/ksa402/Quran-Tajweed-Android/releases/tag/model-v2-1))، وإذا تعذّرت يرجعان إلى خادم tilawa.dev، مع التحقق من البصمة (SHA-256) دائمًا.
The app and the website download the **Tilawa v2** model from a mirror release of this project first ([Release: model-v2-1](https://github.com/ksa402/Quran-Tajweed-Android/releases/tag/model-v2-1)) and fall back to tilawa.dev, always checking the SHA-256.

- النموذج من مشروع [Tilawa](https://github.com/yazinsai/tilawa) (yazinsai). الأوزان بترخيص **CC BY 4.0** والكود MIT. النسخة غير معدّلة، والإشارة للمصدر وبياناته في `NOTICE-MODEL.txt` ضمن الإصدار.
- The model is by the [Tilawa](https://github.com/yazinsai/tilawa) project (yazinsai): weights under **CC BY 4.0**, code MIT. The copy is unmodified; attribution and data credits are in `NOTICE-MODEL.txt` in the release.
