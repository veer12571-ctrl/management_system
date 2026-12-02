import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;

/** Database-backed session tokens. Only SHA-256 hashes of tokens are stored. */
public final class TokenService {

    private static final long USER_SESSION_MS = 2L * 60 * 60 * 1000;
    private static final long ADMIN_SESSION_MS = 12L * 60 * 60 * 1000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private TokenService() {}

    public static String issueUserToken(Connection connection, int userId) throws SQLException {
        return issue(connection, "user_sessions", "user_id", userId, USER_SESSION_MS);
    }

    public static String issueAdminToken(Connection connection, String username) throws SQLException {
        try (PreparedStatement lookup = connection.prepareStatement("SELECT id FROM admin WHERE username = ?")) {
            lookup.setString(1, username);
            try (ResultSet rs = lookup.executeQuery()) {
                if (!rs.next()) throw new SQLException("Admin account not found");
                return issue(connection, "admin_sessions", "admin_id", rs.getInt(1), ADMIN_SESSION_MS);
            }
        }
    }

    /** Returns the owning user id, or null when the token is missing/expired. */
    public static Integer authenticatedUserId(Connection connection, String token) throws SQLException {
        if (token == null || token.isEmpty()) return null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT user_id FROM user_sessions WHERE token_hash = ? AND expires_at > NOW()")) {
            ps.setString(1, hash(token));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : null;
            }
        }
    }

    /** Returns the admin username, or null when the token is missing/expired. */
    public static String authenticatedAdmin(Connection connection, String token) throws SQLException {
        if (token == null || token.isEmpty()) return null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT a.username FROM admin_sessions s JOIN admin a ON a.id = s.admin_id "
                        + "WHERE s.token_hash = ? AND s.expires_at > NOW()")) {
            ps.setString(1, hash(token));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public static void revoke(Connection connection, String table, String token) throws SQLException {
        if (token == null || token.isEmpty()) return;
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM " + table + " WHERE token_hash = ?")) {
            ps.setString(1, hash(token));
            ps.executeUpdate();
        }
    }

    private static String issue(Connection connection, String table, String ownerColumn,
                                Object owner, long lifetimeMs) throws SQLException {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try (PreparedStatement cleanup = connection.prepareStatement(
                "DELETE FROM " + table + " WHERE expires_at <= NOW()")) {
            cleanup.executeUpdate();
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + table + " (token_hash, " + ownerColumn + ", expires_at) "
                        + "VALUES (?, ?, DATE_ADD(NOW(), INTERVAL ? SECOND))")) {
            ps.setString(1, hash(token));
            if (owner instanceof Integer) ps.setInt(2, (Integer) owner);
            else ps.setString(2, String.valueOf(owner));
            ps.setInt(3, (int) (lifetimeMs / 1000));
            ps.executeUpdate();
        }
        return token;
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Unable to hash session token", e);
        }
    }
}
