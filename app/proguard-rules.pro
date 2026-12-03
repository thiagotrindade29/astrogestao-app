# ProGuard / R8 rules for AstroGestão

# Room entities, DAOs & database
-keep class com.example.data.local.** { *; }

# Firestore POJOs & reflection mapping (must preserve no-arg constructors, fields, getters/setters)
-keepclassmembers class com.example.data.remote.** { *; }
-keep class com.example.data.remote.*Doc { *; }

# Keep WorkManager worker instantiated via reflection
-keep class com.example.notifications.WeeklyLowStockWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve @Keep annotations and Kotlin metadata for Firebase / Serialization / Reflection
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep,includedescriptorclasses class kotlin.Metadata { *; }

# Firebase & Google Play Services / Credential Manager
-keep class com.google.firebase.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**

# Keep OkHttp / Kotlin Coroutines / ML Kit cleanly
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.mlkit.**
