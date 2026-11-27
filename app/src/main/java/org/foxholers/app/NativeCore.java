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
    static native String refreshIp();
    static native String regions();
    static native String pingLocations();
    static native String verifyFxASession(String sessionToken);
}
