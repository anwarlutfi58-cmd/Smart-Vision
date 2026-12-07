# ML Kit
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# App classes (reflection safety)
-keep class com.pla.smartvision.** { *; }

# CameraX
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**