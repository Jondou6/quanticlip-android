// QuantiClip for Linux: records the screen, computer sound and microphone to MP4, takes screenshots and makes guides.
#include "app.h"
#include <glib-unix.h>
static int onCommand(GApplication *app, GApplicationCommandLine *cl, gpointer) {
    GVariantDict *o = g_application_command_line_get_options_dict(cl); bool fresh = !Main::the(); if (fresh) { auto *m = new Main; m->open(); } Main *m = Main::the(); bool did = false; for (int i = 0; i < Shortcuts::N; i++) if (g_variant_dict_contains(o, Shortcuts::flag(i) + 2)) { did = true; if (fresh) later(400, [i] { if (Main::the()) Main::the()->act(i); }); else m->act(i); } if (fresh && !did) later(700, [] { if (Main::the()) Main::the()->offerCodec(); }); if (g_variant_dict_contains(o, "step")) { did = true; m->addStep(); } if (!did && !fresh && !m->bar) m->show(); (void)app; return 0;
}
static void onStartup(GApplication *app, gpointer) {
    gApp = GTK_APPLICATION(app); gX11 = GDK_IS_X11_DISPLAY(gdk_display_get_default()); if (gX11) gx.open(); loadFonts(); loadTheme(portal.dark()); GtkCssProvider *p = gtk_css_provider_new(); // the frame: rounded, with a soft shadow, and no title bar of its own
    gtk_css_provider_load_from_data(p, "window.qc{background:transparent;border:none} window.qc decoration{border:none;border-radius:12px;margin:24px;box-shadow:0 10px 28px 2px rgba(0,0,0,.22),0 0 0 1px rgba(0,0,0,.06)} window.qc decoration:backdrop{box-shadow:0 6px 20px 1px rgba(0,0,0,.16),0 0 0 1px rgba(0,0,0,.05)} window.qc.maximized decoration,window.qc.tiled decoration,window.qc.solid-csd decoration{margin:0;padding:0;border-radius:0;box-shadow:none} window.qc .titlebar{min-height:0;padding:0;margin:0;border:none;background:transparent;box-shadow:none}", -1, 0); gtk_style_context_add_provider_for_screen(gdk_screen_get_default(), GTK_STYLE_PROVIDER(p), GTK_STYLE_PROVIDER_PRIORITY_USER);
    if (portal.open()) g_dbus_connection_signal_subscribe(portal.bus, Portal::BUS, "org.freedesktop.portal.Settings", "SettingChanged", Portal::PATH, "org.freedesktop.appearance", G_DBUS_SIGNAL_FLAGS_NONE, [](GDBusConnection *, const char *, const char *, const char *, const char *, GVariant *, gpointer) { loadTheme(portal.dark()); for (Win *w : Win::all()) w->redraw(); }, 0, 0);
    GSimpleAction *a = g_simple_action_new("stop", 0); g_signal_connect(a, "activate", G_CALLBACK(+[](GSimpleAction *, GVariant *, gpointer) { if (Main::the() && rec.running) Main::the()->toggleRec(); }), 0); g_action_map_add_action(G_ACTION_MAP(app), G_ACTION(a));
    for (int s : {SIGTERM, SIGINT, SIGHUP}) g_unix_signal_add(s, [](gpointer) { if (rec.running) { rec.stop(); rec.wait(); } g_application_quit(G_APPLICATION(gApp)); return (gboolean)FALSE; }, 0); // signing out: save first
}
int main(int argc, char **argv) {
    if (argc > 1 && !strcmp(argv[1], "--namer")) return namerMain();
    if (argc > 1 && !strcmp(argv[1], "--version")) { puts("QuantiClip " VERSION); return 0; }
    XInitThreads(); conf.load(); g_set_prgname("quanticlip"); g_set_application_name(APP); gdk_set_program_class(APP); if (!getenv("GDK_BACKEND")) gdk_set_allowed_backends("wayland,x11");
    if (!g_getenv("GTK_IM_MODULE")) {} GtkApplication *app = gtk_application_new(APP_ID, G_APPLICATION_HANDLES_COMMAND_LINE);
    static const char *help[] = {"Start or stop recording", "Pause or resume", "Take a screenshot", "Add a bookmark"}; for (int i = 0; i < Shortcuts::N; i++) g_application_add_main_option(G_APPLICATION(app), Shortcuts::flag(i) + 2, 0, G_OPTION_FLAG_NONE, G_OPTION_ARG_NONE, help[i], 0); g_application_add_main_option(G_APPLICATION(app), "step", 0, G_OPTION_FLAG_NONE, G_OPTION_ARG_NONE, "Add a step to the guide being made (Wayland)", 0); g_application_add_main_option(G_APPLICATION(app), "version", 0, G_OPTION_FLAG_NONE, G_OPTION_ARG_NONE, "Show the version", 0);
    g_signal_connect(app, "startup", G_CALLBACK(onStartup), 0); g_signal_connect(app, "command-line", G_CALLBACK(onCommand), 0); XSetErrorHandler(xNote); int r = g_application_run(G_APPLICATION(app), argc, argv); rec.stop(); rec.wait(); g_object_unref(app); return r;
}
