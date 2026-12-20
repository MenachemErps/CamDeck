package app.camdeck.spotify

/** The setup rows in their display order; DONE is the final test action, not a completed row. */
enum class SetupStep { APP_INSTALLED, REGISTER, CLIENT_ID, SIGN_IN, DEVICE, ARTISTS, DONE }

/** The guide's observed inputs: no progress flags need to be saved. */
data class SetupInputs(
    val spotifyInstalled: Boolean,
    val clientId: String,
    val signedIn: Boolean,
    val deviceChosen: Boolean,
    val approvedCount: Int,
)

/** The only kinds of setup problems exposed to the screen, never raw network answers. */
enum class Problem { NONE, CANCELLED, BAD_CLIENT, NOT_REGISTERED, NO_PREMIUM, NO_DEVICE, BUSY, NETWORK, LOGIN_EXPIRED }

/** Pure setup decisions shared by the settings and guide. Never accesses Android, storage or the network. */
object SpotifySetup {
    private val CLIENT_ID = Regex("^[0-9a-f]{32}$")

    /** Accepts exactly 32 lower-case hexadecimal characters after trimming surrounding whitespace. */
    fun isClientId(text: String): Boolean = CLIENT_ID.matches(text.trim())

    /** Derives completed rows from the current inputs, independently of the order they were completed. */
    fun done(i: SetupInputs): Set<SetupStep> = buildSet {
        if (i.spotifyInstalled) add(SetupStep.APP_INSTALLED)
        if (isClientId(i.clientId)) {
            add(SetupStep.REGISTER)
            add(SetupStep.CLIENT_ID)
        }
        if (i.signedIn) add(SetupStep.SIGN_IN)
        if (i.deviceChosen) add(SetupStep.DEVICE)
        if (i.approvedCount > 0) add(SetupStep.ARTISTS)
    }

    /** Highlights the first incomplete row, or the final test action when all six are complete. */
    fun next(i: SetupInputs): SetupStep {
        val complete = done(i)
        return SetupStep.entries.firstOrNull { it !in complete } ?: SetupStep.DONE
    }

    /** Returns only the fixed help sentences in the setup plan (an empty string for NONE). */
    fun helpFor(p: Problem): String = when (p) {
        Problem.NONE -> ""
        Problem.CANCELLED -> "You cancelled the sign-in. Press Sign in to try again."
        Problem.BAD_CLIENT -> "Spotify doesn't recognise that Client ID. Copy it again from your app's Settings page."
        Problem.NOT_REGISTERED -> "Spotify says this account hasn't been added to your app. In the dashboard open your app → Settings → User Management and add this account's email, then press Sign in again."
        Problem.NO_PREMIUM -> "Spotify Premium is needed."
        Problem.NO_DEVICE -> "Open the Spotify app on this tablet, play a song once, pause it, then try again."
        Problem.BUSY -> "Spotify is busy. Try again in a moment."
        Problem.NETWORK -> "Can't reach Spotify. Check the Wi-Fi."
        Problem.LOGIN_EXPIRED -> "Spotify needs you to sign in again."
    }

    /**
     * Maps an HTTP answer from "token", "devices" or "play" to a setup problem. No raw text escapes this function.
     * Network failures and rate limits take precedence over endpoint-specific messages. Never throws.
     */
    fun problemFromCode(where: String, code: Int, body: String): Problem = when {
        code == -1 -> Problem.NETWORK
        code == 429 -> Problem.BUSY
        where == "token" && (code == 400 || code == 401) && body.contains("invalid_client") -> Problem.BAD_CLIENT
        where == "token" && body.contains("invalid_grant") -> Problem.LOGIN_EXPIRED
        where == "devices" && code == 403 -> Problem.NOT_REGISTERED
        where == "play" && code == 403 -> Problem.NO_PREMIUM
        where == "play" && code == 404 -> Problem.NO_DEVICE
        else -> Problem.NONE
    }
}
