package mage.client.dialog;

import mage.client.table.NewPlayerPanel;
import mage.client.table.TablePlayerPanel;
import mage.players.PlayerType;
import org.junit.Test;

import javax.swing.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static mage.players.PlayerType.*;
import static org.junit.Assert.*;

public class NewMatchSeatsTest {
    private static final PlayerType[] TYPES = {HUMAN, COMPUTER_MAD, COMPUTER_MONTE_CARLO, COMPUTER_DRAFT_BOT};
    private final List<String> joins = new ArrayList<>();

    private final class Seat extends TablePlayerPanel {
        Seat(PlayerType type, String deck) {
            initHost("Owner", TYPES, type.toString(), 4, deck);
        }

        @Override
        public boolean joinConfiguredSeat(UUID room, UUID table, String password) {
            joins.add(getPlayerDeck() + "/" + password);
            return !getPlayerDeck().equals("invalid");
        }
    }

    @Test
    public void hostCanChangeBetweenBotsAndHumanWithoutLosingDeck() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Seat host = new Seat(HUMAN, "owner.dck");
            JComboBox<?> types = (JComboBox<?>) Arrays.stream(host.getComponents())
                    .filter(JComboBox.class::isInstance).findFirst().get();
            NewPlayerPanel controls = (NewPlayerPanel) Arrays.stream(host.getComponents())
                    .filter(NewPlayerPanel.class::isInstance).findFirst().get();
            assertEquals(3, types.getItemCount());
            assertTrue(controls.isVisible());
            assertEquals("Owner", controls.getPlayerName());
            for (PlayerType ai : Arrays.asList(COMPUTER_MAD, COMPUTER_MONTE_CARLO)) {
                types.setSelectedItem(ai);
                assertEquals(ai, host.getPlayerType());
                assertEquals(4, host.getPlayerSkill());
                assertEquals("owner.dck", host.getPlayerDeck());
                assertEquals(TablePlayerPanel.extractAiPlayerNumberFromLabel("Player 1"), controls.getPlayerName());
            }
            types.setSelectedItem(HUMAN);
            assertEquals("Owner", controls.getPlayerName());
            assertTrue(controls.isVisible());
            host.initHost("Owner", new PlayerType[]{HUMAN}, COMPUTER_MAD.toString(), 2, "new.dck");
            assertEquals(HUMAN, host.getPlayerType());
        });
    }

    @Test
    public void allBotDuelAndFreeForAllKeepSeatOrder() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Seat first = new Seat(COMPUTER_MAD, "one");
            Seat second = new Seat(COMPUTER_MAD, "two");
            assertTrue(join(first, second));
            assertEquals(Arrays.asList("one/", "two/"), joins);
            joins.clear();
            assertTrue(join(first, second, new Seat(COMPUTER_MONTE_CARLO, "three"), new Seat(COMPUTER_MAD, "four")));
            assertEquals(Arrays.asList("one/", "two/", "three/", "four/"), joins);
        });
    }

    @Test
    public void humanGuestsStayOpenAndFailedJoinStopsSetup() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Seat guest = new Seat(HUMAN, "open");
            Seat bot = new Seat(COMPUTER_MONTE_CARLO, "bot");
            assertTrue(join(new Seat(HUMAN, "owner"), guest, bot));
            assertEquals(Arrays.asList("bot/", "owner/password"), joins);
            joins.clear();
            assertTrue(join(bot, guest));
            assertEquals(Collections.singletonList("bot/"), joins);
            joins.clear();
            assertFalse(join(new Seat(COMPUTER_MAD, "invalid"), bot));
            assertEquals(Collections.singletonList("invalid/"), joins);
        });
    }

    private boolean join(Seat host, Seat... guests) {
        try {
            return NewTableDialog.joinSeats(UUID.randomUUID(), UUID.randomUUID(), host, Arrays.asList(guests), "password");
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }
}
