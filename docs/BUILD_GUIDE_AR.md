# دليل البناء والتشخيص

## المتطلبات

- JDK 17.
- Android SDK Platform 36 وAndroid Build Tools المناسبة.
- اتصال إنترنت في أول مزامنة لتنزيل Gradle واعتماديات AndroidX.
- مساحة حرة كافية داخل مجلد Gradle وAndroid SDK.

## بناء APK تجريبي

Linux / macOS / Termux:

```bash
chmod +x gradlew scripts/build-apk.sh
./scripts/build-apk.sh
```

أو مباشرة:

```bash
./gradlew --no-daemon clean assembleDebug
```

Windows:

```bat
scripts\build-apk.bat
```

المخرج المتوقع:

`app/build/outputs/apk/debug/app-debug.apk`

ملف `build-apk.log` يحتفظ بسجل Gradle عند نجاح أو فشل البناء. يظهر البرنامج علامة نجاح خضراء/ذهبية أو علامة فشل حمراء في الطرفية، ولا يعتبر الملف ناجحاً إلا إذا كان APK موجوداً وغير فارغ.

## بناء سحابي تلقائي

الملف `.github/workflows/android-apk.yml` يشغّل بناء Debug عند الدفع إلى `main` أو `master`، وعند Pull Request، ويمكن تشغيله يدوياً من تبويب Actions. عند النجاح يرفع APK كـ Artifact لمدة 14 يوماً. عند الفشل تظهر علامة ❌ في GitHub Actions وتعليق خطأ باللغة العربية، ويظل سجل البناء متاحاً لتحديد سبب الفشل.

## إصدار Release موقّع

من Android Studio اختر **Build > Generate Signed Bundle / APK**، ثم أنشئ مفتاحاً خاصاً بك واحفظ نسخة آمنة منه خارج المستودع. لا توجد كلمات مرور أو مفاتيح توقيع مضمّنة داخل هذه الحزمة.

## ملاحظة بيئة الإنشاء الحالية

لم يتوفر Android SDK أو Gradle محلياً في بيئة تجهيز الحزمة، وفشل الاتصال بتنزيل Gradle بسبب تعذر DNS. لذلك هذه ملفات مصدر ومشروع بناء، وليست APK تم تجميعه واختباره على جهاز حقيقي في هذه الجلسة.
