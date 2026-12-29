// Writes a fragmented MP4 while recording: every two seconds a finished piece goes to disk and is
// synced, so a crash, a full device or a dead battery loses at most the last piece. mp4fix::finish
// turns the result into an ordinary MP4 afterwards (and repairs one that was cut off).
#pragma once
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <vector>
#include "mp4fix.h"

namespace fmp4 {
using mp4fix::Buf;
using mp4fix::cc;
using mp4fix::Scope;
using mp4fix::w32;
using mp4fix::w64;
static void w16(Buf &b, uint32_t v) { b.push_back((uint8_t)(v >> 8)); b.push_back((uint8_t)v); }
static void w8(Buf &b, uint32_t v) { b.push_back((uint8_t)v); }
static void zeros(Buf &b, size_t n) { b.insert(b.end(), n, 0); }

// Splits Annex B ("00 00 01") data into NAL units.
template <class F> static void nals(const uint8_t *p, size_t n, F f) {
    size_t i = 0, start = SIZE_MAX;
    while (i + 3 <= n) {
        if (p[i] == 0 && p[i + 1] == 0 && p[i + 2] == 1) {
            if (start != SIZE_MAX) { size_t e = i; while (e > start && p[e - 1] == 0) e--; if (e > start) f(p + start, e - start); }
            i += 3; start = i;
        } else i++;
    }
    if (start != SIZE_MAX && start < n) f(p + start, n - start);
    else if (start == SIZE_MAX && n) f(p, n); // already a bare NAL
}

struct Writer {
    struct Sample { Buf data; int64_t t; bool key; };
    struct Track { uint32_t id = 0, scale = 0; bool video = false, raw = false; Buf entry; std::vector<Sample> wait; int64_t lastT = -1; uint32_t lastDur = 0; uint32_t w = 0, h = 0; };
    FILE *f = nullptr;
    std::vector<Track> tracks;
    std::mutex lock;
    bool started = false, failed = false;
    int64_t t0 = 0; // microseconds of the first picture
    uint32_t seq = 0;
    int64_t fragStart = -1; // video time (µs from t0) the waiting piece began

    bool open(const char *path) { f = fopen(path, "w+bx"); return f != nullptr; }

    int addVideo(uint32_t w, uint32_t h, const uint8_t *csd, size_t n) {
        Buf sps, pps;
        nals(csd, n, [&](const uint8_t *p, size_t k) { int t = p[0] & 31; if (t == 7 && sps.empty()) sps.assign(p, p + k); else if (t == 8 && pps.empty()) pps.assign(p, p + k); });
        if (sps.size() < 4 || pps.empty()) return -1;
        Track t; t.id = (uint32_t)tracks.size() + 1; t.scale = 90000; t.video = true; t.w = w; t.h = h;
        Buf &e = t.entry;
        {
            Scope s(e, cc("avc1")); zeros(e, 6); w16(e, 1); zeros(e, 16); w16(e, w); w16(e, h); w32(e, 0x00480000); w32(e, 0x00480000); w32(e, 0); w16(e, 1);
            const char *name = "QuantiClip"; Buf nm(32, 0); nm[0] = 10; for (int i = 0; i < 10; i++) nm[1 + i] = (uint8_t)name[i]; e.insert(e.end(), nm.begin(), nm.end());
            w16(e, 0x18); w16(e, 0xFFFF);
            { Scope c(e, cc("avcC")); w8(e, 1); w8(e, sps[1]); w8(e, sps[2]); w8(e, sps[3]); w8(e, 0xFF); w8(e, 0xE1); w16(e, (uint32_t)sps.size()); e.insert(e.end(), sps.begin(), sps.end()); w8(e, 1); w16(e, (uint32_t)pps.size()); e.insert(e.end(), pps.begin(), pps.end()); }
        }
        tracks.push_back(std::move(t)); return (int)tracks.size() - 1;
    }

    int addVp9(uint32_t w, uint32_t h, uint32_t fps) { // 8 bits, 4:2:0, BT.709; pictures are stored as they come
        Track t; t.id = (uint32_t)tracks.size() + 1; t.scale = 90000; t.video = t.raw = true; t.w = w; t.h = h; uint64_t px = (uint64_t)w * h, rate = px * fps; Buf &e = t.entry;
        static const struct { uint32_t level; uint64_t px, rate; } lv[] = {{10, 36864, 829440}, {20, 122880, 4608000}, {21, 245760, 9216000}, {30, 552960, 20736000}, {31, 983040, 36864000}, {40, 2228224, 83558400}, {41, 2228224, 160432128}, {50, 8912896, 311951360}, {51, 8912896, 588251136}}; uint32_t level = 52; for (auto &l : lv) if (px <= l.px && rate <= l.rate) { level = l.level; break; }
        {
            Scope s(e, cc("vp09")); zeros(e, 6); w16(e, 1); zeros(e, 16); w16(e, w); w16(e, h); w32(e, 0x00480000); w32(e, 0x00480000); w32(e, 0); w16(e, 1);
            const char *name = "QuantiClip"; Buf nm(32, 0); nm[0] = 10; for (int i = 0; i < 10; i++) nm[1 + i] = (uint8_t)name[i]; e.insert(e.end(), nm.begin(), nm.end()); w16(e, 0x18); w16(e, 0xFFFF);
            { Scope c(e, cc("vpcC")); w32(e, 1u << 24); w8(e, 0); w8(e, level); w8(e, 8 << 4 | 1 << 1); w8(e, 1); w8(e, 1); w8(e, 1); w16(e, 0); }
        }
        tracks.push_back(std::move(t)); return (int)tracks.size() - 1;
    }

    static void desc(Buf &b, int tag, const Buf &body) { w8(b, tag); w8(b, 0x80); w8(b, 0x80); w8(b, 0x80); w8(b, (uint32_t)body.size()); b.insert(b.end(), body.begin(), body.end()); }
    int addAudio(uint32_t rate, uint32_t channels, const uint8_t *asc, size_t n, uint32_t bitrate) {
        if (!n) return -1;
        Track t; t.id = (uint32_t)tracks.size() + 1; t.scale = rate; t.video = false;
        Buf &e = t.entry;
        {
            Scope s(e, cc("mp4a")); zeros(e, 6); w16(e, 1); zeros(e, 8); w16(e, channels); w16(e, 16); w16(e, 0); w16(e, 0); w32(e, rate << 16);
            Scope es(e, cc("esds")); w32(e, 0);
            Buf dsi(asc, asc + n), dc, ed, sl{2};
            w8(dc, 0x40); w8(dc, 0x15); w8(dc, 0); w16(dc, 0); w32(dc, bitrate); w32(dc, bitrate); desc(dc, 5, dsi);
            w16(ed, 0); w8(ed, 0); desc(ed, 4, dc); desc(ed, 6, sl);
            desc(e, 3, ed);
        }
        tracks.push_back(std::move(t)); return (int)tracks.size() - 1;
    }

    bool put(const Buf &b) { if (fwrite(b.data(), 1, b.size(), f) != b.size()) { failed = true; return false; } return true; }

    bool start(int64_t firstUs) {
        std::lock_guard<std::mutex> g(lock);
        if (!f || started || tracks.empty()) return false;
        t0 = firstUs; Buf o;
        { Scope s(o, cc("ftyp")); w32(o, cc("isom")); w32(o, 0x200); w32(o, cc("isom")); w32(o, cc("iso6")); bool raw = false; for (auto &t : tracks) raw |= t.raw; w32(o, cc(raw ? "iso2" : "avc1")); w32(o, cc("mp41")); }
        {
            Scope m(o, cc("moov"));
            { Scope s(o, cc("mvhd")); w32(o, 0); w32(o, 0); w32(o, 0); w32(o, 1000); w32(o, 0); w32(o, 0x10000); w16(o, 0x100); zeros(o, 10);
              uint32_t mx[9] = {0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000}; for (auto v : mx) w32(o, v); zeros(o, 24); w32(o, (uint32_t)tracks.size() + 1); }
            for (auto &t : tracks) {
                Scope tk(o, cc("trak"));
                { Scope s(o, cc("tkhd")); w32(o, 3); w32(o, 0); w32(o, 0); w32(o, t.id); w32(o, 0); w32(o, 0); zeros(o, 8); w16(o, 0); w16(o, 0); w16(o, t.video ? 0 : 0x100); w16(o, 0);
                  uint32_t mx[9] = {0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000}; for (auto v : mx) w32(o, v); w32(o, t.w << 16); w32(o, t.h << 16); }
                Scope md(o, cc("mdia"));
                { Scope s(o, cc("mdhd")); w32(o, 0); w32(o, 0); w32(o, 0); w32(o, t.scale); w32(o, 0); w16(o, 0x55C4); w16(o, 0); }
                { Scope s(o, cc("hdlr")); w32(o, 0); w32(o, 0); w32(o, cc(t.video ? "vide" : "soun")); zeros(o, 12); const char *n = t.video ? "Video" : "Sound"; for (int i = 0; i < 5; i++) w8(o, n[i]); w8(o, 0); }
                Scope mi(o, cc("minf"));
                if (t.video) { Scope s(o, cc("vmhd")); w32(o, 1); zeros(o, 8); } else { Scope s(o, cc("smhd")); w32(o, 0); w32(o, 0); }
                { Scope d(o, cc("dinf")); Scope r(o, cc("dref")); w32(o, 0); w32(o, 1); Scope u(o, cc("url ")); w32(o, 1); }
                Scope st(o, cc("stbl"));
                { Scope s(o, cc("stsd")); w32(o, 0); w32(o, 1); o.insert(o.end(), t.entry.begin(), t.entry.end()); }
                { Scope s(o, cc("stts")); w32(o, 0); w32(o, 0); }
                { Scope s(o, cc("stsc")); w32(o, 0); w32(o, 0); }
                { Scope s(o, cc("stsz")); w32(o, 0); w32(o, 0); w32(o, 0); }
                { Scope s(o, cc("stco")); w32(o, 0); w32(o, 0); }
            }
            Scope mv(o, cc("mvex"));
            for (auto &t : tracks) { Scope s(o, cc("trex")); w32(o, 0); w32(o, t.id); w32(o, 1); w32(o, 0); w32(o, 0); w32(o, 0); }
        }
        if (!put(o)) return false;
        ::fsyncf(f); started = true; return true;
    }

    // Adds one encoded sample. Pictures come as Annex B and are stored with 4-byte lengths.
    bool sample(int ti, const uint8_t *p, size_t n, int64_t us, bool key) {
        std::lock_guard<std::mutex> g(lock);
        if (!started || failed || ti < 0 || ti >= (int)tracks.size() || !n) return !failed;
        Track &t = tracks[ti];
        if (us < t0) return true; // before the first picture
        int64_t at = (int64_t)((long double)(us - t0) * t.scale / 1000000 + .5L);
        if (at <= t.lastT) at = t.lastT + 1; // never backwards
        Sample s; s.t = at; s.key = key;
        if (t.video && !t.raw) {
            nals(p, n, [&](const uint8_t *q, size_t k) { int ty = q[0] & 31; if (ty == 7 || ty == 8 || ty == 9) return; w32(s.data, (uint32_t)k); s.data.insert(s.data.end(), q, q + k); if (ty == 5) s.key = true; });
            if (s.data.empty()) return true;
        } else s.data.assign(p, p + n);
        bool cut = false;
        if (t.video) { int64_t vus = us - t0; if (fragStart < 0) fragStart = vus; else if (s.key && vus - fragStart >= 1900000) { cut = true; fragStart = vus; } }
        t.lastT = at; t.wait.push_back(std::move(s));
        if (cut) return flush(false); // the piece ends just before this key picture
        // Long stretches without a new key picture: still write sound regularly.
        if (!t.video) { bool video = false; for (auto &x : tracks) if (x.video) video = true; if (!video && t.wait.size() >= 96) return flush(false); }
        if (t.video && t.wait.size() > 900) return flush(false); // a very long gap between key pictures
        return true;
    }

    // Writes everything that is waiting, apart from each track's newest sample, whose length isn't known
    // until the next one comes. At the end (`last`), those go too.
    bool flush(bool last) {
        if (failed) return false;
        struct Run { Track *t; size_t n; int64_t base; std::vector<uint32_t> d; };
        std::vector<Run> runs; uint64_t dataBytes = 0;
        for (auto &t : tracks) {
            size_t n = t.wait.size(); if (!last && n) n--;
            if (!n) continue;
            Run r{&t, n, t.wait[0].t, {}};
            for (size_t i = 0; i < n; i++) {
                uint32_t d;
                if (i + 1 < t.wait.size()) d = (uint32_t)(t.wait[i + 1].t - t.wait[i].t);
                else d = t.lastDur ? t.lastDur : (t.video ? t.scale / 30 : 1024);
                r.d.push_back(d); dataBytes += t.wait[i].data.size();
            }
            t.lastDur = r.d.back(); runs.push_back(std::move(r));
        }
        if (runs.empty()) return true;
        Buf o; std::vector<size_t> offsetAt;
        {
            Scope m(o, cc("moof"));
            { Scope s(o, cc("mfhd")); w32(o, 0); w32(o, ++seq); }
            for (auto &r : runs) {
                Scope tf(o, cc("traf"));
                { Scope s(o, cc("tfhd")); w32(o, 0x020000); w32(o, r.t->id); }
                { Scope s(o, cc("tfdt")); w32(o, 1u << 24); w64(o, (uint64_t)r.base); }
                { Scope s(o, cc("trun")); w32(o, 0x000701); w32(o, (uint32_t)r.n); offsetAt.push_back(o.size()); w32(o, 0);
                  for (size_t i = 0; i < r.n; i++) { auto &sm = r.t->wait[i]; w32(o, r.d[i]); w32(o, (uint32_t)sm.data.size()); w32(o, r.t->video ? (sm.key ? 0x02000000u : 0x01010000u) : 0x02000000u); } }
            }
        }
        uint64_t off = o.size() + 8;
        for (size_t k = 0; k < runs.size(); k++) {
            size_t a = offsetAt[k]; for (int i = 0; i < 4; i++) o[a + i] = (uint8_t)((uint32_t)off >> (24 - 8 * i));
            for (size_t i = 0; i < runs[k].n; i++) off += runs[k].t->wait[i].data.size();
        }
        w32(o, (uint32_t)(8 + dataBytes)); w32(o, cc("mdat"));
        if (!put(o)) return false;
        for (auto &r : runs) { for (size_t i = 0; i < r.n; i++) if (!put(r.t->wait[i].data)) return false; r.t->wait.erase(r.t->wait.begin(), r.t->wait.begin() + (long)r.n); }
        fflush(f); ::fsyncf(f);
        if (ferror(f)) failed = true;
        return !failed;
    }

    // Writes the rest and closes the file. Returns false if anything couldn't be written.
    bool finish() {
        std::lock_guard<std::mutex> g(lock);
        if (!f) return false;
        bool ok = started && !failed && flush(true);
        ok = fclose(f) == 0 && ok; f = nullptr; return ok;
    }
};
} // namespace fmp4
