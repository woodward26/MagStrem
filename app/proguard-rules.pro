# Type-safe navigation routes are @Serializable; keep their generated serializers.
-keepclassmembers @kotlinx.serialization.Serializable class com.magstrem.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.magstrem.**$$serializer { *; }
