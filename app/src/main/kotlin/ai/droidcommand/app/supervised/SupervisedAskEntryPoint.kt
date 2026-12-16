package ai.droidcommand.app.supervised

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Lets the instrumented screen benchmark ask the model Chat is set to (a cloud key from Settings, or the phone's own
 * model) through the same [SupervisedAsk] supervised control uses. Adds no new capability to the app.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SupervisedAskEntryPoint {
    fun supervisedAsk(): SupervisedAsk
}
