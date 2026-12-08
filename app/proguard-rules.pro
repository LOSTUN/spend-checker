# SQLCipher uses JNI
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# ONNX Runtime is called through JNI
-keep class ai.onnxruntime.** { *; }
