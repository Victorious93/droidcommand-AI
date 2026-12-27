package ai.droidcommand.app.deviceconnect

import ai.droidcommand.config.SecretsVault
import ai.droidcommand.deviceconnect.continuity.ContinuityCodec
import ai.droidcommand.deviceconnect.continuity.ContinuitySnapshot
import ai.droidcommand.deviceconnect.continuity.ContinuityStore

/** Continuity trust and grant snapshot in the encrypted vault. Never plaintext. */
class VaultContinuityStore(private val vault: SecretsVault) : ContinuityStore {
    @Synchronized
    override fun load(): ContinuitySnapshot {
        val raw = vault.getSecret(ContinuityCodec.STORE_ID) ?: return ContinuitySnapshot()
        return ContinuityCodec.decode(raw) ?: ContinuitySnapshot()
    }

    @Synchronized
    override fun save(snapshot: ContinuitySnapshot) {
        vault.putSecret(ContinuityCodec.STORE_ID, ContinuityCodec.encode(snapshot))
    }
}
