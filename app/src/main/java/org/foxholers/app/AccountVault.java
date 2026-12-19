package org.foxholers.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import android.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Mozilla account session data are encrypted at rest with an Android Keystore key. */
final class AccountVault {
    private static final String STORE = "account_vault";
    private static final String META_STORE = "account_vault_meta";
    private static final String INSTALL_ID_KEY = "install_id";
    private static final String ALIAS = "foxhole.mozilla.account.v1";
    private static final String KEY = "sealed_account";
    private static final String PENDING_LOGIN = "pending_login";

    private AccountVault() {}

    static synchronized void save(Context context, JSONObject account) throws Exception {
        byte[] plain = account.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(plain);
        byte[] packed = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
        Arrays.fill(plain, (byte) 0);
        if (!context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
                .putString(KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            Arrays.fill(packed, (byte) 0);
            throw new IllegalStateException("Could not save the encrypted account.");
        }
        Arrays.fill(packed, (byte) 0);
    }

    static synchronized JSONObject load(Context context) {
        String encoded = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, null);
        if (encoded == null) return null;
        byte[] packed = null;
        byte[] plain = null;
        try {
            packed = Base64.decode(encoded, Base64.NO_WRAP);
            if (packed.length < 29) return null;
            byte[] iv = Arrays.copyOfRange(packed, 0, 12);
            byte[] encrypted = Arrays.copyOfRange(packed, 12, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            plain = cipher.doFinal(encrypted);
            JSONObject account = new JSONObject(new String(plain, java.nio.charset.StandardCharsets.UTF_8));
            String token = account.optString("authToken", account.optString("sessionToken", ""));
            if (!account.optBoolean("verified") || !validAuthToken(token)) {
                clear(context);
                return null;
            }
            return account;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (packed != null) Arrays.fill(packed, (byte) 0);
            if (plain != null) Arrays.fill(plain, (byte) 0);
        }
    }

    private static boolean validAuthToken(String token) {
        if (token.length() < 32 || token.length() > 8192) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!(Character.isLetterOrDigit(c) || "._~+/-=:".indexOf(c) >= 0)) return false;
        }
        return true;
    }

    static synchronized boolean isBucketAccount(JSONObject account) {
        return account != null && "bucket".equals(account.optString("source", ""));
    }

    static synchronized String getOrCreateInstallId(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(META_STORE, Context.MODE_PRIVATE);
        String existing = prefs.getString(INSTALL_ID_KEY, null);
        if (existing != null && existing.matches("[A-Za-z0-9._-]{16,128}")) {
            return existing;
        }
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder hex = new StringBuilder(32);
        for (byte b : bytes) {
            hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
        }
        String generated = "fxr_" + hex;
        prefs.edit().putString(INSTALL_ID_KEY, generated).commit();
        return generated;
    }

    static synchronized void clearAccount(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY).commit();
    }

    static synchronized void clear(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().clear().commit();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(ALIAS);
        } catch (Exception ignored) {}
    }

    static synchronized void savePendingLogin(Context context, String verifier, long expiresAt) throws Exception {
        JSONObject pending = new JSONObject();
        pending.put("verifier", verifier);
        pending.put("expiresAt", expiresAt);
        savePendingLoginObject(context, pending);
    }

    static synchronized void savePendingTvHandoff(Context context, String callbackUrl,
            String pairSecret, long expiresAt) throws Exception {
        JSONObject pending = new JSONObject();
        pending.put("mode", "tv_handoff");
        pending.put("callbackUrl", callbackUrl);
        pending.put("pairSecret", pairSecret);
        pending.put("expiresAt", expiresAt);
        savePendingLoginObject(context, pending);
    }

    private static void savePendingLoginObject(Context context, JSONObject pending) throws Exception {
        byte[] plain = pending.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(plain);
        byte[] packed = ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array();
        Arrays.fill(plain, (byte) 0);
        if (!context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
                .putString(PENDING_LOGIN, Base64.encodeToString(packed, Base64.NO_WRAP)).commit()) {
            Arrays.fill(packed, (byte) 0);
            throw new IllegalStateException("Could not save the sign-in session.");
        }
        Arrays.fill(packed, (byte) 0);
    }

    static synchronized JSONObject loadPendingLogin(Context context) {
        String encoded = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(PENDING_LOGIN, null);
        if (encoded == null) return null;
        byte[] packed = null;
        byte[] plain = null;
        try {
            packed = Base64.decode(encoded, Base64.NO_WRAP);
            if (packed.length < 29) return null;
            byte[] iv = Arrays.copyOfRange(packed, 0, 12);
            byte[] encrypted = Arrays.copyOfRange(packed, 12, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            plain = cipher.doFinal(encrypted);
            return new JSONObject(new String(plain, java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        } finally {
            if (packed != null) Arrays.fill(packed, (byte) 0);
            if (plain != null) Arrays.fill(plain, (byte) 0);
        }
    }

    static synchronized void clearPendingLogin(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(PENDING_LOGIN).apply();
    }

    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }
}
