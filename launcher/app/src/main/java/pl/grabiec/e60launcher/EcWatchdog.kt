package pl.grabiec.e60launcher

/** Kiedy strażnik ma podnieść EventCenter (CarData) – osobno, żeby dało się to przetestować. */
object EcWatchdog {
    /** Tyle rozłączenia usługi czekamy, zanim cokolwiek zrobimy (system czasem podnosi usługę sam). */
    const val GRACE_MS = 5_000L
    /** Najczęściej jedna próba na tyle ms. */
    const val RETRY_MS = 30_000L

    fun shouldRestart(connected: Boolean, disconnectedForMs: Long, sinceLastTryMs: Long): Boolean =
        !connected && disconnectedForMs >= GRACE_MS && sinceLastTryMs >= RETRY_MS
}
