package party.morino.mcscreenshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ScreenshotMcpTest {
    private static final int PORT = 25599;
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @BeforeAll
    static void start() {
        System.setProperty("mcscreenshot.port", String.valueOf(PORT));
        new ScreenshotMcp().onInitializeClient();
    }

    private static HttpResponse<String> post(String body, String origin) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + "/mcp"))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) req.header("Origin", origin);
        return HTTP.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void initializeEchoesProtocolVersion() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}", null);
        JsonObject result = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("result");
        assertEquals("2025-06-18", result.get("protocolVersion").getAsString());
        assertTrue(result.getAsJsonObject("capabilities").has("tools"));
    }

    @Test
    void toolsListIsValidJson() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null);
        var tools = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("result").getAsJsonArray("tools");
        assertEquals(5, tools.size());
    }

    @Test
    void notificationGets202() throws Exception {
        assertEquals(202, post("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", null).statusCode());
    }

    @Test
    void browserOriginIsRejected() throws Exception {
        assertEquals(403, post("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}", "http://evil.example").statusCode());
    }

    @Test
    void unknownMethodIsRpcError() throws Exception {
        var res = post("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"nope\"}", null);
        assertEquals(-32601, JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("error").get("code").getAsInt());
    }
}
