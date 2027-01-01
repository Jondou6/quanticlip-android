// Reading the screen on X11: areas, single windows (even when covered), the pointer and clicks.
#pragma once
#include <X11/Xatom.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/extensions/XInput2.h>
#include <X11/extensions/XShm.h>
#include <X11/extensions/Xcomposite.h>
#include <X11/extensions/Xfixes.h>
#include <sys/ipc.h>
#include <sys/shm.h>
#include "base.h"
struct Box4 { int x = 0, y = 0, w = 0, h = 0; bool has(int a, int b) const { return a >= x && b >= y && a < x + w && b < y + h; } bool operator==(const Box4 &o) const { return x == o.x && y == o.y && w == o.w && h == o.h; } };
static Box4 meet(Box4 a, Box4 b) { int x = max(a.x, b.x), y = max(a.y, b.y), r = min(a.x + a.w, b.x + b.w), d = min(a.y + a.h, b.y + b.h); return {x, y, max(0, r - x), max(0, d - y)}; }
struct Pic { int w = 0, h = 0; std::vector<uint32_t> px; void size(int a, int b) { if (a != w || b != h) { w = a; h = b; px.assign((size_t)a * b, 0); } } }; // BGRX

// Windows come and go while they are being looked at, so errors are expected and only noted.
static thread_local int xErr; static int xNote(Display *, XErrorEvent *e) { xErr = e->error_code; return 0; }
struct X11 {
    Display *d = nullptr; Window root = 0; int xi = 0; std::vector<Window> mine; // our own windows, left out of pictures
    Atom a(const char *n) { return XInternAtom(d, n, False); }
    bool open() { if (d) return true; d = XOpenDisplay(0); if (!d) return false; root = DefaultRootWindow(d); int e, r; if (XCompositeQueryExtension(d, &e, &r)) XCompositeRedirectSubwindows(d, root, CompositeRedirectAutomatic); XSync(d, False); return true; }
    void close() { drop(); if (d) XCloseDisplay(d); d = nullptr; }
    ~X11() { close(); }

    std::vector<long> prop(Window w, const char *n, Atom type = AnyPropertyType) {
        std::vector<long> v; Atom t; int f; unsigned long k = 0, left; unsigned char *p = 0;
        if (XGetWindowProperty(d, w, a(n), 0, 4096, False, type, &t, &f, &k, &left, &p) == Success && p) { if (f == 32) v.assign((long *)p, (long *)p + k); XFree(p); } return v;
    }
    string text(Window w, const char *n) { string s; Atom t; int f; unsigned long k = 0, left; unsigned char *p = 0; if (XGetWindowProperty(d, w, a(n), 0, 4096, False, AnyPropertyType, &t, &f, &k, &left, &p) == Success && p) { if (f == 8) s.assign((char *)p, k); XFree(p); } return s; }
    string title(Window w) { string s = text(w, "_NET_WM_NAME"); return clean(s.empty() ? text(w, "WM_NAME") : s, 120); }
    string program(Window w) { string s = text(w, "WM_CLASS"); size_t z = s.find('\0'); if (z != string::npos && z + 1 < s.size()) s = s.substr(z + 1); return s.c_str(); } // the class, such as "firefox"
    int pid(Window w) { auto v = prop(w, "_NET_WM_PID"); return v.empty() ? 0 : (int)v[0]; }
    bool state(Window w, const char *n) { Atom s = a(n); for (long x : prop(w, "_NET_WM_STATE")) if ((Atom)x == s) return true; return false; }
    bool attr(Window w, XWindowAttributes &at) { xErr = 0; return w && XGetWindowAttributes(d, w, &at) && !xErr; }
    bool shown(Window w) { XWindowAttributes at; return attr(w, at) && at.map_state == IsViewable; }
    Window top(Window w) { for (;;) { Window r, p, *c = 0; unsigned n; xErr = 0; if (!XQueryTree(d, w, &r, &p, &c, &n) || xErr) return 0; if (c) XFree(c); if (!p || p == r) return w; w = p; } } // the frame around it
    bool place(Window w, Box4 &b) { XWindowAttributes at; if (!attr(w, at)) return false; int x, y; Window c; if (!XTranslateCoordinates(d, w, root, 0, 0, &x, &y, &c)) return false; b = {x, y, at.width, at.height}; return true; }
    // The visible part of a window: with the title bar the desktop adds, without the shadow a program draws round itself.
    bool frame(Window w, Box4 &b) {
        if (!place(w, b)) return false; auto g = prop(w, "_GTK_FRAME_EXTENTS"), f = prop(w, "_NET_FRAME_EXTENTS");
        if (g.size() == 4) { b.x += (int)g[0]; b.y += (int)g[2]; b.w -= (int)(g[0] + g[1]); b.h -= (int)(g[2] + g[3]); } else if (f.size() == 4) { b.x -= (int)f[0]; b.y -= (int)f[2]; b.w += (int)(f[0] + f[1]); b.h += (int)(f[2] + f[3]); }
        return b.w > 0 && b.h > 0;
    }
    bool isClient(Window w) { return !prop(w, "WM_STATE").empty(); }
    void children(Window w, std::vector<Window> &v, int deep) { Window r, p, *k = nullptr; unsigned n = 0; if (!XQueryTree(d, w, &r, &p, &k, &n)) return; for (unsigned i = n; i--;) { XWindowAttributes at; if (!attr(k[i], at) || at.map_state != IsViewable || at.c_class != InputOutput || at.override_redirect) continue; size_t was = v.size(); if (isClient(k[i])) { v.push_back(k[i]); continue; } if (deep) children(k[i], v, deep - 1); if (v.size() == was && deep == 3 && !title(k[i]).empty()) v.push_back(k[i]); } if (k) XFree(k); } // for desktops that publish no list, such as Linux inside Windows
    std::vector<Window> list() { // programs' windows, frontmost first
        std::vector<Window> v; auto s = prop(root, "_NET_CLIENT_LIST_STACKING"); if (s.empty()) s = prop(root, "_NET_CLIENT_LIST"); Atom dk = a("_NET_WM_WINDOW_TYPE_DESKTOP"), dock = a("_NET_WM_WINDOW_TYPE_DOCK"); int me = getpid(); if (s.empty()) { std::vector<Window> k; children(root, k, 3); for (size_t i = k.size(); i--;) s.push_back((long)k[i]); }
        for (size_t i = s.size(); i--;) { Window w = (Window)s[i]; bool skip = pid(w) == me; for (long t : prop(w, "_NET_WM_WINDOW_TYPE")) if ((Atom)t == dk || (Atom)t == dock) skip = true; if (!skip) v.push_back(w); } return v;
    }
    Window clientAt(int x, int y) { Box4 b; for (Window w : list()) if (shown(w) && frame(w, b) && b.has(x, y)) return w; return 0; }
    void activate(Window w) { XEvent e = {}; e.xclient.type = ClientMessage; e.xclient.window = w; e.xclient.message_type = a("_NET_ACTIVE_WINDOW"); e.xclient.format = 32; e.xclient.data.l[0] = 2; XSendEvent(d, root, False, SubstructureRedirectMask | SubstructureNotifyMask, &e); XSync(d, False); }

    // ---- pixels
    XImage *im = nullptr; XShmSegmentInfo sh = {}; int iw = 0, ih = 0, idepth = 0; Visual *iv = nullptr;
    void drop() { if (im) { XShmDetach(d, &sh); XSync(d, False); im->data = nullptr; XDestroyImage(im); shmdt(sh.shmaddr); im = nullptr; } iw = ih = 0; }
    bool room(int w, int h, Visual *v, int depth) {
        if (im && iw == w && ih == h && iv == v && idepth == depth) return true; drop(); if (!XShmQueryExtension(d)) return false;
        im = XShmCreateImage(d, v, (unsigned)depth, ZPixmap, 0, &sh, (unsigned)w, (unsigned)h); if (!im) return false;
        sh.shmid = shmget(IPC_PRIVATE, (size_t)im->bytes_per_line * im->height, IPC_CREAT | 0600); if (sh.shmid < 0) { XDestroyImage(im); im = nullptr; return false; }
        sh.shmaddr = im->data = (char *)shmat(sh.shmid, 0, 0); sh.readOnly = False; xErr = 0; XShmAttach(d, &sh); XSync(d, False); shmctl(sh.shmid, IPC_RMID, 0);
        if (xErr) { im->data = nullptr; XDestroyImage(im); shmdt(sh.shmaddr); im = nullptr; return false; } iw = w; ih = h; iv = v; idepth = depth; return true;
    }
    static void lines(XImage *m, uint32_t *out, int stride, int w, int h) { if (m->bits_per_pixel == 32) for (int y = 0; y < h; y++) memcpy(out + (size_t)y * stride, m->data + (size_t)y * m->bytes_per_line, (size_t)w * 4); else for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { unsigned long p = XGetPixel(m, x, y); auto c = [&](unsigned long k) { if (!k) return 0u; int s = __builtin_ctzl(k); return (unsigned)(((p & k) >> s) * 255 / (k >> s)); }; out[(size_t)y * stride + x] = c(m->red_mask) << 16 | c(m->green_mask) << 8 | c(m->blue_mask); } }
    // Copies part of a window or pixmap; parts off its edge are left alone.
    bool copy(Drawable from, Visual *v, int depth, int fw, int fh, Box4 r, uint32_t *out, int stride) {
        Box4 q = meet(r, {0, 0, fw, fh}); if (q.w < 1 || q.h < 1) return false; uint32_t *o = out + (size_t)(q.y - r.y) * stride + (q.x - r.x); xErr = 0;
        if (room(q.w, q.h, v, depth)) { if (!XShmGetImage(d, from, im, q.x, q.y, AllPlanes) || xErr) return false; lines(im, o, stride, q.w, q.h); return true; }
        XImage *m = XGetImage(d, from, q.x, q.y, (unsigned)q.w, (unsigned)q.h, AllPlanes, ZPixmap); if (!m || xErr) { if (m) XDestroyImage(m); return false; } lines(m, o, stride, q.w, q.h); XDestroyImage(m); return true; // far-away screens
    }
    bool grab(Box4 r, uint32_t *out, int stride) { XWindowAttributes at; return attr(root, at) && copy(root, at.visual, at.depth, at.width, at.height, r, out, stride); }
    // A window's own picture, whatever is on top of it. `r` is in screen coordinates.
    bool grabTop(Window t, Box4 r, uint32_t *out, int stride) {
        XWindowAttributes at; if (!attr(t, at) || at.map_state != IsViewable) return false; Box4 rel = {r.x - at.x - at.border_width, r.y - at.y - at.border_width, r.w, r.h}; xErr = 0; Pixmap p = XCompositeNameWindowPixmap(d, t); XSync(d, False);
        if (xErr || !p) return false; bool ok = copy(p, at.visual, at.depth, at.width, at.height, rel, out, stride); XFreePixmap(d, p); return ok;
    }
    // The screen without our own windows: where they are, what lies beneath is painted from each window's own picture.
    bool grabClean(Box4 r, Pic &o) {
        o.size(r.w, r.h); if (!grab(r, o.px.data(), r.w)) return false;
        for (Window m : mine) {
            Window mt = top(m); XWindowAttributes at; if (!mt || !attr(mt, at) || at.map_state != IsViewable) continue; Box4 hole = meet(r, {at.x, at.y, at.width, at.height}); if (!hole.w || !hole.h) continue;
            Window rr, pp, *c = 0; unsigned n = 0; if (!XQueryTree(d, root, &rr, &pp, &c, &n)) continue; std::vector<uint32_t> t((size_t)hole.w * hole.h);
            for (unsigned i = 0; i < n; i++) { if (c[i] == mt || !attr(c[i], at) || at.map_state != IsViewable || at.c_class != InputOutput) continue; Box4 q = meet(hole, {at.x, at.y, at.width, at.height}); if (!q.w || !q.h) continue; bool own = false; for (Window k : mine) own |= top(k) == c[i]; if (own) continue;
                std::vector<uint32_t> s((size_t)q.w * q.h); if (!grabTop(c[i], q, s.data(), q.w)) continue; bool alpha = at.depth == 32;
                for (int y = 0; y < q.h; y++) for (int x = 0; x < q.w; x++) { uint32_t v = s[(size_t)y * q.w + x], &u = t[(size_t)(y + q.y - hole.y) * hole.w + x + q.x - hole.x]; unsigned k = alpha ? 255 - (v >> 24) : 0, z = 0; if (k) for (int b = 0; b < 24; b += 8) z |= min(255u, (v >> b & 255) + (u >> b & 255) * k / 255) << b; else z = v; u = z | 0xFF000000; } }
            if (c) XFree(c); for (int y = 0; y < hole.h; y++) memcpy(&o.px[(size_t)(y + hole.y - r.y) * r.w + hole.x - r.x], &t[(size_t)y * hole.w], (size_t)hole.w * 4);
        }
        return true;
    }

    // ---- pointer and clicks
    bool pointer(int &x, int &y, unsigned *mask = nullptr) { Window r, c; int a_, b_; unsigned m; bool ok = XQueryPointer(d, root, &r, &c, &x, &y, &a_, &b_, &m); if (mask) *mask = m; return ok; }
    bool watchClicks() { int ev, er, a_ = 2, b_ = 2; if (!XQueryExtension(d, "XInputExtension", &xi, &ev, &er) || XIQueryVersion(d, &a_, &b_) != Success) return false; unsigned char m[XIMaskLen(XI_LASTEVENT)] = {}; XISetMask(m, XI_RawButtonPress); XISetMask(m, XI_RawButtonRelease); XIEventMask e = {XIAllMasterDevices, sizeof m, m}; XISelectEvents(d, root, &e, 1); XFlush(d); return true; }
    template <class F> void clicks(F f) { while (XPending(d)) { XEvent e; XNextEvent(d, &e); if (e.type == GenericEvent && e.xcookie.extension == xi && XGetEventData(d, &e.xcookie)) { auto *r = (XIRawEvent *)e.xcookie.data; if (r->detail == 1 || r->detail == 3) f(r->evtype == XI_RawButtonPress, r->detail); XFreeEventData(d, &e.xcookie); } } }
};
