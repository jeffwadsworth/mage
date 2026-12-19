package mage.view;

import java.io.Serializable;

/** A single server evaluation, in fixed seat order, shared by live spectators. */
public final class DuelView implements Serializable {
    private static final long serialVersionUID = 1L;

    public final String left;
    public final String right;
    public final int leftScore;
    public final int rightScore;
    public final boolean paused;
    public final boolean finished;
    public final int winner;

    public DuelView(String left, String right, int leftScore, int rightScore,
                    boolean paused, boolean finished, int winner) {
        this.left = left;
        this.right = right;
        this.leftScore = leftScore;
        this.rightScore = rightScore;
        this.paused = paused;
        this.finished = finished;
        this.winner = winner;
    }
}
