# DroidPilot release shrinking rules.
# Keep app model classes: Gson serializes them by reflection.
-keep class app.droidpilot.** { *; }

# Chaquopy: Python runtime and Java bridge.
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# PDFBox for Android uses reflection and resources.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**

# Jsoup keeps HTML parser classes.
-keep class org.jsoup.** { *; }

# Tesseract and local llama.cpp wrappers call native methods.
-keep class com.googlecode.tesseract.** { *; }
-keep class dev.ffmpegkit.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

-dontwarn org.jspecify.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.slf4j.**
