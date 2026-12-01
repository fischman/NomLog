/*
 * "apkzdb": a read-only SQLite VFS for a database stored as a zdb container (fooddb/build.py, write_zdb: zstd
 * chunks with a table of their offsets) inside another file, such as an APK asset stored uncompressed. Open it as
 * "file:<apk>?vfs=apkzdb&immutable=1&offset=<start>&size=<length>". Reads decompress the chunks they touch, which
 * stay in a small cache. Other files SQLite opens (temporary files) go to the default VFS.
 *
 * It is registered with the SQLite of androidx.sqlite:sqlite-bundled (libsqliteJni.so), and uses the zstd of
 * com.github.luben:zstd-jni (libzstd-jni-<version>.so). Both libraries must be loaded first; their functions are
 * looked up by name: they export them.
 */
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "sqlite_vfs.h"

/* Decompressed chunks kept: 64 of 64 KB is 4 MB. */
#define CACHE_SLOTS 64

static sqlite3_vfs zdbVfs;
static sqlite3_vfs *orig;
static sqlite3_int64 (*uriInt64)(sqlite3_filename, const char *, sqlite3_int64);

/* The zstd functions used (zstd.h). */
typedef struct ZSTD_DCtx_s ZSTD_DCtx;
static ZSTD_DCtx *(*zCreate)(void);
static size_t (*zFree)(ZSTD_DCtx *);
static size_t (*zDecompress)(ZSTD_DCtx *, void *, size_t, const void *, size_t);
static unsigned (*zIsError)(size_t);

typedef struct {
  int64_t index;  /* chunk number, -1 if empty */
  uint64_t used;  /* when it was last used */
  uint8_t *data;
} Slot;

typedef struct {
  sqlite3_file base;
  sqlite3_file *real;   /* the APK */
  sqlite3_int64 off;    /* where the container starts in it */
  uint32_t chunk;       /* bytes of the database per chunk */
  uint64_t size;        /* the database's size */
  uint32_t n;           /* chunks */
  uint64_t *offsets;    /* n + 1, from the start of the container */
  uint8_t *comp;        /* one compressed chunk */
  size_t compCap;
  ZSTD_DCtx *dctx;
  Slot slots[CACHE_SLOTS];
  uint64_t clock;
} ZFile;

static void release(ZFile *p) {
  for (int i = 0; i < CACHE_SLOTS; i++) {
    free(p->slots[i].data);
    p->slots[i].data = NULL;
  }
  free(p->offsets);
  free(p->comp);
  if (p->dctx) zFree(p->dctx);
  p->offsets = NULL;
  p->comp = NULL;
  p->dctx = NULL;
}

static int zClose(sqlite3_file *f) {
  ZFile *p = (ZFile *)f;
  release(p);
  return p->real->pMethods ? p->real->pMethods->xClose(p->real) : SQLITE_OK;
}

/* Bytes of the database in chunk i. */
static size_t chunkLen(ZFile *p, uint32_t i) {
  uint64_t start = (uint64_t)i * p->chunk;
  return p->size - start < p->chunk ? (size_t)(p->size - start) : p->chunk;
}

/* Chunk i, decompressed: from the cache, or into the least recently used slot. NULL if it cannot be read. */
static const uint8_t *getChunk(ZFile *p, uint32_t i) {
  Slot *victim = &p->slots[0];
  for (int s = 0; s < CACHE_SLOTS; s++) {
    Slot *t = &p->slots[s];
    if (t->index == i) {
      t->used = ++p->clock;
      return t->data;
    }
    if (t->used < victim->used) victim = t;
  }
  uint64_t a = p->offsets[i], b = p->offsets[i + 1];
  if (b <= a || b - a > p->compCap) return NULL;
  if (p->real->pMethods->xRead(p->real, p->comp, (int)(b - a), p->off + (sqlite3_int64)a) != SQLITE_OK) return NULL;
  victim->index = -1;
  size_t got = zDecompress(p->dctx, victim->data, p->chunk, p->comp, (size_t)(b - a));
  if (zIsError(got) || got != chunkLen(p, i)) return NULL;
  victim->index = i;
  victim->used = ++p->clock;
  return victim->data;
}

static int zRead(sqlite3_file *f, void *buf, int amt, sqlite3_int64 ofst) {
  ZFile *p = (ZFile *)f;
  uint8_t *out = buf;
  uint64_t pos = (uint64_t)ofst, left = (uint64_t)amt;
  while (left > 0 && pos < p->size) {
    uint32_t i = (uint32_t)(pos / p->chunk);
    size_t in = (size_t)(pos % p->chunk);
    const uint8_t *c = getChunk(p, i);
    if (!c) return SQLITE_IOERR_READ;
    size_t n = chunkLen(p, i) - in;
    if (n > left) n = (size_t)left;
    memcpy(out, c + in, n);
    out += n;
    pos += n;
    left -= n;
  }
  if (left > 0) {
    // As for a file that ends there: what is past the end reads as zeros.
    memset(out, 0, (size_t)left);
    return SQLITE_IOERR_SHORT_READ;
  }
  return SQLITE_OK;
}

static int zWrite(sqlite3_file *f, const void *b, int amt, sqlite3_int64 ofst) { return SQLITE_READONLY; }
static int zTruncate(sqlite3_file *f, sqlite3_int64 size) { return SQLITE_READONLY; }
static int zSync(sqlite3_file *f, int flags) { return SQLITE_OK; }
static int zFileSize(sqlite3_file *f, sqlite3_int64 *size) { *size = (sqlite3_int64)((ZFile *)f)->size; return SQLITE_OK; }
static int zLock(sqlite3_file *f, int level) { return SQLITE_OK; }
static int zCheckReservedLock(sqlite3_file *f, int *out) { *out = 0; return SQLITE_OK; }
static int zFileControl(sqlite3_file *f, int op, void *arg) { return SQLITE_NOTFOUND; }
static int zSectorSize(sqlite3_file *f) { return 4096; }
static int zDeviceCharacteristics(sqlite3_file *f) { return SQLITE_IOCAP_IMMUTABLE; }

static const sqlite3_io_methods zMethods = {
  1, zClose, zRead, zWrite, zTruncate, zSync, zFileSize, zLock, zLock, zCheckReservedLock,
  zFileControl, zSectorSize, zDeviceCharacteristics,
};

static uint32_t le32(const uint8_t *b) { return b[0] | b[1] << 8 | b[2] << 16 | (uint32_t)b[3] << 24; }
static uint64_t le64(const uint8_t *b) { return le32(b) | (uint64_t)le32(b + 4) << 32; }

/* Reads the container's header and offsets (length: its size) and sets up the cache. */
static int setUp(ZFile *p, sqlite3_int64 length) {
  uint8_t hdr[24];
  if (length < 24 || p->real->pMethods->xRead(p->real, hdr, 24, p->off) != SQLITE_OK || memcmp(hdr, "ZDB1", 4))
    return SQLITE_CORRUPT;
  p->chunk = le32(hdr + 4);
  p->size = le64(hdr + 8);
  p->n = le32(hdr + 16);
  if (p->chunk == 0 || p->chunk > (1 << 24) || p->n != (p->size + p->chunk - 1) / p->chunk ||
      24 + 8 * ((sqlite3_int64)p->n + 1) > length)
    return SQLITE_CORRUPT;
  size_t tableLen = 8 * ((size_t)p->n + 1);
  uint8_t *table = malloc(tableLen);
  p->offsets = malloc(tableLen);
  if (!table || !p->offsets) {
    free(table);
    return SQLITE_NOMEM;
  }
  int rc = p->real->pMethods->xRead(p->real, table, (int)tableLen, p->off + 24);
  for (uint32_t i = 0; rc == SQLITE_OK && i <= p->n; i++) p->offsets[i] = le64(table + 8 * (size_t)i);
  free(table);
  if (rc != SQLITE_OK) return SQLITE_IOERR_READ;
  if (p->offsets[0] != 24 + tableLen || p->offsets[p->n] > (uint64_t)length) return SQLITE_CORRUPT;
  for (uint32_t i = 0; i < p->n; i++) {
    if (p->offsets[i + 1] <= p->offsets[i]) return SQLITE_CORRUPT;
    if (p->offsets[i + 1] - p->offsets[i] > p->compCap) p->compCap = (size_t)(p->offsets[i + 1] - p->offsets[i]);
  }
  p->comp = malloc(p->compCap);
  p->dctx = zCreate();
  if (!p->comp || !p->dctx) return SQLITE_NOMEM;
  for (int s = 0; s < CACHE_SLOTS; s++) {
    p->slots[s].index = -1;
    p->slots[s].data = malloc(p->chunk);
    if (!p->slots[s].data) return SQLITE_NOMEM;
  }
  return SQLITE_OK;
}

static int zOpen(sqlite3_vfs *vfs, sqlite3_filename name, sqlite3_file *f, int flags, int *outFlags) {
  if (!(flags & SQLITE_OPEN_MAIN_DB)) return orig->xOpen(orig, name, f, flags, outFlags);
  ZFile *p = (ZFile *)f;
  memset(p, 0, sizeof *p);
  p->real = (sqlite3_file *)&p[1];
  p->off = uriInt64(name, "offset", -1);
  sqlite3_int64 length = uriInt64(name, "size", -1);
  if (p->off < 0 || length <= 0) return SQLITE_CANTOPEN;
  flags = (flags & ~(SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE)) | SQLITE_OPEN_READONLY;
  int rc = orig->xOpen(orig, name, p->real, flags, outFlags);
  if (rc != SQLITE_OK) return rc;
  rc = setUp(p, length);
  if (rc != SQLITE_OK) {
    release(p);
    p->real->pMethods->xClose(p->real);
    return rc;
  }
  p->base.pMethods = &zMethods;
  return SQLITE_OK;
}

/* Registers the VFS (once). zstdLib: the file name of zstd-jni's library. Returns an error message, or null. */
JNIEXPORT jstring JNICALL Java_org_fischman_nomlog_ApkVfs_nativeRegister(JNIEnv *env, jclass cls, jstring zstdLib) {
  if (orig) return NULL;
  void *lib = dlopen("libsqliteJni.so", RTLD_NOW | RTLD_NOLOAD);
  if (!lib) return (*env)->NewStringUTF(env, "libsqliteJni.so is not loaded");
  sqlite3_vfs *(*vfsFind)(const char *) = dlsym(lib, "sqlite3_vfs_find");
  int (*vfsRegister)(sqlite3_vfs *, int) = dlsym(lib, "sqlite3_vfs_register");
  uriInt64 = dlsym(lib, "sqlite3_uri_int64");
  if (!vfsFind || !vfsRegister || !uriInt64) return (*env)->NewStringUTF(env, "libsqliteJni.so does not export the SQLite VFS functions");
  const char *zname = (*env)->GetStringUTFChars(env, zstdLib, NULL);
  void *z = dlopen(zname, RTLD_NOW | RTLD_NOLOAD);
  (*env)->ReleaseStringUTFChars(env, zstdLib, zname);
  if (!z) return (*env)->NewStringUTF(env, "the zstd library is not loaded");
  zCreate = dlsym(z, "ZSTD_createDCtx");
  zFree = dlsym(z, "ZSTD_freeDCtx");
  zDecompress = dlsym(z, "ZSTD_decompressDCtx");
  zIsError = dlsym(z, "ZSTD_isError");
  if (!zCreate || !zFree || !zDecompress || !zIsError) return (*env)->NewStringUTF(env, "the zstd library does not export ZSTD_decompressDCtx and its kin");
  sqlite3_vfs *def = vfsFind(NULL);
  if (!def) return (*env)->NewStringUTF(env, "SQLite has no default VFS");
  memcpy(&zdbVfs, def, sizeof zdbVfs);  // the version 1 part
  zdbVfs.iVersion = 1;
  zdbVfs.pNext = NULL;
  zdbVfs.zName = "apkzdb";
  zdbVfs.szOsFile = (int)sizeof(ZFile) + def->szOsFile;
  zdbVfs.xOpen = zOpen;
  orig = def;
  if (vfsRegister(&zdbVfs, 0) != SQLITE_OK) { orig = NULL; return (*env)->NewStringUTF(env, "registering the VFS failed"); }
  return NULL;
}
