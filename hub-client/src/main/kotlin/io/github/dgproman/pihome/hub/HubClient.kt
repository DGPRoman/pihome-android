package io.github.dgproman.pihome.hub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.OkHttpClient
import kotlin.time.Duration.Companion.seconds

/**
 * A [Hub] over HTTP, as the person signed in with [token].
 *
 * Holds no state between calls: a new token means a new client.
 *
 * [http] is shared across the app so connections are reused. The client derives
 * its own settings from it and never changes it.
 */
class HubClient internal constructor(
    override val address: HubAddress,
    private val token: SessionToken?,
    http: OkHttpClient,
    timeouts: Timeouts,
) : Hub {
    constructor(address: HubAddress, token: SessionToken?, http: OkHttpClient) :
        this(address, token, http, Timeouts())

    private val transport = Transport(address, http, timeouts)

    override suspend fun checkHealth() {
        try {
            guarded {
                val reply = transport.send(Method.GET, address.url(listOf("health")), null, token = null)
                if (reply.decode(Health.serializer()).status != "ok") {
                    throw HubException(HubErrorKind.NOT_THE_HUB, "/health did not say ok", reply.status)
                }
            }
        } catch (e: HubException) {
            // The hub answers this route with nothing but its one reply. Whatever
            // refused it, or answered in another shape, is something else listening.
            when (e.kind) {
                HubErrorKind.UNAUTHORIZED, HubErrorKind.FORBIDDEN, HubErrorKind.NOT_FOUND,
                HubErrorKind.CONFLICT, HubErrorKind.MALFORMED, HubErrorKind.UNREADABLE,
                -> throw HubException(HubErrorKind.NOT_THE_HUB, "/health was not the hub's", e.status, e)

                else -> throw e
            }
        }
    }

    override suspend fun readSession(): Session? =
        try {
            read(SESSION) { it.decode(Session.serializer()) }
        } catch (e: HubException) {
            if (e.kind == HubErrorKind.UNAUTHORIZED) null else throw e
        }

    override suspend fun logIn(
        username: String,
        password: String,
    ): SignedIn =
        write(
            Method.POST,
            SESSION,
            buildJsonObject {
                put("username", username)
                put("password", password)
            },
        ) { it.signedIn() }

    override suspend fun join(invitation: InvitationToken): SignedIn =
        try {
            write(Method.POST, SESSION, buildJsonObject { put("invitation", invitation.value) }) {
                it.signedIn()
            }
        } catch (e: HubException) {
            // The hub reads no token longer than it could have issued, so a 422 is a
            // link damaged on its way here: to whoever holds it, one that ran out.
            if (e.kind == HubErrorKind.MALFORMED) {
                throw HubException(HubErrorKind.UNAUTHORIZED, "the hub refused the invitation as malformed", e.status, e)
            }
            throw e
        }

    override suspend fun logOut() {
        try {
            write(Method.DELETE, SESSION, null) {}
        } catch (e: HubException) {
            if (e.kind != HubErrorKind.UNAUTHORIZED) throw e
        }
    }

    override suspend fun relays(): List<Relay> = read(RELAYS) { it.decode(RelayList.serializer()).relays }

    override suspend fun setRelay(
        id: String,
        on: Boolean,
    ): Relay = write(Method.PUT, RELAYS + id, buildJsonObject { put("on", on) }) { it.decode(Relay.serializer()) }

    override suspend fun setAllRelays(on: Boolean): List<Relay> =
        write(Method.PUT, RELAYS, buildJsonObject { put("on", on) }) {
            it.decode(RelayList.serializer()).relays
        }

    override suspend fun setAutomatic(
        id: String,
        automatic: Boolean,
    ): Relay =
        write(Method.PUT, RELAYS + id + AUTOMATIC, buildJsonObject { put("automatic", automatic) }) {
            it.decode(Relay.serializer())
        }

    override suspend fun turnOnFor(
        id: String,
        seconds: Int,
    ): Relay =
        write(
            Method.PUT,
            RELAYS + id,
            buildJsonObject {
                put("on", true)
                put("for_seconds", seconds)
            },
        ) { it.decode(Relay.serializer()) }

    override suspend fun setLimit(
        id: String,
        seconds: Int?,
    ): Relay =
        write(Method.PUT, RELAYS + id + LIMIT, buildJsonObject { put("max_on_seconds", seconds) }) {
            it.decode(Relay.serializer())
        }

    override suspend fun sensors(): List<Sensor> =
        read(listOf("v1", "sensors")) { reply ->
            reply.parse { text -> HubJson.decodeFromString(SensorList.serializer(), text).sensors.map(::sensorFrom) }
        }

    override fun events(): Flow<HouseEvent> =
        transport
            .lines(address.url(EVENTS), token)
            .serverSentEvents()
            .mapNotNull { event ->
                try {
                    houseEventFrom(event)
                } catch (e: IllegalArgumentException) {
                    // SerializationException among them: JSON the hub's schema does not allow.
                    throw HubException(HubErrorKind.UNREADABLE, "the hub sent an event this client cannot read: ${event.name}", cause = e)
                }
            }

    override suspend fun offeredApp(): OfferedApp? =
        try {
            guarded { transport.send(Method.GET, address.url(APP_DESCRIPTION), null, token = null).decode(OfferedApp.serializer()) }
        } catch (e: HubException) {
            if (e.kind == HubErrorKind.NOT_FOUND) null else throw e
        }

    override suspend fun downloadApp(
        app: OfferedApp,
        into: java.io.OutputStream,
    ) {
        val sha256 = guarded { transport.download(address.url(APP_FILE), into, limit = app.size) }
        if (!sha256.equals(app.sha256, ignoreCase = true)) {
            throw HubException(HubErrorKind.UNREADABLE, "the app downloaded is not the one the hub described")
        }
    }

    override suspend fun devices(): List<Device> = read(listOf("v1", "devices")) { it.decode(DeviceList.serializer()).devices }

    override suspend fun rules(): List<AutomationRule> =
        read(listOf("v1", "automation", "rules")) { it.decode(RuleList.serializer()).rules }

    override suspend fun plan(): HousePlan = read(PLAN) { it.decode(HousePlan.serializer()) }

    override suspend fun setPlan(plan: HousePlan): HousePlan =
        guarded {
            // Encoded in here, so that a NaN is a fault in this client like any other.
            val body = HubJson.encodeToJsonElement(HousePlan.serializer(), plan).jsonObject
            write(Method.PUT, PLAN, body) { it.decode(HousePlan.serializer()) }
        }

    override suspend fun accounts(): List<Account> = read(USERS) { it.decode(AccountList.serializer()).users }

    override suspend fun createAccount(
        username: String,
        role: ManagedRole,
    ): Account =
        write(
            Method.POST,
            USERS,
            buildJsonObject {
                put("username", username)
                put("role", role.wire)
            },
        ) { it.decode(Account.serializer()) }

    override suspend fun changeAccount(
        username: String,
        change: AccountChange,
    ): Account =
        write(
            Method.PATCH,
            USERS + username,
            buildJsonObject {
                change.role?.let { put("role", it.wire) }
                change.disabled?.let { put("disabled", it) }
            },
        ) { it.decode(Account.serializer()) }

    override suspend fun deleteAccount(username: String) {
        write(Method.DELETE, USERS + username, null) {}
    }

    override suspend fun issueInvitation(username: String): Invitation =
        write(Method.POST, USERS + username + INVITATION, null) { it.decode(Invitation.serializer()) }

    override suspend fun revokeInvitation(username: String) {
        write(Method.DELETE, USERS + username + INVITATION, null) {}
    }

    /**
     * A read, asked again if it failed in a way that might pass.
     *
     * At most twice more, a second and then two apart, as in the web client. A
     * session refused is not asked again: the hub counts each refusal against
     * this address and locks it out after a few.
     */
    private suspend fun <T> read(
        path: List<String>,
        decode: (Reply) -> T,
    ): T =
        guarded {
            for (pause in RETRY_DELAYS) {
                try {
                    return@guarded decode(transport.send(Method.GET, address.url(path), null, token))
                } catch (e: HubException) {
                    if (!e.kind.worthRetrying) throw e
                }
                delay(pause)
            }
            decode(transport.send(Method.GET, address.url(path), null, token))
        }

    /** A write, sent once. See [Transport.send]. */
    private suspend fun <T> write(
        method: Method,
        path: List<String>,
        body: JsonObject?,
        decode: (Reply) -> T,
    ): T = guarded { decode(transport.send(method, address.url(path), body, token)) }

    /**
     * Hold every call to one failure type, so the app has one thing to catch.
     *
     * Anything else thrown in here is a fault in this client, and says so.
     * Cancellation passes untouched: it is the caller's own doing.
     */
    private suspend fun <T> guarded(block: suspend () -> T): T =
        try {
            block()
        } catch (e: HubException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw HubException(HubErrorKind.UNEXPECTED, "fault in the hub client", cause = e)
        }

    private companion object {
        val SESSION = listOf("v1", "session")
        val APP_DESCRIPTION = listOf("app", "android.json")
        val APP_FILE = listOf("app", "pihome.apk")
        val RELAYS = listOf("v1", "relays")
        val USERS = listOf("v1", "users")
        val EVENTS = listOf("v1", "events")
        val PLAN = listOf("v1", "plan")
        const val INVITATION = "invitation"
        const val AUTOMATIC = "automatic"
        const val LIMIT = "limit"
        val RETRY_DELAYS = listOf(1.seconds, 2.seconds)
    }
}

private fun <T> Reply.decode(deserializer: DeserializationStrategy<T>): T = parse { HubJson.decodeFromString(deserializer, it) }

/** Read a successful reply with [read], or raise [HubErrorKind.UNREADABLE]. */
private fun <T> Reply.parse(read: (String) -> T): T {
    val text = body ?: throw HubException(HubErrorKind.UNREADABLE, "${url.encodedPath} sent no body", status)
    return try {
        read(text)
    } catch (cause: IllegalArgumentException) {
        // Serialization's own failures are among these, and so is a model
        // refusing a value it was built with.
        throw HubException(HubErrorKind.UNREADABLE, "${url.encodedPath} sent a reply of the wrong shape", status, cause)
    }
}

/** A session just opened: who it is from the body, and the token from the cookie. */
private fun Reply.signedIn(): SignedIn {
    val session = decode(Session.serializer())
    val cookie =
        Cookie.parseAll(url, headers).lastOrNull { it.name == SESSION_COOKIE && it.value.isNotBlank() }
            ?: throw HubException(HubErrorKind.UNREADABLE, "${url.encodedPath} set no session cookie", status)
    return SignedIn(session, SessionToken(cookie.value))
}

@Serializable
private class RelayList(
    val relays: List<Relay>,
)

@Serializable
private class SensorList(
    val sensors: List<JsonObject>,
)

@Serializable
private class DeviceList(
    val devices: List<Device>,
)

@Serializable
private class RuleList(
    val rules: List<AutomationRule>,
)

@Serializable
private class AccountList(
    val users: List<Account>,
)

@Serializable
private class Health(
    val status: String,
)
