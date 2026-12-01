package dev.voxt.android.app

import android.app.Application
import dev.voxt.android.asr.RecognizerManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecognizerCoordinationTest {
    @Test fun modelChangesWaitForWorkAlreadyOnTheRecognizerQueue() {
        val recognizers = RecognizerManager(RuntimeEnvironment.getApplication().assets, 180_000)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val switched = AtomicBoolean(false)
        try {
            val busy = recognizers.enqueueModelChange {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                null
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val next = recognizers.enqueueModelChange { switched.set(true); null }
            assertFalse(next.isDone)
            assertFalse(switched.get())
            release.countDown()
            busy.get(5, TimeUnit.SECONDS)
            next.get(5, TimeUnit.SECONDS)
            assertTrue(switched.get())
        } finally {
            release.countDown()
            recognizers.close()
        }
    }
}
