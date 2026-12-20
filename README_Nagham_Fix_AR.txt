إصلاح نغم — تمرير المكتبة وحفظ موضع الاستماع
===============================================

المستودع:
https://github.com/z23611894-ui/NaghamBestHD

النسخة التي تمت مواءمة الإصلاح معها:
453075a5b6740ffd947467983eeaaa10001e27b0

الملفات التي يعدّلها:
1) PlaybackService.kt
   - حفظ موضع كل ملف في SharedPreferences كل ثانية.
   - إيقاف تحديث Room كل ثانية حتى لا تتجدد قائمة المكتبة أثناء السحب.
   - إبقاء تحديث Room عند الأحداث المهمة.
   - ضبط أمر السابق للانتقال إلى المقطع السابق بدلاً من تصفير الحالي.

2) NaghamViewModel.kt
   - بناء فهرس URI عند تغيّر قائمة Room.
   - عدم فحص كل الملفات من جديد كل ثانية لمطابقة المقطع الحالي.

3) NaghamScreens.kt
   - إضافة contentType لعناصر LazyColumn مع الإبقاء على مفاتيح URI والتصميم كما هو.

التشغيل:
- استنسخ المستودع باستخدام git clone وافتح مجلده الرئيسي الذي يحتوي settings.gradle.kts (لا تستخدم Download ZIP لأن السكربت يتحقق من commit الحالي).
- ضع ملف nagham_apply_smooth_resume_fix.py في المجلد الرئيسي.
- شغّل:
  python3 nagham_apply_smooth_resume_fix.py

البرنامج يرفض العمل على أي commit مختلف عن النسخة المحددة أعلاه، ويتحقق من جميع المقاطع قبل كتابة أي ملف.
بعد تطبيق التعديلات يحاول بناء:
  :app:assembleDebug

إذا نجح البناء ستجد APK في:
  app/build/outputs/apk/debug/app-debug.apk

لتشغيل بناء GitHub Actions بعد تطبيق التعديلات:
  git add app/src/main/java/com/naghambest/hd/playback/PlaybackService.kt app/src/main/java/com/naghambest/hd/NaghamViewModel.kt app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt
  git commit -m "Improve library scrolling and per-track playback resume"
  git push origin main

مهم:
لم يُرفع هذا الإصلاح إلى GitHub من هذه الجلسة لأن GitHub أعاد رفض صلاحية الكتابة (403).
لذلك لا يوجد APK جديد مبني من هذا الإصلاح حتى الآن. تحقق من نتيجة البناء بعد push.
