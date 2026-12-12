// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

/**
 * Mesh-local live-location session.
 *
 * REA wave 3, pattern 8E — the session *UX* of onX Hunt 26.44.0
 * (build 1125, package `onxmaps.hunt`) group location sharing (GLS),
 * reimagined as mesh-local. Ideas-only fresh reimplementation
 * (proprietary app, no source copied, no decompiled code used).
 *
 * What is stolen from onX GLS (session UX only):
 * - a named group with an owner-held invite (QR code / link);
 * - a per-session battery-saver update interval;
 * - idle-session detection with a nudge ("you've been in this session
 *   alone for a while");
 * - end-session-means-everyone-stops as the session lifecycle.
 *
 * What is NOT copied — the onX server session is the anti-pattern:
 * - there is no server, no server session, and no server role model.
 *   Membership lives only on the mesh: the owner holds a fragment-secret
 *   invite link built by [MeshInvite] (merged PR #46, C5), the invitee
 *   presents it over BLE / Wi-Fi Direct, and the owner admits them.
 *   The only "role" is the one already carried in that invite
 *   ([MeshInviteRole] coordinator / member); nothing is enforced by a
 *   server, and no location ever leaves the mesh.
 * - there is no car / watch surface here; the session is the phone mesh.
 *
 * The machine is pure Kotlin and holds no timers and no transport: the
 * caller drives it from the location clock ([isUpdateDue] /
 * [nextUpdateDueMillis]) and from mesh events ([recordMemberLocation],
 * [onRemoteSessionEnded]), and the transport work is injected through
 * [Callbacks] so the machine stays unit-testable without radios.
 * The QR / link join itself is [MeshInvite] — this file does not rebuild
 * it; [joinAsMember] only parses the invite URL the owner shared.
 */
class MeshLocationSession(
    private val callbacks: Callbacks = Callbacks()
) {
    companion object {
        /** onX GLS invites up to 9 others; the mesh-local cap is the same:
         * the owner plus at most 9 members. */
        const val MAX_OTHER_MEMBERS = 9

        /** Copy for the idle nudge, after the onX wording. The UI may
         * render its own copy; this is the default text. */
        const val IDLE_NUDGE_TEXT =
            "You've been in this session alone for a while. " +
                "Invite others to join, or end the session if you're done."
    }

    /** Transport hooks. Defaults are no-ops so the machine can be driven
     * synchronously in tests; a real transport supplies them. */
    class Callbacks(
        /** Broadcast one location update to every session member. */
        val broadcastLocation: (MeshLocationUpdate) -> Unit = {},
        /** Broadcast the end-of-session notice to every session member. */
        val broadcastSessionEnded: (MeshSessionEndedNotice) -> Unit = {},
        /** A member left the session (not an end); the owner may relay it. */
        val broadcastMemberLeft: (peerId: String) -> Unit = {}
    )

    sealed interface State {
        /** No session exists on this device. */
        data object NoSession : State

        /** A live session. [isOwner] is true on the device that started
         * it; members see false. */
        data class Active(val isOwner: Boolean) : State

        /** The session ended (locally ended, or an owner's end notice was
         * received). Location sharing has stopped for everyone. */
        data class Ended(val endedByPeerId: String, val endedAtMillis: Long) : State
    }

    var state: State = State.NoSession
        private set

    /** The session, once started or joined. Null outside [State.Active]
     * and [State.Ended]. */
    var session: MeshLocationSessionInfo? = null
        private set

    /** Members other than the local peer, keyed by peer id. Empty for the
     * owner until someone joins, and for a member until a location or
     * presence event arrives from another member. */
    val members: Map<String, MeshSessionMember>
        get() = membersMutable.toMap()

    /** Battery saver for this session: location updates drop to
     * [MeshLocationSessionConfig.batterySaverIntervalMillis]. */
    var batterySaver: Boolean = false
        private set

    /** Epoch millis the local peer last broadcast its location, or null
     * if it has not broadcast yet in this session. */
    var lastBroadcastMillis: Long? = null
        private set

    /** The local peer id for this session (owner or member), or null
     * outside a session. Used to ignore our own location updates. */
    var localPeerId: String? = null
        private set

    private val membersMutable = mutableMapOf<String, MeshSessionMember>()
    private var idleNudgeSentAtMillis: Long? = null

    /**
     * Starts a session as its owner. The owner-held invite is the
     * fragment-secret link from [MeshInvite] (PR #46): [invite] must be a
     * coordinator invite that has not expired, and its project name is
     * the session name. [inviteUrl] is what the owner shares (QR / link);
     * joining reuses that link, it is not rebuilt here.
     */
    fun startAsOwner(
        ownerPeerId: String,
        ownerName: String,
        invite: MeshInvitePayload,
        config: MeshLocationSessionConfig = MeshLocationSessionConfig(),
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        check(state == State.NoSession) { "Cannot start a session in state $state" }
        require(ownerPeerId.isNotBlank()) { "Owner peer id must not be blank" }
        require(invite.role == MeshInviteRole.COORDINATOR) {
            "A session invite must grant the coordinator role"
        }
        require(!invite.isExpired(nowMillis)) { "Invite expired" }
        val inviteUrl = MeshInvite.buildInviteUrl(invite)
        session = MeshLocationSessionInfo(
            sessionId = invite.inviteId.joinToString("") { "%02x".format(it.toInt() and 0xFF) },
            name = invite.projectName,
            ownerPeerId = ownerPeerId,
            ownerName = ownerName,
            inviteUrl = inviteUrl,
            config = config,
            startedAtMillis = nowMillis
        )
        membersMutable.clear()
        idleNudgeSentAtMillis = null
        lastBroadcastMillis = null
        localPeerId = ownerPeerId
        state = State.Active(isOwner = true)
        return inviteUrl
    }

    /**
     * Joins a session as a member from the owner's invite URL (QR scan or
     * link). The URL is parsed by [MeshInvite.parseInviteUrl]; the invite
     * must not be expired and must grant member or coordinator. The
     * caller still has to present the invite to the owner over the mesh —
     * this only records the local join; the owner admits the member via
     * [recordMemberJoined].
     */
    fun joinAsMember(
        inviteUrl: String,
        localPeerId: String,
        displayName: String,
        config: MeshLocationSessionConfig = MeshLocationSessionConfig(),
        nowMillis: Long = System.currentTimeMillis()
    ) {
        check(state == State.NoSession) { "Cannot join a session in state $state" }
        require(localPeerId.isNotBlank()) { "Local peer id must not be blank" }
        val invite = MeshInvite.parseInviteUrl(inviteUrl, nowMillis)
        require(invite.role != MeshInviteRole.BLOCKED) {
            "Invite grants no session role"
        }
        // The owner's peer id on the mesh is the hex of their invite key —
        // the invite carries no separate peer id.
        val ownerPeerId = invite.invitorPublicKey.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        session = MeshLocationSessionInfo(
            sessionId = invite.inviteId.joinToString("") { "%02x".format(it.toInt() and 0xFF) },
            name = invite.projectName,
            ownerPeerId = ownerPeerId,
            ownerName = invite.invitorName,
            inviteUrl = inviteUrl,
            config = config,
            startedAtMillis = nowMillis
        )
        membersMutable.clear()
        // The owner is the one known member at join time.
        membersMutable[ownerPeerId] = MeshSessionMember(
            peerId = ownerPeerId,
            displayName = invite.invitorName,
            role = MeshInviteRole.COORDINATOR,
            joinedAtMillis = nowMillis,
            lastSeenMillis = nowMillis
        )
        idleNudgeSentAtMillis = null
        lastBroadcastMillis = null
        this.localPeerId = localPeerId
        state = State.Active(isOwner = false)
    }

    /**
     * Owner-side admission: a peer that presented a valid invite joins.
     * Returns false when the session is full (owner + [MAX_OTHER_MEMBERS])
     * or the peer is already a member; the caller must not admit them.
     */
    fun recordMemberJoined(
        peerId: String,
        displayName: String,
        role: MeshInviteRole,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        check(state is State.Active) { "Cannot admit a member in state $state" }
        require((state as State.Active).isOwner) { "Only the session owner admits members" }
        if (membersMutable.containsKey(peerId)) return false
        if (membersMutable.size >= MAX_OTHER_MEMBERS) return false
        membersMutable[peerId] = MeshSessionMember(
            peerId = peerId,
            displayName = displayName,
            role = role,
            joinedAtMillis = nowMillis,
            lastSeenMillis = nowMillis
        )
        idleNudgeSentAtMillis = null
        return true
    }

    /**
     * Records a location update from a session member. Updates from a
     * peer that is not a member are ignored — only invite-admitted peers
     * share locations. Returns true when the update was accepted.
     */
    fun recordMemberLocation(update: MeshLocationUpdate, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (session == null) return false
        if (state !is State.Active) return false
        if (update.peerId == localPeerId) return false
        val member = membersMutable[update.peerId] ?: return false
        membersMutable[update.peerId] = member.copy(lastSeenMillis = nowMillis)
        idleNudgeSentAtMillis = null
        return true
    }

    /** Marks a member seen (presence heartbeat without a location). */
    fun noteMemberSeen(peerId: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (state !is State.Active) return false
        val member = membersMutable[peerId] ?: return false
        membersMutable[peerId] = member.copy(lastSeenMillis = nowMillis)
        idleNudgeSentAtMillis = null
        return true
    }

    /** A member left the session on their own; the session continues for
     * everyone else. The owner relays the leave so other members drop
     * them too. Ending the session is [endSession], not this. */
    fun recordMemberLeft(peerId: String) {
        if (state !is State.Active) return
        if (membersMutable.remove(peerId) != null && (state as State.Active).isOwner) {
            callbacks.broadcastMemberLeft(peerId)
        }
    }

    /** The local peer leaves the session. Only the local peer stops
     * sharing; the session continues for everyone else. The owner cannot
     * leave — the owner ends the session ([endSession]). */
    fun leaveSession(nowMillis: Long = System.currentTimeMillis()) {
        check(state is State.Active) { "Cannot leave a session in state $state" }
        require(!(state as State.Active).isOwner) {
            "The session owner ends the session instead of leaving it"
        }
        callbacks.broadcastMemberLeft(requireNotNull(localPeerId))
        stopSharingLocally()
        session = null
        membersMutable.clear()
        state = State.NoSession
    }

    /**
     * Ends the session. End-session-means-everyone-stops: the end notice
     * is broadcast to all members, and every member that receives it
     * ([onRemoteSessionEnded]) stops sharing and moves to [State.Ended].
     * Only the owner ends a session; a member leaves ([leaveSession]).
     */
    fun endSession(
        localPeerId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): MeshSessionEndedNotice {
        check(state is State.Active) { "Cannot end a session in state $state" }
        require((state as State.Active).isOwner) { "Only the session owner can end the session" }
        val info = requireNotNull(session)
        val notice = MeshSessionEndedNotice(
            sessionId = info.sessionId,
            endedByPeerId = localPeerId,
            endedAtMillis = nowMillis
        )
        callbacks.broadcastSessionEnded(notice)
        stopSharingLocally()
        state = State.Ended(endedByPeerId = localPeerId, endedAtMillis = nowMillis)
        return notice
    }

    /**
     * A member receives the owner's end notice: sharing stops for this
     * device too, and the session moves to [State.Ended]. A notice for a
     * different session id is ignored.
     */
    fun onRemoteSessionEnded(notice: MeshSessionEndedNotice): Boolean {
        val info = session ?: return false
        if (notice.sessionId != info.sessionId) return false
        if (state !is State.Active) return false
        stopSharingLocally()
        state = State.Ended(endedByPeerId = notice.endedByPeerId, endedAtMillis = notice.endedAtMillis)
        return true
    }

    /** Battery saver for this session: updates drop to the configured
     * battery-saver interval. Per-session, not global. */
    fun setBatterySaver(enabled: Boolean) {
        batterySaver = enabled
    }

    /** The interval this session currently broadcasts at: the normal
     * interval, or the battery-saver interval when battery saver is on. */
    fun currentUpdateIntervalMillis(): Long {
        val config = requireNotNull(session).config
        return if (batterySaver) config.batterySaverIntervalMillis else config.updateIntervalMillis
    }

    /** True when the local peer should broadcast its location now: the
     * first broadcast is always due, then once the current interval has
     * elapsed since the last broadcast. */
    fun isUpdateDue(nowMillis: Long): Boolean {
        if (state !is State.Active) return false
        val last = lastBroadcastMillis ?: return true
        return nowMillis - last >= currentUpdateIntervalMillis()
    }

    /** Epoch millis the next location broadcast is due, or null when no
     * session is active. */
    fun nextUpdateDueMillis(): Long? {
        if (state !is State.Active) return null
        val last = lastBroadcastMillis ?: return System.currentTimeMillis()
        return last + currentUpdateIntervalMillis()
    }

    /**
     * Broadcasts the local peer's location if an update is due. Returns
     * true when a broadcast was sent. The caller supplies the fix; the
     * session only decides the timing.
     */
    fun broadcastLocationIfDue(
        localPeerId: String,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isUpdateDue(nowMillis)) return false
        val update = MeshLocationUpdate(
            peerId = localPeerId,
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyMeters,
            timestampMillis = nowMillis
        )
        callbacks.broadcastLocation(update)
        lastBroadcastMillis = nowMillis
        return true
    }

    /**
     * Mesh-local analogue of onX's membership detection: is this device
     * in a session, and is anyone else in it with us?
     */
    fun membership(nowMillis: Long): MembershipCheck {
        val info = session ?: return MembershipCheck.NotInSession
        if (state !is State.Active) return MembershipCheck.NotInSession
        val othersOnline = membersMutable.values.count { it.isOnline(nowMillis, info.config.memberStaleAfterMillis) }
        return if (othersOnline == 0) MembershipCheck.AloneInSession else MembershipCheck.InSessionWithPeers(othersOnline)
    }

    /**
     * Idle detection: the session is idle when it is active and no other
     * member has been seen within the stale window for at least
     * [MeshLocationSessionConfig.idleAfterMillis]. Returns [IdleCheck.Idle]
     * once per idle episode — the nudge is not repeated until another
     * member is seen again (which resets the episode).
     */
    fun checkIdle(nowMillis: Long): IdleCheck {
        if (state !is State.Active) return IdleCheck.NotIdle
        val info = requireNotNull(session)
        val anyOtherOnline = membersMutable.values.any { it.isOnline(nowMillis, info.config.memberStaleAfterMillis) }
        if (anyOtherOnline) {
            idleNudgeSentAtMillis = null
            return IdleCheck.NotIdle
        }
        if (idleNudgeSentAtMillis != null) return IdleCheck.NotIdle
        val lastSeenAny = membersMutable.values.maxOfOrNull { it.lastSeenMillis } ?: info.startedAtMillis
        if (nowMillis - lastSeenAny < info.config.idleAfterMillis) return IdleCheck.NotIdle
        idleNudgeSentAtMillis = nowMillis
        return IdleCheck.Idle(nudgeText = IDLE_NUDGE_TEXT, idleSinceMillis = lastSeenAny)
    }

    private fun stopSharingLocally() {
        lastBroadcastMillis = null
        idleNudgeSentAtMillis = null
        localPeerId = null
        membersMutable.clear()
    }

    sealed interface MembershipCheck {
        data object NotInSession : MembershipCheck
        data object AloneInSession : MembershipCheck
        data class InSessionWithPeers(val otherMembersOnline: Int) : MembershipCheck
    }

    sealed interface IdleCheck {
        data object NotIdle : IdleCheck
        data class Idle(val nudgeText: String, val idleSinceMillis: Long) : IdleCheck
    }
}

/**
 * Per-session timing. Defaults: a location every 10 s normally, every
 * 60 s with battery saver on ("reduces your location updates to about
 * every N seconds" in the onX copy — here the interval is exact, not
 * approximate); a member is stale after 2 min unseen; a session with no
 * other member seen for 30 min is idle.
 */
data class MeshLocationSessionConfig(
    val updateIntervalMillis: Long = 10_000L,
    val batterySaverIntervalMillis: Long = 60_000L,
    val memberStaleAfterMillis: Long = 120_000L,
    val idleAfterMillis: Long = 30 * 60_000L
) {
    init {
        require(updateIntervalMillis > 0) { "Update interval must be positive" }
        require(batterySaverIntervalMillis >= updateIntervalMillis) {
            "Battery-saver interval must not be shorter than the normal interval"
        }
        require(memberStaleAfterMillis > 0) { "Member staleness window must be positive" }
        require(idleAfterMillis > 0) { "Idle threshold must be positive" }
    }
}

/** A mesh-local live-location session: name, owner, the invite link that
 * admits members, and the timing that governs it. The session id is the
 * hex of the owner's invite id — the invite *is* the session. */
data class MeshLocationSessionInfo(
    val sessionId: String,
    val name: String,
    val ownerPeerId: String,
    val ownerName: String,
    val inviteUrl: String,
    val config: MeshLocationSessionConfig,
    val startedAtMillis: Long
) {
    init {
        require(sessionId.isNotBlank()) { "Session id must not be blank" }
        require(name.isNotBlank() && name.length <= 64 && name.none(Char::isISOControl)) {
            "Invalid session name"
        }
    }
}

/** One member of a mesh-local session. The role is the one granted by
 * the #46 invite ([MeshInviteRole]) — a mesh-local admission, not a
 * server role model. [lastSeenMillis] is the last location or presence
 * event from this member; [isOnline] is derived from it, never stored. */
data class MeshSessionMember(
    val peerId: String,
    val displayName: String,
    val role: MeshInviteRole,
    val joinedAtMillis: Long,
    val lastSeenMillis: Long
) {
    fun isOnline(nowMillis: Long, staleAfterMillis: Long): Boolean =
        nowMillis - lastSeenMillis < staleAfterMillis
}

/** One shared location fix inside a session. Latitude / longitude are
 * WGS-84 degrees; [accuracyMeters] is the fix's 68% horizontal accuracy
 * radius, or 0 when unknown. */
data class MeshLocationUpdate(
    val peerId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMillis: Long
) {
    init {
        require(peerId.isNotBlank()) { "Location update peer id must not be blank" }
        require(latitude in -90.0..90.0) { "Latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "Longitude out of range: $longitude" }
        require(accuracyMeters >= 0) { "Accuracy must not be negative" }
    }
}

/** The owner's end-of-session notice, broadcast to every member.
 * Receiving it stops sharing for that member too — end-session-means-
 * everyone-stops. */
data class MeshSessionEndedNotice(
    val sessionId: String,
    val endedByPeerId: String,
    val endedAtMillis: Long
)
