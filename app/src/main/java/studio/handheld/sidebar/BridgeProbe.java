package studio.handheld.sidebar;

public class BridgeProbe {
    public static void main(String[] args) throws Exception {
        System.out.println(ShellBridge.request(new org.json.JSONObject(args[0])).toString());
    }
}
