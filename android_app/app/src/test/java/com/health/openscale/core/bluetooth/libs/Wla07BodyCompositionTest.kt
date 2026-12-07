package com.health.openscale.core.bluetooth.libs

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class Wla07BodyCompositionTest {
    @Test
    fun `matches male reference report`() {
        val result = Wla07BodyComposition(67.55f, 170, 444.0, 31, true)
        assertThat(result.bodyFatPercent).isWithin(0.001).of(18.5)
        assertThat(result.moisturePercent).isWithin(0.001).of(56.7)
        assertThat(result.musclePercent).isWithin(0.001).of(77.8)
        assertThat(result.skeletalMuscleMass).isWithin(0.001).of(44.0)
        assertThat(result.boneMass).isWithin(0.001).of(2.5)
        assertThat(result.protein).isWithin(0.001).of(21.1)
        assertThat(result.visceralFat).isWithin(0.001).of(6.5)
        assertThat(result.getSubcutaneousFatPercent(result.bodyFatPercent)).isWithin(0.001).of(13.3)
        assertThat(result.bMR).isEqualTo(1563)
        assertThat(result.physicalAge).isEqualTo(25)
    }

    @Test
    fun `matches female scale display`() {
        val result = Wla07BodyComposition(68.48f, 165, 415.0, 31, false)
        assertThat(result.bodyFatPercent).isWithin(0.001).of(33.2)
        assertThat(result.moisturePercent).isWithin(0.001).of(48.5)
        assertThat(result.boneMass).isWithin(0.001).of(2.5)
        assertThat(result.musclePercent * 68.48 / 100).isWithin(0.05).of(43.2)
        assertThat(result.bMI).isWithin(0.05).of(25.2)
    }
}
