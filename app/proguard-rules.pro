# --- RellyFi perf: reglas R8 (release) ---
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-dontwarn org.apache.commons.compress.**
-dontwarn javax.annotation.**
-keepattributes Signature, *Annotation*

# Proteccion RellyFi (evita cierres por reflexion o JNI en release)
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-keep class com.sdm.music.** { *; }
-keepclassmembers class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*


-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**


# Proteger descompresion nativa de youtubedl-common (Apache Commons Compress / XZ)
-keep class com.yausername.youtubedl_common.** { *; }
-dontwarn com.yausername.youtubedl_common.**
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-keep class org.tukaani.xz.** { *; }
-dontwarn org.tukaani.xz.**

