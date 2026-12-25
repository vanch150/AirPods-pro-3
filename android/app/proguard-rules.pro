# Preserve Xposed hook entry point and native JNI bridge
-keep class me.kavishdevar.librepods.utils.KotlinModule { *; }
-keep class me.kavishdevar.librepods.utils.NativeBridge { *; }

# Preserve Kotlinx Serialization models for Room CBOR converters, PixelPrefsRepository, and Navigation3 routes
-keepattributes *Annotation*, InnerClasses, Signature
-keepclasseswithmembers class * {
    public static kotlinx.serialization.KSerializer serializer(...);
}
-keep class me.kavishdevar.librepods.pixel.** { *; }
-keep class me.kavishdevar.librepods.data.app.** { *; }
-keep class me.kavishdevar.librepods.core.data.** { *; }
-keep class me.kavishdevar.librepods.core.devices.** { *; }
-keep class me.kavishdevar.librepods.core.bluetooth.MacAddress { *; }
-keep class me.kavishdevar.librepods.core.bluetooth.aacp.types.** { *; }
-keep class me.kavishdevar.librepods.presentation.navigation.Screen** { *; }
-keep class me.kavishdevar.librepods.presentation.navigation.DeviceScreen** { *; }

# Preserve full Protobuf reflection accessors (RTBuddy SensorDataWX, etc.)
-keep class me.kavishdevar.librepods.core.bluetooth.aacp.rtbuddy.proto.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessage { *; }
-keep class * extends com.google.protobuf.GeneratedMessage$Builder { *; }
