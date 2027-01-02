# BCam uses no reflection; R8's defaults plus the rules bundled with
# AndroidX/Compose are enough. Keep line numbers so crash stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The recognition runtime is called from, and looks things up by name in, native code.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# Preserve checked JNI names for the optional Rust implementation.
-keep class com.bcam.app.NativeApp { *; }
