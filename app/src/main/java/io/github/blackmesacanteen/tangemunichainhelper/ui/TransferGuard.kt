package io.github.blackmesacanteen.tangemunichainhelper.ui

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Synchronous in-flight flag for prepareTransfer and executeTransfer. Taken before the coroutine
 * is launched and released in its `finally`, so a second tap returns at once instead of starting a
 * second transfer, and selectChain / scanCard can refuse while a transfer runs. The UI's
 * `enabled = !isLoading` alone did not cover a tap delivered before the next recomposition.
 */
class TransferGuard {
    private val active = AtomicBoolean(false)

    val isActive: Boolean get() = active.get()

    /** True if the caller now holds the guard; false if a transfer is already running. */
    fun tryAcquire(): Boolean = active.compareAndSet(false, true)

    fun release() {
        active.set(false)
    }
}

/** Token choice in the transfer form. */
object TransferForm {
    /**
     * The index of the selected token in [availableTokens]: [selectedIndex] if valid, else 0 (the
     * native currency). The form uses the same index for the highlighted chip and for the token
     * it prepares, so they cannot differ.
     */
    fun selectedTokenIndex(availableTokenCount: Int, selectedIndex: Int): Int =
        if (selectedIndex in 0 until availableTokenCount) selectedIndex else 0
}
