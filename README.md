# فَهْرَس AI | Fahras AI v2.0

محرك بحث دلالي خارق ثنائي اللغة (**العربية ↔ الإنجليزية**) بالصوت والكتابة، مع مدير ملفات شامل، تحليل التخزين، كشف الملفات المكررة (`SHA-256`)، قفل بالبصمة (**WebAuthn / Face ID / Fingerprint**)، وربط رسمي مع **Google Photos Picker API**.

> **Ultra-fast bilingual (AR ↔ EN) semantic & voice file search, OCR text matching, IndexedDB local indexing, duplicate cleaner, WebAuthn biometric security lock, and Google Photos Picker integration — packaged as a zero-dependency installable PWA.**

---

## ✨ المزايا الرئيسية | Key Features

- **بحث دلالي متقاطع (عربي ↔ إنجليزي)**:
  - اكتب `تقرير طبي` فتجد فوراً ملفات `Medical Report`, `Lab Result`, `Blood Test`, `CBC`, `MRI`, `X-ray`, `Prescription`, `روشتة`, `تحليل دم` — والعكس صحيح!
  - يشمل قواميس متخصصة للطب، المالية (`فاتورة ↔ invoice / receipt / DEWA`)، القانونيات (`عقد ↔ contract / tenancy / passport / visa / Emirates ID`)، السفر، العمل، والوسائط.
  - يفهم التواريخ والأحجام الطبيعية بالعربية والإنجليزية: `صور البحر في دبي 2026`, `medical report 2026`, `فيديو أكبر من 50 ميجا`, `video larger than 50mb`, `last week`, `ديسمبر`.
- **تبديل فوري للواجهة (AR RTL / EN LTR)** + **وضع ليلي ونهاري**.
- **بحث صوتي ذكي (`Web Speech API`)** بالعربية والإنجليزية مع موجة صوتية حية (`Canvas`).
- **أمان متقدم بالبصمة (WebAuthn Biometrics)**:
  - تسجيل وفتح قفل **التطبيق** أو **الخزنة الآمنة** باستخدام **بصمة الإصبع أو Face ID**.
  - يعمل تلقائياً على روابط **HTTPS** (مثل **GitHub Pages** أو `localhost`) مع رمز **PIN** احتياطي (`1234` افتراضياً).
- **ربط رسمي مع صور Google (`Google Photos Picker API`)**:
  - منذ إيقاف واجهة القراءة الكاملة التلقائية لمكتبة صور Google في مارس 2025، يستخدم التطبيق واجهة **Google Photos Picker API** الرسمية والآمنة لاختيار صورك وفيديوهاتك وفهرستها مباشرة.
- **تخزين محلي كبير (`IndexedDB`) + عمل بدون إنترنت (PWA)**.
- **مدير ملفات متكامل**:
  - سحب وإفلات الملفات وفهرسة المجلدات الكاملة محلياً.
  - قراءة النصوص داخل الملفات النصية والكود (`TXT, MD, JSON, CSV, HTML, JS, XML...`).
  - **كاشف الملفات المكررة** بالبصمة الرقمية `SHA-256` مع تنظيف بنقرة واحدة.
  - **محلّل مساحة التخزين** بمخطط دائري SVG.
  - سلة محذوفات مع استعادة، مفضلة، عمليات بحث محفوظة، وتعديل الوسوم والأوصاف.

---

## 🚀 طريقة الاستخدام والتنزيل | Quick Start

1. **تشغيل مباشر من المتصفح (موصى به للبصمة وPWA)**: افتح رابط **GitHub Pages** للمستودع واضغط «تثبيت التطبيق / Add to Home Screen».
2. **تنزيل مباشر (ملف واحد)**: من صفحة **Releases** حمّل `fahras_ai.html` وافتحه مباشرة في أي متصفح (Chrome / Safari / Edge).
   - *ملاحظة*: تعمل البصمة (WebAuthn) وService Worker فقط عبر `https://` أو `http://localhost`.

## 📸 إعداد ربط صور Google (اختياري)

1. ادخل إلى [Google Cloud Console](https://console.cloud.google.com/) وأنشئ مشروعاً جديداً.
2. فعّل **Photos Picker API** (`photospicker.googleapis.com`).
3. أنشئ **OAuth 2.0 Client ID** (نوع: Web Application) وأضف رابط التطبيق (مثل `https://<username>.github.io`) ضمن **Authorized JavaScript origins**.
4. داخل تطبيق **فَهْرَس AI** اضغط على **«صور Google»** وألصق `Client ID` لتبدأ استيراد صورك وفيديوهاتك رسمياً وبأمان.

## 📱 ملاحظة حول الوصول الكامل لملفات الهاتف (Android APK)

هذا التطبيق يعمل كـ **PWA / Web App** ويستطيع فهرسة كل الملفات والمجلدات التي تختارها أو تسحبها إليه. للوصول التلقائي الصامت لجميع ملفات نظام أندرويد (بصلاحية `MANAGE_EXTERNAL_STORAGE`)، يمكن تغليف نفس الملفات داخل مشروع **Capacitor Android APK** بسهولة لاحقاً.

---

## 🛠️ License
MIT License — Built with **Fahras AI**.
