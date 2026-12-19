package studio.handheld.sidebar;

/** Activity-only foreground policy; floating windows and permission UIs never choose a source. */
final class CaptureForeground {
    static boolean transientUi(String p, String cls) {
        return p.equals("android")
                || p.equals("com.android.systemui")
                || p.contains("permissioncontroller")
                || cls != null && cls.contains("ConsentActivity");
    }

    static boolean game(String p) {
        return p != null
                && p.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
                && !p.equals("studio.handheld.sidebar")
                && !p.startsWith("com.android.")
                && !p.startsWith("com.odin.")
                && !p.equals("com.droiddeck.launcher");
    }

    static boolean console() {
        return SidebarService.instance == null || !game(SidebarService.instance.actualForeground);
    }
}
