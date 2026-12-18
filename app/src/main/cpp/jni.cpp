// The Kotlin side of the recorder's file writer, crash repair and lossless trimming.
#include <jni.h>
#include <string>
#include "fmp4.h"
#include "include/ccore.h"

namespace {
std::string str(JNIEnv *e, jstring s) { const char *c = e->GetStringUTFChars(s, nullptr); std::string r(c ? c : ""); if (c) e->ReleaseStringUTFChars(s, c); return r; }
fmp4::Writer *W(jlong h) { return reinterpret_cast<fmp4::Writer *>(h); }
qc_movie *M(jlong h) { return reinterpret_cast<qc_movie *>(h); }
}

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_quantisheet_quanticast_core_Native_##name

FN(jlong, writerOpen)(JNIEnv *e, jclass, jstring path) {
    auto *w = new fmp4::Writer(); if (!w->open(str(e, path).c_str())) { delete w; return 0; } return reinterpret_cast<jlong>(w);
}
FN(jint, writerAddVideo)(JNIEnv *e, jclass, jlong h, jint width, jint height, jbyteArray csd) {
    jsize n = e->GetArrayLength(csd); std::vector<uint8_t> b((size_t)n); e->GetByteArrayRegion(csd, 0, n, reinterpret_cast<jbyte *>(b.data()));
    return W(h)->addVideo((uint32_t)width, (uint32_t)height, b.data(), b.size());
}
FN(jint, writerAddAudio)(JNIEnv *e, jclass, jlong h, jint rate, jint channels, jbyteArray asc, jint bitrate) {
    jsize n = e->GetArrayLength(asc); std::vector<uint8_t> b((size_t)n); e->GetByteArrayRegion(asc, 0, n, reinterpret_cast<jbyte *>(b.data()));
    return W(h)->addAudio((uint32_t)rate, (uint32_t)channels, b.data(), b.size(), (uint32_t)bitrate);
}
FN(jboolean, writerStart)(JNIEnv *, jclass, jlong h, jlong firstUs) { return W(h)->start(firstUs); }
FN(jboolean, writerSample)(JNIEnv *e, jclass, jlong h, jint track, jobject buf, jint offset, jint size, jlong us, jboolean key) {
    auto *p = static_cast<uint8_t *>(e->GetDirectBufferAddress(buf)); if (!p) return JNI_FALSE;
    return W(h)->sample(track, p + offset, (size_t)size, us, key);
}
FN(jboolean, writerSampleBytes)(JNIEnv *e, jclass, jlong h, jint track, jbyteArray data, jlong us, jboolean key) {
    jsize n = e->GetArrayLength(data); std::vector<uint8_t> b((size_t)n); e->GetByteArrayRegion(data, 0, n, reinterpret_cast<jbyte *>(b.data()));
    return W(h)->sample(track, b.data(), b.size(), us, key);
}
FN(jboolean, writerFinish)(JNIEnv *, jclass, jlong h) { auto *w = W(h); bool ok = w->finish(); delete w; return ok; }

FN(jint, finish)(JNIEnv *e, jclass, jstring path) { return qc_finish(str(e, path).c_str()); }
FN(jlong, movieOpen)(JNIEnv *e, jclass, jstring path) { return reinterpret_cast<jlong>(qc_open(str(e, path).c_str())); }
FN(jdouble, movieLength)(JNIEnv *, jclass, jlong h) { return qc_length(M(h)); }
FN(jdoubleArray, movieKeys)(JNIEnv *e, jclass, jlong h) {
    int n = qc_key_count(M(h)); jdoubleArray a = e->NewDoubleArray(n); std::vector<jdouble> v((size_t)n);
    for (int i = 0; i < n; i++) v[(size_t)i] = qc_key(M(h), i);
    e->SetDoubleArrayRegion(a, 0, n, v.data()); return a;
}
FN(jboolean, movieTrim)(JNIEnv *e, jclass, jlong h, jstring out, jdouble from, jdouble to) { return qc_trim(M(h), str(e, out).c_str(), from, to) == 1; }
FN(void, movieClose)(JNIEnv *, jclass, jlong h) { qc_close(M(h)); }
