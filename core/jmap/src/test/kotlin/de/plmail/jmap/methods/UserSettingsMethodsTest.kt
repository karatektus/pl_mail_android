package de.plmail.jmap.methods

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class UserSettingsMethodsTest {

    private fun obj(json: String) = JSON.parseToJsonElement(json) as JsonObject

    @Test
    fun `a null value is a value, and a type from a later server is kept`() {
        val read =
            UserSettingsGet()
                .decode(
                    JSON,
                    obj(
                        """{"state":"s","notFound":[],"tree":[{"id":"inbox","label":"Inbox",
                           "pages":[{"id":"list","label":"List","visible":true,
                           "cards":[{"id":"c","label":"Card"}]}]}],
                           "list":[
                            {"id":"pinDurationDays","type":"number","value":null,"default":30,
                             "nullable":true,"nullLabel":"Forever","min":1,"max":3650,"step":1},
                            {"id":"x","type":"hologram","url":"https://x/y","screen":null}]}"""
                    ),
                )

        assertEquals("List", read.tree.single().pages.single().label)
        val (pins, later) = read.list
        assertEquals(JsonNull, pins.value)
        assertEquals(JsonPrimitive(30), pins.default)
        assertEquals("hologram", later.type)
        assertNull(later.screen)
    }

    @Test
    fun `a set carries the value as it was put, null included`() {
        assertEquals(
            obj("""{"update":{"pinDurationDays":{"value":null}}}"""),
            UserSettingsSet("pinDurationDays", JsonNull).arguments(),
        )
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
