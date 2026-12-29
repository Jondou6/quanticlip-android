// Shortcuts that work from any program, and the settings window.
#pragma once
#include <gdk/gdkx.h>
#include "codec.h"
#include "win.h"
struct Shortcuts { // X11 only: on Wayland the desktop owns the keyboard, so its own settings can run "quanticlip --record" and so on
    enum { RECORD, HOLD, SNAP, BOOKMARK, N }; struct K { unsigned key = 0, mod = 0; } k[N]; bool ok[N] = {true, true, true, true}, live = false; std::function<void(int)> fire;
    static const char *what(int i) { static const char *n[] = {"Start or stop recording", "Pause or resume", "Take a screenshot", "Add a bookmark"}; return n[i]; } static const char *flag(int i) { static const char *n[] = {"--record", "--pause", "--snap", "--bookmark"}; return n[i]; } static const char *usual(int i) { static const char *n[] = {"<Control><Shift>F9", "<Control><Shift>F10", "<Control><Shift>F8", "<Control><Shift>F6"}; return n[i]; }
    static K parse(const string &s) { K r; if (s == "none" || s.empty()) return r; GdkModifierType m; gtk_accelerator_parse(s.c_str(), &r.key, &m); r.mod = m; return r; }
    void load() { for (int i = 0; i < N; i++) { string s = conf.str("Key" + std::to_string(i)); k[i] = parse(s.empty() ? usual(i) : s); } if (gX11) { gdk_window_add_filter(gdk_get_default_root_window(), filter, this); on(); } }
    static Display *dpy() { return GDK_DISPLAY_XDISPLAY(gdk_display_get_default()); }
    void grab(bool yes) { // Num Lock and Caps Lock must not matter
        if (!gX11) return; Display *d = dpy(); ::Window r = DefaultRootWindow(d); for (int i = 0; i < N; i++) { if (yes) ok[i] = true; if (!k[i].key) continue; KeyCode c = XKeysymToKeycode(d, k[i].key); if (!c) { ok[i] = false; continue; } gdk_x11_display_error_trap_push(gdk_display_get_default()); for (unsigned x : {0u, (unsigned)LockMask, (unsigned)Mod2Mask, (unsigned)(LockMask | Mod2Mask)}) if (yes) XGrabKey(d, c, k[i].mod | x, r, False, GrabModeAsync, GrabModeAsync); else XUngrabKey(d, c, k[i].mod | x, r); XSync(d, False); if (gdk_x11_display_error_trap_pop(gdk_display_get_default()) && yes) ok[i] = false; } live = yes;
    }
    void on() { grab(true); } void off() { if (live) grab(false); }
    static GdkFilterReturn filter(GdkXEvent *x, GdkEvent *, gpointer u) { auto *t = (Shortcuts *)u; auto *e = (XEvent *)x; if (e->type != KeyPress || !t->live) return GDK_FILTER_CONTINUE; unsigned m = e->xkey.state & (ControlMask | ShiftMask | Mod1Mask | Mod4Mask); for (int i = 0; i < N; i++) if (t->k[i].key && XKeysymToKeycode(dpy(), t->k[i].key) == e->xkey.keycode && t->k[i].mod == m) { t->fire(i); return GDK_FILTER_REMOVE; } return GDK_FILTER_CONTINUE; }
    bool allOk() { for (bool b : ok) if (!b) return false; return true; }
    void set(int i, K v) { off(); auto put = [&](int j) { char *s = k[j].key ? gtk_accelerator_name(k[j].key, (GdkModifierType)k[j].mod) : g_strdup("none"); conf.put("Key" + std::to_string(j), string(s)); g_free(s); }; for (int j = 0; j < N; j++) if (v.key && j != i && k[j].key == v.key && k[j].mod == v.mod) { k[j] = {}; put(j); } k[i] = v; put(i); on(); } // one combination does one thing
    string name(int i) { if (!gX11 || !k[i].key) return ""; string s; unsigned m = k[i].mod; if (m & GDK_MOD4_MASK) s += "Super+"; if (m & GDK_CONTROL_MASK) s += "Ctrl+"; if (m & GDK_MOD1_MASK) s += "Alt+"; if (m & GDK_SHIFT_MASK) s += "Shift+"; const char *n = gdk_keyval_name(gdk_keyval_to_upper(k[i].key)); return s + (!n ? "?" : !strcmp(n, "Print") ? "Print Screen" : n); }
};
struct SettingsWin : Win {
    Shortcuts *ks; int asking = -1; string note, codecNote; std::function<void()> onClose; int even = 1; enum { KEY = 10, CLEAR = 30, EVEN = 50, RESET, CODEC, TERMS }; static constexpr int WIDE = 500, HIGH = 534;
    void paint(G g, float w, float) override {
        lights(g, false); text(g, "Settings", RF(90, 0, w - 180, titleH), 13, T.text, CENTER, true); text(g, "Shortcuts", RF(24, 54, 200, 24), 13.5f, T.text, LEFT, true); int n = Shortcuts::N; fillR(g, RF(20, 84, w - 40, (float)n * 40), 14, T.card);
        for (int i = 0; i < n; i++) {
            RF q(20, 84 + (float)i * 40, w - 40, 40), b(w - 246, q.Y + 6, 178, 28); text(g, Shortcuts::what(i), RF(q.X + 14, q.Y, 220, 40), 13, T.text); bool me = asking == i; if (i < n - 1) fillR(g, RF(q.X + 14, q.GetBottom() - .5f, q.Width - 28, 1), 0, T.line);
            if (!gX11) { b.Width += 38; button(g, KEY + i, string("quanticlip ") + Shortcuts::flag(i), b, PLAIN, true, 12, I_COPY); continue; } if (me) { fillR(g, b, 8, T.bg); strokeR(g, b, 8, T.accent, 1.5f); text(g, "Press the new keys", b, 12.5f, T.accent, CENTER, true); hit(KEY + i, b); } else { string s = ks->name(i); button(g, KEY + i, s.empty() ? "None" : s, b, PLAIN, true, 12.5f); if (!ks->ok[i]) strokeR(g, b, 8, T.red, 1.2f); } quiet(g, CLEAR + i, I_CLOSE, RF(w - 62, q.Y + 6, 28, 28), ks->k[i].key != 0);
        }
        float y = 84 + (float)n * 40 + 8; string m = !note.empty() ? note : !gX11 ? "Your desktop sets shortcuts itself. Copy a command, then add it as a custom shortcut in its keyboard settings." : !ks->allOk() ? "The shortcuts outlined in red are used by another program." : "Click a shortcut to change it."; text(g, m, RF(24, y, w - (gX11 ? 156 : 48), 34), 12, T.dim, LEFT, false, !gX11); if (gX11) button(g, RESET, "Restore all", RF(w - 124, y + 2, 104, 28), PLAIN, true, 12); y += 46;
        text(g, "Sound", RF(24, y, 200, 24), 13.5f, T.text, LEFT, true); y += 30; RF q(20, y, w - 40, 50); fillR(g, q, 14, T.card); text(g, "Even out voices", RF(q.X + 14, q.Y + 6, 320, 20), 13, T.text); text(g, "Lifts quiet speakers and softens loud ones.", RF(q.X + 14, q.Y + 25, 350, 18), 11.5f, T.dim); toggle(g, EVEN, even, q.GetRight() - 14, q.Y + 25, q); y += 60; text(g, "Video", RF(24, y, 200, 24), 13.5f, T.text, LEFT, true); y += 30; q = RF(20, y, w - 40, 68); fillR(g, q, 14, T.card); text(g, "H.264 from Cisco", RF(q.X + 14, q.Y + 6, 320, 20), 13, T.text); text(g, cisco.busy ? "Downloading…" : !codecNote.empty() ? codecNote : cisco.on() ? "Videos play on nearly every device." : cisco.have() ? "Off. Videos are saved as VP9." : "Plays on nearly every device. Downloads about 1 MB.", RF(q.X + 14, q.Y + 25, 380, 18), 11.5f, T.dim); text(g, "OpenH264 Video Codec provided by Cisco Systems, Inc.", RF(q.X + 14, q.Y + 43, 340, 18), 11.5f, T.dim); toggle(g, CODEC, cisco.on() || cisco.busy, q.GetRight() - 14, q.Y + 20, RF(q.X, q.Y, q.Width, 42), !cisco.busy); { RF t(q.GetRight() - 84, q.Y + 41, 70, 22); text(g, "Licence", t, 11.5f, T.accent, RIGHT, true); hit(TERMS, t); }
        text(g, "QuantiClip " VERSION " for Linux", RF(20, HIGH - 30, w - 40, 18), 11.5f, T.dim, CENTER);
    }
    void ask(int i) { if (asking < 0) ks->off(); asking = i; note = "Esc keeps the old one."; redraw(); } void endAsk() { if (asking < 0) return; asking = -1; note.clear(); ks->on(); redraw(); }
    bool key(unsigned k, unsigned m) override {
        if (asking < 0) { if (k == GDK_KEY_Escape) { closing(); return true; } return false; } if (k == GDK_KEY_Escape) { endAsk(); return true; } if (k >= GDK_KEY_Shift_L && k <= GDK_KEY_Hyper_R) return true; m &= GDK_CONTROL_MASK | GDK_SHIFT_MASK | GDK_MOD1_MASK | GDK_MOD4_MASK; bool alone = (k >= GDK_KEY_F1 && k <= GDK_KEY_F24) || k == GDK_KEY_Print; if (!alone && !(m & ~GDK_SHIFT_MASK)) { note = "Hold Ctrl or Alt with the key as well."; redraw(); return true; }
        int i = asking; asking = -1; note.clear(); ks->live = true; ks->set(i, {gdk_keyval_to_lower(k), m}); redraw(); return true;
    }
    void click(int id) override {
        if (id >= KEY && id < KEY + (int)Shortcuts::N) { int i = id - (int)KEY; if (!gX11) { gtk_clipboard_set_text(gtk_clipboard_get(GDK_SELECTION_CLIPBOARD), (string("quanticlip ") + Shortcuts::flag(i)).c_str(), -1); note = "Copied. Paste it as the command of a custom shortcut in your desktop's keyboard settings."; redraw(); return; } if (asking == i) endAsk(); else ask(i); return; } endAsk();
        if (id >= CLEAR && id < CLEAR + (int)Shortcuts::N) ks->set(id - CLEAR, {}); if (id == RESET) for (int i = 0; i < Shortcuts::N; i++) ks->set(i, Shortcuts::parse(Shortcuts::usual(i))); if (id == TERMS) { string t, to = Cisco::dir() + "/OpenH264-Cisco-licence.txt"; if (readAll(assetDir() + "/OpenH264-Cisco-licence.txt", t)) { makeDir(Cisco::dir()); replaceFile(to, t); if (!openPath(to)) { codecNote = "The licence is in " + to; } } }
        if (id == CODEC) { codecNote.clear(); if (cisco.have()) conf.put("H264", cisco.on() ? 0 : 1); else { auto a = alive; cisco.fetch([this, a](string e) { if (*a) { codecNote = e; redraw(); } }); } }
        if (id == EVEN) { even = !even; conf.put("EvenVoices", even); } redraw();
    }
    void activated() override {} void closing() override { endAsk(); auto f = onClose; destroy(); if (f) f(); }
};
