package org.fischman.nomlog

/** The SQLite VFS in jni/apkvfs.c, which reads a database stored as zstd chunks inside the APK. */
object ApkVfs {
    /** Registers it with the bundled SQLite. Returns an error message, or null. */
    fun register(): String? = try {
        // The driver's library and zstd-jni's first: apkvfs looks up their SQLite and zstd functions there.
        System.loadLibrary("sqliteJni")
        System.loadLibrary(BuildConfig.ZSTD_LIB)
        System.loadLibrary("apkvfs")
        nativeRegister("lib${BuildConfig.ZSTD_LIB}.so")
    } catch (e: UnsatisfiedLinkError) {
        // Only where the app's native libraries cannot run, such as Robolectric.
        e.message ?: e.toString()
    }

    @JvmStatic
    private external fun nativeRegister(zstdLib: String): String?
}
