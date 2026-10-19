package com.smartstudy.server.announcements

import com.smartstudy.core.common.TimeProvider
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("Announcements")

/**
 * One server-controlled message shown on the app's dashboard.
 *
 * This is the whole "admin panel": ops edits the ANNOUNCEMENTS env var in the Fly dashboard
 * (or `fly secrets set`), the next cold start serves the new content — no app update, no
 * deploy, no admin UI to build or secure.
 *
 * Wire format inside ANNOUNCEMENTS (one JSON array):
 * ```json
 * [{"id":"welcome-1","message":"New: Solve with AI!","url":"https://…","expires_at_epoch_millis":1790000000000}]
 * ```
 * Only `id` and `message` are required; `url` adds a "Learn more" action; `expires_at_epoch_millis`
 * hides the item after that instant (0 or absent = never expires).
 */
@Serializable
data class AnnouncementDto(
    val id: String,
    val message: String,
    val url: String? = null,
    @kotlinx.serialization.SerialName("expires_at_epoch_millis") val expiresAtEpochMillis: Long = 0,
)

/**
 * Parses and filters the announcement list. The raw source is injectable so tests can feed
 * values without touching the process environment.
 */
class AnnouncementService(
    private val clock: TimeProvider,
    private val rawSource: () -> String? = { System.getenv("ANNOUNCEMENTS") },
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun current(): List<AnnouncementDto> {
        val raw = rawSource()
        if (raw.isNullOrBlank()) return emptyList()
        val now = Instant.ofEpochMilli(clock.now().toEpochMilli())
        return try {
            json.decodeFromString(ListSerializer(AnnouncementDto.serializer()), raw)
                .filter { it.message.isNotBlank() }
                .filter { it.expiresAtEpochMillis <= 0 || Instant.ofEpochMilli(it.expiresAtEpochMillis).isAfter(now) }
        } catch (e: Exception) {
            // A typo in the env var must degrade to "no announcements", never a 500.
            log.warn("ANNOUNCEMENTS env var is not valid JSON — serving none ({})", e.message)
            emptyList()
        }
    }
}
