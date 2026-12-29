// Cisco's own build of OpenH264. Cisco pays the H.264 patent licence for the copies it hands out itself, so QuantiClip
// never carries one: the person chooses to download it, and can turn it off again. Without it, videos are saved as VP9.
#pragma once
#include <bzlib.h>
#include <dlfcn.h>
#include <gio/gio.h>
#include <wels/codec_api.h>
#include "base.h"
#ifndef CODEC_HOST
#define CODEC_HOST "ciscobinary.openh264.org"
#define CODEC_FILE "libopenh264-2.4.1-linux64.7.so"
#define CODEC_SUM "ca413853d99d960ebcd5ae5b4c65a85bb2b5598e9042e64700a9f4b737ca3a3f" // of the .bz2; the same one Debian and Ubuntu check
#endif
static void onMain(std::function<void()> f);
struct Cisco {
    std::mutex m; void *so = nullptr; decltype(&WelsCreateSVCEncoder) newEnc = nullptr; decltype(&WelsDestroySVCEncoder) endEnc = nullptr; decltype(&WelsCreateDecoder) newDec = nullptr; decltype(&WelsDestroyDecoder) endDec = nullptr; std::atomic<bool> busy{false};
    static string dir() { return string(g_get_user_data_dir()) + "/quanticlip"; } static string path() { return dir() + "/" CODEC_FILE; }
    bool have() { return exists(path()); } bool on() { return conf.num("H264", 0) && have(); }
    bool load() { // only while it is turned on
        std::lock_guard<std::mutex> l(m); if (!on()) return false; if (so) return true; void *p = dlopen(path().c_str(), RTLD_NOW | RTLD_LOCAL); if (!p) { g_warning("H.264: %s", dlerror()); return false; }
        newEnc = (decltype(newEnc))dlsym(p, "WelsCreateSVCEncoder"); endEnc = (decltype(endEnc))dlsym(p, "WelsDestroySVCEncoder"); newDec = (decltype(newDec))dlsym(p, "WelsCreateDecoder"); endDec = (decltype(endDec))dlsym(p, "WelsDestroyDecoder"); if (!newEnc || !endEnc || !newDec || !endDec) { dlclose(p); return false; } so = p; return true;
    }
    static string get() { // empty when it worked. Cisco serves the file over plain HTTP; the checksum is what makes it safe.
        GSocketConnection *s = nullptr; for (gboolean proxy : {TRUE, FALSE}) if (!s) { GError *e = 0; GSocketClient *c = g_socket_client_new(); g_socket_client_set_timeout(c, 20); g_socket_client_set_enable_proxy(c, proxy); s = g_socket_client_connect_to_host(c, CODEC_HOST, 80, 0, &e); g_object_unref(c); if (e) { g_warning("H.264 download%s: %s", proxy ? "" : " without a proxy", e->message); g_error_free(e); } } if (!s) return "Cisco's server can't be reached. Check the internet connection.";
        string q = "GET /" CODEC_FILE ".bz2 HTTP/1.0\r\nHost: " CODEC_HOST "\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n", r; gsize n; char b[16384]; bool ok = g_output_stream_write_all(g_io_stream_get_output_stream(G_IO_STREAM(s)), q.data(), q.size(), &n, 0, 0); gssize k; while (ok && r.size() < (8u << 20) && (k = g_input_stream_read(g_io_stream_get_input_stream(G_IO_STREAM(s)), b, sizeof b, 0, 0)) > 0) r.append(b, (size_t)k); g_object_unref(s);
        size_t h = r.find("\r\n\r\n"); if (h == string::npos || r.compare(0, 5, "HTTP/") || r.compare(8, 5, " 200 ")) return "Cisco's server didn't hand over the file. Try again later."; r.erase(0, h + 4);
        char *sum = g_compute_checksum_for_data(G_CHECKSUM_SHA256, (const guchar *)r.data(), r.size()); bool same = !strcmp(sum, CODEC_SUM); g_free(sum); if (!same) return "The download was damaged or isn't Cisco's file, so it wasn't used. Try again.";
        string o(16u << 20, 0); unsigned z = (unsigned)o.size(); if (BZ2_bzBuffToBuffDecompress(o.data(), &z, r.data(), (unsigned)r.size(), 0, 0) != BZ_OK) return "The download couldn't be unpacked."; o.resize(z); makeDir(dir()); return replaceFile(path(), o) ? "" : "The file couldn't be saved. Is the disk full?";
    }
    void fetch(std::function<void(string)> done) { if (busy.exchange(true)) return; std::thread([this, done] { string e = get(); onMain([this, done, e] { busy = false; if (e.empty()) conf.put("H264", 1); done(e); }); }).detach(); }
} cisco;
