package mage.player.ai;

import mage.constants.RangeOfInfluence;

/** Opt-in terminal playouts. Ordinary Monte Carlo seats retain their existing search. */
public final class ComputerPlayerFullMC extends ComputerPlayerMCTS {
    public ComputerPlayerFullMC(String name, RangeOfInfluence range, int skill) {
        super(name, range, skill);
        setStrategy(null);
    }

    private ComputerPlayerFullMC(ComputerPlayerFullMC original) {
        super(original);
    }

    @Override
    public ComputerPlayerFullMC copy() {
        return new ComputerPlayerFullMC(this);
    }
}
