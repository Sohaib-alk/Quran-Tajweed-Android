# Quran Tajweed — القرآن الكريم بالتجويد الملون

> **100% Offline • FOSS (MIT) • Material 3 • 604 Madinah Mushaf Fonts • Arabic & English (RTL / LTR)**

- **Package ID:** `com.qurantajweed.app`
- **Version:** `2.0.0` (`versionCode: 2`)
- **Min SDK:** Android 8.0 (API 26) • **Target SDK:** Android 15 (API 35)
- **License:** [MIT](./LICENSE)
- **FOSS Store Metadata:** Full [Fastlane Metadata](./fastlane/metadata/android) & [`.fdroid.yml`](./.fdroid.yml) included for **Obtainium**, **Neo Store**, **Droid-ify**, **Orion**, **IzzyOnDroid**, and **F-Droid**.

---

## Screenshots / لقطات الشاشة

| القراءة بالتجويد الملون / Tajweed Reader | قائمة السور / Surahs Home | العلامات المرجعية / Bookmarks | الإعدادات / Settings |
| :---: | :---: | :---: | :---: |
| <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpeg" width="200" alt="Tajweed Reader" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpeg" width="200" alt="Surahs Home" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpeg" width="200" alt="Bookmarks" /> | <img src="./fastlane/metadata/android/en-US/images/phoneScreenshots/4.jpeg" width="200" alt="Settings" /> |

---

## العربية

تطبيق أندرويد مفتوح المصدر لقراءة القرآن الكريم برسم المصحف الشريف (خطوط مجمع الملك فهد للطباعة - 604 صفحة) مع تلوين أحكام التجويد السبعة بدقة عالية، ويعمل **بالكامل بدون إنترنت**.

### المميزات الرئيسية
- **أحكام التجويد الملونة (أو المصحف العادي):** تلوين الحروف وفق أحكام التجويد السبعة المعتمدة مع دليل تفاعلي للألوان، وإمكانية التبديل إلى المصحف العادي بلون موحد.
- **قراءة مستمرة وسلسة (120Hz):** عرض متواصل للآيات مع حفظ لحظي لموضع القراءة، وتوسيط تلقائي للآية عند تدوير الشاشة بين الطول والعرض.
- **4 سمات مريحة للعين:** أسود عميق (OLED)، داكن كحلي (Dark)، ورق دافئ (Sepia)، وأبيض نهاري (Light).
- **دعم كامل للغتين العربية والإنجليزية:** يتبع لغة الجهاز تلقائياً مع إمكانية التغيير اليدوي من الإعدادات ودعم كامل للاتجاهين (RTL / LTR).
- **أدوات قراءة متقدمة:** نزول تلقائي مع تحكم دقيق بالسرعة، تكبير وتصغير الخط، إشارات مرجعية، تذكير بسورة الكهف يوم الجمعة، وبحث سريع باسم السورة أو رقم الصفحة أو نص الآية (يدعم البحث مثل `2:255`).
- **إبقاء الشاشة مضاءة:** تبقى الشاشة مضاءة تلقائياً أثناء التلاوة.

### التحميل والتثبيت
يمكنك تحميل ملف التطبيق من صفحة [الإصدارات (**Releases**)](../../releases/latest) أو إضافته في متاجر التطبيقات مفتوحة المصدر (مثل Obtainium / Neo Store / Orion):
- الملف: **[Quran-Tajweed.apk](../../releases/latest/download/Quran-Tajweed.apk)** (الإصدار `2.0.0` • مضغوط ومحسن بـ R8)

### البناء من المصدر
يتطلب JDK 17 أو أحدث وAndroid SDK 35. بدون ملف `keystore.properties` ينتج البناء ملف APK غير موقّع.

```bash
cd android-app
./gradlew assembleRelease
```

---

## English

An open-source, **100% offline** Android application (**Quran Tajweed**) for reading the Noble Quran rendered with authentic Madinah Mushaf calligraphy (604 per-page King Fahad Complex fonts) and accurate **color-coded Tajweed** layers.

### Key Features
- **Color-Coded Tajweed & Standard Mode:** Highlights the 7 standard Tajweed rules with an interactive color guide, plus an option to switch to a monochrome standard Mushaf.
- **Fluid Continuous Reading:** Smooth 120fps vertical scrolling with automatic reading-position saving, instant resume banner, and focal-centered orientation lock when rotating between portrait and landscape.
- **4 Eye-Comfort Themes:** Pure OLED Black, Dark Slate, Warm Sepia Paper, and Daylight White.
- **Full Bilingual UI (Arabic & English):** Automatically adapts to your device's default language (RTL for Arabic, LTR for English) with manual language switching in Settings.
- **Smart Reader Tools:** Variable-speed auto-scroll, customizable font size, bookmarks, Friday Surah Al-Kahf reminder, quick Surah/Ayah jump modal, and fast search by Surah name (Arabic/English), page number, or verse key (e.g., `2:255`).
- **Always-On Screen:** Keeps the display awake automatically while reading.

### Download & Install
Download the APK directly from the **Releases** tab or add this repository URL to **Obtainium / Neo Store / Orion**:
- APK: **[Quran-Tajweed.apk](../../releases/latest/download/Quran-Tajweed.apk)** (`v2.0.0` • R8-shrunk release build)

### Build from Source
Requires JDK 17 or newer and Android SDK 35. Without a `keystore.properties` file the release APK is unsigned.

```bash
cd android-app
./gradlew assembleRelease
```

---

## License / الرخصة

The [MIT License](./LICENSE) covers the application source code. The Quran fonts (King Fahd Quran Printing Complex) and the Quran text and Tajweed data belong to their respective owners and remain subject to their terms.

رخصة [MIT](./LICENSE) تشمل الكود المصدري للتطبيق. أما خطوط المصحف (مجمع الملك فهد لطباعة المصحف الشريف) ونص القرآن وبيانات التجويد فحقوقها لأصحابها وتخضع لشروطهم.

---

## Support / الدعم

If you find this project helpful, you can support its development here:
- **Buy Me a Coffee:** https://buymeacoffee.com/ksa402
