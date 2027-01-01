// Guides: every mouse click becomes a numbered step with a picture and a description. Typing is never recorded.
// On Wayland, programs aren't told about clicks elsewhere, so each step is added with a button or a shortcut.
#pragma once
#include <cairo-pdf.h>
#include <sys/wait.h>
#include "namer.h"
#include "snap.h"
#include "wayland.h"
struct Step { string text; Bytes png; int w = 0, h = 0; Img thumb; int id = 0; bool dbl = false; };
static const char *UNKNOWN = "the spot marked in the picture", *BLANK = "Describe this step";
static string phrase(string t, const string &app) { if (app.empty()) return t; t[0] = (char)g_ascii_tolower(t[0]); return "In " + app + ", " + t; }

struct GuideRecorder {
    std::function<void()> notify; std::thread th; std::atomic<bool> stop{false}, paused{false}; std::mutex m; std::vector<Step> steps; float unit = 1; std::vector<Window> bars; std::shared_ptr<Screencast> cast; int nextId = 0;
    void start() { stop = paused = false; steps.clear(); nextId = 0; if (!cast) th = std::thread([this] { run(); }); }
    void end() {
        stop = true; if (th.joinable()) th.join(); if (cast) { cast->stop(); cast.reset(); }
        for (auto &s : steps) if (s.dbl) { size_t i = s.text.find("lick "); if (i != string::npos && i > 0) s.text.replace(i - 1, 6, s.text[i - 1] == 'C' ? "Double-click " : "double-click "); }
    }
    size_t count() { std::lock_guard<std::mutex> l(m); return steps.size(); }
    void undo() { std::lock_guard<std::mutex> l(m); if (!steps.empty()) steps.pop_back(); }
    bool addFromCast() { Img im; { std::lock_guard<std::mutex> l(cast->m); if (!cast->pic.w) return false; im = picture(cast->pic.w, cast->pic.h, cast->pic.px.data(), cast->pic.w); } Step s; s.id = ++nextId; s.text = BLANK; s.png = toPng(*im); s.w = im->w; s.h = im->h; std::lock_guard<std::mutex> l(m); steps.push_back(std::move(s)); return true; }
    static string appName(X11 &x, Window w) { string s = x.title(w); size_t k = string::npos, n = 0; for (string sep : {" - ", " – ", " — "}) { size_t i = s.rfind(sep); if (i != string::npos && (k == string::npos || i > k)) { k = i; n = sep.size(); } } return clean(k == string::npos ? s : s.substr(k + n), 40); } // "Budget.xlsx - Calc" -> "Calc"
    void run() {
        X11 x; if (!x.open() || !x.watchClicks()) return; x.mine = bars; Namer names; names.start(); int me = getpid(), lastPid = 0; i64 lastT = 0; int lx = 0, ly = 0; Window lastW = 0; struct Ask { int id, x, y; bool right; string app; }; std::vector<std::pair<int, string>> got; int px = -1, py = -1; i64 movedAt = 0;
        auto named = [&](int id, const string &t) { std::lock_guard<std::mutex> l(m); for (auto &s : steps) if (s.id == id) s.text = t; };
        while (!stop) {
            nap(4); int a, b; i64 now = now100(); if (x.pointer(a, b)) { if (a != px || b != py) { px = a; py = b; movedAt = now; } else if (now - movedAt > 400000) names.rest(a, b, now); } // names are read while the pointer rests, before the click: afterwards the menu or button is often gone
            names.poll(named); struct C { int x, y; bool right; }; std::vector<C> cl; x.clicks([&](bool d, int n) { int u, v; if (d && x.pointer(u, v)) cl.push_back({u, v, n == 3}); }); if (paused) continue;
            for (auto &c : cl) {
                Window w = x.clientAt(c.x, c.y); Window r, ch = 0; int q1, q2, q3, q4; unsigned mk; XQueryPointer(x.d, x.root, &r, &ch, &q1, &q2, &q3, &q4, &mk); bool own = false; for (Window k : bars) own |= ch && x.top(k) == ch; if (own || (w && x.pid(w) == me)) continue;
                i64 t = now100(); if (!c.right && w == lastW && t - lastT < 4000000 && abs(c.x - lx) < 6 && abs(c.y - ly) < 6) { std::lock_guard<std::mutex> l(m); if (!steps.empty()) steps.back().dbl = true; lastT = 0; continue; } // second half of a double-click
                Box4 mr = monitorAt(c.x, c.y), f, cr = mr; XWindowAttributes at; bool popup = ch && x.attr(ch, at) && at.override_redirect; if (w && x.frame(w, f)) { cr = f; if (popup) { Box4 p = {at.x, at.y, at.width, at.height}; int R = max(cr.x + cr.w, p.x + p.w), D = max(cr.y + cr.h, p.y + p.h); cr.x = min(cr.x, p.x); cr.y = min(cr.y, p.y); cr.w = R - cr.x; cr.h = D - cr.y; } cr = meet(cr, mr); } if (!cr.w || !cr.h) cr = mr;
                Pic pic; if (!x.grabClean(cr, pic)) continue; Img im = picture(cr.w, cr.h, pic.px.data(), cr.w); // before the program reacts to the click
                G g = cairo_create(im->s); float X = (float)(c.x - cr.x), Y = (float)(c.y - cr.y), u = unit; dot(g, X, Y, 24 * u, 0x40FF9500); ringO(g, X, Y, 24 * u, 0xCCFFFFFF, 6 * u); ringO(g, X, Y, 24 * u, 0xFFFF7A00, 3.5f * u); cairo_destroy(g);
                Step s; s.id = ++nextId; string app; int pid = w ? x.pid(w) : 0; if (w && (pid != lastPid || !pid)) app = appName(x, w); if (w) lastPid = pid; s.text = phrase((c.right ? "Right-click " : "Click ") + string(UNKNOWN), app); names.ask(s.id, c.x, c.y, c.right, app, t); s.png = toPng(*im); s.w = im->w; s.h = im->h;
                { std::lock_guard<std::mutex> l(m); steps.push_back(std::move(s)); } lastT = t; lx = c.x; ly = c.y; lastW = w; notify();
            }
        }
        for (int i = 0; i < 100 && names.waiting(); i++) { names.poll(named); nap(15); } names.end();
    }
    std::vector<Box4> monitors; Box4 monitorAt(int x, int y) { for (auto &m : monitors) if (m.has(x, y)) return m; return monitors.empty() ? Box4{0, 0, 1920, 1080} : monitors[0]; }
};

// ---- export
static string esc(const string &w) { string o; for (char c : w) { if (c == '&') o += "&amp;"; else if (c == '<') o += "&lt;"; else if (c == '>') o += "&gt;"; else if (c == '"') o += "&quot;"; else if ((unsigned char)c >= 32) o += c; else if (c == '\n') o += ' '; } return o; }
static string b64(const Bytes &d) {
    static const char *A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; string o; o.reserve(d.size() * 4 / 3 + 4);
    for (size_t i = 0; i < d.size(); i += 3) { unsigned v = d[i] << 16 | (i + 1 < d.size() ? d[i + 1] << 8 : 0) | (i + 2 < d.size() ? d[i + 2] : 0); o += A[v >> 18]; o += A[v >> 12 & 63]; o += i + 1 < d.size() ? A[v >> 6 & 63] : '='; o += i + 2 < d.size() ? A[v & 63] : '='; } return o;
}
static string toHtml(const string &title, const std::vector<Step> &v) {
    string t = esc(title), o = "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>" + t + "</title><style>"
        ":root{color-scheme:light dark}body{font:17px/1.47 -apple-system,BlinkMacSystemFont,Inter,'Segoe UI',Ubuntu,Cantarell,sans-serif;margin:0;background:#fff;color:#1d1d1f}main{max-width:860px;margin:auto;padding:48px 20px}"
        "h1{font-size:44px;letter-spacing:-.02em;line-height:1.1;margin:0 0 4px}p.n{color:#6e6e73;margin:0 0 32px}section{background:#f5f5f7;border-radius:18px;padding:22px;margin:0 0 20px;break-inside:avoid}"
        "h2{font-size:18px;font-weight:600;margin:0;display:flex;gap:12px}h2 b{flex:none;width:28px;height:28px;border-radius:50%;background:#d6302a;color:#fff;font-size:14px;display:grid;place-items:center}"
        "img{max-width:100%;height:auto;border-radius:10px;border:1px solid #e8e8ed;margin-top:16px;display:block}@media(prefers-color-scheme:dark){body{background:#000;color:#f5f5f7}section{background:#1d1d1f}img{border-color:#3a3a3e}}"
        "@media print{body{background:#fff;color:#000}section{padding:0;background:#fff}main{padding:0}}</style></head><body><main><h1>" + t + "</h1><p class=\"n\">" + std::to_string(v.size()) + (v.size() == 1 ? " step" : " steps") + "</p>";
    int i = 0; for (auto &s : v) { string x = esc(s.text); o += "<section><h2><b>" + std::to_string(++i) + "</b><span>" + x + "</span></h2><img alt=\"" + x + "\" src=\"data:image/png;base64," + b64(s.png) + "\"></section>"; }
    return o + "</main></body></html>";
}
struct Zip { // stored, not compressed: PNGs already are
    string out, dir; int n = 0;
    static unsigned crc(const char *p, size_t k) { static unsigned t[256]; if (!t[1]) for (unsigned i = 0; i < 256; i++) { unsigned c = i; for (int j = 0; j < 8; j++) c = c & 1 ? 0xEDB88320u ^ c >> 1 : c >> 1; t[i] = c; } unsigned c = ~0u; while (k--) c = t[(c ^ (uint8_t)*p++) & 255] ^ c >> 8; return ~c; }
    static void le(string &s, unsigned v, int b) { while (b--) { s += (char)(v & 255); v >>= 8; } }
    void add(const string &name, const char *d, size_t k) {
        unsigned c = crc(d, k), at = (unsigned)out.size(); string h; le(h, 20, 2); le(h, 0, 2); le(h, 0, 2); le(h, 0, 2); le(h, 0x5A21, 2); le(h, c, 4); le(h, (unsigned)k, 4); le(h, (unsigned)k, 4); le(h, (unsigned)name.size(), 2); le(h, 0, 2);
        le(out, 0x04034b50, 4); out += h + name; out.append(d, k); le(dir, 0x02014b50, 4); le(dir, 20, 2); dir += h; le(dir, 0, 2); le(dir, 0, 2); le(dir, 0, 2); le(dir, 0, 4); le(dir, at, 4); dir += name; n++;
    }
    void add(const string &name, const string &s) { add(name, s.data(), s.size()); }
    string done() { unsigned a = (unsigned)out.size(), b = (unsigned)dir.size(); out += dir; le(out, 0x06054b50, 4); le(out, 0, 4); le(out, n, 2); le(out, n, 2); le(out, b, 4); le(out, a, 4); le(out, 0, 2); return out; }
};
static string toDocx(const string &title, const std::vector<Step> &v) {
    const string X = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"; Zip z;
    z.add("[Content_Types].xml", X + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
    z.add("_rels/.rels", X + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
    z.add("word/styles.xml", X + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Aptos\" w:hAnsi=\"Aptos\" w:cs=\"Arial\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
        "<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"48\"/></w:rPr></w:style><w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:pPr><w:keepNext/><w:spacing w:before=\"320\" w:after=\"120\"/><w:outlineLvl w:val=\"0\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"26\"/></w:rPr></w:style></w:styles>");
    string rel = X + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rIdS\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>";
    string d = X + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body><w:p><w:pPr><w:pStyle w:val=\"Title\"/></w:pPr><w:r><w:t>" + esc(title) + "</w:t></w:r></w:p>";
    int i = 0; for (auto &s : v) {
        string n = std::to_string(++i), t = esc(s.text); double k = std::min(1.0, std::min(5943600.0 / (s.w * 9525.0), 3291840.0 / (s.h * 9525.0))); string e = "cx=\"" + std::to_string((i64)(s.w * 9525 * k)) + "\" cy=\"" + std::to_string((i64)(s.h * 9525 * k)) + "\"";
        z.add("word/media/image" + n + ".png", (const char *)s.png.data(), s.png.size()); rel += "<Relationship Id=\"rId" + n + "\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image" + n + ".png\"/>";
        d += "<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t xml:space=\"preserve\">" + n + ".  " + t + "</w:t></w:r></w:p><w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent " + e + "/><wp:docPr id=\"" + n + "\" name=\"Step " + n + "\" descr=\"" + t + "\"/><a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"" + n + "\" name=\"image" + n + ".png\"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed=\"rId" + n + "\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext " + e + "/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:ln w=\"6350\"><a:solidFill><a:srgbClr val=\"D5D5DA\"/></a:solidFill></a:ln></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>";
    }
    d += "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>";
    z.add("word/document.xml", d); z.add("word/_rels/document.xml.rels", rel + "</Relationships>"); return z.done();
}

// PDF export: real, selectable text in the app's own typeface, two steps to a page where they fit.
static string toPdf(const string &title, const std::vector<Step> &v) {
    string out; const float W = 612, H = 792, M = 54; cairo_surface_t *s = cairo_pdf_surface_create_for_stream([](void *u, const unsigned char *d, unsigned n) { ((string *)u)->append((const char *)d, n); return CAIRO_STATUS_SUCCESS; }, &out, W, H); cairo_pdf_surface_set_metadata(s, CAIRO_PDF_METADATA_TITLE, title.c_str()); cairo_pdf_surface_set_metadata(s, CAIRO_PDF_METADATA_CREATOR, APP); G g = cairo_create(s); float y = M, w = W - 2 * M, th = textH(g, title, w, 26, true); int page = 1;
    auto foot = [&] { text(g, std::to_string(page), RF(M, H - 40, w, 16), 9, 0xFF6E6E73, CENTER); }; text(g, title, RF(M, y, w, th + 4), 26, 0xFF1D1D1F, LEFT, true, true); y += th + 4; text(g, std::to_string(v.size()) + (v.size() == 1 ? " step" : " steps"), RF(M, y, w, 16), 11, 0xFF6E6E73); y += 34; int i = 0;
    for (auto &q : v) {
        float t = max(20.f, textH(g, q.text, w - 34, 12.5f, true)), iw = w, ih = iw * (float)q.h / (float)max(1, q.w); if (ih > 270) { ih = 270; iw = ih * (float)q.w / (float)q.h; } if (y + t + 10 + ih > H - 56) { foot(); cairo_show_page(g); page++; y = M; }
        dot(g, M + 10, y + 10, 10, 0xFFD6302A); text(g, std::to_string(++i), RF(M - 5, y, 30, 20), 10, 0xFFFFFFFF, CENTER, true); float one = textH(g, "X", w, 12.5f, true); text(g, q.text, RF(M + 32, y + max(0.f, (20 - one) / 2), w - 34, t + 6), 12.5f, 0xFF1D1D1F, LEFT, true, true); y += t + 10;
        if (Img im = fromPng(q.png)) { cairo_surface_t *z = im->s; if (GdkPixbuf *pb = gdk_pixbuf_get_from_surface(im->s, 0, 0, im->w, im->h)) { char *j = 0; gsize n = 0; if (gdk_pixbuf_save_to_buffer(pb, &j, &n, "jpeg", 0, "quality", "92", NULL)) cairo_surface_set_mime_data(z, CAIRO_MIME_TYPE_JPEG, (unsigned char *)j, n, g_free, j); g_object_unref(pb); } RF r(M + (w - iw) / 2, y, iw, ih); paintImg(g, *im, r); strokeR(g, r, 0, 0xFFD5D5DA, .5f); } y += ih + 26;
    }
    foot(); cairo_show_page(g); cairo_destroy(g); cairo_surface_finish(s); cairo_surface_destroy(s); return out;
}

// ---- the guide itself, so that it can be opened and changed later: a zip with the wording and the pictures (the same file as on Windows)
static string packGuide(const string &title, const std::vector<Step> &v) {
    Zip z; string t = "QuantiClip guide 1\n" + clean(title, 400) + "\n"; for (auto &s : v) t += clean(s.text, 400) + "\n"; z.add("guide.txt", t);
    int i = 0; for (auto &s : v) z.add(std::to_string(++i) + ".png", (const char *)s.png.data(), s.png.size());
    return z.done();
}
static bool unpackGuide(const string &d, string &title, std::vector<Step> &v, size_t most = 100000) { // only reads what packGuide writes
    auto le = [&](size_t p, int n) { unsigned r = 0; for (int i = n; i--;) r = r << 8 | (uint8_t)d[p + i]; return r; }; std::vector<string> lines; v.clear();
    for (size_t p = 0; p + 30 <= d.size() && le(p, 4) == 0x04034b50 && v.size() < most;) {
        size_t n = le(p + 18, 4), nl = le(p + 26, 2), at = p + 30 + nl + le(p + 28, 2); if (le(p + 8, 2) || at > d.size() || n > d.size() - at) return false;
        if (d.substr(p + 30, nl) == "guide.txt") {
            size_t a = at; for (size_t q = at; q < at + n; q++) if (d[q] == '\n') { lines.push_back(d.substr(a, q - a)); a = q + 1; }
            if (lines.size() < 2 || lines[0] != "QuantiClip guide 1") return false; title = (lines[1]);
        } else if (v.size() + 2 < lines.size()) {
            Step s; s.png.assign(d.begin() + at, d.begin() + at + n); if (n < 24 || memcmp(s.png.data(), "\x89PNG", 4)) return false; auto be = [&](int o) { return (int)((unsigned)s.png[o] << 24 | s.png[o + 1] << 16 | s.png[o + 2] << 8 | s.png[o + 3]); };
            s.w = be(16); s.h = be(20); if (s.w < 1 || s.h < 1 || s.w > 32768 || s.h > 32768) return false; s.text = (lines[v.size() + 2]); v.push_back(std::move(s));
        }
        p = at + n;
    }
    return lines.size() >= 2 && (v.size() + 2 == lines.size() || v.size() == most);
}

// ---- the small bar shown while a guide is being captured
struct Bar : Win {
    GuideRecorder *rec; std::function<void()> done, step; enum { PAUSE = 1, UNDO, DONE, STEP };
    void paint(G g, float w, float ht) override {
        bool p = rec->paused, by = !!rec->cast; int n = (int)rec->count(); dot(g, 24, ht / 2, 5, p ? T.dim : T.red); text(g, p ? "Paused" : n == 0 ? (by ? "Set up a step, then add it" : "Click through your task") : std::to_string(n) + (n == 1 ? " step" : " steps"), RF(40, 0, 190, ht), 13.5f, T.text, LEFT, true);
        if (by) button(g, STEP, "Add step", RF(w - 286, 10, 100, 32), PLAIN, true, 13, I_CAMERA); else button(g, PAUSE, p ? "Resume" : "Pause", RF(w - 268, 10, 82, 32)); button(g, UNDO, "Undo", RF(w - 180, 10, 78, 32), PLAIN, n > 0, 13, I_UNDO); button(g, DONE, "Done", RF(w - 96, 10, 82, 32), PRIMARY);
    }
    void click(int id) override { if (id == PAUSE) rec->paused = !rec->paused; if (id == UNDO) rec->undo(); if (id == STEP) step(); if (id == DONE) { done(); return; } redraw(); }
    void closing() override { done(); }
};

// ---- guide editor
struct GuideWin : Win {
    std::vector<Step> v; string title = "Untitled guide", folder, note, last, file, named; float scroll = 0, total = 0, wideAt = 0; bool changed = true; int editing = -2; unsigned timer = 0; std::vector<RF> field; RF titleR; // editing -1 = title
    enum { DOCX = 1, WEB, SHOW, TITLE, PDF, BASE = 100 }; // per step: BASE + i * 10 + {0 text, 1 up, 2 down, 4 delete, 5 picture}
    static bool nameless(const Step &s) { return s.text.find(UNKNOWN) != string::npos || s.text == BLANK; }
    void beginEdit(int i) { endEdit(true); RF r = i < 0 ? titleR : field[(size_t)i]; float sz = i < 0 ? 30.f : 15.f, lh = sz * 1.35f; editing = i; string t = i < 0 ? title : v[(size_t)i].text; edit(RF(r.X, r.Y + min(r.Height, lh + 8) / 2 - lh / 2, r.Width, lh), t, sz, true, [this, i](const string &s, bool keep) { editing = -2; string n = clean(s, 400); if (i >= (int)v.size()) return; string &d = i < 0 ? title : v[(size_t)i].text; if (keep && !n.empty() && n != d) { d = n; touch(); } }); }
    void paint(G g, float w, float ht) override {
        float W = min(760.f, w - 48), x = (w - W) / 2, y = 64 - scroll; field.assign(v.size(), RF()); if (W != wideAt) { wideAt = W; for (auto &q : v) q.thumb.reset(); } float s = (float)gtk_widget_get_scale_factor(h);
        titleR = RF(x, y, W, 46); if (hover == TITLE || editing == -1) { RF q = titleR; q.Inflate(10, 2); fillR(g, q, 9, editing == -1 ? T.card : T.field); } if (editing != -1) text(g, title, titleR, 30, T.text, LEFT, true); hit(TITLE, titleR); ring(g, TITLE, titleR, 8); y += 50;
        int blank = 0; for (auto &q : v) blank += nameless(q); text(g, v.empty() ? "No steps yet" : blank ? std::to_string(blank) + (blank == 1 ? " step needs" : " steps need") + " a description. Click the wording to change it." : "Click the title or any step to change the wording. Click a picture to mark it up or hide private details.", RF(x, y, W, 22), 12.5f, T.dim); y += 38;
        for (int i = 0; i < (int)v.size(); i++) {
            auto &st = v[(size_t)i]; int id = BASE + i * 10; float iw = W - 40, tw = W - 80 - 144, th = max(28.f, textH(g, st.text, tw, 15, true)), ih = min(460.f, iw * (float)st.h / (float)st.w); iw = ih * (float)st.w / (float)st.h; float H = 20 + th + 14 + ih + 20;
            if (y + H > 40 && y < ht) {
                fillR(g, RF(x, y, W, H), 18, T.card); dot(g, x + 34, y + 34, 14, T.accent); text(g, std::to_string(i + 1), RF(x + 14, y + 20, 40, 28), 13, 0xFFFFFFFF, CENTER, true); RF f(x + 62, y + 20, tw, th); field[(size_t)i] = f; if (hover == id || editing == i) { RF q = f; q.Inflate(8, 3); fillR(g, q, 7, editing == i ? T.bg : T.field); } float one = textH(g, "X", tw, 15, true), off = th <= 28 ? (th - one) / 2 : 0; if (editing != i) text(g, st.text, RF(f.X, f.Y + off, f.Width, th + 4), 15, nameless(st) ? T.accent : T.text, LEFT, true, true); hit(id, f); ring(g, id, f, 7);
                float bx = x + W - 20; quiet(g, id + 4, I_TRASH, RF(bx - 30, y + 18, 32, 32)); quiet(g, id + 2, I_DOWN, RF(bx - 66, y + 18, 32, 32), i + 1 < (int)v.size()); quiet(g, id + 1, I_UP, RF(bx - 102, y + 18, 32, 32), i > 0); RF p(x + (W - iw) / 2, y + 34 + th, iw, ih);
                if (!st.thumb) if (Img full = fromPng(st.png)) st.thumb = shrunk(*full, (int)(iw * s), (int)(ih * s)); if (st.thumb) paintImg(g, *st.thumb, p); strokeR(g, p, 0, T.line); hit(id + 5, p); ring(g, id + 5, p, 2); if (hover == id + 5) { fillR(g, p, 0, 0x33000000); RF q(p.X + p.Width / 2 - 62, p.Y + p.Height / 2 - 18, 124, 36); fillR(g, q, 18, 0xE61D1D1F); text(g, "Edit picture", q, 13, 0xFFFFFFFF, CENTER, true); }
            }
            y += H + 16;
        }
        total = y + scroll + 70; float mxs = max(0.f, total - ht); if (scroll > mxs) { scroll = mxs; redraw(); } if (total > ht) { float vh = ht - 46 - 58, bh = max(36.f, vh * ht / total); fillR(g, RF(w - 10, 48 + (vh - bh) * (mxs ? scroll / mxs : 0), 6, bh), 3, gDark ? 0x60FFFFFF : 0x40000000); }
        std::vector<Hit> keep; for (auto &q : hits) { float a = max(q.r.Y, titleH), b = min(q.r.GetBottom(), ht - 58); if (b > a) { q.r = RF(q.r.X, a, q.r.Width, b - a); keep.push_back(q); } } hits = keep; // bars go on top, and take clicks before anything scrolled beneath them
        fillR(g, RF(0, 0, w, titleH), 0, T.bg); if (scroll > 2) fillR(g, RF(0, titleH - 1, w, 1), 0, T.line); lights(g, true); text(g, "Guide", RF(90, 0, w - 180, titleH), 13, T.text, CENTER, true); fillR(g, RF(0, ht - 58, w, 58), 0, T.card); fillR(g, RF(0, ht - 58, w, 1), 0, T.line); text(g, note.empty() ? std::to_string(v.size()) + (v.size() == 1 ? " step" : " steps") + (changed ? "" : ", saved in your library") : note, RF(20, ht - 58, w - 490, 58), 12.5f, T.dim);
        if (!last.empty()) button(g, SHOW, "Show in folder", RF(w - 462, ht - 46, 124, 34)); text(g, "Save as", RF(w - 330, ht - 46, 56, 34), 12.5f, T.dim, RIGHT); bool any = !v.empty(); button(g, WEB, "Web page", RF(w - 264, ht - 46, 98, 34), PLAIN, any); button(g, PDF, "PDF", RF(w - 158, ht - 46, 62, 34), PLAIN, any); button(g, DOCX, "Word", RF(w - 88, ht - 46, 70, 34), PRIMARY, any);
    }
    void wheel(float d, unsigned) override { endEdit(true); scroll = max(0.f, min(max(0.f, total - ph), scroll - d * .8f)); redraw(); }
    bool key(unsigned k, unsigned) override { float d = k == GDK_KEY_Down ? 60 : k == GDK_KEY_Up ? -60 : k == GDK_KEY_Page_Down ? ph - 160 : k == GDK_KEY_Page_Up ? 160 - ph : 0; if (d == 0) return false; wheel(-d / .8f, 0); return true; }
    void touch() { changed = true; note.clear(); if (!timer) { auto a = alive; timer = 1; later(1000, [this, a] { if (*a) { timer = 0; store(); } }); } } // every change is kept in the library by itself
    bool store() {
        if (!changed) return true; string d = packGuide(title, v); makeDir(folder); bool fresh = file.empty() || title != named; string p = fresh ? freePath(file.empty() ? folder : dirOf(file), fileName(title, "Guide"), ".qguide") : file;
        if (!replaceFile(p, d)) { note = "The guide couldn't be saved in this folder"; redraw(); return false; } if (fresh && !file.empty()) unlink(file.c_str()); file = p; named = title; changed = false; redraw(); return true; // renamed
    }
    bool saveAs(int kind) { makeDir(folder); string p = freePath(folder, fileName(title, "Guide"), kind == DOCX ? ".docx" : kind == PDF ? ".pdf" : ".html"), d = kind == DOCX ? toDocx(title, v) : kind == PDF ? toPdf(title, v) : toHtml(title, v); if (!writeFile(p, d.data(), d.size())) { note = cant; return false; } last = p; note = "Saved " + leaf(p); return true; }
    void click(int id) override {
        if (id == TITLE) { beginEdit(-1); return; } if (id == DOCX || id == WEB || id == PDF) saveAs(id); if (id == SHOW) reveal(last);
        if (id >= BASE) {
            size_t i = (size_t)(id - BASE) / 10; int a = (id - BASE) % 10; if (i >= v.size()) return; if (a == 0) { beginEdit((int)i); return; } if (a == 1 && i > 0) std::swap(v[i], v[i - 1]); if (a == 2 && i + 1 < v.size()) std::swap(v[i], v[i + 1]); if (a == 4) v.erase(v.begin() + (long)i); if (a == 1 || a == 2 || a == 4) touch();
            if (a == 5) if (Img im = fromPng(v[i].png)) { auto k = alive; openEditor(im, folder, this, [this, i, k](Img o) { if (!*k || i >= v.size()) return; v[i].png = toPng(*o); v[i].w = o->w; v[i].h = o->h; v[i].thumb.reset(); touch(); redraw(); }); }
        }
        redraw();
    }
    void closing() override { endEdit(true); if (store()) { destroy(); return; } alert("This guide couldn't be saved", "Check that the disk has room and that you can save files in this folder:\n" + folder, {"Try again", "Don't save", "Cancel"}, [this](int q) { if (q == 0) closing(); else if (q == 1) destroy(); }); }
};
