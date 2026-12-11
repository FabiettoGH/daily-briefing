# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.dailybriefing.app.data.model.**$$serializer { *; }
-keepclassmembers class com.dailybriefing.app.data.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.dailybriefing.app.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
