package com.smartstudy.app.ui.paywall

/**
 * Why the paywall opened.
 *
 * A single generic pitch is wrong when the student did not choose to browse Premium: someone who
 * just hit the free solve limit is helped by a screen that names that limit, not by a sales page
 * that never mentions it. The reason travels as a nav argument, so every entry point can say what
 * actually happened.
 */
enum class PaywallReason {
    /** A deliberate upsell: the dashboard's "See Premium" and the rewarded sheet's CTA. */
    UPGRADE,

    /** The student ran out of free solves — the dashboard quota card or the solver's blocked screen. */
    QUOTA_EXHAUSTED,

    /** A tutor question was asked without [com.smartstudy.core.model.PremiumFeature.AI_TUTOR]. */
    AI_TUTOR,

    /** A card share/export was tapped without
     * [com.smartstudy.core.model.PremiumFeature.FLASHCARD_EXPORT]. */
    FLASHCARD_EXPORT,
}
