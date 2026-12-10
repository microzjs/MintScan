# MintScan ProGuard / R8 Rules
-keep class org.opencv.** { *; }
-keep class ai.onnxruntime.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn org.apache.commons.logging.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
