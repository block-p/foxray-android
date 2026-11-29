package org.foxholers.app;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;

public final class TileConnectActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent consent = VpnService.prepare(this);
        if (consent == null) connect();
        else startActivityForResult(consent, 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK) connect();
        else finish();
    }

    private void connect() {
        startForegroundService(new Intent(this, FoxholeVpnService.class)
            .setAction(FoxholeVpnService.ACTION_CONNECT)
            .putExtra(FoxholeVpnService.EXTRA_COUNTRY, "fastest"));
        finish();
    }
}
