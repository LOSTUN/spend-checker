# SQLCipher uses JNI
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# ONNX Runtime is called through JNI
-keep class ai.onnxruntime.** { *; }

# Room: generated *_Impl classes are created by reflection
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }

# kotlinx.serialization (merchant dictionary, category phrases)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class * { @kotlinx.serialization.Serializable *; }
-keep,includedescriptorclasses class com.spendchecker.**$$serializer { *; }
-keepclassmembers class com.spendchecker.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Hilt / WorkManager workers are created by name
-keep class * extends androidx.work.ListenableWorker { <init>(...); }

# Strip verbose/debug logging from release
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
