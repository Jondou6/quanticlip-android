#include "include/ccore.h"
#include "mp4fix.h"
struct qc_movie { FILE *f; mp4fix::Movie m; };
extern "C" {
int32_t qc_finish(const char *path) { FILE *f = fopen(path, "r+b"); if (!f) return 4; int r = mp4fix::finish(f); fclose(f); return r; }
qc_movie *qc_open(const char *path) { FILE *f = fopen(path, "rb"); if (!f) return nullptr; auto *q = new qc_movie{f, {}}; if (!mp4fix::openMovie(f, q->m)) { fclose(f); delete q; return nullptr; } return q; }
double qc_length(const qc_movie *q) { return q->m.length; }
int32_t qc_key_count(const qc_movie *q) { return (int32_t)q->m.keys.size(); }
double qc_key(const qc_movie *q, int32_t i) { return i >= 0 && (size_t)i < q->m.keys.size() ? q->m.keys[(size_t)i] : 0; }
int32_t qc_trim(qc_movie *q, const char *out, double a, double b) { FILE *o = fopen(out, "w+bx"); if (!o) return 0; bool ok = mp4fix::trim(q->f, o, q->m, a, b, [](double) { return true; }); ok = fclose(o) == 0 && ok; if (!ok) remove(out); return ok; }
void qc_close(qc_movie *q) { if (q) { fclose(q->f); delete q; } }
}
