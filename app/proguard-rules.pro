# Keep the engine's record and header codecs readable in stack traces from the field.
-keepattributes SourceFile,LineNumberTable

# Release builds keep no informational log lines: logcat is readable over adb and ends up in bug
# reports, and a privacy tool should leave as little trail as possible. Warnings and errors stay
# (they carry no file names, see WipeController) so a failed job can still be diagnosed.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
