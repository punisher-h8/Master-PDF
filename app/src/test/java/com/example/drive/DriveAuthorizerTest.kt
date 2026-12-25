package com.example.drive

import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DriveAuthorizerTest {
    private val alice = DriveAccount("alice", "alice@example.com")

    @Test
    fun aToken_isOnlyGivenForTheUserWhoIsSignedIn() = runBlocking {
        val google = FakeAuthorizer()
        var current: DriveAccount? = alice
        val authorizer = SignedInAuthorizer(google) { current }
        assertEquals("token-1", authorizer.token(alice))
        for (other in listOf(null, DriveAccount("bob", "bob@example.com"))) {
            current = other
            try {
                authorizer.token(alice)
                fail()
            } catch (e: DriveSignedOutException) {
                assertFalse(e.isTransient())
            }
        }
        assertEquals(1, google.accounts.size)
        authorizer.clear("token-1")
        assertEquals(listOf("token-1"), google.cleared)
    }

    @Test
    fun failuresOfPlayServices_areToldApart() {
        assertTrue(authorizationFailure(CommonStatusCodes.NETWORK_ERROR).isTransient())
        for (code in listOf(CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT)) {
            assertEquals(DriveProblem.ACCOUNT_MISSING, authorizationFailure(code).driveProblem())
        }
        assertEquals(DriveProblem.NEEDS_PERMISSION, authorizationFailure(CommonStatusCodes.RESOLUTION_REQUIRED).driveProblem())
        assertEquals(DriveProblem.FAILED, authorizationFailure(CommonStatusCodes.DEVELOPER_ERROR).driveProblem())
    }
}
