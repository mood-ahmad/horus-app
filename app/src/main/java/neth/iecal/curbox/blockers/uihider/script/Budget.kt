package neth.iecal.curbox.blockers.uihider.script

/**
 * Hard execution limits for a single script run. The interpreter calls [tick] on every
 * statement and loop iteration so a runaway script (e.g. `while true {}`) is always
 * aborted with a [ScriptError] instead of hanging the background worker.
 */
class Budget(
    private val maxOps: Int = 300_000,
    private val maxNodes: Int = 20_000,
    private val maxDepth: Int = 64,
    timeBudgetMs: Long = 40L
) {
    private val startedNs = System.nanoTime()
    private val deadlineNs = startedNs + timeBudgetMs * 1_000_000L
    private var ops = 0
    private var nodes = 0
    private var depth = 0

    /** Statements and loop iterations used so far, for the diagnostics screen. */
    fun opsUsed(): Int = ops

    /** Nodes this run visited, for the diagnostics screen. */
    fun nodesVisited(): Int = nodes

    /** How long this run has been going, in milliseconds. */
    fun elapsedMs(): Long = (System.nanoTime() - startedNs) / 1_000_000L

    fun tick() {
        if (++ops > maxOps) throw ScriptError("script exceeded operation budget ($maxOps)")
        // Checking the clock on every op is wasteful, but sampling it too rarely is what let a run
        // overshoot: at every 1024 ops a detection that was already over the wall budget kept going
        // for up to another thousand ops, which on a busy app was hundreds of milliseconds. Every
        // 128 ops costs a handful of clock reads per run and stops within a few milliseconds of the
        // limit.
        if (ops and 0x7F == 0 && System.nanoTime() > deadlineNs) {
            // The numbers ride in the message so the next log says how far the run had got: the
            // same message with 40 ops and with 800 000 ops are two different problems.
            throw ScriptError(
                "script exceeded time budget (" + ops + " ops, " + nodes + " nodes, " +
                    elapsedMs() + " ms)"
            )
        }
    }

    fun countNode() {
        if (++nodes > maxNodes) throw ScriptError("script visited too many nodes ($maxNodes)")
    }

    /** Charge a bounded amount of host-side work (for example regex input scanning). */
    fun chargeOperations(amount: Int) {
        if (amount <= 0) return
        if (amount > maxOps - ops) {
            throw ScriptError("script exceeded operation budget ($maxOps)")
        }
        ops += amount
        if (System.nanoTime() > deadlineNs) {
            throw ScriptError("script exceeded time budget")
        }
    }

    fun enterCall() {
        if (++depth > maxDepth) throw ScriptError("call depth exceeded ($maxDepth)")
    }

    fun exitCall() {
        depth--
    }
}
