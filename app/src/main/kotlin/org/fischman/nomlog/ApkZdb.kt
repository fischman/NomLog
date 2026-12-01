package org.fischman.nomlog

/** The SQLite VFS in jni/apkzdb.c, which reads a database stored as zstd chunks inside the APK. */
object ApkZdb {
    /** Registers it with the bundled SQLite. Returns an error message, or null. */
    fun register(): String? = try {
        // The driver's library first: apkzdb looks up its SQLite functions there.
        System.loadLibrary("sqliteJni")
        System.loadLibrary("apkzdb")
        nativeRegister()
    } catch (e: UnsatisfiedLinkError) {
        // Only where the app's native libraries cannot run, such as Robolectric.
        e.message ?: e.toString()
    }

    @JvmStatic
    private external fun nativeRegister(): String?
}
