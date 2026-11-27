# Foxhole Android

The Android VPN service uses the Rust core in `native/` and the existing Mozilla account, proxy, and tunnel code in `../foxhole-rs/src/`. The Java code provides the Android UI, `VpnService`, Mozilla sign-in through AndroidX Custom Tabs (with an external browser fallback), and Android Keystore storage.

The overview is also registered for Android TV. Wide screens use a centered 760 dp layout, and the remote can move through controls and locations with a visible green focus outline. Only the locations list scrolls.

The routing control beside the Foxhole mark opens app, domain, and Shield controls. App split tunneling uses Android's VPN allowlist for launchable apps; domain rules support VPN, direct, block, and Shield allow/block paths. The ads and malware lists download over verified HTTPS and are cached in app-private storage for 24 hours. Saved routing changes take effect on the next connection. Foxhole itself stays outside its own tunnel.

To build the APK, install Rust targets `armv7-linux-androideabi`, `aarch64-linux-android`, and `x86_64-linux-android`, and Android NDK r27c. Then run:

```sh
ANDROID_NDK_HOME=/path/to/android-ndk-r27c \
  gradle assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. ARM64 supports current phones and most TVs, ARMv7 adds older 32-bit TVs, and x86_64 supports the Android emulator. The build downloads Rust crates listed in `native/Cargo.lock` when they are not cached locally.

Mozilla session data is encrypted with an AES key stored in Android Keystore. The VPN service excludes Foxhole's own package from the VPN route to keep Mozilla sign-in and its upstream connection from looping back into the tunnel. Android prompts for VPN permission before any device traffic is routed.
