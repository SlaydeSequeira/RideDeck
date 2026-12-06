package com.example.myapplication.modules.instruments

import android.os.BatteryManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the clock's battery drawing shows the charger at work. */
class ClockChargingTest {

    @Test
    fun chargingCountsWhetherOrNotThePhoneSaysWhatItIsPluggedInto() {
        assertTrue(clockCharging(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_PLUGGED_USB))
        assertTrue(clockCharging(BatteryManager.BATTERY_STATUS_CHARGING, 0))
    }

    @Test
    fun fullCountsOnlyWhilePluggedIn() {
        assertTrue(clockCharging(BatteryManager.BATTERY_STATUS_FULL, BatteryManager.BATTERY_PLUGGED_AC))
        // Some phones go on saying "full" after the cable comes out at 100%.
        assertFalse(clockCharging(BatteryManager.BATTERY_STATUS_FULL, 0))
    }

    /** A weak bike socket can leave the phone running down with the cable in: no bolt then. */
    @Test
    fun pluggedInButRunningDownIsNotCharging() {
        assertFalse(clockCharging(BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_PLUGGED_USB))
        assertFalse(clockCharging(BatteryManager.BATTERY_STATUS_NOT_CHARGING, BatteryManager.BATTERY_PLUGGED_USB))
        assertFalse(clockCharging(BatteryManager.BATTERY_STATUS_UNKNOWN, 0))
    }
}
