// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Fragment-secret mesh invite links with role + expiry.
 *
 * DESIGN PORT — the invite *design* is ported from @comapeo/core
 * (MIT License, Copyright 2022, Digital Democracy), core `main` e49475d,
 * `src/invite/invite-urls.js` and `src/invite/invite-state-machine.js`.
 * No CoMapeo code was copied: that code is JavaScript/TypeScript for a
 * Node/React-Native runtime and there is nothing to drop into Kotlin.
 * This file is a clean-room Kotlin implementation of the design:
 *
 * - a versioned invite payload with single-letter parameters
 *   (`i` invite id, `d` invitor public key, `n` invitor name,
 *   `p` project name, `e` expiry, `r` role, `v` version);
 * - 32-byte keys encoded Crockford Base32;
 * - the invite carries a role (coordinator / member / blocked) and an
 *   expiry, so the invite itself — not a later round-trip — decides
 *   what the invitee may do and for how long;
 * - the secret parameters live in the URL fragment (`#`), so they are
 *   never sent to any server when the link is opened;
 * - accept / reject is a state machine on the invitee side, with a
 *   live cancel listener.
 *
 * The CoMapeo mobile shell screens (GPL-3.0) were NOT used.
 *
 * HuntingDog adaptation: the "swarm public key" of the CoMapeo design is
 * the invitor's 32-byte public key, and the "project name" is the name of
 * the shared pack / project the invitee is joining. The invite page is a
 * HuntingDog deep link (`huntingdog://invite`) rather than a hosted web
 * page, so the link never touches a server at all; [parseInviteUrl]
 * accepts any base URL and reads only the fragment.
 */
object MeshInvite {

    /** Current invite payload version. Checked first on parse, so a future
     * version may change any other part of the link. */
    const val URL_VERSION = "1"

    /** Default base for built invite links. The secret lives after the `#`;
     * nothing before it identifies the invite. */
    const val DEFAULT_INVITE_PAGE = "huntingdog://invite"

    /** Maximum invite URL length, in characters. */
    const val MAX_URL_CHARS = 4096

    /** Single-letter fragment parameter names (CoMapeo design). */
    const val PARAM_INVITE_ID = "i"
    const val PARAM_INVITOR_KEY = "d"
    const val PARAM_INVITOR_NAME = "n"
    const val PARAM_PROJECT_NAME = "p"
    const val PARAM_EXPIRES_AT = "e"
    const val PARAM_ROLE = "r"
    const val PARAM_VERSION = "v"

    fun buildInviteUrl(invite: MeshInvitePayload, baseUrl: String = DEFAULT_INVITE_PAGE): String {
        require(baseUrl.isNotBlank() && !baseUrl.contains('#')) { "Invite base URL must not contain a fragment" }
        val params = linkedMapOf(
            PARAM_INVITE_ID to CrockfordBase32.encode(invite.inviteId),
            PARAM_INVITOR_KEY to CrockfordBase32.encode(invite.invitorPublicKey),
            PARAM_INVITOR_NAME to invite.invitorName,
            PARAM_PROJECT_NAME to invite.projectName,
            PARAM_EXPIRES_AT to (invite.expiresAtMillis / 1000).toString(),
            PARAM_ROLE to invite.role.code,
            PARAM_VERSION to URL_VERSION
        )
        val fragment = params.entries.joinToString("&") { (key, value) ->
            "$key=${encodeValue(value)}"
        }
        return "$baseUrl#$fragment"
    }

    /**
     * Parses an invite URL, reading the secret parameters from the `#`
     * fragment only. Parameters in the query string are ignored, so a link
     * that leaks the secret into the query is rejected as incomplete.
     * Throws [IllegalArgumentException] for a missing fragment, a missing
     * or unknown version, a missing parameter, a malformed key or role, or
     * an invite that has already expired at [nowMillis] (unless
     * [enforceExpiry] is false).
     */
    fun parseInviteUrl(
        url: String,
        nowMillis: Long = System.currentTimeMillis(),
        enforceExpiry: Boolean = true
    ): MeshInvitePayload {
        val clean = url.trim()
        require(clean.length <= MAX_URL_CHARS) { "Invite URL is oversized" }
        val hashIndex = clean.indexOf('#')
        require(hashIndex >= 0) { "Invite URL has no fragment; the invite secret must live after '#'" }
        require(hashIndex == clean.lastIndexOf('#')) { "Invite URL has more than one fragment marker" }
        val fragment = clean.substring(hashIndex + 1)
        require(fragment.isNotEmpty()) { "Invite URL fragment is empty" }

        val params = parseFragment(fragment)

        // Version is checked first so a future version can change any other
        // part of the link.
        val version = params[PARAM_VERSION]
            ?: throw IllegalArgumentException("Missing invite URL parameter: $PARAM_VERSION")
        require(version == URL_VERSION) {
            "Unsupported invite URL version: $version (expected $URL_VERSION)"
        }

        val inviteId = decodeKeyParam(params, PARAM_INVITE_ID)
        val invitorKey = decodeKeyParam(params, PARAM_INVITOR_KEY)
        val invitorName = requiredParam(params, PARAM_INVITOR_NAME)
        val projectName = requiredParam(params, PARAM_PROJECT_NAME)
        val expiresAtSeconds = requiredParam(params, PARAM_EXPIRES_AT).toLongOrNull()
            ?: throw IllegalArgumentException("Invalid invite URL expiry parameter: ${params[PARAM_EXPIRES_AT]}")
        val roleCode = requiredParam(params, PARAM_ROLE)
        val role = MeshInviteRole.fromCode(roleCode)
            ?: throw IllegalArgumentException("Invalid invite URL role: $roleCode")

        val invite = MeshInvitePayload(
            inviteId = inviteId,
            invitorPublicKey = invitorKey,
            invitorName = invitorName,
            projectName = projectName,
            expiresAtMillis = expiresAtSeconds * 1000,
            role = role
        )
        require(!enforceExpiry || !invite.isExpired(nowMillis)) { "Invite expired" }
        return invite
    }

    private fun parseFragment(fragment: String): Map<String, String> {
        val params = linkedMapOf<String, String>()
        for (pair in fragment.split('&')) {
            if (pair.isEmpty()) continue
            val equals = pair.indexOf('=')
            require(equals > 0) { "Malformed invite URL fragment parameter: $pair" }
            val key = pair.substring(0, equals)
            val value = decodeValue(pair.substring(equals + 1))
            require(!params.containsKey(key)) { "Duplicate invite URL parameter: $key" }
            params[key] = value
        }
        return params
    }

    private fun requiredParam(params: Map<String, String>, name: String): String =
        params[name] ?: throw IllegalArgumentException("Missing invite URL parameter: $name")

    private fun decodeKeyParam(params: Map<String, String>, name: String): ByteArray {
        val encoded = requiredParam(params, name)
        val decoded = try {
            CrockfordBase32.decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid invite URL key parameter: $name")
        }
        require(decoded.size == 32) {
            "Invalid invite URL key parameter: $name (decoded to ${decoded.size} bytes, expected 32)"
        }
        return decoded
    }

    private fun encodeValue(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun decodeValue(value: String): String =
        URLDecoder.decode(value, Charsets.UTF_8.name())
}

/** Role granted by an invite, carried in the invite itself. Single-letter
 * codes match the CoMapeo design (`c` coordinator, `m` member,
 * `b` blocked). */
enum class MeshInviteRole(val code: String) {
    COORDINATOR("c"),
    MEMBER("m"),
    BLOCKED("b");

    companion object {
        fun fromCode(code: String): MeshInviteRole? = entries.firstOrNull { it.code == code }
    }
}

/** A mesh invite: who sent it, what it grants, and when it stops working.
 * Both keys are exactly 32 bytes. Names are 1..64 characters, no control
 * characters. [expiresAtMillis] is epoch milliseconds; it is carried in
 * the URL as whole seconds. */
data class MeshInvitePayload(
    val inviteId: ByteArray,
    val invitorPublicKey: ByteArray,
    val invitorName: String,
    val projectName: String,
    val expiresAtMillis: Long,
    val role: MeshInviteRole
) {
    init {
        require(inviteId.size == 32) { "Invite id must be 32 bytes" }
        require(invitorPublicKey.size == 32) { "Invitor public key must be 32 bytes" }
        require(invitorName.isNotBlank() && invitorName.length <= 64 && invitorName.none(Char::isISOControl)) {
            "Invalid invitor name"
        }
        require(projectName.isNotBlank() && projectName.length <= 64 && projectName.none(Char::isISOControl)) {
            "Invalid project name"
        }
        require(expiresAtMillis > 0) { "Invite expiry must be a positive epoch-millis timestamp" }
    }

    fun isExpired(nowMillis: Long): Boolean = nowMillis >= expiresAtMillis

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshInvitePayload) return false
        return inviteId.contentEquals(other.inviteId) &&
            invitorPublicKey.contentEquals(other.invitorPublicKey) &&
            invitorName == other.invitorName &&
            projectName == other.projectName &&
            expiresAtMillis == other.expiresAtMillis &&
            role == other.role
    }

    override fun hashCode(): Int {
        var result = inviteId.contentHashCode()
        result = 31 * result + invitorPublicKey.contentHashCode()
        result = 31 * result + invitorName.hashCode()
        result = 31 * result + projectName.hashCode()
        result = 31 * result + expiresAtMillis.hashCode()
        result = 31 * result + role.hashCode()
        return result
    }

    override fun toString(): String =
        "MeshInvitePayload(inviteId=${inviteId.joinToString("") { "%02x".format(it.toInt() and 0xFF) }}, " +
            "invitorName=$invitorName, projectName=$projectName, " +
            "expiresAtMillis=$expiresAtMillis, role=$role)"
}

/**
 * Crockford Base32 (RFC 4648 alphabet without I, L, O, U), implemented
 * from the Crockford spec — not copied from any library. 32 bytes encode
 * to 52 characters. Decoding is case-insensitive and accepts the
 * Crockford aliases I/L as 1 and O as 0. Non-zero trailing pad bits are
 * rejected.
 */
object CrockfordBase32 {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private val DECODE: Map<Char, Int> = buildMap {
        ALPHABET.forEachIndexed { index, char -> put(char, index) }
        // Crockford decoding aliases.
        put('I', 1); put('i', 1)
        put('L', 1); put('l', 1)
        put('O', 0); put('o', 0)
        ALPHABET.forEachIndexed { index, char -> put(char.lowercaseChar(), index) }
    }

    fun encode(bytes: ByteArray): String {
        require(bytes.isNotEmpty()) { "Cannot encode an empty byte array" }
        val out = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                out.append(ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            out.append(ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return out.toString()
    }

    fun decode(value: String): ByteArray {
        require(value.isNotEmpty()) { "Cannot decode an empty string" }
        val out = ArrayList<Byte>(value.length * 5 / 8 + 1)
        var buffer = 0
        var bitsLeft = 0
        for (char in value) {
            val digit = DECODE[char]
                ?: throw IllegalArgumentException("Invalid Crockford Base32 character: $char")
            buffer = (buffer shl 5) or digit
            bitsLeft += 5
            while (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer shr bitsLeft) and 0xFF).toByte())
            }
        }
        // Any leftover bits are padding and must be zero.
        require(bitsLeft == 0 || (buffer and ((1 shl bitsLeft) - 1)) == 0) {
            "Invalid Crockford Base32 padding"
        }
        return out.toByteArray()
    }
}

/** The invitee's answer to an invite, sent back to the invitor. */
enum class MeshInviteDecision {
    ACCEPT,
    REJECT,
    ALREADY
}

/**
 * Accept / reject state machine for one received invite, ported in design
 * from the CoMapeo invite state machine (`src/invite/invite-state-machine.js`).
 * States: pending → responding (accept / reject / already) → joining
 * (awaiting details → adding project) → joined; cancel is reachable from
 * pending, responding, and joining.awaitingDetails and notifies every
 * registered cancel listener the moment it happens. The machine is pure
 * Kotlin: the transport work (sending the response, receiving project
 * details, adding the project) is injected through [Callbacks] so the
 * machine itself stays unit-testable without a mesh.
 *
 * Timeouts follow the CoMapeo design: 45 s to receive project details
 * after accepting, 5 min to add the project once details arrive. They
 * are enforced by the caller via [receiveDetailsDeadlineMillis] /
 * [addProjectDeadlineMillis] and [checkTimeouts]; the machine holds no
 * timers of its own.
 */
class MeshInviteStateMachine(
    val invite: MeshInvitePayload,
    private val callbacks: Callbacks = Callbacks()
) {
    companion object {
        const val RECEIVE_PROJECT_DETAILS_TIMEOUT_MS = 45_000L
        const val ADD_PROJECT_TIMEOUT_MS = 300_000L
    }

    /** Transport hooks. Defaults are no-ops so the machine can be driven
     * synchronously in tests; a real transport supplies them. */
    class Callbacks(
        val sendResponse: (MeshInviteDecision) -> Unit = {},
        val addProject: (projectDetails: String) -> String = { "" }
    )

    sealed interface State {
        data object Pending : State
        data object RespondingAccept : State
        data object RespondingReject : State
        data object RespondingAlready : State
        data object JoiningAwaitingDetails : State
        data object JoiningAddingProject : State
        data object Canceled : State
        data object Rejected : State
        data object RespondedAlready : State
        data object Joined : State
        data class Error(val error: Throwable) : State
    }

    var state: State = State.Pending
        private set

    /** Project id once the invite has been joined, null otherwise. */
    var projectId: String? = null
        private set

    /** Absolute deadline (epoch millis) for receiving project details once
     * accepted; null outside the awaiting-details state. */
    var receiveDetailsDeadlineMillis: Long? = null
        private set

    /** Absolute deadline (epoch millis) for adding the project once details
     * arrive; null outside the adding-project state. */
    var addProjectDeadlineMillis: Long? = null
        private set

    private val cancelListeners = mutableSetOf<() -> Unit>()

    /** Registers a live cancel listener, invoked exactly once when the
     * invite is canceled. Returns a handle that removes it. */
    fun addCancelListener(listener: () -> Unit): () -> Unit {
        cancelListeners.add(listener)
        return { cancelListeners.remove(listener) }
    }

    fun accept(nowMillis: Long = System.currentTimeMillis()) {
        check(state == State.Pending) { "Cannot accept an invite in state $state" }
        require(!invite.isExpired(nowMillis)) { "Invite expired" }
        state = State.RespondingAccept
        try {
            callbacks.sendResponse(MeshInviteDecision.ACCEPT)
        } catch (failure: Throwable) {
            fail(failure)
            return
        }
        state = State.JoiningAwaitingDetails
        receiveDetailsDeadlineMillis = nowMillis + RECEIVE_PROJECT_DETAILS_TIMEOUT_MS
    }

    fun reject() {
        check(state == State.Pending) { "Cannot reject an invite in state $state" }
        state = State.RespondingReject
        try {
            callbacks.sendResponse(MeshInviteDecision.REJECT)
        } catch (failure: Throwable) {
            fail(failure)
            return
        }
        state = State.Rejected
    }

    /** Already in the project: tells the invitor, without re-joining. */
    fun alreadyInProject() {
        check(state == State.Pending) { "Cannot answer already-in-project in state $state" }
        state = State.RespondingAlready
        try {
            callbacks.sendResponse(MeshInviteDecision.ALREADY)
        } catch (failure: Throwable) {
            fail(failure)
            return
        }
        state = State.RespondedAlready
    }

    /**
     * Cancels a pending, responding, or joining invite. Reaches the
     * canceled state from pending, responding, or awaiting-details; a
     * project that is already being added cannot be canceled this way.
     * Every registered cancel listener is notified, exactly once.
     */
    fun cancel() {
        when (state) {
            State.Pending, State.RespondingAccept, State.RespondingReject,
            State.RespondingAlready, State.JoiningAwaitingDetails -> {
                state = State.Canceled
                receiveDetailsDeadlineMillis = null
                addProjectDeadlineMillis = null
                val listeners = cancelListeners.toList()
                cancelListeners.clear()
                listeners.forEach { it() }
            }
            else -> throw IllegalStateException("Cannot cancel an invite in state $state")
        }
    }

    /**
     * Project details arrived from the invitor (also accepted while the
     * accept response is still in flight — the peer may answer before the
     * send is confirmed). Moves to adding the project.
     */
    fun receiveProjectDetails(details: String, nowMillis: Long = System.currentTimeMillis()) {
        check(state == State.JoiningAwaitingDetails || state == State.RespondingAccept) {
            "Cannot receive project details in state $state"
        }
        state = State.JoiningAddingProject
        receiveDetailsDeadlineMillis = null
        addProjectDeadlineMillis = nowMillis + ADD_PROJECT_TIMEOUT_MS
        try {
            projectId = callbacks.addProject(details)
        } catch (failure: Throwable) {
            fail(failure)
            return
        }
        state = State.Joined
        addProjectDeadlineMillis = null
    }

    /** Moves the machine to [State.Error] if a deadline has passed. The
     * caller drives this; the machine holds no timers. Returns true if a
     * timeout fired. */
    fun checkTimeouts(nowMillis: Long): Boolean {
        val receiveDeadline = receiveDetailsDeadlineMillis
        if (state == State.JoiningAwaitingDetails && receiveDeadline != null && nowMillis > receiveDeadline) {
            fail(IllegalStateException("Timed out waiting for project details"))
            return true
        }
        val addDeadline = addProjectDeadlineMillis
        if (state == State.JoiningAddingProject && addDeadline != null && nowMillis > addDeadline) {
            fail(IllegalStateException("Timed out adding project"))
            return true
        }
        return false
    }

    private fun fail(error: Throwable) {
        state = State.Error(error)
        receiveDetailsDeadlineMillis = null
        addProjectDeadlineMillis = null
    }
}
