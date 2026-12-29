# Preserve Xposed hook entry point and native JNI bridge
-keep class me.kavishdevar.librepods.utils.KotlinModule { *; }
-keep class me.kavishdevar.librepods.utils.NativeBridge { *; }

# Preserve Kotlinx Serialization models for Room CBOR converters, PixelPrefsRepository, and Navigation3 routes
-keepattributes *Annotation*, InnerClasses, Signature
-keepclasseswithmembers class * {
    public static kotlinx.serialization.KSerializer serializer(...);
}
-keep class me.kavishdevar.librepods.pixel.PixelConfig { *; }
-keep class me.kavishdevar.librepods.pixel.SavedAirPodsLocation { *; }
-keep class me.kavishdevar.librepods.pixel.AppListeningRule { *; }
-keep class me.kavishdevar.librepods.pixel.CachedCaseBattery { *; }
-keep class me.kavishdevar.librepods.data.app.** { *; }
-keep class me.kavishdevar.librepods.core.data.** { *; }
-keep class me.kavishdevar.librepods.core.devices.AppleMetadata { *; }
-keep class me.kavishdevar.librepods.core.devices.AppleSettings { *; }
-keep class me.kavishdevar.librepods.core.devices.AirPodsModel { *; }
-keep class me.kavishdevar.librepods.core.devices.Battery { *; }
-keep class me.kavishdevar.librepods.core.devices.BatteryComponent { *; }
-keep class me.kavishdevar.librepods.core.devices.BatteryStatus { *; }
-keep class me.kavishdevar.librepods.core.devices.BatterySource { *; }
-keep class me.kavishdevar.librepods.core.bluetooth.MacAddress { *; }
-keep class me.kavishdevar.librepods.core.bluetooth.aacp.types.** { *; }
-keep class me.kavishdevar.librepods.presentation.navigation.Screen** { *; }
-keep class me.kavishdevar.librepods.presentation.navigation.DeviceScreen** { *; }

# Preserve full Protobuf reflection accessors (RTBuddy SensorDataWX, etc.)
-keep class me.kavishdevar.librepods.core.bluetooth.aacp.rtbuddy.proto.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessage { *; }
-keep class * extends com.google.protobuf.GeneratedMessage$Builder { *; }

# Strip verbose/debug logging calls and their String allocations in Release builds (keep Log.i/w/e)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Started by name from adb, see BluetoothPageInstaller
-keep class me.kavishdevar.librepods.services.bluetooth.BluetoothPageInstaller { public static void main(java.lang.String[]); }
-keep class me.kavishdevar.librepods.services.bluetooth.HelperStarter { <init>(); }
