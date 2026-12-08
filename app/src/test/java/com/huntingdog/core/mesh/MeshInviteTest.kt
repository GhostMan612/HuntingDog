// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.mesh

import org.junit.Assert.*
import org.junit.Test

class MeshInviteTest {
    private val now = 1_800_000_000_000L // 2027-01-15T08:00:00Z
    private val invite = MeshInvitePayload(
        inviteId = bytes(1),
        invitorPublicKey = bytes(101),
        invitorName = "Glenn",
        projectName = "North Stand",
        expiresAtMillis = now + 3_600_000,
        role = MeshInviteRole.MEMBER
    )

    @Test fun inviteUrlRoundTrips() {
        val url = MeshInvite.buildInviteUrl(invite)
        assertTrue(url.startsWith("huntingdog://invite#"))
        assertEquals(invite, MeshInvite.parseInviteUrl(url, now))
    }

    @Test fun inviteSecretLivesInFragmentNeverInQuery() {
        val url = MeshInvite.buildInviteUrl(invite)
        val hashIndex = url.indexOf('#')
        assertTrue(hashIndex > 0)
        val beforeFragment = url.substring(0, hashIndex)
        // No invite parameter (single-letter keys or the key material)
        // may appear before the fragment.
        for (param in listOf("i=", "d=", "n=", "p=", "e=", "r=", "v=")) {
            assertFalse("param $param leaked before fragment", beforeFragment.contains(param))
        }
        assertFalse(beforeFragment.contains(CrockfordBase32.encode(invite.inviteId)))
        assertFalse(beforeFragment.contains(CrockfordBase32.encode(invite.invitorPublicKey)))
        // A link with the secret in the query instead of the fragment is
        // rejected: parse reads the fragment only.
        val queryLeak = "huntingdog://invite?" + url.substring(hashIndex + 1)
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(queryLeak, now) }
    }

    @Test fun expiredInviteIsRejected() {
        val url = MeshInvite.buildInviteUrl(invite)
        assertTrue(invite.isExpired(now + 3_600_000))
        assertFalse(invite.isExpired(now))
        assertThrows(IllegalArgumentException::class.java) {
            MeshInvite.parseInviteUrl(url, now + 3_600_001)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MeshInvite.parseInviteUrl(url, now + 3_600_000)
        }
    }

    @Test fun rolesRoundTripAndUnknownRoleIsRejected() {
        for (role in MeshInviteRole.entries) {
            val built = MeshInvite.buildInviteUrl(invite.copy(role = role))
            assertEquals(role, MeshInvite.parseInviteUrl(built, now).role)
        }
        val tampered = MeshInvite.buildInviteUrl(invite).replace("r=m", "r=x")
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(tampered, now) }
    }

    @Test fun versionIsCheckedFirst() {
        val noVersion = MeshInvite.buildInviteUrl(invite).replace("&v=1", "")
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(noVersion, now) }
        val wrongVersion = MeshInvite.buildInviteUrl(invite).replace("v=1", "v=2")
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(wrongVersion, now) }
    }

    @Test fun missingParameterAndShortKeyAreRejected() {
        val missingName = MeshInvite.buildInviteUrl(invite).replace("&n=Glenn", "")
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(missingName, now) }
        // Invite id truncated to a 16-byte key.
        val shortKey = MeshInvite.buildInviteUrl(invite)
            .replace(CrockfordBase32.encode(invite.inviteId), CrockfordBase32.encode(ByteArray(16) { 1 }))
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl(shortKey, now) }
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl("huntingdog://invite", now) }
        assertThrows(IllegalArgumentException::class.java) { MeshInvite.parseInviteUrl("not a url", now) }
    }

    @Test fun namesWithSpacesAndSpecialCharactersRoundTrip() {
        val tricky = invite.copy(invitorName = "Glenn & Co.", projectName = "North Stand #2 / Fall")
        val url = MeshInvite.buildInviteUrl(tricky)
        assertEquals(tricky, MeshInvite.parseInviteUrl(url, now))
    }

    @Test fun crockfordBase32RoundTripsThirtyTwoByteKeys() {
        val allBytes = ByteArray(32) { it.toByte() }
        val encoded = CrockfordBase32.encode(allBytes)
        assertEquals(52, encoded.length)
        assertArrayEquals(allBytes, CrockfordBase32.decode(encoded))
        // Case-insensitive, and the Crockford aliases decode.
        assertArrayEquals(allBytes, CrockfordBase32.decode(encoded.lowercase()))
        assertArrayEquals(ByteArray(32), CrockfordBase32.decode("0".repeat(52)))
        assertArrayEquals(ByteArray(32), CrockfordBase32.decode("O".repeat(52)))
        assertThrows(IllegalArgumentException::class.java) { CrockfordBase32.decode("U".repeat(52)) }
        assertThrows(IllegalArgumentException::class.java) { CrockfordBase32.decode("01") } // non-zero pad bits
        assertEquals(1, CrockfordBase32.decode("00").size) // 2 chars -> 1 byte, zero pad bits
    }

    @Test fun qrCodecCarriesInviteInsteadOfRawBlob() {
        val text = QrPinPackCodec.encodeInviteText(invite)
        assertTrue(QrPinPackCodec.isInviteText(text))
        assertEquals(invite, QrPinPackCodec.decodeInviteText(text, now))
        assertThrows(IllegalArgumentException::class.java) { QrPinPackCodec.decodeInviteText(text, now + 3_600_001) }
        // A raw HDM1 pin pack is not an invite, and an invite is not a pack.
        assertFalse(QrPinPackCodec.isInviteText("HDM1.abc"))
        assertThrows(IllegalArgumentException::class.java) { QrPinPackCodec.decodeText(text) }
    }

    @Test fun stateMachineAcceptsAndJoins() {
        val decisions = mutableListOf<MeshInviteDecision>()
        val machine = MeshInviteStateMachine(
            invite,
            MeshInviteStateMachine.Callbacks(
                sendResponse = { decisions.add(it) },
                addProject = { details -> "project-$details" }
            )
        )
        assertEquals(MeshInviteStateMachine.State.Pending, machine.state)
        machine.accept(now)
        assertEquals(MeshInviteDecision.ACCEPT, decisions.single())
        assertEquals(MeshInviteStateMachine.State.JoiningAwaitingDetails, machine.state)
        assertEquals(now + MeshInviteStateMachine.RECEIVE_PROJECT_DETAILS_TIMEOUT_MS, machine.receiveDetailsDeadlineMillis)
        machine.receiveProjectDetails("details", now + 1_000)
        assertEquals(MeshInviteStateMachine.State.Joined, machine.state)
        assertEquals("project-details", machine.projectId)
        assertNull(machine.receiveDetailsDeadlineMillis)
        assertNull(machine.addProjectDeadlineMillis)
    }

    @Test fun stateMachineRejectsAndReportsAlready() {
        val rejected = MeshInviteStateMachine(invite)
        rejected.reject()
        assertEquals(MeshInviteStateMachine.State.Rejected, rejected.state)

        val already = MeshInviteStateMachine(invite)
        already.alreadyInProject()
        assertEquals(MeshInviteStateMachine.State.RespondedAlready, already.state)
    }

    @Test fun cancelListenerFiresExactlyOnceFromPendingAndJoining() {
        var pendingCancels = 0
        val pending = MeshInviteStateMachine(invite)
        pending.addCancelListener { pendingCancels++ }
        pending.cancel()
        assertEquals(MeshInviteStateMachine.State.Canceled, pending.state)
        assertEquals(1, pendingCancels)
        assertThrows(IllegalStateException::class.java) { pending.cancel() }
        assertEquals(1, pendingCancels)

        var joiningCancels = 0
        val joining = MeshInviteStateMachine(invite)
        joining.addCancelListener { joiningCancels++ }
        joining.accept(now)
        joining.cancel()
        assertEquals(MeshInviteStateMachine.State.Canceled, joining.state)
        assertEquals(1, joiningCancels)

        // A removed listener is not notified.
        var removedCancels = 0
        val third = MeshInviteStateMachine(invite)
        val remove = third.addCancelListener { removedCancels++ }
        remove()
        third.cancel()
        assertEquals(0, removedCancels)
    }

    @Test fun stateMachineTimesOutWaitingForDetails() {
        val machine = MeshInviteStateMachine(invite)
        machine.accept(now)
        assertFalse(machine.checkTimeouts(now + 1_000))
        assertTrue(machine.checkTimeouts(now + MeshInviteStateMachine.RECEIVE_PROJECT_DETAILS_TIMEOUT_MS + 1))
        assertTrue(machine.state is MeshInviteStateMachine.State.Error)
    }

    @Test fun stateMachineRejectsExpiredInviteOnAccept() {
        val machine = MeshInviteStateMachine(invite)
        assertThrows(IllegalArgumentException::class.java) { machine.accept(now + 3_600_001) }
        assertEquals(MeshInviteStateMachine.State.Pending, machine.state)
    }

    @Test fun stateMachineSendFailureBecomesError() {
        val machine = MeshInviteStateMachine(
            invite,
            MeshInviteStateMachine.Callbacks(sendResponse = { throw IllegalStateException("no transport") })
        )
        machine.accept(now)
        assertTrue(machine.state is MeshInviteStateMachine.State.Error)
    }

    private fun bytes(start: Int): ByteArray = ByteArray(32) { index -> (start + index).toByte() }
}
