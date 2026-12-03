package org.foxholers.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import androidx.browser.customtabs.CustomTabsIntent;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import java.net.Inet4Address;
import java.net.InetAddress;
import org.json.JSONObject;

/** Scans a TV's one-use pairing QR and hands its PKCE login to the system browser. */
public final class TvPairScanActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        IntentIntegrator scanner = new IntentIntegrator(this);
        scanner.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
        scanner.setPrompt("Scan the QR code shown by Foxray on your TV");
        scanner.setBeepEnabled(false);
        scanner.setOrientationLocked(false);
        scanner.initiateScan();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result == null) return;
        if (result.getContents() == null) { finish(); return; }
        try {
            JSONObject qr = new JSONObject(result.getContents());
            if (qr.optInt("version") != 1) throw new IllegalArgumentException();
            String auth = qr.optString("authUrl", "");
            String callback = qr.optString("callbackUrl", "");
            String secret = qr.optString("pairSecret", "");
            long expiresAt = qr.optLong("expiresAt", 0);
            Uri authUri = Uri.parse(auth);
            Uri callbackUri = Uri.parse(callback);
            if (!"https".equals(authUri.getScheme()) || !"vpn.mozilla.org".equals(authUri.getHost())
                    || !"/api/v2/vpn/login/android".equals(authUri.getPath())
                    || !"S256".equals(authUri.getQueryParameter("code_challenge_method"))
                    || authUri.getQueryParameter("code_challenge") == null
                    || !"http".equals(callbackUri.getScheme()) || !"/complete".equals(callbackUri.getPath())
                    || !isPrivateIpv4(callbackUri.getHost()) || callbackUri.getPort() < 1024
                    || callbackUri.getPort() > 65535 || !secret.matches("[A-Za-z0-9_-]{40,50}")
                    || expiresAt <= System.currentTimeMillis()
                    || expiresAt > System.currentTimeMillis() + 6 * 60 * 1000L) {
                throw new IllegalArgumentException();
            }
            AccountVault.savePendingTvHandoff(getApplicationContext(), callback, secret, expiresAt);
            try {
                new CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, authUri);
            } catch (Exception customTabError) {
                Intent browser = new Intent(Intent.ACTION_VIEW, authUri);
                if (browser.resolveActivity(getPackageManager()) == null) throw customTabError;
                startActivity(browser);
            }
            Toast.makeText(this, "Finish Mozilla sign-in in the browser; Foxray will send the code to your TV.",
                Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            AccountVault.clearPendingLogin(this);
            Toast.makeText(this, "This Foxray TV QR code is invalid or expired.", Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private static boolean isPrivateIpv4(String host) {
        if (host == null || !host.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) return false;
        try {
            InetAddress address = InetAddress.getByName(host);
            return address instanceof Inet4Address && address.isSiteLocalAddress()
                && !address.isLoopbackAddress() && !address.isAnyLocalAddress();
        } catch (Exception ignored) { return false; }
    }
}
