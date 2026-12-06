# The native helper is looked up by JNI name: keep the class and its native method intact.
-keep class com.norypt.ashes.platform.fs.NativeIo {
    native <methods>;
}
