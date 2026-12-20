package es.ishigooka.iforgor.domain

/** A rule occurrence plus the dose row that already represents it, if any. */
data class ResolvedOccurrence(
    val occurrence: Occurrence,
    val dose: Dose?,
) {
    /** True when the row is TAKEN, SKIPPED or MISSED rather than PENDING. */
    val terminal: Boolean
        get() = dose != null && dose.status != DoseStatus.PENDING
}
