package party.morino.mcscreenshot;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.Executors;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal MCP server (Streamable HTTP transport, JSON responses only).
 * Listens on 127.0.0.1 by default; a non-loopback bind address requires a bearer token.
 */
public final class ScreenshotMcp implements ClientModInitializer {
    static final Logger LOG = LoggerFactory.getLogger("mc-screenshot-mcp");
    private static final String VERSION = readVersion();

    private static String readVersion() {
        try (var in = ScreenshotMcp.class.getResourceAsStream("/fabric.mod.json")) {
            return JsonParser.parseReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject().get("version").getAsString();
        } catch (IOException | RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public void onInitializeClient() {
        String token = System.getenv("MCSS_MCP_TOKEN");
        String bind = System.getenv().getOrDefault("MCSS_MCP_BIND", "127.0.0.1");
        try {
            HttpServer server = start(InetAddress.getByName(bind), Integer.getInteger("mcscreenshot.port", 25580), token);
            LOG.info("MCP endpoint: http://{}:{}/mcp (bearer token {})", bind, server.getAddress().getPort(),
                token == null || token.isEmpty() ? "off" : "required");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static HttpServer start(InetAddress bind, int port, String token) throws IOException {
        byte[] expected = token == null || token.isEmpty() ? null : ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        if (expected == null && !bind.isLoopbackAddress()) {
            throw new IllegalStateException("refusing to listen on " + bind.getHostAddress() + " without MCSS_MCP_TOKEN");
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.createContext("/mcp", ex -> handle(ex, expected));
        // one camera: tool calls run one at a time
        server.setExecutor(Executors.newSingleThreadExecutor(r -> new Thread(r, "mc-screenshot-mcp")));
        server.start();
        return server;
    }

    private static void handle(HttpExchange ex, byte[] expectedAuth) throws IOException {
        try (ex) {
            // browsers always send Origin; MCP clients don't. Blocks DNS-rebinding / drive-by requests.
            if (ex.getRequestHeaders().containsKey("Origin")) {
                ex.sendResponseHeaders(403, -1);
                return;
            }
            if (expectedAuth != null) {
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                // constant-time compare so the token can't be guessed byte by byte from response timing
                if (auth == null || !MessageDigest.isEqual(auth.getBytes(StandardCharsets.UTF_8), expectedAuth)) {
                    ex.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                    ex.sendResponseHeaders(401, -1);
                    return;
                }
            }
            if (!"POST".equals(ex.getRequestMethod())) {
                ex.sendResponseHeaders(405, -1);
                return;
            }
            JsonObject req;
            try {
                req = JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (RuntimeException e) {
                reply(ex, rpcError(null, -32700, "parse error"));
                return;
            }
            if (!req.has("id")) { // notification
                ex.sendResponseHeaders(202, -1);
                return;
            }
            JsonElement id = req.get("id");
            String method = req.has("method") ? req.get("method").getAsString() : "";
            JsonObject params = req.has("params") ? req.getAsJsonObject("params") : new JsonObject();
            JsonObject res = new JsonObject();
            res.addProperty("jsonrpc", "2.0");
            res.add("id", id);
            try {
                switch (method) {
                    case "initialize" -> res.add("result", initialize(params));
                    case "ping" -> res.add("result", new JsonObject());
                    case "tools/list" -> res.add("result", Tools.list());
                    case "tools/call" -> res.add("result", callTool(params));
                    default -> res = rpcError(id, -32601, "method not found: " + method);
                }
            } catch (RuntimeException e) {
                LOG.warn("{} failed", method, e);
                res = rpcError(id, -32603, e.toString());
            }
            reply(ex, res);
        }
    }

    private static JsonObject initialize(JsonObject params) {
        JsonObject result = new JsonObject();
        // shortcut: echoes the client's protocol version; we only use features common to all versions so far.
        result.addProperty("protocolVersion", params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : "2025-06-18");
        JsonObject caps = new JsonObject();
        caps.add("tools", new JsonObject());
        result.add("capabilities", caps);
        JsonObject info = new JsonObject();
        info.addProperty("name", "mc-screenshot-mcp");
        info.addProperty("version", VERSION);
        result.add("serverInfo", info);
        return result;
    }

    private static JsonObject callTool(JsonObject params) {
        String name = params.get("name").getAsString();
        JsonObject args = params.has("arguments") ? params.getAsJsonObject("arguments") : new JsonObject();
        Session.begin();
        try {
            return Tools.call(name, args);
        } catch (Exception e) {
            LOG.warn("tool {} failed", name, e);
            JsonObject result = Tools.text(e.getClass().getSimpleName() + ": " + e.getMessage());
            result.addProperty("isError", true);
            return result;
        } finally {
            Session.end();
        }
    }

    private static JsonObject rpcError(JsonElement id, int code, String message) {
        JsonObject err = new JsonObject();
        err.addProperty("code", code);
        err.addProperty("message", message);
        JsonObject res = new JsonObject();
        res.addProperty("jsonrpc", "2.0");
        res.add("id", id);
        res.add("error", err);
        return res;
    }

    private static void reply(HttpExchange ex, JsonObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        ex.getResponseBody().write(bytes);
    }
}
