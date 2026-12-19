package studio.handheld.sidebar;

import android.content.*;
import android.os.*;
import android.widget.*;
import org.json.*;
import java.util.concurrent.*;

public class DeviceTasks {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    public static JSONObject command(String op) {
        try {
            return new JSONObject().put("op", op);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void run(
            Context c, JSONObject command, java.util.function.Consumer<JSONObject> callback) {
        worker.execute(
                () -> {
                    JSONObject result;
                    try {
                        result = ShellBridge.request(command);
                    } catch (Exception e) {
                        result = command("error");
                        try {
                            result.put("ok", false).put("error", "辅助服务不可用，请通过 USB 激活");
                        } catch (Exception ignored) {
                        }
                    }
                    JSONObject finalResult = result;
                    new Handler(Looper.getMainLooper()).post(() -> callback.accept(finalResult));
                });
    }

    public static void error(Context c, JSONObject result) {
        Toast.makeText(c, result.optString("error", "操作未完成"), Toast.LENGTH_LONG).show();
    }
}
