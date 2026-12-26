# أسماء الأنواع (enum) تُحفظ في قاعدة البيانات وملفات البيانات: لا تغيّرها
-keepclassmembers enum com.poultry.tracker.** { *; }
-keepnames enum com.poultry.tracker.** { *; }
# حتى تبقى رسائل الأخطاء مقروءة
-keepattributes SourceFile,LineNumberTable
