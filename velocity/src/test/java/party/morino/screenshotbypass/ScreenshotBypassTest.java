package party.morino.screenshotbypass;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScreenshotBypassTest {
    private static final Set<String> NAMES = Set.of("ScreenshotBot");
    private static final InetAddress BOT_IP = ScreenshotBypass.parseIpLiteral("203.0.113.10");
    private static final Set<InetAddress> IPS = Set.of(BOT_IP);

    @Test
    void bothMatch() {
        assertTrue(ScreenshotBypass.shouldBypass(NAMES, IPS, "ScreenshotBot", BOT_IP));
    }

    @Test
    void nameAloneIsNotEnough() {
        assertFalse(ScreenshotBypass.shouldBypass(NAMES, IPS, "ScreenshotBot", ScreenshotBypass.parseIpLiteral("198.51.100.1")));
    }

    @Test
    void ipAloneIsNotEnough() {
        assertFalse(ScreenshotBypass.shouldBypass(NAMES, IPS, "Notch", BOT_IP));
    }

    @Test
    void emptyConfigAllowsNobody() {
        assertFalse(ScreenshotBypass.shouldBypass(Set.of(), Set.of(), "ScreenshotBot", BOT_IP));
    }

    @Test
    void hostnamesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ScreenshotBypass.parseIpLiteral("example.com"));
    }
}
