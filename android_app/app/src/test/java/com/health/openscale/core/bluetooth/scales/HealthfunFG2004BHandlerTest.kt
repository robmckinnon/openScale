/*
 * openScale
 * Copyright (C) 2026 openScale contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * ─────────────────────────────────────────────────────────────────────────────
 * Ported from ble-scale-sync (GPL-3.0, © Kristián Partl):
 *   src/scales/robi-s9.ts — "Robi S9 (Lefu FFB0-new protocol)"
 *   upstream commits 4a8fda5 (#228, initial adapter) and 21b3afa (#248, weight = 3-byte BE grams).
 * Protocol reverse-engineered from the reporter's HCI snoop; weight confirmed against a
 * known-weight capture. Body composition uses the shared WLA07 calculator.
 */
package com.health.openscale.core.bluetooth.scales

import com.google.common.truth.Truth.assertThat
import com.health.openscale.core.bluetooth.ScaleCatalog.uuid16
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.data.GenderType
import com.health.openscale.core.service.ScannedDeviceInfo
import com.health.openscale.core.data.MeasurementType
import kotlinx.coroutines.CoroutineScope
import org.junit.Test
import java.util.Calendar
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext

class HealthfunFG2004BHandlerTest {
    private val result = uuid16(0xFFB3)
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val captured = hex("050800a3000107de4901bc00000000000000000f")

    @Test
    fun `profile encoder matches captured male profile`() {
        assertThat(HealthfunFG2004BHandler.profilePayload(0x6B155FB6, 0, 170, 31, true))
            .isEqualTo(hex("6b155fb6000000aa00009f2f000001"))
    }

    @Test
    fun `acknowledges device info then sends three profile frames`() {
        val transport = NullTransport()
        val (handler, _) = connected(transport)
        handler.handleNotification(result, hex("000800a100711e5a000705000000000000000016"))
        assertThat(transport.writes).hasSize(4)
        assertThat(transport.writes.first()).isEqualTo(hex("000300b000000000000000000000000000000010"))
        transport.writes.drop(1).forEachIndexed { index, frame ->
            assertThat(frame[0].toInt()).isEqualTo(index + 1)
            assertThat(frame[3]).isEqualTo(0xB1.toByte())
            assertThat(frame[11].toInt()).isEqualTo(170.toByte().toInt())
            assertThat(frame[14].toInt()).isEqualTo(31)
            assertThat(frame[19].toInt()).isEqualTo((3..18).sumOf { frame[it].toInt() and 0xFF } and 0x1F)
        }
    }

    @Test
    fun `matches captured HEALTHFUN advertisement without claiming other FFB0 scales`() {
        val handler = HealthfunFG2004BHandler()
        val device = ScannedDeviceInfo("HEALTHFUN", "00:11:22:33:44:55", -50, listOf(uuid16(0xFFB0)), null)
        assertThat(handler.supportFor(device)?.id).isEqualTo("healthfun.fg2004b")
        assertThat(handler.supportFor(device.copy(name = "icomon"))).isNull()
        assertThat(handler.supportFor(device.copy(serviceUuids = emptyList()))).isNull()
    }

    @Test
    fun `publishes captured male result once with body composition`() {
        val (handler, callbacks) = connected(gender = GenderType.MALE)
        handler.handleNotification(result, captured)
        handler.handleNotification(result, captured)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(67.55f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isEqualTo(18.5f)
        assertThat(measurement[MeasurementType.WATER]?.value).isEqualTo(56.7f)
        assertThat(measurement[HealthfunFG2004BHandler.TOTAL_MUSCLE]?.value).isEqualTo(77.8f)
        assertThat(measurement[MeasurementType.MUSCLE]?.value).isEqualTo(44f)
        assertThat(measurement[MeasurementType.BONE]?.value).isEqualTo(2.5f)
        assertThat(measurement[MeasurementType.PROTEIN]?.value).isEqualTo(21.1f)
        assertThat(measurement[MeasurementType.VISCERAL_FAT]).isEqualTo(6.5f)
        assertThat(measurement[HealthfunFG2004BHandler.METABOLIC_AGE]).isEqualTo(25)
        assertThat(measurement[HealthfunFG2004BHandler.SUBCUTANEOUS_FAT]?.value).isEqualTo(13.3f)
        assertThat(measurement[MeasurementType.HEART_RATE]?.value).isEqualTo(73)
        assertThat(measurement[MeasurementType.IMPEDANCE]?.value).isEqualTo(444f)
    }

    @Test
    fun `publishes captured female result with display composition`() {
        val (handler, callbacks) = connected(heightCm = 165f)
        handler.handleNotification(result, hex("030800a300010b8047019f000000000000000016"))
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(68.48f)
        assertThat(measurement[MeasurementType.BODY_FAT]?.value).isEqualTo(33.2f)
        assertThat(measurement[MeasurementType.WATER]?.value).isEqualTo(48.5f)
        assertThat(measurement[MeasurementType.BONE]?.value).isEqualTo(2.5f)
        val muscleKg = measurement[HealthfunFG2004BHandler.TOTAL_MUSCLE]!!.value * 68.48f / 100f
        assertThat(muscleKg).isWithin(0.05f).of(43.2f)
    }

    @Test
    fun `missing height preserves raw result without composition`() {
        val (handler, callbacks) = connected(heightCm = 0f)
        handler.handleNotification(result, captured)
        val measurement = callbacks.published.single()
        assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(67.55f)
        assertThat(measurement[MeasurementType.IMPEDANCE]?.value).isEqualTo(444f)
        assertThat(measurement[MeasurementType.BODY_FAT]).isNull()
    }

    @Test
    fun `absent heart rate and implausible impedance preserve weight`() {
        for (impedance in listOf(0, 199, 1201)) {
            val (handler, callbacks) = connected()
            val frame = captured.copyOf().apply {
                this[8] = 0
                this[9] = (impedance ushr 8).toByte()
                this[10] = impedance.toByte()
                this[19] = ((3..18).sumOf { this[it].toInt() and 0xFF } and 0x1F).toByte()
            }
            handler.handleNotification(result, frame)
            val measurement = callbacks.published.single()
            assertThat(measurement[MeasurementType.WEIGHT]?.value).isWithin(0.001f).of(67.55f)
            assertThat(measurement[MeasurementType.HEART_RATE]).isNull()
            assertThat(measurement[MeasurementType.IMPEDANCE]).isNull()
            assertThat(measurement[MeasurementType.BODY_FAT]).isNull()
        }
    }

    @Test
    fun `ignores invalid frames and results on another characteristic`() {
        val (handler, callbacks) = connected()
        handler.handleNotification(result, captured.copyOf(19))
        handler.handleNotification(result, captured.copyOf().apply { this[19] = 0 })
        handler.handleNotification(uuid16(0xFFB2), captured)
        handler.handleNotification(result, captured.copyOf().apply { this[2] = 1 })
        assertThat(callbacks.published).isEmpty()
    }

    @Test
    fun `does not publish captured history as a new weigh in`() {
        val (handler, callbacks) = connected()
        val history = captured.copyOf().apply {
            this[3] = 0xA4.toByte()
            this[19] = ((3..18).sumOf { this[it].toInt() and 0xFF } and 0x1F).toByte()
        }
        handler.handleNotification(result, history)
        assertThat(callbacks.published).isEmpty()
    }

    private fun connected(
        transport: NullTransport = NullTransport(), heightCm: Float = 170f,
        gender: GenderType = GenderType.FEMALE
    ): Pair<HealthfunFG2004BHandler, CapturingCallbacks> {
        val user = ScaleUser(
            id = 7,
            birthday = Calendar.getInstance().apply { add(Calendar.YEAR, -31) }.time,
            bodyHeight = heightCm,
            gender = gender,
        )
        val handler = HealthfunFG2004BHandler().apply { select(models.first()) }
        val callbacks = CapturingCallbacks()
        handler.attach(
            transport = transport, callbacks = callbacks,
            settings = InMemorySettings(), data = FixedDataProvider(user),
            scope = CoroutineScope(EmptyCoroutineContext),
        )
        handler.handleConnected(user)
        return handler to callbacks
    }

    private class NullTransport : ScaleDeviceHandler.Transport {
        val writes = mutableListOf<ByteArray>()
        override fun setNotifyOn(service: UUID, characteristic: UUID) = Unit
        override fun write(service: UUID, characteristic: UUID, payload: ByteArray, withResponse: Boolean) {
            writes += payload.copyOf()
        }
        override fun read(service: UUID, characteristic: UUID) = Unit
        override fun disconnect() = Unit
        override fun hasCharacteristic(service: UUID, characteristic: UUID) = true
    }

    private class CapturingCallbacks : ScaleDeviceHandler.Callbacks {
        val published = mutableListOf<ScaleMeasurement>()

        override fun onPublish(measurement: ScaleMeasurement) {
            published += measurement.snapshot()
        }
        override fun resolveString(resId: Int, vararg args: Any): String = "res:$resId"
    }

    private class InMemorySettings : ScaleDeviceHandler.DriverSettings {
        override fun getInt(key: String, default: Int): Int = default
        override fun putInt(key: String, value: Int) = Unit
        override fun getString(key: String, default: String?): String? = default
        override fun putString(key: String, value: String) = Unit
        override fun remove(key: String) = Unit
    }

    private class FixedDataProvider(private val user: ScaleUser) : ScaleDeviceHandler.DataProvider {
        override fun currentUser(): ScaleUser = user
        override fun usersForDevice(): List<ScaleUser> = listOf(user)
        override fun lastMeasurementFor(userId: Int): ScaleMeasurement? = null
    }
}
