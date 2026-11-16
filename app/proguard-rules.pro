# Type-safe navigation routes are @Serializable; keep their generated serializers.
-keepclassmembers @kotlinx.serialization.Serializable class com.magstrem.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.magstrem.**$$serializer { *; }

# --- smbj (SMB shares) ---
# Kerberos/SPNEGO (org.ietf.jgss) does not exist on Android; MagStrem authenticates with NTLM only.
-dontwarn org.ietf.jgss.**
# mbassador (smbj's event bus) optionally supports EL filter expressions; unused.
-dontwarn javax.el.**
# smbj decodes protocol flags via Class.getEnumConstants(); keep its enum constants.
-keepclassmembers enum com.hierynomus.** { *; }

# --- Release-only trimming (R8 full mode is AGP's default and is left on) ---
# Media3, Hilt, Room, WorkManager, Coil, OkHttp and kotlinx.serialization ship their own consumer keep rules;
# the app needs none beyond the serializers above (it has no Retrofit or Gson/Moshi reflection models).
# Verbose and debug logging is dropped from release builds: no work on hot paths, nothing in logcat.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
