package com.warden.blocker.hosts

import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HostsAddUrlTest {

    private val dir: File = Files.createTempDirectory("hosts-test").toFile()
    private val context = object : ContextWrapper(null) {
        override fun getFilesDir(): File = dir
    }

    @After fun cleanUp() { dir.deleteRecursively() }

    /** Two quick taps on the same template: the second waits for the first and must not
     *  add the same list a second time (nor download it again). The download is held until
     *  the second tap is queued behind the import lock, so the result doesn't depend on timing. */
    @Test fun doubleTapAddsTheListOnce() = runBlocking(Dispatchers.Default) {
        val downloads = AtomicInteger()
        val release = CountDownLatch(1)
        val repo = HostsListRepository(context) {
            downloads.incrementAndGet()
            assertTrue("download never released", release.await(10, TimeUnit.SECONDS))
            "0.0.0.0 ads.example.com\n".byteInputStream() to -1L
        }
        val url = "https://example.com/hosts.txt"

        val first = async { repo.addUrl(url) }
        while (downloads.get() == 0) delay(10) // first tap holds the import lock, mid-download
        // Runs on this thread until it suspends on the import lock, so it is truly queued.
        val second = async(start = CoroutineStart.UNDISPATCHED) { repo.addUrl(url) }
        release.countDown()

        val a = first.await().getOrThrow()
        val b = second.await().getOrThrow()
        assertEquals(1, repo.sources.value.size)
        assertEquals(a.id, b.id)
        assertEquals(1, downloads.get())
        assertTrue(File(File(dir, "hostlists"), "${a.id}.txt").exists())
    }
}
