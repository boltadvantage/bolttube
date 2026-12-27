# Open source app: keep names readable in crash reports
-dontobfuscate

# NewPipeExtractor runs YouTube's player JavaScript with Rhino, which relies on reflection
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-keep class com.google.protobuf.** { *; }
# The WebView of the link solver calls these by name
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**
-dontwarn org.jsoup.**
-dontwarn com.google.re2j.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
