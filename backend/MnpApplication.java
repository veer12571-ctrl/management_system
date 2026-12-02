import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single MNP server: REST API + static frontend on one port.
 * Local: java MnpApplication [port] [webroot]
 * Production: PORT and WEB_ROOT environment variables (used by Dockerfile.vercel).
 */
public class MnpApplication {

    private static final java.util.Map<String, HttpHandler> LEGACY_ROUTES = new java.util.HashMap<>();

    static {
        LEGACY_ROUTES.put("/register", RegisterServlet.HANDLER);
        LEGACY_ROUTES.put("/login", LoginServlet.HANDLER);
        LEGACY_ROUTES.put("/logout", LoginServlet.LOGOUT_HANDLER);
        LEGACY_ROUTES.put("/port-request", PortRequestServlet.HANDLER);
        LEGACY_ROUTES.put("/admin-login", AdminServlet.LOGIN_HANDLER);
        LEGACY_ROUTES.put("/admin-logout", AdminServlet.LOGOUT_HANDLER);
        LEGACY_ROUTES.put("/admin-requests", AdminServlet.LIST_HANDLER);
        LEGACY_ROUTES.put("/admin-update", AdminServlet.UPDATE_HANDLER);
        LEGACY_ROUTES.put("/admin-history", AdminServlet.HISTORY_HANDLER);
        LEGACY_ROUTES.put("/health", new HealthHandler());
        LEGACY_ROUTES.put("/db-health", new DbHealthHandler());
    }

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0])
                : parseIntOrDefault(System.getenv("PORT"), 8080);
        String webRootArg = args.length > 1 ? args[1] : System.getenv("WEB_ROOT");
        Path webRoot = resolveWebRoot(webRootArg);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        registerRoutes(server);
        server.createContext("/", new StaticHandler(webRoot));

        ExecutorService executor = Executors.newFixedThreadPool(
                Math.max(4, Runtime.getRuntime().availableProcessors() * 2));
        server.setExecutor(executor);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            executor.shutdownNow();
        }));
        System.out.println("MNP Management System listening on port " + port);
        System.out.println("Static web root: " + webRoot);
    }

    static void registerRoutes(HttpServer server) {
        server.createContext("/api/register", RegisterServlet.HANDLER);
        server.createContext("/api/login", LoginServlet.HANDLER);
        server.createContext("/api/logout", LoginServlet.LOGOUT_HANDLER);
        server.createContext("/api/port-request", PortRequestServlet.HANDLER);
        server.createContext("/api/admin-login", AdminServlet.LOGIN_HANDLER);
        server.createContext("/api/admin-logout", AdminServlet.LOGOUT_HANDLER);
        server.createContext("/api/admin-requests", AdminServlet.LIST_HANDLER);
        server.createContext("/api/admin-update", AdminServlet.UPDATE_HANDLER);
        server.createContext("/api/admin-history", AdminServlet.HISTORY_HANDLER);
        server.createContext("/api/health", new HealthHandler());
        server.createContext("/api/db-health", new DbHealthHandler());
    }

    static class HealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            HttpUtil.sendJson(exchange, 200,
                    "{\"success\":true,\"status\":\"ok\",\"service\":\"mnp-api\",\"version\":\"1.0.0\"}");
        }
    }

    static class DbHealthHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            if (HttpUtil.handlePreflight(exchange)) return;
            String problem = DatabaseConnection.check();
            if (problem == null) {
                HttpUtil.sendJson(exchange, 200, "{\"success\":true,\"status\":\"ok\",\"database\":\"connected\"}");
            } else {
                HttpUtil.sendJson(exchange, 503, Json.response(false, "Database unavailable: " + problem, null));
            }
        }
    }

    static class StaticHandler implements HttpHandler {
        private final Path webRoot;

        StaticHandler(Path webRoot) { this.webRoot = webRoot; }

        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String rawPath = exchange.getRequestURI().getPath();
            HttpHandler legacy = LEGACY_ROUTES.get(rawPath);
            if (legacy != null) {
                legacy.handle(exchange);
                return;
            }
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())
                    && !"HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtil.methodNotAllowed(exchange);
                return;
            }
            String path = rawPath.equals("/") ? "/index.html" : rawPath;
            Path file = webRoot.resolve(path.substring(1)).normalize();
            if (!file.startsWith(webRoot) || !Files.isRegularFile(file)) {
                sendNotFound(exchange);
                return;
            }
            byte[] body = Files.readAllBytes(file);
            exchange.getResponseHeaders().set("Content-Type", contentType(file.getFileName().toString()));
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("Referrer-Policy", "strict-origin-when-cross-origin");
            exchange.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; "
                            + "script-src 'self' 'unsafe-inline' https://cdn.jsdelivr.net; "
                            + "connect-src 'self' https://*.supabase.co wss://*.supabase.co; "
                            + "frame-ancestors 'none'");
            exchange.sendResponseHeaders(200, "HEAD".equalsIgnoreCase(exchange.getRequestMethod()) ? -1 : body.length);
            if (!"HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
                try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
            }
            exchange.close();
        }

        private void sendNotFound(HttpExchange exchange) throws IOException {
            Path notFound = webRoot.resolve("404.html");
            byte[] body = Files.isRegularFile(notFound) ? Files.readAllBytes(notFound)
                    : "<h1>404 Not Found</h1>".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(404, body.length);
            try (OutputStream out = exchange.getResponseBody()) { out.write(body); }
            exchange.close();
        }
    }

    static String contentType(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html; charset=UTF-8";
        if (lower.endsWith(".css")) return "text/css; charset=UTF-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=UTF-8";
        if (lower.endsWith(".json")) return "application/json; charset=UTF-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".txt")) return "text/plain; charset=UTF-8";
        return "application/octet-stream";
    }

    static Path resolveWebRoot(String arg) throws Exception {
        if (arg != null && !arg.trim().isEmpty()) return new File(arg.trim()).getCanonicalFile().toPath();
        File classes = new File(MnpApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        File backend = classes.getParentFile() == null ? classes : classes.getParentFile();
        File project = backend.getParentFile() == null ? backend : backend.getParentFile();
        if (new File(project, "index.html").isFile()) return project.getCanonicalFile().toPath();
        return backend.getCanonicalFile().toPath();
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return fallback;
        }
    }
}
