package app.roadmaxxing.shared.onboarding

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the UI should offer right now about automatic (background) recording. */
enum class AutoRecordPrompt {
    /** Nothing: automatic recording is already on, or it is not time to ask. */
    None,

    /** First drive result: one short reason why notifications are useful, then the system dialog. */
    NotificationRationale,

    /** The prominent disclosure dialog ("Record every drive automatically?"), shown once after the first drive. */
    Disclosure,

    /** The dismissible "Automatic recording is off" card. */
    Card,
}

/**
 * When to ask for the background permissions ("value first, permissions later"). Flags live in `app_meta`
 * (no schema change); every method reads storage again, so an erase of the app data needs no reload.
 *
 * Rules, in order:
 * - Nothing is offered while automatic recording is on ([autoRecordMissing] is false).
 * - After the first drive with verdict Drive: optionally the notification rationale (once), then the disclosure
 *   dialog (once, [markDisclosureShown] when the user answers it).
 * - After that, while still off: the card. "Not now" shows it right away; the user can dismiss it for
 *   [CARD_DISMISS_MS] ([dismissCard]).
 * - Without any drive, the card appears [NO_DRIVE_CARD_DELAY_MS] after [ensureBaseline] first ran (the shell calls it
 *   once onboarding is done).
 */
class AutoRecordPrompts(
    private val store: AppMetaStore,
    private val clock: () -> Long,
) {
    private val changes = MutableStateFlow(0)

    /** Bumps whenever a flag changed, so observers re-run [decide]. */
    val version: StateFlow<Int> = changes.asStateFlow()

    /** Stores "now" as the start of the 3-day timer the first time it is called. */
    fun ensureBaseline() {
        if (store.get(KEY_BASELINE) == null) store.put(KEY_BASELINE, clock().toString())
    }

    fun decide(driveCount: Int, autoRecordMissing: Boolean, notificationsAskable: Boolean): AutoRecordPrompt {
        val now = clock()
        val disclosureDone = store.get(KEY_DISCLOSURE_DONE) == TRUE
        if (driveCount >= 1 && !disclosureDone) {
            if (notificationsAskable && store.get(KEY_NOTIF_ASKED) != TRUE) return AutoRecordPrompt.NotificationRationale
            return if (autoRecordMissing) AutoRecordPrompt.Disclosure else AutoRecordPrompt.None
        }
        if (!autoRecordMissing) return AutoRecordPrompt.None
        val dismissedAt = store.get(KEY_CARD_DISMISSED_AT)?.toLongOrNull()
        if (dismissedAt != null && now - dismissedAt < CARD_DISMISS_MS) return AutoRecordPrompt.None
        if (disclosureDone) return AutoRecordPrompt.Card
        val baseline = store.get(KEY_BASELINE)?.toLongOrNull() ?: return AutoRecordPrompt.None
        return if (driveCount == 0 && now - baseline >= NO_DRIVE_CARD_DELAY_MS) AutoRecordPrompt.Card else AutoRecordPrompt.None
    }

    /** The notification question was answered (allowed or not); it is not asked again. */
    fun markNotificationsAsked() = put(KEY_NOTIF_ASKED, TRUE)

    /** The disclosure was answered ("Turn on" or "Not now"); it is never shown as a dialog again. */
    fun markDisclosureShown() = put(KEY_DISCLOSURE_DONE, TRUE)

    /** Hides the card for [CARD_DISMISS_MS]. */
    fun dismissCard() = put(KEY_CARD_DISMISSED_AT, clock().toString())

    private fun put(key: String, value: String) {
        store.put(key, value)
        changes.value = changes.value + 1
    }

    companion object {
        const val NO_DRIVE_CARD_DELAY_MS: Long = 3L * 24 * 60 * 60 * 1000
        const val CARD_DISMISS_MS: Long = 7L * 24 * 60 * 60 * 1000
        private const val KEY_BASELINE = "autorec_baseline_ms"
        private const val KEY_DISCLOSURE_DONE = "autorec_disclosure_done"
        private const val KEY_NOTIF_ASKED = "autorec_notif_asked"
        private const val KEY_CARD_DISMISSED_AT = "autorec_card_dismissed_ms"
        private const val TRUE = "1"
    }
}
