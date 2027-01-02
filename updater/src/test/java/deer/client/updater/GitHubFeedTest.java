package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class GitHubFeedTest {
    private static byte[] release(String digest) {
        return ("""
                [{"tag_name":"v0.2.0","published_at":"2026-05-01T10:00:00Z","body":"note","assets":[
                 {"name":"app-0.2.0.dmg","size":5,"digest":"%s",
                  "browser_download_url":"https://github.com/DeerHQ/deer-client/releases/download/v0.2.0/app-0.2.0.dmg"}]}]
                """).formatted(digest).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void proponeSoloPacchettiConImpronta() throws Exception {
        Version current = Version.parse("0.1.0");
        assertEquals("0.2.0", GitHubFeed.newest(release("sha256:" + "a".repeat(64)), current, PlatformId.MACOS_AARCH64,
                PackageKind.INSTALLER, false).orElseThrow().version().toString());
        assertTrue(GitHubFeed.newest(release(""), current, PlatformId.MACOS_AARCH64, PackageKind.INSTALLER, false)
                .isEmpty());
    }
}
