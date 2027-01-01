// The library: everything saved in the folder, newest first. Lengths and pictures are read on a second thread.
#pragma once
#include <vpx/vp8dx.h>
#include <vpx/vpx_decoder.h>
#include "codec.h"
#include "guide.h"
#include "mp4fix.h"
struct Entry { string path; i64 when = 0, size = 0; double len = -1; int marks = 0; Img im; bool read = false; };
struct Library {
    enum Kind { VIDEOS, GUIDES, SHOTS }; struct Work { std::mutex m; std::vector<Entry> todo, ready; std::atomic<bool> stop{false}; }; std::vector<Entry> v; std::shared_ptr<Work> work; int kind = -1; string from;
    static const char *ext(int k) { static const char *e[] = {".mp4", ".qguide", ".png"}; return e[k]; }
    static string name(const string &p) { string n = leaf(p); return n.substr(0, n.rfind('.')); }
    static Img small(const Bmp &b) { float z = min(1.f, 200.f / (float)max(b.w, b.h)); return shrunk(b, (int)((float)b.w * z), (int)((float)b.h * z)); }
    static Img still(int W, int H, uint8_t *const y[3], int ys, int cs) { // BT.709 to a small picture
        Bmp full(W, H); for (int j = 0; j < H; j++) { uint32_t *r = full.row(j); const uint8_t *a = y[0] + j * ys, *u = y[1] + j / 2 * cs, *w = y[2] + j / 2 * cs; for (int i = 0; i < W; i++) { float Y = 1.164f * (float)(a[i] - 16), U = (float)u[i / 2] - 128, V = (float)w[i / 2] - 128; auto c = [](float x) { return (uint32_t)max(0.f, min(255.f, x)); }; r[i] = 0xFF000000 | c(Y + 1.793f * V) << 16 | c(Y - .213f * U - .533f * V) << 8 | c(Y + 2.112f * U); } } cairo_surface_mark_dirty(full.s); return small(full);
    }
    static Img frame(FILE *f, const mp4fix::Movie &m) { // the first picture of our own recordings
        if (m.video < 0) return nullptr; auto &t = m.tr[(size_t)m.video]; if (t.size.empty() || t.size[0] > 40u << 20) return nullptr; std::vector<uint8_t> d(t.size[0]); fseeko(f, (off_t)t.off[0], SEEK_SET); if (fread(d.data(), 1, d.size(), f) != d.size()) return nullptr; Img o; const uint8_t vp[] = {'v', 'p', 'c', 'C'}, tag[] = {'a', 'v', 'c', 'C'}, sc[] = {0, 0, 0, 1};
        if (std::search(m.moov.begin(), m.moov.end(), vp, vp + 4) != m.moov.end()) { vpx_codec_ctx_t c = {}; if (vpx_codec_dec_init(&c, vpx_codec_vp9_dx(), 0, 0)) return nullptr; vpx_codec_iter_t it = 0; if (!vpx_codec_decode(&c, d.data(), (unsigned)d.size(), 0, 0)) if (auto *q = vpx_codec_get_frame(&c, &it)) if (q->fmt == VPX_IMG_FMT_I420) o = still((int)q->d_w, (int)q->d_h, q->planes, q->stride[0], q->stride[1]); vpx_codec_destroy(&c); return o; }
        auto it = std::search(m.moov.begin(), m.moov.end(), tag, tag + 4); if (m.moov.end() - it < 16 || !cisco.load()) return nullptr;
        const uint8_t *p = &*it + 4, *e = m.moov.data() + m.moov.size(); if ((p[4] & 3) != 3) return nullptr; int n = p[5] & 31; p += 6; std::vector<uint8_t> es; for (int k = 0; k < 2; k++) { for (int i = 0; i < n && p + 2 <= e; i++) { size_t z = (size_t)p[0] << 8 | p[1]; p += 2; if (p + z > e) return nullptr; es.insert(es.end(), sc, sc + 4); es.insert(es.end(), p, p + z); p += z; } if (p < e) n = *p++; }
        for (size_t i = 0; i + 4 <= d.size();) { size_t z = mp4fix::r32(&d[i]); i += 4; if (z > d.size() - i) return nullptr; es.insert(es.end(), sc, sc + 4); es.insert(es.end(), d.begin() + (long)i, d.begin() + (long)(i + z)); i += z; }
        ISVCDecoder *dec = nullptr; if (cisco.newDec(&dec) || !dec) return nullptr; SDecodingParam q = {}; q.sVideoProperty.eVideoBsType = VIDEO_BITSTREAM_AVC; q.eEcActiveIdc = ERROR_CON_DISABLE; int lv = WELS_LOG_QUIET; dec->SetOption(DECODER_OPTION_TRACE_LEVEL, &lv);
        if (!dec->Initialize(&q)) { uint8_t *y[3] = {}; SBufferInfo b = {}; dec->DecodeFrameNoDelay(es.data(), (int)es.size(), y, &b); if (b.iBufferStatus != 1) dec->FlushFrame(y, &b); if (b.iBufferStatus == 1 && y[0]) { auto &s = b.UsrData.sSystemBuffer; o = still(s.iWidth, s.iHeight, y, s.iStride[0], s.iStride[1]); } dec->Uninitialize(); }
        cisco.endDec(dec); return o;
    }
    static void fill(Entry &e, int kind) {
        if (kind == SHOTS) { if (Img b = loadPng(e.path)) e.im = small(*b); } else if (kind == GUIDES) { string d, t; std::vector<Step> s; if (readAll(e.path, d) && unpackGuide(d, t, s, 1) && !s.empty()) if (Img b = fromPng(s[0].png)) e.im = small(*b); }
        else if (FILE *f = fopen(e.path.c_str(), "rb")) { mp4fix::Movie m; if (mp4fix::openMovie(f, m)) { e.len = m.length; for (auto &c : mp4fix::chapters(m.top)) e.marks += c.name != "Start"; e.im = frame(f, m); } fclose(f); } e.read = true;
    }
    void load(int k, const string &folder, const string &skip, std::function<void()> tell) {
        stop(); std::vector<Entry> n; string x = ext(k); if (DIR *d = opendir(folder.c_str())) { while (dirent *q = readdir(d)) { Entry e; string f = q->d_name; if (f.size() <= x.size() || f[0] == '.' || g_ascii_strcasecmp(f.c_str() + f.size() - x.size(), x.c_str())) continue; e.path = folder + "/" + f; struct stat s; if (e.path == skip || stat(e.path.c_str(), &s) || !S_ISREG(s.st_mode)) continue; e.when = s.st_mtime; e.size = s.st_size; n.push_back(e); } closedir(d); }
        std::sort(n.begin(), n.end(), [](const Entry &a, const Entry &b) { return a.when != b.when ? a.when > b.when : a.path > b.path; }); if (n.size() > 500) n.resize(500); work = std::make_shared<Work>(); for (auto &e : n) { bool known = false; if (kind == k) for (auto &o : v) if (o.read && o.path == e.path && o.when == e.when && o.size == e.size) { e = o; known = true; } if (!known) work->todo.push_back(e); } v = std::move(n); kind = k; from = folder;
        if (!work->todo.empty()) std::thread([w = work, k, tell] { for (auto &e : w->todo) { if (w->stop) break; fill(e, k); { std::lock_guard<std::mutex> l(w->m); w->ready.push_back(e); } onMain([w, tell] { if (!w->stop) tell(); }); } }).detach();
    }
    void take() { if (!work) return; std::vector<Entry> r; { std::lock_guard<std::mutex> l(work->m); r.swap(work->ready); } for (auto &e : r) for (auto &o : v) if (o.path == e.path) o = e; }
    void stop() { if (work) work->stop = true; }
};
static string lengthText(double s) { int n = (int)(s + .5); return n >= 3600 ? fmt("%d:%02d:%02d", n / 3600, n / 60 % 60, n % 60) : fmt("%d:%02d", n / 60, n % 60); }
static string sizeName(i64 b) { double m = (double)b / 1048576; return m >= 1024 ? fmt("%.1f GB", m / 1024) : m >= 10 ? fmt("%.0f MB", m) : fmt("%.1f MB", max(.1, m)); }
static string dayText(i64 when) { // Today, 2:14 PM in the person's own format
    GDateTime *a = g_date_time_new_from_unix_local(when), *n = g_date_time_new_now_local(); GDate x, y; g_date_clear(&x, 1); g_date_clear(&y, 1); g_date_set_dmy(&x, (GDateDay)g_date_time_get_day_of_month(a), (GDateMonth)g_date_time_get_month(a), (GDateYear)g_date_time_get_year(a)); g_date_set_dmy(&y, (GDateDay)g_date_time_get_day_of_month(n), (GDateMonth)g_date_time_get_month(n), (GDateYear)g_date_time_get_year(n)); int k = g_date_days_between(&x, &y);
    char *ap = g_date_time_format(a, "%p"); char *t = g_date_time_format(a, *ap ? "%-I:%M %p" : "%H:%M"); char *d = k == 0 ? g_strdup("Today") : k == 1 ? g_strdup("Yesterday") : g_date_time_format(a, k > 0 && k < 300 ? "%b %-d" : "%b %-d, %Y"); string r = string(d) + ", " + t; g_free(ap); g_free(t); g_free(d); g_date_time_unref(a); g_date_time_unref(n); return r;
}
