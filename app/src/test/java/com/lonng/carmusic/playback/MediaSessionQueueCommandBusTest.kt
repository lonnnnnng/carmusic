package com.lonng.carmusic.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaSessionQueueCommandBusTest {
    @Before
    fun setUp() {
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)
    }

    @After
    fun tearDown() {
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)
    }

    @Test
    fun dispatchesOnlyCommandsEnabledByQueueAvailability() = runTest {
        val receivedCommands = mutableListOf<MediaSessionQueueCommand>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            MediaSessionQueueCommandBus.commands.toList(receivedCommands)
        }
        runCurrent()

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)

        assertFalse(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.PREVIOUS))
        assertFalse(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.NEXT))
        // long 2026-07-25 02:24:00: 自动结束事件不能被尚未同步的队列可用性挡掉，真正有没有下一首由消费方在队列上判断。
        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.AUTO_NEXT))
        runCurrent()
        assertEquals(listOf(MediaSessionQueueCommand.AUTO_NEXT), receivedCommands)

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = true, hasNext = false)

        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.PREVIOUS))
        assertFalse(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.NEXT))
        runCurrent()
        assertEquals(
            listOf(
                MediaSessionQueueCommand.AUTO_NEXT,
                MediaSessionQueueCommand.PREVIOUS,
            ),
            receivedCommands,
        )

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = true, hasNext = true)

        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.NEXT))
        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.AUTO_NEXT))
        runCurrent()
        assertEquals(
            listOf(
                MediaSessionQueueCommand.AUTO_NEXT,
                MediaSessionQueueCommand.PREVIOUS,
                MediaSessionQueueCommand.NEXT,
                MediaSessionQueueCommand.AUTO_NEXT,
            ),
            receivedCommands,
        )
    }

    @Test
    fun buffersEnabledCommandUntilUiCollectorStarts() = runTest {
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = true)

        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.NEXT))

        val receivedCommands = mutableListOf<MediaSessionQueueCommand>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            MediaSessionQueueCommandBus.commands.toList(receivedCommands)
        }
        runCurrent()

        assertEquals(listOf(MediaSessionQueueCommand.NEXT), receivedCommands)
    }

    @Test
    fun dropsBufferedCommandWhenQueueAvailabilityIsRevokedBeforeCollectorStarts() = runTest {
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = true)

        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.NEXT))

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)

        val receivedCommands = mutableListOf<MediaSessionQueueCommand>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            MediaSessionQueueCommandBus.commands.toList(receivedCommands)
        }
        runCurrent()

        assertEquals(emptyList<MediaSessionQueueCommand>(), receivedCommands)
    }

    @Test
    fun keepsBufferedAutoNextWhenQueueAvailabilityIsRevokedBeforeCollectorStarts() = runTest {
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = true)

        assertTrue(MediaSessionQueueCommandBus.dispatch(MediaSessionQueueCommand.AUTO_NEXT))

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)

        val receivedCommands = mutableListOf<MediaSessionQueueCommand>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            MediaSessionQueueCommandBus.commands.toList(receivedCommands)
        }
        runCurrent()

        assertEquals(listOf(MediaSessionQueueCommand.AUTO_NEXT), receivedCommands)
    }

    @Test
    fun notifiesAvailabilityListenersWhenQueueAvailabilityChanges() {
        val updates = mutableListOf<MediaSessionQueueAvailability>()
        val listener: (MediaSessionQueueAvailability) -> Unit = { updates += it }
        MediaSessionQueueCommandBus.addAvailabilityListener(listener)

        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = true, hasNext = false)
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = true, hasNext = false)
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = true, hasNext = true)
        MediaSessionQueueCommandBus.removeAvailabilityListener(listener)
        MediaSessionQueueCommandBus.updateAvailability(hasPrevious = false, hasNext = false)

        assertEquals(
            listOf(
                MediaSessionQueueAvailability(hasPrevious = true, hasNext = false),
                MediaSessionQueueAvailability(hasPrevious = true, hasNext = true),
            ),
            updates,
        )
    }
}
