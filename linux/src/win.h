// One window. Screens are redrawn whole and register their clickable parts as they go. Menus and messages are drawn
// inside the window, because Wayland doesn't let a program place other windows itself.
#pragma once
#include <gdk/gdkkeysyms.h>
#include "draw.h"
enum { W_CLOSE = 90001, W_MIN, W_ZOOM, S_BACK = 90100, S_ITEM = 90200 };
static bool gX11 = true; static GtkApplication *gApp;
static void loadTheme(int d) { if (d < 0) { gboolean v = FALSE; char *n = 0; g_object_get(gtk_settings_get_default(), "gtk-application-prefer-dark-theme", &v, "gtk-theme-name", &n, NULL); d = v || (n && strstr(n, "ark")); g_free(n); } gDark = d; T = gDark ? DARK : LIGHT; }
struct Win {
    GtkWidget *h = nullptr, *area = nullptr, *over = nullptr, *entry = nullptr; GtkIMContext *im = nullptr; int hover = 0, press = 0, focus = 0; bool keys = false, resizable = false, gone = false, modal = false, still = false; float titleH = 46, pw = 0, ph = 0, mx = 0, my = 0; string cls;
    struct Hit { int id; RF r; bool on; }; std::vector<Hit> hits; std::vector<int> switches; static std::vector<Win *> &all() { static std::vector<Win *> v; return v; }
    std::shared_ptr<bool> alive = std::make_shared<bool>(true); // for work that finishes later
    virtual ~Win() { *alive = false; if (im) g_object_unref(im); }
    virtual void paint(G, float w, float h) = 0;
    virtual void click(int) {}
    virtual void down(float, float, int) {}
    virtual void move(float, float, bool) {}
    virtual void up(float, float) {}
    virtual void wheel(float, unsigned) {}
    virtual bool key(unsigned, unsigned) { return false; }
    virtual void typed(const char *) {}
    virtual const char *cursor(float, float) { return nullptr; }
    virtual void closing() { destroy(); } // the red button
    virtual void sized() {}
    virtual void activated() {}
    void redraw() { if (!gone && area) gtk_widget_queue_draw(area); }
    int at(float x, float y) { for (size_t i = hits.size(); i--;) if (hits[i].r.Contains(x, y)) return hits[i].on ? hits[i].id : -1; return 0; }
    void hit(int id, RF r, bool on = true) { hits.push_back({id, r, on}); }
    bool hot(int id) { return hover == id && (!press || press == id); }
    void ring(G g, int id, RF r, float rad) { if (keys && focus == id) { r.Inflate(2.5f, 2.5f); strokeR(g, r, rad + 2.5f, (T.accent & 0xFFFFFF) | 0xB0000000, 2.5f); } }

    // --- controls
    void lights(G g, bool zoom) { // window buttons: red closes, blue minimises and maximises
        const Col red = 0xFFD6302A, blue = 0xFF1F6FD6; bool active = gtk_window_is_active(GTK_WINDOW(h));
        for (int i = 0; i < (zoom ? 3 : 2); i++) {
            int id = W_CLOSE + i; float x = 24.f + i * 25, y = titleH / 2; RF r(x - 9, y - 9, 18, 18); bool lit = active || (hover >= W_CLOSE && hover <= W_ZOOM);
            fillR(g, r, 2.5f, lit ? (i ? blue : red) : gDark ? 0xFF5A5A60 : 0xFFB4B4BC); if (hot(id)) fillR(g, r, 2.5f, press == id ? 0x40000000 : 0x24000000); pen(g, 0xFFFFFFFF, 1.6f);
            if (i == 0) { line(g, x - 3.6f, y - 3.6f, x + 3.6f, y + 3.6f); line(g, x - 3.6f, y + 3.6f, x + 3.6f, y - 3.6f); } else if (i == 1) line(g, x - 4, y + 3, x + 4, y + 3); else { cairo_new_path(g); cairo_rectangle(g, x - 4, y - 4, 8, 8); cairo_stroke(g); }
            hit(id, RF(x - 12, y - 12, 24, 24));
        }
    }
    enum Style { PLAIN, PRIMARY, DANGER, SOFT };
    void button(G g, int id, const string &t, RF r, Style st = PLAIN, bool on = true, float size = 13, Icon ic = I_NONE) {
        bool col = (st == PRIMARY || st == DANGER) && on, dn = on && press == id && hover == id; float rad = min(10.f, r.Height * .28f); Col fg = col ? 0xFFFFFFFF : on ? T.text : (T.dim & 0xFFFFFF) | 0x80000000, tint = st == PRIMARY ? T.accent : T.red;
        face(g, r, rad, tint, col, dn, !on); if (hot(id) && on && !dn) fillR(g, r, rad, col ? 0x1FFFFFFF : gDark ? 0x12FFFFFF : 0x08000000);
        if (ic == I_NONE) text(g, t, r, size, fg, CENTER, true); else if (t.empty()) drawIcon(g, ic, r.X + r.Width / 2, r.Y + r.Height / 2, fg, size / 14);
        else { float k = size / 14.5f, iw = 18 * k + 5, tw = textW(g, t, size, true), x = r.X + (r.Width - iw - tw) / 2; drawIcon(g, ic, x + 9 * k, r.Y + r.Height / 2, fg, k); text(g, t, RF(x + iw, r.Y, tw + 4, r.Height), size, fg, LEFT, true); }
        hit(id, r, on); ring(g, id, r, rad);
    }
    void quiet(G g, int id, Icon ic, RF r, bool on = true) { // an icon that shows its edge only under the pointer
        if (hot(id) && on) fillR(g, r, 7, press == id ? (gDark ? 0x2EFFFFFF : 0x1F000000) : gDark ? 0x1CFFFFFF : 0x0F000000); drawIcon(g, ic, r.X + r.Width / 2, r.Y + r.Height / 2, on ? T.dim : (T.dim & 0xFFFFFF) | 0x50000000, ic == I_GEAR ? 1.1f : .9f); hit(id, r, on); ring(g, id, r, 7);
    }
    void segmented(G g, int id0, const std::vector<string> &t, int sel, RF r, bool on = true, float size = 13) {
        float rad = min(10.f, r.Height * .3f); fillR(g, r, rad, T.field); float w = (r.Width - 4) / (float)t.size();
        for (size_t i = 0; i < t.size(); i++) { RF c(r.X + 2 + w * (float)i, r.Y + 2, w, r.Height - 4); if ((int)i == sel) face(g, c, rad - 2, 0, false); text(g, t[i], c, size, on ? ((int)i == sel ? T.text : T.dim) : (T.dim & 0xFFFFFF) | 0x90000000, CENTER, (int)i == sel); hit(id0 + (int)i, c, on); ring(g, id0 + (int)i, c, rad - 2); }
    }
    void toggle(G g, int id, bool v, float right, float cy, RF row, bool on = true) {
        RF r(right - 38, cy - 11, 38, 22); fillR(g, r, 11, v ? T.green : gDark ? 0xFF505055 : 0xFFDCDCE1); float x = v ? r.GetRight() - 11 : r.X + 11; dot(g, x, cy + .8f, 9.3f, 0x1F000000); dot(g, x, cy, 9, T.knob);
        if (!on) fillR(g, r, 11, (T.card & 0xFFFFFF) | 0x90000000); hit(id, row, on); switches.push_back(id); ring(g, id, r, 11);
    }
    void popup(G g, int id, const string &v, RF row, float labelW, bool on = true) {
        Col c = on ? T.dim : (T.dim & 0xFFFFFF) | 0xA0000000; float cy = row.Y + row.Height / 2, x = row.GetRight() - 18; if (hot(id) && on) fillR(g, RF(row.X + labelW - 8, row.Y + 5, row.Width - labelW + 2, row.Height - 10), 7, T.field);
        text(g, v, RF(row.X + labelW, row.Y, row.Width - labelW - 30, row.Height), 13, c, RIGHT); pen(g, c, 1.3f); Pt a[3] = {{x - 4, cy - 1.8f}, {x, cy + 2.2f}, {x + 4, cy - 1.8f}}; poly(g, a, 3, false); cairo_stroke(g); hit(id, row, on); ring(g, id, RF(row.X + labelW - 6, row.Y + 5, row.Width - labelW, row.Height - 10), 7);
    }

    // --- menus and messages
    struct Sheet { bool menu = true; std::vector<string> items; int sel = -1, cur = -1; RF at; float width = 0, scroll = 0; string title, body; std::function<void(int)> done; }; std::unique_ptr<Sheet> sheet;
    void showMenu(RF anchor, const std::vector<string> &items, int sel, float width, std::function<void(int)> f) { sheet.reset(new Sheet); sheet->items = items; sheet->sel = sheet->cur = sel; sheet->width = width; sheet->at = anchor; sheet->done = f; press = 0; redraw(); } // f gets the choice, only if one is made
    void alert(const string &title, const string &body, const std::vector<string> &btn = {"OK"}, std::function<void(int)> f = nullptr) { sheet.reset(new Sheet); sheet->menu = false; sheet->title = title; sheet->body = body; sheet->items = btn; sheet->done = f; press = 0; keys = false; redraw(); } // f gets the button, or -1
    void endSheet(int r) { if (!sheet) return; auto f = std::move(sheet->done); bool m = sheet->menu; sheet.reset(); hover = press = 0; redraw(); if (f && (!m || r >= 0)) f(r); }
    static void shade(G g, RF r, float rad) { for (int i = 7; i > 0; i--) { RF q = r; q.Inflate((float)i * 1.6f, (float)i * 1.6f); q.Offset(0, 3); fillR(g, q, rad + (float)i * 1.6f, 0x08000000); } }
    void paintSheet(G g, float w, float ht) {
        hits.clear(); hit(S_BACK, RF(0, 0, w, ht)); auto &s = *sheet;
        if (s.menu) {
            float n = (float)s.items.size(), tot = n * 30 + 12, H = min(tot, ht - 16), W = min(s.width, w - 16), x = max(8.f, min(s.at.GetRight() - W, w - W - 8)), y = s.at.Y - 6 - 30 * (float)max(0, s.sel) + (s.at.Height - 30) / 2; y = max(8.f, min(y, ht - H - 8)); s.scroll = max(0.f, min(tot - H, s.scroll)); RF b(x, y, W, H); shade(g, b, 10); fillR(g, b, 10, gDark ? T.card : T.bg); strokeR(g, RF(x + .5f, y + .5f, W - 1, H - 1), 10, T.line); cairo_save(g); roundPath(g, b, 10); cairo_clip(g);
            for (int i = 0; i < (int)s.items.size(); i++) { float a = y + 6 + (float)i * 30 - s.scroll; if (a < y - 30 || a > y + H) continue; RF r(x + 6, a, W - 12, 30); hit(S_ITEM + i, meet(r, b)); if (hover == S_ITEM + i) s.cur = i; bool on = i == s.cur; if (on) fillR(g, r, 6, T.accent); if (i == s.sel) { pen(g, on ? 0xFFFFFFFF : T.text, 1.8f); Pt q[3] = {{x + 15, a + 15.5f}, {x + 18.5f, a + 19}, {x + 25, a + 11}}; poly(g, q, 3, false); cairo_stroke(g); } text(g, s.items[(size_t)i], RF(x + 34, a, W - 48, 30), 13, on ? 0xFFFFFFFF : T.text); } cairo_restore(g);
        } else {
            fillR(g, RF(0, 0, w, ht), 12, gDark ? 0x90000000 : 0x55000000); float W = min(420.f, w - 28), bh = s.body.empty() ? -8 : textH(g, s.body, W - 52, 13), th = textH(g, s.title, W - 52, 15, true), H = 24 + th + 10 + bh + 20 + 32 + 20, x = (w - W) / 2, y = max(8.f, (ht - H) / 2); RF b(x, y, W, H); shade(g, b, 14); fillR(g, b, 14, T.bg); strokeR(g, RF(x + .5f, y + .5f, W - 1, H - 1), 14, T.line);
            text(g, s.title, RF(x + 26, y + 24, W - 52, th + 4), 15, T.text, LEFT, true, true); text(g, s.body, RF(x + 26, y + 24 + th + 10, W - 52, bh + 4), 13, T.dim, LEFT, false, true); hit(-2, b, false); float r = x + W - 22; for (int i = 0; i < (int)s.items.size(); i++) { float bw = max(76.f, textW(g, s.items[(size_t)i], 13, true) + 30); button(g, S_ITEM + i, s.items[(size_t)i], RF(r - bw, y + H - 52, bw, 32), i ? PLAIN : PRIMARY); r -= bw + 10; }
        }
    }
    bool sheetKey(unsigned k) {
        auto &s = *sheet; int n = (int)s.items.size(); if (k == GDK_KEY_Escape) { endSheet(-1); return true; } if (k == GDK_KEY_Return || k == GDK_KEY_KP_Enter || k == GDK_KEY_space) { endSheet(s.menu ? s.cur : keys && focus >= S_ITEM ? focus - S_ITEM : 0); return true; }
        if (s.menu && (k == GDK_KEY_Down || k == GDK_KEY_Up)) { hover = 0; s.cur = k == GDK_KEY_Down ? (s.cur + 1) % n : (s.cur + n - (s.cur < 0 ? 0 : 1)) % n; float y = (float)s.cur * 30; s.scroll = max(min(s.scroll, y), y - ph + 60); redraw(); } if (!s.menu && k == GDK_KEY_Tab) { keys = true; focus = S_ITEM + (focus >= S_ITEM ? (focus - S_ITEM + 1) % n : 0); redraw(); } return true;
    }

    // --- a line of text being edited, on top of the drawing
    std::function<void(const string &, bool)> edited; float entrySize = 0;
    void edit(RF r, const string &t, float size, bool bold, std::function<void(const string &, bool)> f) { // f(text, keep)
        endEdit(true); edited = f; gtk_entry_set_text(GTK_ENTRY(entry), t.c_str()); GtkCssProvider *p = (GtkCssProvider *)g_object_get_data(G_OBJECT(entry), "css"); string c = fmt("entry{font-family:'%s';font-size:%.1fpx;color:#%06x;caret-color:#%06x;background:transparent;border:none;box-shadow:none;outline:none;padding:0;margin:0;min-height:0} entry selection{background:#%06x;color:#fff}", bold ? "Inter App Semi" : "Inter App", (double)size, T.text & 0xFFFFFF, T.accent & 0xFFFFFF, T.accent & 0xFFFFFF); gtk_css_provider_load_from_data(p, c.c_str(), -1, 0);
        gtk_widget_set_halign(entry, GTK_ALIGN_START); gtk_widget_set_valign(entry, GTK_ALIGN_START); gtk_widget_set_size_request(entry, (int)r.Width, (int)r.Height); gtk_widget_set_margin_start(entry, (int)r.X); gtk_widget_set_margin_top(entry, (int)r.Y); gtk_widget_show(entry); gtk_widget_grab_focus(entry); redraw();
    }
    void endEdit(bool keep) { if (!edited) return; auto f = std::move(edited); edited = nullptr; string t = gtk_entry_get_text(GTK_ENTRY(entry)); gtk_widget_hide(entry); gtk_widget_grab_focus(area); f(t, keep); redraw(); }

    // --- window plumbing
    void create(const char *name, const char *title, int w, int ht, bool sizable, Win *owner = nullptr, int minW = 0, int minH = 0) {
        resizable = sizable; cls = name; h = gtk_application_window_new(gApp); GtkWindow *q = GTK_WINDOW(h); gtk_window_set_title(q, title); gtk_window_set_icon_name(q, "quanticlip"); GtkWidget *bar = gtk_event_box_new(); gtk_widget_set_size_request(bar, -1, 0); gtk_window_set_titlebar(q, bar); gtk_widget_show(bar);
        gtk_style_context_add_class(gtk_widget_get_style_context(h), "qc"); over = gtk_overlay_new(); area = gtk_drawing_area_new(); entry = gtk_entry_new(); GtkCssProvider *p = gtk_css_provider_new(); gtk_style_context_add_provider(gtk_widget_get_style_context(entry), GTK_STYLE_PROVIDER(p), GTK_STYLE_PROVIDER_PRIORITY_USER); g_object_set_data_full(G_OBJECT(entry), "css", p, g_object_unref); gtk_entry_set_has_frame(GTK_ENTRY(entry), FALSE); gtk_entry_set_width_chars(GTK_ENTRY(entry), 1);
        gtk_container_add(GTK_CONTAINER(over), area); gtk_overlay_add_overlay(GTK_OVERLAY(over), entry); gtk_container_add(GTK_CONTAINER(h), over); gtk_widget_set_no_show_all(entry, TRUE); gtk_widget_set_can_focus(area, TRUE); if (sizable) { gtk_window_set_default_size(q, w, ht); gtk_widget_set_size_request(area, minW, minH); } else { gtk_widget_set_size_request(area, w, ht); gtk_window_set_resizable(q, FALSE); }
        if (owner) { gtk_window_set_transient_for(q, GTK_WINDOW(owner->h)); gtk_window_set_position(q, GTK_WIN_POS_CENTER_ON_PARENT); if (modal) gtk_window_set_modal(q, TRUE); } else gtk_window_set_position(q, GTK_WIN_POS_CENTER);
        gtk_widget_add_events(area, GDK_POINTER_MOTION_MASK | GDK_BUTTON_PRESS_MASK | GDK_BUTTON_RELEASE_MASK | GDK_SCROLL_MASK | GDK_SMOOTH_SCROLL_MASK | GDK_LEAVE_NOTIFY_MASK | GDK_KEY_PRESS_MASK); im = gtk_im_multicontext_new();
#define SIG(o, n, ...) g_signal_connect(o, n, G_CALLBACK((__VA_ARGS__)), this)
        SIG(area, "draw", +[](GtkWidget *, cairo_t *g, Win *t) { t->draw(g); return (gboolean)TRUE; }); SIG(area, "motion-notify-event", +[](GtkWidget *, GdkEventMotion *e, Win *t) { t->onMove((float)e->x, (float)e->y, e->state & GDK_BUTTON1_MASK); return (gboolean)TRUE; });
        SIG(area, "leave-notify-event", +[](GtkWidget *, GdkEventCrossing *, Win *t) { if (t->hover) { t->hover = 0; t->redraw(); } return (gboolean)FALSE; }); SIG(area, "button-press-event", +[](GtkWidget *, GdkEventButton *e, Win *t) { t->onDown(e); return (gboolean)TRUE; }); SIG(area, "button-release-event", +[](GtkWidget *, GdkEventButton *e, Win *t) { if (e->button == 1) t->onUp((float)e->x, (float)e->y); return (gboolean)TRUE; });
        SIG(area, "scroll-event", +[](GtkWidget *, GdkEventScroll *e, Win *t) { double x = 0, d = 0; if (e->direction == GDK_SCROLL_SMOOTH) gdk_event_get_scroll_deltas((GdkEvent *)e, &x, &d); else d = e->direction == GDK_SCROLL_DOWN ? 1 : e->direction == GDK_SCROLL_UP ? -1 : 0; if (t->sheet) { if (t->sheet->menu) t->sheet->scroll += (float)d * 45; t->redraw(); } else t->wheel((float)(-d * 120), e->state); return (gboolean)TRUE; });
        SIG(h, "key-press-event", +[](GtkWidget *, GdkEventKey *e, Win *t) { return (gboolean)t->onKey(e); }); SIG(h, "delete-event", +[](GtkWidget *, GdkEvent *, Win *t) { t->closing(); return (gboolean)TRUE; }); SIG(h, "notify::is-active", +[](GObject *, GParamSpec *, Win *t) { if (t->gone) return; if (gtk_window_is_active(GTK_WINDOW(t->h))) t->activated(); else if (t->sheet && t->sheet->menu) t->endSheet(-1); t->redraw(); }); SIG(area, "size-allocate", +[](GtkWidget *, GtkAllocation *, Win *t) { t->sized(); });
        SIG(entry, "activate", +[](GtkEntry *, Win *t) { t->endEdit(true); }); SIG(entry, "focus-out-event", +[](GtkWidget *, GdkEvent *, Win *t) { if (gtk_window_is_active(GTK_WINDOW(t->h))) t->endEdit(true); return (gboolean)FALSE; }); SIG(im, "commit", +[](GtkIMContext *, const char *s, Win *t) { t->typed(s); }); SIG(area, "realize", +[](GtkWidget *w, Win *t) { gtk_im_context_set_client_window(t->im, gtk_widget_get_window(w)); });
        all().push_back(this); gtk_widget_show_all(over); gtk_widget_grab_focus(area);
    }
    void show() { gtk_widget_show(h); gtk_window_present(GTK_WINDOW(h)); }
    void destroy() { if (gone) return; gone = true; auto &v = all(); v.erase(std::remove(v.begin(), v.end(), this), v.end()); *alive = false; edited = nullptr; for (GtkWidget *w : {h, area, entry}) g_signal_handlers_disconnect_by_data(w, this); g_signal_handlers_disconnect_by_data(im, this); gtk_widget_destroy(h); destroyed(); g_idle_add([](gpointer p) { delete (Win *)p; return (gboolean)FALSE; }, this); }
    virtual void destroyed() {}
    bool zoomed() { return gtk_window_is_maximized(GTK_WINDOW(h)); }
    void draw(cairo_t *g) {
        pw = (float)gtk_widget_get_allocated_width(area); ph = (float)gtk_widget_get_allocated_height(area); GdkWindow *gw = gtk_widget_get_window(h); bool round = !zoomed() && !still && gdk_screen_is_composited(gtk_widget_get_screen(h)) && !(gdk_window_get_state(gw) & (GDK_WINDOW_STATE_TILED | GDK_WINDOW_STATE_FULLSCREEN));
        cairo_push_group(g); ink(g, T.bg); cairo_paint(g); hits.clear(); switches.clear(); paint(g, pw, ph); if (sheet) paintSheet(g, pw, ph); if (!zoomed()) strokeR(g, RF(.5f, .5f, pw - 1, ph - 1), round ? 12 : 0, gDark ? 0xFF48484D : 0xFFD0D0D6); cairo_pop_group_to_source(g); if (round) { roundPath(g, RF(0, 0, pw, ph), 12.5f); cairo_fill(g); } else cairo_paint(g);
    }
    void onMove(float x, float y, bool b) { mx = x; my = y; int n = at(x, y); if (n != hover) { hover = n; redraw(); } if (!sheet) move(x, y, b); const char *c = sheet ? nullptr : cursor(x, y); setCursor(c); }
    string shape; void setCursor(const char *c) { string n = c ? c : ""; if (n == shape) return; shape = n; GdkCursor *q = c ? gdk_cursor_new_from_name(gtk_widget_get_display(area), c) : 0; gdk_window_set_cursor(gtk_widget_get_window(area), q); if (q) g_object_unref(q); }
    void onDown(GdkEventButton *e) {
        if (e->button != 1) return; float x = (float)e->x, y = (float)e->y; if (edited) endEdit(true); int i = at(x, y); if (e->type == GDK_3BUTTON_PRESS) return;
        if (e->type == GDK_2BUTTON_PRESS) { if (!i && y < titleH && resizable && !sheet) zoom(); else if (!i && !sheet) down(x, y, 2); return; } // the two presses themselves have already been handled
        gtk_widget_grab_focus(area); keys = false; press = i; focus = i > 0 ? i : 0; if (!i && !sheet) { if (y < titleH) { gtk_window_begin_move_drag(GTK_WINDOW(h), 1, (int)e->x_root, (int)e->y_root, e->time); return; } down(x, y, 1); } lastSwitch = i && i == lastSwitch && e->time - pressAt < 350 && std::find(switches.begin(), switches.end(), i) != switches.end() ? -1 : i; pressAt = e->time; redraw();
    }
    int lastSwitch = 0; unsigned pressAt = 0;
    void onUp(float x, float y) { int p = press; press = 0; redraw(); if (p > 0) { if (at(x, y) == p && lastSwitch != -1) go(p); } else if (!p && !sheet) up(x, y); } // a double-click must not flip a switch on and off again
    bool onKey(GdkEventKey *e) {
        unsigned k = e->keyval, m = e->state & gtk_accelerator_get_default_mod_mask(); if (edited) { if (k == GDK_KEY_Escape) { endEdit(false); return true; } if (k == GDK_KEY_Tab) { endEdit(true); return true; } return false; } if (sheet) return sheetKey(k); if (key(k, m)) return true; if (gone) return true;
        if ((k == GDK_KEY_Tab || k == GDK_KEY_ISO_Left_Tab) && !hits.empty()) { int n = (int)hits.size(), i = -1, d = k == GDK_KEY_Tab ? 1 : n - 1; for (int j = 0; j < n; j++) if (hits[(size_t)j].id == focus) i = j; if (i < 0) i = d == 1 ? n - 1 : 0; for (int j = 0; j < n; j++) { i = (i + d) % n; if (hits[(size_t)i].on && hits[(size_t)i].id < W_CLOSE) break; } focus = hits[(size_t)i].id; keys = true; redraw(); return true; }
        if ((k == GDK_KEY_space || k == GDK_KEY_Return) && keys && focus) { for (auto &q : hits) if (q.id == focus && q.on) { go(focus); break; } return true; } return gtk_im_context_filter_keypress(im, e);
    }
    void go(int id) { if (id == S_BACK) { if (sheet && sheet->menu) endSheet(-1); } else if (id >= S_ITEM) endSheet(id - S_ITEM); else if (id == W_CLOSE) closing(); else if (id == W_MIN) gtk_window_iconify(GTK_WINDOW(h)); else if (id == W_ZOOM) zoom(); else click(id); }
    virtual void zoom() { if (zoomed()) gtk_window_unmaximize(GTK_WINDOW(h)); else gtk_window_maximize(GTK_WINDOW(h)); }
};
static void later(int ms, std::function<void()> f) { g_timeout_add((guint)ms, [](gpointer p) { auto *q = (std::function<void()> *)p; (*q)(); delete q; return (gboolean)FALSE; }, new std::function<void()>(f)); }
static void onMain(std::function<void()> f) { g_idle_add_full(G_PRIORITY_DEFAULT, [](gpointer p) { auto *q = (std::function<void()> *)p; (*q)(); delete q; return (gboolean)FALSE; }, new std::function<void()>(f), 0); } // from any thread
static bool openPath(const string &p) { // in the person's usual program, without passing on the settings of the AppImage or snap
    GError *e = 0; char *u = g_filename_to_uri(p.c_str(), 0, 0); GdkAppLaunchContext *c = gdk_display_get_app_launch_context(gdk_display_get_default()); for (const char *v : {"GSETTINGS_SCHEMA_DIR", "GDK_PIXBUF_MODULE_FILE", "GTK_IM_MODULE_FILE", "GIO_MODULE_DIR", "GTK_USE_PORTAL"}) g_app_launch_context_unsetenv(G_APP_LAUNCH_CONTEXT(c), v); bool ok = g_app_info_launch_default_for_uri(u, G_APP_LAUNCH_CONTEXT(c), &e); if (!ok) { g_warning("open: %s", e->message); g_error_free(e); } g_free(u); g_object_unref(c); return ok;
}
static void reveal(const string &p) { // the folder, with the file picked out where the file manager can do that
    GDBusConnection *b = g_bus_get_sync(G_BUS_TYPE_SESSION, 0, 0); char *u = g_filename_to_uri(p.c_str(), 0, 0); const char *v[] = {u, 0}; if (!b) { openPath(dirOf(p)); g_free(u); return; }
    g_dbus_connection_call(b, "org.freedesktop.FileManager1", "/org/freedesktop/FileManager1", "org.freedesktop.FileManager1", "ShowItems", g_variant_new("(^ass)", v, ""), 0, G_DBUS_CALL_FLAGS_NONE, 4000, 0, [](GObject *s, GAsyncResult *r, gpointer q) { auto *p = (string *)q; GVariant *v = g_dbus_connection_call_finish((GDBusConnection *)s, r, 0); if (v) g_variant_unref(v); else openPath(dirOf(*p)); delete p; }, new string(p)); g_free(u); g_object_unref(b);
}
