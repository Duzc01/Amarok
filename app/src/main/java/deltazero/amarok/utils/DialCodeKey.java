package deltazero.amarok.utils;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.ProviderException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.KeyGenerator;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Dial code verification tags.
 *
 * <p>New dial codes use a portable salted PBKDF2-HMAC-SHA256 tag ({@code p1:<salt>:<hash>}) so
 * exported configurations keep working across reinstalls and devices without storing plaintext
 * digits. Legacy AndroidKeyStore HMAC tags remain readable for existing installations.
 */
public final class DialCodeKey {
    private static final String ALIAS = "amarok.dial-code";
    private static final String STORE = "AndroidKeyStore";
    private static final String ALGORITHM = KeyProperties.KEY_ALGORITHM_HMAC_SHA256;
    private static final String PORTABLE_PREFIX = "p1:";
    private static final String PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final int ITERATIONS = 10_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    public static String createPortableTag(String code) {
        if (!DialCodes.valid(code)) return null;
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] hash = derive(code, salt);
        if (hash == null) return null;
        Base64.Encoder encoder = Base64.getEncoder();
        return PORTABLE_PREFIX + encoder.encodeToString(salt) + ":" + encoder.encodeToString(hash);
    }

    public static boolean isPortable(String tag) {
        return parsePortable(tag) != null;
    }

    public static boolean matches(String code, String storedTag) {
        if (storedTag == null || !DialCodes.valid(code)) return false;
        if (storedTag.startsWith(PORTABLE_PREFIX)) {
            byte[][] parts = parsePortable(storedTag);
            if (parts == null) return false;
            byte[] actual = derive(code, parts[0]);
            return actual != null && MessageDigest.isEqual(actual, parts[1]);
        }
        String legacy = tag(code, false);
        return legacy != null
                && MessageDigest.isEqual(
                        legacy.getBytes(StandardCharsets.US_ASCII),
                        storedTag.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[][] parsePortable(String tag) {
        if (tag == null || !tag.startsWith(PORTABLE_PREFIX)) return null;
        String rest = tag.substring(PORTABLE_PREFIX.length());
        int sep = rest.indexOf(':');
        if (sep <= 0 || sep >= rest.length() - 1 || rest.indexOf(':', sep + 1) >= 0) return null;
        try {
            Base64.Decoder decoder = Base64.getDecoder();
            byte[] salt = decoder.decode(rest.substring(0, sep));
            byte[] hash = decoder.decode(rest.substring(sep + 1));
            if (salt.length != SALT_BYTES || hash.length != HASH_BYTES) return null;
            return new byte[][]{salt, hash};
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] derive(String code, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), salt, ITERATIONS, HASH_BYTES * 8);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM);
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            return null;
        } finally {
            spec.clearPassword();
        }
    }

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
