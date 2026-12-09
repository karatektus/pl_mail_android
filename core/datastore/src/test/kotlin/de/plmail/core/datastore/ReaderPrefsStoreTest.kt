package de.plmail.core.datastore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** #192: the conversation order, oldest first until somebody chooses otherwise, as on the web. */
class ReaderPrefsStoreTest {

    @Test
    fun `a fresh install draws oldest first`() = runTest {
        assertEquals(false, ReaderPrefsStore(EmittingDataStore()).newestFirst.first())
    }

    @Test
    fun `the choice reads back and the latest one wins`() = runTest {
        val store = ReaderPrefsStore(EmittingDataStore())

        store.setNewestFirst(true)
        assertEquals(true, store.newestFirst.first())

        store.setNewestFirst(false)
        assertEquals(false, store.newestFirst.first())
    }
}
