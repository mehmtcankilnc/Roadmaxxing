package app.roadmaxxing.shared.onboarding

import kotlin.test.Test
import kotlin.test.assertEquals

class AutoRecordPromptsTest {
    private class MapStore : AppMetaStore {
        val map = mutableMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
    }

    private val day = 24L * 60 * 60 * 1000
    private var now = 1_000_000L
    private val store = MapStore()
    private val prompts = AutoRecordPrompts(store) { now }

    private fun decide(drives: Int, missing: Boolean = true, notif: Boolean = false) =
        prompts.decide(drives, missing, notif)

    @Test
    fun nothingBeforeFirstDriveOrTimer() {
        prompts.ensureBaseline()
        assertEquals(AutoRecordPrompt.None, decide(0))
    }

    @Test
    fun firstDriveShowsDisclosureOnceThenCard() {
        prompts.ensureBaseline()
        assertEquals(AutoRecordPrompt.Disclosure, decide(1))
        prompts.markDisclosureShown()
        assertEquals(AutoRecordPrompt.Card, decide(1))
        assertEquals(AutoRecordPrompt.Card, decide(5))
    }

    @Test
    fun notificationRationaleComesFirstAndOnlyOnce() {
        prompts.ensureBaseline()
        assertEquals(AutoRecordPrompt.NotificationRationale, decide(1, notif = true))
        prompts.markNotificationsAsked()
        assertEquals(AutoRecordPrompt.Disclosure, decide(1, notif = true))
    }

    @Test
    fun allGrantedMeansNoPromptAndNoCard() {
        prompts.ensureBaseline()
        assertEquals(AutoRecordPrompt.None, decide(1, missing = false))
        prompts.markDisclosureShown()
        assertEquals(AutoRecordPrompt.None, decide(1, missing = false))
        now += 10 * day
        assertEquals(AutoRecordPrompt.None, decide(0, missing = false))
    }

    @Test
    fun noDriveCardAppearsAfterThreeDays() {
        prompts.ensureBaseline()
        now += 3 * day - 1
        assertEquals(AutoRecordPrompt.None, decide(0))
        now += 1
        assertEquals(AutoRecordPrompt.Card, decide(0))
    }

    @Test
    fun baselineIsSetOnlyOnce() {
        prompts.ensureBaseline()
        now += 2 * day
        prompts.ensureBaseline()
        now += day
        assertEquals(AutoRecordPrompt.Card, decide(0))
    }

    @Test
    fun cardDismissLastsSevenDays() {
        prompts.ensureBaseline()
        prompts.markDisclosureShown()
        assertEquals(AutoRecordPrompt.Card, decide(1))
        prompts.dismissCard()
        now += 7 * day - 1
        assertEquals(AutoRecordPrompt.None, decide(1))
        now += 1
        assertEquals(AutoRecordPrompt.Card, decide(1))
    }

    @Test
    fun dismissAlsoHoldsBackTheNoDriveCard() {
        prompts.ensureBaseline()
        now += 3 * day
        prompts.dismissCard()
        now += day
        assertEquals(AutoRecordPrompt.None, decide(0))
    }

    @Test
    fun versionChangesWithFlags() {
        val before = prompts.version.value
        prompts.markDisclosureShown()
        assertEquals(before + 1, prompts.version.value)
    }
}
