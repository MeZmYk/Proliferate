# Proliferate for Android. v1 ships with minify off (app/build.gradle.kts). These are the rules for when R8 is switched
# on (docs/ANDROID-PLAN.md 2): Forge and the bridge use reflection and enum lookups, so they are kept whole.
-dontobfuscate
-keep class forge.** { *; }
-keep class mtgar.** { *; }
-keep class app.proliferate.** { *; }
-keep class com.thoughtworks.xstream.** { *; }
-keep class com.google.gson.** { *; }
-keep class io.netty.** { *; }
-keep class org.tinylog.** { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn javax.sound.**
-dontwarn com.sun.net.httpserver.**
-dontwarn java.net.http.**
-dontwarn java.lang.management.**
-dontwarn forge.GuiDesktop
-dontwarn io.netty.**
-dontwarn org.slf4j.**
