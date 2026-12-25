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

# Jakarta Mail / Angus Mail providers
-keep class com.sun.mail.** { *; }
-keep class org.eclipse.angus.** { *; }
-keep class jakarta.mail.** { *; }
-keep class jakarta.activation.** { *; }

-dontwarn org.pgpainless.**
-dontwarn org.jsoup.**
-dontwarn net.openid.appauth.**
-dontwarn jakarta.mail.**
-dontwarn jakarta.activation.**
-dontwarn org.eclipse.angus.**
-dontwarn org.graalvm.**
-dontwarn javax.security.sasl.**
-dontwarn org.slf4j.impl.StaticLoggerBinder

# Linphone SIP SDK & Concentus Opus & Fossify mmslib
-keep class org.linphone.** { *; }
-dontwarn org.linphone.**
-dontwarn io.github.jaredmdobson.concentus.**
-dontwarn com.klinker.**
-dontwarn com.android.mms.**
-dontwarn org.fossify.**
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**
-keep class org.whispersystems.libsignal.** { *; }
-keep class org.bouncycastle.cms.** { *; }
-keep class org.bouncycastle.cert.** { *; }
-keep class org.bouncycastle.operator.** { *; }
