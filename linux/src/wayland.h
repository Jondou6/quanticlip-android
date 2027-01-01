// Recording and screenshots on Wayland. Programs can't read the screen there themselves: the desktop asks the person
// what to share, and hands over a stream of pictures (through PipeWire) or a finished screenshot.
#pragma once
#include <gio/gunixfdlist.h>
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#include <pipewire/pipewire.h>
#include <spa/debug/types.h>
#include <spa/param/video/format-utils.h>
#include <spa/param/video/type-info.h>
#pragma GCC diagnostic pop
#include <dlfcn.h>
#include "x11.h"

// PipeWire is loaded only when needed, so that the program also starts on systems without it.
static struct PwLib {
#define PWF(X) X(pw_init) X(pw_thread_loop_new) X(pw_thread_loop_destroy) X(pw_thread_loop_get_loop) X(pw_thread_loop_start) X(pw_thread_loop_stop) X(pw_thread_loop_lock) X(pw_thread_loop_unlock) X(pw_context_new) X(pw_context_destroy) X(pw_context_connect_fd) X(pw_core_disconnect) X(pw_stream_new) X(pw_stream_destroy) X(pw_stream_add_listener) X(pw_stream_connect) X(pw_stream_disconnect) X(pw_stream_dequeue_buffer) X(pw_stream_queue_buffer) X(pw_stream_update_params) X(pw_properties_new)
#define X(n) decltype(&::n) n = nullptr;
    PWF(X)
#undef X
    bool ok = false, tried = false;
    bool load() {
        if (tried) return ok; tried = true; void *h = dlopen("libpipewire-0.3.so.0", RTLD_NOW | RTLD_LOCAL); if (!h) return false; ok = true;
#define X(n) if (!(n = (decltype(n))dlsym(h, #n))) ok = false;
        PWF(X)
#undef X
        if (ok) pw_init(0, 0); return ok;
    }
} pw;

struct Screencast { // the stream of pictures
    int fd = -1; uint32_t node = 0; pw_thread_loop *loop = 0; pw_context *ctx = 0; pw_core *core = 0; pw_stream *st = 0; spa_hook hook = {}; spa_video_info_raw info = {}; std::mutex m; Pic pic; unsigned count = 0; std::atomic<bool> lost{false}; string why;
    static void onParam(void *u, uint32_t id, const spa_pod *p) {
        auto *t = (Screencast *)u; if (!p || id != SPA_PARAM_Format) return; uint32_t a, b; if (spa_format_parse(p, &a, &b) < 0 || a != SPA_MEDIA_TYPE_video || b != SPA_MEDIA_SUBTYPE_raw) return; spa_format_video_raw_parse(p, &t->info);
        uint8_t buf[1024]; spa_pod_builder o = SPA_POD_BUILDER_INIT(buf, sizeof buf); int stride = (int)t->info.size.width * 4; const spa_pod *v[2];
        v[0] = (const spa_pod *)spa_pod_builder_add_object(&o, SPA_TYPE_OBJECT_ParamBuffers, SPA_PARAM_Buffers, SPA_PARAM_BUFFERS_buffers, SPA_POD_CHOICE_RANGE_Int(4, 2, 8), SPA_PARAM_BUFFERS_blocks, SPA_POD_Int(1), SPA_PARAM_BUFFERS_size, SPA_POD_Int(stride * (int)t->info.size.height), SPA_PARAM_BUFFERS_stride, SPA_POD_Int(stride), SPA_PARAM_BUFFERS_dataType, SPA_POD_CHOICE_FLAGS_Int((1 << SPA_DATA_MemPtr) | (1 << SPA_DATA_MemFd)));
        v[1] = (const spa_pod *)spa_pod_builder_add_object(&o, SPA_TYPE_OBJECT_ParamMeta, SPA_PARAM_Meta, SPA_PARAM_META_type, SPA_POD_Id(SPA_META_VideoCrop), SPA_PARAM_META_size, SPA_POD_Int((int)sizeof(spa_meta_region))); pw.pw_stream_update_params(t->st, v, 2);
    }
    static void onState(void *u, pw_stream_state, pw_stream_state s, const char *e) { auto *t = (Screencast *)u; if (s == PW_STREAM_STATE_ERROR || s == PW_STREAM_STATE_UNCONNECTED) { if (e) { std::lock_guard<std::mutex> l(t->m); t->why = e; } t->lost = true; } }
    static void onProcess(void *u) {
        auto *t = (Screencast *)u; pw_buffer *b = 0, *n; while ((n = pw.pw_stream_dequeue_buffer(t->st))) { if (b) pw.pw_stream_queue_buffer(t->st, b); b = n; } if (!b) return; auto *s = b->buffer; auto &d = s->datas[0];
        int W = (int)t->info.size.width, H = (int)t->info.size.height, x0 = 0, y0 = 0, w = W, h = H; auto *c = (spa_meta_region *)spa_buffer_find_meta_data(s, SPA_META_VideoCrop, sizeof(spa_meta_region)); if (c && spa_meta_region_is_valid(c)) { Box4 q = meet(Box4{c->region.position.x, c->region.position.y, (int)c->region.size.width, (int)c->region.size.height}, Box4{0, 0, W, H}); if (q.w && q.h) { x0 = q.x; y0 = q.y; w = q.w; h = q.h; } }
        auto *k = (spa_meta_header *)spa_buffer_find_meta_data(s, SPA_META_Header, sizeof(spa_meta_header)); bool bad = k && (k->flags & SPA_META_HEADER_FLAG_CORRUPTED); int stride = d.chunk->stride ? d.chunk->stride : W * 4; // an empty piece means that only the pointer moved
        if (d.data && !bad && !(d.chunk->flags & SPA_CHUNK_FLAG_CORRUPTED) && d.chunk->size && w > 1 && h > 1 && (size_t)d.chunk->offset + (size_t)stride * (y0 + h) <= (size_t)d.maxsize + (size_t)(stride - (x0 + w) * 4)) {
            std::lock_guard<std::mutex> l(t->m); t->pic.size(w, h); bool sw = t->info.format == SPA_VIDEO_FORMAT_RGBx || t->info.format == SPA_VIDEO_FORMAT_RGBA; const uint8_t *p = (uint8_t *)d.data + d.chunk->offset + (size_t)y0 * stride + x0 * 4;
            for (int y = 0; y < h; y++, p += stride) { uint32_t *o = &t->pic.px[(size_t)y * w]; memcpy(o, p, (size_t)w * 4); if (sw) for (int x = 0; x < w; x++) o[x] = (o[x] & 0xFF00FF00) | (o[x] & 255) << 16 | (o[x] >> 16 & 255); } t->count++;
        }
        pw.pw_stream_queue_buffer(t->st, b);
    }
    bool start(int f, uint32_t n) { // takes over the file handle
        fd = f; node = n; if (!pw.load()) { why = "PipeWire is not installed."; return false; } static const pw_stream_events ev = [] { pw_stream_events e = {}; e.version = PW_VERSION_STREAM_EVENTS; e.state_changed = onState; e.param_changed = onParam; e.process = onProcess; return e; }();
        loop = pw.pw_thread_loop_new("screen", 0); if (!loop) return false; ctx = pw.pw_context_new(pw.pw_thread_loop_get_loop(loop), 0, 0); if (!ctx || pw.pw_thread_loop_start(loop) < 0) return false;
        pw.pw_thread_loop_lock(loop); core = pw.pw_context_connect_fd(ctx, fcntl(fd, F_DUPFD_CLOEXEC, 5), 0, 0); int r = -1;
        if (core && (st = pw.pw_stream_new(core, "QuantiClip", pw.pw_properties_new(PW_KEY_MEDIA_TYPE, "Video", PW_KEY_MEDIA_CATEGORY, "Capture", PW_KEY_MEDIA_ROLE, "Screen", NULL)))) {
            pw.pw_stream_add_listener(st, &hook, &ev, this); uint8_t buf[1024]; spa_pod_builder o = SPA_POD_BUILDER_INIT(buf, sizeof buf); spa_rectangle a = {1920, 1080}, lo = {1, 1}, hi = {16384, 16384}; spa_fraction fa = {30, 1}, fl = {0, 1}, fh = {240, 1};
            const spa_pod *v = (const spa_pod *)spa_pod_builder_add_object(&o, SPA_TYPE_OBJECT_Format, SPA_PARAM_EnumFormat, SPA_FORMAT_mediaType, SPA_POD_Id(SPA_MEDIA_TYPE_video), SPA_FORMAT_mediaSubtype, SPA_POD_Id(SPA_MEDIA_SUBTYPE_raw), SPA_FORMAT_VIDEO_format, SPA_POD_CHOICE_ENUM_Id(5, SPA_VIDEO_FORMAT_BGRx, SPA_VIDEO_FORMAT_BGRx, SPA_VIDEO_FORMAT_BGRA, SPA_VIDEO_FORMAT_RGBx, SPA_VIDEO_FORMAT_RGBA), SPA_FORMAT_VIDEO_size, SPA_POD_CHOICE_RANGE_Rectangle(&a, &lo, &hi), SPA_FORMAT_VIDEO_framerate, SPA_POD_CHOICE_RANGE_Fraction(&fa, &fl, &fh));
            r = pw.pw_stream_connect(st, PW_DIRECTION_INPUT, node, (pw_stream_flags)(PW_STREAM_FLAG_AUTOCONNECT | PW_STREAM_FLAG_MAP_BUFFERS), &v, 1);
        }
        pw.pw_thread_loop_unlock(loop); if (r < 0 && why.empty()) why = "The desktop's screen sharing didn't answer."; return r >= 0;
    }
    bool wait(int ms) { for (int i = 0; i < ms / 10; i++) { { std::lock_guard<std::mutex> l(m); if (count) return true; } if (lost) return false; nap(10); } return false; }
    void stop() { if (loop) { pw.pw_thread_loop_lock(loop); if (st) { spa_hook_remove(&hook); pw.pw_stream_destroy(st); } if (core) pw.pw_core_disconnect(core); pw.pw_thread_loop_unlock(loop); pw.pw_thread_loop_stop(loop); if (ctx) pw.pw_context_destroy(ctx); pw.pw_thread_loop_destroy(loop); } loop = 0; st = 0; core = 0; ctx = 0; if (fd >= 0) ::close(fd); fd = -1; }
    ~Screencast() { stop(); }
};

// ---- asking the desktop. Every question is answered later, by a signal, on the main thread.
struct Portal {
    GDBusConnection *bus = nullptr; int n = 0; static constexpr const char *BUS = "org.freedesktop.portal.Desktop", *PATH = "/org/freedesktop/portal/desktop";
    typedef std::function<void(int code, GVariant *results)> Reply; // 0 = yes, 1 = the person said no, 2 = something else
    bool open() { if (!bus) bus = g_bus_get_sync(G_BUS_TYPE_SESSION, 0, 0); return bus; }
    unsigned prop(const char *iface, const char *name) { if (!open()) return 0; GVariant *r = g_dbus_connection_call_sync(bus, BUS, PATH, "org.freedesktop.DBus.Properties", "Get", g_variant_new("(ss)", iface, name), G_VARIANT_TYPE("(v)"), G_DBUS_CALL_FLAGS_NONE, 3000, 0, 0); if (!r) return 0; GVariant *v; g_variant_get(r, "(v)", &v); unsigned u = g_variant_is_of_type(v, G_VARIANT_TYPE_UINT32) ? g_variant_get_uint32(v) : 0; g_variant_unref(v); g_variant_unref(r); return u; }
    struct Wait { Portal *p; unsigned id = 0; Reply f; };
    static void got(GDBusConnection *c, const char *, const char *, const char *, const char *, GVariant *v, gpointer u) { auto *w = (Wait *)u; unsigned code; GVariant *r; g_variant_get(v, "(u@a{sv})", &code, &r); g_dbus_connection_signal_unsubscribe(c, w->id); Reply f = std::move(w->f); f((int)code, r); g_variant_unref(r); }
    // `args` builds the arguments, given the options that carry the reply's address.
    void ask(const char *iface, const char *method, std::function<GVariant *(GVariantBuilder *)> args, Reply f) {
        if (!open()) { f(2, nullptr); return; } string tok = "quanticlip" + std::to_string(getpid()) + "_" + std::to_string(++n), me = g_dbus_connection_get_unique_name(bus) + 1; for (char &c : me) if (c == '.') c = '_'; string path = string(PATH) + "/request/" + me + "/" + tok;
        auto *w = new Wait{this, 0, f}; w->id = g_dbus_connection_signal_subscribe(bus, BUS, "org.freedesktop.portal.Request", "Response", path.c_str(), 0, G_DBUS_SIGNAL_FLAGS_NO_MATCH_RULE, got, w, [](gpointer q) { delete (Wait *)q; }); static bool rule = false; if (!rule) { rule = true; g_dbus_connection_signal_subscribe(bus, BUS, "org.freedesktop.portal.Request", 0, 0, 0, G_DBUS_SIGNAL_FLAGS_NONE, [](GDBusConnection *, const char *, const char *, const char *, const char *, GVariant *, gpointer) {}, 0, 0); }
        GVariantBuilder o; g_variant_builder_init(&o, G_VARIANT_TYPE_VARDICT); g_variant_builder_add(&o, "{sv}", "handle_token", g_variant_new_string(tok.c_str())); GVariant *a = args(&o); unsigned id = w->id;
        struct Sent { Portal *p; unsigned id; Reply f; }; g_dbus_connection_call(bus, BUS, PATH, iface, method, a, 0, G_DBUS_CALL_FLAGS_NONE, 20000, 0, [](GObject *s, GAsyncResult *r, gpointer u) { auto *t = (Sent *)u; GError *e = 0; GVariant *v = g_dbus_connection_call_finish((GDBusConnection *)s, r, &e); if (v) g_variant_unref(v); else { g_warning("portal: %s", e->message); g_error_free(e); g_dbus_connection_signal_unsubscribe((GDBusConnection *)s, t->id); t->f(2, nullptr); } delete t; }, new Sent{this, id, f});
    }

    // Screen sharing. `kinds`: 1 screens, 2 windows. `cursor`: draw the pointer into the picture.
    struct Shared { std::shared_ptr<Screencast> cast; int kind = 1; string token, session; };
    string session; unsigned closedId = 0; std::function<void()> onClosed;
    void share(unsigned kinds, bool cursor, const string &token, std::function<void(int, Shared)> f) {
        endShare(); const char *S = "org.freedesktop.portal.ScreenCast"; if (!prop(S, "version")) { f(3, {}); return; } unsigned have = prop(S, "AvailableSourceTypes"), cur = prop(S, "AvailableCursorModes"), ver = prop(S, "version"); kinds &= have; if (!kinds) kinds = have;
        ask(S, "CreateSession", [this](GVariantBuilder *o) { g_variant_builder_add(o, "{sv}", "session_handle_token", g_variant_new_string(("quanticlip_s" + std::to_string(n)).c_str())); return g_variant_new("(a{sv})", o); }, [=, this](int c, GVariant *r) {
            const char *h = 0; if (c || !r || !g_variant_lookup(r, "session_handle", "&s", &h)) { f(c ? c : 2, {}); return; } session = h;
            ask(S, "SelectSources", [=, this](GVariantBuilder *o) { g_variant_builder_add(o, "{sv}", "types", g_variant_new_uint32(kinds)); g_variant_builder_add(o, "{sv}", "multiple", g_variant_new_boolean(FALSE)); unsigned m = cursor ? 2 : 1; if (cur & m) g_variant_builder_add(o, "{sv}", "cursor_mode", g_variant_new_uint32(m)); if (ver >= 4) { g_variant_builder_add(o, "{sv}", "persist_mode", g_variant_new_uint32(2)); if (!token.empty()) g_variant_builder_add(o, "{sv}", "restore_token", g_variant_new_string(token.c_str())); } return g_variant_new("(oa{sv})", session.c_str(), o); }, [=, this](int c, GVariant *) {
                if (c) { endShare(); f(c, {}); return; }
                ask(S, "Start", [=, this](GVariantBuilder *o) { return g_variant_new("(osa{sv})", session.c_str(), "", o); }, [=, this](int c, GVariant *r) {
                    GVariant *v = c || !r ? nullptr : g_variant_lookup_value(r, "streams", G_VARIANT_TYPE("a(ua{sv})")); if (!v || !g_variant_n_children(v)) { if (v) g_variant_unref(v); endShare(); f(c ? c : 2, {}); return; }
                    Shared out; out.session = session; uint32_t node; GVariant *pr; g_variant_get_child(v, 0, "(u@a{sv})", &node, &pr); unsigned k = 1; if (g_variant_lookup(pr, "source_type", "u", &k)) out.kind = (int)k; g_variant_unref(pr); g_variant_unref(v); const char *tk; if (g_variant_lookup(r, "restore_token", "&s", &tk)) out.token = tk;
                    GUnixFDList *fds = 0; GVariantBuilder e; g_variant_builder_init(&e, G_VARIANT_TYPE_VARDICT); GVariant *q = g_dbus_connection_call_with_unix_fd_list_sync(bus, BUS, PATH, S, "OpenPipeWireRemote", g_variant_new("(oa{sv})", session.c_str(), &e), G_VARIANT_TYPE("(h)"), G_DBUS_CALL_FLAGS_NONE, 5000, 0, &fds, 0, 0); int i = 0, fd = -1; if (q) { g_variant_get(q, "(h)", &i); fd = g_unix_fd_list_get(fds, i, 0); g_variant_unref(q); g_object_unref(fds); }
                    if (fd < 0) { endShare(); f(2, {}); return; } out.cast = std::make_shared<Screencast>(); if (!out.cast->start(fd, node)) { endShare(); f(2, out); return; }
                    closedId = g_dbus_connection_signal_subscribe(bus, BUS, "org.freedesktop.portal.Session", "Closed", session.c_str(), 0, G_DBUS_SIGNAL_FLAGS_NONE, [](GDBusConnection *, const char *, const char *, const char *, const char *, GVariant *, gpointer u) { auto *p = (Portal *)u; p->session.clear(); if (p->onClosed) p->onClosed(); }, this, 0);
                    f(0, out);
                });
            });
        });
    }
    void endShare() { if (closedId) { g_dbus_connection_signal_unsubscribe(bus, closedId); closedId = 0; } if (!session.empty()) { g_dbus_connection_call(bus, BUS, session.c_str(), "org.freedesktop.portal.Session", "Close", 0, 0, G_DBUS_CALL_FLAGS_NONE, 2000, 0, 0, 0); session.clear(); } }
    // A finished screenshot, as a file. `choose`: the desktop lets the person pick an area or window.
    void shot(bool choose, std::function<void(int, string)> f) {
        ask("org.freedesktop.portal.Screenshot", "Screenshot", [=](GVariantBuilder *o) { g_variant_builder_add(o, "{sv}", "interactive", g_variant_new_boolean(choose)); g_variant_builder_add(o, "{sv}", "modal", g_variant_new_boolean(FALSE)); return g_variant_new("(sa{sv})", "", o); }, [=](int c, GVariant *r) { const char *u = 0; string p; if (!c && r && g_variant_lookup(r, "uri", "&s", &u)) if (char *q = g_filename_from_uri(u, 0, 0)) { p = q; g_free(q); } f(c ? c : p.empty() ? 2 : 0, p); });
    }
    int dark() { // 1 dark, 0 light, -1 not said
        if (!open()) return -1; GVariant *r = g_dbus_connection_call_sync(bus, BUS, PATH, "org.freedesktop.portal.Settings", "Read", g_variant_new("(ss)", "org.freedesktop.appearance", "color-scheme"), G_VARIANT_TYPE("(v)"), G_DBUS_CALL_FLAGS_NONE, 1500, 0, 0); if (!r) return -1;
        GVariant *v; g_variant_get(r, "(v)", &v); while (g_variant_is_of_type(v, G_VARIANT_TYPE_VARIANT)) { GVariant *q = g_variant_get_variant(v); g_variant_unref(v); v = q; } int d = g_variant_is_of_type(v, G_VARIANT_TYPE_UINT32) ? (int)g_variant_get_uint32(v) : 0; g_variant_unref(v); g_variant_unref(r); return d == 1 ? 1 : 0;
    }
} portal;
