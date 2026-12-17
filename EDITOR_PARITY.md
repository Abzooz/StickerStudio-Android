# مطابقة واجهة Sticker Studio الأصلية

تم تضمين صفحة `index1.html` الأصلية داخل التطبيق تحت `app/src/main/assets/index.html`. واجهة المعرض والعارض والمحرر والإعدادات تأتي من HTML/CSS/JavaScript الأصلي، وليس من واجهة Compose بديلة.

## جسر Android
- `pickFolder`: اختيار مجلد الملصقات وإرجاع ملفات JSON الموجودة داخله وفي المجلدات الفرعية.
- `listTree`: إعادة فهرسة مجلد محفوظ.
- `readText` و`writeText`: قراءة ملف JSON وحفظه.
- `pickSaveFolder`, `writeToFolder`, `writeToFolderPicker`: إعداد مجلد الحفظ وإنشاء نسخة معدلة.
- `copyToFolder`, `deleteFiles`, `shareFiles`, `shareTextFile`: النسخ والحذف والمشاركة.
- منتقي صور Android يدعم استبدال الصور من داخل المحرر.

## ما لم يُدّعَ اكتماله بعد
- يلزم اختبار واجهة الصفحة كاملة على Android 10، خصوصًا معاينات Lottie والصور الخارجية.
- يلزم اختبار كل عمليات المجلدات والحفظ والمشاركة عمليًا.
- نجاح بناء APK وحده لا يعني أن كل الوظائف اجتازت اختبار الجهاز.
