package app.shilex.android.ui

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPermissionManagerTest {

    private fun baseSignals(sdkInt: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE) = PermissionSignals(
        accessibility = AccessibilityState.Active,
        microphoneGranted = true,
        notificationsGranted = true,
        notificationsRuntimeGranted = true,
        backgroundRestricted = false,
        wakeWordAvailable = true,
        wakeWordEnabled = true,
        batteryUnrestricted = true,
        screenCaptureActive = true,
        contactsGranted = true,
        calendarGranted = true,
        overlayAllowed = true,
        sdkInt = sdkInt,
        exactAlarmsAllowed = true,
    )

    @Test
    fun allGrantedOnAndroid14ReportsAllReady() {
        val items = evaluateSmartPermissions(baseSignals(sdkInt = 34))
        val summary = summarizeSmartPermissions(items)

        assertEquals(10, summary.total)
        assertEquals(10, summary.granted)
        assertEquals(0, summary.missing)
        assertEquals(0, summary.optionalOrSetup)
        assertTrue(summary.allRequiredGranted)
        assertTrue(summary.allGranted)
        assertNull(nextGuidedPermission(items, preferredId = null, skippedIds = emptySet(), includeOptional = true))
    }

    @Test
    fun accessibilityStatesMapToGreenYellowAndRed() {
        val active = evaluateSmartPermissions(baseSignals().copy(accessibility = AccessibilityState.Active))
            .first { it.id == ManagedPermissionId.Accessibility }
        val connecting = evaluateSmartPermissions(baseSignals().copy(accessibility = AccessibilityState.Connecting))
            .first { it.id == ManagedPermissionId.Accessibility }
        val off = evaluateSmartPermissions(baseSignals().copy(accessibility = AccessibilityState.Off))
            .first { it.id == ManagedPermissionId.Accessibility }

        assertEquals(PermissionStatus.Granted, active.status)
        assertEquals(PermissionStatus.OptionalOrSetup, connecting.status)
        assertTrue(connecting.isConnecting)
        assertEquals(PermissionStatus.Missing, off.status)
    }

    @Test
    fun afterAccessibilityEnabledGuidesMissingRequiredOneByOne() {
        val signals = baseSignals().copy(
            accessibility = AccessibilityState.Active,
            microphoneGranted = false,
            notificationsGranted = false,
            notificationsRuntimeGranted = false,
            batteryUnrestricted = false,
            contactsGranted = false,
        )
        val step1Items = evaluateSmartPermissions(signals)
        assertEquals(
            ManagedPermissionId.Microphone,
            nextGuidedPermission(step1Items, preferredId = null, skippedIds = emptySet(), includeOptional = false),
        )

        val step2Items = evaluateSmartPermissions(signals.copy(microphoneGranted = true))
        assertEquals(
            ManagedPermissionId.Notifications,
            nextGuidedPermission(step2Items, preferredId = ManagedPermissionId.Microphone, skippedIds = emptySet(), includeOptional = false),
        )

        val doneRequiredItems = evaluateSmartPermissions(
            signals.copy(microphoneGranted = true, notificationsGranted = true, notificationsRuntimeGranted = true),
        )
        val summary = summarizeSmartPermissions(doneRequiredItems)
        assertTrue(summary.allRequiredGranted)
        assertEquals(2, summary.optionalOrSetup)
        assertNull(nextGuidedPermission(doneRequiredItems, preferredId = ManagedPermissionId.Notifications, skippedIds = emptySet(), includeOptional = false))
        assertEquals(
            ManagedPermissionId.BatteryOptimization,
            nextGuidedPermission(doneRequiredItems, preferredId = null, skippedIds = emptySet(), includeOptional = true),
        )
    }

    @Test
    fun backgroundServiceReflectsRestrictionMicDependencyAndWakeToggle() {
        val restricted = evaluateSmartPermissions(baseSignals().copy(backgroundRestricted = true))
            .first { it.id == ManagedPermissionId.BackgroundService }
        assertEquals(PermissionStatus.Missing, restricted.status)

        val needsMic = evaluateSmartPermissions(baseSignals().copy(microphoneGranted = false))
            .first { it.id == ManagedPermissionId.BackgroundService }
        assertEquals(PermissionStatus.OptionalOrSetup, needsMic.status)
        assertTrue(needsMic.needsMicFirst)

        val wakeOff = evaluateSmartPermissions(baseSignals().copy(wakeWordAvailable = true, wakeWordEnabled = false))
            .first { it.id == ManagedPermissionId.BackgroundService }
        assertEquals(PermissionStatus.OptionalOrSetup, wakeOff.status)
        assertTrue(wakeOff.canEnableWakeDirectly)

        val noWakeEngine = evaluateSmartPermissions(baseSignals().copy(wakeWordAvailable = false, wakeWordEnabled = false))
            .first { it.id == ManagedPermissionId.BackgroundService }
        assertEquals(PermissionStatus.Granted, noWakeEngine.status)
    }

    @Test
    fun notificationsMasterToggleOffWithRuntimeGrantRoutesToSettings() {
        val items = evaluateSmartPermissions(
            baseSignals(sdkInt = 34).copy(notificationsGranted = false, notificationsRuntimeGranted = true),
        )
        val notifications = items.first { it.id == ManagedPermissionId.Notifications }
        assertEquals(PermissionStatus.Missing, notifications.status)
        assertNull(notifications.runtimePermission)
    }

    @Test
    fun exactAlarmsOmittedBeforeAndroid12() {
        val itemsApi30 = evaluateSmartPermissions(baseSignals(sdkInt = 30))
        assertFalse(itemsApi30.any { it.id == ManagedPermissionId.ExactAlarms })
    }

    @Test
    fun skippedItemIsBypassedUntilCleared() {
        val items = evaluateSmartPermissions(baseSignals().copy(microphoneGranted = false, notificationsGranted = false))
        assertEquals(
            ManagedPermissionId.Notifications,
            nextGuidedPermission(
                items = items,
                preferredId = ManagedPermissionId.Microphone,
                skippedIds = setOf(ManagedPermissionId.Microphone),
                includeOptional = false,
            ),
        )
    }

    @Test
    fun revokedRequiredPermissionClearsReadyState() {
        val items = evaluateSmartPermissions(baseSignals().copy(microphoneGranted = false))
        val summary = summarizeSmartPermissions(items)
        assertFalse(summary.allRequiredGranted)
        assertEquals(ManagedPermissionId.Microphone, nextGuidedPermission(items, null, emptySet(), false))
    }

    @Test
    fun screenCaptureReflectsActiveProjectionSessionAndStaysOptional() {
        val inactiveItems = evaluateSmartPermissions(baseSignals().copy(screenCaptureActive = false))
        val inactiveScreen = inactiveItems.first { it.id == ManagedPermissionId.ScreenCapture }
        assertEquals(PermissionStatus.OptionalOrSetup, inactiveScreen.status)
        assertEquals(PermissionTier.Optional, inactiveScreen.tier)
        assertTrue(summarizeSmartPermissions(inactiveItems).allRequiredGranted)

        val activeItems = evaluateSmartPermissions(baseSignals().copy(screenCaptureActive = true))
        val activeScreen = activeItems.first { it.id == ManagedPermissionId.ScreenCapture }
        assertEquals(PermissionStatus.Granted, activeScreen.status)
    }
}
