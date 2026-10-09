# Luma R8 rules. Prefer library-shipped consumer rules; add here only what a release build proves
# is missing, with a comment saying why.

# Navigation 3 back stack is saved via kotlinx.serialization. Keep route class names and their
# generated serializers stable. Verify with a release build and remove if the libraries' own
# consumer rules turn out to cover it.
-keepnames class * implements androidx.navigation3.runtime.NavKey
-keepclassmembers class * implements androidx.navigation3.runtime.NavKey {
    public static ** Companion;
    public static ** INSTANCE;
    *** serializer(...);
}

# Strip verbose/debug logging from release.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
