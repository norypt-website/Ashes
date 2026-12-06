cmake_minimum_required(VERSION 3.22.1)
project(ashes_io C)

# One function: posix_fadvise(POSIX_FADV_DONTNEED), which android.system.Os does not expose.
# Without it, verification could read freshly written pages back from RAM instead of from the
# flash. Nothing else lives here on purpose: the smaller the native surface, the less to audit.
add_library(ashes_io SHARED ashes_io.c)

target_compile_options(ashes_io PRIVATE
    -Wall -Wextra -Werror
    -O2
    -fstack-protector-strong
    -D_FORTIFY_SOURCE=2
    -fvisibility=hidden
    # No debug info and no build-machine paths in the library, in any build type: the helper is
    # small enough to debug by reading, and the output stays reproducible and private.
    -g0
    -ffile-prefix-map=${CMAKE_SOURCE_DIR}=.
    -ffile-prefix-map=${CMAKE_BINARY_DIR}=.
)

target_link_options(ashes_io PRIVATE
    -Wl,-z,relro
    -Wl,-z,now
    -Wl,-z,noexecstack
    -Wl,-z,max-page-size=16384
    -Wl,--build-id=sha1
    -Wl,--strip-all
)
