# Costco Price Watch R8 rules.
# Most libraries (Room, Hilt, WorkManager, ML Kit, kotlinx.serialization, OkHttp, Glance) ship
# their own consumer rules. The rules below cover app-specific reflection.

# JavaScript bridge methods (legacy fallback) must keep their names.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Type-safe navigation routes are serialized by name.
-keep @kotlinx.serialization.Serializable class com.revanthmukka.pricetrack.ui.** { *; }

# Room entities/projections are read by generated code; keep field names stable for schema export.
-keep class com.revanthmukka.pricetrack.data.db.** { *; }

# jsoup optional re2j dependency is not used.
-dontwarn com.google.re2j.**

# Keep line numbers for readable crash traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ML Kit discovers its components reflectively through no-arg constructors; R8 full mode would strip
# them (seen as "Could not instantiate ...Registrar" and OCR failing in release builds only).
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_common.** { *; }
