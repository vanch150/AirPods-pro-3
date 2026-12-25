# Preserve Xposed hook entry point and native JNI bridge
-keep class me.kavishdevar.librepods.utils.KotlinModule { *; }
-keep class me.kavishdevar.librepods.utils.NativeBridge { *; }

# Preserve Kotlinx Serialization models for PixelPrefsRepository and Navigation3 routes
-keepattributes *Annotation*, InnerClasses
-keepclasseswithmembers class * {
    public static kotlinx.serialization.KSerializer serializer(...);
}
-keep class me.kavishdevar.librepods.pixel.** { *; }
-keep class me.kavishdevar.librepods.presentation.navigation.Screen** { *; }
