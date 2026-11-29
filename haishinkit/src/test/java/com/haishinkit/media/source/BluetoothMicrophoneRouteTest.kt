package com.haishinkit.media.source

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [31])
class BluetoothMicrophoneRouteTest {
    @Test
    @Config(shadows = [CallPriorityManager::class])
    fun finalCloseClearsTheAcceptedRequestEvenWhenItsDeviceIsNotEffective() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadow = shadowOf(manager) as CallPriorityManager
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadow.setAvailableCommunicationDevices(listOf(headset))
        val route = BluetoothMicrophoneRoute(context)
        try {
            // Acceptance may precede effective routing, or a call may temporarily override it.
            shadow.deviceOverridden = true
            route.open()
            assertSame(headset, shadow.requestedDevice)
            assertNull(manager.communicationDevice)
            route.close()
            assertNull(shadow.requestedDevice)
        } finally {
            route.close()
            shadow.deviceOverridden = false
        }
    }

    @Test
    @Config(sdk = [28], shadows = [LegacyScoAudioManager::class])
    @Suppress("DEPRECATION")
    fun priorStickyDisconnectDoesNotCancelANewScoRequest() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        shadowOf(manager).setInputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()))
        val old =
            Intent(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                .putExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
                .putExtra(AudioManager.EXTRA_SCO_AUDIO_PREVIOUS_STATE, AudioManager.SCO_AUDIO_STATE_CONNECTED)
        context.sendStickyBroadcast(old)
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            context.sendBroadcast(old)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).stops)
        } finally {
            route.close()
            context.removeStickyBroadcast(old)
        }
    }

    @Test
    @Config(sdk = [28], shadows = [LegacyScoAudioManager::class])
    @Suppress("DEPRECATION")
    fun aPreexistingScoStateIsNotClearedByOurRequest() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadow = shadowOf(manager) as LegacyScoAudioManager
        shadow.setInputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()))
        manager.isBluetoothScoOn = true
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            assertEquals(1, shadow.starts)
            assertEquals(1, shadow.activeRequests)
            route.close()
            assertEquals(1, shadow.stops)
            assertEquals(0, shadow.activeRequests)
            assertTrue(manager.isBluetoothScoOn)
        } finally {
            route.close()
            manager.isBluetoothScoOn = false
        }
    }

    @Test fun closingEitherOfTwoInputsKeepsTheOtherBluetoothLease() {
        for (closeFirst in listOf(true, false)) {
            val context = RuntimeEnvironment.getApplication()
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
            shadowOf(manager).setAvailableCommunicationDevices(listOf(headset))
            manager.mode = AudioManager.MODE_NORMAL
            val first = BluetoothMicrophoneRoute(context)
            val second = BluetoothMicrophoneRoute(context)
            try {
                first.open()
                second.open()
                (if (closeFirst) first else second).close()
                assertSame(headset, manager.communicationDevice)
                assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
                (if (closeFirst) second else first).close()
                assertNull(manager.communicationDevice)
                assertEquals(AudioManager.MODE_NORMAL, manager.mode)
            } finally {
                first.close()
                second.close()
            }
        }
    }

    @Test
    @Config(shadows = [CallPriorityManager::class])
    fun closeRemovesOurModeRequestWhileACallStillOwnsTheEffectiveMode() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadow = shadowOf(manager) as CallPriorityManager
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadow.setAvailableCommunicationDevices(listOf(headset))
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            shadow.callActive = true
            assertEquals(AudioManager.MODE_IN_CALL, manager.mode)
            route.close()
            assertEquals(AudioManager.MODE_NORMAL, shadow.requestedMode)
            assertEquals(AudioManager.MODE_IN_CALL, manager.mode)
            shadow.callActive = false
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        } finally {
            route.close()
            shadow.callActive = false
        }
    }

    @Test fun anExistingCommunicationModeIsNotClaimedOrRestoredByThisSource() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadowOf(manager).setAvailableCommunicationDevices(listOf(headset))
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            route.close()
            assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
        } finally {
            route.close()
            manager.mode = AudioManager.MODE_NORMAL
        }
    }

    @Test fun aRejectedRouteRestoresModeAndDoesNotLeaveARequest() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadowOf(manager).setAvailableCommunicationDevices(listOf(headset))
        shadowOf(manager).lockCommunicationDevice(true)
        manager.mode = AudioManager.MODE_NORMAL
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            assertNull(manager.communicationDevice)
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        } finally {
            route.close()
            shadowOf(manager).lockCommunicationDevice(false)
        }
    }

    @Test
    @Config(sdk = [28], shadows = [LegacyScoAudioManager::class])
    fun aFailedLegacyScoConnectionReleasesTheRequest() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadowOf(manager).setInputDevices(listOf(headset))
        manager.mode = AudioManager.MODE_NORMAL
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            context.sendBroadcast(
                Intent(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
                    .putExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, AudioManager.SCO_AUDIO_STATE_DISCONNECTED)
                    .putExtra(AudioManager.EXTRA_SCO_AUDIO_PREVIOUS_STATE, AudioManager.SCO_AUDIO_STATE_CONNECTING),
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).stops)
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        } finally {
            route.close()
        }
    }

    @Test fun connectedHeadsetIsSelectedAndRemovedHeadsetReleasesTheRoute() {
        for (type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)) {
            val context = RuntimeEnvironment.getApplication()
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val shadow = shadowOf(manager)
            val headset = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
            shadow.setAvailableCommunicationDevices(listOf(headset))
            manager.mode = AudioManager.MODE_NORMAL
            val route = BluetoothMicrophoneRoute(context)
            try {
                route.open()
                assertSame(headset, manager.communicationDevice)
                assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
                shadow.removeAvailableCommunicationDevice(headset, true)
                shadowOf(Looper.getMainLooper()).idle()
                assertNull(manager.communicationDevice)
                assertEquals(AudioManager.MODE_NORMAL, manager.mode)
                shadow.addAvailableCommunicationDevice(headset, true)
                shadowOf(Looper.getMainLooper()).idle()
                assertSame(headset, manager.communicationDevice)
            } finally {
                route.close()
            }
            assertNull(manager.communicationDevice)
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
            // A queued device event after close must not reacquire the route.
            shadow.addAvailableCommunicationDevice(headset, true)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(manager.communicationDevice)
        }
    }

    @Test fun noHeadsetLeavesExistingModeAndRouteAlone() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val speaker = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
        shadowOf(manager).setAvailableCommunicationDevices(listOf(speaker))
        manager.setCommunicationDevice(speaker)
        manager.mode = AudioManager.MODE_NORMAL
        val route = BluetoothMicrophoneRoute(context)
        route.open()
        route.close()
        assertSame(speaker, manager.communicationDevice)
        assertEquals(AudioManager.MODE_NORMAL, manager.mode)
    }

    @Test fun playbackOnlyBluetoothIsNeverChosenAsAMicrophone() {
        assertTrue(BluetoothMicrophoneRoute.isBluetoothMicrophone(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertTrue(BluetoothMicrophoneRoute.isBluetoothMicrophone(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertFalse(BluetoothMicrophoneRoute.isBluetoothMicrophone(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertFalse(BluetoothMicrophoneRoute.isBluetoothMicrophone(AudioDeviceInfo.TYPE_BLE_SPEAKER))
    }

    @Test
    @Config(sdk = [28], shadows = [LegacyScoAudioManager::class])
    fun legacyHeadsetUsesScoAndRemovalReleasesIt() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadow = shadowOf(manager)
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadow.setInputDevices(listOf(headset))
        manager.mode = AudioManager.MODE_NORMAL
        val route = BluetoothMicrophoneRoute(context)
        try {
            route.open()
            assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
            shadow.removeInputDevice(headset, true)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, (shadowOf(manager) as LegacyScoAudioManager).activeRequests)
            assertEquals(1, (shadowOf(manager) as LegacyScoAudioManager).stops)
            assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        } finally {
            route.close()
        }
    }

    @Implements(AudioManager::class)
    class CallPriorityManager : ShadowAudioManager() {
        var callActive = false
        var deviceOverridden = false
        val requestedMode get() = super.getMode()
        val requestedDevice get() = super.getCommunicationDevice()

        @Implementation override fun getMode(): Int = if (callActive) AudioManager.MODE_IN_CALL else super.getMode()

        @Implementation override fun getCommunicationDevice(): AudioDeviceInfo? = if (deviceOverridden) null else super.getCommunicationDevice()
    }
}
