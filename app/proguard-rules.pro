# Luna Camera ProGuard / R8 Rules
-keep class com.lunacamera.app.** { *; }
-keepattributes SourceFile,LineNumberTable
-dontwarn androidx.exifinterface.**
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
