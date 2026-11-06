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
