/*
 * "apkoff": a read-only SQLite VFS for a database stored uncompressed inside another file, such as an APK asset.
 * Open it as "file:<apk>?vfs=apkoff&immutable=1&offset=<start>&size=<length>"; every read is moved by the offset.
 * Other files SQLite opens (temporary files) go to the default VFS.
 *
 * It is registered with the SQLite of androidx.sqlite:sqlite-bundled (libsqliteJni.so, which must be loaded
 * first), whose SQLite functions are looked up by name: that library exports them.
 */
#include <dlfcn.h>
#include <jni.h>
#include <string.h>
#include "sqlite_vfs.h"

typedef struct { sqlite3_file base; sqlite3_int64 off, size; sqlite3_file *real; } OffFile;

static sqlite3_vfs offVfs;
static sqlite3_vfs *orig;
static sqlite3_int64 (*uriInt64)(sqlite3_filename, const char *, sqlite3_int64);

static int offClose(sqlite3_file *f) {
  OffFile *p = (OffFile *)f;
  return p->real->pMethods ? p->real->pMethods->xClose(p->real) : SQLITE_OK;
}

static int offRead(sqlite3_file *f, void *buf, int amt, sqlite3_int64 ofst) {
  OffFile *p = (OffFile *)f;
  if (ofst + amt > p->size) {
    // As for a file that ends there: what is past the end reads as zeros.
    int n = ofst < p->size ? (int)(p->size - ofst) : 0;
    memset((char *)buf + n, 0, amt - n);
    if (n > 0) {
      int rc = p->real->pMethods->xRead(p->real, buf, n, ofst + p->off);
      if (rc != SQLITE_OK) return rc;
    }
    return SQLITE_IOERR_SHORT_READ;
  }
  return p->real->pMethods->xRead(p->real, buf, amt, ofst + p->off);
}

static int offWrite(sqlite3_file *f, const void *b, int amt, sqlite3_int64 ofst) { return SQLITE_READONLY; }
static int offTruncate(sqlite3_file *f, sqlite3_int64 size) { return SQLITE_READONLY; }
static int offSync(sqlite3_file *f, int flags) { return SQLITE_OK; }
static int offFileSize(sqlite3_file *f, sqlite3_int64 *size) { *size = ((OffFile *)f)->size; return SQLITE_OK; }
static int offLock(sqlite3_file *f, int level) { return SQLITE_OK; }
static int offCheckReservedLock(sqlite3_file *f, int *out) { *out = 0; return SQLITE_OK; }
static int offFileControl(sqlite3_file *f, int op, void *arg) { return SQLITE_NOTFOUND; }
static int offSectorSize(sqlite3_file *f) { return 4096; }
static int offDeviceCharacteristics(sqlite3_file *f) { return SQLITE_IOCAP_IMMUTABLE; }

static const sqlite3_io_methods offMethods = {
  1, offClose, offRead, offWrite, offTruncate, offSync, offFileSize, offLock, offLock, offCheckReservedLock,
  offFileControl, offSectorSize, offDeviceCharacteristics,
};

static int offOpen(sqlite3_vfs *vfs, sqlite3_filename name, sqlite3_file *f, int flags, int *outFlags) {
  if (!(flags & SQLITE_OPEN_MAIN_DB)) return orig->xOpen(orig, name, f, flags, outFlags);
  OffFile *p = (OffFile *)f;
  memset(p, 0, sizeof *p);
  p->real = (sqlite3_file *)&p[1];
  p->off = uriInt64(name, "offset", -1);
  p->size = uriInt64(name, "size", -1);
  if (p->off < 0 || p->size <= 0) return SQLITE_CANTOPEN;
  flags = (flags & ~(SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE)) | SQLITE_OPEN_READONLY;
  int rc = orig->xOpen(orig, name, p->real, flags, outFlags);
  if (rc == SQLITE_OK) p->base.pMethods = &offMethods;
  return rc;
}

/* Registers the VFS (once). Returns an error message, or null. */
JNIEXPORT jstring JNICALL Java_org_fischman_nomlog_ApkVfs_nativeRegister(JNIEnv *env, jclass cls) {
  if (orig) return NULL;
  void *lib = dlopen("libsqliteJni.so", RTLD_NOW | RTLD_NOLOAD);
  if (!lib) return (*env)->NewStringUTF(env, "libsqliteJni.so is not loaded");
  sqlite3_vfs *(*vfsFind)(const char *) = dlsym(lib, "sqlite3_vfs_find");
  int (*vfsRegister)(sqlite3_vfs *, int) = dlsym(lib, "sqlite3_vfs_register");
  uriInt64 = dlsym(lib, "sqlite3_uri_int64");
  if (!vfsFind || !vfsRegister || !uriInt64) return (*env)->NewStringUTF(env, "libsqliteJni.so does not export the SQLite VFS functions");
  sqlite3_vfs *def = vfsFind(NULL);
  if (!def) return (*env)->NewStringUTF(env, "SQLite has no default VFS");
  memcpy(&offVfs, def, sizeof offVfs);  // the version 1 part
  offVfs.iVersion = 1;
  offVfs.pNext = NULL;
  offVfs.zName = "apkoff";
  offVfs.szOsFile = (int)sizeof(OffFile) + def->szOsFile;
  offVfs.xOpen = offOpen;
  orig = def;
  if (vfsRegister(&offVfs, 0) != SQLITE_OK) { orig = NULL; return (*env)->NewStringUTF(env, "registering the VFS failed"); }
  return NULL;
}
