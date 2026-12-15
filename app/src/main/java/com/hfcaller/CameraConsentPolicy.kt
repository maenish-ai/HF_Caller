package com.hfcaller

/** A permission grant is not permission to enable capture in a different or ended call. */
internal object CameraConsentPolicy {
    fun canEnable(requestedSession: String?, currentSession: String?, visible: Boolean,
                  authorized: Boolean, granted: Boolean, mediaActive: Boolean): Boolean =
        !requestedSession.isNullOrBlank() && requestedSession == currentSession &&
            visible && authorized && granted && mediaActive
}
