// The recorder: pictures and sound on one clock, written to a file that survives a crash.
#pragma once
#include "encode.h"
#include "fmp4.h"
#include "level.h"
#include "sound.h"
#include "wayland.h"
struct Options {
    Box4 area; Window window = 0; std::shared_ptr<Screencast> cast; bool castWindow = false; Box4 crop; // an area of the screen, a window, or a stream from the desktop (and the part of it to keep)
    int fps = 30, quality = 1; bool sound = true, mic = true, cursor = true, clicks = false, even = true, h264 = false; string soundId, micId, base, path; float unit = 1; // path: chosen when the file is made
};
static double videoMbps(int w, int h, int fps, int quality) { static const double at1080[] = {1.2, 4, 10}; return max(0.4, min(60.0, at1080[quality] * pow(w * (double)h / 2073600, 0.75) * (fps <= 15 ? 0.8 : fps > 30 ? 1.5 : 1))); }
static int audioKbps(int quality) { return quality == 0 ? 96 : 192; }
static void encodedSize(int sw, int sh, int &w, int &h) { double k = min(1.0, min(4096.0 / sw, 2304.0 / sh)); w = max(16, (int)(sw * k + .5) & ~1); h = max(16, (int)(sh * k + .5) & ~1); }
static string uniquePath(const string &base) { return freePath(dirOf(base), leaf(base), ".mp4"); }
static mp4fix::Result finishFile(const string &p, const std::vector<i64> &marks) {
    FILE *f = fopen(p.c_str(), "r+b"); if (!f) return mp4fix::IO_ERROR; auto r = mp4fix::finish(f); if (!marks.empty() && (r == mp4fix::FIXED || r == mp4fix::ALREADY_PLAIN)) mp4fix::setChapters(f, mp4fix::bookmarks(marks)); fclose(f); return r; // the video is complete with or without them
}
// Averages when shrinking, so that small text stays readable.
static void scaleTo(const uint32_t *src, int sw, int sh, int sstr, uint32_t *dst, int dw, int dh, int dstr) {
    if (sw == dw && sh == dh) { for (int y = 0; y < dh; y++) memcpy(dst + (size_t)y * dstr, src + (size_t)y * sstr, (size_t)dw * 4); return; }
    std::vector<int> x0((size_t)dw + 1), fx((size_t)dw + 1); double kx = (double)sw / dw, ky = (double)sh / dh; for (int x = 0; x <= dw; x++) { double v = x * kx; x0[x] = min(sw - 1, (int)v); fx[x] = (int)((v - (int)v) * 256); }
    std::vector<uint32_t> acc((size_t)dw * 3); for (int y = 0; y < dh; y++) {
        double a = y * ky, b = (y + 1) * ky; std::fill(acc.begin(), acc.end(), 0u); double tot = 0; if (ky < 1) { a = max(0., min(sh - 1., (y + .5) * ky - .5)); b = a + 1; }
        for (int j = (int)a; j < sh && j < b; j++) { double wy = min(b, j + 1.) - max(a, (double)j); unsigned q = (unsigned)(wy * 64 + .5); if (!q) continue; tot += q; const uint8_t *s = (const uint8_t *)(src + (size_t)j * sstr);
            for (int x = 0; x < dw; x++) { unsigned c[3] = {}, w = 0; int e = max(x0[x + 1] + (fx[x + 1] ? 1 : 0), x0[x] + 1); for (int i = x0[x]; i < e && i < sw; i++) { unsigned k = 256; if (i == x0[x]) k -= (unsigned)fx[x]; if (i == x0[x + 1]) k = i == x0[x] ? (unsigned)max(1, fx[x + 1] - fx[x]) : (unsigned)fx[x + 1]; const uint8_t *p = s + i * 4; c[0] += p[0] * k; c[1] += p[1] * k; c[2] += p[2] * k; w += k; } if (!w) w = 1; for (int z = 0; z < 3; z++) acc[(size_t)x * 3 + z] += c[z] / w * q; } }
        unsigned t = max(1u, (unsigned)tot); uint32_t *o = dst + (size_t)y * dstr; for (int x = 0; x < dw; x++) o[x] = 0xFF000000 | acc[(size_t)x * 3 + 2] / t << 16 | acc[(size_t)x * 3 + 1] / t << 8 | acc[(size_t)x * 3] / t;
    }
}

class Recorder {
public:
    std::function<void(int)> notify; // called from another thread: 0 done, 1 failed, 2 disk almost full
    std::atomic<bool> running{false}, stopping{false}, micMissing{false}, micHeard{false}, soundMissing{false}, windowLost{false}, byItself{false}, black{false}, unseen{false}, neverSeen{false}; std::atomic<int> endsIn{-1}, skipped{0}; std::atomic<float> level[2] = {}; string error; Options o;
    void start(const Options &opt) {
        wait(); o = opt; error.clear(); failed = stopping = false; micMissing = micHeard = soundMissing = windowLost = false; paused = false; pausedTotal = 0; startT = 0; endT = -1; marks.clear(); endsIn = -1; byItself = false; black = unseen = neverSeen = false; soundAt = 0; goneT = -1; skipped = 0; ready = false; running = true; worker = std::thread([this] { run(); });
    }
    void stop() { std::lock_guard<std::mutex> l(m); if (stopping) return; endT = startT ? elapsedLocked() : 0; stopping = true; }
    void wait() { if (worker.joinable()) worker.join(); }
    void setPaused(bool p) { std::lock_guard<std::mutex> l(m); if (p == paused || !startT || stopping) return; i64 t = now100(); if (p) pauseT = t; else pausedTotal += t - pauseT; paused = p; }
    int mark() { // bookmarks become chapters; kept in the settings too, so they survive a crash
        std::lock_guard<std::mutex> l(m); if (!startT || stopping || marks.size() >= 254) return 0; i64 t = elapsedLocked(); if (!marks.empty() && t - marks.back() < 10000000) return 0;
        marks.push_back(t); string s; for (i64 k : marks) s += std::to_string(k / 10000) + " "; conf.put("UnfinishedMarks", s); return (int)marks.size();
    }
    bool isPaused() { return paused; }
    i64 elapsed() { std::lock_guard<std::mutex> l(m); return startT ? (stopping ? endT : elapsedLocked()) : 0; }

private:
    std::thread worker; std::mutex m; std::atomic<bool> paused{false}, failed{false}, ready{false}, audioReady{false}; i64 startT = 0, pauseT = 0, pausedTotal = 0, endT = -1; std::vector<i64> marks;
    fmp4::Writer file; int vt = -1, at = -1, W = 0, H = 0; VideoEnc venc; std::unique_ptr<AudioEnc> aenc;
    i64 elapsedLocked() { return (paused ? pauseT : now100()) - startT - pausedTotal; }
    void fail(const string &s) { std::lock_guard<std::mutex> l(m); if (!failed) { error = s; failed = true; } }

    // ---- sound: both inputs are placed on one timeline by time stamp, then mixed
    static const int RATE = 48000, RING = RATE * 4; std::vector<float> ring[2]; i64 flushed = 0, fed = 0; std::unique_ptr<Mixer> mixer; std::atomic<i64> soundAt{0};
    void take(Source &s, int which, const float *f, int n, i64 q) {
        i64 t, nw = now100(), len = (i64)n * 10000000 / RATE; bool use; { std::lock_guard<std::mutex> l(m); if (q > nw + 5000000 || q < nw - 15000000) q = nw - len; use = startT && !paused; t = q - startT - pausedTotal; }
        if (!use) { s.at.reset(); return; }
        int adj = s.at.packet(t * RATE / 10000000); if (n < 16) adj = 0;
        if (f) {
            auto &r = ring[which]; auto add = [&](i64 k, float a, float b) { if (k >= fed && k < flushed + RING) { r[k % RING * 2] += a; r[k % RING * 2 + 1] += b; } };
            if (!adj) for (int i = 0; i < n; i++) add(s.at.pos + i, f[i * 2], f[i * 2 + 1]);
            else for (int i = 0, out = n + adj; i < out; i++) { double x = (double)i * n / out; int j = (int)x, k = min(j + 1, n - 1); float w = (float)(x - j); add(s.at.pos + i, f[j * 2] + (f[k * 2] - f[j * 2]) * w, f[j * 2 + 1] + (f[k * 2 + 1] - f[j * 2 + 1]) * w); } // one sample longer or shorter, spread evenly
            float pk = 0; for (int i = 0; i < n * 2; i++) pk = max(pk, fabsf(f[i])); auto &lv = level[which]; if (pk > lv) lv = pk; if (pk > .003f) { if (which) micHeard = true; else soundAt = t; }
        }
        s.at.pos += (i64)n + adj;
    }
    bool packet(const uint8_t *p, size_t n, i64 pts) { if (pts < 0) return true; if (file.sample(at, p, n, pts * 1000000 / RATE, true)) return true; fail("The recording could not be written. Is the disk full or unplugged?"); return false; }
    bool flushAudio(i64 upto, bool last) { // sample number
        auto out = [this](const uint8_t *p, size_t n, i64 pts) { return packet(p, n, pts); };
        for (; flushed < upto; flushed++) {
            i64 k = flushed; float g = k >= 7200 ? 1.f : k < 4800 ? 0.f : (k - 4800) / 2400.f, v[2]; // the first 0.1 s can tick while the devices start
            for (bool done = false; !done; fed++) { done = fed == k + Mixer::AHEAD; float *a = &ring[0][fed % RING * 2], *b = &ring[1][fed % RING * 2]; mixer->step(a, b, v); a[0] = a[1] = b[0] = b[1] = 0; }
            if (!aenc->put(max(-1.f, min(1.f, v[0])) * g, max(-1.f, min(1.f, v[1])) * g, out)) { fail("The sound could not be recorded."); return false; }
        }
        return !last || aenc->end(out);
    }
    void audioLoop() {
        for (auto &x : ring) x.assign(RING * 2, 0.f); flushed = fed = 0; mixer.reset(new Mixer); mixer->even = o.even; Pulse p; Source src[2]; src[0].pc = true; bool want[2] = {o.sound, o.mic}, ok = true, tried = false; i64 check = 0;
        auto pull = [&] { for (int i = 0; i < 2; i++) src[i].poll(p, [&](const float *f, int n, i64 t) { take(src[i], i, f, n, t); }); };
        while (ok && !stopping && !failed) {
            i64 t = now100();
            if (t - check > 20000000 || !check) { // open, and follow changes of device
                if (p.c && pa_context_get_state(p.c) != PA_CONTEXT_READY) for (auto &s : src) s.close(p);
                if (p.open()) { p.defaults(); for (int i = 0; i < 2; i++) if (want[i]) src[i].open(p, i ? o.micId : o.soundId, p.list(i)); } if (!tried) { tried = true; micMissing = want[1] && !src[1].ever; soundMissing = want[0] && !src[0].ever; } check = now100(); audioReady = true;
            }
            pull(); if (ready) ok = flushAudio(elapsed() * RATE / 10000000 - RATE / 5, false); nap(10);
        }
        while (!ready && !failed && running && stopping) nap(5);
        if (ok && !failed) { nap(60); pull(); flushAudio(elapsed() * RATE / 10000000, true); } for (auto &s : src) s.close(p);
    }

    // ---- pictures
    X11 x; struct Map { double s = 1; int x = 0, y = 0; } map; struct Click { int x, y; i64 t; }; std::vector<Click> clicks; bool down = false; i64 goneT = -1, lookT = 0; int winPid = 0; unsigned castSeen = 0; Pic win; Box4 lastFit; i64 backAt = 0;
    static void blendDisc(uint32_t *px, int w, int h, double cx, double cy, double r0, double r1, double alpha) {
        for (int y = max(0, (int)(cy - r1 - 1)); y < min(h, (int)(cy + r1 + 2)); y++) for (int i = max(0, (int)(cx - r1 - 1)); i < min(w, (int)(cx + r1 + 2)); i++) {
            double d = hypot(i - cx, y - cy), c = min(max(r1 - d + .5, 0.), 1.) * (r0 > 0 ? min(max(d - r0 + .5, 0.), 1.) : 1) * alpha; if (c <= 0) continue; uint8_t *q = (uint8_t *)&px[(size_t)y * w + i]; static const int col[3] = {0, 190, 255}; for (int k = 0; k < 3; k++) q[k] = (uint8_t)(q[k] + (col[k] - q[k]) * c); }
    }
    bool onTarget(int px, int py) { if (!o.window) return true; Box4 b; return x.clientAt(px, py) == o.window && x.frame(o.window, b) && b.has(px, py); }
    void drawPointer(uint32_t *px, int w, int h) {
        int cx, cy; if ((!o.cursor && !o.clicks) || !x.pointer(cx, cy) || !onTarget(cx, cy)) { return; } double X = cx * map.s + map.x, Y = cy * map.s + map.y; i64 t = now100(); double u = o.unit * map.s;
        if (o.clicks) { if (down) blendDisc(px, w, h, X, Y, 0, 18 * u, .45); for (auto &c : clicks) { double k = (t - c.t) / 5000000.0, r = (12 + 26 * k) * u; if (k < 1) blendDisc(px, w, h, c.x * map.s + map.x, c.y * map.s + map.y, r - 4 * u, r, .95 * (1 - k)); } }
        if (!o.cursor) return; XFixesCursorImage *c = XFixesGetCursorImage(x.d); if (!c) return; int ox = (int)lround(X) - c->xhot, oy = (int)lround(Y) - c->yhot;
        for (int j = 0; j < c->height; j++) for (int i = 0; i < c->width; i++) { int a = ox + i, b = oy + j; if (a < 0 || b < 0 || a >= w || b >= h) continue; uint32_t v = (uint32_t)c->pixels[j * c->width + i], &d = px[(size_t)b * w + a]; unsigned k = 255 - (v >> 24); if (k == 255) continue; uint32_t r = 0; for (int z = 0; z < 24; z += 8) r |= min(255u, (v >> z & 255) + (d >> z & 255) * k / 255) << z; d = r; }
        XFree(c);
    }
    // A soft, darkened blur of the window itself: the surround when its shape no longer matches the video.
    static void backdrop(const Pic &p, uint32_t *out, int sw, int sh) {
        const int N = 24, K = 14; int t[K][N][3]; std::vector<uint32_t> sm((size_t)N * K); int ix = p.w / 40 + 2, iy = p.h / 40 + 2; if (p.w < 60 || p.h < 60) { std::fill(out, out + (size_t)sw * sh, 0xFF000000); return; } scaleTo(&p.px[(size_t)iy * p.w + ix], p.w - 2 * ix, p.h - 2 * iy, p.w, sm.data(), N, K, N);
        for (int y = 0; y < K; y++) for (int i = 0; i < N; i++) for (int c = 0; c < 3; c++) { int q = 0, n = 0; for (int b = max(0, y - 1); b < min(K, y + 2); b++) for (int a = max(0, i - 1); a < min(N, i + 2); a++) { q += sm[(size_t)b * N + a] >> (8 * c) & 255; n++; } t[y][i][c] = q / n; }
        for (int y = 0; y < sh; y++) { int v = (int)((i64)y * (K - 1) * 256 / max(1, sh - 1)), j = min(v >> 8, K - 2), q = v - (j << 8); for (int i = 0; i < sw; i++) { int h = (int)((i64)i * (N - 1) * 256 / max(1, sw - 1)), a = min(h >> 8, N - 2), f = h - (a << 8); uint32_t r = 0xFF000000; for (int c = 0; c < 3; c++) r |= (uint32_t)(((t[j][a][c] * (256 - f) + t[j][a + 1][c] * f) * (256 - q) + (t[j + 1][a][c] * (256 - f) + t[j + 1][a + 1][c] * f) * q) / 65536 * 11 / 16) << (8 * c); out[(size_t)y * sw + i] = r; } }
    }
    void fit(const Pic &p, uint32_t *out, int sw, int sh, int ox, int oy) { // the window, whole, in a video whose size can't change
        double s = min(1.0, min((double)sw / p.w, (double)sh / p.h)); int dw = min(sw, (int)lround(p.w * s)), dh = min(sh, (int)lround(p.h * s)); if (sw - dw < 2) dw = sw; if (sh - dh < 2) dh = sh; Box4 f = {(sw - dw) / 2, (sh - dh) / 2, dw, dh}; bool fills = dw == sw && dh == sh, moved = !(f == lastFit);
        if (moved || (!fills && now100() - backAt > 15000000)) { if (!fills) backdrop(p, out, sw, sh); lastFit = f; backAt = now100() - (moved ? 11000000 : 0); } if (fills && (p.w > sw || p.h > sh) && s == 1) { dw = sw; dh = sh; }
        if (s == 1) { int cw = min(dw, p.w), ch = min(dh, p.h); for (int y = 0; y < dh; y++) memcpy(out + (size_t)(y + f.y) * sw + f.x, &p.px[(size_t)min(y, ch - 1) * p.w], (size_t)cw * 4); } else scaleTo(p.px.data(), p.w, p.h, p.w, out + (size_t)f.y * sw + f.x, dw, dh, sw);
        map.s = s; map.x = f.x - (int)lround(ox * s); map.y = f.y - (int)lround(oy * s);
    }
    // The program has closed for good: end the recording. If it still runs without a window it may be between a lobby and a
    // call, so wait much longer, and never while there is sound.
    void watchGone() { i64 t = elapsed(); if (goneT < 0) goneT = t; bool dead = !winPid || (kill(winPid, 0) && errno == ESRCH); i64 from = dead ? goneT : max(goneT, (i64)soundAt), left = (dead ? 60 : 600) - (t - from) / 10000000; endsIn = left <= 60 ? (int)max((i64)0, left) : -1; if (left <= 0) { byItself = true; stop(); } }
    bool grabWindow(uint32_t *out, int sw, int sh) { // false: keep the previous picture
        Box4 b; XWindowAttributes a; if (!x.attr(o.window, a)) { // closed: meeting programs swap windows, so follow the program
            windowLost = true; if (now100() - lookT < 5000000) return false; lookT = now100(); Window best = 0; i64 area = 0; if (winPid) for (Window w : x.list()) if (x.pid(w) == winPid && x.shown(w) && x.frame(w, b) && b.w > 200 && b.h > 150 && (i64)b.w * b.h > area) { area = (i64)b.w * b.h; best = w; } if (!best) { watchGone(); return false; } o.window = best;
        }
        windowLost = false; goneT = -1; endsIn = -1; if (!x.shown(o.window) || !x.frame(o.window, b) || b.w < 2 || b.h < 2) return false; Window t = x.top(o.window); if (!t) return false; win.size(b.w, b.h); if (!x.grabTop(t, b, win.px.data(), b.w)) return false; fit(win, out, sw, sh, b.x, b.y); return true;
    }
    bool grabCast(uint32_t *out, int sw, int sh) {
        auto &c = *o.cast; std::lock_guard<std::mutex> l(c.m); if (c.count == castSeen || !c.pic.w) return false; castSeen = c.count; Box4 q = o.crop;
        if (!o.castWindow && q.w) { q = meet(q, Box4{0, 0, c.pic.w, c.pic.h}); if (q.w == sw && q.h == sh) { for (int y = 0; y < sh; y++) memcpy(out + (size_t)y * sw, &c.pic.px[(size_t)(y + q.y) * c.pic.w + q.x], (size_t)sw * 4); return true; } } // otherwise the screen changed size
        fit(c.pic, out, sw, sh, 0, 0); return true;
    }
    void run() {
        int sw = o.area.w, sh = o.area.h; string cant = "This screen can't be recorded."; map = Map(); map.x = -o.area.x; map.y = -o.area.y; clicks.clear(); down = false; lastFit = {}; lookT = 0; castSeen = 0; bool began = false, x11 = !o.cast;
        if (o.cast) { if (!o.cast->wait(5000)) fail("The desktop didn't send any pictures, so nothing was recorded.\n\n" + o.cast->why); else { std::lock_guard<std::mutex> l(o.cast->m); sw = o.crop.w ? o.crop.w : o.cast->pic.w; sh = o.crop.w ? o.crop.h : o.cast->pic.h; } }
        else if (!x.open()) fail(cant); else { if (o.window) { Box4 b; if (x.frame(o.window, b)) { sw = max(256, b.w); sh = max(144, b.h); } winPid = x.pid(o.window); } if (o.clicks) x.watchClicks(); }
        sw = max(16, sw) & ~1; sh = max(16, sh) & ~1; encodedSize(sw, sh, W, H);
        if (!failed && !venc.open(W, H, o.fps, videoMbps(W, H, o.fps, o.quality), o.h264)) fail("The video encoder could not start, so nothing was recorded.");
        if (!failed && (o.sound || o.mic)) { aenc.reset(new AudioEnc); if (!aenc->open(audioKbps(o.quality))) fail("The sound encoder could not start, so nothing was recorded."); }
        if (!failed) { for (int i = 0; i < 5; i++) { o.path = uniquePath(o.base); if (file.open(o.path.c_str())) { began = true; break; } } if (!began) { string why = strerror(errno); o.path.clear(); fail("A video can't be saved in this folder:\n" + dirOf(o.base) + "\n\nCheck that it exists and that you can save files there, or choose another with \"Save to\". (" + why + ")"); } }
        if (began) {
            file.tracks.clear(); file.started = file.failed = false; file.seq = 0; file.fragStart = -1; conf.put("UnfinishedMarks", string()); conf.put("Unfinished", o.path); std::thread au; audioReady = false;
            if (aenc) { au = std::thread([this] { audioLoop(); }); for (int i = 0; i < 300 && !audioReady && !stopping; i++) nap(10); } // don't miss the first words
            { std::lock_guard<std::mutex> l(m); startT = now100(); if (stopping) endT = 0; }
            videoLoop(sw, sh); if (au.joinable()) au.join(); bool wrote = file.started; if (wrote && vt >= 0) file.tracks[(size_t)vt].lastDur = 90000 / (unsigned)o.fps; if (!file.finish() && !failed) fail("The recording could not be completed.");
            std::vector<i64> k; { std::lock_guard<std::mutex> l(m); k = marks; } if (wrote) finishFile(o.path, k); else { unlink(o.path.c_str()); o.path.clear(); } conf.put("Unfinished", string()); conf.put("UnfinishedMarks", string());
        }
        venc.close(); aenc.reset(); if (x11) x.close(); if (o.cast) o.cast->stop(); o.cast.reset(); notify(failed ? 1 : 0);
    }
    bool write(const uint32_t *px, i64 us, bool key) {
        if (!venc.encode((const uint8_t *)px, W * 4, us / 1000, key)) { fail("The video encoder stopped working."); return false; } if (venc.out.empty()) return true;
        if (!ready) { vt = venc.vp9 ? file.addVp9((uint32_t)W, (uint32_t)H, (uint32_t)o.fps) : file.addVideo((uint32_t)W, (uint32_t)H, venc.out.data(), venc.out.size()); at = -1; if (aenc) at = file.addAudio(RATE, 2, aenc->c->extradata, (size_t)aenc->c->extradata_size, (uint32_t)audioKbps(o.quality) * 1000); if (vt < 0 || (aenc && at < 0) || !file.start(0)) { fail("The recording could not be written."); return false; } ready = true; }
        if (!file.sample(vt, venc.out.data(), venc.out.size(), us, venc.key)) { fail("The recording could not be written. Is the disk full or unplugged?"); return false; } return true;
    }
    // Notices a picture that is black or can't be taken: nobody should find that out after the meeting.
    static bool dark(const uint32_t *p, size_t n) { size_t lit = 0; for (size_t i = 0; i < n; i++) if ((p[i] & 0xE0E0E0) && ++lit > 40) return false; return true; }
    i64 lookedAt = 0, litAt = 0, gotAt = 0; bool lit = false;
    void look(const std::vector<uint32_t> &px, bool fresh, i64 t) { if (fresh) gotAt = t; if (t - lookedAt < 5000000 && lookedAt) return; lookedAt = max((i64)1, t); if ((fresh || o.cast) && !dark(px.data(), px.size())) { litAt = t; lit = true; } unseen = !o.cast && !windowLost && t - gotAt > 30000000; black = t - litAt > (lit ? 100000000 : 30000000); }
    void videoLoop(int sw, int sh) {
        lookedAt = litAt = gotAt = 0; lit = false;
        std::vector<uint32_t> raw((size_t)sw * sh, 0xFF000000), pic, prev, small; bool shrink = W != sw || H != sh; if (shrink) small.resize((size_t)W * H); i64 next = 0, diskAt = 0, wroteAt = -1, keyAt = 0, pieceAt = 0; const i64 beat = 10000000 / o.fps;
        while (!failed) {
            if (!o.cast && o.clicks) x.clicks([&](bool d, int) { int a, b; if (d && x.pointer(a, b) && onTarget(a, b)) clicks.push_back({a, b, now100()}); down = d; });
            i64 t = elapsed(), due = next * beat; if (stopping && next > 0) break; if (t < due || (paused && next > 0)) { nap((int)max((i64)1, min((i64)10, paused ? 10 : (due - t) / 10000))); continue; }
            if (now100() - diskAt > 30000000) { diskAt = now100(); struct statvfs v; if (!statvfs(dirOf(o.path).c_str(), &v) && (unsigned long long)v.f_bavail * v.f_frsize < 150ull << 20) { stop(); notify(2); if (next > 0) break; } } // stop cleanly before the disk is completely full
            i64 idx = max(next, t / beat); if (next > 0) skipped += (int)(idx - next); next = idx + 1; i64 us = idx * beat / 10; // fell behind: skip, and keep the true time of this picture
            bool fresh = o.cast ? grabCast(raw.data(), sw, sh) : o.window ? grabWindow(raw.data(), sw, sh) : x.grab(o.area, raw.data(), sw); look(raw, fresh, t); const uint32_t *use = raw.data();
            if (!o.cast && (fresh || pic.empty())) { pic = raw; clicks.erase(std::remove_if(clicks.begin(), clicks.end(), [&](const Click &c) { return now100() - c.t > 5000000; }), clicks.end()); drawPointer(pic.data(), sw, sh); } if (!o.cast) use = pic.data();
            if (o.cast && o.cast->lost && !stopping) { byItself = true; stop(); } // sharing was ended from the desktop
            bool same = o.cast ? !fresh && wroteAt >= 0 : wroteAt >= 0 && prev.size() == pic.size() && !memcmp(prev.data(), pic.data(), pic.size() * 4); if (same && t - wroteAt < 5000000) continue; if (!o.cast) prev = pic; // a still screen needs few pictures
            bool key = wroteAt < 0 || t - keyAt >= (same ? 100000000 : 40000000); if (key) keyAt = t; if (shrink) { scaleTo(use, sw, sh, sw, small.data(), W, H, W); use = small.data(); }
            if (!write(use, us, key)) break; if (venc.key) keyAt = t; wroteAt = t;
            if (t - pieceAt > 20000000) { pieceAt = t; std::lock_guard<std::mutex> l(file.lock); if (!file.flush(false)) fail("The recording could not be written. Is the disk full or unplugged?"); } // at most two seconds are ever at risk
        }
        if (!failed && ready) { i64 last = elapsed() / 10 - 1000000 / o.fps; if (last > wroteAt / 10 + 1000000 / o.fps) { const uint32_t *use = o.cast ? raw.data() : pic.data(); if (shrink) use = small.data(); write(use, last, false); } }
        neverSeen = !lit; if (!ready) ready = true;
    }
};
