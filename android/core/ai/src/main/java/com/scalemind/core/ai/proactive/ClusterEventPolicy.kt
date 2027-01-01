package com.scalemind.core.ai.proactive

/**
 * Logical top-level UI clusters of ScaleMind AI used to isolate proactive popups
 * and telemetry beeps per context, while allowing [ASSISTANT] contextual access.
 */
enum class AppCluster {
    ASSISTANT,
    COCKPIT,
    BARISTA,
    COMMERCE,
    LIBRARY,
}

/**
 * Single source of truth governing which proactive events/cards/beeps are allowed
 * on each cluster:
 * - Price / unknown-item prediction popups (`ObjectPlaced`, `PRICE`, `UNKNOWN_ITEM`)
 *   are STRICTLY isolated to [AppCluster.COMMERCE] (Niaga).
 * - Critical thermal safety alerts ALWAYS cross every cluster.
 * - [AppCluster.LIBRARY] is a calm reading/archive cluster with no non-critical popups
 *   or telemetry beeps.
 * - [AppCluster.BARISTA] suppresses non-critical price/container popups and telemetry beeps
 *   so delicate pour-over and espresso extractions stay uninterrupted.
 * - [AppCluster.ASSISTANT] receives contextual vessel/drift/recipe hints without
 *   spamming auto price popups while doing coffee/recipe/general queries.
 */
object ClusterEventPolicy {

    fun isCardAllowed(cluster: AppCluster, kind: String, isCritical: Boolean): Boolean {
        if (isCritical) return true
        return when (cluster) {
            AppCluster.COMMERCE -> kind == "PRICE" || kind == "UNKNOWN_ITEM" ||
                kind == "CONTAINER" || kind == "LEARN_CONTAINER"
            AppCluster.COCKPIT -> kind == "CONTAINER" || kind == "LEARN_CONTAINER" || kind == "DRIFT"
            AppCluster.BARISTA -> false
            AppCluster.ASSISTANT -> kind == "CONTAINER" || kind == "LEARN_CONTAINER" ||
                kind == "DRIFT" || kind == "RECIPE"
            AppCluster.LIBRARY -> false
        }
    }

    fun isEventAllowed(cluster: AppCluster, event: ProactiveEvent): Boolean = when (event) {
        is ProactiveEvent.ThermalChange ->
            event.level == ThermalLevel.CRITICAL ||
                cluster == AppCluster.ASSISTANT ||
                cluster == AppCluster.COCKPIT
        is ProactiveEvent.ObjectPlaced -> cluster == AppCluster.COMMERCE
        is ProactiveEvent.ContainerDetected,
        is ProactiveEvent.ContainerLearnSuggestion,
        is ProactiveEvent.ObjectRemoved -> cluster != AppCluster.LIBRARY && cluster != AppCluster.BARISTA
        is ProactiveEvent.ZeroDriftWarning -> cluster == AppCluster.COCKPIT || cluster == AppCluster.ASSISTANT
        is ProactiveEvent.RecipeHint -> cluster == AppCluster.ASSISTANT
    }

    fun shouldPlayTelemetryBeep(cluster: AppCluster): Boolean =
        cluster != AppCluster.LIBRARY && cluster != AppCluster.BARISTA
}
