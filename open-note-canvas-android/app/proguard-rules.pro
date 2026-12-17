# Keep kotlinx.serialization serializers for canvas models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.opennote.canvas.** {
    *** Companion;
}
-keepclasseswithmembers class com.opennote.canvas.** {
    kotlinx.serialization.KSerializer serializer(...);
}
