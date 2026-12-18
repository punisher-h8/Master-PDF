# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# BouncyCastle (used for PDF digital signing, see PdfDigitalSignatureEngine) registers itself
# as a java.security.Provider and is then looked up by algorithm/provider NAME via
# Signature.getInstance("SHA256withRSA", "BC") — a string-keyed JCE lookup R8 can't trace
# statically, so without this the signing feature would fail at runtime in a release build
# while compiling and working fine in debug.
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Tesseract4Android's native (JNI) bridge binds C++ calls to these exact Java method
# signatures; the default native-method rule in proguard-android-optimize.txt already covers
# this, but keeping the package too is cheap insurance against a native crash that would
# otherwise only show up on a real device, not in a compile-only CI build.
-keep class com.googlecode.tesseract.android.** { *; }

# PdfBox-Android (ported from desktop PdfBox) references some desktop-only AWT/font classes
# defensively that don't exist on Android; silence the resulting "missing class" warnings
# instead of letting them fail the build.
-dontwarn com.tom_roush.**
