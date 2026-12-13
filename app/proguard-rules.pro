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

-keepattributes SourceFile, LineNumberTable
-keep public class * extends java.lang.Exception
-keep class retrofit2.** { *; }

-keep class **.reflect.TypeToken { *; }
-keep class * extends **.reflect.TypeToken
# Piterfy: indeks odcinków podcastów zapisywany Gsonem (PiterfyPodcastLibrary.RawIndex).
# Bez sygnatur generycznych R8 wycina typ Map<String, ShowIndex> i Gson czyta wartości jako
# LinkedTreeMap, co kończy się ClassCastException przy wejściu w zakładkę Podcasty (release).
-keepattributes Signature
-keep class com.eddyizm.tempus.util.PiterfyPodcastLibrary$RawIndex { *; }
-keep class com.eddyizm.tempus.util.PiterfyPodcastLibrary$ShowIndex { *; }
-keep class com.eddyizm.tempus.util.PiterfyPodcastLibrary$Stub { *; }
