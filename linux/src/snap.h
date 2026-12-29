// Screenshots: choosing an area or window, and the markup editor.
#pragma once
#include "win.h"
#include "x11.h"
static bool copyImage(const Bmp &b) { cairo_surface_flush(b.s); GdkPixbuf *p = gdk_pixbuf_get_from_surface(b.s, 0, 0, b.w, b.h); if (!p) return false; GtkClipboard *c = gtk_clipboard_get(GDK_SELECTION_CLIPBOARD); gtk_clipboard_set_image(c, p); gtk_clipboard_set_can_store(c, 0, 0); g_object_unref(p); return true; }

// ---- chooser: the screen is frozen, so menus and tooltips can be captured too
struct Picker { // works in the picture's own pixels
    Img bright, dim; std::vector<Box4> wins; Box4 sel, hov; int ax = 0, ay = 0, least = 4; bool drag = false, over = false; float unit = 1, k = 1; string hint; Box4 home; GtkWidget *h = nullptr; std::function<void(bool, Box4)> done;
    static Picker *&cur() { static Picker *p = nullptr; return p; }
    void end(bool ok) { if (over) return; over = true; cur() = nullptr; gdk_seat_ungrab(gdk_display_get_default_seat(gdk_display_get_default())); gtk_widget_destroy(h); gdk_display_flush(gdk_display_get_default()); auto f = done; Box4 s = sel; onMain([this, f, ok, s] { delete this; f(ok, s); }); }
    void draw(cairo_t *g) {
        int W = gtk_widget_get_allocated_width(h), H = gtk_widget_get_allocated_height(h); k = min((float)W / (float)bright->w, (float)H / (float)bright->h); cairo_set_source_rgb(g, 0, 0, 0); cairo_paint(g); cairo_scale(g, k, k); cairo_set_source_surface(g, dim->s, 0, 0); cairo_paint(g); Box4 s = drag && sel.w ? sel : hov; float u = unit;
        auto pill = [&](const string &t, float cx, float y, float sz) { float w = textW(g, t, sz * u, true) + 32 * u; RF q(cx - w / 2, y, w, sz * 2.4f * u); fillR(g, q, 99, 0xD91D1D1F); text(g, t, q, sz * u, 0xFFFFFFFF, CENTER, true); };
        if (s.w) { cairo_set_source_surface(g, bright->s, 0, 0); cairo_rectangle(g, s.x, s.y, s.w, s.h); cairo_fill(g); strokeR(g, RF((float)s.x, (float)s.y, (float)s.w, (float)s.h), 0, 0xFF0A84FF, 2 * u); float ty = (float)s.y > 40 * u ? (float)s.y - 36 * u : (float)s.y + 10 * u; pill(std::to_string(s.w) + " × " + std::to_string(s.h), (float)s.x + (float)s.w / 2, ty, 12); }
        if (!drag) pill(hint, (float)home.x + (float)home.w / 2, (float)(home.y + home.h) - 110 * u, 14);
    }
    void at(double ex, double ey, int &x, int &y) { x = max(0, min(bright->w, (int)(ex / k))); y = max(0, min(bright->h, (int)(ey / k))); }
    void move(double ex, double ey) { int x, y; at(ex, ey, x, y); Box4 o = drag ? sel : hov; if (drag) { sel = {min(ax, x), min(ay, y), abs(x - ax), abs(y - ay)}; if (sel.w < 5 && sel.h < 5) sel = {}; } else { hov = {}; for (auto &r : wins) if (r.has(x, y)) { hov = r; break; } } if (!(o == (drag ? sel : hov))) gtk_widget_queue_draw(h); }
    void up() { if (!drag) return; drag = false; if (!sel.w) sel = hov; if (sel.w >= least && sel.h >= least) end(true); else { sel = {}; gtk_widget_queue_draw(h); } } // a plain click takes the window
};
// The answer is in the picture's pixels. `area`: where the picture belongs on an X11 screen, in logical units.
static void pickArea(Img frozen, std::vector<Box4> wins, Box4 home, float unit, int least, const string &hint, std::function<void(bool, Box4)> f) {
    if (Picker::cur()) return; auto *p = new Picker; Picker::cur() = p; p->bright = frozen; p->wins = wins; p->home = home; p->unit = unit; p->least = least; p->hint = hint; p->done = f; p->dim = shrunk(*frozen, frozen->w, frozen->h); { G g = cairo_create(p->dim->s); ink(g, 0x73000000); cairo_paint(g); cairo_destroy(g); }
    p->h = gtk_window_new(gX11 ? GTK_WINDOW_POPUP : GTK_WINDOW_TOPLEVEL); GtkWidget *h = p->h; gtk_widget_set_app_paintable(h, TRUE); gtk_window_set_title(GTK_WINDOW(h), "Choose an area"); gtk_widget_add_events(h, GDK_POINTER_MOTION_MASK | GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK | GDK_KEY_PRESS_MASK);
    if (gX11) { int s = gtk_widget_get_scale_factor(h); gtk_window_move(GTK_WINDOW(h), 0, 0); gtk_window_resize(GTK_WINDOW(h), frozen->w / s, frozen->h / s); } else { gtk_window_set_decorated(GTK_WINDOW(h), FALSE); gtk_window_fullscreen(GTK_WINDOW(h)); }
#define PSIG(n, T, body) g_signal_connect(h, n, G_CALLBACK(+[](GtkWidget *, T *e, Picker *p) { (void)e; body; return (gboolean)TRUE; }), p)
    PSIG("draw", cairo_t, p->draw(e)); PSIG("motion-notify-event", GdkEventMotion, p->move(e->x, e->y)); PSIG("button-press-event", GdkEventButton, if (e->button == 3) p->end(false); else if (e->button == 1 && e->type == GDK_BUTTON_PRESS) { p->at(e->x, e->y, p->ax, p->ay); p->drag = true; p->sel = {}; }); PSIG("button-release-event", GdkEventButton, if (e->button == 1) { p->move(e->x, e->y); p->up(); }); PSIG("key-press-event", GdkEventKey, if (e->keyval == GDK_KEY_Escape) p->end(false)); PSIG("delete-event", GdkEvent, p->end(false));
    gtk_widget_show(h); GdkWindow *w = gtk_widget_get_window(h); GdkCursor *c = gdk_cursor_new_from_name(gtk_widget_get_display(h), "crosshair"); gdk_window_set_cursor(w, c); gdk_window_raise(w);
    if (gX11) for (int i = 0; i < 20; i++) { if (gdk_seat_grab(gdk_display_get_default_seat(gtk_widget_get_display(h)), w, GDK_SEAT_CAPABILITY_ALL, TRUE, c, 0, 0, 0) == GDK_GRAB_SUCCESS) break; nap(15); } if (c) g_object_unref(c);
}

// ---- markup editor
enum Tool { SELECT, ARROW, BOX, MARK, WRITE, NUMBER, BLUR, CROP };
struct Ann { Tool t; Pt a, b; Col c; float u; string s; int n = 0; RF rect() const { return RF(min(a.X, b.X), min(a.Y, b.Y), fabsf(a.X - b.X), fabsf(a.Y - b.Y)); } };
static void drawAnn(G g, const Ann &n, const Bmp &base) {
    RF r = n.rect(); float u = n.u;
    if (n.t == ARROW) {
        float dx = n.b.X - n.a.X, dy = n.b.Y - n.a.Y, L = hypotf(dx, dy); if (L < 2) return; dx /= L; dy /= L; float hd = min(L * .6f, 20 * u), hw = hd * .55f, sw = 2.4f * u, ex = n.b.X - dx * hd * .85f, ey = n.b.Y - dy * hd * .85f;
        Pt p[7] = {{n.a.X - dy * sw * .45f, n.a.Y + dx * sw * .45f}, {ex - dy * sw, ey + dx * sw}, {n.b.X - dx * hd - dy * hw, n.b.Y - dy * hd + dx * hw}, n.b, {n.b.X - dx * hd + dy * hw, n.b.Y - dy * hd - dx * hw}, {ex + dy * sw, ey - dx * sw}, {n.a.X + dy * sw * .45f, n.a.Y - dx * sw * .45f}}; poly(g, p, 7, true); pen(g, 0xCCFFFFFF, 3 * u); cairo_stroke_preserve(g); ink(g, n.c); cairo_fill(g);
    } else if (n.t == BOX) strokeR(g, r, 5 * u, n.c, 4 * u); else if (n.t == MARK) fillR(g, r, 0, (n.c & 0xFFFFFF) | 0x59000000);
    else if (n.t == NUMBER) { dot(g, n.a.X, n.a.Y, 17 * u, 0xE6FFFFFF); dot(g, n.a.X, n.a.Y, 15 * u, n.c); text(g, std::to_string(n.n), RF(n.a.X - 20 * u, n.a.Y - 15 * u, 40 * u, 30 * u), 17 * u, n.c == 0xFFFFCC00 ? 0xFF1D1D1F : 0xFFFFFFFF, CENTER, true); }
    else if (n.t == WRITE) { PangoLayout *l = layout(g, n.s, 22 * u, true); cairo_new_path(g); cairo_move_to(g, n.a.X, n.a.Y); pango_cairo_layout_path(g, l); pen(g, 0xE6FFFFFF, 5 * u); cairo_stroke_preserve(g); ink(g, n.c); cairo_fill(g); g_object_unref(l); }
    else if (n.t == BLUR) { // large solid blocks averaged from the picture: the original detail is gone
        RF q = meet(r, RF(0, 0, (float)base.w, (float)base.h)); if (q.Width < 1 || q.Height < 1) return; float bl = max(14 * u, min(q.Width, q.Height) / 3); cairo_surface_flush(base.s); cairo_save(g); cairo_set_antialias(g, CAIRO_ANTIALIAS_NONE);
        for (float y = q.Y; y < q.GetBottom(); y += bl) for (float x = q.X; x < q.GetRight(); x += bl) { int R = 0, H = 0, B = 0, c = 0; for (int i = 0; i < 5; i++) for (int j = 0; j < 5; j++) { int X = (int)(x + bl * ((float)i + .5f) / 5), Y = (int)(y + bl * ((float)j + .5f) / 5); if (X < base.w && Y < base.h) { uint32_t k = base.row(Y)[X]; R += k >> 16 & 255; H += k >> 8 & 255; B += k & 255; c++; } } if (c) { ink(g, 0xFF000000 | (Col)(R / c) << 16 | (Col)(H / c) << 8 | (Col)(B / c)); cairo_rectangle(g, x, y, min(bl, q.GetRight() - x), min(bl, q.GetBottom() - y)); cairo_fill(g); } } cairo_restore(g);
    }
}
static Img flatten(const Img &base, const std::vector<Ann> &v) { Img o = crop(base, 0, 0, base->w, base->h); G g = cairo_create(o->s); for (auto &a : v) if (a.t == BLUR) drawAnn(g, a, *base); for (auto &a : v) if (a.t != BLUR) drawAnn(g, a, *base); cairo_destroy(g); return o; } // blurs go underneath
// White margin, rounded corners and a soft shadow, for pasting into documents.
static int frameMargin(int w) { return max(24, min(64, w / 24)); }
static Img framed(const Img &i) {
    int w = i->w, h = i->h, m = frameMargin(w), n = m * 3 / 5; Img o = std::make_shared<Bmp>(w + 2 * m, h + 2 * m); G g = cairo_create(o->s); cairo_set_source_rgb(g, 1, 1, 1); cairo_paint(g); RF in((float)m, (float)m, (float)w, (float)h); for (int k = n; k > 0; k--) { RF r = in; r.Inflate((float)k * .9f, (float)k * .9f); r.Offset(0, (float)m * .14f); fillR(g, r, 10.f + (float)k, (Col)max(1, 48 / n) << 24); }
    cairo_set_source_surface(g, i->s, m, m); roundPath(g, in, 10); cairo_fill_preserve(g); ink(g, 0x26000000); cairo_set_line_width(g, 1); cairo_stroke(g); cairo_destroy(g); return o;
}
static const char *cant = "This folder can't be written to. Choose another with Save to";
struct Editor : Win {
    struct State { Img base; std::vector<Ann> v; }; State st, before; std::vector<State> undo, redo; Tool tool = ARROW; Col color = 0xFFFF3B30; int cur = -1; bool typing = false, dragging = false, changed = false, dirty = true, frame = false; Pt last, clickP; RF area_, view; float z = 1, fitZ = 1, mag = 0, panX = 0, panY = 0, grab0 = 1, uni0 = 1; int size = 1, grip = 0; std::function<void(Img)> onDone; string folder, note; Img cache; // mag 0: fitted to the window
    enum { TOOL = 10, COLOR = 30, UNDO = 40, REDO, COPY, SAVE, DONE, FRAME, SIZE, ZIN, ZOUT, ZFIT };
    static float sizeOf(int i) { static const float v[] = {.65f, 1, 1.5f, 2.2f}; return v[i]; }
    Img output() { Img o = flatten(st.base, st.v); return frame && !onDone ? framed(o) : o; }
    float unit() { return max(.8f, min(3.f, (float)st.base->w / 1100.f)) * sizeOf(size); }
    void push(const State &s) { undo.push_back(s); if (undo.size() > 60) undo.erase(undo.begin()); redo.clear(); changed = dirty = true; note.clear(); }
    void endType() { if (!typing) return; typing = false; if (cur >= 0 && st.v[(size_t)cur].s.empty()) { st.v.erase(st.v.begin() + cur); if (!undo.empty()) undo.pop_back(); } cur = -1; dirty = true; gtk_im_context_focus_out(im); redraw(); }
    void startType() { typing = true; gtk_im_context_focus_in(im); }
    static void icon(G g, int t, float x, float y, Col c) {
        pen(g, c, 1.7f);
        if (t == SELECT) { Pt q[7] = {{x - 5, y - 8}, {x - 5, y + 6}, {x - 1.5f, y + 2.8f}, {x + 1, y + 8}, {x + 3.2f, y + 7}, {x + .8f, y + 2}, {x + 5.5f, y + 2}}; poly(g, q, 7, true); cairo_stroke(g); }
        if (t == ARROW) { line(g, x - 6, y + 6, x + 6, y - 6); line(g, x + 6, y - 6, x - 1, y - 6); line(g, x + 6, y - 6, x + 6, y + 1); }
        if (t == BOX) strokeR(g, RF(x - 7, y - 6, 14, 12), 2.5f, c, 1.7f); if (t == MARK) { fillR(g, RF(x - 8, y - 4, 16, 8), 2, (c & 0xFFFFFF) | 0x66000000); pen(g, c, 1.7f); line(g, x - 8, y + 7, x + 8, y + 7); }
        if (t == WRITE) text(g, "T", RF(x - 10, y - 10, 20, 20), 17, c, CENTER, true); if (t == NUMBER) { ringO(g, x, y, 8, c, 1.7f); text(g, "1", RF(x - 10, y - 10, 20, 20), 11, c, CENTER, true); }
        if (t == BLUR) for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) fillR(g, RF(x - 7.5f + (float)i * 5, y - 7.5f + (float)j * 5, 5, 5), 0, (c & 0xFFFFFF) | ((i + j) % 2 ? 0x55000000 : 0xFF000000));
        if (t == CROP) { line(g, x - 5, y - 9, x - 5, y + 5); line(g, x - 5, y + 5, x + 9, y + 5); line(g, x - 9, y - 5, x + 5, y - 5); line(g, x + 5, y - 5, x + 5, y + 9); }
    }
    RF bounds(const Ann &a) { if (a.t == NUMBER) return RF(a.a.X - 16 * a.u, a.a.Y - 16 * a.u, 32 * a.u, 32 * a.u); if (a.t == WRITE) { PangoLayout *l = layout(0, a.s.empty() ? " " : a.s, 22 * a.u, true); int w, h; pango_layout_get_size(l, &w, &h); g_object_unref(l); return RF(a.a.X, a.a.Y, (float)w / PANGO_SCALE, (float)h / PANGO_SCALE); } return a.rect(); }
    std::vector<Pt> grips(const Ann &a) { if (a.t == ARROW) return {a.a, a.b}; RF r = bounds(a); if (a.t == WRITE || a.t == NUMBER) return {{r.GetRight(), r.GetBottom()}}; return {{r.X, r.Y}, {r.GetRight(), r.Y}, {r.X, r.GetBottom()}, {r.GetRight(), r.GetBottom()}}; }
    int gripAt(float x, float y) { if (cur < 0 || cur >= (int)st.v.size() || typing || tool == CROP) return 0; auto v = grips(st.v[(size_t)cur]); for (size_t i = v.size(); i--;) if (hypotf(area_.X + v[i].X * z - x, area_.Y + v[i].Y * z - y) < 9) return (int)i + 1; return 0; }
    void paint(G g, float w, float ht) override {
        float s = (float)gtk_widget_get_scale_factor(h), bw = (float)st.base->w, bh = (float)st.base->h, aw = w - 40, ah = ht - 108 - 58 - 32, mg = frame && !onDone ? (float)frameMargin((int)bw) : 0, fw = bw + 2 * mg, fh = bh + 2 * mg, fit = min(1.f / s, min(aw / fw, ah / fh)); if (mag == 0 && fit < .35f * min(1.f / s, aw / fw)) { mag = min(1.f / s, aw / fw); panX = 0; panY = -1e9f; } // a long page opens at a size you can read
        fitZ = fit; z = mag > 0 ? mag : fit; float vx = max(0.f, (fw * z - aw) / 2), vy = max(0.f, (fh * z - ah) / 2); panX = max(-vx, min(vx, panX)); panY = panY <= -1e8f ? -vy : max(-vy, min(vy, panY)); area_ = RF((w - bw * z) / 2 - panX, 124 + (ah - bh * z) / 2 - panY, bw * z, bh * z); RF outer = area_; outer.Inflate(mg * z, mg * z); view = RF(0, 108, w, ht - 108 - 58);
        cairo_save(g); cairo_rectangle(g, view.X, view.Y, view.Width, view.Height); cairo_clip(g); if (dirty || !cache) { cache = output(); dirty = false; } for (int i = 1; i < 6; i++) { RF q = outer; q.Inflate((float)i * 1.5f, (float)i * 1.5f); q.Offset(0, 2); fillR(g, q, 4, 0x07000000); } paintImg(g, *cache, outer, z * s < .999f ? CAIRO_FILTER_GOOD : CAIRO_FILTER_NEAREST);
        if (cur >= 0 && cur < (int)st.v.size()) {
            auto &c = st.v[(size_t)cur]; RF b = bounds(c), q(area_.X + b.X * z, area_.Y + b.Y * z, b.Width * z, b.Height * z); q.Inflate(4, 4); if (c.t != ARROW && (typing || !dragging || tool == SELECT || tool == CROP)) { double d[2] = {4, 4}; cairo_set_dash(g, d, 2, 0); strokeR(g, q, 0, 0xFF0A84FF, 1.3f); cairo_set_dash(g, d, 0, 0); }
            if (!typing && tool != CROP) for (auto &k : grips(c)) { float x = area_.X + k.X * z, y = area_.Y + k.Y * z; dot(g, x, y, 5.5f, 0xFF0A84FF); dot(g, x, y, 3.8f, 0xFFFFFFFF); }
            if (typing) { size_t nl = c.s.rfind('\n'); string ln = nl == string::npos ? c.s : c.s.substr(nl + 1); float rows = (float)std::count(c.s.begin(), c.s.end(), '\n') + 1, lh = b.Height / rows, cx = area_.X + (c.a.X + textW(g, ln, 22 * c.u, true)) * z + 1, cy = area_.Y + (c.a.Y + (rows - 1) * lh) * z; pen(g, T.accent, 1.6f); line(g, cx, cy, cx, cy + lh * z); }
        }
        cairo_restore(g); fillR(g, RF(0, 0, w, 107), 0, T.bg); static const char *names[] = {"Select", "Arrow", "Box", "Highlight", "Text", "Number", "Blur", "Crop"}; lights(g, true); text(g, onDone ? "Edit picture" : "Screenshot", RF(90, 0, w - 180, titleH), 13, T.text, CENTER, true); fillR(g, RF(0, 107, w, 1), 0, T.line);
        float x = 14; for (int i = 0; i < 8; i++, x += 60) { RF r(x, 51, 58, 52); bool on = tool == i; if (on || hot(TOOL + i)) fillR(g, r, 8, T.field); Col c = on ? T.accent : T.text; icon(g, i, x + 29, 69, c); text(g, names[i], RF(x, 84, 58, 14), 10.5f, on ? T.accent : T.dim, CENTER); hit(TOOL + i, r); ring(g, TOOL + i, r, 8); }
        x += 16; for (int i = 0; i < 6; i++, x += 26) { if (color == inks()[i]) ringO(g, x, 77, 11, T.accent, 2); dot(g, x, 77, 8, inks()[i]); if (i == 5 && gDark) ringO(g, x, 77, 8, T.dim, 1); hit(COLOR + i, RF(x - 12, 65, 24, 24)); ring(g, COLOR + i, RF(x - 10, 67, 20, 20), 10); }
        x += 2; fillR(g, RF(x, 62, 1, 32), 0, T.line); x += 9; { static const char *sn[] = {"Small", "Medium", "Large", "Extra large"}; RF r(x, 51, 62, 52); if (hot(SIZE)) fillR(g, r, 8, T.field); drawIcon(g, I_QUALITY, x + 31, 69, T.text); text(g, sn[size], RF(x, 84, 62, 14), 10.5f, T.dim, CENTER); hit(SIZE, r); ring(g, SIZE, r, 8); }
        quiet(g, UNDO, I_UNDO, RF(w - 92, 60, 34, 34), !undo.empty()); quiet(g, REDO, I_REDO, RF(w - 52, 60, 34, 34), !redo.empty()); fillR(g, RF(0, ht - 58, w, 58), 0, T.card); fillR(g, RF(0, ht - 58, w, 1), 0, T.line);
        string m = !note.empty() ? note : typing ? "Type your text, then click anywhere to finish" : tool == CROP ? "Drag over the part to keep" : tool == SELECT ? "Click something you added to move, resize or delete it" : tool == BLUR ? "Drag over anything private" : std::to_string((int)bw) + " × " + std::to_string((int)bh);
        float mw = w - (onDone ? 310 : 600); if (textW(g, m, 12.5f) <= mw) text(g, m, RF(20, ht - 58, mw, 58), 12.5f, T.dim); else { float mh = min(50.f, textH(g, m, mw, 12)); text(g, m, RF(20, ht - 29 - mh / 2, mw, mh + 4), 12, T.dim, LEFT, false, true); } // long notes take two lines
        { float zx = w - (onDone ? 280 : 572); quiet(g, ZOUT, I_MINUS, RF(zx, ht - 44, 30, 30), z > .08f); RF q(zx + 30, ht - 44, 58, 30); if (hot(ZFIT)) fillR(g, q, 7, T.field); text(g, std::to_string((int)(z * s * 100 + .5f)) + "%", q, 12.5f, T.dim, CENTER); hit(ZFIT, q); ring(g, ZFIT, q, 7); quiet(g, ZIN, I_PLUS, RF(zx + 88, ht - 44, 30, 30), z * s < 4); }
        if (onDone) button(g, DONE, "Done", RF(w - 116, ht - 46, 98, 34), PRIMARY); else { RF q(w - 404, ht - 48, 164, 38); text(g, "Shadow border", RF(q.X, q.Y, 110, 38), 12.5f, T.text, RIGHT); toggle(g, FRAME, frame, q.GetRight(), q.Y + 19, q); button(g, COPY, "Copy", RF(w - 224, ht - 46, 98, 34), PLAIN, true, 13, I_COPY); button(g, SAVE, "Save", RF(w - 116, ht - 46, 98, 34), PRIMARY, true, 13, I_SAVE); }
    }
    static const Col *inks() { static const Col c[] = {0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF0A84FF, 0xFF1D1D1F}; return c; }
    void zoomTo(float k, float x, float y) { float s = (float)gtk_widget_get_scale_factor(h); if (k <= fitZ * 1.001f && fitZ >= .35f / s) { mag = 0; panX = panY = 0; redraw(); return; } k = max(.05f, min(4 / s, k)); float r = k / z, cx = area_.X + area_.Width / 2, cy = area_.Y + area_.Height / 2; panX += (cx - x) * (1 - r); panY += (cy - y) * (1 - r); mag = k; redraw(); }
    void wheel(float d, unsigned m) override { if (m & GDK_CONTROL_MASK) zoomTo(z * powf(1.2f, d / 120), mx, my); else { (m & GDK_SHIFT_MASK ? panX : panY) -= d * .6f; redraw(); } }
    Pt img(float x, float y) { return {max(0.f, min((float)st.base->w, (x - area_.X) / z)), max(0.f, min((float)st.base->h, (y - area_.Y) / z))}; }
    void down(float x, float y, int n) override {
        if (typing) { endType(); return; } if (y < view.Y || y > view.GetBottom()) return;
        if (n == 1 && (grip = gripAt(x, y))) { before = st; auto &a = st.v[(size_t)cur]; grab0 = img(x, y).X; uni0 = a.u; if (a.t != ARROW && a.t != WRITE && a.t != NUMBER) { RF r = a.rect(); Pt q[4] = {{r.X, r.Y}, {r.GetRight(), r.Y}, {r.X, r.GetBottom()}, {r.GetRight(), r.GetBottom()}}; a.a = q[4 - grip]; a.b = q[grip - 1]; grip = 2; } dragging = true; return; }
        RF nr = area_; nr.Inflate(8, 8); if (!nr.Contains(x, y)) { cur = -1; return; } Pt p = img(x, y); last = p; if (n == 2 && tool != SELECT) return; before = st;
        if (tool == SELECT) { cur = -1; for (int i = (int)st.v.size(); i--;) { RF b = bounds(st.v[(size_t)i]); float q = 8 * st.v[(size_t)i].u; b.Inflate(q, q); if (b.Contains(p.X, p.Y)) { cur = i; break; } } dragging = cur >= 0; if (n == 2 && cur >= 0 && st.v[(size_t)cur].t == WRITE) { dragging = false; push(before); startType(); } return; }
        Ann a{tool, p, p, color, unit(), ""}; if (tool == NUMBER) { a.n = 1; for (auto &k : st.v) if (k.t == NUMBER) a.n = max(a.n, k.n + 1); st.v.push_back(a); push(before); cur = -1; return; }
        st.v.push_back(a); cur = (int)st.v.size() - 1; dirty = true; if (tool == WRITE) { push(before); startType(); return; } dragging = true;
    }
    void move(float x, float y, bool b) override {
        if (!b || !dragging || cur < 0) return; Pt p = img(x, y); auto &a = st.v[(size_t)cur]; dirty = true;
        if (grip) { if (a.t == WRITE || a.t == NUMBER) a.u = max(.4f, min(12.f, uni0 * (p.X - a.a.X) / max(4.f, grab0 - a.a.X))); else (grip == 1 ? a.a : a.b) = p; } else if (tool == SELECT) { float dx = p.X - last.X, dy = p.Y - last.Y; a.a.X += dx; a.a.Y += dy; a.b.X += dx; a.b.Y += dy; last = p; } else a.b = p; redraw();
    }
    void up(float, float) override {
        if (!dragging) return; dragging = false; if (cur < 0) return; auto a = st.v[(size_t)cur]; if (grip) { grip = 0; push(before); redraw(); return; } if (tool == SELECT) { auto &o = before.v[(size_t)cur]; if (a.a.X != o.a.X || a.a.Y != o.a.Y) push(before); redraw(); return; }
        RF r = a.rect(); bool tiny = hypotf(r.Width, r.Height) < 6 * a.u; cur = -1; if (tiny) { st = before; dirty = true; redraw(); return; }
        if (tool == CROP) { st = before; int X = (int)r.X, Y = (int)r.Y, W = min((int)r.Width, st.base->w - X), H = min((int)r.Height, st.base->h - Y); if (W > 8 && H > 8) { st.base = crop(st.base, X, Y, W, H); for (auto &k : st.v) { k.a.X -= (float)X; k.b.X -= (float)X; k.a.Y -= (float)Y; k.b.Y -= (float)Y; } push(before); tool = ARROW; } dirty = true; redraw(); return; }
        push(before); cur = (int)st.v.size() - 1; redraw(); // stays picked, so it can be resized straight away
    }
    void typed(const char *t) override { if (!typing || cur < 0) return; for (const char *p = t; *p; p++) if ((unsigned char)*p < 32) return; st.v[(size_t)cur].s += t; dirty = true; redraw(); }
    bool key(unsigned k, unsigned m) override {
        bool ctrl = m & GDK_CONTROL_MASK; unsigned l = gdk_keyval_to_lower(k);
        if (typing) { auto &t = st.v[(size_t)cur].s; if (k == GDK_KEY_Escape) endType(); else if (k == GDK_KEY_BackSpace) { if (!t.empty()) t.erase((size_t)(g_utf8_find_prev_char(t.c_str(), t.c_str() + t.size()) - t.c_str())); } else if (k == GDK_KEY_Return || k == GDK_KEY_KP_Enter) t += '\n'; else return ctrl; dirty = true; redraw(); return true; }
        if (ctrl && l == 'z') { click(m & GDK_SHIFT_MASK ? REDO : UNDO); return true; } if (ctrl && l == 'y') { click(REDO); return true; } if (ctrl && l == 'c' && !onDone) { click(COPY); return true; } if (ctrl && l == 's' && !onDone) { click(SAVE); return true; }
        if ((k == GDK_KEY_Delete || k == GDK_KEY_BackSpace) && cur >= 0) { before = st; st.v.erase(st.v.begin() + cur); cur = -1; push(before); redraw(); return true; }
        if (ctrl && (k == GDK_KEY_plus || k == GDK_KEY_equal || k == GDK_KEY_KP_Add)) { click(ZIN); return true; } if (ctrl && (k == GDK_KEY_minus || k == GDK_KEY_KP_Subtract)) { click(ZOUT); return true; } if (ctrl && (k == '0' || k == GDK_KEY_KP_0)) { click(ZFIT); return true; }
        if (k == GDK_KEY_Page_Up || k == GDK_KEY_Page_Down) { panY += (k == GDK_KEY_Page_Down ? .8f : -.8f) * view.Height; redraw(); return true; } if (k == GDK_KEY_Escape && cur >= 0) { cur = -1; redraw(); return true; } return false;
    }
    const char *cursor(float x, float y) override { if (!view.Contains(x, y) || at(x, y)) return nullptr; if (int k = gripAt(x, y)) return st.v[(size_t)cur].t == ARROW ? "move" : k == 2 || k == 3 ? "nesw-resize" : "nwse-resize"; return area_.Contains(x, y) ? (tool == SELECT ? nullptr : tool == WRITE ? "text" : "crosshair") : nullptr; }
    void click(int id) override {
        if (id >= COLOR && id < COLOR + 6) { color = inks()[id - COLOR]; if (cur >= 0) { if (!typing) push(st); st.v[(size_t)cur].c = color; dirty = true; } redraw(); return; }
        endType(); if (id >= TOOL && id < TOOL + 8) { tool = (Tool)(id - TOOL); cur = -1; note.clear(); }
        if (id == UNDO && !undo.empty()) { redo.push_back(st); st = undo.back(); undo.pop_back(); cur = -1; dirty = changed = true; } if (id == REDO && !redo.empty()) { undo.push_back(st); st = redo.back(); redo.pop_back(); cur = -1; dirty = changed = true; }
        if (id == COPY) note = copyImage(*output()) ? "Copied. Paste it anywhere with Ctrl+V" : "The picture couldn't be copied. Try again"; if (id == FRAME) { frame = !frame; changed = dirty = true; note = frame ? "Shadow border added" : "Shadow border removed"; }
        if (id == SIZE) { RF a; for (auto &q : hits) if (q.id == SIZE) a = q.r; showMenu(RF(a.X + 60, a.Y, 110, a.Height), {"Small", "Medium", "Large", "Extra large"}, size, 170, [this](int k) { size = k; if (cur >= 0 && cur < (int)st.v.size() && st.v[(size_t)cur].t != MARK && st.v[(size_t)cur].t != BLUR) { push(st); st.v[(size_t)cur].u = unit(); dirty = true; } redraw(); }); }
        if (id == ZIN || id == ZOUT) zoomTo(z * (id == ZIN ? 1.25f : .8f), view.X + view.Width / 2, view.Y + view.Height / 2); if (id == ZFIT) { float s = (float)gtk_widget_get_scale_factor(h); if (fabsf(z * s - 1) < .01f) { mag = fitZ; panX = panY = 0; } else zoomTo(1 / s, view.X + view.Width / 2, view.Y + view.Height / 2); }
        if (id == SAVE) saveFile(); if (id == DONE) { onDone(flatten(st.base, st.v)); destroy(); return; } redraw();
    }
    bool saveFile() { makeDir(folder); string p = freePath(folder, "Screenshot " + stamp(), ".png"); auto d = toPng(*output()); bool ok = !d.empty() && writeFile(p, d.data(), d.size()); note = ok ? "Saved " + leaf(p) : cant; if (ok) changed = false; return ok; }
    void closing() override {
        if (!changed) { destroy(); return; } endType(); auto f = [this](int r) { if (r < 0 || r == 2) return; if (r == 0) { if (onDone) onDone(flatten(st.base, st.v)); else if (!saveFile()) { redraw(); return; } } destroy(); };
        if (onDone) alert("Keep your changes to this picture?", "", {"Keep", "Discard", "Cancel"}, f); else alert("Save this screenshot?", "It hasn't been saved yet.", {"Save", "Don't save", "Cancel"}, f);
    }
};
static Editor *openEditor(Img img, const string &folder, Win *owner = nullptr, std::function<void(Img)> done = nullptr) {
    auto *e = new Editor; e->st.base = img; e->folder = folder; e->onDone = done; e->changed = !done; e->modal = owner; int w = max(980, min(1500, img->w + 60)), h = max(560, min(1000, img->h + 220)); GdkRectangle m = {0, 0, 1920, 1080}; if (GdkMonitor *q = gdk_display_get_monitor(gdk_display_get_default(), 0)) gdk_monitor_get_workarea(q, &m);
    e->create("editor", "Screenshot", min(w, m.width - 40), min(h, m.height - 60), true, owner, 900, 480); e->show(); return e; // a new screenshot asks before it is thrown away
}
