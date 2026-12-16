# Sticker Studio Android

تطبيق Android Native باستخدام Kotlin وJetpack Compose وLottie Android. المشروع لا يعرض صفحة HTML داخل WebView.

## البناء على GitHub Actions

Workflow في `.github/workflows/android.yml` يجهّز JDK وGradle وAndroid SDK على خادم GitHub Actions ثم ينفذ `gradle assembleDebug`. لا يحتاج المستخدم إلى تثبيت Android SDK أو Gradle على هاتفه أو جهازه.

## الحالة الحالية

نسخة تطوير. تم نقل مجموعة كبيرة من وظائف المحرر الأصلي، لكن يلزم اختبار البناء والوظائف على ملفات Lottie فعلية. راجع `EDITOR_PARITY.md` لمعرفة ما تم نقله والنقاط التي لا تزال تحتاج اختبارًا أو استكمالًا.
