package app.camdeck.kiosk

/** Decisions about kiosk mode and getting back to CamDeck. No Android in here, so every rule can be tested. */
object KioskPolicy {
    /** The Tapo app (TP-Link Tapo). The cameras are watched in Tapo too, so Tapo has to be allowed to run when kiosk lock-task mode is on. */
    const val TAPO_PACKAGE = "com.tplink.iot"

    /**
     * The packages that may run in lock-task mode: CamDeck and Tapo. Before this only CamDeck was allowed, so with the device-owner kiosk
     * on, Tapo could not be started at all. A package that isn't installed is simply never started.
     */
    fun lockTaskPackages(own: String): List<String> = listOf(own, TAPO_PACKAGE).distinct()

    /**
     * Why CamDeck can't bring itself back after another app (Tapo, a browser) was in front, or null when it can. Android only lets an
     * app open its own screen from the background when it has "Display over other apps", is the device owner or is the Home app, so
     * with none of the three the auto-return silently does nothing and the tablet stays in the other app. Nothing to say when the
     * auto-return is switched off on purpose.
     */
    fun returnProblem(autoReturn: Boolean, overlay: Boolean, owner: Boolean, home: Boolean): String? {
        if (!autoReturn || overlay || owner || home) return null
        return "After another app such as Tapo, CamDeck can't open itself again. Turn on \"Display over other apps\" for CamDeck (Settings \u2192 Always on)."
    }
}
