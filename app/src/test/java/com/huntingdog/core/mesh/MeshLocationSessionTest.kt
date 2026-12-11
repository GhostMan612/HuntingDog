// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.*
import org.junit.Test

class MeshLocationSessionTest {
    private val now = 1_800_000_000_000L // 2027-01-15T08:00:00Z
    private val config = MeshLocationSessionConfig(
        updateIntervalMillis = 10_000L,
        batterySaverIntervalMillis = 60_000L,
        memberStaleAfterMillis = 120_000L,
        idleAfterMillis = 30 * 60_000L
    )

    private fun bytes(seed: Int): ByteArray = ByteArray(32) { ((seed + it) and 0xFF).toByte() }

    private fun coordinatorInvite(expiresAt: Long = now + 3_600_000) = MeshInvitePayload(
        inviteId = bytes(1),
        invitorPublicKey = bytes(101),
        invitorName = "Glenn",
        projectName = "North Stand",
        expiresAtMillis = expiresAt,
        role = MeshInviteRole.COORDINATOR
    )

    private fun memberInvite() = coordinatorInvite().copy(role = MeshInviteRole.MEMBER)

    private fun ownerSession(): Pair<MeshLocationSession, String> {
        val session = MeshLocationSession()
        val url = session.startAsOwner("owner-peer", "Glenn", coordinatorInvite(), config, now)
        return session to url
    }

    @Test fun ownerStartReturnsFragmentSecretInviteUrl() {
        val (session, url) = ownerSession()
        assertTrue(url.startsWith("huntingdog://invite#"))
        assertEquals(MeshLocationSession.State.Active(isOwner = true), session.state)
        assertEquals("North Stand", session.session?.name)
        assertEquals("owner-peer", session.session?.ownerPeerId)
        assertEquals(url, session.session?.inviteUrl)
    }

    @Test fun startRequiresCoordinatorInvite() {
        val session = MeshLocationSession()
        assertThrows(IllegalArgumentException::class.java) {
            session.startAsOwner("owner-peer", "Glenn", memberInvite(), config, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            session.startAsOwner("owner-peer", "Glenn", coordinatorInvite(now - 1), config, now)
        }
    }

    @Test fun memberJoinsFromInviteUrl() {
        val (_, url) = ownerSession()
        val member = MeshLocationSession()
        member.joinAsMember(url, "member-peer", "Leona", config, now)
        assertEquals(MeshLocationSession.State.Active(isOwner = false), member.state)
        assertEquals("North Stand", member.session?.name)
        // The owner is the one known member at join time, keyed by the
        // hex of the invitor key, with the coordinator role.
        val ownerId = bytes(101).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        assertEquals(ownerId, member.session?.ownerPeerId)
        assertEquals(MeshInviteRole.COORDINATOR, member.members[ownerId]?.role)
    }

    @Test fun blockedInviteCannotJoin() {
        val (_, url) = ownerSession()
        val blocked = MeshInvite.buildInviteUrl(coordinatorInvite().copy(role = MeshInviteRole.BLOCKED))
        val member = MeshLocationSession()
        assertThrows(IllegalArgumentException::class.java) {
            member.joinAsMember(blocked, "member-peer", "Leona", config, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            member.joinAsMember(url, "member-peer", "Leona", config, now + 3_600_001)
        }
    }

    @Test fun ownerAdmitsUpToNineOthers() {
        val (session, _) = ownerSession()
        for (i in 1..9) {
            assertTrue(session.recordMemberJoined("peer-$i", "Member $i", MeshInviteRole.MEMBER, now))
        }
        assertFalse("tenth member must be refused", session.recordMemberJoined("peer-10", "Member 10", MeshInviteRole.MEMBER, now))
        assertFalse("duplicate member must be refused", session.recordMemberJoined("peer-1", "Member 1", MeshInviteRole.MEMBER, now))
        assertEquals(9, session.members.size)
    }

    @Test fun updateIntervalSwitchesWithBatterySaver() {
        val (session, _) = ownerSession()
        assertEquals(10_000L, session.currentUpdateIntervalMillis())
        assertTrue("first broadcast is always due", session.isUpdateDue(now))
        assertTrue(session.broadcastLocationIfDue("owner-peer", 47.0, -95.0, 5f, now))
        assertFalse("second broadcast inside the interval is not due", session.isUpdateDue(now + 9_999))
        assertTrue(session.isUpdateDue(now + 10_000))
        session.setBatterySaver(true)
        assertEquals(60_000L, session.currentUpdateIntervalMillis())
        assertFalse("battery saver stretches the interval", session.isUpdateDue(now + 10_000))
        assertTrue(session.isUpdateDue(now + 60_000))
    }

    @Test fun idleNudgeFiresOncePerEpisodeAndResetsOnActivity() {
        val (session, _) = ownerSession()
        assertEquals(MeshLocationSession.IdleCheck.NotIdle, session.checkIdle(now + 29 * 60_000))
        val idle = session.checkIdle(now + 30 * 60_000)
        assertTrue(idle is MeshLocationSession.IdleCheck.Idle)
        assertTrue((idle as MeshLocationSession.IdleCheck.Idle).nudgeText.contains("alone for a while"))
        assertEquals(MeshLocationSession.IdleCheck.NotIdle, session.checkIdle(now + 31 * 60_000))
        // A member joins and is seen: the episode resets.
        session.recordMemberJoined("peer-1", "Member 1", MeshInviteRole.MEMBER, now + 31 * 60_000)
        assertEquals(MeshLocationSession.IdleCheck.NotIdle, session.checkIdle(now + 31 * 60_000))
        assertEquals(
            MeshLocationSession.MembershipCheck.InSessionWithPeers(1),
            session.membership(now + 31 * 60_000)
        )
        // The member goes stale and the idle clock runs out again: a
        // fresh nudge fires.
        assertTrue(session.checkIdle(now + 31 * 60_000 + 30 * 60_000) is MeshLocationSession.IdleCheck.Idle)
    }

    @Test fun membershipReportsAloneWhenNobodyElseIsOnline() {
        val (session, _) = ownerSession()
        assertEquals(MeshLocationSession.MembershipCheck.AloneInSession, session.membership(now))
        val fresh = MeshLocationSession()
        assertEquals(MeshLocationSession.MembershipCheck.NotInSession, fresh.membership(now))
    }

    @Test fun endSessionStopsEveryone() {
        val (owner, _) = ownerSession()
        owner.recordMemberJoined("peer-1", "Member 1", MeshInviteRole.MEMBER, now)
        var broadcast: MeshSessionEndedNotice? = null
        val ownerWithCallback = MeshLocationSession(
            MeshLocationSession.Callbacks(broadcastSessionEnded = { broadcast = it })
        )
        ownerWithCallback.startAsOwner("owner-peer", "Glenn", coordinatorInvite(), config, now)
        val notice = ownerWithCallback.endSession("owner-peer", now + 1_000)
        assertEquals(notice, broadcast)
        assertEquals(
            MeshLocationSession.State.Ended(endedByPeerId = "owner-peer", endedAtMillis = now + 1_000),
            ownerWithCallback.state
        )
        assertFalse(ownerWithCallback.isUpdateDue(now + 1_000))

        // A member that receives the notice stops sharing too.
        val (_, url) = ownerSession()
        val member = MeshLocationSession()
        member.joinAsMember(url, "member-peer", "Leona", config, now)
        assertTrue(member.onRemoteSessionEnded(notice))
        assertEquals(
            MeshLocationSession.State.Ended(endedByPeerId = "owner-peer", endedAtMillis = now + 1_000),
            member.state
        )
        assertFalse(member.isUpdateDue(now + 1_000))
        assertFalse("a notice for another session is ignored",
            member.onRemoteSessionEnded(notice.copy(sessionId = "other")))
    }

    @Test fun memberLeavesButOwnerEnds() {
        val (_, url) = ownerSession()
        val member = MeshLocationSession()
        member.joinAsMember(url, "member-peer", "Leona", config, now)
        member.leaveSession(now + 1_000)
        assertEquals(MeshLocationSession.State.NoSession, member.state)
        assertNull(member.session)

        val (owner, _) = ownerSession()
        assertThrows(IllegalArgumentException::class.java) { owner.leaveSession(now) }
        val memberOnly = MeshLocationSession()
        memberOnly.joinAsMember(url, "member-peer", "Leona", config, now)
        assertThrows(IllegalArgumentException::class.java) { memberOnly.endSession("member-peer", now) }
    }

    @Test fun locationUpdatesOnlyFromAdmittedMembers() {
        val (session, _) = ownerSession()
        val stranger = MeshLocationUpdate("stranger", 47.0, -95.0, 5f, now)
        assertFalse(session.recordMemberLocation(stranger, now))
        session.recordMemberJoined("peer-1", "Member 1", MeshInviteRole.MEMBER, now)
        val known = MeshLocationUpdate("peer-1", 47.0, -95.0, 5f, now)
        assertTrue(session.recordMemberLocation(known, now))
        val own = MeshLocationUpdate("owner-peer", 47.0, -95.0, 5f, now)
        assertFalse("own location is never recorded as a member update", session.recordMemberLocation(own, now))
    }

    @Test fun configValidation() {
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationSessionConfig(updateIntervalMillis = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationSessionConfig(updateIntervalMillis = 60_000L, batterySaverIntervalMillis = 10_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationSessionConfig(idleAfterMillis = 0)
        }
    }

    @Test fun locationUpdateValidation() {
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationUpdate("peer-1", 91.0, 0.0, 5f, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationUpdate("peer-1", 0.0, 181.0, 5f, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshLocationUpdate("peer-1", 0.0, 0.0, -1f, now)
        }
    }
}
