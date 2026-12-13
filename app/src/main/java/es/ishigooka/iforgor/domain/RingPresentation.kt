package es.ishigooka.iforgor.domain

/**
 * One presentation for a merged ring group (R3).
 *
 * Full screen wins if any ringing pill asks for it. The sound is the first
 * custom sound in ascending pill-id order, so a merged ring is deterministic
 * regardless of dose order; with no custom sound the system alarm plays.
 *
 * Pure, so the group rule can be tested without a device.
 */
data class RingPresentation(
    val fullScreen: Boolean,
    val soundPath: String?,
)

fun ringPresentation(
    doses: List<Dose>,
    pills: Map<Long, Pill>,
): RingPresentation {
    val ringing = doses.mapNotNull { pills[it.pillId] }
    return RingPresentation(
        fullScreen = ringing.any { it.ringStyle == RingStyle.FULL_SCREEN },
        soundPath = ringing.sortedBy { it.id }.firstNotNullOfOrNull { it.soundPath },
    )
}
