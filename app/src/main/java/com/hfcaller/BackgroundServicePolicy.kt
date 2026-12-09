package com.hfcaller

/** A session update must not stop an already-running receiver. */
internal enum class BackgroundServiceAction { START, KEEP, STOP }

internal object BackgroundServicePolicy {
    fun action(receivingEnabled: Boolean, serviceRunning: Boolean): BackgroundServiceAction = when {
        !receivingEnabled -> BackgroundServiceAction.STOP
        serviceRunning -> BackgroundServiceAction.KEEP
        else -> BackgroundServiceAction.START
    }
}
