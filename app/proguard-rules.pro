# Tosho Drops: rules for the minified release build
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-keep class * extends androidx.work.ListenableWorker { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
