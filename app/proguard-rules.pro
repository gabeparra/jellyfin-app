# kotlinx.serialization: keep generated serializers for navigation keys and stored session data.
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# The Jellyfin FFmpeg decoder and libass are reached from native code.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keep class io.github.peerless2012.ass.** { *; }
-dontwarn org.slf4j.**
