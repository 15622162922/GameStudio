package studio.handheld.sidebar;

import android.os.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.view.SurfaceControl;

/** Only shell can retrieve the output layer handle. No general command interface. */
public final class GenerationProvider extends ContentProvider {
    public boolean onCreate() {
        return true;
    }

    public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != 2000) throw new SecurityException("shell only");
        Bundle b = new Bundle();
        SurfaceControl target =
                "upscale".equals(arg)
                        ? UpscaleService.outputControl
                        : FrameGeneration.outputControl;
        if (target != null) b.putParcelable("surface", target);
        b.putLong("session", FrameGeneration.session);
        return b;
    }

    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        return null;
    }

    public String getType(Uri u) {
        return null;
    }

    public Uri insert(Uri u, ContentValues v) {
        return null;
    }

    public int delete(Uri u, String s, String[] a) {
        return 0;
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        return 0;
    }
}
