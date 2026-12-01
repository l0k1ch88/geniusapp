# Release builds are not minified by default. If you enable R8, keep kotlinx.serialization metadata:
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class app.versecards.** { *** Companion; }
-keepclasseswithmembers class app.versecards.** { kotlinx.serialization.KSerializer serializer(...); }
