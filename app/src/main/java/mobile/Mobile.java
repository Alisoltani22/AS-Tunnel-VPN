package mobile;

import go.Seq;

public abstract class Mobile {
    static {
        Seq.touch();
        _init();
    }

    private Mobile() {}

    private static native void _init();

    public static void touch() {}

    public static native void start(String dataDir, boolean on);

    public static native void stop();

    public static native void connect();

    public static native void setOn(boolean on);

    public static native boolean running();

    public static native boolean isOn();

    public static native boolean connectPending();

    public static native String dashboardAddress();

    public static native String proxyAddress();

    public static native String exitCountry();

    public static native String directApps();

    public static native String lastError();

    public static native String speed();

    public static native void networkChanged(boolean hasNetwork);

    public static native int tunMTU();

    public static native String tunConfig(int mtu);

    public static native void stopTun();
}
