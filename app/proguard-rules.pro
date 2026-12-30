# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in $ANDROID_HOME/tools/proguard/proguard-android.txt

# Keep the accessibility service entry points referenced from the manifest.
-keep class com.modeline.assistivetouch.TouchAccessibilityService { *; }
-keep class com.modeline.assistivetouch.OverlayService { *; }
-keep class com.modeline.assistivetouch.MainActivity { *; }
