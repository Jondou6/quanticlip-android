// Small things everything else uses: the clock, settings, files and text.
#pragma once
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <gio/gio.h>
#include <glib/gstdio.h>
#include <math.h>
#include <signal.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <time.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
typedef long long i64;
using std::max; using std::min; using std::string;
#define APP "QuantiClip"
#define APP_ID "com.quantisuite.QuantiClip"
#ifndef VERSION
#define VERSION "0.1.1"
#endif

static i64 now100() { timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (i64)t.tv_sec * 10000000 + t.tv_nsec / 100; } // 100 ns units, as on Windows
static void nap(int ms) { g_usleep((gulong)ms * 1000); }
static string fmt(const char *f, ...) __attribute__((format(printf, 1, 2)));
static string fmt(const char *f, ...) { va_list a; va_start(a, f); char *s = g_strdup_vprintf(f, a); va_end(a); string r = s; g_free(s); return r; }

// ---- files
static bool exists(const string &p) { return !p.empty() && !access(p.c_str(), F_OK); }
static string dirOf(const string &p) { size_t i = p.rfind('/'); return i == string::npos ? "." : i ? p.substr(0, i) : "/"; }
static string leaf(const string &p) { return p.substr(p.rfind('/') + 1); }
static void makeDir(const string &p) { g_mkdir_with_parents(p.c_str(), 0755); }
static bool readAll(const string &p, string &d) {
    FILE *f = fopen(p.c_str(), "rb"); if (!f) return false; fseeko(f, 0, SEEK_END); off_t n = ftello(f); bool ok = n >= 0 && n < 2000000000;
    if (ok) { d.resize((size_t)n); fseeko(f, 0, SEEK_SET); ok = fread(&d[0], 1, d.size(), f) == d.size(); } fclose(f); return ok;
}
static bool writeFile(const string &p, const void *d, size_t n) { // never replaces a file
    FILE *f = fopen(p.c_str(), "wbx"); if (!f) return false; bool ok = fwrite(d, 1, n, f) == n && !fflush(f) && !fsync(fileno(f)); ok = !fclose(f) && ok; if (!ok) unlink(p.c_str()); return ok;
}
static bool replaceFile(const string &p, const string &d) { // the old file stays whole until the new one is complete
    string t = p + ".part"; unlink(t.c_str()); if (writeFile(t, d.data(), d.size()) && !rename(t.c_str(), p.c_str())) return true; unlink(t.c_str()); return false;
}
static string freePath(const string &folder, const string &n, const string &ext) { string p = folder + "/" + n + ext; for (int i = 2; exists(p); i++) p = folder + "/" + n + " (" + std::to_string(i) + ")" + ext; return p; }

// ---- text (UTF-8)
static string clean(const string &in, size_t most) {
    string o; size_t n = 0; char *v = g_utf8_make_valid(in.c_str(), -1);
    for (const char *p = v; *p; p = g_utf8_next_char(p)) { gunichar c = g_utf8_get_char(p); if (c < 32 || c == 0xA0 || c == 0x7F) c = ' '; if (c == ' ' && (o.empty() || o.back() == ' ')) continue; if (++n > most) { o += "…"; break; } char b[8]; o.append(b, g_unichar_to_utf8(c, b)); }
    g_free(v); while (!o.empty() && o.back() == ' ') o.pop_back(); return o;
}
static string fileName(const string &title, const char *none) {
    string n; for (char c : title) n += (unsigned char)c < 32 || strchr("\\/:*?\"<>|", c) ? '-' : c;
    n = clean(n, 80); while (!n.empty() && (n.back() == '.' || n.back() == ' ')) n.pop_back(); while (!n.empty() && n[0] == '.') n.erase(0, 1); return n.empty() ? none : n;
}
static string stamp() { time_t t = time(0); tm l; localtime_r(&t, &l); char b[64]; strftime(b, 64, "%Y-%m-%d %H-%M-%S", &l); return b; }

// ---- settings: one small file, written whole each time
static struct Settings {
    GKeyFile *k = g_key_file_new(); std::recursive_mutex m;
    static string path() { return string(g_get_user_config_dir()) + "/quanticlip/settings.ini"; }
    void load() { g_key_file_load_from_file(k, path().c_str(), G_KEY_FILE_NONE, 0); }
    void save() { gsize n; char *d = g_key_file_to_data(k, &n, 0); makeDir(dirOf(path())); g_file_set_contents_full(path().c_str(), d, (gssize)n, G_FILE_SET_CONTENTS_CONSISTENT, 0600, 0); g_free(d); }
    int num(const string &n, int def) { std::lock_guard<std::recursive_mutex> l(m); GError *e = 0; int v = g_key_file_get_integer(k, "app", n.c_str(), &e); if (e) { g_error_free(e); return def; } return v; }
    string str(const string &n) { std::lock_guard<std::recursive_mutex> l(m); char *v = g_key_file_get_string(k, "app", n.c_str(), 0); string r = v ? v : ""; g_free(v); return r; }
    void put(const string &n, int v) { std::lock_guard<std::recursive_mutex> l(m); if (num(n, v + 1) == v) return; g_key_file_set_integer(k, "app", n.c_str(), v); save(); }
    void put(const string &n, const string &v) { std::lock_guard<std::recursive_mutex> l(m); if (str(n) == v && !v.empty()) return; if (v.empty()) { if (!g_key_file_remove_key(k, "app", n.c_str(), 0)) return; } else g_key_file_set_string(k, "app", n.c_str(), v.c_str()); save(); }
} conf;

static string assetDir() { // the fonts travel with the program
    static string d = [] { char b[4096]; ssize_t n = readlink("/proc/self/exe", b, sizeof b); string e = dirOf(string(b, n > 0 ? (size_t)n : 0)); for (string p : {e + "/../share/quanticlip", e + "/../../share/quanticlip", e + "/assets", e + "/../assets"}) if (exists(p + "/Inter-Regular.ttf")) return p; return e; }(); return d;
}
static string selfPath() { char b[4096]; ssize_t n = readlink("/proc/self/exe", b, sizeof b); return string(b, n > 0 ? (size_t)n : 0); }
static string defaultFolder() {
    string f = conf.str("Folder"); if (!f.empty()) return f; const char *rh = getenv("SNAP_REAL_HOME"), *v = 0; string home = rh ? rh : g_get_home_dir(), d;
    if (!rh) { v = g_get_user_special_dir(G_USER_DIRECTORY_VIDEOS); if (v) d = v; }
    else if (readAll(home + "/.config/user-dirs.dirs", d)) { size_t i = d.find("XDG_VIDEOS_DIR=\""); if (i != string::npos) { i += 16; d = d.substr(i, d.find('"', i) - i); if (!d.compare(0, 5, "$HOME")) d = home + d.substr(5); } else d.clear(); }
    if (d.empty() || d == home || d == home + "/") d = home + "/Videos"; return d + "/QuantiClip"; // some systems point Videos at the home folder itself
}
