import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Salted password hashing using PBKDF2WithHmacSHA256 (JDK built-in, no deps).
 * Format: pbkdf2$<iterations>$<saltB64>$<hashB64>
 * Legacy SHA-256 hex and plain-text rows are still accepted by matches()
 * so old databases auto-upgrade on next successful login.
 */
public class PasswordUtil {

    private static final int ITERATIONS = 150000;
    private static final int KEY_LENGTH = 256; // bits
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Create a fresh salted hash for a new password. */
    public static String hash(String password) {
        try {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            byte[] dk = pbkdf2(password, salt, ITERATIONS);
            return "pbkdf2$" + ITERATIONS + "$"
                + Base64.getEncoder().encodeToString(salt) + "$"
                + Base64.getEncoder().encodeToString(dk);
        } catch (Exception e) {
            throw new RuntimeException("Hashing failed", e);
        }
    }

    /** True if value is a PBKDF2 hash created by hash(). */
    public static boolean isHashed(String storedValue) {
        return storedValue != null && storedValue.startsWith("pbkdf2$");
    }

    /** True if value is a legacy unsalted SHA-256 hex string. */
    public static boolean isLegacySha256(String storedValue) {
        return storedValue != null && storedValue.matches("(?i)[0-9a-f]{64}");
    }

    static String sha256hex(String password) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(password.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("Hashing failed", e);
        }
    }

    /** Accepts PBKDF2, legacy SHA-256 hex, and legacy plain-text. */
    public static boolean matches(String plainPassword, String storedValue) {
        if (plainPassword == null || storedValue == null) return false;
        if (storedValue.startsWith("pbkdf2$")) {
            try {
                String[] parts = storedValue.split("\\$");
                if (parts.length != 4) return false;
                int iters = Integer.parseInt(parts[1]);
                if (iters < 1000 || iters > 1000000) return false;
                byte[] salt = Base64.getDecoder().decode(parts[2]);
                byte[] expected = Base64.getDecoder().decode(parts[3]);
                byte[] actual = pbkdf2(plainPassword, salt, iters);
                return MessageDigest.isEqual(expected, actual);
            } catch (Exception e) {
                return false;
            }
        }
        if (storedValue.equals(plainPassword)) return true; // legacy plain row
        return storedValue.equalsIgnoreCase(sha256hex(plainPassword)); // legacy sha256 row
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH);
        SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        try {
            return skf.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
