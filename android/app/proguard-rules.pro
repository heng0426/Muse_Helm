# Preserve readable stack traces for release crash diagnosis
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Optional TLS providers referenced by OkHttp (not bundled on Android)
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
