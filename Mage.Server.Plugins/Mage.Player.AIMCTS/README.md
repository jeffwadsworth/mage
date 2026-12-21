# Full playout MC

Choose **Computer - full playout MC** for a seat in New Match. The client and
server both need the new player type. When upgrading an existing installation,
include the new player entry from the release config in the server's active
config.xml. The existing Monte Carlo and MAD seats still use their own searches.

This is an experimental terminal-outcome search. Use it for analysis or
unclocked duels. Long games can exhaust the budget before a single trial ends.

## Server options

Set JVM properties before starting the server. For example, to use four workers
and six seconds per contested decision, pass
`-Dxmage.fullmc.threads=4 -Dxmage.fullmc.millis=6000`.

| Property | Default | Limits |
| --- | --- | --- |
| xmage.fullmc.threads | 4 | 1 to the number of JVM-visible processors, shared across games |
| xmage.fullmc.millis | 1500 + 500 times skill | 1 to 30000 ms per search |

The search budget starts after root move generation. The pool uses daemon
threads and a bounded queue. The deadline stops collecting results even if
a worker is still inside an engine operation. Other concurrent searches may
receive fewer workers. Single-option decisions skip the pool.

## Reading the analysis

The first row is the selected candidate. Up to five rows show wins, draws,
losses and unfinished attempts for each candidate. The totals include all
candidates. Check the game log for the actual action, since the engine can
adjust legal targets during casting.

Each worker expands its own open-loop tree on private game copies. It samples
hidden cards once per playout, uses the existing legal move generator and
choice machinery, and samples uniformly beyond the first unvisited edge.
The root schedules trials by UCT with pending work reserved. The search adds
no card-specific priorities or board evaluation. It reuses XMage's existing
action limits and handling of choices during resolution.

Only terminal results contribute rewards (win 1, draw 0.5, loss 0). A rejected
move, engine error, expired search or playout exceeding 4096 decision callbacks
does not count as a completed game. For the final choice, each action starts
with one neutral prior, giving (wins + 0.5 times draws + 0.5) / (finished + 1).
Ties favor more completed games, then random order. If no trial finishes,
the decision is random among the generated candidates. Statistics describe
sampled continuations under this policy and are not calibrated win probabilities.
A time limit can favor outcomes that are faster to simulate.
