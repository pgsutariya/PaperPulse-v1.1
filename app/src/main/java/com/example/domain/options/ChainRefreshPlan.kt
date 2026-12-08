package com.example.domain.options

/**
 * Decides which option chains to refresh on a given scan cycle.
 *
 * A chain is not a cheap read. Each one costs a spot quote, one or two batched quote calls for the
 * visible strikes (the broker caps a batch at 45 tokens), and a Greeks call — so roughly three API
 * calls. The scan universe has six index underlyings and, once the scrip master is loaded, on the
 * order of two hundred F&O stocks. Refreshing all of them every five minutes would be some six
 * hundred calls per cycle, which no broker rate limit tolerates.
 *
 * So the plan is a budget, not a loop: indices refresh every cycle because they are what most
 * setups trade, and the stock tail rotates through in deterministic slices. Pure arithmetic, so the
 * budget is testable without a broker.
 */
object ChainRefreshPlan {

    /**
     * API calls one chain costs at [SCORING_STRIKE_WINDOW]: one spot quote, one batched quote call
     * for the strikes, one Greeks call.
     */
    const val API_CALLS_PER_CHAIN = 3

    /**
     * Strikes either side of the money to pull when a chain is being read only for its score.
     *
     * The option-chain screen asks for 12, which at two legs a strike is 50 tokens and therefore two
     * batched calls. Eight keeps it to 17 strikes, 34 tokens and a single call, and costs the score
     * nothing: the wall factor only weighs strikes within about one and a half expected moves of
     * spot, and the flow factor is a near-the-money reading. Paying for strikes no factor looks at
     * would halve the number of symbols the budget can cover.
     */
    const val SCORING_STRIKE_WINDOW = 8

    /** Calls a cycle may spend on chains. Fifteen chains at three calls each. */
    const val DEFAULT_CALL_BUDGET = 45

    /** How many chains [callBudget] pays for. */
    fun chainsAffordable(callBudget: Int = DEFAULT_CALL_BUDGET): Int =
        (callBudget / API_CALLS_PER_CHAIN).coerceAtLeast(0)

    /**
     * The chains to refresh this cycle.
     *
     * [alwaysOn] — the indices, and anything the user is actually holding or watching — is refreshed
     * every cycle and takes priority. Whatever budget is left goes to [rotating], sliced so that
     * consecutive cycles cover disjoint windows and the whole tail is seen within
     * `ceil(rotating / perCycle)` cycles.
     *
     * When [alwaysOn] alone exceeds the budget it is truncated rather than silently dropping the
     * budget: going over a broker's rate limit costs the next cycle too, so a short cycle is better
     * than a throttled one. The caller can see that happened by comparing sizes.
     */
    fun plan(
        alwaysOn: List<String>,
        rotating: List<String>,
        cycle: Long,
        callBudget: Int = DEFAULT_CALL_BUDGET
    ): List<String> {
        val affordable = chainsAffordable(callBudget)
        if (affordable == 0) return emptyList()

        val priority = alwaysOn.distinct()
        if (priority.size >= affordable) return priority.take(affordable)

        val tail = rotating.distinct().filter { it !in priority.toSet() }
        if (tail.isEmpty()) return priority

        val perCycle = (affordable - priority.size).coerceAtMost(tail.size)
        if (perCycle <= 0) return priority

        val start = (cycle * perCycle).mod(tail.size.toLong()).toInt()
        val picked = (0 until perCycle).map { tail[(start + it) % tail.size] }
        return priority + picked
    }

    /**
     * Cycles needed for [rotating] to be covered once, given the budget left after [alwaysOn].
     * Reported so a caller can say how stale the tail may be rather than guessing.
     */
    fun cyclesToCoverTail(
        alwaysOnCount: Int,
        rotatingCount: Int,
        callBudget: Int = DEFAULT_CALL_BUDGET
    ): Int {
        if (rotatingCount <= 0) return 0
        val perCycle = (chainsAffordable(callBudget) - alwaysOnCount).coerceAtLeast(0)
        if (perCycle == 0) return Int.MAX_VALUE
        return (rotatingCount + perCycle - 1) / perCycle
    }
}
