# BirMessenger release shrinking rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# SQLCipher native JNI bindings
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# Suppress optional BouncyCastle/javax warnings
-dontwarn org.bouncycastle.**
-dontwarn org.unifiedpush.**
