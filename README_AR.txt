NaghamBestHD — إصلاح شامل مبني على Build 81
================================================

القاعدة التي يستهدفها هذا الملف:
fd5432ab300e5acf828ed8efa10001172b596183
الفرع الذي كان عليه Build 81:
build78-performance

ماذا يصلح:
1) الفيديو: يحفظ صفحة الرجوع والمجلد الذي فُتح منه الفيديو، ويعيد المستخدم إلى المصدر نفسه.
2) الفيديو: ينقل فرز/تصفية قائمة الفيديو إلى Dispatchers.Default مع مهلة قصيرة للبحث حتى لا يحسبها خيط الواجهة.
3) الفيديو: يحد استخراج الصور المصغرة إلى عاملين متوازيين، ويرفع cache الصور إلى 10 MB، ويضيف contentType لقائمة الفيديو.
4) الفيديو: يقيّد عرض أزرار المشغل بعرض متساوٍ ويمنع تزاحم أسماء الأزرار العربية.
5) التقديم/الرجوع: يضبط Media3 على أقرب نقطة مزامنة (keyframe) لتقليل زمن البحث في الملفات المحلية. قد يقفز الموضع قليلاً إلى أقرب إطار مفتاح؛ لا يستطيع هذا وحده إصلاح ملف تالف أو وسيط تخزين بطيء.
6) الموسيقى: يحفظ قائمة التشغيل والصفحة المصدر، ويعيد زر الرجوع من المشغل إلى الملخصات أو المكتبة/المفضلة بدلاً من فرض العودة إلى المكتبة.
7) الموسيقى: يحفظ قائمة التشغيل الفعالة داخل ViewModel كي تستخدمها أزرار الإشعار والسماعة عند التالي/السابق.
8) الموسيقى: يحافظ على حالة تمرير الملخصات ويمنع قصّ أسماء الملفات الطويلة على سطر واحد.

تنبيه مهم:
- هذا Source Patch وليس APK.
- نجاح Build 81 السابق لا يثبت أن هذه التعديلات الجديدة قد بُنيت أو اختُبرت بعد.
- لا يمكن ضمان اختفاء كل التهنيج من دون اختبار APK على الهاتف وقراءة سجلات MAIN_THREAD_JANK/Media3 بعد التعديل.
- السكربت يرفض العمل إذا لم يكن HEAD هو commit المحدد أو إذا كانت الملفات الأربعة عليها تعديلات سابقة. لا تتجاوز هذا الفحص ولا تطبق السكربت على فرع آخر.
- لا يحذف السكربت ملفات صوت أو فيديو، ولا ينقل ملفات الوسائط.

خطوات Termux:
1) ضع ZIP في Download.
2) نفّذ:
   cd ~/NaghamBestHD
   git checkout fd5432ab300e5acf828ed8efa10001172b596183
   python - <<'PY'
   import zipfile
   p = "/sdcard/Download/NaghamBestHD_Build81_ComprehensiveRepair.zip"
   with zipfile.ZipFile(p) as z:
       z.extractall(".")
   print("تم استخراج الحزمة")
   PY
   python nagham_build81_comprehensive_repair.py

3) إذا ظهرت [OK] فقط، افحص:
   git diff --check
   git diff --stat
   git status --short

4) إذا كانت النتيجة نظيفة، أنشئ فرعاً وارفع:
   git switch -c build81-comprehensive-repair
   git add app/src/main/java/com/nagham/videoplayer/ui/VideoApp.kt app/src/main/java/com/nagham/videoplayer/playback/VideoPlaybackService.kt app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt app/src/main/java/com/naghambest/hd/NaghamViewModel.kt
   git commit -m "Build 81: repair navigation and reduce media UI stalls"
   git push -u origin build81-comprehensive-repair

5) راقب GitHub Actions. لا تثبّت APK إلا بعد نجاح Build APK وVerify APK exists وUpload debug APK.

إذا توقف السكربت عند [STOP]، لا تتجاوز الفحص. أرسل نص الخطأ كاملاً.
