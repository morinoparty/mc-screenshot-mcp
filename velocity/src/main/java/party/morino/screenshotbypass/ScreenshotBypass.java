package party.morino.screenshotbypass;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import java.io.IOException;
import java.io.Reader;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;

/** Lets configured bot accounts skip Mojang authentication, but only from configured IP addresses. */
public final class ScreenshotBypass {
    private final Logger logger;
    private final Path dataDirectory;
    private Set<String> usernames = Set.of();
    private Set<InetAddress> addresses = Set.of();

    @Inject
    public ScreenshotBypass(Logger logger, @DataDirectory Path dataDirectory) {
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialize(ProxyInitializeEvent event) throws IOException {
        Path file = dataDirectory.resolve("config.properties");
        if (Files.notExists(file)) {
            Files.createDirectories(dataDirectory);
            Files.writeString(file, """
                # Offline login is allowed only when BOTH the username and the remote IP match.
                # Comma separated. Example:
                # usernames=ScreenshotBot
                # addresses=203.0.113.10
                usernames=
                addresses=
                """);
        }
        Properties props = new Properties();
        try (Reader r = Files.newBufferedReader(file)) {
            props.load(r);
        }
        usernames = split(props.getProperty("usernames", ""));
        // literal IPs only: getByName on a hostname would trust DNS
        addresses = split(props.getProperty("addresses", "")).stream()
            .map(ScreenshotBypass::parseIpLiteral).collect(Collectors.toUnmodifiableSet());
        logger.info("offline bypass for {} from {}", usernames, addresses);
    }

    @Subscribe
    public void onPreLogin(PreLoginEvent event) {
        if (!event.getResult().isAllowed()) return;
        InetAddress remote = event.getConnection().getRemoteAddress().getAddress();
        if (shouldBypass(usernames, addresses, event.getUsername(), remote)) {
            logger.info("offline bypass: {} from {}", event.getUsername(), remote.getHostAddress());
            event.setResult(PreLoginEvent.PreLoginComponentResult.forceOfflineMode());
        }
    }

    static boolean shouldBypass(Set<String> usernames, Set<InetAddress> addresses, String username, InetAddress remote) {
        return usernames.contains(username) && addresses.contains(remote);
    }

    static InetAddress parseIpLiteral(String ip) {
        if (!ip.matches("[0-9.]+|[0-9a-fA-F:]+")) throw new IllegalArgumentException("not an IP literal: " + ip);
        try {
            return InetAddress.getByName(ip);
        } catch (IOException e) {
            throw new IllegalArgumentException("not an IP literal: " + ip, e);
        }
    }

    private static Set<String> split(String csv) {
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }
}
