package de.plmail.core.data

import androidx.paging.AsyncPagingDataDiffer
import androidx.paging.InvalidatingPagingSourceFactory
import androidx.paging.Pager
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListUpdateCallback
import de.plmail.core.database.PlMailDatabase
import de.plmail.core.database.ThreadEntity
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * A list keeps its place when it is reloaded underneath somebody (#194).
 *
 * Scrolling far down Archive and letting it rest threw the list back to much newer mail: the rest
 * downloads the conversations on screen, the write invalidates the feed's `PagingSource`, and
 * without placeholders the reload handed the screen only the 75 rows it re-read, from index 0. The
 * row somebody was looking at left its index, and `LazyColumn` lost its place.
 *
 * Driven through Paging's own presenter over the real feed query, because the bug lives entirely in
 * how Room's source and the presenter agree on indices; a fake source would only restate the test's
 * own idea of that.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FeedReloadKeepsPlaceTest {

    private lateinit var database: PlMailDatabase
    private val feed = "archive"

    @Before
    fun open() {
        database = inMemoryDatabase()
    }

    @After
    fun close() {
        database.close()
    }

    @Test
    fun `a reload deep in a list leaves every row at its index`() = runBlocking {
        repeat(ROWS) { i ->
            database.seedThread("t$i", receivedAt = NEWEST - i)
            database.seedFeedEntry(feed, "t$i", sortDate = NEWEST - i)
        }

        val pages = InvalidatingPagingSourceFactory { database.feed().pagingSource(feed) }
        val differ = differ()
        val collecting =
            launch(Dispatchers.Default) {
                Pager(feedPagingConfig(PAGE), pagingSourceFactory = pages).flow.collectLatest {
                    differ.submitData(it)
                }
            }
        settle()

        // Scrolled down the way a finger does it: each row read asks for the
        // pages around it.
        for (index in 0..RESTING_AT step 5) {
            if (index < differ.itemCount) differ.getItem(index)
            settle()
        }
        assertEquals("t$RESTING_AT", differ.peek(RESTING_AT)?.threadId)

        // What coming to rest does: a write the feed query reads.
        pages.invalidate()
        settle()

        assertEquals(ROWS, differ.itemCount, "the whole list, counted")
        assertEquals(
            "t$RESTING_AT",
            differ.peek(RESTING_AT)?.threadId,
            "the row on screen is still where the screen is",
        )

        collecting.cancel()
    }

    private fun differ() =
        AsyncPagingDataDiffer(
            object : DiffUtil.ItemCallback<ThreadEntity>() {
                override fun areItemsTheSame(a: ThreadEntity, b: ThreadEntity) = a.uid == b.uid

                override fun areContentsTheSame(a: ThreadEntity, b: ThreadEntity) = a == b
            },
            object : ListUpdateCallback {
                override fun onInserted(position: Int, count: Int) = Unit

                override fun onRemoved(position: Int, count: Int) = Unit

                override fun onMoved(fromPosition: Int, toPosition: Int) = Unit

                override fun onChanged(position: Int, count: Int, payload: Any?) = Unit
            },
            mainDispatcher = Dispatchers.Unconfined,
            workerDispatcher = Dispatchers.Unconfined,
        )

    /** Room answers on its own executor, so the loads are waited out rather than advanced. */
    private suspend fun settle() =
        repeat(SETTLE_ROUNDS) {
            ShadowLooper.idleMainLooper()
            delay(SETTLE_STEP_MS)
        }

    private companion object {
        const val ROWS = 400
        const val PAGE = 25
        const val RESTING_AT = 300
        const val NEWEST = 1_000_000L
        const val SETTLE_ROUNDS = 30
        const val SETTLE_STEP_MS = 20L
    }
}
