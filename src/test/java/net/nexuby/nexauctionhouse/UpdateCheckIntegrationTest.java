package net.nexuby.nexauctionhouse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.nexuby.nexauctionhouse.update.UpdateChecker;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

class UpdateCheckIntegrationTest extends MockPluginTestSupport {

    private String answer = "2.0.0";

    private UpdateChecker checker() {
        plugin.getConfig().set("update-checker.enabled", true);
        UpdateChecker checker = new UpdateChecker(plugin, "1.1.0", () -> {
            if (answer == null) throw new java.io.IOException("offline");
            return answer;
        });
        plugin.getServer().getPluginManager().registerEvents(checker, plugin);
        return checker;
    }

    private void run(UpdateChecker checker) {
        checker.start();
        server.getScheduler().performTicks(61);
        server.getScheduler().waitAsyncTasksFinished();
        server.getScheduler().performOneTick();
    }

    private static String next(PlayerMock player) {
        for (Component message = player.nextComponentMessage(); message != null; message = player.nextComponentMessage()) {
            String text = PlainTextComponentSerializer.plainText().serialize(message);
            if (text.contains("2.0.0")) return text;
        }
        return null;
    }

    @Test
    void operatorsHearAboutANewVersionPlayersDoNot() {
        PlayerMock online = server.addPlayer("Admin");
        online.setOp(true);
        UpdateChecker checker = checker();
        run(checker);
        assertEquals("2.0.0", checker.getAvailableVersion());
        assertTrue(next(online).contains("1.1.0"));

        PlayerMock joining = server.addPlayer("Late");
        joining.setOp(true);
        PlayerMock player = server.addPlayer("Player");
        server.getScheduler().performTicks(61);
        assertNotNull(next(joining));
        assertNull(next(player));
        checker.stop();
    }

    @Test
    void silentWithoutANewVersionAConnectionOrPermissionToAsk() {
        for (String published : new String[]{"1.1.0", "1.0.1", "Invalid resource", null}) {
            answer = published;
            UpdateChecker checker = checker();
            run(checker);
            assertNull(checker.getAvailableVersion(), String.valueOf(published));
            checker.stop();
        }
        answer = "2.0.0";
        UpdateChecker off = checker();
        plugin.getConfig().set("update-checker.enabled", false);
        run(off);
        assertNull(off.getAvailableVersion());
    }
}
