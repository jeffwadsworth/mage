package mage.player.ai;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

public final class SearchOrder {
    private SearchOrder() {
    }

    /** Give every action a first look before searching variants of any one action. */
    public static <T, K> void distinctFirst(List<T> moves, Function<T, K> key) {
        Set<K> seen = new HashSet<>();
        List<T> variants = new ArrayList<>();
        int next = 0;
        for (T move : moves) {
            if (seen.add(key.apply(move))) {
                moves.set(next++, move);
            } else {
                variants.add(move);
            }
        }
        for (T move : variants) {
            moves.set(next++, move);
        }
    }
}
