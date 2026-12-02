import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Map;

/** Customer porting requests: submit, track, edit and cancel (authenticated with X-User-Token). */
public class PortRequestServlet {

    public static final HttpHandler HANDLER = new PortRequestHandler();
    private static final SecureRandom RANDOM = new SecureRandom();

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(8083), 0);
        server.createContext("/port-request", HANDLER);
        server.setExecutor(null);
        server.start();
        System.out.println("PortRequestServlet running on port 8083");
    }

    static class PortRequestHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            try {
                String method = exchange.getRequestMethod().toUpperCase();
                if ("POST".equals(method)) handlePost(exchange);
                else if ("GET".equals(method)) handleGet(exchange);
                else if ("PUT".equals(method)) handlePut(exchange);
                else if ("DELETE".equals(method)) handleDelete(exchange);
                else HttpUtil.methodNotAllowed(exchange);
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                System.err.println("[port-request] " + e.getMessage());
                HttpUtil.sendError(exchange, 500, "Internal server error");
            }
        }

        private Integer authorize(HttpExchange exchange, Connection connection, int claimedUserId)
                throws SQLException, IOException {
            Integer sessionUserId = TokenService.authenticatedUserId(connection,
                    HttpUtil.token(exchange, "X-User-Token"));
            if (sessionUserId == null) {
                HttpUtil.sendError(exchange, 401, "Login required");
                return null;
            }
            if (sessionUserId != claimedUserId) {
                HttpUtil.sendError(exchange, 403, "Not authorized for this account");
                return null;
            }
            return sessionUserId;
        }

        private void handlePost(HttpExchange exchange) throws IOException, SQLException {
            Map<String, Object> body;
            try {
                body = HttpUtil.readJson(exchange);
            } catch (IOException e) {
                HttpUtil.sendError(exchange, 400, "Malformed JSON body");
                return;
            }
            int userId = Json.integer(body, "userId", -1);
            String mobile = Json.string(body, "mobile");
            String currentNetwork = Json.string(body, "currentNetwork");
            String newNetwork = Json.string(body, "newNetwork");
            String upc = Json.string(body, "upc");
            String notes = Json.string(body, "notes");

            if (userId <= 0) {
                HttpUtil.sendError(exchange, 400, "Invalid or missing userId. Please login again.");
                return;
            }
            if (!Validation.validMobile(mobile)) {
                HttpUtil.sendError(exchange, 400, "Invalid mobile number (10-15 digits required)");
                return;
            }
            if (!Validation.validNetwork(currentNetwork) || !Validation.validNetwork(newNetwork)) {
                HttpUtil.sendError(exchange, 400, "Network names must be 1-50 characters");
                return;
            }
            if (currentNetwork.equals(newNetwork)) {
                HttpUtil.sendError(exchange, 400, "Current and new network must be different");
                return;
            }
            if (!Validation.validUpc(upc)) {
                HttpUtil.sendError(exchange, 400, "Invalid UPC code (4-30 letters/digits/dash)");
                return;
            }
            if (!Validation.validNotes(notes)) {
                HttpUtil.sendError(exchange, 400, "Notes must be 1000 characters or less");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection, userId) == null) return;
                connection.setAutoCommit(false);
                try {
                    try (PreparedStatement duplicate = connection.prepareStatement(
                            "SELECT 1 FROM mnp_requests WHERE user_id = ? AND mobile = ? "
                                    + "AND current_network = ? AND new_network = ? AND status = 'Pending' LIMIT 1")) {
                        duplicate.setInt(1, userId);
                        duplicate.setString(2, mobile);
                        duplicate.setString(3, currentNetwork);
                        duplicate.setString(4, newNetwork);
                        try (ResultSet rs = duplicate.executeQuery()) {
                            if (rs.next()) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 409,
                                        "You already have a Pending request for this number and route");
                                return;
                            }
                        }
                    }

                    String requestId = null;
                    SQLException lastError = null;
                    for (int attempt = 0; attempt < 5; attempt++) {
                        String candidate = "MNP-" + String.format("%08d", Math.abs(RANDOM.nextInt()))
                                + String.format("%04d", RANDOM.nextInt(10000));
                        try (PreparedStatement ps = connection.prepareStatement(
                                "INSERT INTO mnp_requests (request_id, user_id, mobile, current_network, "
                                        + "new_network, upc_code, notes, status) VALUES (?, ?, ?, ?, ?, ?, ?, 'Pending')")) {
                            ps.setString(1, candidate);
                            ps.setInt(2, userId);
                            ps.setString(3, mobile);
                            ps.setString(4, currentNetwork);
                            ps.setString(5, newNetwork);
                            ps.setString(6, upc);
                            ps.setString(7, notes.isEmpty() ? null : notes);
                            ps.executeUpdate();
                            requestId = candidate;
                            break;
                        } catch (SQLException e) {
                            String state = e.getSQLState() == null ? "" : e.getSQLState();
                            if (!state.startsWith("23")) throw e;
                            lastError = e;
                        }
                    }
                    if (requestId == null) {
                        connection.rollback();
                        if (lastError != null) System.err.println("[port-request] " + lastError.getMessage());
                        HttpUtil.sendError(exchange, 500, "Could not generate a unique request ID");
                        return;
                    }

                    insertHistory(connection, requestId, "Pending", "user-" + userId, "Request submitted");
                    connection.commit();
                    HttpUtil.sendSuccess(exchange, 201, "Request submitted",
                            "{\"requestId\":" + Json.str(requestId) + "}");
                } catch (SQLException e) {
                    connection.rollback();
                    throw e;
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        }

        private void handleGet(HttpExchange exchange) throws IOException, SQLException {
            Map<String, String> params = HttpUtil.query(exchange);
            String requestId = params.get("requestId");
            String userIdParam = params.get("userId");
            int userId;
            try {
                userId = Integer.parseInt(userIdParam == null ? "" : userIdParam.trim());
            } catch (NumberFormatException e) {
                HttpUtil.sendError(exchange, 400, "Provide a valid ?userId=");
                return;
            }
            if (userId <= 0) {
                HttpUtil.sendError(exchange, 400, "Provide a valid ?userId=");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection, userId) == null) return;
                if (requestId != null && !requestId.isEmpty()) {
                    if (!Validation.validRequestId(requestId)) {
                        HttpUtil.sendError(exchange, 400, "Invalid request ID");
                        return;
                    }
                    try (PreparedStatement ps = connection.prepareStatement(
                            "SELECT r.request_id, r.user_id, r.mobile, r.current_network, r.new_network, "
                                    + "r.upc_code, r.notes, r.status, r.submitted_at, r.updated_at, u.full_name "
                                    + "FROM mnp_requests r JOIN users u ON r.user_id = u.id "
                                    + "WHERE r.request_id = ? AND r.user_id = ?")) {
                        ps.setString(1, requestId);
                        ps.setInt(2, userId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                String row = rowToJson(rs);
                                HttpUtil.sendJson(exchange, 200, "{\"success\":true,\"message\":\"Request found\","
                                        + row.substring(1, row.length() - 1) + ",\"data\":" + row + "}");
                            } else {
                                HttpUtil.sendError(exchange, 404, "Request ID not found");
                            }
                        }
                    }
                } else {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "SELECT r.request_id, r.user_id, r.mobile, r.current_network, r.new_network, "
                                    + "r.upc_code, r.notes, r.status, r.submitted_at, r.updated_at, u.full_name "
                                    + "FROM mnp_requests r JOIN users u ON r.user_id = u.id "
                                    + "WHERE r.user_id = ? ORDER BY r.submitted_at DESC")) {
                        ps.setInt(1, userId);
                        try (ResultSet rs = ps.executeQuery()) {
                            StringBuilder rows = new StringBuilder("[");
                            boolean first = true;
                            while (rs.next()) {
                                if (!first) rows.append(',');
                                rows.append(rowToJson(rs));
                                first = false;
                            }
                            HttpUtil.sendSuccess(exchange, 200, "Requests loaded", rows.append(']').toString());
                        }
                    }
                }
            }
        }

        private void handlePut(HttpExchange exchange) throws IOException, SQLException {
            Map<String, String> params = HttpUtil.query(exchange);
            String requestId = params.get("requestId");
            int userId = parseUserId(params.get("userId"));
            if (requestId == null || requestId.isEmpty() || userId <= 0) {
                HttpUtil.sendError(exchange, 400, "requestId and userId are required");
                return;
            }
            Map<String, Object> body;
            try {
                body = HttpUtil.readJson(exchange);
            } catch (IOException e) {
                HttpUtil.sendError(exchange, 400, "Malformed JSON body");
                return;
            }
            String newNetwork = Json.string(body, "newNetwork");
            String notes = Json.string(body, "notes");
            if (newNetwork.isEmpty() && notes.isEmpty() && !Json.contains(body, "notes")) {
                HttpUtil.sendError(exchange, 400, "Nothing to update (send newNetwork and/or notes)");
                return;
            }
            if (!newNetwork.isEmpty() && !Validation.validNetwork(newNetwork)) {
                HttpUtil.sendError(exchange, 400, "New network must be 50 characters or less");
                return;
            }
            if (!Validation.validNotes(notes)) {
                HttpUtil.sendError(exchange, 400, "Notes must be 1000 characters or less");
                return;
            }

            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection, userId) == null) return;
                connection.setAutoCommit(false);
                try {
                    try (PreparedStatement check = connection.prepareStatement(
                            "SELECT status, current_network FROM mnp_requests WHERE request_id = ? AND user_id = ?")) {
                        check.setString(1, requestId);
                        check.setInt(2, userId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 404, "Request not found");
                                return;
                            }
                            if (!"Pending".equals(rs.getString("status"))) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 409, "Only Pending requests can be edited");
                                return;
                            }
                            if (!newNetwork.isEmpty() && newNetwork.equals(rs.getString("current_network"))) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 400, "Current and new network must be different");
                                return;
                            }
                        }
                    }
                    if (!newNetwork.isEmpty()) {
                        try (PreparedStatement update = connection.prepareStatement(
                                "UPDATE mnp_requests SET new_network = ?, notes = ?, updated_at = NOW() "
                                        + "WHERE request_id = ? AND user_id = ?")) {
                            update.setString(1, newNetwork);
                            update.setString(2, notes.isEmpty() ? null : notes);
                            update.setString(3, requestId);
                            update.setInt(4, userId);
                            update.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement update = connection.prepareStatement(
                                "UPDATE mnp_requests SET notes = ?, updated_at = NOW() "
                                        + "WHERE request_id = ? AND user_id = ?")) {
                            update.setString(1, notes.isEmpty() ? null : notes);
                            update.setString(2, requestId);
                            update.setInt(3, userId);
                            update.executeUpdate();
                        }
                    }
                    insertHistory(connection, requestId, "Pending", "user-" + userId, "Request details edited");
                    connection.commit();
                    HttpUtil.sendSuccess(exchange, 200, "Request updated", null);
                } catch (SQLException e) {
                    connection.rollback();
                    throw e;
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        }

        private void handleDelete(HttpExchange exchange) throws IOException, SQLException {
            Map<String, String> params = HttpUtil.query(exchange);
            String requestId = params.get("requestId");
            int userId = parseUserId(params.get("userId"));
            if (requestId == null || requestId.isEmpty() || userId <= 0) {
                HttpUtil.sendError(exchange, 400, "requestId and userId are required");
                return;
            }
            try (Connection connection = DatabaseConnection.getConnection()) {
                if (authorize(exchange, connection, userId) == null) return;
                connection.setAutoCommit(false);
                try {
                    try (PreparedStatement check = connection.prepareStatement(
                            "SELECT status FROM mnp_requests WHERE request_id = ? AND user_id = ?")) {
                        check.setString(1, requestId);
                        check.setInt(2, userId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 404, "Request not found");
                                return;
                            }
                            if (!"Pending".equals(rs.getString("status"))) {
                                connection.rollback();
                                HttpUtil.sendError(exchange, 409, "Only Pending requests can be cancelled");
                                return;
                            }
                        }
                    }
                    try (PreparedStatement update = connection.prepareStatement(
                            "UPDATE mnp_requests SET status = 'Cancelled', updated_at = NOW() "
                                    + "WHERE request_id = ? AND user_id = ?")) {
                        update.setString(1, requestId);
                        update.setInt(2, userId);
                        update.executeUpdate();
                    }
                    insertHistory(connection, requestId, "Cancelled", "user-" + userId, "Request cancelled by user");
                    connection.commit();
                    HttpUtil.sendSuccess(exchange, 200, "Request cancelled", null);
                } catch (SQLException e) {
                    connection.rollback();
                    throw e;
                } finally {
                    connection.setAutoCommit(true);
                }
            }
        }

        private int parseUserId(String value) {
            try {
                return Integer.parseInt(value == null ? "" : value.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    static void insertHistory(Connection connection, String requestId, String status,
                              String changedBy, String note) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO request_history (request_id, status, changed_by, note) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, requestId);
            ps.setString(2, status);
            ps.setString(3, changedBy);
            ps.setString(4, note);
            ps.executeUpdate();
        }
    }

    static String rowToJson(ResultSet rs) throws SQLException {
        Timestamp submitted = rs.getTimestamp("submitted_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        String notes = rs.getString("notes");
        return "{" +
                "\"requestId\":" + Json.str(rs.getString("request_id")) +
                ",\"userId\":" + rs.getInt("user_id") +
                ",\"userName\":" + Json.str(rs.getString("full_name")) +
                ",\"mobile\":" + Json.str(rs.getString("mobile")) +
                ",\"currentNetwork\":" + Json.str(rs.getString("current_network")) +
                ",\"newNetwork\":" + Json.str(rs.getString("new_network")) +
                ",\"upc\":" + Json.str(rs.getString("upc_code")) +
                ",\"upcCode\":" + Json.str(rs.getString("upc_code")) +
                ",\"notes\":" + Json.str(notes == null ? "" : notes) +
                ",\"status\":" + Json.str(rs.getString("status")) +
                ",\"submittedAt\":" + Json.str(submitted == null ? "" : submitted.toString()) +
                ",\"updatedAt\":" + Json.str(updated == null ? "" : updated.toString()) +
                "}";
    }
}
