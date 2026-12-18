// The crash repair and trimming shared with the Windows version.
#ifndef QC_CCORE_H
#define QC_CCORE_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
// 0 = made into an ordinary MP4, 1 = already one, 2 = nothing recorded yet, 3 = not understood (left alone), 4 = disk error
int32_t qc_finish(const char *path);
typedef struct qc_movie qc_movie;
qc_movie *qc_open(const char *path); // NULL if it can't be trimmed
double qc_length(const qc_movie *m);
int32_t qc_key_count(const qc_movie *m);
double qc_key(const qc_movie *m, int32_t i); // moments a cut can begin
int32_t qc_trim(qc_movie *m, const char *out, double from, double to); // 1 = saved; never replaces a file
void qc_close(qc_movie *m);
#ifdef __cplusplus
}
#endif
#endif
