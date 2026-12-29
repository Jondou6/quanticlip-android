// What was clicked, in words: the "Save" button. Programs are asked through the desktop's accessibility service, in a
// process of its own, so that a program which answers slowly or badly can't delay or stop the guide.
#pragma once
#include <atspi/atspi.h>
#include <poll.h>
#include <spawn.h>
#include "base.h"
extern char **environ;
struct Namer {
    int in = -1, out = -1; pid_t pid = 0; string buf; struct Ask { int id; bool right; string app; }; std::vector<Ask> asks; struct { bool ok = false; int x = 0, y = 0, bx = 0, by = 0, bw = 0, bh = 0; i64 at = 0; string s; } seen; int askedX = -9, askedY = -9; i64 askedAt = 0, sentAt = 0; bool wait = false;
    void start() {
        int a[2], b[2]; if (pipe2(a, O_CLOEXEC)) return; if (pipe2(b, O_CLOEXEC)) { close(a[0]); close(a[1]); return; } posix_spawn_file_actions_t f; posix_spawn_file_actions_init(&f); posix_spawn_file_actions_adddup2(&f, a[0], 0); posix_spawn_file_actions_adddup2(&f, b[1], 1); string me = selfPath(); char *v[] = {(char *)me.c_str(), (char *)"--namer", 0};
        if (posix_spawn(&pid, me.c_str(), &f, 0, v, environ)) pid = 0; posix_spawn_file_actions_destroy(&f); close(a[0]); close(b[1]); in = a[1]; out = b[0]; fcntl(out, F_SETFL, O_NONBLOCK); fcntl(in, F_SETFL, O_NONBLOCK); signal(SIGPIPE, SIG_IGN);
    }
    void send(const string &s) { if (in >= 0 && write(in, s.data(), s.size()) != (ssize_t)s.size()) { close(in); in = -1; asks.clear(); } sentAt = now100(); }
    void rest(int x, int y, i64 t) { if (wait || !asks.empty() || (x == askedX && y == askedY && t - askedAt < (seen.ok ? 10000000 : 3000000))) return; askedX = x; askedY = y; askedAt = t; wait = true; send(fmt("0 %d %d\n", x, y)); }
    void ask(int id, int x, int y, bool right, const string &app, i64 t) { // a fresh name read at this spot, or on a small item the pointer is still over, was read before the click and is the best there is
        bool here = abs(seen.x - x) < 4 && abs(seen.y - y) < 4, in_ = x >= seen.bx && y >= seen.by && x < seen.bx + seen.bw && y < seen.by + seen.bh, sm = (double)seen.bw * seen.bh < 40000; i64 age = t - seen.at; if (seen.ok && in_ && age >= 0 && age < (here ? 25000000 : 15000000) && (here || sm)) { ready.push_back({{id, right, app}, seen.s}); seen.ok = false; askedX = -9; return; }
        seen.ok = false; askedX = -9; asks.push_back({id, right, app}); send(fmt("%d %d %d\n", id, x, y));
    }
    std::vector<std::pair<Ask, string>> ready; bool waiting() { return !ready.empty() || (!asks.empty() && now100() - sentAt < 20000000); }
    template <class F> void poll(F named) {
        auto say = [&](const Ask &a, const string &w) { if (w.empty()) return; string t = (a.right ? "Right-click " : "Click ") + w; if (!a.app.empty()) { t[0] = (char)g_ascii_tolower(t[0]); t = "In " + a.app + ", " + t; } named(a.id, t); };
        for (auto &r : ready) say(r.first, r.second); ready.clear(); if (out < 0) return; char b[4096]; ssize_t n; while ((n = read(out, b, sizeof b)) > 0) buf.append(b, (size_t)n); size_t e;
        while ((e = buf.find('\n')) != string::npos) { string l = buf.substr(0, e); buf.erase(0, e + 1); int id, x, y, bx, by, bw, bh, k = 0; if (sscanf(l.c_str(), "%d %d %d %d %d %d %d %n", &id, &x, &y, &bx, &by, &bw, &bh, &k) < 7 || !k) continue; string s = l.substr((size_t)k); if (!id) { wait = false; if (x == askedX && y == askedY && asks.empty()) { seen.ok = !s.empty(); seen.s = s; seen.x = x; seen.y = y; seen.bx = bx; seen.by = by; seen.bw = bw; seen.bh = bh; seen.at = askedAt; } } else for (size_t i = 0; i < asks.size(); i++) if (asks[i].id == id) { say(asks[i], s); asks.erase(asks.begin() + (long)i); break; } }
        if (wait && now100() - sentAt > 30000000) wait = false;
    }
    void end() { if (in >= 0) close(in); if (out >= 0) close(out); in = out = -1; if (pid > 0) { kill(pid, SIGTERM); waitpid(pid, 0, 0); pid = 0; } }
};
// ---- the other side
static const char *kindOf(AtspiRole r) { switch (r) { case ATSPI_ROLE_PUSH_BUTTON: case ATSPI_ROLE_TOGGLE_BUTTON: return "button"; case ATSPI_ROLE_ENTRY: case ATSPI_ROLE_PASSWORD_TEXT: case ATSPI_ROLE_SPIN_BUTTON: return "box"; case ATSPI_ROLE_LINK: return "link"; case ATSPI_ROLE_PAGE_TAB: return "tab"; case ATSPI_ROLE_CHECK_BOX: return "checkbox"; case ATSPI_ROLE_COMBO_BOX: return "list"; case ATSPI_ROLE_RADIO_BUTTON: return "option"; case ATSPI_ROLE_TABLE_CELL: return "cell"; case ATSPI_ROLE_MENU: return "menu"; default: return ""; } }
static bool canClick(AtspiRole r) { return *kindOf(r) || r == ATSPI_ROLE_MENU_ITEM || r == ATSPI_ROLE_LIST_ITEM || r == ATSPI_ROLE_TREE_ITEM || r == ATSPI_ROLE_CHECK_MENU_ITEM || r == ATSPI_ROLE_RADIO_MENU_ITEM || r == ATSPI_ROLE_ICON; }
static bool boxOf(AtspiAccessible *a, AtspiRect &r) { AtspiComponent *c = atspi_accessible_get_component_iface(a); if (!c) return false; AtspiRect *q = atspi_component_get_extents(c, ATSPI_COORD_TYPE_SCREEN, 0); g_object_unref(c); if (!q) return false; r = *q; g_free(q); return r.width > 0 && r.height > 0; }
static bool within(const AtspiRect &r, int x, int y) { return x >= r.x && y >= r.y && x < r.x + r.width && y < r.y + r.height; }
static void findAt(AtspiAccessible *a, int x, int y, int depth, i64 until, AtspiAccessible *&best, AtspiRole &role, AtspiRect &box, double &area) { // the smallest thing with a name under the pointer
    if (depth > 28 || now100() > until) return; AtspiRole r = atspi_accessible_get_role(a, 0); AtspiRect q; bool has = boxOf(a, q); if (has && !within(q, x, y) && r != ATSPI_ROLE_APPLICATION && r != ATSPI_ROLE_MENU && r != ATSPI_ROLE_MENU_ITEM && r != ATSPI_ROLE_COMBO_BOX) return;
    if (has && within(q, x, y) && depth) { AtspiStateSet *s = atspi_accessible_get_state_set(a); bool vis = s && atspi_state_set_contains(s, ATSPI_STATE_SHOWING); if (s) g_object_unref(s); if (!vis) return; double k = (double)q.width * q.height; if (canClick(r) && k <= area) { if (best) g_object_unref(best); best = (AtspiAccessible *)g_object_ref(a); role = r; box = q; area = k; } }
    int n = min(atspi_accessible_get_child_count(a, 0), 400); for (int i = 0; i < n && now100() < until; i++) if (AtspiAccessible *c = atspi_accessible_get_child_at_index(a, i, 0)) { findAt(c, x, y, depth + 1, until, best, role, box, area); g_object_unref(c); }
}
static int namerMain() {
    if (atspi_init()) return 1; atspi_set_timeout(300, 1000); char *l = 0; size_t cap = 0; while (getline(&l, &cap, stdin) > 0) {
        int id, x, y; if (sscanf(l, "%d %d %d", &id, &x, &y) != 3) continue; AtspiAccessible *desk = atspi_get_desktop(0), *best = 0; AtspiRole role = ATSPI_ROLE_INVALID; AtspiRect box = {0, 0, 0, 0}; double area = 1e18; i64 until = now100() + 7000000; int n = desk ? atspi_accessible_get_child_count(desk, 0) : 0;
        for (int pass = 0; pass < 2 && !best; pass++) for (int i = 0; i < n && now100() < until; i++) if (AtspiAccessible *app = atspi_accessible_get_child_at_index(desk, i, 0)) { // the program in front first
            if ((int)atspi_accessible_get_process_id(app, 0) != getppid()) { int k = min(atspi_accessible_get_child_count(app, 0), 60); for (int j = 0; j < k; j++) if (AtspiAccessible *w = atspi_accessible_get_child_at_index(app, j, 0)) { AtspiStateSet *s = atspi_accessible_get_state_set(w); bool act = s && atspi_state_set_contains(s, ATSPI_STATE_ACTIVE); if (s) g_object_unref(s); if (act == !pass) { double a = 1e18; AtspiAccessible *b = 0; AtspiRole r = role; AtspiRect q = box; findAt(w, x, y, 1, until, b, r, q, a); if (b && a < area) { if (best) g_object_unref(best); best = b; role = r; box = q; area = a; } else if (b) g_object_unref(b); } g_object_unref(w); } } g_object_unref(app); }
        string s; if (best) { char *c = atspi_accessible_get_name(best, 0); string name = c ? clean(c, 70) : ""; g_free(c); if (name.empty() && (c = atspi_accessible_get_description(best, 0))) { name = clean(c, 70); g_free(c); } const char *k = kindOf(role); if (!name.empty()) s = *k ? "the “" + name + "” " + k : "“" + name + "”"; else if (role == ATSPI_ROLE_ENTRY) s = "in the text box"; g_object_unref(best); } if (desk) g_object_unref(desk);
        printf("%d %d %d %d %d %d %d %s\n", id, x, y, box.x, box.y, box.width, box.height, s.c_str()); fflush(stdout);
    } return 0;
}
