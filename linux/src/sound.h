// Computer sound and the microphone, through PulseAudio (PipeWire answers to the same calls on newer systems).
#pragma once
#include <pulse/pulseaudio.h>
#include "base.h"
#include "sync.h"
struct Dev { string id, name; };
struct Pulse {
    pa_threaded_mainloop *l = nullptr; pa_context *c = nullptr; string sink, source; // the defaults
    struct Hold { Pulse *p; Hold(Pulse *q) : p(q) { pa_threaded_mainloop_lock(p->l); } ~Hold() { pa_threaded_mainloop_unlock(p->l); } };
    static void wake(pa_context *, void *u) { pa_threaded_mainloop_signal((pa_threaded_mainloop *)u, 0); }
    bool open() {
        if (c && pa_context_get_state(c) == PA_CONTEXT_READY) return true; close(); l = pa_threaded_mainloop_new(); if (!l) return false; pa_proplist *pl = pa_proplist_new(); pa_proplist_sets(pl, PA_PROP_APPLICATION_NAME, APP); pa_proplist_sets(pl, PA_PROP_APPLICATION_ID, APP_ID); pa_proplist_sets(pl, PA_PROP_APPLICATION_ICON_NAME, "quanticlip");
        c = pa_context_new_with_proplist(pa_threaded_mainloop_get_api(l), APP, pl); pa_proplist_free(pl); pa_context_set_state_callback(c, wake, l); if (pa_context_connect(c, 0, PA_CONTEXT_NOFLAGS, 0) < 0 || pa_threaded_mainloop_start(l) < 0) { close(); return false; }
        bool ok = false; { Hold h(this); for (;;) { auto s = pa_context_get_state(c); if (s == PA_CONTEXT_READY) { ok = true; break; } if (!PA_CONTEXT_IS_GOOD(s)) break; pa_threaded_mainloop_wait(l); } } if (!ok) close(); return ok;
    }
    void close() { if (l) pa_threaded_mainloop_stop(l); if (c) { pa_context_disconnect(c); pa_context_unref(c); c = nullptr; } if (l) { pa_threaded_mainloop_free(l); l = nullptr; } }
    ~Pulse() { close(); }
    void finish(pa_operation *o) { if (!o) return; while (pa_operation_get_state(o) == PA_OPERATION_RUNNING && PA_CONTEXT_IS_GOOD(pa_context_get_state(c))) pa_threaded_mainloop_wait(l); pa_operation_unref(o); }
    void defaults() { Hold h(this); finish(pa_context_get_server_info(c, [](pa_context *, const pa_server_info *i, void *u) { auto *p = (Pulse *)u; if (i) { p->sink = i->default_sink_name ? i->default_sink_name : ""; p->source = i->default_source_name ? i->default_source_name : ""; } pa_threaded_mainloop_signal(p->l, 0); }, this)); }
    std::vector<Dev> list(bool mic) {
        struct A { Pulse *p; std::vector<Dev> v; } a{this, {}}; if (!open()) return a.v; Hold h(this);
        if (mic) finish(pa_context_get_source_info_list(c, [](pa_context *, const pa_source_info *i, int end, void *u) { auto *a = (A *)u; if (!end && i && i->monitor_of_sink == PA_INVALID_INDEX) a->v.push_back({i->name, i->description ? i->description : i->name}); if (end) pa_threaded_mainloop_signal(a->p->l, 0); }, &a));
        else finish(pa_context_get_sink_info_list(c, [](pa_context *, const pa_sink_info *i, int end, void *u) { auto *a = (A *)u; if (!end && i) a->v.push_back({i->name, i->description ? i->description : i->name}); if (end) pa_threaded_mainloop_signal(a->p->l, 0); }, &a));
        return a.v;
    }
};
static std::vector<Dev> devices(bool mic) { Pulse p; return p.list(mic); }

struct Source { // one input being recorded
    bool pc = false, ever = false; pa_stream *s = nullptr; string dev; Follow at;
    void close(Pulse &p) { if (s) { Pulse::Hold h(&p); pa_stream_set_state_callback(s, 0, 0); pa_stream_disconnect(s); pa_stream_unref(s); s = nullptr; } dev.clear(); at.reset(); }
    // Follows the default device, and returns to a chosen one when it is plugged in again.
    void open(Pulse &p, const string &want, const std::vector<Dev> &all) {
        string d; for (auto &x : all) if (x.id == want) d = want; if (d.empty()) { const string &q = pc ? p.sink : p.source; for (auto &x : all) if (x.id == q) d = q; } if (d.empty() && !all.empty()) d = all[0].id;
        if (s) { Pulse::Hold h(&p); if (!PA_STREAM_IS_GOOD(pa_stream_get_state(s))) dev = "?"; } if (d == dev && s) return; close(p); if (d.empty()) return;
        Pulse::Hold h(&p); pa_sample_spec sp = {PA_SAMPLE_FLOAT32LE, 48000, 2}; s = pa_stream_new(p.c, pc ? "Computer sound" : "Microphone", &sp, 0); if (!s) return; pa_stream_set_state_callback(s, [](pa_stream *, void *u) { pa_threaded_mainloop_signal((pa_threaded_mainloop *)u, 0); }, p.l);
        pa_buffer_attr b = {(uint32_t)-1, (uint32_t)-1, (uint32_t)-1, (uint32_t)-1, 48000 * 8 / 50}; string n = pc ? d + ".monitor" : d; // 20 ms at a time
        bool ok = pa_stream_connect_record(s, n.c_str(), &b, (pa_stream_flags_t)(PA_STREAM_ADJUST_LATENCY | PA_STREAM_AUTO_TIMING_UPDATE | PA_STREAM_INTERPOLATE_TIMING | PA_STREAM_DONT_MOVE)) >= 0;
        while (ok) { auto st = pa_stream_get_state(s); if (st == PA_STREAM_READY) break; if (!PA_STREAM_IS_GOOD(st)) ok = false; else pa_threaded_mainloop_wait(p.l); }
        if (ok) { dev = d; ever = true; } else { pa_stream_set_state_callback(s, 0, 0); pa_stream_disconnect(s); pa_stream_unref(s); s = nullptr; }
    }
    // f(samples or null for silence, count, when the first one was heard)
    template <class F> void poll(Pulse &p, F f) {
        if (!s) return; Pulse::Hold h(&p); while (pa_stream_get_state(s) == PA_STREAM_READY && pa_stream_readable_size(s) > 0) {
            const void *d = 0; size_t n = 0; if (pa_stream_peek(s, &d, &n) < 0 || !n) break; pa_usec_t us = 0; int neg = 0; i64 t = now100(), len = (i64)(n / 8) * 10000000 / 48000; if (pa_stream_get_latency(s, &us, &neg) < 0) t -= len; else t -= (neg ? -(i64)us : (i64)us) * 10; f((const float *)d, (int)(n / 8), t); pa_stream_drop(s);
        }
    }
};
