/*
 * Ashes native I/O helper.
 *
 * Exposes exactly one call to Kotlin: posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED), so that
 * read-back verification sees what is on the medium rather than what is still in the page
 * cache. The descriptor is borrowed, never closed here. Returns 0 on success or the errno.
 */
#include <errno.h>
#include <fcntl.h>
#include <jni.h>

__attribute__((visibility("default")))
JNIEXPORT jint JNICALL
Java_com_norypt_ashes_platform_fs_NativeIo_fadviseDontNeed(JNIEnv *env, jclass clazz, jint fd) {
    (void) env;
    (void) clazz;
    if (fd < 0) return EBADF;
    /* posix_fadvise returns the error number directly instead of setting errno. */
    return posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED);
}
