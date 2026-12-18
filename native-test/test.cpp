// Checks the recorder's file writer with real H.264 and AAC, the way MediaCodec hands them over:
// writes a fragmented MP4, makes it ordinary with qc_finish, cuts one off mid-piece and repairs it,
// and trims. ffprobe then checks every file. Build: see run.sh
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>
#include "fmp4.h"
#include "include/ccore.h"

static std::vector<uint8_t> load(const char *p) { FILE *f = fopen(p, "rb"); std::vector<uint8_t> b; if (!f) return b; fseek(f, 0, SEEK_END); b.resize(ftell(f)); fseek(f, 0, SEEK_SET); fread(b.data(), 1, b.size(), f); fclose(f); return b; }

struct Frame { std::vector<uint8_t> annexB; bool key; };

int main(int argc, char **argv) {
    std::string out = argc > 1 ? argv[1] : "out";
    auto v = load("v.h264"), a = load("a.aac");
    if (v.empty() || a.empty()) { puts("no input"); return 1; }
    // Pictures: split at access unit delimiters. The config (SPS+PPS) goes separately, as csd-0/csd-1 do.
    std::vector<uint8_t> csd; std::vector<Frame> frames; Frame cur{{}, false};
    fmp4::nals(v.data(), v.size(), [&](const uint8_t *p, size_t n) {
        int t = p[0] & 31; static const uint8_t sc[4] = {0, 0, 0, 1};
        if (t == 9) { if (!cur.annexB.empty()) frames.push_back(cur); cur = {{}, false}; return; }
        if (t == 7 || t == 8) { if (csd.size() < 200) { csd.insert(csd.end(), sc, sc + 4); csd.insert(csd.end(), p, p + n); } return; }
        if (t == 6) return;
        if (t == 5) cur.key = true;
        cur.annexB.insert(cur.annexB.end(), sc, sc + 4); cur.annexB.insert(cur.annexB.end(), p, p + n);
    });
    if (!cur.annexB.empty()) frames.push_back(cur);
    // Sound: ADTS frames, header removed.
    std::vector<std::vector<uint8_t>> aac; uint8_t asc[2] = {0, 0};
    for (size_t i = 0; i + 7 <= a.size();) {
        if (a[i] != 0xFF || (a[i + 1] & 0xF0) != 0xF0) { puts("bad adts"); return 1; }
        size_t len = ((a[i + 3] & 3) << 11) | (a[i + 4] << 3) | (a[i + 5] >> 5), hl = (a[i + 1] & 1) ? 7 : 9;
        int prof = (a[i + 2] >> 6) + 1, sr = (a[i + 2] >> 2) & 15, ch = ((a[i + 2] & 1) << 2) | (a[i + 3] >> 6);
        asc[0] = (uint8_t)(prof << 3 | sr >> 1); asc[1] = (uint8_t)((sr & 1) << 7 | ch << 3);
        aac.emplace_back(a.begin() + i + hl, a.begin() + i + len); i += len;
    }
    printf("%zu pictures, %zu sound frames, csd %zu bytes\n", frames.size(), aac.size(), csd.size());

    for (int crash = 0; crash < 2; crash++) {
        std::string path = out + (crash ? "-cut.mp4" : ".mp4"); remove(path.c_str());
        fmp4::Writer w; if (!w.open(path.c_str())) { puts("open"); return 1; }
        int vt = w.addVideo(720, 1280, csd.data(), csd.size()), at = w.addAudio(48000, 2, asc, 2, 96000);
        if (vt < 0 || at < 0) { puts("tracks"); return 1; }
        int64_t base = 5000000000LL; // like System.nanoTime()/1000
        // Sound starts 0.3 s before the first picture, as it can on a phone.
        if (!w.start(base)) { puts("start"); return 1; }
        size_t ai = 0;
        for (size_t i = 0; i < frames.size(); i++) {
            int64_t vus = base + (int64_t)i * 1000000 / 30;
            while (ai < aac.size() && base - 300000 + (int64_t)ai * 1024 * 1000000 / 48000 <= vus) { int64_t aus = base - 300000 + (int64_t)ai * 1024 * 1000000 / 48000; w.sample(at, aac[ai].data(), aac[ai].size(), aus, true); ai++; }
            if (!w.sample(vt, frames[i].annexB.data(), frames[i].annexB.size(), vus, frames[i].key)) { puts("sample"); return 1; }
            if (crash && i == frames.size() * 2 / 3) { // pull the plug: keep what is on disk, plus half a piece of junk
                fflush(w.f); long size = ftell(w.f); FILE *j = w.f; w.f = nullptr; fclose(j);
                FILE *g = fopen(path.c_str(), "ab"); std::vector<uint8_t> junk(5000, 0x33); uint8_t hd[8] = {0, 0, 0x40, 0, 'm', 'o', 'o', 'f'}; fwrite(hd, 1, 8, g); fwrite(junk.data(), 1, junk.size(), g); fclose(g);
                printf("cut at %ld bytes\n", size); break;
            }
        }
        if (!crash && !w.finish()) { puts("finish"); return 1; }
        int r = qc_finish(path.c_str()); printf("%s: qc_finish = %d\n", path.c_str(), r); if (r != 0) return 1;
        if (qc_finish(path.c_str()) != 1) { puts("second finish should say already plain"); return 1; }
    }
    qc_movie *m = qc_open((out + ".mp4").c_str()); if (!m) { puts("qc_open"); return 1; }
    printf("length %.3f, %d key pictures, first %.3f\n", qc_length(m), qc_key_count(m), qc_key(m, 0));
    std::string tp = out + "-trim.mp4"; remove(tp.c_str());
    int ok = qc_trim(m, tp.c_str(), 2.5, 5.5); qc_close(m); printf("trim = %d\n", ok);
    return ok == 1 ? 0 : 1;
}
