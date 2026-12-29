// Turns a fragmented MP4 (safe while recording: every finished piece is already playable)
// into an ordinary MP4, in place. Also repairs recordings cut off by a crash or power loss.
//
// The index is appended first; only then are 16 bytes near the start overwritten to switch
// the file over. Interrupted at any point, the file is still readable and can be redone.
#pragma once
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
#include <algorithm>
#ifdef _WIN32
#include <io.h>
#define FSEEK _fseeki64
#define FTELL _ftelli64
static inline bool ftrunc(FILE *f, int64_t n) { fflush(f); return _chsize_s(_fileno(f), n) == 0; }
static inline void fsyncf(FILE *f) { fflush(f); _commit(_fileno(f)); }
#else
#include <unistd.h>
#define FSEEK fseeko
#define FTELL ftello
static inline bool ftrunc(FILE *f, int64_t n) { fflush(f); return ftruncate(fileno(f), n) == 0; }
static inline void fsyncf(FILE *f) { fflush(f); fsync(fileno(f)); }
#endif

namespace mp4fix {
typedef std::vector<uint8_t> Buf;
enum Result { FIXED, ALREADY_PLAIN, NO_VIDEO, NOT_UNDERSTOOD, IO_ERROR };

static uint32_t r32(const uint8_t *p) { return (uint32_t)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }
static uint64_t r64(const uint8_t *p) { return (uint64_t)r32(p) << 32 | r32(p + 4); }
static void w32(Buf &b, uint32_t v) { for (int s = 24; s >= 0; s -= 8) b.push_back((uint8_t)(v >> s)); }
static void w64(Buf &b, uint64_t v) { w32(b, (uint32_t)(v >> 32)); w32(b, (uint32_t)v); }
static void put(Buf &b, const uint8_t *p, size_t n) { b.insert(b.end(), p, p + n); }
static uint32_t cc(const char *s) { return r32((const uint8_t *)s); }
struct Scope { // writes a box header and fills in its size at the end
    Buf &b; size_t at;
    Scope(Buf &b, uint32_t type) : b(b), at(b.size()) { w32(b, 0); w32(b, type); }
    ~Scope() { uint32_t n = (uint32_t)(b.size() - at); for (int i = 0; i < 4; i++) b[at + i] = (uint8_t)(n >> (24 - 8 * i)); }
};
struct Box { uint32_t type; const uint8_t *p, *body, *end; };
static bool kids(const uint8_t *p, const uint8_t *end, std::vector<Box> &out) {
    out.clear();
    while (end - p >= 8) {
        uint64_t n = r32(p); size_t h = 8;
        if (n == 1) { if (end - p < 16) return false; n = r64(p + 8); h = 16; }
        if (n == 0) n = end - p;
        if (n < h || n > (uint64_t)(end - p)) return false;
        out.push_back({r32(p + 4), p, p + h, p + n}); p += n;
    }
    return true;
}
static const Box *find(const std::vector<Box> &v, const char *t) { for (auto &b : v) if (b.type == cc(t)) return &b; return nullptr; }

struct Track {
    uint32_t id = 0, scale = 0, dDur = 0, dSize = 0, dFlags = 0;
    uint64_t dur = 0, delay = 0, skip = 0; bool ownEdit = false; double shift = 0; std::vector<uint64_t> off; uint32_t edits = 0; bool any = false, ctsAny = false, ctsNeg = false, nonSync = false;
    std::vector<uint32_t> size, d; std::vector<int32_t> cts; std::vector<uint8_t> sync;
    struct Chunk { uint64_t off, end; uint32_t n; }; std::vector<Chunk> chunk;
};

// mvhd / tkhd / mdhd with a new duration; switches to the 64-bit layout when needed.
static bool header(Buf &o, const Box &b, uint64_t dur) {
    size_t mid = b.type == cc("tkhd") ? 8 : 4; // track id + reserved, or timescale
    const uint8_t *p = b.body; if (b.end - p < 4) return false;
    int v = p[0]; size_t t = v ? 8 : 4;
    if ((size_t)(b.end - p) < 4 + t * 2 + mid + t) return false;
    uint64_t c = v ? r64(p + 4) : r32(p + 4), m = v ? r64(p + 12) : r32(p + 8);
    bool big = v || dur > 0xFFFFFFFEu;
    Scope s(o, b.type);
    o.push_back(big); put(o, p + 1, 3);
    if (big) { w64(o, c); w64(o, m); } else { w32(o, (uint32_t)c); w32(o, (uint32_t)m); }
    put(o, p + 4 + t * 2, mid);
    if (big) w64(o, dur); else w32(o, (uint32_t)dur);
    const uint8_t *rest = p + 4 + t * 3 + mid; put(o, rest, b.end - rest);
    return true;
}

static void tables(Buf &o, const Track &t) {
    size_t n = t.size.size();
    auto runs = [&](const char *type, int ver, auto get) {
        Scope s(o, cc(type)); w32(o, (uint32_t)ver << 24); size_t at = o.size(); w32(o, 0); uint32_t c = 0;
        for (size_t i = 0; i < n;) { size_t j = i; while (j < n && get(j) == get(i)) j++; w32(o, (uint32_t)(j - i)); w32(o, (uint32_t)get(i)); c++; i = j; }
        for (int i = 0; i < 4; i++) o[at + i] = (uint8_t)(c >> (24 - 8 * i));
    };
    runs("stts", 0, [&](size_t i) { return t.d[i]; });
    if (t.ctsAny) runs("ctts", t.ctsNeg, [&](size_t i) { return t.cts[i]; });
    if (t.nonSync) {
        Scope s(o, cc("stss")); w32(o, 0); w32(o, (uint32_t)std::count(t.sync.begin(), t.sync.end(), 1));
        for (size_t i = 0; i < n; i++) if (t.sync[i]) w32(o, (uint32_t)i + 1);
    }
    {
        Scope s(o, cc("stsc")); w32(o, 0); size_t at = o.size(); w32(o, 0); uint32_t c = 0, last = 0;
        for (size_t i = 0; i < t.chunk.size(); i++) if (t.chunk[i].n != last) { last = t.chunk[i].n; w32(o, (uint32_t)i + 1); w32(o, last); w32(o, 1); c++; }
        for (int i = 0; i < 4; i++) o[at + i] = (uint8_t)(c >> (24 - 8 * i));
    }
    { Scope s(o, cc("stsz")); w32(o, 0); w32(o, 0); w32(o, (uint32_t)n); for (auto v : t.size) w32(o, v); }
    { Scope s(o, cc("co64")); w32(o, 0); w32(o, (uint32_t)t.chunk.size()); for (auto &c : t.chunk) w64(o, c.off); }
}

static bool fragment(const Buf &m, uint64_t moofAt, uint64_t limit, std::vector<Track> &tr) {
    std::vector<Box> k, tk; if (!kids(m.data(), m.data() + m.size(), k)) return false;
    uint64_t prevEnd = moofAt;
    for (auto &f : k) if (f.type == cc("traf")) {
        if (!kids(f.body, f.end, tk)) return false;
        const Box *h = find(tk, "tfhd"); if (!h || h->end - h->body < 8) return false;
        uint32_t fl = r32(h->body) & 0xFFFFFF, id = r32(h->body + 4); const uint8_t *p = h->body + 8;
        size_t need = (fl & 1 ? 8 : 0) + (fl & 2 ? 4 : 0) + (fl & 8 ? 4 : 0) + (fl & 16 ? 4 : 0) + (fl & 32 ? 4 : 0);
        if ((size_t)(h->end - p) < need) return false;
        Track *t = nullptr; for (auto &x : tr) if (x.id == id) t = &x;
        if (!t) return false;
        uint64_t base = fl & 0x20000 ? moofAt : prevEnd; uint32_t dd = t->dDur, ds = t->dSize, df = t->dFlags;
        if (fl & 1) { base = r64(p); p += 8; }
        if (fl & 2) p += 4;
        if (fl & 8) { dd = r32(p); p += 4; }
        if (fl & 16) { ds = r32(p); p += 4; }
        if (fl & 32) { df = r32(p); p += 4; }
        if (const Box *b = find(tk, "tfdt")) {
            if (b->end - b->body < (b->body[0] ? 12 : 8)) return false;
            uint64_t at = b->body[0] ? r64(b->body + 4) : r32(b->body + 4);
            if (!t->any) t->delay = at;
            else if (at > t->delay + t->dur) { // a gap: hold the previous picture
                uint64_t gap = at - t->delay - t->dur; if (gap + t->d.back() > 0xFFFFFFFFu) return false;
                t->d.back() += (uint32_t)gap; t->dur += gap;
            }
        }
        uint64_t pos = base;
        for (auto &r : tk) if (r.type == cc("trun")) {
            const uint8_t *q = r.body; if (r.end - q < 8) return false;
            uint32_t rf = r32(q) & 0xFFFFFF, n = r32(q + 4), first = 0; int ver = q[0]; q += 8;
            size_t per = (rf & 0x100 ? 4 : 0) + (rf & 0x200 ? 4 : 0) + (rf & 0x400 ? 4 : 0) + (rf & 0x800 ? 4 : 0);
            if ((uint64_t)(r.end - q) < (rf & 1 ? 4 : 0) + (rf & 4 ? 4 : 0) + (uint64_t)per * n) return false;
            if (rf & 1) { pos = base + (int64_t)(int32_t)r32(q); q += 4; }
            if (rf & 4) { first = r32(q); q += 4; }
            uint64_t start = pos;
            for (uint32_t i = 0; i < n; i++) {
                uint32_t d = dd, s = ds, g = i == 0 && (rf & 4) ? first : df; int32_t c = 0;
                if (rf & 0x100) { d = r32(q); q += 4; }
                if (rf & 0x200) { s = r32(q); q += 4; }
                if (rf & 0x400) { g = r32(q); q += 4; }
                if (rf & 0x800) { c = (int32_t)r32(q); q += 4; }
                t->d.push_back(d); t->size.push_back(s); t->cts.push_back(c); t->dur += d; pos += s;
                bool sy = !(g & 0x10000); t->sync.push_back(sy); if (!sy) t->nonSync = true;
                if (c) t->ctsAny = true;
                if (c < 0 && ver) t->ctsNeg = true;
                t->any = true;
            }
            if (pos > limit || start < moofAt) return false;
            if (n) {
                if (!t->chunk.empty() && t->chunk.back().end == start && t->chunk.back().n < 64) { t->chunk.back().n += n; t->chunk.back().end = pos; }
                else t->chunk.push_back({start, pos, n});
            }
        }
        prevEnd = pos;
    }
    return true;
}

// Writes a complete "moov" index for the given tracks.
static bool build(const std::vector<Box> &top, std::vector<Track> &tr, Buf &o) {
    const Box *mh = find(top, "mvhd"); if (!mh || mh->end - mh->body < 24) return false;
    uint32_t ms = r32(mh->body + (mh->body[0] ? 20 : 12)); if (!ms) return false;
    auto toMovie = [&](uint64_t v, uint32_t s) { return (uint64_t)((long double)v * ms / s + .5L); };
    uint64_t longest = 0; for (auto &t : tr) longest = std::max(longest, toMovie(t.dur - t.skip + t.delay, t.scale));
    size_t ti = 0;
    {
        Scope sm(o, cc("moov"));
        for (auto &b : top) {
            if (b.type == cc("mvex")) continue;
            if (b.type == cc("mvhd")) { if (!header(o, b, longest)) return false; continue; }
            if (b.type != cc("trak")) { put(o, b.p, b.end - b.p); continue; }
            Track &t = tr[ti++]; if (!t.any) continue; // a track that never received anything
            Scope st(o, b.type); std::vector<Box> a, c, d, e; kids(b.body, b.end, a);
            uint64_t len = toMovie(t.dur - t.skip, t.scale), gap = toMovie(t.delay, t.scale);
            for (auto &x : a) {
                if (x.type == cc("tkhd")) {
                    if (!header(o, x, len + gap)) return false;
                    if (gap || t.ownEdit) { // starts late, or begins part-way into its first samples: keep it in sync
                        Scope s1(o, cc("edts")); Scope s2(o, cc("elst")); w32(o, 1u << 24); w32(o, gap ? 2 : 1);
                        if (gap) { w64(o, gap); w64(o, ~0ull); w32(o, 0x10000); }
                        w64(o, len); w64(o, t.skip); w32(o, 0x10000);
                    }
                } else if (x.type == cc("edts")) {
                    if (gap || t.ownEdit) continue;
                    // Keep the start offset, but give "whole track" (0) its real length.
                    Buf z(x.p, x.end);
                    if (z.size() >= 36 && r32(&z[12]) == cc("elst") && r32(&z[20]) == 1) {
                        uint64_t mt = z[16] ? (z.size() >= 48 ? r64(&z[32]) : 0) : r32(&z[28]);
                        Scope s1(o, cc("edts")); Scope s2(o, cc("elst")); w32(o, 1u << 24); w32(o, 1); w64(o, len); w64(o, mt); w32(o, 0x10000);
                    }
                } else if (x.type == cc("mdia")) {
                    Scope s1(o, x.type); if (!kids(x.body, x.end, c)) return false;
                    for (auto &y : c) {
                        if (y.type == cc("mdhd")) { if (!header(o, y, t.dur)) return false; continue; }
                        if (y.type != cc("minf")) { put(o, y.p, y.end - y.p); continue; }
                        Scope s2(o, y.type); if (!kids(y.body, y.end, d)) return false;
                        for (auto &z : d) {
                            if (z.type != cc("stbl")) { put(o, z.p, z.end - z.p); continue; }
                            Scope s3(o, z.type); if (!kids(z.body, z.end, e)) return false;
                            const Box *sd = find(e, "stsd"); if (!sd) return false;
                            put(o, sd->p, sd->end - sd->p); tables(o, t);
                        }
                    }
                } else put(o, x.p, x.end - x.p);
            }
        }
    }
    return true;
}

static Result finish(FILE *f) {
    FSEEK(f, 0, SEEK_END); uint64_t size = FTELL(f), at = 0, moovAt = 0, good = 0, moof = 0;
    Buf moov; std::vector<Track> tr; std::vector<Box> top, k; bool understood = true, got = false;
    auto load = [&](uint64_t a, uint64_t n, Buf &b) { b.resize(n); FSEEK(f, a, SEEK_SET); return fread(b.data(), 1, n, f) == n; };
    Buf part; uint64_t partAt = 0;
    while (at + 8 <= size) {
        uint8_t h[16] = {}; FSEEK(f, at, SEEK_SET); size_t got8 = fread(h, 1, 16, f); if (got8 < 8) break;
        uint64_t n = r32(h), hd = 8; uint32_t type = r32(h + 4);
        if (n == 1) { n = r64(h + 8); hd = 16; }
        if (n < hd || at + n > size || at + n < at) break; // cut off here
        if (type == cc("moov")) {
            if (got) break; // index from an interrupted earlier repair
            if (n > 64u << 20 || !load(at, n, moov)) return NOT_UNDERSTOOD;
            moovAt = at; got = true;
            if (!kids(moov.data() + hd, moov.data() + n, top)) return NOT_UNDERSTOOD;
            const Box *mv = find(top, "mvex"); if (!mv) return ALREADY_PLAIN;
            for (auto &b : top) if (b.type == cc("trak")) {
                Track t; std::vector<Box> a; if (!kids(b.body, b.end, a)) return NOT_UNDERSTOOD;
                const Box *th = find(a, "tkhd"), *md = find(a, "mdia"); if (!th || !md) return NOT_UNDERSTOOD;
                if (th->end - th->body < 24) return NOT_UNDERSTOOD;
                t.id = r32(th->body + (th->body[0] ? 20 : 12));
                if (!kids(md->body, md->end, a)) return NOT_UNDERSTOOD;
                const Box *mh = find(a, "mdhd"); if (!mh || mh->end - mh->body < 24) return NOT_UNDERSTOOD;
                t.scale = r32(mh->body + (mh->body[0] ? 20 : 12)); if (!t.scale) return NOT_UNDERSTOOD;
                tr.push_back(t);
            }
            kids(mv->body, mv->end, k);
            for (auto &b : k) if (b.type == cc("trex") && b.end - b.body >= 24)
                for (auto &t : tr) if (t.id == r32(b.body + 4)) { t.dDur = r32(b.body + 12); t.dSize = r32(b.body + 16); t.dFlags = r32(b.body + 20); }
        } else if (type == cc("moof") && got) {
            if (n > 64u << 20 || hd != 8 || !load(at + 8, n - 8, part)) return NOT_UNDERSTOOD;
            partAt = at; moof = 1;
        } else if (type == cc("mdat") && moof) {
            if (!fragment(part, partAt, at + n, tr)) { understood = false; break; }
            good = at + n; moof = 0;
        }
        at += n;
    }
    if (!got) return size < 8 ? NO_VIDEO : NOT_UNDERSTOOD;
    if (!understood) return NOT_UNDERSTOOD;
    if (!good) return NO_VIDEO;
    if (moov.size() < 16) return NOT_UNDERSTOOD;

    Buf o; if (!build(top, tr, o)) return NOT_UNDERSTOOD;
    if (good < size && !ftrunc(f, good)) return IO_ERROR;
    FSEEK(f, good, SEEK_SET);
    if (fwrite(o.data(), 1, o.size(), f) != o.size()) { ftrunc(f, good); return IO_ERROR; }
    fsyncf(f);
    if (ferror(f)) { clearerr(f); ftrunc(f, good); return IO_ERROR; }
    Buf h; w32(h, 1); w32(h, cc("mdat")); w64(h, good - moovAt); // everything before the index becomes plain data
    FSEEK(f, moovAt, SEEK_SET);
    if (fwrite(h.data(), 1, 16, f) != 16) return IO_ERROR;
    fsyncf(f);
    return ferror(f) ? IO_ERROR : FIXED;
}

// ---- trimming: copies the wanted samples to a new file, without re-encoding
struct Movie { Buf moov, ftyp; std::vector<Box> top; std::vector<Track> tr; int video = -1; double length = 0; std::vector<double> keys; };

static bool openMovie(FILE *f, Movie &m) {
    FSEEK(f, 0, SEEK_END); uint64_t size = FTELL(f), at = 0; bool got = false;
    while (at + 8 <= size) {
        uint8_t h[16] = {}; FSEEK(f, at, SEEK_SET); if (fread(h, 1, 16, f) < 8) break;
        uint64_t n = r32(h), hd = 8; if (n == 1) { n = r64(h + 8); hd = 16; } if (n == 0) n = size - at; if (n < hd || at + n > size) break; uint32_t ty = r32(h + 4);
        if (ty == cc("moov") || (ty == cc("ftyp") && n < 4096)) { if (n > 256u << 20) return false; Buf &b = ty == cc("moov") ? m.moov : m.ftyp; b.resize(n); FSEEK(f, at, SEEK_SET); if (fread(b.data(), 1, n, f) != n) return false; if (ty == cc("moov")) { got = true; if (!kids(b.data() + hd, b.data() + n, m.top)) return false; } }
        at += n;
    }
    if (!got || find(m.top, "mvex")) return false;
    const Box *mv = find(m.top, "mvhd"); if (!mv || mv->end - mv->body < 24) return false; uint32_t ms = r32(mv->body + (mv->body[0] ? 20 : 12)); if (!ms) return false;
    for (auto &b : m.top) if (b.type == cc("trak")) {
        Track t; std::vector<Box> a, c, d, e; if (!kids(b.body, b.end, a)) return false; const Box *md = find(a, "mdia"), *ed = find(a, "edts"); if (!md || !kids(md->body, md->end, c)) return false;
        const Box *mh = find(c, "mdhd"), *hh = find(c, "hdlr"), *mi = find(c, "minf"); if (!mh || !hh || !mi || mh->end - mh->body < 24 || hh->end - hh->body < 12) return false;
        t.scale = r32(mh->body + (mh->body[0] ? 20 : 12)); if (!t.scale || !kids(mi->body, mi->end, d)) return false; const Box *sb = find(d, "stbl"); if (!sb || !kids(sb->body, sb->end, e)) return false;
        auto tab = [&](const char *n, size_t head, size_t each, uint32_t &cnt) -> const uint8_t * { const Box *x = find(e, n); cnt = 0; if (!x || (size_t)(x->end - x->body) < head) return nullptr; cnt = r32(x->body + head - 4); return (uint64_t)(x->end - x->body) < head + (uint64_t)each * cnt ? nullptr : x->body + head; };
        uint32_t n, k; const Box *sz = find(e, "stsz"); if (!sz || sz->end - sz->body < 12) return false; uint32_t fix = r32(sz->body + 4); n = r32(sz->body + 8); if (!fix && (uint64_t)(sz->end - sz->body) < 12 + 4ull * n) return false; if (n > 50000000) return false;
        for (uint32_t i = 0; i < n; i++) t.size.push_back(fix ? fix : r32(sz->body + 12 + 4 * i));
        const uint8_t *p = tab("stts", 8, 8, k); if (!p && n) return false; for (uint32_t i = 0; i < k; i++) for (uint32_t j = r32(p + 8 * i); j && t.d.size() < n; j--) t.d.push_back(r32(p + 8 * i + 4)); if (t.d.size() != n) return false;
        p = tab("ctts", 8, 8, k); if (p) for (uint32_t i = 0; i < k; i++) for (uint32_t j = r32(p + 8 * i); j && t.cts.size() < n; j--) t.cts.push_back((int32_t)r32(p + 8 * i + 4)); t.cts.resize(n);
        p = tab("stss", 8, 4, k); t.sync.assign(n, p ? 0 : 1); t.nonSync = p != nullptr; for (uint32_t i = 0; p && i < k; i++) { uint32_t q = r32(p + 4 * i); if (q && q <= n) t.sync[q - 1] = 1; }
        bool big = find(e, "co64"); uint32_t nc, ns; const uint8_t *co = big ? tab("co64", 8, 8, nc) : tab("stco", 8, 4, nc), *sc = tab("stsc", 8, 12, ns); if (n && (!co || !sc || !ns)) return false;
        uint32_t i = 0; for (uint32_t ch = 0, q = 0; ch < nc && i < n; ch++) { while (q + 1 < ns && r32(sc + 12 * (q + 1)) <= ch + 1) q++; uint64_t o = big ? r64(co + 8 * ch) : r32(co + 4 * ch); for (uint32_t j = r32(sc + 12 * q + 4); j && i < n; j--) { t.off.push_back(o); if (o + t.size[i] > size) return false; o += t.size[i++]; } }
        if (i != n) return false;
        if (ed && ed->end - ed->body >= 16 && r32(ed->body + 4) == cc("elst")) { const uint8_t *q = ed->body + 8, *end = ed->end; bool v1 = q[0]; uint32_t cnt = r32(q + 4); t.edits = cnt; q += 8; size_t each = v1 ? 20 : 12; for (uint32_t j = 0; j < cnt && (size_t)(end - q) >= each; j++, q += each) { double len = v1 ? (double)r64(q) : r32(q); int64_t mt = v1 ? (int64_t)r64(q + 8) : (int32_t)r32(q + 4); if (mt < 0) t.shift += len / ms; else { t.shift -= (double)mt / t.scale; break; } } }
        bool vid = r32(hh->body + 8) == cc("vide"); uint64_t dt = 0; if (vid && m.video < 0) m.video = (int)m.tr.size();
        for (uint32_t j = 0; j < n; j++) { if (vid && t.sync[j] && m.video == (int)m.tr.size()) m.keys.push_back((double)(dt + t.cts[j]) / t.scale + t.shift); dt += t.d[j]; }
        t.any = n > 0; m.length = std::max(m.length, (double)dt / t.scale + t.shift); m.tr.push_back(std::move(t));
    }
    return m.video >= 0 && !m.keys.empty();
}

// Keeps a..b seconds. The start moves back to the nearest complete picture ("key frame").
template <class P> static bool trim(FILE *in, FILE *out, Movie &m, double a, double b, P progress, double *start = nullptr) {
    double t0 = m.keys[0]; for (double k : m.keys) if (k <= a + .001) t0 = k; if (start) *start = t0;
    struct Sel { size_t i = 0, end = 0; std::vector<double> at; }; std::vector<Sel> sel(m.tr.size()); std::vector<Track> nt(m.tr.size()); uint64_t total = 0, done = 0;
    for (size_t q = 0; q < m.tr.size(); q++) {
        Track &t = m.tr[q], &o = nt[q]; Sel &s = sel[q]; size_t n = t.size.size(); bool vid = (int)q == m.video; uint64_t dt = 0; s.at.resize(n); size_t first = n, last = 0;
        for (size_t i = 0; i < n; i++) { double x = (double)dt / t.scale + t.shift, pts = x + (double)t.cts[i] / t.scale, e = x + (double)t.d[i] / t.scale; s.at[i] = x; dt += t.d[i]; if (vid ? t.sync[i] && fabs(pts - t0) < .0005 : e > t0 + .0005) first = std::min(first, i); if (pts < b - .0005) last = i + 1; }
        o.id = t.id; o.scale = t.scale; o.ownEdit = true; o.nonSync = t.nonSync; if (!vid && first < n && first > 0) first--; // one extra sound frame lets the decoder settle; it is not played
        if (first >= last) { s.i = s.end = 0; if (vid) return false; continue; }
        s.i = first; s.end = last; double off = s.at[first] - t0; if (off > 0) o.delay = (uint64_t)(off * t.scale + .5); else o.skip = (uint64_t)(-off * t.scale + .5);
        for (size_t i = first; i < last; i++) { o.size.push_back(t.size[i]); o.d.push_back(t.d[i]); o.cts.push_back(t.cts[i]); o.sync.push_back(t.sync[i]); o.dur += t.d[i]; if (t.cts[i]) o.ctsAny = true; if (t.cts[i] < 0) o.ctsNeg = true; total += t.size[i]; }
        if (o.skip >= o.dur) return false;
        o.any = true;
    }
    if (!m.ftyp.empty() && fwrite(m.ftyp.data(), 1, m.ftyp.size(), out) != m.ftyp.size()) return false;
    uint64_t md = m.ftyp.size(), pos = md + 16; Buf h; w32(h, 1); w32(h, cc("mdat")); w64(h, 0); if (fwrite(h.data(), 1, 16, out) != 16) return false;
    Buf buf; while (true) {
        int q = -1; for (size_t i = 0; i < sel.size(); i++) if (sel[i].i < sel[i].end && (q < 0 || sel[i].at[sel[i].i] < sel[q].at[sel[q].i])) q = (int)i; if (q < 0) break;
        Sel &s = sel[q]; Track &t = m.tr[q]; double until = s.at[s.i] + .5; uint64_t start = pos; uint32_t n = 0;
        while (s.i < s.end && s.at[s.i] < until) { uint64_t o = t.off[s.i], len = 0; size_t j = s.i; while (j < s.end && s.at[j] < until && t.off[j] == o + len && len < 8u << 20) len += t.size[j++]; buf.resize(len); FSEEK(in, o, SEEK_SET); if (fread(buf.data(), 1, len, in) != len || fwrite(buf.data(), 1, len, out) != len) return false; n += (uint32_t)(j - s.i); s.i = j; pos += len; done += len; }
        nt[q].chunk.push_back({start, pos, n}); if (!progress(total ? (double)done / total : 1)) return false;
    }
    Buf o; if (!build(m.top, nt, o) || fwrite(o.data(), 1, o.size(), out) != o.size()) return false;
    Buf z; w64(z, pos - md); FSEEK(out, md + 8, SEEK_SET); if (fwrite(z.data(), 1, 8, out) != 8) return false; fsyncf(out); return !ferror(out);
}

// ---- chapters: bookmarks that video players list and jump to
struct Chapter { double at; std::string name; };
static std::vector<Chapter> bookmarks(const std::vector<long long> &t) { // 100 ns units
    std::vector<Chapter> c; if (t.empty() || t[0] > 5000000) c.push_back({0, "Start"}); int n = 0; for (long long k : t) c.push_back({k / 1e7, "Bookmark " + std::to_string(++n)}); return c;
}
static std::vector<Chapter> chapters(const std::vector<Box> &moov) {
    std::vector<Chapter> c; std::vector<Box> k; const Box *u = find(moov, "udta"); if (!u || !kids(u->body, u->end, k)) return c;
    const Box *b = find(k, "chpl"); if (!b || b->end - b->body < 9) return c;
    const uint8_t *p = b->body + 4 + (b->body[0] ? 4 : 0); int n = *p++;
    while (n-- && b->end - p >= 9) { uint64_t t = r64(p); int l = p[8]; p += 9; if (b->end - p < l) break; c.push_back({t / 1e7, std::string((const char *)p, l)}); p += l; }
    return c;
}
static bool swapIndex(FILE *f, uint64_t size, uint64_t oldAt, const Buf &o) {
    FSEEK(f, size, SEEK_SET); if (fwrite(o.data(), 1, o.size(), f) != o.size()) { clearerr(f); ftrunc(f, size); return false; }
    fsyncf(f); if (ferror(f)) { clearerr(f); ftrunc(f, size); return false; }
    FSEEK(f, oldAt + 4, SEEK_SET); if (fwrite("free", 1, 4, f) != 4) return false; fsyncf(f); return !ferror(f);
}
// Writes a new index with these chapters at the end of the file, then retires the old one. The file plays at every moment.
static bool setChapters(FILE *f, const std::vector<Chapter> &c) {
    FSEEK(f, 0, SEEK_END); uint64_t size = FTELL(f), at = 0, moovAt = 0; Buf old;
    while (at + 8 <= size) {
        uint8_t h[16] = {}; FSEEK(f, at, SEEK_SET); if (fread(h, 1, 16, f) < 8) break;
        uint64_t n = r32(h), hd = 8; if (n == 1) { n = r64(h + 8); hd = 16; } if (n < hd || at + n > size || at + n < at) return false;
        if (r32(h + 4) == cc("moov")) { if (hd != 8 || n > 256u << 20) return false; old.resize(n); moovAt = at; FSEEK(f, at, SEEK_SET); if (fread(old.data(), 1, n, f) != n) return false; break; }
        at += n;
    }
    std::vector<Box> top, k; if (old.empty() || !kids(old.data() + 8, old.data() + old.size(), top) || find(top, "mvex")) return false;
    Buf o; {
        Scope m(o, cc("moov")); for (auto &b : top) if (b.type != cc("udta")) put(o, b.p, b.end - b.p);
        Scope u(o, cc("udta")); if (const Box *b = find(top, "udta")) if (kids(b->body, b->end, k)) for (auto &x : k) if (x.type != cc("chpl")) put(o, x.p, x.end - x.p);
        if (!c.empty()) { Scope s(o, cc("chpl")); w32(o, 1u << 24); w32(o, 0); size_t n = std::min<size_t>(255, c.size()); o.push_back((uint8_t)n); for (size_t i = 0; i < n; i++) { w64(o, (uint64_t)(std::max(0., c[i].at) * 1e7 + .5)); size_t l = std::min<size_t>(255, c[i].name.size()); o.push_back((uint8_t)l); put(o, (const uint8_t *)c[i].name.data(), l); } }
    }
    return swapIndex(f, size, moovAt, o);
}

// ---- picture timing
// Windows writes a crash-safe file in small pieces without noting when each piece starts. A picture's length is worked out
// from the next one, but the last picture of a piece only gets the standard length, so whenever pictures were skipped just
// there, that time is lost and the picture runs further and further ahead of the sound. The recorder therefore keeps its
// own list of when each picture was taken, and the finished file is given those times.
static double soundEnd(const Movie &m) { for (size_t i = 0; i < m.tr.size(); i++) if ((int)i != m.video && m.tr[i].any) { uint64_t d = 0; for (auto x : m.tr[i].d) d += x; return (double)d / m.tr[i].scale + m.tr[i].shift; } return 0; }
static double pictureEnd(const Movie &m) { const Track &t = m.tr[m.video]; uint64_t d = 0; for (auto x : t.d) d += x; return (double)d / t.scale; }
// Seconds by which the picture ends before the sound, when that looks like time lost in this way. Otherwise 0.
static double lostTime(const Movie &m) {
    if (m.video < 0 || m.tr[m.video].edits > 1 || m.tr[m.video].size.size() < 30) return 0;
    double s = soundEnd(m), p = pictureEnd(m), k = s - p; return k > .4 && k > s * .003 && k < s * .5 ? k : 0;
}
// when: the time each picture was taken, in seconds, or empty if that is not known (recordings from before 2.7.1): the lost
// time is then shared out over the joins between pieces, most where most pictures were skipped. end: when the recording ended,
// or 0: when the sound does. whole: the recording ended normally, so the file and the list end with the same picture.
static bool retime(FILE *f, const std::vector<double> &taken, double end = 0, bool whole = true) {
    Movie m; if (!openMovie(f, m)) return false; std::vector<double> when = taken;
    Track &v = m.tr[m.video]; size_t n = v.size.size(), w = when.size(); if (v.edits > 1 || !n) return false;
    std::vector<int64_t> pts(n), dts(n); std::vector<uint32_t> piece(n), order(n); int64_t at = 0;
    for (size_t i = 0; i < n; i++) { dts[i] = at; pts[i] = at + v.cts[i]; at += v.d[i]; order[i] = (uint32_t)i; piece[i] = i ? piece[i - 1] + (v.off[i] != v.off[i - 1] + v.size[i - 1]) : 0; }
    std::stable_sort(order.begin(), order.end(), [&](uint32_t a, uint32_t b) { return pts[a] < pts[b]; });
    std::vector<double> to(n); std::vector<char> join(n); uint32_t top = piece[order[0]]; size_t joins = 0; // in the order they are shown
    for (size_t k = 1; k < n; k++) if (piece[order[k]] > top) { top = piece[order[k]]; join[k] = 1; joins++; }
    auto old = [&](size_t k) { return (double)(pts[order[k]] - pts[order[0]]) / v.scale; };
    double sound = soundEnd(m);
    if (w) {
        if (w < n && (whole || w < 2)) return false; // more pictures than were taken
        while (when.size() < n) when.push_back(when.back() + (when.back() - when[0]) / (double)(when.size() - 1)); // the list was cut off a moment before the file
        w = when.size();
        size_t extra = 0; std::vector<size_t> pick(n);
        for (int pass = 0; pass < 2; pass++) { // the encoder can leave pictures out: follow the spacing inside each piece, then share out what remains
            size_t j = 0, b = 0, given = 0; pick[0] = 0;
            for (size_t k = 1; k < n; k++) {
                size_t room = w - (n - k); j++; // how far ahead this picture can be, leaving one for each that follows
                if (join[k]) { b++; size_t due = joins ? (size_t)((unsigned long long)extra * b / joins) : 0; j += due - given; given = due; }
                else if (w > n) { double gap = old(k) - old(k - 1), half = .5 * gap; while (j < room && when[j] - when[pick[k - 1]] < gap - std::min(half, .004)) j++; }
                pick[k] = j = std::min(j, room);
            }
            if (!whole || w == n || j + 1 >= w) break;
            extra = w - 1 - j;
        }
        for (size_t k = 0; k < n; k++) to[k] = when[pick[k]];
    } else {
        double lost = lostTime(m); if (lost <= 0) return true;
        uint32_t least = ~0u; for (size_t k = 1; k < n; k++) if (!join[k]) { int64_t g = pts[order[k]] - pts[order[k - 1]]; if (g > 0) least = (uint32_t)std::min<int64_t>(least, g); }
        // How much was skipped around each picture: running total of the time beyond the shortest spacing
        std::vector<double> sum(n + 1); for (size_t k = 0; k < n; k++) sum[k + 1] = sum[k] + (k && !join[k] ? std::max(0., (double)(pts[order[k]] - pts[order[k - 1]]) - least) : 0);
        std::vector<double> part(n); double all = 0; const size_t R = 60;
        for (size_t k = 1; k < n; k++) if (join[k] || !joins) { size_t a = k > R ? k - R : 0, b = std::min(n, k + R); part[k] = (sum[b] - sum[a]) / (double)(b - a) + least * .02; all += part[k]; }
        if (all <= 0) return false;
        double add = 0; for (size_t k = 0; k < n; k++) { add += lost * part[k] / all; to[k] = old(k) + add; }
        // Sound and picture were written to the file as they came, so the sound stored before a piece also tells the time, roughly.
        // Its slow drift from the estimate is taken out; its jitter is not worth following.
        const Track *s = nullptr; for (size_t i = 0; i < m.tr.size(); i++) if ((int)i != m.video && m.tr[i].any) { s = &m.tr[i]; break; }
        std::vector<size_t> pk; std::vector<double> r, sm; if (s) { size_t a = 0; uint64_t t = 0; for (size_t k = 0; k < n; k++) if (!k || join[k]) { while (a < s->off.size() && s->off[a] < v.off[order[k]]) t += s->d[a++]; pk.push_back(k); r.push_back((double)t / s->scale - to[k]); } }
        size_t q = r.size(); const size_t H = 40; if (q > 4 * H) {
            std::vector<double> c(q + 1); for (size_t i = 0; i < q; i++) c[i + 1] = c[i] + r[i]; double rough = 0;
            for (size_t i = 0; i < q; i++) { size_t h = std::min({H, i, q - 1 - i}); sm.push_back((c[i + h + 1] - c[i - h]) / (double)(2 * h + 1)); rough += fabs(r[i] - sm[i]); }
            double c0 = (c[H + 1] - c[1]) / H, c1 = (c[q] - c[q - H]) / H;
            if (rough / q < .5 && fabs(c1 - c0) < 2) for (size_t i = 0, k = 0; i < q; i++) { double u = (double)i / (q - 1), x = sm[i] - c0 - (c1 - c0) * u, edge = std::min(1., std::min(i, q - 1 - i) / (double)H); for (; k < n && (i + 1 == q || k < pk[i + 1]); k++) to[k] += x * edge; }
        }
    }
    if (!w) { double least = .5 * v.d[0] / v.scale; for (size_t k = 1; k < n; k++) least = std::min(least, std::max(.004, .5 * (old(k) - old(k - 1)))); for (size_t k = 1; k < n; k++) to[k] = std::max(to[k], to[k - 1] + least); }
    if (end <= 0) end = sound;
    to[0] = 0; // the first picture is shown from the start
    for (size_t k = 1; k < n; k++) to[k] = std::max(to[k], to[k - 1] + 1. / v.scale);
    std::vector<int64_t> tick(n); for (size_t k = 0; k < n; k++) { tick[k] = (int64_t)llround(to[k] * v.scale); if (k && tick[k] <= tick[k - 1]) tick[k] = tick[k - 1] + 1; }
    int64_t lead = 0, stop = std::max<int64_t>(tick[n - 1] + 1, llround(end * v.scale)); std::vector<uint32_t> d(n); std::vector<int32_t> cts(n); std::vector<uint32_t> rank(n); for (size_t k = 0; k < n; k++) rank[order[k]] = (uint32_t)k;
    for (size_t i = 0; i < n; i++) lead = std::max(lead, tick[i] - tick[rank[i]]); // pictures stored out of order: decoding starts this much before showing
    v.dur = 0; v.ctsAny = v.ctsNeg = false;
    for (size_t i = 0; i < n; i++) { int64_t len = (i + 1 < n ? tick[i + 1] : stop + lead) - tick[i], c = tick[rank[i]] - tick[i] + lead; if (len > 0xFFFFFFFFll || c > INT32_MAX || c < INT32_MIN) return false; d[i] = (uint32_t)len; cts[i] = (int32_t)c; v.dur += d[i]; if (c) v.ctsAny = true; if (c < 0) v.ctsNeg = true; }
    if (d == v.d && cts == v.cts) return true;
    v.d = d; v.cts = cts; v.skip = lead; v.ownEdit = lead || v.edits;
    for (Track &t : m.tr) { if (&t != &v) { t.dur = 0; for (size_t i = 0; i < t.d.size(); i++) { t.dur += t.d[i]; if (t.cts[i]) t.ctsAny = true; if (t.cts[i] < 0) t.ctsNeg = true; } if (t.edits > 1) return false; }
        t.chunk.clear(); for (size_t i = 0; i < t.size.size(); i++) { if (!t.chunk.empty() && t.chunk.back().end == t.off[i]) { t.chunk.back().n++; t.chunk.back().end += t.size[i]; } else t.chunk.push_back({t.off[i], t.off[i] + t.size[i], 1}); } }
    FSEEK(f, 0, SEEK_END); uint64_t size = FTELL(f), p = 0, moovAt = 0; while (p + 8 <= size) { uint8_t h[16] = {}; FSEEK(f, p, SEEK_SET); if (fread(h, 1, 16, f) < 8) return false; uint64_t z = r32(h); if (z == 1) z = r64(h + 8); if (z < 8) return false; if (r32(h + 4) == cc("moov")) { if (r32(h) == 1) return false; moovAt = p; break; } p += z; }
    Buf o; if (!moovAt || !build(m.top, m.tr, o)) return false; return swapIndex(f, size, moovAt, o);
}
} // namespace mp4fix
