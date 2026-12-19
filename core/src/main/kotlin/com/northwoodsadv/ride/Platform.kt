package com.northwoodsadv.ride

/** Platform specific services supplied by the Android / desktop launchers. */
interface Platform {
    /** True on phones/tablets: shows on-screen controls and enables tilt steering. */
    val isTouchDevice: Boolean

    /** Short vibration for crashes / hard landings, where supported. */
    fun vibrate(millis: Int) {}
}
