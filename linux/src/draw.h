// The drawing toolkit: everything in the app's windows is painted here, with the same shapes, colours and type as on Windows.
#pragma once
#include <cairo.h>
#include <gtk/gtk.h>
#include <pango/pangocairo.h>
#include <fontconfig/fontconfig.h>
#include "base.h"
typedef cairo_t *G; typedef uint32_t Col;
struct Pt { float X = 0, Y = 0; };
struct RF { float X = 0, Y = 0, Width = 0, Height = 0; RF() {} RF(float x, float y, float w, float h) : X(x), Y(y), Width(w), Height(h) {} float GetRight() const { return X + Width; } float GetBottom() const { return Y + Height; } void Inflate(float a, float b) { X -= a; Y -= b; Width += 2 * a; Height += 2 * b; } void Offset(float a, float b) { X += a; Y += b; } bool Contains(float x, float y) const { return x >= X && y >= Y && x < GetRight() && y < GetBottom(); } };
static RF meet(RF a, RF b) { float x = max(a.X, b.X), y = max(a.Y, b.Y), r = min(a.GetRight(), b.GetRight()), d = min(a.GetBottom(), b.GetBottom()); return RF(x, y, max(0.f, r - x), max(0.f, d - y)); }
struct Theme { Col bg, card, line, text, dim, accent, field, fieldHot, red, green, knob, seg; };
static const Theme LIGHT = {0xFFFFFFFF, 0xFFF5F5F7, 0xFFE3E3E8, 0xFF1D1D1F, 0xFF55555A, 0xFFD6302A, 0xFFE8E8ED, 0xFFDDDDE3, 0xFFD6302A, 0xFF34C759, 0xFFFFFFFF, 0xFFFFFFFF};
static const Theme DARK = {0xFF161618, 0xFF232326, 0xFF38383C, 0xFFF5F5F7, 0xFFBDBDC4, 0xFFFF5A50, 0xFF2C2C2F, 0xFF3C3C40, 0xFFFF453A, 0xFF30D158, 0xFFFFFFFF, 0xFF636368};
static Theme T = LIGHT; static bool gDark = false;

// ---- pictures
struct Bmp { cairo_surface_t *s; int w, h; Bmp(int W, int H) : s(cairo_image_surface_create(CAIRO_FORMAT_RGB24, W, H)), w(W), h(H) {} explicit Bmp(cairo_surface_t *q) : s(q), w(cairo_image_surface_get_width(q)), h(cairo_image_surface_get_height(q)) {} ~Bmp() { cairo_surface_destroy(s); } Bmp(const Bmp &) = delete; int GetWidth() const { return w; } int GetHeight() const { return h; }
    uint32_t *row(int y) const { return (uint32_t *)(cairo_image_surface_get_data(s) + (size_t)y * cairo_image_surface_get_stride(s)); } };
typedef std::shared_ptr<Bmp> Img;
static Img picture(int w, int h, const uint32_t *px, int stride) { Img b = std::make_shared<Bmp>(w, h); cairo_surface_flush(b->s); for (int y = 0; y < h; y++) memcpy(b->row(y), px + (size_t)y * stride, (size_t)w * 4); cairo_surface_mark_dirty(b->s); return b; }
static Img crop(const Img &i, int x, int y, int w, int h) { cairo_surface_flush(i->s); return picture(w, h, i->row(y) + x, cairo_image_surface_get_stride(i->s) / 4); }
static Img solid(cairo_surface_t *q) { // any loaded picture, on white
    if (!q || cairo_surface_status(q) || cairo_image_surface_get_width(q) < 1) { if (q) cairo_surface_destroy(q); return nullptr; } Img b = std::make_shared<Bmp>(cairo_image_surface_get_width(q), cairo_image_surface_get_height(q)); cairo_t *g = cairo_create(b->s); cairo_set_source_rgb(g, 1, 1, 1); cairo_paint(g); cairo_set_source_surface(g, q, 0, 0); cairo_paint(g); cairo_destroy(g); cairo_surface_destroy(q); return b;
}
static Img loadPng(const string &p) { return solid(cairo_image_surface_create_from_png(p.c_str())); }
typedef std::vector<uint8_t> Bytes;
static Bytes toPng(const Bmp &b) { Bytes r; cairo_surface_write_to_png_stream(b.s, [](void *u, const unsigned char *d, unsigned n) { auto *v = (Bytes *)u; v->insert(v->end(), d, d + n); return CAIRO_STATUS_SUCCESS; }, &r); return r; }
static Img fromPng(const Bytes &d) { struct R { const Bytes *d; size_t at; } r{&d, 0}; return solid(cairo_image_surface_create_from_png_stream([](void *u, unsigned char *o, unsigned n) { auto *r = (R *)u; if (r->at + n > r->d->size()) return CAIRO_STATUS_READ_ERROR; memcpy(o, r->d->data() + r->at, n); r->at += n; return CAIRO_STATUS_SUCCESS; }, &r)); }
static void paintImg(G g, const Bmp &b, RF r, cairo_filter_t f = CAIRO_FILTER_GOOD) { if (r.Width <= 0 || r.Height <= 0) return; cairo_save(g); cairo_rectangle(g, r.X, r.Y, r.Width, r.Height); cairo_clip(g); cairo_translate(g, r.X, r.Y); cairo_scale(g, r.Width / b.w, r.Height / b.h); cairo_set_source_surface(g, b.s, 0, 0); cairo_pattern_set_filter(cairo_get_source(g), f); cairo_pattern_set_extend(cairo_get_source(g), CAIRO_EXTEND_PAD); cairo_paint(g); cairo_restore(g); }
static Img shrunk(const Bmp &b, int w, int h) { Img o = std::make_shared<Bmp>(max(1, w), max(1, h)); G g = cairo_create(o->s); paintImg(g, b, RF(0, 0, (float)o->w, (float)o->h), CAIRO_FILTER_BEST); cairo_destroy(g); return o; }

// ---- shapes
static void ink(G g, Col c) { cairo_set_source_rgba(g, (c >> 16 & 255) / 255., (c >> 8 & 255) / 255., (c & 255) / 255., (c >> 24) / 255.); }
static void arc(G g, float x, float y, float w, float h, float from, float sweep) { float r = w / 2; (void)h; double a = from * M_PI / 180, b = (from + sweep) * M_PI / 180; cairo_arc(g, x + r, y + r, r, a, b); }
static void roundPath(G g, RF r, float d) { cairo_new_path(g); d = min(d, min(r.Width, r.Height) / 2); if (d < .25f) { cairo_rectangle(g, r.X, r.Y, r.Width, r.Height); return; } cairo_arc(g, r.X + d, r.Y + d, d, M_PI, 1.5 * M_PI); cairo_arc(g, r.GetRight() - d, r.Y + d, d, 1.5 * M_PI, 2 * M_PI); cairo_arc(g, r.GetRight() - d, r.GetBottom() - d, d, 0, .5 * M_PI); cairo_arc(g, r.X + d, r.GetBottom() - d, d, .5 * M_PI, M_PI); cairo_close_path(g); }
static void fillR(G g, RF r, float rad, Col c) { roundPath(g, r, rad); ink(g, c); cairo_fill(g); }
static void strokeR(G g, RF r, float rad, Col c, float w = 1) { roundPath(g, r, rad); ink(g, c); cairo_set_line_width(g, w); cairo_stroke(g); }
static void dot(G g, float x, float y, float r, Col c) { cairo_new_path(g); cairo_arc(g, x, y, r, 0, 2 * M_PI); ink(g, c); cairo_fill(g); }
static void ringO(G g, float x, float y, float r, Col c, float w) { cairo_new_path(g); cairo_arc(g, x, y, r, 0, 2 * M_PI); ink(g, c); cairo_set_line_width(g, w); cairo_stroke(g); }
static void pen(G g, Col c, float w) { ink(g, c); cairo_set_line_width(g, w); cairo_set_line_cap(g, CAIRO_LINE_CAP_ROUND); cairo_set_line_join(g, CAIRO_LINE_JOIN_ROUND); }
static void poly(G g, const Pt *p, int n, bool shut) { cairo_new_path(g); for (int i = 0; i < n; i++) cairo_line_to(g, p[i].X, p[i].Y); if (shut) cairo_close_path(g); }
static void line(G g, float a, float b, float c, float d) { cairo_new_path(g); cairo_move_to(g, a, b); cairo_line_to(g, c, d); cairo_stroke(g); }
static Col mix(Col a, Col b, float k) { Col o = 0; for (int i = 0; i < 32; i += 8) o |= (Col)((a >> i & 255) + ((int)(b >> i & 255) - (int)(a >> i & 255)) * k + .5f) << i; return o; }

// ---- type
static void loadFonts() { string d = assetDir(); for (const char *f : {"/Inter-Regular.ttf", "/Inter-SemiBold.ttf"}) FcConfigAppFontAddFile(FcConfigGetCurrent(), (const FcChar8 *)(d + f).c_str()); }
enum Align { LEFT, CENTER, RIGHT };
static PangoLayout *layout(G g, const string &s, float size, bool bold, float w = -1, bool wrap = false, Align a = LEFT) {
    static PangoContext *cx = nullptr; if (!cx) { cx = pango_font_map_create_context(pango_cairo_font_map_get_default()); cairo_font_options_t *o = cairo_font_options_create(); cairo_font_options_set_antialias(o, CAIRO_ANTIALIAS_GRAY); cairo_font_options_set_hint_style(o, CAIRO_HINT_STYLE_NONE); cairo_font_options_set_hint_metrics(o, CAIRO_HINT_METRICS_OFF); pango_cairo_context_set_font_options(cx, o); cairo_font_options_destroy(o); pango_context_set_round_glyph_positions(cx, FALSE); }
    if (g) pango_cairo_update_context(g, cx); PangoLayout *l = pango_layout_new(cx); PangoFontDescription *d = pango_font_description_from_string(bold ? "Inter App Semi, Inter SemiBold, Sans" : "Inter App, Inter, Sans"); pango_font_description_set_absolute_size(d, size * PANGO_SCALE); pango_layout_set_font_description(l, d); pango_font_description_free(d);
    pango_layout_set_text(l, s.data(), (int)s.size()); if (w >= 0) pango_layout_set_width(l, (int)(w * PANGO_SCALE)); pango_layout_set_alignment(l, a == LEFT ? PANGO_ALIGN_LEFT : a == CENTER ? PANGO_ALIGN_CENTER : PANGO_ALIGN_RIGHT); if (wrap) pango_layout_set_wrap(l, PANGO_WRAP_WORD_CHAR); else if (w >= 0) pango_layout_set_ellipsize(l, PANGO_ELLIPSIZE_END); return l;
}
static float textH(G g, const string &s, float w, float size, bool bold = false) { PangoLayout *l = layout(g, s.empty() ? "X" : s, size, bold, w, true); int a, b; pango_layout_get_size(l, &a, &b); g_object_unref(l); return (float)b / PANGO_SCALE; }
static float textW(G g, const string &s, float size, bool bold = false) { PangoLayout *l = layout(g, s, size, bold); int a, b; pango_layout_get_size(l, &a, &b); g_object_unref(l); return (float)a / PANGO_SCALE; }
static void text(G g, const string &s, RF r, float size, Col c, Align a = LEFT, bool bold = false, bool wrap = false) {
    if (s.empty()) return; PangoLayout *l = layout(g, s, size, bold, r.Width, wrap, a); int w, h; pango_layout_get_size(l, &w, &h); float hh = (float)h / PANGO_SCALE; if (wrap && hh > r.Height + 2) { pango_layout_set_height(l, (int)(r.Height * PANGO_SCALE)); pango_layout_set_ellipsize(l, PANGO_ELLIPSIZE_END); }
    ink(g, c); cairo_move_to(g, r.X, wrap ? r.Y : r.Y + (r.Height - hh) / 2); pango_cairo_show_layout(g, l); g_object_unref(l);
}

// The face of a button: flat, with a fine border and the faintest lift.
static void face(G g, RF r, float rad, Col tint, bool colored, bool down = false, bool flat = false) {
    rad = min(rad, r.Height / 2); if (colored) { fillR(g, r, rad, down ? mix(tint, 0xFF000000, .14f) : tint); return; }
    if (!flat && !down) { RF s = r; s.Offset(0, 1); fillR(g, s, rad, gDark ? 0x40000000 : 0x12000000); }
    fillR(g, r, rad, gDark ? (down ? 0xFF2A2A2D : 0xFF343438) : down ? 0xFFF0F0F3 : 0xFFFFFFFF); RF e = r; e.Inflate(-.5f, -.5f); strokeR(g, e, rad - .5f, gDark ? 0x24FFFFFF : 0x1F000000, 1);
}
// Line icons on a 20 x 20 grid, all with the same stroke.
enum Icon { I_NONE, I_REC, I_STOP, I_PAUSE, I_PLAY, I_PEN, I_MARK, I_TRIM, I_FOLDER, I_MORE, I_SCREEN, I_SOUND, I_MIC, I_POINTER, I_CLICK, I_TIMER, I_QUALITY, I_MOTION, I_USE, I_CAMERA, I_GUIDE, I_UP, I_DOWN, I_TRASH, I_MOVE, I_COPY, I_UNDO, I_REDO, I_SAVE, I_CLOSE, I_GEAR, I_SCROLL, I_TEXT, I_SHIELD, I_CAM, I_GIF, I_PLUS, I_MINUS, I_FIND, I_CLOUD, I_LINK, I_BACK, I_CHECK, I_PC };
static void drawIcon(G g, Icon n, float x, float y, Col c, float k = 1) {
    if (n == I_NONE) return; cairo_save(g); cairo_translate(g, x, y); cairo_scale(g, k, k); cairo_translate(g, -10, -10); pen(g, c, 1.5f);
    auto L = [&](std::initializer_list<Pt> v, bool shut = false, bool fill = false) { std::vector<Pt> q(v); poly(g, q.data(), (int)q.size(), shut); if (fill) cairo_fill_preserve(g); cairo_stroke(g); };
    auto O = [&](float cx, float cy, float r) { ringO(g, cx, cy, r, c, 1.5f); };
    auto B = [&](float l, float t, float w, float h, float r) { strokeR(g, RF(l, t, w, h), r, c, 1.5f); };
    auto A = [&](float l, float t, float w, float h, float a, float b) { cairo_new_path(g); arc(g, l, t, w, h, a, b); cairo_stroke(g); };
    switch (n) {
    case I_REC: O(10, 10, 7); dot(g, 10, 10, 3.6f, c); break;
    case I_STOP: fillR(g, RF(5, 5, 10, 10), 2, c); break;
    case I_PAUSE: fillR(g, RF(5.5f, 4.5f, 3, 11), 1.2f, c); fillR(g, RF(11.5f, 4.5f, 3, 11), 1.2f, c); break;
    case I_PLAY: L({{7, 5}, {15, 10}, {7, 15}}, true, true); break;
    case I_PEN: L({{4, 16}, {5, 12.4f}, {13.2f, 4.2f}, {15.8f, 6.8f}, {7.6f, 15}}, true); L({{11.4f, 6}, {14, 8.6f}}); break;
    case I_MARK: L({{5.5f, 3.5f}, {14.5f, 3.5f}, {14.5f, 16.5f}, {10, 13}, {5.5f, 16.5f}}, true); break;
    case I_TRIM: O(5.5f, 5.5f, 2.3f); O(5.5f, 14.5f, 2.3f); L({{7.4f, 6.9f}, {16.5f, 14.5f}}); L({{7.4f, 13.1f}, {16.5f, 5.5f}}); break;
    case I_FOLDER: L({{3, 15.5f}, {3, 5}, {7.8f, 5}, {9.6f, 7}, {17, 7}, {17, 15.5f}}, true); break;
    case I_MORE: dot(g, 4.5f, 10, 1.4f, c); dot(g, 10, 10, 1.4f, c); dot(g, 15.5f, 10, 1.4f, c); break;
    case I_SCREEN: B(2.8f, 4, 14.4f, 9.6f, 1.8f); L({{7, 16.5f}, {13, 16.5f}}); break;
    case I_SOUND: L({{3, 8}, {5.5f, 8}, {9, 4.8f}, {9, 15.2f}, {5.5f, 12}, {3, 12}}, true); A(7.6f, 6.8f, 6.4f, 6.4f, -50, 100); A(4.6f, 3.8f, 12.4f, 12.4f, -45, 90); break;
    case I_MIC: B(7.4f, 2.8f, 5.2f, 9, 2.6f); A(4.6f, 4.4f, 10.8f, 10.2f, 10, 160); L({{10, 14.6f}, {10, 17.2f}}); break;
    case I_POINTER: L({{5.5f, 3.5f}, {5.5f, 14.8f}, {8.4f, 12.2f}, {10.4f, 16.6f}, {12.2f, 15.8f}, {10.3f, 11.5f}, {14, 11.4f}}, true); break;
    case I_CLICK: O(10, 10, 2.4f); O(10, 10, 6.8f); break;
    case I_TIMER: O(10, 11, 6.2f); L({{10, 11}, {10, 7.6f}}); L({{8, 2.8f}, {12, 2.8f}}); break;
    case I_QUALITY: L({{3.5f, 6}, {16.5f, 6}}); L({{3.5f, 14}, {16.5f, 14}}); dot(g, 12.5f, 6, 2.4f, c); dot(g, 7.5f, 14, 2.4f, c); break;
    case I_MOTION: B(3, 4.5f, 14, 11, 1.8f); L({{7, 4.5f}, {7, 15.5f}}); L({{13, 4.5f}, {13, 15.5f}}); break;
    case I_USE: B(3, 5, 9.4f, 10, 2); L({{12.6f, 9}, {17, 6.6f}, {17, 13.4f}, {12.6f, 11}}); break;
    case I_CAMERA: L({{3, 15.5f}, {3, 6.5f}, {6.6f, 6.5f}, {8, 4.5f}, {12, 4.5f}, {13.4f, 6.5f}, {17, 6.5f}, {17, 15.5f}}, true); O(10, 10.8f, 2.7f); break;
    case I_GUIDE: for (int i = 0; i < 3; i++) { float t = 5 + i * 5.f; dot(g, 4.4f, t, 1.5f, c); L({{8.4f, t}, {16.5f, t}}); } break;
    case I_UP: L({{5.5f, 11.8f}, {10, 7.4f}, {14.5f, 11.8f}}); break;
    case I_DOWN: L({{5.5f, 8.2f}, {10, 12.6f}, {14.5f, 8.2f}}); break;
    case I_TRASH: L({{4, 5.6f}, {16, 5.6f}}); L({{7.8f, 5.4f}, {8.2f, 3.4f}, {11.8f, 3.4f}, {12.2f, 5.4f}}); L({{5.4f, 5.8f}, {6.2f, 16.4f}, {13.8f, 16.4f}, {14.6f, 5.8f}}); break;
    case I_MOVE: L({{3, 15.5f}, {3, 5}, {7.8f, 5}, {9.6f, 7}, {17, 7}, {17, 15.5f}}, true); L({{7.4f, 11.2f}, {12.6f, 11.2f}}); L({{10.6f, 9.2f}, {12.6f, 11.2f}, {10.6f, 13.2f}}); break;
    case I_COPY: B(3.5f, 3.5f, 9, 9, 1.8f); L({{15, 7.5f}, {16.5f, 7.5f}, {16.5f, 16.5f}, {7.5f, 16.5f}, {7.5f, 15}}); break;
    case I_UNDO: L({{7, 4.5f}, {3.8f, 7.7f}, {7, 10.9f}}); L({{4.2f, 7.7f}, {12, 7.7f}}); A(8.f, 7.7f, 8.f, 8.f, -90.f, 180.f); break;
    case I_REDO: L({{13, 4.5f}, {16.2f, 7.7f}, {13, 10.9f}}); L({{15.8f, 7.7f}, {8, 7.7f}}); A(4.f, 7.7f, 8.f, 8.f, 90.f, 180.f); break;
    case I_SAVE: L({{10, 3.5f}, {10, 12.5f}}); L({{6.4f, 9.2f}, {10, 12.8f}, {13.6f, 9.2f}}); L({{4, 16.4f}, {16, 16.4f}}); break;
    case I_CLOSE: L({{6, 6}, {14, 14}}); L({{14, 6}, {6, 14}}); break;
    case I_FIND: O(8.6f, 8.6f, 5); L({{12.4f, 12.4f}, {16.4f, 16.4f}}); break;
    case I_PLUS: L({{5, 10}, {15, 10}}); L({{10, 5}, {10, 15}}); break;
    case I_MINUS: L({{5, 10}, {15, 10}}); break;
    case I_GEAR: { std::vector<Pt> v; for (int i = 0; i < 32; i++) { float a = (i + .5f) * 6.2831853f / 32, r = i % 4 < 2 ? 7.4f : 5.7f; v.push_back({10 + r * cosf(a), 10 + r * sinf(a)}); } poly(g, v.data(), 32, true); cairo_stroke(g); O(10, 10, 2.3f); } break;
    case I_SCROLL: B(4.5f, 3, 11, 14, 1.8f); L({{10, 6.4f}, {10, 13.4f}}); L({{7.6f, 11}, {10, 13.4f}, {12.4f, 11}}); break;
    case I_TEXT: L({{3, 6.5f}, {3, 3.5f}, {6, 3.5f}}); L({{14, 3.5f}, {17, 3.5f}, {17, 6.5f}}); L({{17, 13.5f}, {17, 16.5f}, {14, 16.5f}}); L({{6, 16.5f}, {3, 16.5f}, {3, 13.5f}}); L({{7, 7}, {13, 7}}); L({{10, 7}, {10, 13.4f}}); break;
    case I_SHIELD: L({{10, 2.8f}, {16, 5}, {16, 10}, {13.6f, 14.6f}, {10, 17.2f}, {6.4f, 14.6f}, {4, 10}, {4, 5}}, true); L({{7.4f, 9.8f}, {9.3f, 11.7f}, {12.8f, 7.9f}}); break;
    case I_CAM: O(10, 8.6f, 5.8f); O(10, 8.6f, 2.1f); L({{6, 17}, {14, 17}}); break;
    case I_GIF: B(2.8f, 4.5f, 14.4f, 11, 1.8f); L({{8.3f, 7.6f}, {12.6f, 10}, {8.3f, 12.4f}}, true); break;
    case I_CLOUD: cairo_new_path(g); arc(g, 2.30f, 7.90f, 7.40f, 7.40f, 90.0f, 170.0f); arc(g, 5.30f, 4.10f, 9.20f, 9.20f, 189.3f, 170.8f); arc(g, 11.00f, 8.70f, 6.60f, 6.60f, 273.5f, 176.5f); cairo_close_path(g); cairo_stroke(g); break;
    case I_LINK: B(2.6f, 7.2f, 8.4f, 5.6f, 2.8f); B(9, 7.2f, 8.4f, 5.6f, 2.8f); break;
    case I_BACK: L({{12, 5}, {7, 10}, {12, 15}}); break;
    case I_CHECK: L({{4.5f, 10.4f}, {8.4f, 14.2f}, {15.5f, 6}}); break;
    case I_PC: B(3.6f, 4, 12.8f, 8.8f, 1.6f); L({{2, 15.8f}, {18, 15.8f}}); break;
    default: break;
    }
    cairo_restore(g);
}
