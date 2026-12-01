package org.fischman.nomlog

/** The SQLite VFS in jni/apkvfs.c, which reads a database stored uncompressed inside the APK. */
object ApkVfs {
    /** Registers it with the bundled SQLite. Returns an error message, or null. */
    fun register(): String? = try {
        // The driver's library first: apkvfs looks up its SQLite functions there.
        System.loadLibrary("sqliteJni")
        System.loadLibrary("apkvfs")
        nativeRegister()
    } catch (e: UnsatisfiedLinkError) {
        // Only where the app's native libraries cannot run, such as Robolectric.
        e.message ?: e.toString()
    }

    @JvmStatic
    private external fun nativeRegister(): String?
}
