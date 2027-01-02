package de.plmail.feature.compose

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import de.plmail.core.designsystem.PlMailTheme
import de.plmail.core.designsystem.PlMailThemeChoice
import de.plmail.jmap.methods.Integration
import de.plmail.jmap.methods.IntegrationEntry
import de.plmail.jmap.methods.TimelineBucket
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The "Attach from" sheet's three shapes (#182): a photo library as a grid, its people, and any
 * other connection as a list with a search field. No previews load here — there is no server — so
 * what is captured is the layout, with the icon each tile falls back to.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi")
class AttachFromScreenshotTest {

    @get:Rule val compose = createComposeRule()

    private val immich =
        Integration(
            id = "3",
            name = "Immich",
            canAttach = true,
            canThumbnail = true,
            isMediaLibrary = true,
        )

    private val shortcuts =
        listOf(
            IntegrationEntry("albums", "Albums", kind = "folder", isFolder = true),
            IntegrationEntry("people", "People", kind = "folder", isFolder = true),
        )

    private fun photo(n: Int, day: Int, video: Boolean = false) =
        IntegrationEntry(
            id = "a$n",
            name = "IMG_$n.jpg",
            type = if (video) "video/mp4" else "image/jpeg",
            modifiedAt = "2026-11-%02dT12:00:00+01:00".format(day),
        )

    @Test
    fun photoLibrary() {
        val photos = (1..7).map { photo(it, 28) } + (8..12).map { photo(it, 21, video = it == 9) }

        capture(
            "attach-from-photos",
            AttachPicker(
                source = immich,
                entries = photos,
                isLoading = false,
                chosen = mapOf("a2" to photos[1], "a8" to photos[7]),
                canSearch = true,
                shortcuts = shortcuts,
                buckets =
                    listOf(
                        TimelineBucket("c1", "2026", 120, "November 2026"),
                        TimelineBucket("c2", "2026", 80, "October 2026"),
                        TimelineBucket("c3", "2025", 300, "December 2025"),
                        TimelineBucket("c4", "2024", 200, "June 2024"),
                    ),
            ),
        )
    }

    @Test
    fun people() {
        capture(
            "attach-from-people",
            AttachPicker(
                source = immich,
                path = listOf(shortcuts[1]),
                entries =
                    listOf("Ann", "Ben", "", "Dora").mapIndexed { i, name ->
                        IntegrationEntry("person:$i", name, kind = "person", isFolder = true)
                    },
                isLoading = false,
                canSearch = true,
                shortcuts = shortcuts,
            ),
        )
    }

    @Test
    fun folderWithSearch() {
        val files =
            listOf(
                IntegrationEntry("/Scans", "Scans", kind = "folder", isFolder = true),
                IntegrationEntry("/plan.pdf", "plan.pdf", size = 820_000, type = "application/pdf"),
                IntegrationEntry("/beach.jpg", "beach.jpg", size = 2_400_000, type = "image/jpeg"),
            )

        capture(
            "attach-from-folder",
            AttachPicker(
                source =
                    Integration(
                        id = "1",
                        name = "Nextcloud",
                        canAttach = true,
                        canThumbnail = true,
                    ),
                entries = files,
                isLoading = false,
                chosen = mapOf("/plan.pdf" to files[1]),
                canSearch = true,
                query = "plan",
            ),
        )
    }

    private fun capture(name: String, picker: AttachPicker) {
        val scheme = mutableStateOf(PlMailThemeChoice.LIGHT)

        compose.setContent {
            PlMailTheme(theme = scheme.value) {
                // The photos are from November 2026: held in that year, so their headings do
                // not gain the year when the calendar moves on.
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalToday provides java.time.LocalDate.of(2026, 12, 1)
                ) {
                    Surface(modifier = Modifier.width(411.dp).height(760.dp)) {
                        AttachFromContent(
                            picker = picker,
                            onOpenFolder = {},
                            onUp = {},
                            onToggle = {},
                            onLoadMore = {},
                            onAttach = {},
                            onShortcut = {},
                            onQuery = {},
                            onSearch = {},
                            onMonth = {},
                        )
                    }
                }
            }
        }

        listOf(PlMailThemeChoice.LIGHT, PlMailThemeChoice.DARK).forEach { choice ->
            scheme.value = choice
            compose.waitForIdle()

            compose
                .onRoot()
                .captureRoboImage("src/test/screenshots/$name-${choice.name.lowercase()}.png")
        }
    }
}
