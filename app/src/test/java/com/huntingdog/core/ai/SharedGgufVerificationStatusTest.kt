// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.

package com.huntingdog.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the per-model SHA-256 display status (Part B.1):
 * the row always names the verification state explicitly, and never shows
 * a model as verified when it is not. FAILED and INDEX_CATALOG_MISMATCH
 * only ever come from the Part C verifier — a scan alone must not claim
 * a file failed verification.
 */
class SharedGgufVerificationStatusTest {

    private fun info(
        verified: Boolean = false,
        recognized: Boolean = true,
        sha256: String = "a".repeat(64)
    ) = SharedModelInfo(
        file = "model.gguf", name = "Model", arch = "qwen3", quant = "Q4_K_M",
        paramsB = 0.8, paramsSource = "header", bytes = 596_000_000,
        sha256 = sha256, verified = verified, source = SharedModelSource.BOTH,
        recognized = recognized
    )

    @Test fun verifiedFileShowsVerified() {
        assertEquals(
            SharedVerificationState.VERIFIED,
            SharedGgufVerificationStatus.statusFor(info(verified = true))
        )
    }

    @Test fun knownHashWithoutVerificationShowsUnverified() {
        assertEquals(
            SharedVerificationState.UNVERIFIED,
            SharedGgufVerificationStatus.statusFor(info(verified = false))
        )
    }

    @Test fun unrecognizedFileShowsUnrecognizedEvenWhenVerifiedFlagIsSet() {
        // A file whose header did not parse is never trusted, whatever the
        // index claims about it.
        assertEquals(
            SharedVerificationState.UNRECOGNIZED,
            SharedGgufVerificationStatus.statusFor(info(verified = true, recognized = false))
        )
    }

    @Test fun unhashableFileShowsUnhashable() {
        assertEquals(
            SharedVerificationState.UNHASHABLE,
            SharedGgufVerificationStatus.statusFor(info(sha256 = ""))
        )
        assertEquals(
            SharedVerificationState.UNHASHABLE,
            SharedGgufVerificationStatus.statusFor(info(sha256 = "not-a-hash"))
        )
    }

    @Test fun shortShaTruncatesToTwelveHexDigits() {
        assertEquals("a1b2c3d4e5f6", SharedGgufVerificationStatus.shortSha256("a1b2c3d4e5f6" + "0".repeat(52)))
        assertEquals("", SharedGgufVerificationStatus.shortSha256(""))
    }
}
