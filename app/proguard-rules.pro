# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.paperlens.app.data.model.**$$serializer { *; }
-keep,includedescriptorclasses class com.paperlens.app.data.ai.**$$serializer { *; }
-keepclassmembers class com.paperlens.app.data.model.** {
    *** Companion;
}
-keepclassmembers class com.paperlens.app.data.ai.** {
    *** Companion;
}
-keepclasseswithmembers class com.paperlens.app.data.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.paperlens.app.data.ai.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# PdfBox-Android
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn org.bouncycastle.**
