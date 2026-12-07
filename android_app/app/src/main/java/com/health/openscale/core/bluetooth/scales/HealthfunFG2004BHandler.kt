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

import com.health.openscale.R
import com.health.openscale.core.bluetooth.data.ScaleMeasurement
import com.health.openscale.core.bluetooth.data.ScaleUser
import com.health.openscale.core.bluetooth.libs.Wla07BodyComposition
import com.health.openscale.core.data.Bpm
import com.health.openscale.core.data.Kg
import com.health.openscale.core.data.MeasurementType
import com.health.openscale.core.data.MeasurementTypeIcon
import com.health.openscale.core.data.Ohm
import com.health.openscale.core.data.Percent
import com.health.openscale.core.service.ScannedDeviceInfo
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.roundToInt

/** Healthfun FG2004B: the captured FFB0 protocol uses A2 live weights and A3 results. */
class HealthfunFG2004BHandler : ScaleDeviceHandler() {
    private val service = uuid16(0xFFB0)
    private val command = uuid16(0xFFB1)
    private val live = uuid16(0xFFB2)
    private val result = uuid16(0xFFB3)
    private var sequence = 0
    private var publishedGrams: Int? = null

    override val models = listOf(SUPPORT)

    override fun supportFor(device: ScannedDeviceInfo): DeviceSupport? {
        val name = device.name.lowercase(Locale.ROOT)
        return SUPPORT.takeIf {
            service in device.serviceUuids && (name == "healthfun" || name == "fg2004b")
        }
    }

    override fun onConnected(user: ScaleUser) {
        sequence = 0
        publishedGrams = null
        setNotifyOn(service, live)
        setNotifyOn(service, result)
        userInfo(R.string.bt_info_step_on_scale)
    }

    override fun onNotification(characteristic: UUID, data: ByteArray, user: ScaleUser) {
        if (characteristic != live && characteristic != result) return
        if (!validFrame(data)) return
        when (data[3].toInt() and 0xFF) {
            0xA1 -> if (characteristic == result) {
                acknowledge(data)
                sendUserProfile(user)
            }
            0xA2 -> if (characteristic == live && (data[1].toInt() and 0xFF) == 7) {
                userInfo(R.string.bluetooth_scale_info_measuring_weight, grams(data, 6) / 1000f)
            }
            0xA3 -> if (characteristic == result && (data[1].toInt() and 0xFF) == 8) {
                // HEALTHFUN A3 layout: weight (u24 BE grams) at bytes 5..7.
                val weight = grams(data, 5)
                if (weight > 0 && publishedGrams != weight) {
                    publish(ScaleMeasurement().apply {
                        dateTime = Date()
                        this[MeasurementType.WEIGHT] = Kg(weight / 1000f)
                        val heartRate = data[8].toInt() and 0xFF
                        if (heartRate != 0) this[MeasurementType.HEART_RATE] = Bpm(heartRate)
                        val impedance = ((data[9].toInt() and 0xFF) shl 8) or
                            (data[10].toInt() and 0xFF)
                        if (impedance in 200..1200) {
                            this[MeasurementType.IMPEDANCE] = Ohm(impedance.toFloat())
                            if (user.bodyHeight in 1f..255f && user.age in 1..127) {
                                val composition = Wla07BodyComposition(
                                    weight / 1000f, user.bodyHeight.roundToInt(),
                                    impedance.toDouble(), user.age, user.gender.isMale()
                                )
                                val fat = composition.bodyFatPercent.toFloat()
                                this[MeasurementType.BODY_FAT] = Percent(fat)
                                this[MeasurementType.WATER] = Percent(composition.moisturePercent.toFloat())
                                this[TOTAL_MUSCLE] = Percent(composition.musclePercent.toFloat())
                                this[MeasurementType.MUSCLE] = Percent(composition.skeletalMuscleMass.toFloat())
                                this[MeasurementType.BONE] = Kg(composition.boneMass.toFloat())
                                this[MeasurementType.PROTEIN] = Percent(composition.protein.toFloat())
                                this[MeasurementType.VISCERAL_FAT] = composition.visceralFat.toFloat()
                                this[SUBCUTANEOUS_FAT] = Percent(composition.getSubcutaneousFatPercent(fat.toDouble()).toFloat())
                                this[METABOLIC_AGE] = composition.physicalAge
                            }
                        }
                    })
                    publishedGrams = weight
                }
                acknowledge(data)
            }
        }
    }

    private fun sendUserProfile(user: ScaleUser) {
        val height = user.bodyHeight.roundToInt()
        if (height !in 1..255 || user.age !in 1..127) return
        val now = System.currentTimeMillis()
        val payload = profilePayload(
            now / 1000L, TimeZone.getDefault().getOffset(now) / 60_000,
            height, user.age, user.gender.isMale()
        )
        // The scale expects the same profile three times immediately after the A1 acknowledgement.
        repeat(3) { writeFrame(0xB1, payload) }
    }

    private fun acknowledge(received: ByteArray) {
        writeFrame(0xB0, byteArrayOf(received[0], 0))
    }

    private fun writeFrame(type: Int, payload: ByteArray) {
        val frame = ByteArray(20)
        frame[0] = (sequence++ and 0xFF).toByte()
        frame[1] = (payload.size + 1).toByte()
        frame[3] = type.toByte()
        payload.copyInto(frame, 4)
        frame[19] = checksum(frame).toByte()
        writeTo(service, command, frame, withResponse = true)
    }

    private fun validFrame(frame: ByteArray): Boolean =
        frame.size == 20 && frame[2] == 0.toByte() &&
            (frame[19].toInt() and 0xFF) == checksum(frame)

    private fun grams(frame: ByteArray, offset: Int): Int =
        ((frame[offset].toInt() and 0xFF) shl 16) or
            ((frame[offset + 1].toInt() and 0xFF) shl 8) or
            (frame[offset + 2].toInt() and 0xFF)

    private fun checksum(frame: ByteArray): Int =
        (3..18).sumOf { frame[it].toInt() and 0xFF } and 0x1F

    companion object {
        val TOTAL_MUSCLE = MeasurementType.devicePercent(
            "total_muscle", R.string.measurement_type_total_muscle,
            icon = MeasurementTypeIcon.IC_M_WORKOUT, color = 0xFF2E7D32.toInt()
        )
        val METABOLIC_AGE = MeasurementType.deviceInt(
            "metabolic_age", R.string.measurement_type_metabolic_age,
            icon = MeasurementTypeIcon.IC_M_TIMER, color = 0xFF795548.toInt()
        )
        val SUBCUTANEOUS_FAT = MeasurementType.devicePercent(
            "subcutaneous_fat", R.string.measurement_type_subcutaneous_fat,
            icon = MeasurementTypeIcon.IC_BODY_FAT, color = 0xFFEF5350.toInt()
        )
        /** Native encodeUserInfo_B1 layout; slot 0, feature flags 0x2F and language 1. */
        internal fun profilePayload(
            epochSeconds: Long, utcOffsetMinutes: Int, heightCm: Int, age: Int, isMale: Boolean
        ): ByteArray {
            val offset = kotlin.math.abs(utcOffsetMinutes) or
                (if (utcOffsetMinutes < 0) 0x8000 else 0)
            return byteArrayOf(
                (epochSeconds ushr 24).toByte(), (epochSeconds ushr 16).toByte(),
                (epochSeconds ushr 8).toByte(), epochSeconds.toByte(),
                (offset ushr 8).toByte(), offset.toByte(),
                0, heightCm.toByte(), 0, 0,
                ((if (isMale) 0x80 else 0) or age).toByte(),
                0x2F, 0, 0, 1
            )
        }

        private val SUPPORT = DeviceSupport(
            id = "healthfun.fg2004b",
            displayName = "Healthfun FG2004B",
            capabilities = setOf(DeviceCapability.LIVE_WEIGHT_STREAM, DeviceCapability.BODY_COMPOSITION),
            implemented = setOf(DeviceCapability.LIVE_WEIGHT_STREAM, DeviceCapability.BODY_COMPOSITION),
            measurementTypes = listOf(TOTAL_MUSCLE, METABOLIC_AGE, SUBCUTANEOUS_FAT),
        )
    }
}
