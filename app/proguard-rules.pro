# BirMessenger release shrinking rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# SQLCipher native JNI bindings
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# JNA / UniFFI / Matrix Rust SDK
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keep class org.matrix.rustcomponents.** { *; }
-keep class uniffi.** { *; }

# LiveKit / WebRTC
-keep class io.livekit.** { *; }
-keep class livekit.** { *; }
-keep class org.webrtc.** { *; }

# Smack XMPP & OMEMO
-keep class org.jivesoftware.smack.** { *; }
-keep class org.jivesoftware.smackx.** { *; }

# Suppress optional / desktop-JDK transitive references
-dontwarn org.bouncycastle.**
-dontwarn org.unifiedpush.**
-dontwarn java.awt.**
-dontwarn javax.naming.**
-dontwarn javax.swing.**
-dontwarn javax.sip.**
-dontwarn org.jivesoftware.smack.**
-dontwarn org.whispersystems.**
-dontwarn livekit.**
-dontwarn io.livekit.**
-dontwarn org.webrtc.**
