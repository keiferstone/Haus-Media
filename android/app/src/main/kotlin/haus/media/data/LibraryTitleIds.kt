package haus.media.data

import haus.media.model.DOWNLOADS_ENDPOINT
import java.security.MessageDigest

/**
 * The server identifies files by path. Two installations can return the same ID.
 * Keep IDs local to the saved connection, including its random device credential,
 * without putting the endpoint itself in filenames, preferences or work names.
 */
internal class LibraryTitleIds(
    libraryEndpoint: String,
) {
    private val prefix = MessageDigest.getInstance("SHA-256").digest(libraryEndpoint.toByteArray()).toHexString() + "_"

    init {
        require("/device/" in libraryEndpoint)
    }

    fun localId(serverId: String): String {
        require(serverId.isNotEmpty() && serverId.all(Char::isLetterOrDigit))
        return prefix + serverId
    }

    fun owns(localId: String) = localId.startsWith(prefix)

    fun serverId(localId: String): String {
        require(owns(localId)) { "Title belongs to a different library" }
        val serverId = localId.removePrefix(prefix)
        require(serverId.isNotEmpty() && serverId.all(Char::isLetterOrDigit))
        return serverId
    }
}

// Only the offline library can show unscoped downloads or items from a forgotten connection.
internal fun Map<String, Download>.forLibrary(endpoint: String): Map<String, Download> {
    if (endpoint == DOWNLOADS_ENDPOINT || endpoint.isEmpty()) return this
    if ("/device/" !in endpoint) return emptyMap()
    return filterKeys(LibraryTitleIds(endpoint)::owns)
}
