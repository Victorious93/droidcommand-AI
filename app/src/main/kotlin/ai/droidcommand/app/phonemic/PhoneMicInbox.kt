package ai.droidcommand.app.phonemic

import ai.droidcommand.phonemic.MicOfferInbox

/**
 * The one in-memory slot where a PC's microphone offer (delivered over fleet messaging) waits for the owner.
 * Process-wide on purpose: the fleet worker fills it, [PhoneMicSection] shows it. It is never persisted, so the
 * one-time secret in the offer disappears when the process ends.
 */
object PhoneMicInbox {
    val inbox = MicOfferInbox()
}
