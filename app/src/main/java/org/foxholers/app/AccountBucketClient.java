package org.foxholers.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** HTTPS client for the private Foxray account bucket Worker and remote ad config. */
final class AccountBucketClient {
    private static final String PREFS = "bucket_config";
    private static final String KEY_OVERRIDE_URL = "override_url";
    private static final String KEY_REMOTE_CONFIG = "remote_ad_config";
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 12_000;
    static final String TAG_QUOTA_429 = "[QUOTA_429]";
    static final String TAG_AUTH_INVALID = "[AUTH_INVALID]";
    static final String ERROR_POOL_AT_CAPACITY = "POOL_AT_CAPACITY";
    static final String ERROR_NO_HEALTHY_ACCOUNTS = "NO_HEALTHY_ACCOUNTS";
    static final String ERROR_NO_AVAILABLE_ACCOUNT = "NO_AVAILABLE_ACCOUNT";

    static final class Result {
        final boolean ok;
        final JSONObject account;
        final String errorCode;
        final String message;

        Result(boolean ok, JSONObject account, String errorCode, String message) {
            this.ok = ok;
            this.account = account;
            this.errorCode = errorCode;
            this.message = message;
        }
    }

    private AccountBucketClient() {}

    static boolean isPoolUnavailableCode(String errorCode) {
        return ERROR_POOL_AT_CAPACITY.equals(errorCode)
            || ERROR_NO_HEALTHY_ACCOUNTS.equals(errorCode)
            || ERROR_NO_AVAILABLE_ACCOUNT.equals(errorCode);
    }

    static boolean isPoolUnavailable(Result result) {
        return result != null && !result.ok && isPoolUnavailableCode(result.errorCode);
    }

    static String baseUrl(Context context) {
        String override = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_OVERRIDE_URL, "");
        String candidate = (override != null && !override.trim().isEmpty())
            ? override.trim() : BuildConfig.BUCKET_API_URL.trim();
        while (candidate.endsWith("/")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        return candidate.startsWith("https://") ? candidate : "";
    }

    static boolean isConfigured(Context context) {
        return !baseUrl(context).isEmpty();
    }

    static String classifyEngineError(String error) {
        if (error == null) return null;
        if (error.contains(TAG_QUOTA_429)) return "exhausted_429";
        if (error.contains(TAG_AUTH_INVALID)) return "invalid_401";
        return null;
    }

    static String stripErrorTag(String error) {
        if (error == null) return null;
        return error
            .replace(TAG_QUOTA_429 + " ", "")
            .replace(TAG_QUOTA_429, "")
            .replace(TAG_AUTH_INVALID + " ", "")
            .replace(TAG_AUTH_INVALID, "")
            .trim();
    }

    static Result claimAccount(Context context, String reason, String excludeAccountId) {
        String base = baseUrl(context);
        if (base.isEmpty()) {
            return new Result(false, null, "NOT_CONFIGURED", "Auto-account service is not configured.");
        }
        try {
            JSONObject body = new JSONObject();
            body.put("install_id", AccountVault.getOrCreateInstallId(context));
            if (reason != null && !reason.isEmpty()) body.put("reason", reason);
            if (excludeAccountId != null && !excludeAccountId.isEmpty()) {
                body.put("exclude_account_id", excludeAccountId);
            }
            HttpResponse res = request("POST", base + "/v1/account/claim", body.toString());
            JSONObject json = new JSONObject(res.body);
            if (res.status >= 200 && res.status < 300 && json.optBoolean("ok")) {
                JSONObject saved = saveClaimedAccount(context, json);
                return new Result(true, saved, null, null);
            }
            return new Result(
                false,
                null,
                json.optString("error", "CLAIM_FAILED"),
                json.optString("message", "Could not get an account right now.")
            );
        } catch (Exception error) {
            return new Result(false, null, "NETWORK_ERROR", "Could not reach the account service.");
        }
    }

    static Result reportAndReplaceAccount(Context context, String accountId, String status, String detail) {
        String base = baseUrl(context);
        if (base.isEmpty() || accountId == null || accountId.isEmpty()) {
            return new Result(false, null, "NOT_CONFIGURED", "Auto-account service is not configured.");
        }
        try {
            JSONObject body = new JSONObject();
            body.put("install_id", AccountVault.getOrCreateInstallId(context));
            body.put("account_id", accountId);
            body.put("status", status);
            if (detail != null && !detail.isEmpty()) {
                body.put("detail", detail.length() > 200 ? detail.substring(0, 200) : detail);
            }
            body.put("replace", true);
            HttpResponse res = request("POST", base + "/v1/account/report", body.toString());
            JSONObject json = new JSONObject(res.body);
            if (res.status >= 200 && res.status < 300 && json.optBoolean("ok")) {
                JSONObject replacement = json.optJSONObject("replacement");
                if (replacement != null) {
                    JSONObject saved = saveClaimedAccount(context, replacement);
                    return new Result(true, saved, null, null);
                }
                AccountVault.clearAccount(context);
                String errorCode = json.optString("replacement_error", "");
                String errorMessage = json.optString("replacement_message", "");
                if (!isPoolUnavailableCode(errorCode)) {
                    errorCode = ERROR_NO_AVAILABLE_ACCOUNT;
                }
                if (errorMessage.isEmpty()) {
                    errorMessage = "No replacement account available right now.";
                }
                return new Result(false, null, errorCode, errorMessage);
            }
            return new Result(
                false,
                null,
                json.optString("error", "REPORT_FAILED"),
                json.optString("message", "Could not replace the account.")
            );
        } catch (Exception error) {
            return new Result(false, null, "NETWORK_ERROR", "Could not reach the account service.");
        }
    }

    static JSONObject fetchAndCacheConfig(Context context) {
        String base = baseUrl(context);
        if (base.isEmpty()) return loadCachedConfig(context);
        try {
            HttpResponse res = request("GET", base + "/v1/config", null);
            if (res.status >= 200 && res.status < 300) {
                JSONObject json = new JSONObject(res.body);
                if (json.optBoolean("ok")) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_REMOTE_CONFIG, json.toString())
                        .apply();
                    return json;
                }
            }
        } catch (Exception ignored) {}
        return loadCachedConfig(context);
    }

    static JSONObject loadCachedConfig(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_REMOTE_CONFIG, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONObject saveClaimedAccount(Context context, JSONObject payload) throws Exception {
        String token = payload.optString("authToken", payload.optString("sessionToken", ""));
        String accountId = payload.optString("account_id", "");
        if (token.length() < 32 || accountId.isEmpty()) {
            throw new IllegalStateException("Invalid account payload from bucket.");
        }
        JSONObject account = new JSONObject();
        account.put("verified", true);
        account.put("source", "bucket");
        account.put("accountId", accountId);
        account.put("email", payload.optString("email", "auto@foxray"));
        account.put("uid", payload.optString("uid", ""));
        account.put("authToken", token);
        account.put("sessionToken", token);
        AccountVault.save(context, account);
        return account;
    }

    private static final class HttpResponse {
        final int status;
        final String body;
        HttpResponse(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static HttpResponse request(String method, String urlString, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/json");
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = stream == null ? "{}" : readStream(stream);
            return new HttpResponse(status, body);
        } finally {
            conn.disconnect();
        }
    }

    private static String readStream(InputStream input) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > 64 * 1024) throw new IllegalStateException("Response too large.");
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
