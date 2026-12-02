import com.sun.net.httpserver.HttpExchange;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Shared HTTP helpers: CORS, consistent JSON responses, request parsing and limits. */
public final class HttpUtil {

    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final String DEFAULT_ORIGIN = "*";

    private HttpUtil() {}

    public static String readBody(HttpExchange exchange) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        try (InputStream in = exchange.getRequestBody()) {
            int read;
            while ((read = in.read(chunk)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) throw new IOException("Request body too large");
                buffer.write(chunk, 0, read);
            }
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    public static Map<String, Object> readJson(HttpExchange exchange) throws IOException {
        String body = readBody(exchange);
        try {
            return Json.parseObject(body);
        } catch (IllegalArgumentException e) {
            throw new IOException("Malformed JSON body");
        }
    }

    /** Returns true when the preflight response was sent and the caller should stop. */
    public static boolean handlePreflight(HttpExchange exchange) throws IOException {
        applyCors(exchange);
        if (!"OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) return false;
        exchange.sendResponseHeaders(204, -1);
        exchange.close();
        return true;
    }

    public static void applyCors(HttpExchange exchange) {
        String configured = System.getenv("CORS_ALLOW_ORIGIN");
        if (configured == null || configured.trim().isEmpty()) configured = DEFAULT_ORIGIN;
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if ("*".equals(configured.trim())) {
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        } else {
            Set<String> allowed = new LinkedHashSet<>();
            for (String part : configured.split(",")) {
                if (!part.trim().isEmpty()) allowed.add(part.trim());
            }
            if (origin != null && allowed.contains(origin)) {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
                exchange.getResponseHeaders().set("Vary", "Origin");
            }
        }
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, X-User-Token, X-Admin-Token");
        exchange.getResponseHeaders().set("Access-Control-Max-Age", "600");
    }

    public static void sendJson(HttpExchange exchange, int status, String payload) throws IOException {
        applyCors(exchange);
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    public static void sendSuccess(HttpExchange exchange, int status, String message, String data) throws IOException {
        sendJson(exchange, status, Json.response(true, message, data));
    }

    public static void sendError(HttpExchange exchange, int status, String message) throws IOException {
        sendJson(exchange, status, Json.error(message));
    }

    public static void methodNotAllowed(HttpExchange exchange) throws IOException {
        sendError(exchange, 405, "Method not allowed");
    }

    public static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> params = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) return params;
        for (String pair : raw.split("&")) {
            int idx = pair.indexOf('=');
            if (idx <= 0) continue;
            try {
                String key = URLDecoder.decode(pair.substring(0, idx), "UTF-8");
                String value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8");
                params.put(key, value);
            } catch (Exception ignored) {
                // Ignore malformed query pairs.
            }
        }
        return params;
    }

    public static String token(HttpExchange exchange, String headerName) {
        String value = exchange.getRequestHeaders().getFirst(headerName);
        return value == null ? "" : value.trim();
    }
}
