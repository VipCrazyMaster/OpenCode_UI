package ai.opencode.ide.jetbrains.integration

import ai.opencode.ide.jetbrains.OpenCodeService
import ai.opencode.ide.jetbrains.api.OpenCodeApiClient
import ai.opencode.ide.jetbrains.api.models.MessagePartUpdatedEvent
import ai.opencode.ide.jetbrains.api.models.MessagePartUpdatedProperties
import ai.opencode.ide.jetbrains.api.models.OpenCodeEvent
import ai.opencode.ide.jetbrains.api.models.SessionStatusEvent
import ai.opencode.ide.jetbrains.api.models.SessionStatusProperties
import ai.opencode.ide.jetbrains.api.models.SessionStatusType
import com.google.gson.JsonObject
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class CompletionTimingTest : BasePlatformTestCase() {

    private var server: FakeOpenCodeV2Server? = null

    override fun tearDown() {
        try {
            server?.stop()
        } finally {
            super.tearDown()
        }
    }

    private fun setupService(): Pair<OpenCodeService, FakeOpenCodeV2Server> {
        val projectDir = project.basePath ?: error("no project base path")
        val srv = FakeOpenCodeV2Server(0, projectDir)
        srv.activeSessionIds = emptySet()
        srv.start()
        server = srv
        val service = project.service<OpenCodeService>()
        // UI notification dispatch is not what this timing test covers.
        service.invokeLater = {}
        service.setTestDeps(
            TestSessionManager(project),
            MockDiffViewerService(project),
            OpenCodeApiClient("127.0.0.1", srv.activePort, "opencode", "testsecret")
        )
        return service to srv
    }

    private fun fire(service: OpenCodeService, event: OpenCodeEvent) {
        val method = OpenCodeService::class.java.getDeclaredMethod("handleEvent", OpenCodeEvent::class.java)
        method.isAccessible = true
        method.invoke(service, event)
    }

    private fun status(sessionID: String, type: String) =
        SessionStatusEvent(properties = SessionStatusProperties(sessionID, SessionStatusType(type)))

    private fun part(sessionID: String, messageID: String) =
        MessagePartUpdatedEvent(properties = MessagePartUpdatedProperties(JsonObject().apply {
            addProperty("sessionID", sessionID)
            addProperty("messageID", messageID)
        }))

    @Test
    fun testAnnouncesShortlyAfterCompletionWithServerTime() {
        val (service, srv) = setupService()
        val completedAt = System.currentTimeMillis() - 6000L
        srv.finalCompletedAt = completedAt
        val latch = CountDownLatch(1)
        val announcedAt = AtomicLong(0L)
        val observedFinishedAt = AtomicReference<Long?>(null)
        service.onCompletionAnnounced = { _, _, finishedAt ->
            announcedAt.set(System.currentTimeMillis())
            observedFinishedAt.set(finishedAt)
            latch.countDown()
        }

        fire(service, status("s1", "busy"))
        fire(service, part("s1", "msg-final"))
        val idleAt = System.currentTimeMillis()
        fire(service, status("s1", "idle"))

        assertTrue("Completion announcement did not arrive in time", latch.await(7, TimeUnit.SECONDS))
        val delay = announcedAt.get() - idleAt
        assertTrue("Announcement fired too early (${delay}ms after idle)", delay >= 2200L)
        assertTrue("Announcement fired too late (${delay}ms after idle)", delay <= 6000L)
        assertEquals("Notification must use the server-side completion time", completedAt, observedFinishedAt.get())
    }

    @Test
    fun testResumedTurnCancelsPendingAnnouncement() {
        val (service, _) = setupService()
        val announced = AtomicBoolean(false)
        service.onCompletionAnnounced = { _, _, _ -> announced.set(true) }

        fire(service, status("s1", "busy"))
        fire(service, part("s1", "msg-final"))
        fire(service, status("s1", "idle"))
        Thread.sleep(600)
        fire(service, status("s1", "busy"))
        Thread.sleep(4000)
        assertFalse("Pending completion must be cancelled when a new turn starts", announced.get())
    }
}
