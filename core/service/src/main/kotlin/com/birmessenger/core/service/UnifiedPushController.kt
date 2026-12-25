package com.birmessenger.core.service

import android.content.Context
import org.unifiedpush.android.connector.UnifiedPush

/**
 * Strictly optional UnifiedPush enhancement. BirMessenger never requires a distributor or FCM.
 */
class UnifiedPushController(
    private val context: Context,
) {
    fun availableDistributors(): List<String> =
        runCatching { UnifiedPush.getDistributors(context.applicationContext) }
            .getOrDefault(emptyList())

    fun savedDistributor(): String? =
        runCatching { UnifiedPush.getSavedDistributor(context.applicationContext) }
            .getOrNull()

    fun enableWithDistributor(
        distributor: String,
        instance: String = DEFAULT_INSTANCE,
    ) {
        UnifiedPush.saveDistributor(context.applicationContext, distributor)
        UnifiedPush.register(context.applicationContext, instance)
    }

    fun disable(instance: String = DEFAULT_INSTANCE) {
        runCatching { UnifiedPush.unregister(context.applicationContext, instance) }
        runCatching { UnifiedPush.removeDistributor(context.applicationContext) }
    }

    companion object {
        const val DEFAULT_INSTANCE = "birmessenger-default"
    }
}
