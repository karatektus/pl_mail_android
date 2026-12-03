package de.plmail.core.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #100: images at a smaller size, never a bigger one, and HEIC sent as JPEG. */
class ImageScalerTest {

    @Test
    fun `the longest side is brought down to the choice`() {
        assertEquals(1280 to 960, ImageScaler.targetSize(4000, 3000, 1280))
        assertEquals(600 to 800, ImageScaler.targetSize(3000, 4000, 800))
    }

    @Test
    fun `an image already that small is left alone`() {
        assertNull(ImageScaler.targetSize(800, 600, 800))
        assertNull(ImageScaler.targetSize(640, 480, 2048))
    }

    @Test
    fun `decoding skips the halvings that would still leave enough`() {
        assertEquals(2, ImageScaler.sampleSize(4000, 3000, 1280))
        assertEquals(1, ImageScaler.sampleSize(2000, 1500, 1280))
    }

    @Test
    fun `HEIC goes out as JPEG and is named so, the rest keep their format`() {
        assertEquals("image/jpeg", ImageScaler.sentType("image/heic"))
        assertEquals("IMG_0001.jpg", ImageScaler.sentName("IMG_0001.HEIC", "image/heic"))
        assertEquals("image/png", ImageScaler.sentType("image/png"))
        assertEquals("shot.png", ImageScaler.sentName("shot.png", "image/png"))
        assertEquals("photo.jpeg", ImageScaler.sentName("photo.jpeg", "image/jpeg"))
    }

    @Test
    fun `GIF and other files are not scaled`() {
        assertFalse(ImageScaler.isScalable("image/gif"))
        assertFalse(ImageScaler.isScalable("application/pdf"))
        assertTrue(ImageScaler.isScalable("image/webp"))
    }

    @Test
    fun `an image is sent again only when its size changed and the original is here`() {
        val sent = StagedAttachment("a.jpg", "image/jpeg", 10, uri = "content://a", blobId = "b")

        assertFalse(sent.needsResizing(ImageSize.ORIGINAL))
        assertTrue(sent.needsResizing(ImageSize.MEDIUM))
        assertFalse(sent.copy(sizedFor = 1280).needsResizing(ImageSize.MEDIUM))
        assertFalse(sent.copy(uri = null).needsResizing(ImageSize.MEDIUM))
    }

    @Test
    fun `a save keeps the files a draft's attachments came from`() {
        val picked = StagedAttachment("IMG.HEIC", "image/heic", 3_000_000, uri = "content://a")
        val saved = listOf(StagedAttachment("IMG.jpg", "image/jpeg", 400_000, blobId = "p-1"))
        val draft = ComposeDraft(accountKey = "a", identityId = "i", imageSize = ImageSize.MEDIUM)

        val kept = saved.keepingOriginals(listOf(picked), draft).single()

        assertEquals("content://a", kept.uri)
        assertEquals(1280, kept.sizedFor)
        assertEquals("image/heic", kept.originalType)
        assertEquals("IMG.HEIC", kept.originalName)
        assertEquals("image/jpeg", kept.type)
    }
}
