package org.foxholers.app;

final class NativeCore {
    static {
        System.loadLibrary("foxhole_android_core");
    }

    private NativeCore() {}

    static native String connect(String sessionToken, String countryCode, String routingRules, int tunFd);
    static native String validateRoutingRules(String routingRules);
    static native String disconnect();
    static native String status();
    static native String traffic();
    static native void setUidResolver(Object service);
    static native String refreshIp();
    static void configureRegionCache(android.content.Context context) {
        setRegionCache(new java.io.File(context.getFilesDir(), "vpn-regions.json").getAbsolutePath());
    }

    private static native void setRegionCache(String path);
    static native void setStartCancelled(boolean cancelled);
    static native void beginRegionRefresh(long requestId);
    static native void cancelRegionRefresh(long requestId);
    static native String regions(long requestId);
    static native String verifyFxASession(String sessionToken);
}
