package mage.player.ai;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import static org.assertj.core.api.Assertions.assertThat;

class MadRankingTest {
    @Test
    void ranksByScoreAndMarksChosenMoveWithoutInventingAlternatives() {
        MadTurnSearch.Result best = new MadTurnSearch.Result(null, null, 8);
        best.alternatives = Arrays.asList(best.scored(-2), best.scored(8), best.scored(0), best.scored(5));
        assertThat(ComputerPlayer6.rankedOptions(best, Arrays.asList("8 pts A", "-2 pts B", "8 pts C", "0 pts D", "5 pts E")))
                .isEqualTo("1. Selected   8 pts A\n\n2. 8 pts C\n\n3. 5 pts E\n\n4. 0 pts D\n\n5. -2 pts B");
    }
}
