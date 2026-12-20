package app.camdeck.spotify

import org.junit.Assert.*
import org.junit.Test

class SpotifySetupTest {
    private val client = "0123456789abcdef0123456789abcdef"
    private val empty = SetupInputs(false, "", false, false, 0)
    private val installed = empty.copy(spotifyInstalled = true)
    private val registered = installed.copy(clientId = client)
    private val signedIn = registered.copy(signedIn = true)
    private val hasDevice = signedIn.copy(deviceChosen = true)
    private val complete = hasDevice.copy(approvedCount = 1)

    @Test fun validatesOnlyTrimmedLowerCaseHexClientIds() {
        val cases = listOf(
            client to true,
            "  $client \n" to true,
            client.dropLast(1) to false,
            (client + "0") to false,
            client.uppercase() to false,
            (client.dropLast(1) + "g") to false,
            "" to false,
            "   " to false,
            (client.take(16) + " " + client.drop(17)) to false,
        )
        for ((input, expected) in cases) assertEquals(input, expected, SpotifySetup.isClientId(input))
    }

    @Test fun startsWithAppInstallation() = assertEquals(SetupStep.APP_INSTALLED, SpotifySetup.next(empty))
    @Test fun registrationFollowsInstallation() = assertEquals(SetupStep.REGISTER, SpotifySetup.next(installed))
    @Test fun signInFollowsValidClientId() = assertEquals(SetupStep.SIGN_IN, SpotifySetup.next(registered))
    @Test fun deviceChoiceFollowsSignIn() = assertEquals(SetupStep.DEVICE, SpotifySetup.next(signedIn))
    @Test fun artistApprovalFollowsDeviceChoice() = assertEquals(SetupStep.ARTISTS, SpotifySetup.next(hasDevice))
    @Test fun testActionFollowsAllPrerequisites() = assertEquals(SetupStep.DONE, SpotifySetup.next(complete))

    @Test fun registrationAndClientIdAreDoneTogether() {
        assertEquals(emptySet<SetupStep>(), SpotifySetup.done(empty))
        assertEquals(setOf(SetupStep.APP_INSTALLED, SetupStep.REGISTER, SetupStep.CLIENT_ID), SpotifySetup.done(registered))
        assertEquals(SetupStep.entries.filter { it != SetupStep.DONE }.toSet(), SpotifySetup.done(complete))
        val partial = complete.copy(clientId = "invalid")
        assertEquals(setOf(SetupStep.APP_INSTALLED, SetupStep.SIGN_IN, SetupStep.DEVICE, SetupStep.ARTISTS), SpotifySetup.done(partial))
        assertEquals(SetupStep.REGISTER, SpotifySetup.next(partial))
        assertEquals(SetupStep.ARTISTS, SpotifySetup.next(complete.copy(approvedCount = -1)))
    }

    @Test fun everyProblemHasItsFixedHelpSentence() {
        val sentences = listOf(
            "",
            "You cancelled the sign-in. Press Sign in to try again.",
            "Spotify doesn't recognise that Client ID. Copy it again from your app's Settings page.",
            "Spotify says this account hasn't been added to your app. In the dashboard open your app → Settings → User Management and add this account's email, then press Sign in again.",
            "Spotify Premium is needed.",
            "Open the Spotify app on this tablet, play a song once, pause it, then try again.",
            "Spotify is busy. Try again in a moment.",
            "Can't reach Spotify. Check the Wi-Fi.",
            "Spotify needs you to sign in again.",
        )
        assertEquals(sentences, Problem.entries.map(SpotifySetup::helpFor))
        assertTrue(Problem.entries.filter { it != Problem.NONE }.all { SpotifySetup.helpFor(it).isNotBlank() })
    }

    @Test fun mapsHttpAnswersWithoutExposingTheirBodies() {
        val cases = listOf(
            Triple("token", -1, "invalid_grant") to Problem.NETWORK,
            Triple("devices", -1, "") to Problem.NETWORK,
            Triple("play", 429, "") to Problem.BUSY,
            Triple("token", 429, "invalid_client") to Problem.BUSY,
            Triple("token", 400, """{"error":"invalid_client"}""") to Problem.BAD_CLIENT,
            Triple("token", 401, "invalid_client") to Problem.BAD_CLIENT,
            Triple("token", 400, "invalid_grant") to Problem.LOGIN_EXPIRED,
            Triple("devices", 403, "") to Problem.NOT_REGISTERED,
            Triple("play", 403, "") to Problem.NO_PREMIUM,
            Triple("play", 404, "") to Problem.NO_DEVICE,
            Triple("token", 200, "") to Problem.NONE,
            Triple("devices", 200, "") to Problem.NONE,
            Triple("play", 204, "") to Problem.NONE,
            Triple("devices", 404, "") to Problem.NONE,
            Triple("token", 403, "invalid_client") to Problem.NONE,
            Triple("play", 400, "invalid_grant") to Problem.NONE,
            Triple("unknown", 403, "") to Problem.NONE,
        )
        for ((answer, expected) in cases) {
            val (where, code, body) = answer
            assertEquals("$where $code", expected, SpotifySetup.problemFromCode(where, code, body))
        }
    }
}
