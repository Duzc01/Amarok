package deltazero.amarok.utils;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.ProviderException;
import java.util.Base64;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/** Only the keyed digest goes into preferences. The key stays on this device. */
public final class DialCodeKey {
    private static final String ALIAS = "amarok.dial-code";
    private static final String STORE = "AndroidKeyStore";
    private static final String ALGORITHM = KeyProperties.KEY_ALGORITHM_HMAC_SHA256;

    public static String tag(String code, boolean createKey) {
        try {
            KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(ALIAS, null);
            if (key == null) {
                if (!createKey) return null;
                KeyGenerator generator = KeyGenerator.getInstance(ALGORITHM, STORE);
                generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256).build());
                key = generator.generateKey();
            }
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return Base64.getEncoder().encodeToString(mac.doFinal(code.getBytes(StandardCharsets.US_ASCII)));
        } catch (GeneralSecurityException | IOException | ProviderException e) {
            return null;
        }
    }
}
