# ProGuard / R8 rules for Maglev Engine
# JNI: Rust looks these classes and methods up by name.
-keep class com.maglev.engine.NativeCore { *; }
-keepclassmembers class * {
    native <methods>;
}
-keep class com.maglev.engine.MaglevEngineModule { *; }
-keep class com.maglev.engine.service.MaglevTorrentService { *; }
-keep class com.maglev.engine.storage.MaglevFileProvider { *; }

# yt-dlp Android wrapper and mapper models are used by its runtime/reflection paths.
# Preserve names, constructors, fields, and generic signatures for release builds.
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keepattributes Signature,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Apache Commons Compress is used while yt-dlp Android extracts its bundled runtime.
# Release R8 must not turn ZIP extra-field classes into abstract/interface-shaped types.
# The runtime only uses ZIP archive APIs. Keeping every Commons Compress class also
# retains optional Zstandard/Pack200 implementations whose optional dependencies
# (zstd-jni/ASM) are intentionally not packaged in this Android app.
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# Rhino's JSR-223 adapter is present in the upstream yt-dlp wrapper, but Android
# does not ship javax.script; Maglev invokes JS runtimes through explicit processes.
-dontwarn javax.script.**
