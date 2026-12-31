package app.opeka.mobile.sync

import app.opeka.mobile.data.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [certificate] is the only root certificate to trust there, or null for those that Android and the app trust. */
class Server(val address: String, val token: String, val certificate: String? = null)

/** The address and the encrypted login token. */
class ServerSettings(private val settings: Settings, private val cipher: TokenCipher) {
    /** Null until the first login. It is kept when the login stops working. */
    val address: Flow<String?> = settings.server.map { it?.address }

    /** Null if not logged in, or if the token can't be read any more. */
    suspend fun current(): Server? {
        val saved = settings.server.first() ?: return null
        return cipher.decrypt(saved.encryptedToken)?.let { Server(saved.address, it, saved.certificate) }
    }

    suspend fun save(server: Server) =
        settings.setServer(server.address, cipher.encrypt(server.token), server.certificate)

    /** The server before the last disconnect. */
    suspend fun lastId(): String? = settings.lastServerId.first()

    suspend fun setLastId(serverId: String) = settings.setLastServerId(serverId)

    suspend fun forget() = settings.forgetServer()
}
